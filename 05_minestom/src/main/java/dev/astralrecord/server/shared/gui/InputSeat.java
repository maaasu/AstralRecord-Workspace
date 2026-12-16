package dev.astralrecord.server.shared.gui;

import dev.astralrecord.server.ServerExceptions;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientHeldItemChangePacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPickItemFromBlockPacket;
import net.minestom.server.network.packet.client.play.ClientPickItemFromEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;
import net.minestom.server.network.packet.server.play.HeldItemChangePacket;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.entity.EntityUtils;

/**
 * 画面のパネルを W A S D・スペース・スニークで操作する間、見えない座席に乗せて移動とジャンプを止める。
 * 乗っている間もクライアントはキー入力を送り続け、スニークでは降りない（降ろすのはサーバー）。
 * 他の機能は {@link #active(Player)} でキー入力の横取り中かを確かめ、同じ入力で動かないようにする。
 * 降ろした後も同じ tick の入力処理が終わるまでは横取り中として扱い、閉じるときのキーで他の機能が動かないようにする。
 * 乗っている間は、移動キー以外の操作（攻撃・アイテムの使用・持ち替え・捨てる・F キー）をパケットの段階で止める。
 */
public final class InputSeat {
    private static final Tag<InputSeat> TAG = Tag.Transient("astralrecord.input_seat");

    private final Player player;
    private final Instance instance;
    private final Pos origin;
    private final Entity seat = new Entity(EntityType.ITEM_DISPLAY);
    private boolean released;

    private InputSeat(Player player, Instance instance, Pos origin) {
        this.player = player;
        this.instance = instance;
        this.origin = origin;
        seat.setNoGravity(true);
    }

    /** @return キー入力をパネルの操作に使っている間 true */
    public static boolean active(Player player) {
        return player.hasTag(TAG);
    }

    /**
     * 横取り中の攻撃・アイテムの使用・持ち替え・捨てる・F キーを止める。チェスト画面を開いている間と同じく、どの機能にも届けない。
     * 生のパケットで入力を扱う機能より前に登録する。クライアントが先に反映した表示は送り直して戻す。
     */
    public static void registerPacketGate() {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerPacketEvent.class, event -> {
            var player = event.getPlayer();
            if (!active(player)) return;
            switch (event.getPacket()) {
                case ClientPlayerActionPacket action -> {
                    event.setCancelled(true);
                    switch (action.status()) {
                        case STARTED_DIGGING, CHANGED_DIGGING_DIRECTION, CANCELLED_DIGGING, FINISHED_DIGGING ->
                                restoreBlock(player, action);
                        // 捨てたアイテムはクライアントの所持品から先に消えるため、送り直して戻す。
                        case DROP_ITEM, DROP_ITEM_STACK -> player.getInventory().update();
                        default -> { }
                    }
                }
                // クライアントは使用・設置を先に反映する（防具の着用、置いた分の個数）ため、所持品も送り直す。
                case ClientUseItemPacket use -> {
                    event.setCancelled(true);
                    player.sendPacket(new AcknowledgeBlockChangePacket(use.sequence()));
                    player.getInventory().update();
                }
                case ClientPlayerBlockPlacementPacket place -> {
                    event.setCancelled(true);
                    player.sendPacket(new AcknowledgeBlockChangePacket(place.sequence()));
                    player.getInventory().update();
                }
                case ClientHeldItemChangePacket ignored -> {
                    event.setCancelled(true);
                    // クライアントは選んだ欄へ先に切り替えるため、サーバーの欄へ戻す。
                    player.sendPacket(new HeldItemChangePacket(player.getHeldSlot()));
                }
                case ClientInteractEntityPacket ignored -> event.setCancelled(true);
                case ClientPunchPacket ignored -> event.setCancelled(true);
                case ClientAttackPacket ignored -> event.setCancelled(true);
                case ClientPickItemFromBlockPacket ignored -> event.setCancelled(true);
                case ClientPickItemFromEntityPacket ignored -> event.setCancelled(true);
                default -> { }
            }
        });
    }

    private static void restoreBlock(Player player, ClientPlayerActionPacket action) {
        var instance = player.getInstance();
        var position = action.blockPosition();
        if (instance != null && player.getPosition().distanceSquared(position) <= 64d) {
            var chunk = instance.getChunkAt(position);
            if (chunk != null && chunk.isLoaded()) player.sendPacket(new BlockChangePacket(position, instance.getBlock(position)));
        }
        player.sendPacket(new AcknowledgeBlockChangePacket(action.sequence()));
    }

    /** @return 座席に乗せた結果。ワールドにいない場合は null */
    public static InputSeat take(Player player) {
        var current = player.getTag(TAG);
        if (current != null && !current.released) return current;
        var instance = player.getInstance();
        if (instance == null) return null;
        var taken = new InputSeat(player, instance, player.getPosition());
        player.setTag(TAG, taken);
        // 乗ると乗車位置の分だけ沈むため、座席を持ち上げて立っていた高さに座らせる。
        double lift = -EntityUtils.getPassengerPositionOffset(taken.seat, player, 0).y();
        ServerExceptions.observe(
                "InputSeat#take",
                taken.seat.setInstance(instance, taken.origin.add(0, lift, 0)).thenRun(() -> player.scheduler().scheduleNextTick(() -> {
                    if (!taken.released && player.isOnline() && player.getInstance() == instance && player.getVehicle() == null)
                        taken.seat.addPassenger(player);
                    else if (taken.released && !taken.seat.isRemoved()) taken.seat.remove();
                })));
        return taken;
    }

    /** @return 座席がまだ使える（同じワールドにいて、座席が残っている）場合 true */
    public boolean intact() {
        return !released && player.getTag(TAG) == this && player.isOnline() && player.getInstance() == instance
                && !seat.isRemoved() && (player.getVehicle() == null || player.getVehicle() == seat);
    }

    /** @return 座席に乗っている場合 true */
    public boolean riding() {
        return player.getVehicle() == seat;
    }

    /** 座席から降ろし、乗る前の位置へ戻す。向きは今の向きを保つ。 */
    public void release() {
        release(true);
    }

    /**
     * 座席から降ろす。
     *
     * @param restore 乗る前の位置へ戻す場合 true。他の機能が移動させる直前に降ろす場合は false にし、その移動先を優先する
     */
    public void release(boolean restore) {
        if (released) return;
        released = true;
        boolean riding = player.getVehicle() == seat;
        if (riding) seat.removePassenger(player);
        if (!seat.isRemoved()) seat.remove();
        if (restore && riding && player.isOnline() && player.getInstance() == instance) {
            var now = player.getPosition();
            ServerExceptions.observe("InputSeat#release", player.teleport(origin.withView(now.yaw(), now.pitch())));
        }
        if (!player.isOnline()) {
            if (player.getTag(TAG) == this) player.removeTag(TAG);
            return;
        }
        player.scheduler().scheduleNextTick(() -> {
            if (player.getTag(TAG) == this) player.removeTag(TAG);
        });
    }
}
