package dev.astralrecord.server.feature.mob;

import dev.astralrecord.server.ServerExceptions;

import dev.astralrecord.server.shared.entity.DisplayEntities;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.feature.combat.CombatDisplay;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;

public final class MobOverhead {
    /** Cast progress resolution. The Java segmented gauge glyphs have 15 blocks x 3px = 45 steps. */
    static final int CAST_STEPS = 45;
    /** HP・シールド変動後に不透明を維持する時間（5秒 = 100 tick）。 */
    private static final int ACTIVE_TICKS = 100;
    private static final Key PACK_FONT = Key.key("astralrecord", "mob_overhead");
    // mob-overhead 基本パック（両版共通）のハート字形。
    private static final String JAVA_HEART = "\uE000";
    private static final String BEDROCK_HEART = "\uEA00";
    // mob-combat-cues の Java 字形。50_resourcepack/scripts/generators/generate-mob-overhead.py と同じ割り当て。
    private static final String CUE_WARNING = "\uE003";
    private static final String CUE_GAUGE_BACK = "\uE00F";
    private static final int CUE_GAUGE = 0xE010;
    private static final int CUE_SHIELD = 0xE040;
    private static final int CUE_CAST = 0xE070;
    private static final int GLYPH_CELLS = 10;
    private static final int TEXT_CELLS = 10;
    /** 背景プレートなしの完全透明。 */
    private static final int BACKGROUND_TRANSPARENT = 0;
    private static final Pattern TRAILING_LEVEL = Pattern.compile("[\\s\\u3000]*(?i)Lv\\.[\\s\\u3000]*\\d+[\\s\\u3000]*$");
    private static final TextColor CAST = NamedTextColor.GOLD;
    private static final TextColor CAST_IMMINENT = NamedTextColor.RED;
    private static final TextColor HP_HIGH = TextColor.color(0x55E068);
    private static final TextColor HP_MID = TextColor.color(0xF0D246);
    private static final TextColor HP_LOW = TextColor.color(0xF08838);
    private static final TextColor HP_CRITICAL = TextColor.color(0xE84848);
    private static final TextColor LEVEL = NamedTextColor.GREEN;
    private static final String BEDROCK_NAME_GLYPHS = loadBedrockNameGlyphs();
    private static final int TEXT = MetadataDef.TextDisplay.TEXT.index();
    private static final int OPACITY = MetadataDef.TextDisplay.TEXT_OPACITY.index();
    private static final Style[] STYLE_BY_INDEX = {
            new Style(false, false, false),
            new Style(false, true, false),
            new Style(true, false, false),
            new Style(true, true, false),
            new Style(false, true, true)
    };
    private static final Map<Integer, Projection> LABELS = new ConcurrentHashMap<>();

    private final Map<Player, Style> viewers = new HashMap<>();
    private Predicate<Player> packReady = player -> false;
    private Predicate<Player> cuesReady = player -> false;
    private Entity display;
    private Values values;
    private long activeUntil;
    private boolean active;
    private boolean dirty;

    /** cues は Java の細いゲージと警告字形を収録した配布物を適用済みの接続。 */
    private record Style(boolean bedrock, boolean pack, boolean cues) {
        int index() { return cues ? 4 : (bedrock ? 2 : 0) + (pack ? 1 : 0); }
    }
    private record Values(double health, double maxHealth, double shield, double maxShield,
                          boolean nameOnly, int castProgress, String castName) {}
    private static final class Projection {
        private final Predicate<Player> ready;
        private final Predicate<Player> cues;
        private final Component mobName;
        private final int mobLevel;
        private final Values values;
        private final boolean active;
        private final AtomicReferenceArray<Component> labels = new AtomicReferenceArray<>(STYLE_BY_INDEX.length);

        Projection(Predicate<Player> ready, Predicate<Player> cues,
                   Component mobName, int mobLevel, Values values, boolean active) {
            this.ready = ready;
            this.cues = cues;
            this.mobName = mobName;
            this.mobLevel = mobLevel;
            this.values = values;
            this.active = active;
        }

