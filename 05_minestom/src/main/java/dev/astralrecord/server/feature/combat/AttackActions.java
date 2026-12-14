package dev.astralrecord.server.feature.combat;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.RangedNormalBow;
import dev.astralrecord.server.feature.skill.effect.legacy.DefensiveMigrationEffects;
import dev.astralrecord.server.feature.player.status.CharacterCombat.Weapon;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummies;
import dev.astralrecord.server.feature.world.NpcAttackTargeting;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.UUID;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.PlayerSessions;

/** 左クリックの競合を解決し、確定した主手武器を戦闘処理へ渡す。 */
public final class AttackActions {
    @FunctionalInterface
    public interface HitListener {
        void hit(Player player, LivingEntity target, float applied, double finalDamage, boolean critical, boolean defeated);
    }

    @FunctionalInterface
    public interface NormalAttackTelemetry {
        void record(Player player, LivingEntity target, String attackKind, String primaryElement,
                    boolean missed, boolean critical, double healthDamage, double shieldDamage,
                    double overkillDamage, boolean defeated);
    }

    @FunctionalInterface
    public interface PrepareSkill {
        AttackSkill prepare(Player player, NormalAttack weapon, int slot, Pos eye, BooleanSupplier active);
    }

    public record AttackSkill(RangedNormalBow bow, BiConsumer<LivingEntity, Boolean> hit, boolean replace,
                       Map<String, Double> modifiers) {
        public static final AttackSkill NONE = new AttackSkill(null, (target, applied) -> {}, false, Map.of());
        public static final AttackSkill REPLACED = new AttackSkill(null, (target, applied) -> {}, true, Map.of());
    }

    private static volatile Predicate<Instance> nonCombatWorld = ignored -> false;

    public static void nonCombatWorld(Predicate<Instance> predicate) {
        nonCombatWorld = predicate == null ? ignored -> false : predicate;
    }

    private final PlayerSessions sessions;
    private final Predicate<Entity> npc;
    private final BiConsumer<Player, Entity> npcInteraction;
    private final MessageCatalog messages;
    private final WeaponAttacks attacks;
    private final HitListener hits;
    private final TrainingDummies dummies;
    private Predicate<Player> extraHand = player -> false;
    private Predicate<Player> leftClick = player -> false;
    private Consumer<Player> onAttack = player -> {};
    private PrepareSkill prepareSkill = (player, weapon, slot, eye, active) -> AttackSkill.NONE;
    private PrepareSkill prepareExtraBow = (player, weapon, slot, eye, active) -> AttackSkill.NONE;
    private volatile NormalAttackTelemetry telemetry;

    public void telemetry(NormalAttackTelemetry telemetry) {
        this.telemetry = telemetry;
    }

    public AttackActions(PlayerSessions sessions, Predicate<Entity> npc, BiConsumer<Player, Entity> npcInteraction,
                  MessageCatalog messages) {
        this(sessions, npc, npcInteraction, messages, (player, target, applied, finalDamage, critical, defeated) -> {});
    }

    public void skills(Predicate<Player> extraHand, Predicate<Player> leftClick, Consumer<Player> onAttack) {
        this.extraHand = extraHand;
        this.leftClick = leftClick;
        this.onAttack = onAttack;
    }

    public void prepareSkill(PrepareSkill prepareSkill) { this.prepareSkill = prepareSkill; }
    public void prepareExtraBow(PrepareSkill prepareExtraBow) { this.prepareExtraBow = prepareExtraBow; }

    public AttackActions(PlayerSessions sessions, Predicate<Entity> npc, BiConsumer<Player, Entity> npcInteraction,
                  MessageCatalog messages, HitListener hits) {
        this(sessions, npc, npcInteraction, messages, null, hits);
    }

