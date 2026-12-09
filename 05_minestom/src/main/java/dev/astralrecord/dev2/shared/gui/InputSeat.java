package dev.astralrecord.dev2.shared.gui;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.entity.EntityUtils;

/**
 * 画面のパネルを W A S D・スペース・スニークで操作する間、見えない座席に乗せて移動とジャンプを止める。
 * 乗っている間もクライアントはキー入力を送り続け、スニークでは降りない（降ろすのはサーバー）。
 * 他の機能は {@link #active(Player)} でキー入力の横取り中かを確かめ、同じ入力で動かないようにする。
 * 降ろした後も同じ tick の入力処理が終わるまでは横取り中として扱い、閉じるときのキーで他の機能が動かないようにする。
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
        taken.seat.setInstance(instance, taken.origin.add(0, lift, 0)).thenRun(() -> player.scheduler().scheduleNextTick(() -> {
            if (!taken.released && player.isOnline() && player.getInstance() == instance && player.getVehicle() == null)
                taken.seat.addPassenger(player);
            else if (taken.released && !taken.seat.isRemoved()) taken.seat.remove();
        }));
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
        if (released) return;
        released = true;
        boolean riding = player.getVehicle() == seat;
        if (riding) seat.removePassenger(player);
        if (!seat.isRemoved()) seat.remove();
        if (riding && player.isOnline() && player.getInstance() == instance) {
            var now = player.getPosition();
            player.teleport(origin.withView(now.yaw(), now.pitch()));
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
