package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** 検証済みスキルの単一着弾点だけを、既存の版別パックで描画する。 */
public final class SkillImpactSprite {
    private static final Key FONT = Key.key("astralrecord:skill_effect");
    private static final long BEDROCK_TAG = 0x41535452534b4c31L;
    private static final int FRAMES = 6;
    private static final int MAX_ACTIVE = 64;
    private static final int MAX_VIEWERS = 32;
    private static final int RANGE_SQUARED = 32 * 32;
    private static final List<String> PACK_SLOTS = readPackSlots();

    public enum Variant {
        ASTRAL_EDGE("adventurer_astral_edge", 2),
        NORMAL("hunter_heal_arrow", 33),
        ALPHA("archer_heal_arrow_alpha", 10),
        BLAST_ARROW("adventurer_blast_arrow", 3),
        SPECTRAL_ATTUNEMENT("phantom_archer_spectral_attunement", 67);

        private final String id;
        private final int slot;

        Variant(String id, int slot) {
            this.id = id;
            this.slot = slot;
        }

        public static Variant fromImplementationId(String id) {
            for (Variant variant : values()) if (variant.id.equals(id)) return variant;
            return null;
        }

        public double width() { return this == SPECTRAL_ATTUNEMENT ? 1.3 : 1.125; }

        public int style() { return style(2); }

        public int style(int phase) { return slot * 4 + phase; }

        public boolean verified() {
            return PACK_SLOTS.indexOf(id) == slot && PACK_SLOTS.lastIndexOf(id) == slot;
        }
    }

    private final Predicate<Player> javaReady;
    private final Predicate<Player> bedrockReady;
    private final List<Shown> active = new ArrayList<>();
    private long tick;

    public SkillImpactSprite(Predicate<Player> javaReady, Predicate<Player> bedrockReady) {
        this.javaReady = javaReady;
        this.bedrockReady = bedrockReady;
    }

    /** 専用描画の送信に成功した相手だけ返す。それ以外には呼び出し側が既存粒子を送る。 */
    public Set<Player> show(Player source, Vec point) {
        return show(source, point, Variant.NORMAL);
    }

    public synchronized Set<Player> show(Player source, Vec point, Variant variant) {
        return show(source, point, variant, 2, variant == null ? 0 : variant.width(), true);
    }

    /** Java 版の見た目重視演出として、指定段階（0:発動 1:軌跡 2:着弾 3:範囲）のスプライトを Java 閲覧者へだけ表示する。 */
    public synchronized Set<Player> showJavaPhase(Player source, Vec point, Variant variant, int phase, double width) {
        if (phase < 0 || phase > 3 || !Double.isFinite(width) || width <= 0) return Set.of();
        return show(source, point, variant, phase, width, false);
    }

    private Set<Player> show(Player source, Vec point, Variant variant, int phase, double width, boolean allowBedrock) {
        Instance world = source.getInstance();
        if (variant == null || !variant.verified() || world == null || active.size() >= MAX_ACTIVE) return Set.of();
        var position = new Pos(point.x(), point.y(), point.z());
        var candidates = new ArrayList<Player>();
        if (eligible(source, world, position, allowBedrock)) candidates.add(source);
        for (Player viewer : world.getPlayers()) {
            if (candidates.size() >= MAX_VIEWERS) break;
            if (viewer != source && eligible(viewer, world, position, allowBedrock)) candidates.add(viewer);
        }
        if (candidates.isEmpty()) return Set.of();
        int style = variant.style(phase);
        var entity = new Entity(EntityType.TEXT_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setTranslation(new Vec(0, -width / 2, 0));
            meta.setScale(new Vec(width / .4));
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setBrightness(15, 15);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setText(frame(style, 0));
        });
        var java = spawn(entity, position, UUID.randomUUID());
        SpawnEntityPacket bedrock = null;
        if (allowBedrock) {
            long payload = (ThreadLocalRandom.current().nextLong() & ~0x3ffffL)
                    | (Math.round(width * 16) << 10) | style;
            bedrock = spawn(entity, position, new UUID(BEDROCK_TAG, payload));
        }
        var shown = new ArrayList<Player>();
        for (Player viewer : candidates) {
            try {
                if (BedrockInventoryBridge.isBedrock(viewer)) viewer.sendPacket(bedrock);
                else {
                    viewer.sendPacket(java);
                    viewer.sendPacket(entity.getMetadataPacket());
                }
                shown.add(viewer);
            } catch (RuntimeException failed) {
                destroy(viewer, entity.getEntityId());
            }
        }
        if (shown.isEmpty()) return Set.of();
        active.add(new Shown(entity, world, position, shown, tick, style, allowBedrock));
        return Set.copyOf(shown);
    }

    public synchronized void tick() {
        tick++;
        active.removeIf(shown -> {
            int age = (int) (tick - shown.started());
            var entity = shown.entity();
            int id = entity.getEntityId();
            if (age >= FRAMES) {
                shown.viewers().forEach(viewer -> destroy(viewer, id));
                return true;
            }
            entity.editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(frame(shown.style(), age)));
            var metadata = entity.getMetadataPacket();
            shown.viewers().removeIf(viewer -> {
                if (eligible(viewer, shown.world(), shown.position(), shown.allowBedrock())) {
                    try {
                        if (!BedrockInventoryBridge.isBedrock(viewer)) viewer.sendPacket(metadata);
                        return false;
                    } catch (RuntimeException failed) {
                        // 途中で失効した接続だけを外す。
                    }
                }
                destroy(viewer, id);
                return true;
            });
            return shown.viewers().isEmpty();
        });
    }

    private boolean eligible(Player viewer, Instance world, Pos point, boolean allowBedrock) {
        boolean bedrock = BedrockInventoryBridge.isBedrock(viewer);
        if (bedrock && !allowBedrock) return false;
        return playing(viewer) && viewer.getInstance() == world
                && viewer.getPosition().distanceSquared(point) <= RANGE_SQUARED
                && !"OFF".equals(PlayerSettings.value(viewer, PlayerSettingKey.PARTICLE_DENSITY))
                && (bedrock ? bedrockReady : javaReady).test(viewer);
    }

    private static boolean playing(Player viewer) {
        return viewer.isOnline() && viewer.getPlayerConnection().getServerState() == ConnectionState.PLAY;
    }

    private static SpawnEntityPacket spawn(Entity entity, Pos point, UUID uuid) {
        return new SpawnEntityPacket(entity.getEntityId(), uuid, EntityType.TEXT_DISPLAY, point, 0, 0, Vec.ZERO);
    }

    private static void destroy(Player viewer, int id) {
        if (!playing(viewer)) return;
        try { viewer.sendPacket(new DestroyEntitiesPacket(id)); }
        catch (RuntimeException failed) { /* 接続終了時の描画撤去に任せる。 */ }
    }

    private static Component frame(int style, int tick) {
        int codepoint = 0xe400 + style * FRAMES + tick;
        return Component.translatable("astralrecord.skill_effect.glyph", " ",
                Component.text(Character.toString(codepoint)).font(FONT));
    }

    private static List<String> readPackSlots() {
        try (var resource = SkillImpactSprite.class.getResourceAsStream("/dev/astralrecord/server/shared/effect/skill-effect-slots.txt")) {
            if (resource == null) return List.of();
            try (var rows = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
                return rows.lines().map(String::strip).filter(row -> !row.isEmpty() && !row.startsWith("#")).toList();
            }
        } catch (IOException | RuntimeException invalid) {
            return List.of();
        }
    }

    private record Shown(Entity entity, Instance world, Pos position, List<Player> viewers, long started,
                         int style, boolean allowBedrock) {}
}