    public AttackActions(PlayerSessions sessions, Predicate<Entity> npc, BiConsumer<Player, Entity> npcInteraction,
                  MessageCatalog messages, TrainingDummies dummies, HitListener hits) {
        this.sessions = sessions;
        this.npc = npc;
        this.npcInteraction = npcInteraction;
        this.messages = messages;
        this.hits = hits;
        this.dummies = dummies;
        this.attacks = new WeaponAttacks(player -> {
            Session session = sessions.get(player);
            return session != null && session.guiPackReady;
        });
    }

    public void packet(PlayerPacketEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        Session session = sessions.get(player);
        if (session == null) return;
        var packet = event.getPacket();
        switch (packet) {
            case ClientPunchPacket ignored -> {
                Selection selection = selected(player, session);
                if (selection == null) return;
                event.setCancelled(true);
                session.attackInput.swing(selection, player.getAliveTicks());
            }
            case ClientPlayerActionPacket action -> {
                switch (action.status()) {
                    case STARTED_DIGGING, CHANGED_DIGGING_DIRECTION, FINISHED_DIGGING, CANCELLED_DIGGING -> {
                        Selection selection = selected(player, session);
                        if (selection == null) return;
                        event.setCancelled(true);
                        if (action.status() == ClientPlayerActionPacket.Status.STARTED_DIGGING)
                            session.attackInput.attack(selection, player.getAliveTicks(), false);
                        restoreBlock(player, selection.instance(), action);
                    }
                    case STAB -> {
                        Selection selection = selected(player, session);
                        if (selection != null && selection.weapon() != null && selection.weapon().attack() == NormalAttack.SPEAR) {
                            event.setCancelled(true);
                            session.attackInput.attack(selection, player.getAliveTicks(), false);
                        }
                    }
                    default -> { }
                }
            }
            case ClientUseItemPacket use when use.hand() == PlayerHand.MAIN -> otherInteraction(player, session);
            case ClientPlayerBlockPlacementPacket place when place.hand() == PlayerHand.MAIN -> otherInteraction(player, session);
            case ClientInteractEntityPacket interact when interact.hand() == PlayerHand.MAIN -> otherInteraction(player, session);
            default -> { }
        }
    }

    public void attackEntity(Player player, Entity target) {
        Session session = sessions.get(player);
        if (session == null) return;
        long tick = player.getAliveTicks();
        if (npc.test(target)) {
            session.attackInput.npc(tick);
            return;
        }
        Selection selection = selected(player, session);
        if (selection != null) session.attackInput.attack(selection, tick, true);
    }

    public void tick(Player player) {
        Session session = sessions.get(player);
        if (session == null) return;
        State state = session.attackInput;
        if (session.reloading) {
            state.clearInputs();
            return;
        }
        CharacterState character = session.character;
        if (!playable(player, session, character)) {
            if (state.account != null || state.action != null || state.swing != null) state.reset(player);
            return;
        }

        long tick = player.getAliveTicks();
        Input input = state.take();
        if (state.account != null && !character.accountId().equals(state.account)) {
            state.reset(player);
        }
        state.account = character.accountId();
        long now = System.nanoTime();
        if (input != null) {
            Selection current = selected(player, session);
            Selection selectedAtClick = input.selection();
            if (selectedAtClick.sameHand(current)) {
                Entity targetedNpc = input.findNpc() ? NpcAttackTargeting.find(player, selectedAtClick.eye(), npc) : null;
                if (targetedNpc != null) npcInteraction.accept(player, targetedNpc);
                else if (!leftClick.test(player) && current.weapon() != null)
                    cast(player, session, current, selectedAtClick.eye(), tick, now);
            }
        }
        showDegradation(player, session, state.chain.degradation(now));
    }

    public void reset(Player player) {
        Session session = sessions.get(player);
        if (session != null) session.attackInput.reset(player);
    }

    public void leaveInstance(Player player) {
        Session session = sessions.get(player);
        if (session != null) session.attackInput.clearInputs();
    }