        Style style(Player viewer) {
            boolean bedrock = BedrockInventoryBridge.isBedrock(viewer), pack = ready.test(viewer);
            return new Style(bedrock, pack, !bedrock && pack && cues.test(viewer));
        }

        Component label(int index) {
            Component cached = labels.get(index);
            if (cached != null) return cached;
            Component built = buildText(mobName, mobLevel, values, active, STYLE_BY_INDEX[index]);
            Component existing = labels.compareAndExchange(index, null, built);
            return existing != null ? existing : built;
        }
    }

    synchronized void setPackReadiness(Predicate<Player> ready, Predicate<Player> cues) {
        packReady = ready;
        cuesReady = cues;
    }

    synchronized void update(CombatMob mob, double health, double maxHealth, double shield, double maxShield,
                             boolean nameOnly, int castProgress, String castName) {
        update(mob, mob.getViewers(), health, maxHealth, shield, maxShield, nameOnly, castProgress, castName);
    }

    synchronized void update(CombatMob mob, Collection<? extends Player> mobViewers,
                             double health, double maxHealth, double shield, double maxShield,
                             boolean nameOnly, int castProgress, String castName) {
        var instance = mob.getInstance();
        if (display != null && (display.isRemoved() || display.getInstance() != null && display.getInstance() != instance)) close();
        long tick = mob.getAliveTicks();
        boolean healthChanged = values != null && (values.health() != health || values.maxHealth() != maxHealth
                || values.shield() != shield || values.maxShield() != maxShield);
        // 非戦闘時は半透明とし、HP・シールドの変動または詠唱中のみ不透明で表示する。
        if (healthChanged || castProgress >= 0) activeUntil = tick + ACTIVE_TICKS;
        boolean nextActive = tick < activeUntil;
        boolean valuesChanged = !sameValues(health, maxHealth, shield, maxShield, nameOnly, castProgress, castName);
        boolean changed = valuesChanged || active != nextActive;
        active = nextActive;
        if (valuesChanged) values = new Values(health, maxHealth, shield, maxShield, nameOnly, castProgress, castName);
        var tracking = display == null ? Set.<Player>of() : display.getViewers();
        if (mobViewers.isEmpty() && tracking.isEmpty()) {
            if (!viewers.isEmpty()) viewers.clear();
            if (changed) dirty = true;
            return;
        }
        if (display == null) {
            create(mob);
            return;
        }
        if (changed || dirty) refresh(mob, display);
        viewers.keySet().removeIf(viewer -> !tracking.contains(viewer));
        var projection = LABELS.get(display.getEntityId());
        if (projection == null) return;
        for (var viewer : tracking) {
            if (!viewer.isOnline() || viewer.getInstance() != instance) continue;
            var style = projection.style(viewer);
            if (!style.equals(viewers.put(viewer, style))) viewer.sendPacket(display.getMetadataPacket());
        }
    }

    private boolean sameValues(double health, double maxHealth, double shield, double maxShield,
                               boolean nameOnly, int castProgress, String castName) {
        return values != null
                && Double.compare(values.health(), health) == 0
                && Double.compare(values.maxHealth(), maxHealth) == 0
                && Double.compare(values.shield(), shield) == 0
                && Double.compare(values.maxShield(), maxShield) == 0
                && values.nameOnly() == nameOnly
                && values.castProgress() == castProgress
                && Objects.equals(values.castName(), castName);
    }

