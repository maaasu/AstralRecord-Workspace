package dev.astralrecord.dev2.feature.mob;

import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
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
    private static final int ACTIVE_TICKS = 20;
    private static final Key PACK_FONT = Key.key("astralrecord", "mob_overhead");
    private static final String JAVA_MARK = "\uE000";
    private static final String BEDROCK_MARK = "\uEA00";
    private static final String BEDROCK_NAME_GLYPHS = loadBedrockNameGlyphs();
    private static final int TEXT = MetadataDef.TextDisplay.TEXT.index();
    private static final int OPACITY = MetadataDef.TextDisplay.TEXT_OPACITY.index();
    private static final Map<Integer, Projection> LABELS = new ConcurrentHashMap<>();

    private final Map<Player, Style> viewers = new HashMap<>();
    private Predicate<Player> packReady = player -> false;
    private Entity display;
    private Pos previousPosition;
    private Values values;
    private long activeUntil;
    private boolean active;

    private record Style(boolean bedrock, boolean pack) {
        int index() { return (bedrock ? 2 : 0) + (pack ? 1 : 0); }
    }
    private record Values(double health, double maxHealth, double shield, double maxShield,
                          boolean nameOnly, int castProgress, String castName) {}
    private record Projection(Predicate<Player> ready, Component[] labels) {
        Style style(Player viewer) { return new Style(BedrockInventoryBridge.isBedrock(viewer), ready.test(viewer)); }
    }

    synchronized void setPackReadiness(Predicate<Player> ready) {
        packReady = ready;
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
        if (moved || healthChanged) activeUntil = tick + ACTIVE_TICKS;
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
        var labels = new Component[] {text(mob, new Style(false, false)), text(mob, new Style(false, true)),
                text(mob, new Style(true, false)), text(mob, new Style(true, true))};
        LABELS.put(label.getEntityId(), new Projection(packReady, labels));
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

    private Component text(CombatMob mob, Style style) {
        var name = mob.displayName();
        if (style.bedrock() && style.pack()) name = bedrockName(name);
        var label = values.nameOnly() ? name
                : Component.text("Lv." + mob.mobLevel() + " ", NamedTextColor.GRAY).append(name);
        if (style.pack()) {
            var badge = Component.text(style.bedrock() ? BEDROCK_MARK : JAVA_MARK);
            label = Component.empty().append(badge).append(Component.space()).append(label);
            if (!style.bedrock()) label = label.font(PACK_FONT);
        }
        if (!values.nameOnly()) {
            label = label.append(Component.newline()).append(bar("HP", values.health(), values.maxHealth(), NamedTextColor.RED, style));
            if (values.maxShield() > 0) {
                label = label.append(Component.newline()).append(bar("SH", values.shield(), values.maxShield(), NamedTextColor.AQUA, style));
            }
            int cast = values.castProgress();
            if (cast >= 0) {
                label = label.append(Component.newline()).append(Component.text("CAST [" + "|".repeat(cast), NamedTextColor.YELLOW))
                        .append(Component.text("|".repeat(12 - cast), NamedTextColor.DARK_GRAY))
                        .append(Component.text("] ", NamedTextColor.YELLOW))
                        .append(Component.text(values.castName(), NamedTextColor.WHITE));
            }
        }
        // Geyser は文字をネームタグに変換するため、統合版の待機状態は文字色で表す。
        return style.bedrock() && !active ? dim(label, NamedTextColor.WHITE) : label;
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

    private static Component bar(String label, double current, double max, NamedTextColor color, Style style) {
        double ratio = max > 0 && Double.isFinite(current) ? Math.clamp(current / max, 0d, 1d) : 0d;
        int filled = (int) Math.round(ratio * 12);
        String full = !style.pack() ? "|" : style.bedrock() ? "\uEA01" : "\uE001";
        String empty = !style.pack() ? "|" : style.bedrock() ? "\uEA02" : "\uE002";
        return Component.text(label + " [" + full.repeat(filled), color)
                .append(Component.text(empty.repeat(12 - filled), NamedTextColor.DARK_GRAY))
                .append(Component.text("] ", color))
                .append(Component.text(Math.round(Math.max(0d, current)), NamedTextColor.WHITE))
                .append(Component.text("/", NamedTextColor.GRAY))
                .append(Component.text(Math.round(Math.max(0d, max)), NamedTextColor.WHITE));
    }
}