    public long remaining(Player player) {
        var session = sessions.get(player);
        return session == null ? 0 : session.attackInput.chain.remaining(player.getAliveTicks());
    }

    public long cooldownDuration(Player player) {
        var session = sessions.get(player);
        return session == null ? 0 : session.attackInput.chain.cooldownDuration(player.getAliveTicks());
    }

    public boolean castBound(Player player, int slot) {
        var session = sessions.get(player);
        if (session == null) return false;
        var selection = selected(player, session, slot, false);
        if (selection == null) return false;
        if (!selection.account().equals(session.attackInput.account)) {
            session.attackInput.reset(player);
            session.attackInput.account = selection.account();
        }
        return cast(player, session, selection, selection.eye(), player.getAliveTicks(), System.nanoTime());
    }

    public static boolean combatTarget(LivingEntity target, Predicate<Entity> npc) {
        return target.isActive() && !target.isRemoved() && !target.isDead() && !target.isInvulnerable()
                && !(target instanceof Player) && !npc.test(target);
    }

    private boolean cast(Player player, Session session, Selection selection, Pos eye, long tick, long now) {
        if (SkillConditions.has(player, SkillConditions.Type.FROZEN)) return false;
        State state = session.attackInput;
        Weapon weapon = selection.weapon();
        var random = ThreadLocalRandom.current();
        var timing = SkillBuffs.values(player, Map.of("ATTACK_SPEED", weapon.attackSpeed(random::nextDouble),
                "COOLDOWN_REDUCTION", weapon.cooldownReduction(random::nextDouble),
                "NORMAL_ATTACK_DEGRADATION_DELAY", weapon.degradationDelay()));
        var strike = state.chain.begin(tick, now, weapon.attack().cooldownTicks(), timing.get("ATTACK_SPEED"),
                timing.get("COOLDOWN_REDUCTION"), timing.get("NORMAL_ATTACK_DEGRADATION_DELAY"), !"adventurer".equalsIgnoreCase(selection.classId()));
        if (strike == null) return false;
        onAttack.accept(player);
        long generation = state.generation;
        BooleanSupplier current = () -> {
            CharacterState character = session.character;
            return sessions.isCurrent(player, session) && state.generation == generation
                    && player.getInstance() == selection.instance() && playable(player, session, character)
                    && selection.account().equals(character.accountId());
        };
        Predicate<LivingEntity> targetAllowed = target -> target.getInstance() == selection.instance()
                && target.isActive() && !target.isRemoved() && !target.isDead()
                && (!target.isInvulnerable() || (dummies != null && dummies.isDummy(target)))
                && !(target instanceof Player) && !npc.test(target)
                && (!(target instanceof CombatMob mob) || mob.canBeAttackedBy(player));
        var skill = prepareSkill.prepare(player, weapon.attack(), selection.slot(), eye, current);
        if (skill.replace()) return true;
        player.swingMainHand();
        double strikeMultiplier = strike.damageMultiplier();
        launchNormalVolley(player, weapon, eye, strikeMultiplier, current, targetAllowed, skill);
        var bow = skill.bow();
        if (bow != null) {
            int initialHeld = player.getHeldSlot();
            for (int arrow = 1; arrow <= bow.extraCount(); arrow++) {
                selection.instance().scheduler().scheduleTask(() -> {
                    if (!current.getAsBoolean() || player.getHeldSlot() != initialHeld) return;
                    var live = selected(player, session, selection.slot(), false);
                    if (!selection.sameHand(live)) return;
                    var extra = prepareExtraBow.prepare(player, weapon.attack(), selection.slot(), live.eye(), current);
                    if (!extra.replace())
                        launchNormalVolley(player, weapon, live.eye(), strikeMultiplier, current, targetAllowed, extra);
                }, TaskSchedule.tick(arrow * Math.max(1, bow.extraInterval())), TaskSchedule.stop());
            }
        }
        return true;
    }

