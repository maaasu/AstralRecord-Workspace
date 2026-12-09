package dev.astralrecord.server.feature.player;

import dev.astralrecord.server.shared.gui.InputSeat;
import java.util.function.Predicate;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityPose;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.entity.EntityTeleportEvent;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerGameModeChangeEvent;
import net.minestom.server.event.player.PlayerInputEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.chunk.ChunkUtils;

/** 足場を離れてから次に着地するまで、ジャンプの再押下を一度受け付ける。 */
public final class DoubleJump {
    private static final Tag<Long> READY_AT = Tag.Transient("astralrecord.double_jump_ready");
    private static final int TAKEOFF_DELAY_TICKS = 4;
    private static final Vec FOOT_PROBE = new Vec(0, -0.05, 0);
    private static final Vec CLOUD_SPREAD = new Vec(0.18, 0.05, 0.18);
    private static final Sound JUMP_SOUND = Sound.sound(SoundEvent.ENTITY_HORSE_JUMP, Sound.Source.PLAYER, 0.55f, 1.08f);

    private final Predicate<Player> playing;
    private final Predicate<Player> movementBlocked;

    public DoubleJump(Predicate<Player> playing, Predicate<Player> movementBlocked) {
        this.playing = playing;
        this.movementBlocked = movementBlocked;
    }

    public void register(EventNode<Event> events) {
        events.addListener(PlayerInputEvent.class, event -> {
            if (event.hasPressedJumpKey() && !InputSeat.active(event.getPlayer())) jump(event.getPlayer());
        });
        events.addListener(PlayerMoveEvent.class, this::move);
        events.addListener(PlayerTickEvent.class, event -> {
            Player player = event.getPlayer();
            if (player.getTag(READY_AT) != null && (player.isOnGround() || !canMove(player))) reset(player);
        });
        events.addListener(PlayerDeathEvent.class, event -> reset(event.getPlayer()));
        events.addListener(PlayerDisconnectEvent.class, event -> reset(event.getPlayer()));
        events.addListener(PlayerGameModeChangeEvent.class, event -> {
            if (!event.isCancelled()) reset(event.getPlayer());
        });
        events.addListener(EntityTeleportEvent.class, event -> {
            if (event.getEntity() instanceof Player player) reset(player);
        });
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) reset(player);
        });
    }

    public static void reset(Player player) {
        player.removeTag(READY_AT);
    }

    private void move(PlayerMoveEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        if (event.isOnGround()) {
            reset(player);
        } else if (player.isOnGround() && !event.getNewPosition().samePoint(player.getPosition())
                && canMove(player) && supported(player)) {
            int delay = player.inputs().jump() ? TAKEOFF_DELAY_TICKS : 0;
            player.setTag(READY_AT, player.getAliveTicks() + delay);
        }
    }

    private void jump(Player player) {
        Long readyAt = player.getTag(READY_AT);
        if (readyAt == null || player.getAliveTicks() < readyAt || player.isOnGround()
                || !canMove(player) || movementBlocked.test(player) || supported(player)) return;

        reset(player);
        double tickRate = ServerProperties.SERVER_TICKS_PER_SECOND.get();
        Vec forward = player.getPosition().withPitch(0).direction();
        Vec velocity = player.getVelocity();
        player.setVelocity(velocity.mul(0.6).add(forward.mul(0.30 * tickRate))
                .withY(Math.max(velocity.y(), 0) + 0.55 * tickRate));
        player.playSound(JUMP_SOUND, player.getPosition());
        player.sendPacketToViewersAndSelf(new ParticlePacket(
                Particle.CLOUD, player.getPosition().add(0, 0.2, 0), CLOUD_SPREAD, 0, 8));
    }

    private boolean canMove(Player player) {
        if (!playing.test(player) || !player.isOnline() || !player.isActive() || player.isDead()
                || player.getInstance() == null || !ChunkUtils.isLoaded(player.getChunk())
                || player.getGameMode() == GameMode.SPECTATOR || player.isFlying() || player.isFlyingWithElytra()
                || player.getPose() == EntityPose.SWIMMING || player.getVehicle() != null) return false;
        var block = player.getInstance().getBlock(player.getPosition());
        return !block.liquid() && !"true".equals(block.getProperty("waterlogged"));
    }

    private static boolean supported(Player player) {
        return CollisionUtils.handlePhysics(player, FOOT_PROBE).collisionY();
    }
}
