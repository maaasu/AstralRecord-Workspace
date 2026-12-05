package dev.astralrecord.dev2.feature.mob;

import dev.astralrecord.dev2.feature.combat.CombatDefense;
import java.util.Comparator;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;

/** 配置から出現し、自身のtickで追跡と通常攻撃を行う戦闘Mob。 */
public final class CombatMob extends EntityCreature {
    private static final int PATH_INTERVAL = 20;
    private static final int SEARCH_INTERVAL = 10;

    private final MobMaster.Definition definition;
    private final Pos home;
    private final Predicate<Player> eligible;
    private final Function<Player, CombatDefense> playerDefense;
    private long nextPath;
    private long nextAttack;
    private long displayedHealth = -1;

    CombatMob(MobMaster.Definition definition, Pos home, Predicate<Player> eligible,
              Function<Player, CombatDefense> playerDefense) {
        super(definition.type());
        this.definition = definition;
        this.home = home;
        this.eligible = eligible;
        this.playerDefense = playerDefense;
        getAttribute(Attribute.MAX_HEALTH).setBaseValue(Math.min(definition.health(), Attribute.MAX_HEALTH.maxValue()));
        getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(.23d * definition.behavior().speed() / 100d);
        setCustomNameVisible(true);
        heal();
    }

    public String mobId() { return definition.id(); }
    public int mobLevel() { return definition.level(); }
    public Component displayName() { return definition.name(); }
    public CombatDefense defense() { return definition.defense(); }

    public void retaliateAgainst(Player player) {
        if (!inCombat() && canTarget(player, definition.behavior().deaggro())) setTarget(player);
    }

    boolean inCombat() {
        return getTarget() instanceof Player player && canTarget(player, definition.behavior().deaggro());
    }

    @Override
    public void setHealth(float health) {
        super.setHealth(health);
        if (definition == null) return;
        long current = (long) Math.ceil(getHealth());
        if (current == displayedHealth) return;
        displayedHealth = current;
        long maximum = (long) Math.ceil(getAttributeValue(Attribute.MAX_HEALTH));
        setCustomName(displayName().append(Component.text("  HP " + current + "/" + maximum, NamedTextColor.RED)));
    }

    @Override
    public void update(long time) {
        super.update(time);
        if (isDead() || getInstance() == null) return;
        var behavior = definition.behavior();
        long tick = getAliveTicks();
        Player target = getTarget() instanceof Player player && canTarget(player, behavior.deaggro()) ? player : null;
        if (target == null && !behavior.retaliateOnly() && behavior.aggro() > 0d
                && tick % SEARCH_INTERVAL == Math.floorMod(getEntityId(), SEARCH_INTERVAL)) {
            target = getInstance().getPlayers().stream().filter(player -> canTarget(player, behavior.aggro()))
                    .min(Comparator.comparingDouble(player -> getPosition().distanceSquared(player.getPosition())))
                    .orElse(null);
        }
        setTarget(target);
        if (target == null) {
            if (tick >= nextPath && getPosition().distanceSquared(home) > 1d) follow(home, .5d, tick);
            return;
        }

        var attack = definition.offense();
        boolean closeEnough = getPosition().distanceSquared(target.getPosition()) <= squared(attack.range());
        if (closeEnough && hasLineOfSight(target)) {
            getNavigator().reset();
            if (tick >= nextAttack && attack.interval() > 0 && attack.power() > 0) {
                nextAttack = tick + attack.interval();
                lookAt(target);
                swingMainHand();
                Player victim = target;
                victim.scheduler().scheduleNextTick(() -> attack(victim, attack));
            }
        } else if (tick >= nextPath) {
            follow(target.getPosition(), Math.max(.5d, attack.range() * .75d), tick);
        }
    }

    private void follow(Pos destination, double distance, long tick) {
        nextPath = tick + PATH_INTERVAL;
        getNavigator().setPathTo(destination, distance, Math.max(PATH_INTERVAL, definition.behavior().leash()),
                12, null);
    }

    private void attack(Player target, MobMaster.Offense attack) {
        if (isDead() || isRemoved() || !canTarget(target, attack.range()) || !hasLineOfSight(target)) return;
        CombatDefense defense = playerDefense.apply(target);
        var random = ThreadLocalRandom.current();
        if (random.nextDouble(100) >= defense.hitChance(attack.accuracy())) return;
        double damage = attack.power() * defense.damageMultiplier(attack.power(), attack.kind(), 0d, 0d);
        if (random.nextDouble(100) < attack.criticalRate()) damage *= attack.criticalMultiplier();
        if (damage > 0d && Double.isFinite(damage)) {
            target.damage(Damage.fromEntity(this, (float) Math.min(damage, Float.MAX_VALUE)));
        }
    }

    private boolean canTarget(Player player, double range) {
        return available(player) && eligible.test(player) && player.getInstance() == getInstance()
                && player.getPosition().distanceSquared(getPosition()) <= squared(range)
                && player.getPosition().distanceSquared(home) <= squared(definition.behavior().leash());
    }

    static boolean available(Player player) {
        return player.isOnline() && player.isActive() && !player.isDead() && !player.isInvulnerable()
                && (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.ADVENTURE);
    }

    private static double squared(double value) { return value * value; }
}