    /** 1度の発射で放つ矢の集合。同じ発射の着弾順だけを共有する。 */
    private void launchNormalVolley(Player player, Weapon weapon, Pos eye, double strikeMultiplier,
                                            BooleanSupplier current, Predicate<LivingEntity> targetAllowed,
                                            AttackSkill skill) {
        var bow = skill.bow();
        var elements = bow == null ? Set.of("NONE") : bow.elements();
        double criticalBonus = bow == null ? 0d : bow.criticalRateBonus();
        var impacts = bow == null ? null : new OrderedImpacts(player);
        WeaponAttacks.ProjectileHit hit = (target, ratio, point, direction) -> {
            var slot = impacts == null ? null : impacts.next();
            if (slot != null) player.scheduler().scheduleTask(() -> impacts.complete(slot, () -> {}),
                    TaskSchedule.tick(3), TaskSchedule.stop());
            // 命中時の体力は対象のtickで変更し、死亡・退出・ワールド移動を再確認する。
            target.scheduler().scheduleNextTick(() -> {
                boolean valid = false;
                boolean landed = false;
                try {
                    if (!current.getAsBoolean() || !targetAllowed.test(target)) return;
                    valid = true;
                    CombatMob mob = target instanceof CombatMob enemy ? enemy : null;
                    CombatDefense dummyDefense = dummies == null ? null : dummies.defense(target);
                    CombatDefense defense = dummyDefense != null ? dummyDefense : mob == null ? CombatDefense.NONE : mob.defense();
                    double multiplier = strikeMultiplier * SkillConditions.damageMultiplier(player)
                            * DefensiveMigrationEffects.outgoingMultiplier(player) * DefensiveMigrationEffects.incomingMultiplier(target)
                            * (bow == null ? 1d : bow.damageMultiplier());
                    var resistances = mob == null ? Map.<String, Double>of() : mob.skillStats();
                    var random = ThreadLocalRandom.current();
                    var roll = bow != null && !elements.isEmpty()
                            ? weapon.rollDamageWithInheritedElements(ratio, multiplier, defense, criticalBonus,
                                    elements, resistances, skill.modifiers(), random::nextDouble)
                            : weapon.rollDamage(ratio, multiplier, defense, criticalBonus,
                                    elements, resistances, skill.modifiers(), random::nextDouble);
                    String attackKind = weapon.attack().kind().name();
                    String primaryElement = elements.isEmpty() ? "NONE"
                            : elements.stream().sorted().findFirst().orElse("NONE");
                    var telemetryListener = this.telemetry;
                    if (roll.missed()) {
                        roll.log().miss(player, true);
                        if (telemetryListener != null)
                            telemetryListener.record(player, target, attackKind, primaryElement,
                                    true, false, 0d, 0d, 0d, false);
                    }
                    if (roll.damage() <= 0d) return;
                    if (dummyDefense != null) {
                        var vitals = dummies.vitals(target);
                        var hitResult = dummies.hit(target, roll.damage());
                        float applied = hitResult.applied();
                        landed = applied > 0f;
                        if (landed)
                            roll.log().hit(player, true, applied, roll.critical(), vitals.current(), dummies.vitals(target).current(), vitals.maximum());
                        if (landed || hitResult.finalDamage() > 0d) {
                            if (telemetryListener != null)
                                telemetryListener.record(player, target, attackKind, primaryElement,
                                        false, roll.critical(), applied, 0d, 0d, false);
                            hits.hit(player, target, applied, hitResult.finalDamage(), roll.critical(), false);
                        }
                        return;
                    }

                    var split = mob == null ? new CombatMob.ShieldPortion(roll.damage(), 0d) : mob.absorbShield(roll.damage(), 1d);
                    float before = mob == null ? target.getHealth() : mob.currentHealth();
                    double finalDamage = 0d;
                    if (split.health() > 0d) {
                        var damage = Damage.fromPlayer(player, (float) Math.min(split.health(), Float.MAX_VALUE));
                        if (!target.damage(damage)) return;
                        if (split.shield() == 0d)
                            finalDamage = mob == null ? damage.getAmount() : mob.toCombatHealth(damage.getAmount());
                    }
                    float healthRemoved = before - Math.max(0f, mob == null ? target.getHealth() : mob.currentHealth());
                    float applied = healthRemoved + (float) split.shield();
                    if (applied <= 0f) return;
                    roll.log().hit(player, true, applied, split.shield(), roll.critical(), before, CombatLog.health(target), CombatLog.maximum(target));
                    landed = true;
                    boolean defeated = target.isDead();
                    if (mob != null && !defeated) {
                        mob.retaliateAgainst(player);
                        if (before > mob.currentHealth()) MobHitKnockback.normal(player, mob, weapon.attack().kind());
                    }
                    if (telemetryListener != null) {
                        double overkill = defeated && finalDamage > healthRemoved ? finalDamage - healthRemoved : 0d;
                        telemetryListener.record(player, target, attackKind, primaryElement,
                                false, roll.critical(), Math.max(0f, healthRemoved), split.shield(), overkill, defeated);
                    }
                    hits.hit(player, target, applied, finalDamage, roll.critical(), defeated);
                } finally {
                    if (slot != null) {
                        boolean effective = landed;
                        boolean eligible = valid;
                        impacts.complete(slot, () -> {
                            if (!eligible || !current.getAsBoolean()) return;
                            bow.impact(target, point, direction, effective);
                            skill.hit().accept(target, effective);
                        });
                    } else if (valid) {
                        skill.hit().accept(target, landed);
                    }
                }
            });
        };
        BiConsumer<net.minestom.server.coordinate.Vec, net.minestom.server.coordinate.Vec> block = (point, direction) -> {
            if (impacts != null) impacts.complete(impacts.next(), () -> {
                if (current.getAsBoolean()) bow.impact(null, point, direction, false);
            });
        };
        int spread = bow == null ? 1 : bow.spreadCount();
        for (int i = 0; i < spread; i++) {
            double offset = spread == 1 ? 0d : (i / (double) (spread - 1) - 0.5d) * bow.spreadAngle();
            attacks.cast(player, weapon.attack(), eye.withYaw(eye.yaw() + (float) offset), current, targetAllowed, hit, block);
        }
    }

