package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.shared.portal.PortalEntity;
import dev.astralrecord.server.shared.portal.PortalStepConfig;
import dev.astralrecord.server.shared.portal.PortalVisualSpec;
import dev.astralrecord.server.shared.portal.PortalVisualSpec.JavaFallback;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.color.Color;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/**
 * 挑戦マップ内に配置する撤退・ボス広場転送・クリア帰還ゲート（共通 {@link PortalEntity} ラッパー）。
 */
final class StellaChallengePortal {
    private static final double PORTAL_STEP_RADIUS_SQUARED = 1.35 * 1.35;
    private static final double PORTAL_LEAVE_RADIUS_SQUARED = 2.2 * 2.2;
    private static final int PORTAL_GRACE_TICKS = 25;

    private static final PortalStepConfig STEP_CONFIG = new PortalStepConfig(
            PORTAL_STEP_RADIUS_SQUARED,
            PORTAL_LEAVE_RADIUS_SQUARED,
            -0.5,
            2.6,
            -Double.MAX_VALUE,
            Double.MAX_VALUE,
            true,
            false,
            0.0,
            0.0,
            0.0,
            0L);

    enum Kind {
        EXIT_ENTRY(
                Material.LIGHT_BLUE_STAINED_GLASS,
                Material.AMETHYST_CLUSTER,
                0x66EEFF,
                Component.text("撤退ゲート", NamedTextColor.AQUA, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("ステラシードへ戻る", NamedTextColor.GRAY))),
        BOSS_ENTRY(
                Material.AMETHYST_BLOCK,
                Material.ENDER_PEARL,
                0xD580FF,
                Component.text("ボス広場へ転送", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("触れるとボス戦へ合流します", NamedTextColor.GRAY))),
        CLEAR_RETURN(
                Material.GOLD_BLOCK,
                Material.NETHER_STAR,
                0xFFD966,
                Component.text("帰還ゲート（クリア）", NamedTextColor.GOLD, TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("触れるとステラシードへ戻ります", NamedTextColor.AQUA)));

        final PortalVisualSpec visualSpec;
        final int particleRgb;
        final Component label;

        Kind(Material javaFallbackMat, Material bedrockFallbackMat, int particleRgb, Component label) {
            this.particleRgb = particleRgb;
            this.label = label;
            this.visualSpec = new PortalVisualSpec(
                    Material.LIGHT_BLUE_STAINED_GLASS,
                    StellaSeedWorlds.PORTAL_ITEM_MODEL,
                    true,
                    false,
                    0,
                    null,
                    0,
                    null,
                    JavaFallback.fixedFrame(javaFallbackMat, true, false),
                    StellaSeedWorlds.BEDROCK_PORTAL_MARKER,
                    0L,
                    false,
                    0,
                    bedrockFallbackMat,
                    1.25,
                    3.45,
                    false,
                    0x5504101C,
                    false,
                    200,
                    2.0f,
                    2.4f,
                    3.2f,
                    true,
                    false);
        }
    }

    final Pos origin;
    final Kind kind;
    private final PortalEntity portal;

    StellaChallengePortal(
            InstanceContainer instance,
            Pos origin,
            Kind kind,
            Predicate<Player> javaPackReady,
            UUID runToken) {
        this.origin = origin;
        this.kind = kind;
        this.portal = new PortalEntity(
                instance,
                origin,
                kind.visualSpec,
                STEP_CONFIG,
                javaPackReady,
                viewer -> kind.label,
                "StellaSeedChallenges#RunPortal:" + runToken + ":" + kind.name());
    }

    void mountInteraction(Set<Entity> registry) {
        portal.mountInteraction(registry::add, registry::remove);
    }

    boolean matchesInteraction(Entity target) {
        return portal.matchesInteraction(target);
    }

    void markExcluded(UUID playerId) {
        portal.markExcluded(playerId);
    }

    void tick(
            List<Player> players,
            int runTicks,
            ToIntFunction<UUID> enteredAtLookup,
            Consumer<Player> onStepTrigger) {
        Set<Player> active = new HashSet<>();
        for (Player player : players) {
            if (player.isOnline() && !player.isRemoved()) {
                active.add(player);
            }
        }
        portal.syncViewers(active, false, false);
        for (Player player : active) {
            int enteredAt = enteredAtLookup.applyAsInt(player.getUuid());
            boolean graceElapsed = kind != Kind.EXIT_ENTRY || (runTicks - enteredAt >= PORTAL_GRACE_TICKS);
            if (portal.shouldStepIn(player, graceElapsed)) {
                onStepTrigger.accept(player);
            }
        }
        emitParticles(players, runTicks);
    }

    void forget(Player player) {
        portal.forgetPlayer(player, true);
    }

    void destroyAll() {
        portal.destroy();
    }

    private void emitParticles(List<Player> players, int tick) {
        if (players.isEmpty()) return;
        double angle = (tick * 0.25) % (Math.PI * 2.0);
        double x = origin.x() + Math.cos(angle) * 1.15;
        double z = origin.z() + Math.sin(angle) * 1.15;
        double y = origin.y() + 0.4 + ((tick % 40) / 40.0) * 2.4;
        Particle dust = Particle.DUST.withProperties(new Color(kind.particleRgb), 1.0f);
        ServerPacket p1 = new ParticlePacket(dust, false, false, x, y, z, 0.1f, 0.15f, 0.1f, 0.0f, 3);
        ServerPacket p2 = new ParticlePacket(Particle.END_ROD, false, false,
                origin.x(), origin.y() + 1.5, origin.z(), 0.45f, 0.9f, 0.45f, 0.01f, 2);
        for (Player player : players) {
            if (player.isOnline()) {
                player.sendPacket(p1);
                player.sendPacket(p2);
            }
        }
    }
}
