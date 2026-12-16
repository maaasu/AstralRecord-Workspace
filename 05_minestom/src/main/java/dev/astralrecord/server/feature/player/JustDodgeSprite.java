package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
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
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/** 対応接続へ旧版の着弾アトラスを六 tick 表示する。 */
public final class JustDodgeSprite {
    public static final int FRAME_COUNT = 6;
    private static final int STYLE = readImpactStyle();
    private static final int MAX_ACTIVE = 128;
    private static final int MAX_VIEWERS = 32;
    private static final int MAX_CANDIDATES = 64;
    private static final int RANGE = 64;
    private static final double WIDTH = Math.round(1.7f * 16f) / 16d;
    private static final long BEDROCK_MARKER = 0x41535452534b4c31L; // ASTRSKL1
    private static final long STYLE_SIZE_MASK = 0x3ffffL;
    private static final Key FONT = Key.key("astralrecord:skill_effect");

    private final Predicate<Player> javaReady;
    private final Predicate<Player> bedrockReady;
    private final ArrayList<Sprite> active = new ArrayList<>();
    private long tick;

    public JustDodgeSprite(Predicate<Player> javaReady) {
        this(javaReady, viewer -> false);
    }

    public JustDodgeSprite(Predicate<Player> javaReady, Predicate<Player> bedrockReady) {
        this.javaReady = javaReady;
        this.bedrockReady = bedrockReady;
    }

    public synchronized void show(Player source) {
        var instance = source.getInstance();
        if (STYLE < 0 || instance == null || active.size() >= MAX_ACTIVE) return;
        var point = source.getPosition().add(0, .2, 0);
        var viewers = new ArrayList<Player>();
        if (eligible(source, source, instance, point)) viewers.add(source);
        int[] checked = {0};
        instance.getEntityTracker().nearbyEntities(point, RANGE + 1, EntityTracker.Target.PLAYERS, viewer -> {
            if (viewer != source && viewers.size() < MAX_VIEWERS && checked[0]++ < MAX_CANDIDATES
                    && eligible(viewer, source, instance, point)) viewers.add(viewer);
        });
        if (viewers.isEmpty()) return;

        var entity = new Entity(EntityType.TEXT_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setTranslation(new Vec(0, -WIDTH / 2, 0));
            meta.setScale(new Vec(WIDTH / .4));
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setBrightness(15, 15);
            meta.setBackgroundColor(0);
            meta.setText(frame(0));
        });
        var spawn = new SpawnEntityPacket(entity.getEntityId(), UUID.randomUUID(), EntityType.TEXT_DISPLAY,
                point, 0, 0, Vec.ZERO);
        var marker = new SpawnEntityPacket(entity.getEntityId(), bedrockMarker(), EntityType.TEXT_DISPLAY,
                point, 0, 0, Vec.ZERO);
        viewers.removeIf(viewer -> {
            try {
                if (BedrockInventoryBridge.isBedrock(viewer)) {
                    viewer.sendPacket(marker);
                } else {
                    viewer.sendPacket(spawn);
                    viewer.sendPacket(entity.getMetadataPacket());
                }
                return false;
            } catch (RuntimeException failed) {
                // 接続が途中で失効しても、他の閲覧者と戦闘処理は続ける。
                remove(viewer, entity.getEntityId());
                return true;
            }
        });
        if (!viewers.isEmpty()) active.add(new Sprite(entity, source, instance, point, viewers, tick));
    }

    public synchronized void tick() {
        tick++;
        for (Iterator<Sprite> entries = active.iterator(); entries.hasNext();) {
            var sprite = entries.next();
            int age = (int) (tick - sprite.started);
            int id = sprite.entity.getEntityId();
            if (age >= FRAME_COUNT) {
                sprite.viewers.forEach(viewer -> remove(viewer, id));
                entries.remove();
                continue;
            }
            sprite.entity.editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(frame(age)));
            var update = sprite.entity.getMetadataPacket();
            sprite.viewers.removeIf(viewer -> {
                if (sprite.source.getInstance() == sprite.world && eligible(viewer, sprite.source, sprite.world, sprite.point)) {
                    try {
                        if (!BedrockInventoryBridge.isBedrock(viewer)) viewer.sendPacket(update);
                        return false;
                    } catch (RuntimeException failed) {
                        // 接続が途中で失効しても、他の閲覧者と戦闘処理は続ける。
                    }
                }
                remove(viewer, id);
                return true;
            });
            if (sprite.viewers.isEmpty()) entries.remove();
        }
    }

    private boolean eligible(Player viewer, Player source, Instance world, Pos point) {
        return viewer.isOnline() && viewer.getPlayerConnection().getServerState() == ConnectionState.PLAY
                && viewer.getInstance() == world && viewer.getPosition().distanceSquared(point) <= RANGE * RANGE
                && (viewer == source || source.getViewers().contains(viewer))
                && (BedrockInventoryBridge.isBedrock(viewer) ? bedrockReady : javaReady).test(viewer)
                && !"OFF".equals(PlayerSettings.value(viewer, PlayerSettingKey.PARTICLE_DENSITY));
    }

    private static void remove(Player player, int id) {
        if (!player.isOnline() || player.getPlayerConnection().getServerState() != ConnectionState.PLAY) return;
        try { player.sendPacket(new DestroyEntitiesPacket(id)); }
        catch (RuntimeException failed) { /* 接続終了時はクライアントも表示を破棄する。 */ }
    }

    private static UUID bedrockMarker() {
        long size = Math.round(WIDTH * 16d);
        long salt = ThreadLocalRandom.current().nextLong() & ~STYLE_SIZE_MASK;
        return new UUID(BEDROCK_MARKER, salt | (size << 10) | STYLE);
    }

    public static Component frame(int frame) {
        if (STYLE < 0 || frame < 0 || frame >= FRAME_COUNT) return Component.empty();
        int codepoint = 0xe400 + STYLE * FRAME_COUNT + frame;
        return Component.translatable("astralrecord.skill_effect.glyph", " ",
                Component.text(Character.toString(codepoint)).font(FONT));
    }

    private static int readImpactStyle() {
        try (var resource = JustDodgeSprite.class.getResourceAsStream("/dev/astralrecord/server/shared/effect/skill-effect-slots.txt")) {
            if (resource == null) return -1;
            try (var rows = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
                var slots = rows.lines().map(String::strip).filter(row -> !row.isEmpty() && !row.startsWith("#")).toList();
                int slot = slots.indexOf("administrator_just_dodge");
                if (slot < 0 || slot >= 170 || slots.lastIndexOf("administrator_just_dodge") != slot) return -1;
                return slot * 4 + 2; // cast, trail, impact, area
            }
        } catch (IOException | RuntimeException invalid) {
            ServerExceptions.report("JustDodgeSprite#readImpactStyle", invalid);
            return -1;
        }
    }

    private record Sprite(Entity entity, Player source, Instance world, Pos point, ArrayList<Player> viewers, long started) {}
}