    /** 地形と敵の最初の着弾順を、敵側のダメージ処理の順序から分離する。 */
    private static final class OrderedImpacts {
        private final Player owner;
        private final ArrayDeque<CompletableFuture<Runnable>> order = new ArrayDeque<>();

        public OrderedImpacts(Player owner) { this.owner = owner; }

        public synchronized CompletableFuture<Runnable> next() {
            var item = new CompletableFuture<Runnable>();
            order.addLast(item);
            return item;
        }

        public void complete(CompletableFuture<Runnable> item, Runnable effect) {
            if (item.complete(effect)) owner.scheduler().scheduleNextTick(this::drain);
        }

        private void drain() {
            while (true) {
                Runnable effect;
                synchronized (this) {
                    var first = order.peekFirst();
                    if (first == null || !first.isDone()) return;
                    effect = order.removeFirst().join();
                }
                effect.run();
            }
        }
    }

    private void showDegradation(Player player, Session session, NormalAttackChain.Degradation degradation) {
        State state = session.attackInput;
        if (degradation == null) {
            if (state.bar != null) state.hideBar(player);
            return;
        }
        if (state.bar == null) {
            state.bar = BossBar.bossBar(Component.empty(), degradation.progress(), BossBar.Color.RED, BossBar.Overlay.NOTCHED_6);
            player.showBossBar(state.bar);
            player.sendMessage(Component.text(messages.text(session.language, "normal_attack_degradation_start")));
        }
        state.bar.name(Component.text(messages.format(session.language, "normal_attack_degradation_bar", "stage", degradation.stage())));
        state.bar.progress(degradation.progress());
    }

