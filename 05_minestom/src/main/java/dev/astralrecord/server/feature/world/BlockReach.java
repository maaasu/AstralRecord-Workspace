package dev.astralrecord.server.feature.world;

import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.attribute.AttributeModifier;
import net.minestom.server.entity.attribute.AttributeOperation;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.utils.chunk.ChunkUtils;

/** 通常のブロック操作と、アクションリングなどのアイテム使用を分ける。 */
public final class BlockReach {
    private static final Attribute RANGE = Attribute.BLOCK_INTERACTION_RANGE;
    private static final AttributeModifier RESTRICTION = new AttributeModifier(
            Key.key("astralrecord", "block_reach_restriction"), -1, AttributeOperation.ADD_MULTIPLIED_TOTAL);
    private static final BoundingBox RAY = new BoundingBox(0, 0, 0);
    private static final double HIT_MARGIN = 0.00001;

    private BlockReach() {}

    /** ブロック入力を使う各機能より前に登録する。 */
    public static void registerPacketLimit() {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerPacketEvent.class, event -> {
            Player player = event.getPlayer();
            if (player.getGameMode() == GameMode.CREATIVE
                    || !(event.getPacket() instanceof ClientPlayerBlockPlacementPacket place)
                    || inRange(player, place.blockPosition())) return;
            event.setCancelled(true);
            player.sendPacket(new AcknowledgeBlockChangePacket(place.sequence()));
        });
    }

    public static void register(Predicate<Player> needsBlockReach) {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerSpawnEvent.class, event -> sync(event.getPlayer(), needsBlockReach));
        events.addListener(PlayerTickEvent.class, event -> sync(event.getPlayer(), needsBlockReach));

        // 独自操作の処理後にブロックを保護する。キャンセルだけならアイテム使用は処理される。
        var protection = EventNode.all("block-reach-protection").setPriority(Integer.MAX_VALUE);
        protection.addListener(PlayerBlockInteractEvent.class, event -> {
            if (event.getPlayer().getGameMode() != GameMode.CREATIVE) event.setCancelled(true);
        });
        protection.addListener(PlayerBlockPlaceEvent.class, event -> {
            if (event.getPlayer().getGameMode() != GameMode.CREATIVE) event.setCancelled(true);
        });
        events.addChild(protection);
    }

    private static void sync(Player player, Predicate<Player> needsBlockReach) {
        GameMode mode = player.getGameMode();
        // Geyser はこの属性で右クリックの転送を制限するため、統合版はサーバー側だけで制限する。
        boolean restricted = mode != GameMode.CREATIVE && !BedrockInventoryBridge.isBedrock(player)
                && (mode == GameMode.SPECTATOR || !needsBlockReach.test(player));
        var attribute = player.getAttribute(RANGE);
        if (restricted == attribute.modifiers().contains(RESTRICTION)) return;
        if (restricted) attribute.addModifier(RESTRICTION);
        else attribute.removeModifier(RESTRICTION.id());
    }

    /** ブロック座標の中心ではなく、目からブロックの最近点までを測る。 */
    public static boolean inRange(Player player, Point block) {
        return inRange(player, block, 0);
    }

    /** 接近中のクライアント制限を早めに解くため、通常のリーチに余裕を加えた距離を測る。 */
    public static boolean inRange(Player player, Point block, double margin) {
        var eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        int x = block.blockX(), y = block.blockY(), z = block.blockZ();
        double reach = RANGE.defaultValue() + Math.max(0, margin);
        return eye.distanceSquared(Math.clamp(eye.x(), x, (double) x + 1),
                Math.clamp(eye.y(), y, (double) y + 1),
                Math.clamp(eye.z(), z, (double) z + 1)) <= reach * reach;
    }

    /** 統合版の非フルブロック（チェスト等）では cursorPosition がずれるため、中心への視線判定へ緩める。 */
    public static boolean canInteractBlock(Player player, Point block, Point cursor) {
        if (!BedrockInventoryBridge.isBedrock(player)) return isVisibleClick(player, block, cursor);
        return isVisibleBlock(player, block);
    }

    /** 左クリック／タップや統合版でのブロック操作向けに、リーチ内かつ目からブロック中心へ遮蔽物がないかを確認する。 */
    public static boolean isVisibleBlock(Player player, Point block) {
        if (!inRange(player, block, BedrockInventoryBridge.isBedrock(player) ? 1.0 : 0.0)) return false;
        var instance = player.getInstance();
        var eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        var chunk = instance == null ? null : instance.getChunkAt(eye);
        if (!ChunkUtils.isLoaded(chunk)) return false;
        Vec center = new Vec(block.blockX() + 0.5, block.blockY() + 0.5, block.blockZ() + 0.5);
        Vec ray = center.sub(eye);
        double distance = ray.length();
        if (distance <= 0.0001) return true;
        // 距離の上限は上の inRange（ブロック最近点基準）で判定済み。ここは遮蔽物確認のみ行う。
        var trace = CollisionUtils.handlePhysics(instance, chunk, RAY, eye,
                ray.mul((distance + HIT_MARGIN) / distance), null, true);
        for (Point hit : trace.collisionShapePositions()) {
            if (hit != null && hit.sameBlock(block)) return true;
        }
        return false;
    }

    /** 視点の更新順に依存せず、目とクリック点の間に別のブロックがないかを確認する。 */
    public static boolean isVisibleClick(Player player, Point block, Point cursor) {
        if (!unitCoordinate(cursor.x()) || !unitCoordinate(cursor.y()) || !unitCoordinate(cursor.z())) return false;
        var instance = player.getInstance();
        var eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        var chunk = instance == null ? null : instance.getChunkAt(eye);
        if (!ChunkUtils.isLoaded(chunk)) return false;
        Vec ray = new Vec(block.blockX() + cursor.x(), block.blockY() + cursor.y(), block.blockZ() + cursor.z())
                .sub(eye);
        double distance = ray.length();
        if (!(distance > 0 && distance <= RANGE.defaultValue() + HIT_MARGIN)) return false;
        // ブロック面で止まるクリック点から、衝突判定用にわずかに先まで伸ばす。
        var trace = CollisionUtils.handlePhysics(instance, chunk, RAY, eye,
                ray.mul((distance + HIT_MARGIN) / distance), null, true);
        for (Point hit : trace.collisionShapePositions()) {
            if (hit != null && hit.sameBlock(block)) return true;
        }
        return false;
    }

    private static boolean unitCoordinate(double value) {
        return value >= 0 && value <= 1;
    }
}