    private void create(CombatMob mob) {
        var instance = mob.getInstance();
        var label = DisplayEntities.textDisplay(meta -> {
            meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
            meta.setTranslation(new Vec(0, .15, 0));
            meta.setLineWidth(240);
            meta.setViewRange(1f);
            meta.setShadow(true);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(BACKGROUND_TRANSPARENT);
        });
        display = label;
        refresh(mob, label);
        var registration = label.setInstance(instance, mob.getPosition());
        if (registration == null) {
            close();
            return;
        }
        registration.whenComplete((ignored, error) -> {
            if (error != null) ServerExceptions.report("MobOverhead#create", error);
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
        values = null;
        activeUntil = 0;
        active = false;
        dirty = false;
        if (label != null) {
            LABELS.remove(label.getEntityId());
            if (label.getInstance() != null && !label.isRemoved()) label.remove();
        }
    }

    private void refresh(CombatMob mob, Entity label) {
        var projection = new Projection(packReady, cuesReady, mob.displayName(), mob.mobLevel(), values, active);
        LABELS.put(label.getEntityId(), projection);
        dirty = false;
        label.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(projection.label(0));
            meta.setTextOpacity(active ? (byte) -1 : (byte) 128);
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
        entries.put(TEXT, Metadata.Component(projection.label(index)));
        return new EntityMetaDataPacket(metadata.entityId(), entries);
    }

    /**
     * 詠唱中は名前の上に詠唱名と進捗を表示する。HPはバニラ風ノッチゲージとハート付き数値で表す。
     */
    private static Component buildText(Component mobName, int mobLevel, Values values, boolean active, Style style) {
        var name = values.nameOnly() ? mobName : stripTrailingLevel(mobName);
        if (style.bedrock() && style.pack()) name = bedrockName(name);
        Component title = values.nameOnly() ? name
                : Component.text("Lv." + mobLevel + " ", LEVEL).append(name);
        var lines = new ArrayList<Component>(6);
        if (!values.nameOnly() && values.castProgress() >= 0) {
            var color = values.castProgress() * 3 >= CAST_STEPS * 2 ? CAST_IMMINENT : CAST;
            var mark = style.cues() ? Component.text(CUE_WARNING, color) : Component.text("!", color);
            lines.add(Component.empty().append(mark).append(Component.space())
                    .append(Component.text(values.castName(), color)));
            lines.add(castGauge(style, values.castProgress(), CAST_STEPS, color));
        }
        lines.add(title);
        if (!values.nameOnly()) {
            int health = filled(values.health(), values.maxHealth(), CAST_STEPS);
            int shield = filled(values.shield(), values.maxShield(), CAST_STEPS);
            lines.add(healthBar(values, style, health, shield));
            if (values.maxShield() > 0 && !style.cues())
                lines.add(cells(style, shield, CAST_STEPS, style.pack() ? GLYPH_CELLS : TEXT_CELLS, NamedTextColor.AQUA));
            Component heart = !style.pack() ? Component.text("❤", NamedTextColor.RED)
                    : Component.text(style.bedrock() ? BEDROCK_HEART : JAVA_HEART, NamedTextColor.WHITE);
            Component numbers = Component.text(CombatDisplay.amount(values.health()),
                            healthTextColor(values.health(), values.maxHealth()))
                    .append(Component.text(" / ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(CombatDisplay.amount(values.maxHealth()), NamedTextColor.GRAY));
            if (style.bedrock() && style.pack()) numbers = bedrockName(numbers);
            lines.add(Component.empty().append(heart).append(Component.space()).append(numbers));
        }
        Component label = Component.join(JoinConfiguration.newlines(), lines);
        if (style.pack() && !style.bedrock()) label = label.font(PACK_FONT);
        // Geyser は文字をネームタグに変換するため、統合版の待機状態は文字色で表す。
        return style.bedrock() && !active ? dim(label, NamedTextColor.WHITE) : label;
    }

    private static TextColor healthBarColor(double health, double maxHealth) {
        if (!(maxHealth > 0) || !Double.isFinite(health)) return HP_HIGH;
        double ratio = health / maxHealth;
        if (ratio <= 0.15d) return HP_CRITICAL;
        if (ratio <= 0.35d) return HP_LOW;
        if (ratio <= 0.6d) return HP_MID;
        return HP_HIGH;
    }

    static Component stripTrailingLevel(Component component) {
        Component stripped = stripTrailingLevelInner(component);
        return isBlank(stripped) ? component : stripped;
    }

    private static Component stripTrailingLevelInner(Component component) {
        var children = component.children();
        if (!children.isEmpty()) {
            var updated = new ArrayList<Component>(children);
            for (int i = updated.size() - 1; i >= 0; i--) {
                Component child = updated.get(i);
                if (isBlank(child)) continue;
                Component next = stripTrailingLevelInner(child);
                if (next.equals(child)) return component;
                while (updated.size() - 1 > i) updated.remove(updated.size() - 1);
                if (isBlank(next)) {
                    updated.remove(i);
                    if (i > 0) {
                        updated.set(i - 1, trimTrailingSpace(updated.get(i - 1)));
                    } else if (component instanceof TextComponent text) {
                        return text.content(text.content().stripTrailing()).children(updated);
                    }
                } else {
                    updated.set(i, next);
                }
                return component.children(updated);
            }
        }
        if (component instanceof TextComponent text) {
            String content = text.content();
            String replaced = TRAILING_LEVEL.matcher(content).replaceFirst("");
            if (!replaced.equals(content)) return text.content(replaced);
        }
        return component;
    }

    private static Component trimTrailingSpace(Component component) {
        var children = component.children();
        if (!children.isEmpty()) {
            var updated = new ArrayList<Component>(children);
            int last = updated.size() - 1;
            updated.set(last, trimTrailingSpace(updated.get(last)));
            return component.children(updated);
        }
        if (component instanceof TextComponent text) {
            return text.content(text.content().stripTrailing());
        }
        return component;
    }

    private static boolean isBlank(Component component) {
        if (!(component instanceof TextComponent text)) return false;
        if (!text.content().isBlank()) return false;
        for (var child : component.children()) {
            if (!isBlank(child)) return false;
        }
        return true;
    }

    private static TextColor healthTextColor(double health, double maxHealth) {
        if (!(maxHealth > 0) || !Double.isFinite(health)) return NamedTextColor.WHITE;
        double ratio = health / maxHealth;
        if (ratio <= 0.3d) return NamedTextColor.RED;
        if (ratio <= 0.5d) return NamedTextColor.YELLOW;
        return NamedTextColor.WHITE;
    }

    /** 0 と満タンは実値の場合だけ表示し、残りわずかや少しの減少も1目盛りで見えるようにする。 */
    static int filled(double current, double max, int steps) {
        if (!(max > 0) || !Double.isFinite(current) || current <= 0) return 0;
        if (current >= max) return steps;
        return (int) Math.clamp(Math.round(current / max * steps), 1, steps - 1);
    }

    private static Component castGauge(Style style, int filled, int steps, TextColor color) {
        if (style.cues()) return Component.text(Character.toString(CUE_CAST + Math.clamp(filled, 0, CAST_STEPS)), color);
        int cells = style.pack() ? GLYPH_CELLS : TEXT_CELLS;
        return cells(style, filled, steps, cells, color);
    }

    private static Component healthBar(Values values, Style style, int health, int shield) {
        var barColor = healthBarColor(values.health(), values.maxHealth());
        if (!style.cues()) return cells(style, health, CAST_STEPS, style.pack() ? GLYPH_CELLS : TEXT_CELLS, barColor);
        var bar = Component.text(Character.toString(CUE_GAUGE + Math.clamp(health, 0, CAST_STEPS)), barColor);
        if (values.maxShield() <= 0) return bar;
        return bar.append(Component.text(CUE_GAUGE_BACK))
                .append(Component.text(Character.toString(CUE_SHIELD + Math.clamp(shield, 0, CAST_STEPS)), NamedTextColor.WHITE));
    }

    private static Component cells(Style style, int filled, int steps, int cells, TextColor color) {
        int lit = filled <= 0 ? 0 : filled >= steps ? cells
                : Math.clamp(Math.round(filled * (float) cells / steps), 1, cells - 1);
        String full = !style.pack() ? "■" : style.bedrock() ? "\uEA01" : "\uE001";
        String empty = !style.pack() ? "■" : style.bedrock() ? "\uEA02" : "\uE002";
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