    private static void otherInteraction(Player player, Session session) {
        session.attackInput.other(player.getAliveTicks());
    }

    public static void restoreBlock(Player player, Instance instance, ClientPlayerActionPacket action) {
        var position = action.blockPosition();
        if (player.getPosition().distanceSquared(position) <= 64d) {
            var chunk = instance.getChunkAt(position);
            if (chunk != null && chunk.isLoaded()) player.sendPacket(new BlockChangePacket(position, instance.getBlock(position)));
        }
        player.sendPacket(new AcknowledgeBlockChangePacket(action.sequence()));
    }

    private Selection selected(Player player, Session session) {
        return selected(player, session, player.getHeldSlot(), true);
    }

    private Selection selected(Player player, Session session, int slot, boolean allowExtraHand) {
        CharacterState character = session.character;
        if (!playable(player, session, character) || player.getOpenInventory() != null) return null;
        Weapon weapon = character.combat().weapon(slot);
        CharacterState.Item item = character.hotbar().get(slot + 1);
        if (item == null || !item.matches(player.getInventory().getItemStack(slot))) return null;
        if (weapon == null && !(allowExtraHand && extraHand.test(player))) return null;
        if (weapon != null && !weapon.instanceId().equals(item.instanceId())) return null;
        Pos eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        return new Selection(character.accountId(), character.classId(), player.getInstance(), slot, item.instanceId(), weapon, eye);
    }

    private static boolean playable(Player player, Session session, CharacterState character) {
        return character != null && character.gameplay() && !session.joining && !session.reloading && !session.transferring
                && canFight(player);
    }

    public static boolean canFight(Player player) {
        Instance instance = player.getInstance();
        return player.isOnline() && player.isActive() && !player.isDead() && instance != null
                && player.getGameMode() != GameMode.SPECTATOR
                && !nonCombatWorld.test(instance);
    }

    private record Selection(UUID account, String classId, Instance instance, int slot, UUID item, Weapon weapon, Pos eye) {
        public boolean sameHand(Selection other) {
            return other != null && account.equals(other.account) && instance == other.instance && slot == other.slot
                    && item.equals(other.item);
        }
    }

    private record Input(Selection selection, boolean findNpc) {}

    public static final class State {
        // 攻撃入力はプレイヤーのtick上で更新する。遅延命中はgenerationでキャンセルする。
        public final NormalAttackChain chain = new NormalAttackChain();
        private UUID account;
        private volatile long generation;
        private BossBar bar;
        private Selection swing;
        private Input action;
        private long attackTick = -1;
        private long npcTick = -1;
        private long useTick = -1;

        public void swing(Selection selection, long tick) {
            if (attackTick == tick || useTick == tick || swing != null) return;
            swing = selection;
        }

        public void attack(Selection selection, long tick, boolean direct) {
            markAttack(tick);
            if (npcTick != tick && (action == null || direct)) action = new Input(selection, !direct);
        }

        public void npc(long tick) {
            markAttack(tick);
            npcTick = tick;
            action = null;
        }

        public void other(long tick) {
            useTick = tick;
            swing = null;
        }

        private void markAttack(long tick) {
            attackTick = tick;
            swing = null;
        }

        public Input take() {
            // PlayerTickEventはこのtickの受信パケット処理後に届く。
            Input input = action != null || swing == null ? action : new Input(swing, true);
            action = null;
            swing = null;
            return input;
        }

        public void reset(Player player) {
            account = null;
            chain.clear();
            hideBar(player);
            clearInputs();
        }

        private void clearInputs() {
            generation++;
            swing = null;
            action = null;
            attackTick = -1;
            npcTick = -1;
            useTick = -1;
        }

        private void hideBar(Player player) {
            if (bar == null) return;
            player.hideBossBar(bar);
            bar = null;
        }
    }
}
