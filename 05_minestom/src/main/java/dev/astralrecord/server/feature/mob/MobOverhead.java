package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;

public final class MobOverhead {
    /** Cast progress resolution. The Java gauge glyphs have the same number of fill steps. */
    static final int CAST_STEPS = 40;
    private static final int ACTIVE_TICKS = 20;
    private static final Key PACK_FONT = Key.key("astralrecord", "mob_overhead");
    private static final String JAVA_MARK = "\uE000";
    private static final String BEDROCK_MARK = "\uEA00";
    // mob-combat-cues の Java 字形。50_resourcepack/scripts/generate-mob-overhead.py と同じ割り当て。
    private static final String CUE_WARNING = "\uE003";
    private static final String CUE_GAUGE_BACK = "\uE00F";
    private static final int CUE_GAUGE = 0xE010;
    private static final int CUE_SHIELD = 0xE040;
    private static final int GLYPH_CELLS = 10;
    private static final int TEXT_CELLS = 20;
    private static final TextColor CAST = TextColor.color(0xFFAA00);
    private static final TextColor CAST_IMMINENT = TextColor.color(0xFF5533);
    private static final String BEDROCK_NAME_GLYPHS = loadBedrockNameGlyphs();
    private static final int TEXT = MetadataDef.TextDisplay.TEXT.index();
    private static final int OPACITY = MetadataDef.TextDisplay.TEXT_OPACITY.index();
    private static final Map<Integer, Projection> LABELS = new ConcurrentHashMap<>();

    private final Map<Player, Style> viewers = new HashMap<>();
    private Predicate<Player> packReady = player -> false;
    private Predicate<Player> cuesReady = player -> false;
    private Entity display;
    private Pos previousPosition;
    private Values values;
    private long activeUntil;
    private boolean active;

    /** cues は Java の細いゲージと警告字形を収録した配布物を適用済みの接続。 */
    private record Style(boolean bedrock, boolean pack, boolean cues) {
        int index() { return cues ? 4 : (bedrock ? 2 : 0) + (pack ? 1 : 0); }
    }
    private record Values(double health, double maxHealth, double shield, double maxShield,
                          boolean nameOnly, int castProgress, String castName) {}
    private record Projection(Predicate<Player> ready, Predicate<Player> cues, Component[] labels) {
        Style style(Player viewer) {
            boolean bedrock = BedrockInventoryBridge.isBedrock(viewer), pack = ready.test(viewer);
            return new Style(bedrock, pack, !bedrock && pack && cues.test(viewer));
        }
    }

    synchronized void setPackReadiness(Predicate<Player> ready, Predicate<Player> cues) {
        packReady = ready;
        cuesReady = cues;
    }

    synchronized void update(CombatMob mob, double health, double maxHealth, double shield, double maxShield,
                             boolean nameOnly, int castProgress, String castName) {
        var instance = mob.getInstance();
        if (display != null && (display.isRemoved() || display.getInstance() != null && display.getInstance() != instance)) close();
        var position = mob.getPosition();
        var next = new Values(health, maxHealth, shield, maxShield, nameOnly, castProgress, castName);
        long tick = mob.getAliveTicks();
        boolean moved = previousPosition != null && previousPosition.distanceSquared(position) > 1e-8;
        boolean healthChanged = values != null && (values.health() != health || values.maxHealth() != maxHealth
                || values.shield() != shield || values.maxShield() != maxShield);
        // 詠唱中も危険を見落とさないよう不透明で表示する。
        if (moved || healthChanged || castProgress >= 0) activeUntil = tick + ACTIVE_TICKS;
        boolean nextActive = tick < activeUntil;
        boolean changed = !next.equals(values) || active != nextActive;
        active = nextActive;
        values = next;
        previousPosition = position;
        if (display == null) {
            create(mob);
            return;
        }
        if (changed) refresh(mob, display);
        var tracking = display.getViewers();
        viewers.keySet().removeIf(viewer -> !tracking.contains(viewer));
        var projection = LABELS.get(display.getEntityId());
        for (var viewer : tracking) {
            if (!viewer.isOnline() || viewer.getInstance() != instance) continue;
            var style = projection.style(viewer);
            if (!style.equals(viewers.put(viewer, style))) viewer.sendPacket(display.getMetadataPacket());
        }
    }

