package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.shared.portal.PortalEntity;
import dev.astralrecord.server.shared.portal.PortalStepConfig;
import dev.astralrecord.server.shared.portal.PortalVisualSpec;
import dev.astralrecord.server.shared.portal.PortalVisualSpec.JavaFallback;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/**
 * ステラシード初期広場に配置する拠点帰還ゲート（共通 {@link PortalEntity} ラッパー）。
 */
final class StellaHubReturnPortal {
    private static final int TICK_INTERVAL = 5;
    private static final int RETURN_GRACE_TICKS = 20;
    private static final long RETURN_COOLDOWN_NANOS = 2_000_000_000L;
    private static final double RETURN_STEP_RADIUS = 1.25;
    private static final double RETURN_LEAVE_RADIUS = 2.0;

    private static final Component LABEL_TEXT = Component.text("拠点へ帰還", NamedTextColor.AQUA, TextDecoration.BOLD)
            .append(Component.newline())
            .append(Component.text("触れる / クリックで戻る", NamedTextColor.GRAY));

    private static final PortalVisualSpec VISUAL_SPEC = new PortalVisualSpec(
            Material.LIGHT_BLUE_STAINED_GLASS,
            StellaSeedWorlds.PORTAL_ITEM_MODEL,
            true,
            true,
            0,
            null,
            0,
            null,
            JavaFallback.floatingBillboard(Material.AMETHYST_CLUSTER, 1.4, new Vec(1.1, 1.1, 1.1)),
            StellaSeedWorlds.BEDROCK_PORTAL_MARKER,
            0L,
            true,
            0,
            Material.AMETHYST_CLUSTER,
            1.25,
            3.35,
            true,
            null,
            null,
            260,
            null,
            2.0f,
            2.8f,
            true,
            false);

    private static final PortalStepConfig STEP_CONFIG = PortalStepConfig.standard(
            RETURN_STEP_RADIUS,
            RETURN_LEAVE_RADIUS,
            RETURN_COOLDOWN_NANOS);

    private final PortalEntity portal;
    private int ageTicks;

    StellaHubReturnPortal(
            InstanceContainer instance,
            Pos origin,
            Predicate<Player> javaPackReady,
            UUID ownerUserId) {
        this.portal = new PortalEntity(
                instance,
                origin,
                VISUAL_SPEC,
                STEP_CONFIG,
                javaPackReady,
                viewer -> LABEL_TEXT,
                "StellaSeedWorlds#ReturnPortal:" + ownerUserId);
    }

    boolean matchesInteraction(Entity target) {
        return portal.matchesInteraction(target);
    }

    void markInitiallyInside(UUID playerId) {
        portal.markExcluded(playerId);
    }

    boolean tryClaimReturn(UUID playerId) {
        if (!portal.tryClaimCooldown(playerId)) return false;
        portal.markExcluded(playerId);
        return true;
    }

    void hide(Player viewer, boolean sendDestroy) {
        portal.hideViewer(viewer, sendDestroy);
    }

    void forget(Player viewer, boolean sendDestroy) {
        portal.forgetPlayer(viewer, sendDestroy);
    }

    void mountInteraction(Set<Entity> registry) {
        portal.mountInteraction(registry::add, registry::remove);
    }

    void tick(Set<Player> players, Consumer<Player> onReturnTriggered) {
        List<Player> toReturn = null;
        synchronized (this) {
            ageTicks += TICK_INTERVAL;
            Set<Player> active = new HashSet<>();
            for (Player player : players) {
                if (!player.isOnline() || player.isRemoved() || player.isDead()) continue;
                active.add(player);
            }
            portal.syncViewers(active, false, false);
            boolean graceElapsed = ageTicks >= RETURN_GRACE_TICKS;
            for (Player viewer : active) {
                if (portal.shouldStepIn(viewer, graceElapsed)) {
                    if (toReturn == null) toReturn = new ArrayList<>(2);
                    toReturn.add(viewer);
                }
            }
            if (portal.hasViewers()) {
                Pos origin = portal.origin();
                Pos center = origin.add(0, 1.45, 0);
                var rod = new ParticlePacket(Particle.END_ROD, center, new Vec(0.75, 1.0, 0.75), 0.014f, 3);
                var glow = new ParticlePacket(Particle.GLOW, center, new Vec(0.65, 0.95, 0.65), 0.018f, 4);
                var enchant = new ParticlePacket(Particle.ENCHANT, center.add(0, 0.25, 0), new Vec(0.85, 0.95, 0.85), 0.35f, 4);
                for (Player viewer : portal.currentViewers()) {
                    if (viewer.isOnline() && viewer.getInstance() == portal.instance()) {
                        viewer.sendPackets(rod, glow, enchant);
                    }
                }
            }
        }
        if (toReturn != null) {
            for (Player viewer : toReturn) {
                onReturnTriggered.accept(viewer);
            }
        }
    }

    void destroyAll() {
        portal.destroy();
    }
}
