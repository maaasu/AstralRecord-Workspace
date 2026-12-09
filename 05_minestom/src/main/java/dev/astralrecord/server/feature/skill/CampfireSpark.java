package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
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
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.timer.TaskSchedule;

/** パック対応者だけに、ワールドへ登録しない回復用の光点を送る。 */
final class CampfireSpark {
    private static final Component GLYPH = Component.text("\uE000").font(Key.key("astralrecord", "campfire_recovery"));

    private CampfireSpark() {}

    static void show(Player source, Instance world, Pos center, List<Player> viewers, Predicate<Player> packReady) {
        var visible = new java.util.ArrayList<Player>();
        for (var viewer : viewers) if (eligible(viewer, source, world, center, packReady)) visible.add(viewer);
        if (visible.isEmpty()) return;
        var display = new Entity(EntityType.TEXT_DISPLAY);
        display.setNoGravity(true);
        display.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setBrightness(15, 15);
            meta.setScale(new Vec(.625d));
            meta.setPosRotInterpolationDuration(10);
            meta.setText(GLYPH);
        });
        int id = display.getEntityId();
        var spawn = new SpawnEntityPacket(id, UUID.randomUUID(), EntityType.TEXT_DISPLAY, center, 0, 0, Vec.ZERO);
        var metadata = display.getMetadataPacket();
        var destroy = new DestroyEntitiesPacket(id);
        // 送信後のライフサイクルはプレイヤーの詠唱や接続状態に依存させない。
        var scheduler = MinecraftServer.getSchedulerManager();
        scheduler.scheduleTask(() -> {
            var rise = new EntityTeleportPacket(id, center.add(0, .42d, 0), Vec.ZERO, 0, false);
            visible.removeIf(viewer -> {
                if (!playing(viewer)) return true;
                if (eligible(viewer, source, world, center, packReady)) {
                    viewer.sendPacket(rise);
                    return false;
                }
                viewer.sendPacket(destroy);
                return true;
            });
        }, TaskSchedule.tick(2), TaskSchedule.stop());
        scheduler.scheduleTask(() -> {
            for (var viewer : visible) if (playing(viewer)) viewer.sendPacket(destroy);
            visible.clear();
        }, TaskSchedule.tick(14), TaskSchedule.stop());
        for (var viewer : visible) {
            viewer.sendPacket(spawn);
            viewer.sendPacket(metadata);
        }
    }

    private static boolean eligible(Player viewer, Player source, Instance world, Pos center, Predicate<Player> packReady) {
        return playing(viewer) && source.getInstance() == world && viewer.getInstance() == world
                && viewer.getPosition().distanceSquared(center) <= 144d
                && (viewer == source || source.getViewers().contains(viewer)) && packReady.test(viewer)
                && !"OFF".equals(PlayerSettings.value(viewer, PlayerSettingKey.PARTICLE_DENSITY));
    }

    private static boolean playing(Player viewer) {
        return viewer.isOnline() && viewer.getPlayerConnection().getServerState() == ConnectionState.PLAY;
    }
}
