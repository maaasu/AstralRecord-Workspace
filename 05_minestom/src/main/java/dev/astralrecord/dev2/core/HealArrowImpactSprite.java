package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.feature.playersetting.PlayerSettingKey;
import dev.astralrecord.dev2.feature.playersetting.PlayerSettings;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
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

/** 通常版ヒールアローの着弾1点だけを、既存の版別パックで描画する。 */
final class HealArrowImpactSprite {
    private static final Key FONT = Key.key("astralrecord:skill_effect");
    private static final long BEDROCK_TAG = 0x41535452534b4c31L;
    private static final int VERIFIED_SLOT = 33;
    private static final int STYLE = VERIFIED_SLOT * 4 + 2;
    private static final int FRAMES = 6;
    private static final int MAX_ACTIVE = 64;
    private static final int MAX_VIEWERS = 32;
    private static final int RANGE_SQUARED = 32 * 32;
    private static final double WIDTH = 1.125;
    private static final boolean VERIFIED_STYLE_PRESENT = verifiedStylePresent();

    private final Predicate<Player> javaReady;
    private final Predicate<Player> bedrockReady;
    private final List<Shown> active = new ArrayList<>();
    private long tick;

    HealArrowImpactSprite(Predicate<Player> javaReady, Predicate<Player> bedrockReady) {
        this.javaReady = javaReady;
        this.bedrockReady = bedrockReady;
    }

    /** 専用描画の送信に成功した相手だけ返す。それ以外には呼び出し側が既存粒子を送る。 */
    synchronized Set<Player> show(Player source, Vec point) {
        Instance world = source.getInstance();
        if (!VERIFIED_STYLE_PRESENT || world == null || active.size() >= MAX_ACTIVE) return Set.of();
        var position = new Pos(point.x(), point.y(), point.z());
        var candidates = new ArrayList<Player>();
        if (eligible(source, world, position)) candidates.add(source);
        for (Player viewer : world.getPlayers()) {
            if (candidates.size() >= MAX_VIEWERS) break;
            if (viewer != source && eligible(viewer, world, position)) candidates.add(viewer);
        }
        if (candidates.isEmpty()) return Set.of();
        var entity = new Entity(EntityType.TEXT_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setTranslation(new Vec(0, -WIDTH / 2, 0));
            meta.setScale(new Vec(WIDTH / .4));
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setBrightness(15, 15);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setText(frame(0));
        });
        var java = spawn(entity, position, UUID.randomUUID());
        long payload = (ThreadLocalRandom.current().nextLong() & ~0x3ffffL)
                | (Math.round(WIDTH * 16) << 10) | STYLE;
        var bedrock = spawn(entity, position, new UUID(BEDROCK_TAG, payload));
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
        active.add(new Shown(entity, world, position, shown, tick));
        return Set.copyOf(shown);
    }

    synchronized void tick() {
        tick++;
        active.removeIf(shown -> {
            int age = (int) (tick - shown.started());
            var entity = shown.entity();
            int id = entity.getEntityId();
            if (age >= FRAMES) {
                shown.viewers().forEach(viewer -> destroy(viewer, id));
                return true;
            }
            entity.editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(frame(age)));
            var metadata = entity.getMetadataPacket();
            shown.viewers().removeIf(viewer -> {
                if (eligible(viewer, shown.world(), shown.position())) {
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

    private boolean eligible(Player viewer, Instance world, Pos point) {
        return playing(viewer) && viewer.getInstance() == world
                && viewer.getPosition().distanceSquared(point) <= RANGE_SQUARED
                && !"OFF".equals(PlayerSettings.value(viewer, PlayerSettingKey.PARTICLE_DENSITY))
                && (BedrockInventoryBridge.isBedrock(viewer) ? bedrockReady : javaReady).test(viewer);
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

    private static Component frame(int tick) {
        int codepoint = 0xe400 + STYLE * FRAMES + tick;
        return Component.translatable("astralrecord.skill_effect.glyph", " ",
                Component.text(Character.toString(codepoint)).font(FONT));
    }

    private static boolean verifiedStylePresent() {
        try (var resource = HealArrowImpactSprite.class.getResourceAsStream("skill-effect-slots.txt")) {
            if (resource == null) return false;
            try (var rows = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
                var slots = rows.lines().map(String::strip).filter(row -> !row.isEmpty() && !row.startsWith("#")).toList();
                return slots.indexOf("hunter_heal_arrow") == VERIFIED_SLOT
                        && slots.lastIndexOf("hunter_heal_arrow") == VERIFIED_SLOT;
            }
        } catch (IOException | RuntimeException invalid) {
            return false;
        }
    }

    private record Shown(Entity entity, Instance world, Pos position, List<Player> viewers, long started) {}
}
