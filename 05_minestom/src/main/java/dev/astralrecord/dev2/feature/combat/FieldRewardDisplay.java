package dev.astralrecord.dev2.feature.combat;

import java.util.ArrayDeque;

import net.kyori.adventure.text.Component;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.time.TimeUnit;

/** 報酬を受けたプレイヤーのみに見せる短命な表示。データ保存は行わない。 */
public final class FieldRewardDisplay {
    private static final int MAX_DISPLAYS = 4;
    private static final Tag<ArrayDeque<Entity>> DISPLAYS = Tag.Transient("astralrecord:field_reward_displays");

    private FieldRewardDisplay() {}

    public static boolean show(Player player, Instance scene, Pos death, Component text) {
        var anchor = death.add(0, 1.9, 0);
        if (!player.isOnline() || player.isDead() || scene == null || player.getInstance() != scene
                || !scene.isChunkLoaded(anchor) || player.getPosition().distanceSquared(anchor) > 48 * 48) return false;
        var owned = player.getTag(DISPLAYS);
        if (owned == null) {
            owned = new ArrayDeque<>();
            player.setTag(DISPLAYS, owned);
        }
        owned.removeIf(Entity::isRemoved);
        if (owned.size() >= MAX_DISPLAYS) owned.removeFirst().remove();
        var display = new Entity(EntityType.TEXT_DISPLAY);
        display.setNoGravity(true);
        display.setHasPhysics(false);
        display.setAutoViewEntities(false);
        display.updateViewableRule(viewer -> viewer == player && player.getInstance() == scene);
        display.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(text);
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setSeeThrough(false);
            meta.setShadow(true);
            meta.setBrightness(15, 15);
        });
        owned.addLast(display);
        display.setInstance(scene, anchor).whenComplete((ignored, failed) -> {
            if (failed != null || !player.isOnline() || player.getInstance() != scene) display.remove();
            else display.scheduleRemove(120, TimeUnit.SERVER_TICK);
        });
        return true;
    }

    public static void clear(Player player) {
        var displays = player.getTag(DISPLAYS);
        if (displays == null) return;
        player.removeTag(DISPLAYS);
        displays.forEach(Entity::remove);
    }
}