    private void create(CombatMob mob) {
        var instance = mob.getInstance();
        var label = new Entity(EntityType.TEXT_DISPLAY);
        display = label;
        label.setNoGravity(true);
        label.setHasPhysics(false);
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            meta.setTranslation(new Vec(0, .15, 0));
            meta.setLineWidth(240);
            meta.setViewRange(1f);
            meta.setShadow(true);
        });
        refresh(mob, label);
        var registration = label.setInstance(instance, mob.getPosition());
        if (registration == null) {
            close();
            return;
        }
        registration.whenComplete((ignored, error) -> {
            synchronized (this) {
                if (error == null && display == label && mob.getInstance() == instance && !mob.isDead() && !mob.isRemoved()) {
                    mob.addPassenger(label);
                } else {
                    if (display == label) close();
                    if (!label.isRemoved()) label.remove();
                }
            }
        });
    }

    synchronized void close() {
        var label = display;
        display = null;
        viewers.clear();
        previousPosition = null;
        values = null;
        activeUntil = 0;
        active = false;
        if (label != null) {
            LABELS.remove(label.getEntityId());
            if (label.getInstance() != null && !label.isRemoved()) label.remove();
        }
    }

    private void refresh(CombatMob mob, Entity label) {
        var labels = new Component[] {text(mob, new Style(false, false, false)), text(mob, new Style(false, true, false)),
                text(mob, new Style(true, false, false)), text(mob, new Style(true, true, false)),
                text(mob, new Style(false, true, true))};
        LABELS.put(label.getEntityId(), new Projection(packReady, cuesReady, labels));
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(labels[0]);
            meta.setTextOpacity(active ? (byte) -1 : (byte) 128);
            meta.setBackgroundColor(active ? 0x40000000 : 0x20000000);
        });
    }

    public static ServerPacket project(Player viewer, ServerPacket packet) {
        if (!(packet instanceof EntityMetaDataPacket metadata)
                || !metadata.entries().containsKey(TEXT) && !metadata.entries().containsKey(OPACITY)) return packet;
        var projection = LABELS.get(metadata.entityId());
        if (projection == null) return packet;
        int index = projection.style(viewer).index();
        if (index == 0) return packet;
        var entries = new HashMap<>(metadata.entries());
        entries.put(TEXT, Metadata.Component(projection.labels()[index]));
        return new EntityMetaDataPacket(metadata.entityId(), entries);
    }

    /**
     * 上から詠唱名・詠唱ゲージ（詠唱中のみ）、名前、HPゲージの順に積む。数値や見出しは置かず、
     * ゲージの幅を名前より狭く保つ。シールドは対応パックではHPゲージの直下に重ね、それ以外は次の行に出す。
     */
    private Component text(CombatMob mob, Style style) {
        var name = mob.displayName();
        if (style.bedrock() && style.pack()) name = bedrockName(name);
        Component title = values.nameOnly() ? name
                : Component.text("Lv." + mob.mobLevel() + " ", NamedTextColor.GRAY).append(name);
        if (style.pack()) {
            var badge = Component.text(style.bedrock() ? BEDROCK_MARK : JAVA_MARK);
            title = Component.empty().append(badge).append(Component.space()).append(title);
        }
        var lines = new ArrayList<Component>(5);
        if (!values.nameOnly() && values.castProgress() >= 0) {
            var color = values.castProgress() * 3 >= CAST_STEPS * 2 ? CAST_IMMINENT : CAST;
            var mark = style.cues() ? Component.text(CUE_WARNING, color) : Component.text("!", color);
            lines.add(Component.empty().append(mark).append(Component.space())
                    .append(Component.text(values.castName(), NamedTextColor.YELLOW)));
            lines.add(gauge(style, values.castProgress(), CAST_STEPS, color));
        }
        lines.add(title);
        if (!values.nameOnly()) {
            int health = filled(values.health(), values.maxHealth(), CAST_STEPS);
            if (values.maxShield() <= 0) lines.add(gauge(style, health, CAST_STEPS, NamedTextColor.RED));
            else {
                int shield = filled(values.shield(), values.maxShield(), CAST_STEPS);
                if (style.cues()) {
                    lines.add(gauge(style, health, CAST_STEPS, NamedTextColor.RED)
                            .append(Component.text(CUE_GAUGE_BACK))
                            .append(Component.text(Character.toString(CUE_SHIELD + shield), NamedTextColor.AQUA)));
                } else {
                    lines.add(gauge(style, health, CAST_STEPS, NamedTextColor.RED));
                    lines.add(gauge(style, shield, CAST_STEPS, NamedTextColor.AQUA));
                }
            }
        }
        Component label = Component.join(JoinConfiguration.newlines(), lines);
        if (style.pack() && !style.bedrock()) label = label.font(PACK_FONT);
        // Geyser は文字をネームタグに変換するため、統合版の待機状態は文字色で表す。
        return style.bedrock() && !active ? dim(label, NamedTextColor.WHITE) : label;
    }

    /** 0 と満タンは実値の場合だけ表示し、残りわずかや少しの減少も1目盛りで見えるようにする。 */
    static int filled(double current, double max, int steps) {
        if (!(max > 0) || !Double.isFinite(current) || current <= 0) return 0;
        if (current >= max) return steps;
        return (int) Math.clamp(Math.round(current / max * steps), 1, steps - 1);
    }

    private static Component gauge(Style style, int filled, int steps, TextColor color) {
        if (style.cues()) return Component.text(Character.toString(CUE_GAUGE + Math.clamp(filled, 0, CAST_STEPS)), color);
        int cells = style.pack() ? GLYPH_CELLS : TEXT_CELLS;
        int lit = filled <= 0 ? 0 : filled >= steps ? cells
                : Math.clamp(Math.round(filled * (float) cells / steps), 1, cells - 1);
        String full = !style.pack() ? "|" : style.bedrock() ? "\uEA01" : "\uE001";
        String empty = !style.pack() ? "|" : style.bedrock() ? "\uEA02" : "\uE002";
        return Component.text(full.repeat(lit), color)
                .append(Component.text(empty.repeat(cells - lit), NamedTextColor.DARK_GRAY));
    }

    private static Component dim(Component component, TextColor inherited) {
        var color = component.color() == null ? inherited : component.color();
        return component.color(TextColor.color(color.red() * 2 / 3, color.green() * 2 / 3, color.blue() * 2 / 3))
                .children(component.children().stream().map(child -> dim(child, color)).toList());
    }

    private static String loadBedrockNameGlyphs() {
        try (var stream = MobOverhead.class.getResourceAsStream("/mob-overhead-bedrock-glyphs.txt")) {
            if (stream != null) return new String(stream.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException failure) {
            System.getLogger(MobOverhead.class.getName()).log(System.Logger.Level.WARNING,
                    "統合版のMob名札の字形一覧を読み込めませんでした", failure);
        }
        return "";
    }

    private static Component bedrockName(Component name) {
        if (name instanceof TextComponent text) {
            var result = new StringBuilder(text.content().length());
            text.content().codePoints().forEach(point -> {
                int index = BEDROCK_NAME_GLYPHS.indexOf(point);
                result.appendCodePoint(index < 0 ? point : 0xEA03 + index);
            });
            name = text.content(result.toString());
        }
        return name.children(name.children().stream().map(MobOverhead::bedrockName).toList());
    }
}
