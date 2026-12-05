package dev.astralrecord.dev2.core;

import dev.astralrecord.dev2.core.PlayerSessions.Session;
import dev.astralrecord.dev2.feature.character.CharacterState;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.combat.NormalAttack;
import dev.astralrecord.dev2.feature.combat.NormalAttackChain;
import dev.astralrecord.dev2.feature.combat.WeaponAttacks;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.status.CharacterCombat.Weapon;
import dev.astralrecord.dev2.feature.trainingdummy.TrainingDummies;
import dev.astralrecord.dev2.feature.world.NpcAttackTargeting;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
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

/** 左クリックの競合を解決し、確定した主手武器を戦闘処理へ渡す。 */
final class AttackActions {
    @FunctionalInterface
    interface HitListener {
        void hit(Player player, LivingEntity target, float applied, boolean critical, boolean defeated);
    }

    private final PlayerSessions sessions;
    private final Predicate<Entity> npc;
    private final BiConsumer<Player, Entity> npcInteraction;
    private final MessageCatalog messages;
    private final WeaponAttacks attacks;
    private final HitListener hits;
    private final TrainingDummies dummies;

    AttackActions(PlayerSessions sessions, Predicate<Entity> npc, BiConsumer<Player, Entity> npcInteraction,
                  MessageCatalog messages) {
        this(sessions, npc, npcInteraction, messages, (player, target, applied, critical, defeated) -> {});
    }

    AttackActions(PlayerSessions sessions, Predicate<Entity> npc, BiConsumer<Player, Entity> npcInteraction,
                  MessageCatalog messages, HitListener hits) {
        this(sessions, npc, npcInteraction, messages, null, hits);
    }

    AttackActions(PlayerSessions sessions, Predicate<Entity> npc, BiConsumer<Player, Entity> npcInteraction,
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

    void packet(PlayerPacketEvent event) {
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
                        if (selection != null && selection.weapon().attack() == NormalAttack.SPEAR) {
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

    void attackEntity(Player player, Entity target) {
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

    void tick(Player player) {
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
                else cast(player, session, current, selectedAtClick.eye(), tick, now);
            }
        }
        showDegradation(player, session, state.chain.degradation(now));
    }

    void reset(Player player) {
        Session session = sessions.get(player);
        if (session != null) session.attackInput.reset(player);
    }

    void leaveInstance(Player player) {
        Session session = sessions.get(player);
        if (session != null) session.attackInput.clearInputs();
    }

    private void cast(Player player, Session session, Selection selection, Pos eye, long tick, long now) {
        State state = session.attackInput;
        Weapon weapon = selection.weapon();
        var random = ThreadLocalRandom.current();
        var strike = state.chain.begin(tick, now, weapon.attack().cooldownTicks(), weapon.attackSpeed(random::nextDouble),
                weapon.cooldownReduction(random::nextDouble), weapon.degradationDelay(), !"adventurer".equalsIgnoreCase(selection.classId()));
        if (strike == null) return;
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
        player.swingMainHand();
        attacks.cast(player, weapon.attack(), eye, current, targetAllowed, (target, ratio) -> {
            // 命中時の体力は対象のtickで変更し、死亡・退出・ワールド移動を再確認する。
            target.scheduler().scheduleNextTick(() -> {
                if (!current.getAsBoolean() || !targetAllowed.test(target)) return;
                CombatMob mob = target instanceof CombatMob enemy ? enemy : null;
                CombatDefense dummyDefense = dummies == null ? null : dummies.defense(target);
                CombatDefense defense = dummyDefense;
                if (defense == null) defense = mob == null ? CombatDefense.NONE : mob.defense();
                var roll = weapon.rollDamage(ratio, strike.damageMultiplier(), defense, ThreadLocalRandom.current()::nextDouble);
                if (roll.damage() <= 0d) return;
                if (dummyDefense != null) {
                    float applied = dummies.hit(target, roll.damage());
                    if (applied > 0f) hits.hit(player, target, applied, roll.critical(), false);
                    return;
                }

                float before = mob == null ? target.getHealth() : mob.currentHealth();
                if (!target.damage(Damage.fromPlayer(player, (float) Math.min(roll.damage(), Float.MAX_VALUE)))) return;
                float applied = before - Math.max(0f, mob == null ? target.getHealth() : mob.currentHealth());
                if (applied <= 0f) return;
                boolean defeated = target.isDead();
                if (mob != null && !defeated) mob.retaliateAgainst(player);
                hits.hit(player, target, applied, roll.critical(), defeated);
            });
        });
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

    private static void restoreBlock(Player player, Instance instance, ClientPlayerActionPacket action) {
        var position = action.blockPosition();
        if (player.getPosition().distanceSquared(position) <= 64d) {
            var chunk = instance.getChunkAt(position);
            if (chunk != null && chunk.isLoaded()) player.sendPacket(new BlockChangePacket(position, instance.getBlock(position)));
        }
        player.sendPacket(new AcknowledgeBlockChangePacket(action.sequence()));
    }

    private static Selection selected(Player player, Session session) {
        CharacterState character = session.character;
        if (!playable(player, session, character) || player.getOpenInventory() != null) return null;
        int slot = player.getHeldSlot();
        Weapon weapon = character.combat().weapon(slot);
        if (weapon == null) return null;
        CharacterState.Item item = character.hotbar().get(slot + 1);
        if (item == null || !weapon.instanceId().equals(item.instanceId()) || !item.matches(player.getItemInMainHand())) return null;
        Pos eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        return new Selection(character.accountId(), character.classId(), player.getInstance(), slot, weapon, eye);
    }

    private static boolean playable(Player player, Session session, CharacterState character) {
        return character != null && character.gameplay() && !session.joining && !session.reloading && !session.transferring
                && player.isOnline() && player.isActive() && !player.isDead() && player.getInstance() != null
                && player.getGameMode() != GameMode.SPECTATOR;
    }

    private record Selection(UUID account, String classId, Instance instance, int slot, Weapon weapon, Pos eye) {
        boolean sameHand(Selection other) {
            return other != null && account.equals(other.account) && instance == other.instance && slot == other.slot
                    && weapon.instanceId().equals(other.weapon.instanceId());
        }
    }

    private record Input(Selection selection, boolean findNpc) {}

    static final class State {
        // 攻撃入力はプレイヤーのtick上で更新する。遅延命中はgenerationでキャンセルする。
        final NormalAttackChain chain = new NormalAttackChain();
        private UUID account;
        private volatile long generation;
        private BossBar bar;
        private Selection swing;
        private Input action;
        private long attackTick = -1;
        private long npcTick = -1;
        private long useTick = -1;

        void swing(Selection selection, long tick) {
            if (attackTick == tick || useTick == tick || swing != null) return;
            swing = selection;
        }

        void attack(Selection selection, long tick, boolean direct) {
            markAttack(tick);
            if (npcTick != tick && (action == null || direct)) action = new Input(selection, !direct);
        }

        void npc(long tick) {
            markAttack(tick);
            npcTick = tick;
            action = null;
        }

        void other(long tick) {
            useTick = tick;
            swing = null;
        }

        private void markAttack(long tick) {
            attackTick = tick;
            swing = null;
        }

        Input take() {
            // PlayerTickEventはこのtickの受信パケット処理後に届く。
            Input input = action != null || swing == null ? action : new Input(swing, true);
            action = null;
            swing = null;
            return input;
        }

        void reset(Player player) {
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
