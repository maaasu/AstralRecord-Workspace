package dev.astralrecord.server.feature.challenge.boss;

import dev.astralrecord.server.feature.mob.CombatMob;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.entity.Player;

/** 挑戦ボスのHPと、このバーを表示中の参加者を保持する。 */
public final class ChallengeBossHealth {
    private final Set<Player> viewers = new HashSet<>();
    private BossBar bar;
    private CombatMob boss;
    private double previousHealth;
    private double previousMaximum;

    public boolean present() {
        return bar != null;
    }

    public void update(CombatMob currentBoss, Collection<Player> members, Predicate<Player> canSee) {
        boolean switched = boss != currentBoss;
        if (switched) {
            clear();
            boss = currentBoss;
            boss.showHealthInBossBar();
            bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        }
        double current = currentBoss.currentHealth();
        double maximum = currentBoss.maximumHealth();
        if (switched || Double.compare(current, previousHealth) != 0 || Double.compare(maximum, previousMaximum) != 0) {
            updateHealth(current, maximum);
        }
        var visible = new HashSet<Player>();
        for (Player player : members) {
            if (canSee.test(player)) visible.add(player);
        }
        viewers.removeIf(player -> {
            if (visible.contains(player)) return false;
            if (player.isOnline()) player.hideBossBar(bar);
            return true;
        });
        for (Player player : visible) {
            if (viewers.add(player)) player.showBossBar(bar);
        }
    }

    private void updateHealth(double current, double maximum) {
        previousHealth = current;
        previousMaximum = maximum;
        float progress = maximum > 0 && Double.isFinite(maximum) && Double.isFinite(current)
                ? (float) Math.clamp(current / maximum, 0d, 1d) : 0f;
        bar.name(boss.displayName()
                .append(Component.text(" | ", NamedTextColor.GRAY))
                .append(Component.text("HP: ", NamedTextColor.RED))
                .append(Component.text(Math.max(0L, (long) Math.ceil(current)), NamedTextColor.WHITE))
                .append(Component.text("/", NamedTextColor.GRAY))
                .append(Component.text(Math.max(1L, (long) Math.ceil(maximum)), NamedTextColor.WHITE)));
        bar.progress(progress);
    }

    public void remove(Player player) {
        if (viewers.remove(player) && player.isOnline()) player.hideBossBar(bar);
    }

    public void clear() {
        for (Player player : viewers) if (player.isOnline()) player.hideBossBar(bar);
        viewers.clear();
        bar = null;
        boss = null;
    }
}
