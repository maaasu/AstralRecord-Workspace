package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.core.ServerResourcePack;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.challenge.ChallengeActions;
import dev.astralrecord.server.feature.world.stellaseed.StellaCartography;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedTransfer;
import dev.astralrecord.server.feature.combat.AttackActions;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.CombatDisplay;
import dev.astralrecord.server.feature.combat.CombatLog;
import dev.astralrecord.server.feature.combat.NormalAttack;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummies;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.inventory.item.PotionRecovery;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.inventory.storage.service.StorageService;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.player.DodgeChargeHud;
import dev.astralrecord.server.feature.player.DodgeEffects;
import dev.astralrecord.server.feature.player.FieldDeathCountdown;
import dev.astralrecord.server.feature.player.GroundDodge;
import dev.astralrecord.server.feature.player.JustDodgeSprite;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.feature.player.status.CharacterSkillStats;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.SkillDefenseGuards;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.gui.SkillForgetMenus;
import dev.astralrecord.server.feature.skill.gui.SkillGuiIcons.Tooltip;
import dev.astralrecord.server.feature.skill.gui.SkillMenus;
import dev.astralrecord.server.feature.skill.hud.ActionRingCooldownGlyphs;
import dev.astralrecord.server.feature.skill.hud.EquippedSkillHud;
import dev.astralrecord.server.feature.skill.input.ActionRing;
import dev.astralrecord.server.feature.skill.scripting.engine.ScriptSkillExecutor;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.InputSeat;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerChangeHeldSlotEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.timer.TaskSchedule;

/** 接続の保存キューとサーバーのスキル入力・画面・TypeScript 動的スキルを結ぶ。 */
public final class SkillActions {
    private static final String NORMAL = SkillLoadout.NORMAL_ATTACK;
    private static final int DEFAULT_DODGE_INVULN_TICKS = 6;
    private static final double DEFAULT_DODGE_ENERGY_RECOVERY = 20d;
    private static final PerfSection PERF_TICK = Perf.section("skill.tick");

    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;
    private final SkillEffects effects;
    private final AttackActions attacks;
    private final Predicate<LivingEntity> enemy;
    private final Resources resources = new Resources();
    private final Map<Player, Runtime> players = new ConcurrentHashMap<>();
    private final ActionRing ring;
    private final SkillDisks disks;
    private final boolean javaRingArt;
    private java.util.function.BiConsumer<Player, CombatMob> dodged = (player, attacker) -> {};
    private AttackActions.HitListener hits = (player, target, applied, finalDamage, critical, defeated) -> {};
    private BiPredicate<Player, Player> party = (player, other) -> player == other;
    private SkillSignal signal = (player, type, id) -> {};
    private volatile TelemetryListener telemetry;
    private static final AtomicLong CAST_SEQUENCE = new AtomicLong();
    private ChallengeActions challenges;
    private StellaCartography stellaMap;
    private FieldDeathCountdown fieldDeaths;
    private JustDodgeSprite justDodgeSprite = new JustDodgeSprite(player -> false);
    private Predicate<Player> campfireSoundReady = player -> false;
    private Predicate<Player> castHudReady = player -> false;
    private Predicate<Player> hudOpacityReady = player -> false;
    private Predicate<Player> ringCooldownCenterReady = player -> false;
    private Predicate<Player> skillSoundsReady = player -> false;
    private Predicate<Player> javaSkillTooltips = player -> false;

    @FunctionalInterface
    public interface SkillSignal { void record(Player player, String type, String id); }

    public interface TelemetryListener {
        void onSkillHit(Player source, LivingEntity target, SkillEffects.TelemetryMeta meta,
                        SkillDamage.Attack attack, Map<SkillDamage.Element, Double> ratios, SkillDamage.Hit hit);
        void onDotHit(Player source, LivingEntity target, SkillEffects.TelemetryMeta meta,
                      SkillConditions.Type type, float applied, double finalDamage, boolean defeated);
        void onSkillCast(Player source, SkillEffects.TelemetryMeta meta, SkillCasting.Result result);
        void onHeal(Player source, float amount);
        void onDamageTaken(Player victim, LivingEntity attacker, double amount);
        void onBuildSnapshot(Player player, CharacterState character, SkillLoadout loadout, Set<String> treeSkills);
    }

    public void telemetryListener(TelemetryListener listener) {
        this.telemetry = listener;
    }

    private static final class Runtime {
        public final Player player;
        public final Session connection;
        public final UUID account;
        public final SkillCasting casting;
        public final AtomicBoolean busy = new AtomicBoolean();
        public final AtomicLong activity = new AtomicLong();
        public final AtomicLong weaponActivity = new AtomicLong();
        public final AtomicLong bindingActivity = new AtomicLong();
        public final AtomicLong lastAttackTick = new AtomicLong(-1L);
        public final AtomicLong lastSkillCastTick = new AtomicLong(-1L);
        public final AtomicLong lastDamagedTick = new AtomicLong(-1L);
        public final AtomicLong lastUnsneakTick = new AtomicLong(-1L);
        public final Set<String> activeTickPassives = ConcurrentHashMap.newKeySet();
        public volatile SkillLoadout loadout;
        public volatile Set<String> treeSkills = Set.of();
        public SkillEffects.DeathAnchor death;
        public SkillEffects.DeathAnchor resurrection;
        public final SkillFootwork footwork = new SkillFootwork();
        public final SkillMenus.ViewState menuView = new SkillMenus.ViewState();
        public final SkillForgetMenus.ViewState forgetMenuView = new SkillForgetMenus.ViewState();
        private Build build;
        private MasterData.Snapshot definitionMasters;
        private SkillLoadout definitionLoadout;
        private final Map<String, PreparedSkill> prepared = new HashMap<>();
        private Build activePassivesBuild;
        private SkillLoadout activePassivesLoadout;
        private Set<String> activePassivesTreeSkills;
        private int activePassivesSlots = -1;
        private List<PreparedSkill> activePassivesCache = List.of();
        private SkillLoadout tokenSyncedLoadout;
        private InventoryStore.View tokenSyncedView;
        private CharacterState tokenSyncedCharacter;

        public synchronized SkillLoadout replaceLoadout(SkillLoadout next) {
            loadout = next;
            tokenSyncedLoadout = null;
            tokenSyncedView = null;
            tokenSyncedCharacter = null;
            return next == null ? null : syncedLoadout();
        }

        public synchronized SkillLoadout syncedLoadout() {
            SkillLoadout current = loadout;
            if (current == null) return null;
            CharacterState character = connection.character;
            InventoryStore.View view = connection.inventory.view();
            if (character == null || !account.equals(character.accountId())) return current;
            if (view != null && !account.equals(view.accountId())) view = null;
            if (current == tokenSyncedLoadout && view == tokenSyncedView && character == tokenSyncedCharacter) {
                return current;
            }
            SkillLoadout updated = current.withTokenState(character, view);
            if (updated != current) {
                loadout = updated;
                bindingActivity.incrementAndGet();
                current = updated;
            }
            tokenSyncedLoadout = current;
            tokenSyncedView = view;
            tokenSyncedCharacter = character;
            return current;
        }

        public Runtime(Player player, Session connection, UUID account, SkillCasting casting) {
            this.player = player;
            this.connection = connection;
            this.account = account;
            this.casting = casting;
        }

        public synchronized Build build(CharacterState character, int slot, MasterData.Snapshot masters) {
            if (build == null || build.character() != character || build.slot() != slot || build.masters() != masters) {
                build = new Build(character, slot, masters, CharacterSkillStats.from(character, slot, masters));
            }
            return build;
        }

        public synchronized PreparedSkill prepare(MasterData.Snapshot masters, SkillLoadout loadout, CharacterState.Skill skill) {
            if (skill == null || skill.learnedId() == null) return null;
            if (definitionMasters != masters || definitionLoadout != loadout) {
                prepared.clear();
                definitionMasters = masters;
                definitionLoadout = loadout;
            }
            return prepared.computeIfAbsent(skill.learnedId().toString(), id -> {
                var definition = definition(masters, skill.id());
                return definition == null ? null : new PreparedSkill(definition, definition.resolve(skill, masters::item), skill.level());
            });
        }
        public synchronized List<PreparedSkill> cachedActivePassives(
                Build currentBuild, SkillLoadout currentLoadout, Set<String> currentTreeSkills, int currentSlots,
                java.util.function.Supplier<List<PreparedSkill>> loader) {
            if (activePassivesBuild == currentBuild && activePassivesLoadout == currentLoadout
                    && activePassivesTreeSkills == currentTreeSkills && activePassivesSlots == currentSlots) {
                return activePassivesCache;
            }
            var computed = List.copyOf(loader.get());
            activePassivesBuild = currentBuild;
            activePassivesLoadout = currentLoadout;
            activePassivesTreeSkills = currentTreeSkills;
            activePassivesSlots = currentSlots;
            activePassivesCache = computed;
            return computed;
        }
    }

    private record DefinitionCache(MasterData.Snapshot masters,
                                   ConcurrentHashMap<String, java.util.Optional<SkillDefinition>> entries) {}
    private static volatile DefinitionCache definitionCache;

    private record Build(CharacterState character, int slot, MasterData.Snapshot masters, CharacterSkillStats stats) {}
    private record PreparedSkill(SkillDefinition definition, SkillDefinition.Resolved resolved, int level) {}
    private sealed interface RefreshTarget {
        record Main() implements RefreshTarget {}
        record Details(String skillId, UUID learnedId) implements RefreshTarget {}
        record Forget(BooleanSupplier reachable) implements RefreshTarget {}
    }
    private record OpenPage(AbstractInventory window, AbstractInventory content) {
        public OpenPage(Player player) { this(player.getOpenInventory(), BedrockInventoryBridge.page(player.getOpenInventory())); }
        public boolean stillOpen(Player player) {
            return player.getOpenInventory() == window && BedrockInventoryBridge.page(window) == content;
        }
    }

    public SkillActions(AstralApi api, MasterData masters, PlayerSessions sessions, InventoryActions inventory,
                        boolean javaRingArt, boolean javaRingLabel, AttackActions attacks, Predicate<Entity> npc) {
        this.api = api;
        this.masters = masters;
        this.sessions = sessions;
        this.javaRingArt = javaRingArt;
        this.attacks = attacks;
        enemy = target -> (target instanceof CombatMob || attacks.isDummy(target))
                && AttackActions.combatTarget(target, npc, attacks::isDummy);
        effects = new SkillEffects(this::supportStats, enemy, resources);
        disks = new SkillDisks(api, masters, sessions, inventory, this);
        ring = new ActionRing(this::ringContext, this::cast, javaRingLabel, npc, api.messages(), sessions::language);
        attacks.skills(disks::isHeld, this::leftClick, player -> {
            var state = players.get(player);
            if (state != null) state.lastAttackTick.set(player.getAliveTicks());
        });
        attacks.prepareSkill(this::prepareWeaponSkill);
    }

    public void configureVisuals(ServerResourcePack.Features features) {
        campfireSoundReady = player -> ServerResourcePack.javaCampfireRecoveryReady(player, features);
        castHudReady = player -> ServerResourcePack.javaSkillCastHudReady(player, features);
        hudOpacityReady = player -> ServerResourcePack.javaHudOpacityReady(player, features);
        ringCooldownCenterReady = player -> ServerResourcePack.javaActionRingCooldownCenterReady(player, features);
        skillSoundsReady = player -> ServerResourcePack.javaSkillSoundsReady(player, features);
        justDodgeSprite = new JustDodgeSprite(viewer -> ServerResourcePack.javaSkillEffectsReady(viewer, features));
        javaSkillTooltips = player -> ServerResourcePack.javaSkillTooltipsReady(player, features);
        ring.javaVfx(features.actionRingVfx());
        ring.hudOpacityReady(hudOpacityReady);
    }

    public void hitListener(AttackActions.HitListener hits) { this.hits = hits; }

    public void dodgeListener(java.util.function.BiConsumer<Player, CombatMob> listener) { this.dodged = listener; }

    public void sameParty(BiPredicate<Player, Player> sameParty) { party = sameParty; }

    public void guideSignals(SkillSignal signal) { this.signal = signal; }

    public void connectChallenges(ChallengeActions challenges, StellaCartography stellaMap) {
        this.challenges = challenges;
        this.stellaMap = stellaMap;
        challenges.onSkillRevivePending(this::recordDeath);
    }

    public void connectFieldDeaths(FieldDeathCountdown fieldDeaths) {
        this.fieldDeaths = fieldDeaths;
    }

    private void recordDeath(Player player) {
        var state = players.get(player);
        if (state != null && player.getInstance() != null) synchronized (state) {
            state.death = new SkillEffects.DeathAnchor(player.getInstance(), player.getPosition().asVec(), UUID.randomUUID());
            state.resurrection = null;
        }
        interrupt(player);
    }

    public CombatDefense defense(Player player, CombatDefense base) {
        var state = current(player);
        if (state == null) return base;
        var values = SkillEffects.modifiers(player, Map.of("EVASION", base.evasion(), "DEFENSE", base.general(),
                "MELEE_DEFENSE", base.melee(), "RANGED_DEFENSE", base.ranged(), "MAGIC_DEFENSE", base.magic()));
        return new CombatDefense(values.get("EVASION"), values.get("DEFENSE"), values.get("MELEE_DEFENSE"),
                values.get("RANGED_DEFENSE"), values.get("MAGIC_DEFENSE"));
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerPacketEvent.class, event -> {
            if (stellaMap != null) stellaMap.tablePacket(event);
        });
        ring.register(events, event -> (stellaMap != null && stellaMap.useTable(
                event.getPlayer(), event.getBlockPosition(), event.getCursorPosition()))
                || challenges != null && challenges.useDungeonBlock(event));
        disks.register(events);
        events.addListener(PlayerChangeHeldSlotEvent.class, event -> {
            var state = players.get(event.getPlayer());
            if (state != null && !event.isCancelled() && event.getOldSlot() != event.getNewSlot()) {
                state.weaponActivity.incrementAndGet();
            }
        });
        events.addListener(EntityDamageEvent.class, this::receiveDamage);
        events.addListener(PlayerMoveEvent.class, event -> {
            var player = event.getPlayer();
            if (SkillConditions.movementBlocked(player)
                    && event.getNewPosition().distanceSquared(player.getPosition()) > 1.0e-8) event.setCancelled(true);
        });
        events.addListener(PlayerDeathEvent.class, event -> recordDeath(event.getPlayer()));
        events.addListener(PlayerRespawnEvent.class, event -> {
            if (FieldDeathCountdown.isRespawningToLock(event.getPlayer())) return;
            var state = players.get(event.getPlayer());
            if (state == null) return;
            synchronized (state) {
                var anchor = state.resurrection;
                if (anchor != null && anchor.instance() == event.getPlayer().getInstance())
                    event.setRespawnPosition(anchor.position().asPos());
                state.death = null;
                state.resurrection = null;
            }
        });
        events.addListener(PlayerDisconnectEvent.class, event -> forget(event.getPlayer()));
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) interrupt(player);
        });
        MinecraftServer.getSchedulerManager().scheduleTask(PERF_TICK.wrap(this::tick), TaskSchedule.nextTick(), TaskSchedule.tick(1));
    }

    private void receiveDamage(EntityDamageEvent event) {
        if (event.isCancelled() || !(event.getEntity() instanceof Player player)) return;
        if (challenges != null && challenges.blocksIncomingDamage(player)) {
            event.setCancelled(true);
            return;
        }
        boolean internalDamage = Boolean.TRUE.equals(event.getDamage().getTag(SkillDefenseGuards.INTERNAL_DAMAGE));
        if (!internalDamage && SkillDefenseGuards.isInvulnerable(player)) {
            event.setCancelled(true);
            return;
        }
        var state = current(player);
        if (state == null) return;
        double raw = event.getDamage().getAmount();
        var source = event.getDamage().getAttacker();
        if (!internalDamage && source instanceof LivingEntity attacker && attacker != player && raw > 0) {
            var dodge = state.footwork.evade(player.getAliveTicks(), state.casting);
            if (dodge != SkillFootwork.Evade.NONE) {
                event.getDamage().getTag(CombatLog.ATTACK.defaultValue(CombatLog.UNKNOWN)).miss(player, false);
                event.setCancelled(true);
                DodgeEffects.negated(player, dodge == SkillFootwork.Evade.FIRST);
                justDodgeSprite.show(player);
                if (attacker instanceof CombatMob mob) dodged.accept(player, mob);
                dispatchPassiveHook(player, state, "onDodge", attacker, 0d, true);
                return;
            }
        }
        double incoming = incomingDamageMultiplier(player, event.getDamage());
        if (CombatMob.normalDamageReductionPending(event.getDamage())) {
            String rate = "DAMAGE_REDUCTION_RATE";
            double base = build(player, state).stats().values().getOrDefault(rate, 0d);
            double reduction = SkillBuffs.values(player, Map.of(rate, base)).getOrDefault(rate, 0d);
            if (Double.isFinite(reduction)) incoming *= 1d - Math.clamp(reduction, 0d, 100d) / 100d;
        }
        double scaled = raw * incoming;
        double reflectRatio = 0.0d;
        boolean preventDeath = false;
        double reviveHealthRatio = 0.0d;
        List<SkillDefenseGuards.TriggeredCallback> guardCallbacks = new ArrayList<>();
        if (!internalDamage && scaled > 0d) {
            LivingEntity attackerEntity = source instanceof LivingEntity le && le != player ? le : null;
            boolean fatalEstimate = (scaled - state.casting.currentShield()) >= player.getHealth();
            var before = dispatchBeforeDamaged(player, state, attackerEntity, scaled, fatalEstimate);
            if (before.cancelDamage()) {
                event.setCancelled(true);
                if (before.reflectRatio() > 0d && attackerEntity != null
                        && !attackerEntity.isDead() && attackerEntity.getInstance() == player.getInstance()) {
                    double reflected = raw * before.reflectRatio();
                    if (reflected > 0d) {
                        var reflectDmg = Damage.fromPlayer(player, (float) Math.min(reflected, Float.MAX_VALUE));
                        reflectDmg.setTag(SkillDefenseGuards.INTERNAL_DAMAGE, true);
                        attackerEntity.damage(reflectDmg);
                    }
                }
                return;
            }
            scaled *= before.damageMultiplier();
            reflectRatio += before.reflectRatio();
            preventDeath |= before.preventDeath();
            reviveHealthRatio = Math.max(reviveHealthRatio, before.reviveHealthRatio());

            var guard = SkillDefenseGuards.evaluateMitigation(player, scaled);
            scaled *= guard.damageMultiplier();
            reflectRatio = Math.min(5.0d, reflectRatio + guard.reflectRatio());
            preventDeath |= guard.preventDeath();
            reviveHealthRatio = Math.max(reviveHealthRatio, guard.reviveHealthRatio());
            guardCallbacks.addAll(guard.callbacks());

            if (guard.redirectToPlayerId() != null && guard.redirectRatio() > 0d && scaled > 0d) {
                Player protector = findPartyProtector(player, guard.redirectToPlayerId(), guard.redirectRange());
                if (protector != null) {
                    double redirected = scaled * guard.redirectRatio();
                    scaled = Math.max(0d, scaled - redirected);
                    Damage redirectedDamage = source instanceof LivingEntity le
                            ? Damage.fromEntity(le, (float) Math.min(redirected, Float.MAX_VALUE))
                            : new Damage(event.getDamage().getType(), null, null, null, (float) Math.min(redirected, Float.MAX_VALUE));
                    redirectedDamage.setTag(SkillDefenseGuards.INTERNAL_DAMAGE, true);
                    protector.damage(redirectedDamage);
                }
            }
        }
        double health = state.casting.shieldDamage(scaled);
        double absorbed = Math.max(0, scaled - health);
        if (absorbed > 0) {
            event.getDamage().setTag(CombatLog.ABSORBED, absorbed);
            if (challenges != null) challenges.recordEncounterTaken(player, absorbed);
        }
        if (!internalDamage && !preventDeath && health >= player.getHealth()) {
            var deathGuard = SkillDefenseGuards.evaluateDeathPrevention(player);
            if (deathGuard.preventDeath()) {
                preventDeath = true;
                reviveHealthRatio = Math.max(reviveHealthRatio, deathGuard.reviveHealthRatio());
                guardCallbacks.addAll(deathGuard.callbacks());
            }
        }
        boolean deathPrevented = false;
        if (preventDeath && health >= player.getHealth()) {
            deathPrevented = true;
            health = 0d;
            event.setCancelled(true);
            float maxHp = (float) player.getAttributeValue(Attribute.MAX_HEALTH);
            float targetHp = Math.max(1.0f, Math.min(maxHp, (float) (maxHp * reviveHealthRatio)));
            player.setHealth(targetHp);
        } else if (health <= 0) {
            event.setCancelled(true);
        } else {
            event.getDamage().setAmount((float) health);
        }
        var telemetryListener = this.telemetry;
        double clampedHealth = Math.min(Math.max(0d, health), player.getHealth() + (double) player.getAdditionalHearts());
        if (telemetryListener != null && (clampedHealth > 0d || absorbed > 0d)) {
            telemetryListener.onDamageTaken(player, source instanceof LivingEntity le ? le : null, clampedHealth + absorbed);
        }
        if (!event.getDamage().hasTag(CombatLog.ATTACK))
            CombatLog.UNKNOWN.hit(player, false, health, absorbed, false, player.getHealth(),
                    Math.max(0, player.getHealth() - health), CombatLog.maximum(player));
        if (!internalDamage && reflectRatio > 0d && source instanceof LivingEntity attacker && attacker != player
                && !attacker.isDead() && attacker.getInstance() == player.getInstance()) {
            double reflected = raw * reflectRatio;
            if (reflected > 0d) {
                var reflectDmg = Damage.fromPlayer(player, (float) Math.min(reflected, Float.MAX_VALUE));
                reflectDmg.setTag(SkillDefenseGuards.INTERNAL_DAMAGE, true);
                attacker.damage(reflectDmg);
            }
        }
        if (!guardCallbacks.isEmpty()) {
            dispatchGuardCallbacks(player, source instanceof LivingEntity le ? le : null, raw, deathPrevented, guardCallbacks);
        }
        if (health > 0 || absorbed > 0) {
            state.lastDamagedTick.set(player.getAliveTicks());
            if (!internalDamage && source instanceof LivingEntity attacker && attacker != player) {
                dispatchPassiveHook(player, state, "onDamaged", attacker, health + absorbed, false);
            }
        }
    }

    private Player findPartyProtector(Player victim, UUID protectorId, double range) {
        Instance world = victim.getInstance();
        if (world == null || protectorId == null) return null;
        double maxDistSq = range > 0d ? range * range : Double.MAX_VALUE;
        for (Player other : world.getPlayers()) {
            if (other == victim || other.isDead() || !other.isOnline() || !AttackActions.canFight(other)
                    || !other.getUuid().equals(protectorId)) continue;
            if (!resources.sameParty(victim, other)) return null;
            if (other.getPosition().distanceSquared(victim.getPosition()) <= maxDistSq) return other;
            return null;
        }
        return null;
    }

    private ScriptSkillExecutor.BeforeDamagedOutcome dispatchBeforeDamaged(
            Player player, Runtime state, LivingEntity attacker, double damageAmount, boolean fatal) {
        var dynamic = effects.dynamicScripts();
        if (dynamic == null || !AttackActions.canFight(player)) return ScriptSkillExecutor.BeforeDamagedOutcome.PASS;
        var loadout = state.syncedLoadout();
        if (loadout == null || !loadout.selectedPreset().unlocked()) return ScriptSkillExecutor.BeforeDamagedOutcome.PASS;
        var build = build(player, state);
        var passives = activePassives(state, build);
        if (passives.isEmpty()) return ScriptSkillExecutor.BeforeDamagedOutcome.PASS;
        Instance world = player.getInstance();
        long activity = state.activity.get();
        BooleanSupplier active = () -> current(player) == state && state.activity.get() == activity
                && AttackActions.canFight(player) && player.getInstance() == world;
        var baseStats = SkillEffects.modifiers(player, build.stats().values());
        boolean cancel = false;
        double mult = 1.0d;
        double reflect = 0.0d;
        boolean preventDeath = false;
        double reviveRatio = 0.0d;
        for (var prepared : passives) {
            String implId = prepared.definition().implementationId();
            if (!dynamic.supportsHook(implId, "onBeforeDamaged")) continue;
            if (state.casting.remaining(prepared.definition().cooldownId()) > 0) continue;
            var resolved = prepared.resolved();
            var mergedStats = new HashMap<>(baseStats);
            resolved.bonuses().forEach((k, v) -> mergedStats.merge(k, v, Double::sum));
            var cast = effects.createCast(player, resolved.params(), mergedStats, resolved.sigils(),
                    resolved.behaviors(), state.casting::recoverEnergy, state.casting::recoverMana, active,
                    build.stats().weaponTag(), active, id -> resources.passive(player, id), null);
            var out = dynamic.executeBeforeDamaged(implId, cast, attacker, damageAmount, fatal);
            if (out.cooldownOverrideTicks() > 0) {
                state.casting.startCooldown(prepared.definition().cooldownId(), out.cooldownOverrideTicks());
            }
            if (out.cancelDamage()) {
                reflect = Math.min(5.0d, reflect + out.reflectRatio());
                cancel = true;
                break;
            }
            mult *= out.damageMultiplier();
            reflect = Math.min(5.0d, reflect + out.reflectRatio());
            preventDeath |= out.preventDeath();
            reviveRatio = Math.max(reviveRatio, out.reviveHealthRatio());
        }
        return new ScriptSkillExecutor.BeforeDamagedOutcome(cancel, mult, reflect, preventDeath, reviveRatio, 0L);
    }

    private void dispatchGuardCallbacks(Player victim, LivingEntity attacker, double rawDamage,
                                        boolean deathPrevented, List<SkillDefenseGuards.TriggeredCallback> callbacks) {
        var dynamic = effects.dynamicScripts();
        Instance world = victim.getInstance();
        if (dynamic == null || world == null) return;
        for (var cb : callbacks) {
            Player owner = victim.getUuid().equals(cb.ownerPlayerId()) ? victim : null;
            if (owner == null && cb.ownerPlayerId() != null) {
                for (Player other : world.getPlayers()) {
                    if (other.getUuid().equals(cb.ownerPlayerId())) { owner = other; break; }
                }
            }
            if (owner == null || owner.isDead() || !AttackActions.canFight(owner)) continue;
            var ownerState = current(owner);
            if (ownerState == null) continue;
            var ownerBuild = build(owner, ownerState);
            var ownerStats = SkillEffects.modifiers(owner, ownerBuild.stats().values());
            long activity = ownerState.activity.get();
            Player finalOwner = owner;
            BooleanSupplier active = () -> current(finalOwner) == ownerState && ownerState.activity.get() == activity
                    && AttackActions.canFight(finalOwner) && finalOwner.getInstance() == world;
            var cast = effects.createCast(finalOwner, cb.castParams(), ownerStats, cb.castSigils(),
                    cb.castSigilBehaviors(), ownerState.casting::recoverEnergy, ownerState.casting::recoverMana, active,
                    ownerBuild.stats().weaponTag(), active, id -> resources.passive(finalOwner, id), null);
            var triggerState = cb.state().deepCopy();
            triggerState.addProperty("victimId", victim.getUuid().toString());
            if (attacker != null) triggerState.addProperty("attackerId", attacker.getUuid().toString());
            triggerState.addProperty("damageAmount", rawDamage);
            triggerState.addProperty("deathPrevented", deathPrevented);
            dynamic.invokeTriggeredTimer(cb.skillId(), cast, cb.timerId(), triggerState);
        }
    }

    public static double incomingDamageMultiplier(Player player, Damage damage) {
        return SkillBuffs.values(player, Map.of("INCOMING_DAMAGE_MULTIPLIER", 1d))
                .getOrDefault("INCOMING_DAMAGE_MULTIPLIER", 1d);
    }

    private final class Resources implements SkillEffects.Resources {
        @Override public boolean skillSoundReady(Player viewer) {
            return skillSoundsReady.test(viewer);
        }

        private SkillCasting caster(Player player) {
            var state = current(player);
            return state != null && AttackActions.canFight(player) ? state.casting : null;
        }

        @Override public double manaRatio(Player player) {
            var caster = caster(player);
            return caster == null ? 0d : caster.manaRatio();
        }

        @Override public double currentResource(Player player, SkillDefinition.Resource resource) {
            if (resource == null) return 0d;
            var caster = caster(player);
            if (caster == null) return 0d;
            var vitals = caster.vitals();
            if (vitals == null) return 0d;
            return switch (resource) {
                case MANA -> vitals.mana();
                case ENERGY -> vitals.energy();
                case GUARD -> 0d;
            };
        }

        @Override public double recover(Player player, SkillDefinition.Resource resource, double amount) {
            var caster = caster(player);
            return caster == null ? 0d : caster.recover(resource, amount);
        }

        @Override public double currentResourceMaximum(Player player, SkillDefinition.Resource resource) {
            var caster = caster(player);
            if (caster == null) return 0d;
            var vitals = caster.vitals();
            if (vitals == null) return 0d;
            return switch (resource) {
                case MANA -> vitals.maxMana();
                case ENERGY -> vitals.maxEnergy();
                case GUARD -> 0d;
            };
        }

        @Override public boolean consume(Player player, Map<SkillDefinition.Resource, Double> costs) {
            var caster = caster(player);
            return caster != null && caster.consume(costs);
        }

        @Override public double recoverShield(Player player, double amount) {
            var caster = caster(player);
            return caster == null || SkillConditions.healingBlocked(player) ? 0d : caster.recoverShield(amount);
        }

        @Override public double currentShield(Player player) {
            var caster = caster(player);
            return caster == null ? 0d : caster.currentShield();
        }

        @Override public boolean consumeShield(Player player, double amount) {
            var caster = caster(player);
            return caster != null && caster.consumeShield(amount);
        }

        @Override public void grantTemporaryShield(Player player, double amount, long ticks) {
            var caster = caster(player);
            if (caster != null) caster.grantTemporaryShield(amount, ticks);
        }

        @Override public boolean sameParty(Player player, Player other) { return party.test(player, other); }

        @Override public void taunt(Player player, LivingEntity target, long ticks) {
            if (target instanceof CombatMob mob) mob.taunt(player, ticks);
        }

        @Override public void clearCooldown(Player player, String skillId) {
            var caster = caster(player);
            if (caster == null) return;
            var skill = definition(masters.snapshot(), skillId);
            caster.clearCooldown(skill == null ? skillId : skill.cooldownId());
        }

        @Override public void clearAllCooldowns(Player player) {
            var caster = caster(player);
            if (caster != null) caster.clearAllCooldowns();
        }

        @Override public void reduceCooldown(Player player, String skillId, long ticks) {
            var caster = caster(player);
            if (caster == null) return;
            var skill = definition(masters.snapshot(), skillId);
            caster.reduceCooldown(skill == null ? skillId : skill.cooldownId(), ticks);
        }

        @Override public void setCooldown(Player player, String skillId, long ticks) {
            var caster = caster(player);
            if (caster == null) return;
            var skill = definition(masters.snapshot(), skillId);
            caster.startCooldown(skill == null ? skillId : skill.cooldownId(), ticks);
        }

        @Override public SkillDefinition.Resolved passive(Player player, String skillId) {
            var state = current(player);
            var skill = state == null ? null : SkillActions.this.passive(state, build(player, state), skillId);
            return skill == null ? null : skill.resolved();
        }

        @Override public SkillDefinition.Resolved maximum(String skillId) {
            var snapshot = masters.snapshot();
            var skill = definition(snapshot, skillId);
            return skill == null ? null : skill.resolve(new CharacterState.Skill(skillId, skill.maxLevel()), snapshot::item);
        }

        @Override public boolean isDummy(LivingEntity target) {
            return attacks.isDummy(target);
        }

        @Override public TrainingDummies dummies() {
            return attacks.dummies();
        }

        @Override public Map<String, Double> targetStats(LivingEntity target) {
            var extra = SkillEffects.Resources.super.targetStats(target);
            var dummies = attacks.dummies();
            if (dummies != null) {
                var dummyDefense = dummies.defense(target);
                if (dummyDefense != null) {
                    var stats = new HashMap<>(Map.of("EVASION", dummyDefense.evasion(), "DEFENSE", dummyDefense.general(),
                            "MELEE_DEFENSE", dummyDefense.melee(), "RANGED_DEFENSE", dummyDefense.ranged(),
                            "MAGIC_DEFENSE", dummyDefense.magic(), "KNOCKBACK_RESISTANCE", 100d));
                    stats.putAll(extra);
                    return stats;
                }
            }
            if (!(target instanceof CombatMob mob)) return extra;
            var defense = mob.defense();
            var stats = new HashMap<>(Map.of("EVASION", defense.evasion(), "DEFENSE", defense.general(),
                    "MELEE_DEFENSE", defense.melee(), "RANGED_DEFENSE", defense.ranged(), "MAGIC_DEFENSE", defense.magic()));
            stats.putAll(mob.skillStats());
            stats.putAll(extra);
            return stats;
        }

        @Override public void healed(Player source, Player target, float amount) {
            if (challenges != null) challenges.recordEncounterHealing(source, target, amount);
            var telemetryListener = telemetry;
            if (telemetryListener != null && amount > 0f) telemetryListener.onHeal(source, amount);
            var actual = Component.text(CombatDisplay.amount(amount));
            var recovery = Component.text("HP回復");
            if (source == target) {
                if (PlayerSettings.enabled(target, PlayerSettingKey.DAMAGE_LOG_MESSAGE))
                    api.messages().sendSystem(target, sessions.language(target), "P_5356", actual, recovery);
                return;
            }
            if (PlayerSettings.enabled(source, PlayerSettingKey.DAMAGE_LOG_MESSAGE))
                api.messages().sendSystem(source, sessions.language(source), "P_5354", actual,
                        Component.text(target.getUsername()), recovery);
            if (PlayerSettings.enabled(target, PlayerSettingKey.DAMAGE_LOG_MESSAGE))
                api.messages().sendSystem(target, sessions.language(target), "P_5355", actual,
                        Component.text(source.getUsername()), recovery);
        }

        @Override public void hit(Player source, LivingEntity target, float applied, double finalDamage,
                                  boolean critical, boolean defeated) {
            if (target instanceof CombatMob mob && !defeated) mob.retaliateAgainst(source);
            hits.hit(source, target, applied, finalDamage, critical, defeated);
            if (defeated) {
                var state = current(source);
                if (state != null) dispatchPassiveHook(source, state, "onKill", target, finalDamage, false);
            }
        }

        @Override public void skillTelemetryHit(Player source, LivingEntity target, SkillEffects.TelemetryMeta meta,
                                                SkillDamage.Attack attack, Map<SkillDamage.Element, Double> ratios,
                                                SkillDamage.Hit hit) {
            var listener = telemetry;
            if (listener != null) listener.onSkillHit(source, target, meta, attack, ratios, hit);
        }

        @Override public void dotTelemetryHit(Player source, LivingEntity target, SkillEffects.TelemetryMeta meta,
                                              SkillConditions.Type type, float applied, double finalDamage,
                                              boolean defeated) {
            var listener = telemetry;
            if (listener != null) listener.onDotHit(source, target, meta, type, applied, finalDamage, defeated);
        }

        @Override public SkillEffects.DeathAnchor deathAnchor(Player player) {
            var state = current(player);
            if (state == null || !(player.isDead()
                    || challenges != null && challenges.skillRevivePending(player)
                    || FieldDeathCountdown.isLocked(player))) return null;
            synchronized (state) { return state.death; }
        }

        @Override public boolean revive(Player player, SkillEffects.DeathAnchor anchor) {
            var state = current(player);
            if (state == null || anchor == null || anchor.instance() != player.getInstance()) return false;
            boolean pendingChallenge = challenges != null && challenges.skillRevivePending(player);
            boolean pendingField = FieldDeathCountdown.isLocked(player);
            if (!player.isDead() && !pendingChallenge && !pendingField) return false;
            synchronized (state) {
                if (!anchor.equals(state.death) || state.resurrection != null) return false;
                state.resurrection = anchor;
            }
            if (pendingChallenge) {
                boolean revived = challenges.reviveWithSkill(player, anchor.position().asPos());
                synchronized (state) {
                    if (anchor.equals(state.resurrection)) {
                        state.resurrection = null;
                        if (revived) state.death = null;
                    }
                }
                return revived;
            }
            if (pendingField) {
                boolean revived = fieldDeaths != null && fieldDeaths.reviveWithSkill(player, anchor.position().asPos());
                synchronized (state) {
                    if (anchor.equals(state.resurrection)) {
                        state.resurrection = null;
                        if (revived) state.death = null;
                    }
                }
                return revived;
            }
            player.respawn();
            return true;
        }
    }

    public void reload(Player player, Session connection, CharacterState character) {
        if (character == null || !character.gameplay()) {
            forget(player);
            return;
        }
        Runtime state = players.get(player);
        if (state == null || state.connection != connection || !character.accountId().equals(state.account)) {
            forget(player);
            state = new Runtime(player, connection, character.accountId(),
                    new SkillCasting(effects::hpRecoveryMultiplier, campfireSoundReady, castHudReady, hudOpacityReady));
            players.put(player, state);
        }
        SkillBuffs.setAttributeBase(player, state.build(character, player.getHeldSlot(), masters.snapshot()).stats().values());
        reload(player, state);
    }

    private void reload(Player player, Runtime state) {
        if (!state.busy.compareAndSet(false, true)) return;
        if (!sessions.submit(state.connection, () -> {
            try {
                var character = state.connection.character;
                if (!current(player, state, character)) return;
                long generation = state.connection.characterGeneration;
                SkillLoadout loadout = api.loadSkillLoadout(character);
                var treeSkills = treeSkills(character, state.connection.leaseId);
                sessions.onTick(player, state.connection, () -> {
                    var live = state.connection.character;
                    if (state.connection.characterGeneration != generation || !current(player, state, live)
                            || live.level() != character.level() || live.classLevel() != character.classLevel()
                            || !live.classId().equals(character.classId())) return;
                    applyConfirmedSkillState(player, state, loadout, treeSkills);
                });
            } catch (IOException | RuntimeException unavailable) {
                System.getLogger(SkillActions.class.getName()).log(System.Logger.Level.WARNING,
                        "スキルの保存状態を確認できませんでした。", unavailable);
            } finally {
                release(player, state);
            }
        })) state.busy.set(false);
    }

    private Set<String> treeSkills(CharacterState character, UUID lease) {
        try {
            return api.runtimeSkillPermissions(character, lease);
        } catch (IOException | RuntimeException unavailable) {
            ServerExceptions.report("SkillActions#treeSkills", unavailable);
            return null;
        }
    }

    private void applyConfirmedSkillState(Player player, Runtime state, SkillLoadout loadout, Set<String> confirmedTree) {
        SkillLoadout synced = state.replaceLoadout(loadout);
        state.treeSkills = confirmedTree == null ? Set.of() : confirmedTree;
        state.bindingActivity.incrementAndGet();
        var telemetryListener = this.telemetry;
        if (telemetryListener != null && state.connection.character != null) {
            telemetryListener.onBuildSnapshot(player, state.connection.character, synced, state.treeSkills);
        }
    }

    private boolean current(Player player, Runtime state, CharacterState character) {
        return character != null && character.gameplay() && state.account.equals(character.accountId())
                && players.get(player) == state && sessions.isCurrent(player, state.connection)
                && !state.connection.joining && !state.connection.transferring;
    }

    private Runtime current(Player player) {
        var state = players.get(player);
        return state != null && current(player, state, state.connection.character) ? state : null;
    }

    public boolean isCasting(Player player) {
        var state = current(player);
        return state != null && state.casting.isCasting();
    }

    private Build build(Player player, Runtime state) {
        return state.build(state.connection.character, player.getHeldSlot(), masters.snapshot());
    }

    private Map<String, Double> supportStats(Player player) {
        var state = current(player);
        return state == null || !AttackActions.canFight(player) ? null : SkillEffects.modifiers(player, build(player, state).stats().values());
    }

    public Map<String, Double> conditionStats(Player player) {
        var stats = supportStats(player);
        return stats == null ? Map.of() : stats;
    }

    private AttackActions.AttackSkill prepareWeaponSkill(Player player, NormalAttack weapon, int slot, Pos eye,
                                                         BooleanSupplier active) {
        var state = current(player);
        if (state == null || state.connection.inventory.skillPending()) return AttackActions.AttackSkill.NONE;
        var build = state.build(state.connection.character, slot, masters.snapshot());
        var stats = SkillEffects.modifiers(player, build.stats().values());
        var deltas = new HashMap<String, Double>();
        stats.forEach((key, value) -> {
            double delta = value - build.stats().values().getOrDefault(key, 0d);
            if (delta != 0d) deltas.put(key, delta);
        });
        return new AttackActions.AttackSkill((target, hit) -> {
            if (hit && active.getAsBoolean()) {
                var liveState = current(player);
                if (liveState != null) {
                    boolean killedByNormal = target != null && target.isDead();
                    dispatchPassiveHook(player, liveState, "onNormalAttack", target, 0d, false);
                    if (killedByNormal) {
                        dispatchPassiveHook(player, liveState, "onKill", target, 0d, false);
                    }
                }
            }
        }, false, Map.copyOf(deltas));
    }

    private void dispatchSkillCastHook(Player player, Runtime state, String castSkillId,
                                       String castImplementationId, String castWeaponTag) {
        var dynamic = effects.dynamicScripts();
        if (dynamic == null || !AttackActions.canFight(player)) return;
        var loadout = state.syncedLoadout();
        if (loadout == null || !loadout.selectedPreset().unlocked()) return;
        var build = build(player, state);
        var passives = activePassives(state, build);
        if (passives.isEmpty()) return;
        Instance world = player.getInstance();
        long activity = state.activity.get();
        BooleanSupplier active = () -> current(player) == state && state.activity.get() == activity
                && AttackActions.canFight(player) && player.getInstance() == world;
        var baseStats = SkillEffects.modifiers(player, build.stats().values());
        for (var prepared : passives) {
            String implId = prepared.definition().implementationId();
            if (!dynamic.supportsHook(implId, "onSkillCast")) continue;
            if (state.casting.remaining(prepared.definition().cooldownId()) > 0) continue;
            var resolved = prepared.resolved();
            var mergedStats = new HashMap<>(baseStats);
            resolved.bonuses().forEach((k, v) -> mergedStats.merge(k, v, Double::sum));
            var cast = effects.createCast(player, resolved.params(), mergedStats, resolved.sigils(),
                    resolved.behaviors(), state.casting::recoverEnergy, state.casting::recoverMana, active,
                    build.stats().weaponTag(), active, id -> resources.passive(player, id), null);
            String cooldownId = prepared.definition().cooldownId();
            dynamic.executeSkillCastHook(implId, cast, castSkillId, castImplementationId, castWeaponTag,
                    () -> state.casting.remaining(cooldownId) == 0,
                    cd -> state.casting.startCooldown(cooldownId, cd));
        }
    }

    private void dispatchPassiveHook(Player player, Runtime state, String hookName, LivingEntity other,
                                     double amount, boolean perfectDodge) {
        var dynamic = effects.dynamicScripts();
        if (dynamic == null || !AttackActions.canFight(player)) return;
        var loadout = state.syncedLoadout();
        if (loadout == null || !loadout.selectedPreset().unlocked()) return;
        var build = build(player, state);
        var passives = activePassives(state, build);
        if (passives.isEmpty()) return;
        Instance world = player.getInstance();
        long activity = state.activity.get();
        BooleanSupplier active = () -> current(player) == state && state.activity.get() == activity
                && AttackActions.canFight(player) && player.getInstance() == world;
        var baseStats = SkillEffects.modifiers(player, build.stats().values());
        for (var prepared : passives) {
            String implId = prepared.definition().implementationId();
            if (!dynamic.supportsHook(implId, hookName)) continue;
            if (state.casting.remaining(prepared.definition().cooldownId()) > 0) continue;
            var resolved = prepared.resolved();
            var mergedStats = new HashMap<>(baseStats);
            resolved.bonuses().forEach((k, v) -> mergedStats.merge(k, v, Double::sum));
            var cast = effects.createCast(player, resolved.params(), mergedStats, resolved.sigils(),
                    resolved.behaviors(), state.casting::recoverEnergy, state.casting::recoverMana, active,
                    build.stats().weaponTag(), active, id -> resources.passive(player, id), null);
            String cooldownId = prepared.definition().cooldownId();
            dynamic.executePassiveHook(implId, hookName, cast, other, amount, perfectDodge,
                    () -> state.casting.remaining(cooldownId) == 0,
                    cd -> state.casting.startCooldown(cooldownId, cd));
        }
    }

    private List<PreparedSkill> activePassives(Runtime state, Build build) {
        if (state.connection.inventory.skillPending()) return List.of();
        var loadout = state.syncedLoadout();
        if (loadout == null || !loadout.selectedPreset().unlocked()) return List.of();
        int passiveSlots = loadout.usablePassiveSlots(state.player);
        Set<String> treeSkills = state.treeSkills;
        return state.cachedActivePassives(build, loadout, treeSkills, passiveSlots, () -> {
            var result = new ArrayList<PreparedSkill>();
            var seen = new HashSet<String>();
            for (int index = 0; index < passiveSlots; index++) {
                var skill = loadout.learned(loadout.selectedPreset().passive().get(index));
                if (skill == null || !seen.add(skill.id())) continue;
                var prepared = checkPassive(state, build, loadout, skill);
                if (prepared != null) result.add(prepared);
            }
            for (var skill : loadout.skills()) {
                if (skill == null || skill.learnedId() == null || seen.contains(skill.id())) continue;
                var def = definition(build.masters(), skill.id());
                if (def == null || !def.passive() || def.bindRequired()) continue;
                if (!seen.add(skill.id())) continue;
                var prepared = checkPassive(state, build, loadout, skill, def);
                if (prepared != null) result.add(prepared);
            }
            return result;
        });
    }

    private PreparedSkill checkPassive(Runtime state, Build build, SkillLoadout loadout, CharacterState.Skill skill) {
        return checkPassive(state, build, loadout, skill, definition(build.masters(), skill.id()));
    }

    private PreparedSkill checkPassive(Runtime state, Build build, SkillLoadout loadout, CharacterState.Skill skill,
                                       SkillDefinition definition) {
        if (!permitted(state, build, skill.id())) return null;
        if (definition == null || !definition.passive() || build.character().level() < definition.requiredLevel()
                || !definition.meetsStatuses(build.stats().values())) return null;
        return state.prepare(build.masters(), loadout, skill);
    }

    private static ItemStack weapon(Player player, Build build) {
        if (build.stats().weaponTag().isBlank()) return ItemStack.AIR;
        var item = player.getInventory().getItemStack(build.slot());
        var expected = build.character().hotbar().get(build.slot() + 1);
        return expected != null && expected.matches(item) ? item : ItemStack.AIR;
    }

    private ActionRing.Context ringContext(Player player) {
        var state = current(player);
        if (state == null || state.connection.reloading || !AttackActions.canFight(player) || player.getOpenInventory() != null) return null;
        var loadout = state.syncedLoadout();
        if (loadout == null || !loadout.selectedPreset().unlocked()) return null;
        var build = build(player, state);
        var weapon = weapon(player, build);
        if (weapon.isAir()) return null;
        var slots = new ArrayList<ActionRing.Slot>(SkillLoadout.RING_SLOTS);
        for (int index = 0; index < SkillLoadout.RING_SLOTS; index++) {
            slots.add(slot(player, state, build, loadout, loadout.selectedPreset().active().get(index)));
        }
        return new ActionRing.Context(player, state.account, weapon, slots,
                javaRingReady(player, javaRingArt));
    }

    public static boolean javaRingReady(Player player, boolean hasRingArt) {
        return hasRingArt && !BedrockInventoryBridge.isBedrock(player) && ServerResourcePack.isApplied(player);
    }

    public boolean skillIconsReady(Player player) {
        return !BedrockInventoryBridge.isBedrock(player) && javaRingReady(player, javaRingArt);
    }

    public Tooltip skillTooltips(Player player) {
        return javaSkillTooltips.test(player) ? Tooltip.JAVA : Tooltip.NONE;
    }

    private ActionRing.Slot slot(Player player, Runtime state, Build build, SkillLoadout loadout, String binding) {
        if (binding == null) return ActionRing.Slot.empty();
        if (NORMAL.equals(binding)) {
            long remaining = attacks.remaining(player);
            return new ActionRing.Slot(binding, binding, Component.text("通常攻撃"), Material.IRON_SWORD,
                    build.character().combat().weapon(build.slot()) != null && remaining == 0 && !state.casting.isCasting(),
                    remaining);
        }
        var skill = state.prepare(build.masters(), loadout, loadout.learned(binding));
        if (skill == null) return new ActionRing.Slot(binding, null, Component.text("未習得のスキル"), Material.BARRIER, false, 0);
        var definition = skill.definition();
        var stats = SkillEffects.modifiers(player, castStats(build, skill.resolved()));
        long remaining = state.casting.remaining(definition.cooldownId());
        boolean available = denial(state, build, definition) == null
                && state.casting.preview(definition.cooldownId(), skill.resolved(), stats) == SkillCasting.Result.ACCEPTED;
        return new ActionRing.Slot(binding, definition.id(), definition.name(), definition.icon(), available,
                remaining);
    }

    public DodgeChargeHud.Display resourcePackDodgeCharges(Player player) {
        var state = current(player);
        if (state == null || state.connection.reloading
                || !PlayerSettings.enabled(player, PlayerSettingKey.DODGE_CHARGE_DISPLAY)) return DodgeChargeHud.Display.EMPTY;
        return DodgeChargeHud.display(state.footwork.chargeView(player.getAliveTicks()),
                player.getSettings().mainHand() == net.minestom.server.entity.MainHand.RIGHT,
                !player.getEquipment(net.minestom.server.entity.EquipmentSlot.OFF_HAND).isAir());
    }

    public Component resourcePackRingCooldown(Player player, int dodgeLayout) {
        var state = current(player);
        if (state == null || state.connection.reloading) return Component.empty();
        boolean center = ringCooldownCenterReady.test(player)
                && PlayerSettings.enabled(player, PlayerSettingKey.ACTION_RING_COOLDOWN_CENTER_DISPLAY);
        int centerOpacity = 0;
        if (center) {
            if (ring.isSelectingJava(player)) return Component.empty();
            centerOpacity = PlayerSettings.percentage(player, PlayerSettingKey.ACTION_RING_COOLDOWN_CENTER_OPACITY);
            if (centerOpacity <= 0) return Component.empty();
        }
        var loadout = state.syncedLoadout();
        if (loadout == null || !loadout.selectedPreset().unlocked()) return Component.empty();
        var build = build(player, state);
        boolean weaponAvailable = !weapon(player, build).isAir()
                && build.character().combat().weapon(build.slot()) != null;
        var bindings = loadout.selectedPreset().active();
        var entries = new ArrayList<ActionRingCooldownGlyphs.Entry>(SkillLoadout.RING_SLOTS);
        for (int index = 0; index < SkillLoadout.RING_SLOTS; index++) {
            String binding = bindings.get(index);
            if (binding == null || binding.isBlank()) continue;
            if (NORMAL.equals(binding)) {
                entries.add(new ActionRingCooldownGlyphs.Entry(index, weaponAvailable ? attacks.remaining(player) : 0,
                        weaponAvailable ? attacks.cooldownDuration(player) : 0, weaponAvailable));
            } else {
                var skill = state.prepare(build.masters(), loadout, loadout.learned(binding));
                boolean available = skill != null && !skill.definition().passive()
                        && permitted(state, build, skill.definition().id())
                        && effects.supports(skill.definition().implementationId());
                var progress = available ? state.casting.cooldownProgress(skill.definition().cooldownId()) : null;
                entries.add(new ActionRingCooldownGlyphs.Entry(index, progress == null ? 0 : progress.remaining(),
                        progress == null ? 0 : progress.duration(), available));
            }
        }
        return center
                ? ActionRingCooldownGlyphs.renderCenter(entries, centerOpacity)
                : ActionRingCooldownGlyphs.render(entries, dodgeLayout);
    }

    public List<EquippedSkillHud.Entry> resourcePackSkillEntries(Player player) {
        var state = current(player);
        if (state == null || state.connection.reloading || !PlayerSettings.enabled(player, PlayerSettingKey.EQUIPPED_SKILL_COOLDOWN_DISPLAY)
                || !ServerResourcePack.isApplied(player) || BedrockInventoryBridge.isBedrock(player)) return List.of();
        var loadout = state.syncedLoadout();
        if (loadout == null || !loadout.selectedPreset().unlocked()) return List.of();
        var build = build(player, state);
        boolean canCast = canPreviewEquippedSkill(player, state.connection.inventory.skillPending(),
                !weapon(player, build).isAir());
        return EquippedSkillHud.collect(loadout, (slot, binding) ->
                equippedSkill(player, state, loadout, build, slot, binding, canCast));
    }

    public static boolean canPreviewEquippedSkill(Player player, boolean pending, boolean hasWeapon) {
        return AttackActions.canFight(player) && !pending && hasWeapon
                && !SkillConditions.castBlocked(player);
    }

    private EquippedSkillHud.Entry equippedSkill(Player player, Runtime state, SkillLoadout loadout, Build build,
                                                  int slot, String binding, boolean canCast) {
        var skill = state.prepare(build.masters(), loadout, loadout.learned(binding));
        if (skill == null) return new EquippedSkillHud.Entry(slot, "", 0, EquippedSkillHud.State.BLOCKED);
        var definition = skill.definition();
        if (definition.passive()) return null;
        var name = PlainTextComponentSerializer.plainText().serialize(definition.name()).strip();
        synchronized (state.casting) {
            long remaining = state.casting.remaining(definition.cooldownId());
            if (remaining > 0) return new EquippedSkillHud.Entry(slot, name, remaining, EquippedSkillHud.State.COOLDOWN);
            var status = EquippedSkillHud.State.BLOCKED;
            if (canCast && denial(state, build, definition) == null) {
                var stats = SkillEffects.modifiers(player, castStats(build, skill.resolved()));
                status = switch (state.casting.preview(definition.cooldownId(), skill.resolved(), stats)) {
                    case ACCEPTED -> EquippedSkillHud.State.READY;
                    case NO_MANA -> EquippedSkillHud.State.MANA;
                    case NO_ENERGY -> EquippedSkillHud.State.ENERGY;
                    default -> EquippedSkillHud.State.BLOCKED;
                };
            }
            return new EquippedSkillHud.Entry(slot, name, 0, status);
        }
    }

    public SkillCasting.Vitals resourcePackVitals(Player player) {
        var state = current(player);
        return state == null || state.connection.reloading ? null : state.casting.vitals();
    }

    public double potionStat(Player player, String stat) {
        var values = supportStats(player);
        return values == null ? 0 : values.getOrDefault(stat, 0d);
    }

    public boolean canUsePotion(Player player) {
        return AttackActions.canFight(player) && resourcePackVitals(player) != null && !isCasting(player);
    }

    public void recoverFromPotion(Player player, List<PotionRecovery.Effect> recovery) {
        var state = current(player);
        if (state == null || !AttackActions.canFight(player) || SkillConditions.healingBlocked(player)) return;
        var vitals = state.casting.vitals();
        if (vitals == null) return;
        var stats = supportStats(player);
        if (stats == null) return;
        double support = 1 + Math.max(0, stats.getOrDefault("SUPPORT_POWER", 0d)) / 100;
        double maxHp = player.getAttributeValue(Attribute.MAX_HEALTH);
        double received = 1 + Math.max(0, stats.getOrDefault("HEALING_INCREASE", 0d)) / 100;
        for (var effect : recovery) {
            switch (effect.pool()) {
                case HP -> {
                    double amount = effect.amount(maxHp) * support * received * effects.hpRecoveryMultiplier(player);
                    float restored = restoreHealth(player, amount, maxHp);
                    if (restored > 0) resources.healed(player, player, restored);
                }
                case MP -> state.casting.recover(SkillDefinition.Resource.MANA, effect.amount(vitals.maxMana()) * support);
                case ENERGY -> state.casting.recover(SkillDefinition.Resource.ENERGY, effect.amount(vitals.maxEnergy()) * support);
            }
        }
    }

    public void recoverFromPet(Player player, double healthRatio, double manaRatio, double energyRatio, String skillName) {
        var state = current(player);
        if (state == null || !AttackActions.canFight(player)) return;
        var vitals = state.casting.vitals();
        if (vitals == null) return;
        if (healthRatio > 0 && !SkillConditions.healingBlocked(player)) {
            double maxHp = player.getAttributeValue(Attribute.MAX_HEALTH);
            var stats = supportStats(player);
            double received = stats == null ? 1d : 1d + Math.max(0, stats.getOrDefault("HEALING_INCREASE", 0d)) / 100;
            double amount = maxHp * healthRatio * received * effects.hpRecoveryMultiplier(player);
            float restored = restoreHealth(player, amount, maxHp);
            if (restored > 0 && PlayerSettings.enabled(player, PlayerSettingKey.DAMAGE_LOG_MESSAGE))
                api.messages().sendSystem(player, sessions.language(player), "P_5356",
                        Component.text(CombatDisplay.amount(restored)), Component.text(skillName));
        }
        state.casting.recover(SkillDefinition.Resource.MANA, vitals.maxMana() * manaRatio);
        state.casting.recover(SkillDefinition.Resource.ENERGY, vitals.maxEnergy() * energyRatio);
    }

    public void refillAfterLevelUp(Player player) {
        var state = current(player);
        if (state == null || state.connection.reloading || !AttackActions.canFight(player)) return;
        var build = build(player, state);
        var stats = new HashMap<>(SkillEffects.modifiers(player, build.stats().values()));
        boolean shieldEnabled = stats.getOrDefault("MAX_SHIELD", 0d) > 0d;
        restoreHealth(player, Double.MAX_VALUE, player.getAttributeValue(Attribute.MAX_HEALTH));
        refillLevelUpResources(state.casting, state.footwork, stats, shieldEnabled);
    }

    public static void refillLevelUpResources(SkillCasting casting, SkillFootwork footwork,
                                       Map<String, Double> stats, boolean shieldEnabled) {
        casting.refillAfterLevelUp(stats, shieldEnabled);
        footwork.refillCharges(stats.getOrDefault("DODGE_COUNT", 0d));
    }

    public void refillAfterFieldDeath(Player player) {
        var state = current(player);
        if (state == null || state.connection.reloading || player.isDead()) return;
        var build = build(player, state);
        var stats = new HashMap<>(SkillEffects.modifiers(player, build.stats().values()));
        boolean shieldEnabled = stats.getOrDefault("MAX_SHIELD", 0d) > 0d;
        refillFieldDeathResources(state.casting, state.footwork, stats, shieldEnabled);
    }

    public static void refillFieldDeathResources(SkillCasting casting, SkillFootwork footwork,
                                         Map<String, Double> stats, boolean shieldEnabled) {
        casting.refillAfterFieldDeath(stats, shieldEnabled);
        footwork.refillAfterDeath(stats.getOrDefault("DODGE_COUNT", 0d));
    }

    public void restoreFromNpc(Player player, String source) {
        var state = current(player);
        if (state == null || !AttackActions.canFight(player) || !state.casting.refillFromNpc()) return;
        float restored = refillNpcHealth(player, effects.hpRecoveryMultiplier(player));
        if (restored > 0 && PlayerSettings.enabled(player, PlayerSettingKey.DAMAGE_LOG_MESSAGE)) {
            var plain = dev.astralrecord.server.shared.text.MessageCatalog.plainText(source);
            api.messages().sendSystem(player, sessions.language(player), "P_5356",
                    Component.text(CombatDisplay.amount(restored)), Component.text(plain.isBlank() ? "NPC" : plain));
        }
        api.messages().sendSystem(player, sessions.language(player), "P_5114");
        dev.astralrecord.server.shared.gui.GuiSound.SUCCESS.play(player);
    }

    public static float refillNpcHealth(Player player, double multiplier) {
        double maxHp = player.getAttributeValue(Attribute.MAX_HEALTH);
        return restoreHealth(player, (maxHp - player.getHealth()) * multiplier, maxHp);
    }

    private static float restoreHealth(Player player, double amount, double maximum) {
        if (!(amount > 0) || !Double.isFinite(amount)) return 0;
        float before = player.getHealth();
        if (before >= maximum) return 0;
        player.setHealth((float) Math.min(maximum, before + amount));
        return Math.max(0, player.getHealth() - before);
    }

    public Component resourcePackCastProgress(Player player) {
        var state = current(player);
        if (state == null || state.connection.reloading) return Component.empty();
        return state.casting.hudProgress();
    }

    public long resourcePackDodgeWindowTicks(Player player) {
        var state = current(player);
        if (state == null || state.connection.reloading
                || !PlayerSettings.enabled(player, PlayerSettingKey.DODGE_CHARGE_DISPLAY)) return 0L;
        if (state.casting.isCasting() || !player.isSneaking() || player.getOpenInventory() != null
                || state.connection.inventory.skillPending() || SkillConditions.movementBlocked(player)) return 0L;
        return state.footwork.dodgeWindowRemainingTicks(player.getAliveTicks());
    }

    private boolean leftClick(Player player) {
        if (disks.attack(player)) return true;
        var state = current(player);
        if (state == null || state.connection.reloading || !AttackActions.canFight(player) || player.getOpenInventory() != null) return false;
        var loadout = state.syncedLoadout();
        if (loadout == null) return false;
        if (!loadout.selectedPreset().unlocked()) return true;
        String binding = loadout.selectedPreset().leftClick();
        if (NORMAL.equals(binding)) return state.casting.isCasting();
        if (binding != null) cast(player, binding);
        return true;
    }

    private boolean cast(Player player, String binding) {
        int slot = player.getHeldSlot();
        return cast(player, binding, slot, () -> player.getHeldSlot() == slot, result -> {});
    }

    public SkillLoadout loadout(Player player) {
        var state = current(player);
        return state == null ? null : state.syncedLoadout();
    }

    public boolean castFromDisk(Player player, int activeSlot, int weaponSlot, BooleanSupplier diskHeld,
                         Consumer<SkillCasting.Result> completion) {
        var state = current(player);
        var loadout = state == null ? null : state.syncedLoadout();
        if (loadout == null || !loadout.selectedPreset().unlocked() || activeSlot < 0
                || activeSlot >= loadout.activeSlotCount() || weaponSlot < 0 || weaponSlot >= 9) return false;
        String binding = loadout.selectedPreset().active().get(activeSlot);
        if (binding == null) return deny(player, state, "skill_disk_unassigned");
        if (weapon(player, state.build(state.connection.character, weaponSlot, masters.snapshot())).isAir())
            return deny(player, state, "skill_disk_weapon");
        return cast(player, binding, weaponSlot, diskHeld, completion);
    }

    private boolean cast(Player player, String binding, int weaponSlot, BooleanSupplier holding,
                         Consumer<SkillCasting.Result> completion) {
        Runtime state = current(player);
        if (state == null || !AttackActions.canFight(player) || StellaSeedTransfer.isLoading(player)
                || player.getOpenInventory() != null) return false;
        if (state.connection.inventory.skillPending()) return deny(player, state, "request_pending");
        var loadout = state.syncedLoadout();
        if (loadout == null || !loadout.selectedPreset().unlocked()) return false;
        long characterGeneration = state.connection.characterGeneration;
        Build build = state.build(state.connection.character, weaponSlot, masters.snapshot());
        ItemStack weapon = weapon(player, build);
        if (weapon.isAir() || !holding.getAsBoolean()) return false;
        Instance world = player.getInstance();
        long activity = state.activity.get();
        BooleanSupplier active = () -> current(player) == state && state.activity.get() == activity
                && !StellaSeedTransfer.isLoading(player) && AttackActions.canFight(player) && player.getInstance() == world;

        if (NORMAL.equals(binding)) {
            if (state.casting.isCasting() || !attacks.castBound(player, weaponSlot)) return false;
            completion.accept(SkillCasting.Result.ACCEPTED);
            return true;
        }
        var skill = loadout.learned(binding);
        if (skill == null) return deny(player, state, "skill_unlearned");
        var prepared = state.prepare(build.masters(), loadout, skill);
        if (prepared == null) return deny(player, state, "skill_missing");
        var definition = prepared.definition();
        String denial = eligibilityDenial(state, build, definition);
        if (denial != null) return deny(player, state, denial);
        String implementation = definition.implementationId();
        if (!effects.supports(implementation)) return deny(player, state, "skill_unavailable_effect");
        var resolved = prepared.resolved();
        var stats = new HashMap<>(SkillEffects.modifiers(player, castStats(build, resolved)));
        if (SkillConditions.castBlocked(player)) return deny(player, state, "skill_cast_failed");

        BooleanSupplier sameCastOwner = () -> state.connection.characterGeneration == characterGeneration;
        long heldGeneration = state.weaponActivity.get();
        BooleanSupplier weaponStillHeld = () -> holding.getAsBoolean() && state.weaponActivity.get() == heldGeneration
                && weapon.equals(weapon(player, state.build(state.connection.character, weaponSlot, masters.snapshot())));

        long castSeq = CAST_SEQUENCE.incrementAndGet();
        var plannedCosts = SkillCasting.costs(resolved, stats);
        SkillDefinition.Resource primaryResource = null;
        double primaryResourceCost = 0d;
        for (var costEntry : plannedCosts.entrySet()) {
            double val = costEntry.getValue() == null ? 0d : costEntry.getValue();
            if (val > 0d && (primaryResource == null
                    || val > primaryResourceCost
                    || (val == primaryResourceCost && costEntry.getKey().ordinal() < primaryResource.ordinal()))) {
                primaryResource = costEntry.getKey();
                primaryResourceCost = val;
            }
        }
        String primaryResourceType = primaryResource == null ? null : primaryResource.name();
        long plannedCastTicks = (long) Math.ceil(
                SkillCasting.duration(resolved.castTicks(), stats.getOrDefault("CAST_TIME_REDUCTION", 0d))
                        * SkillConditions.castTimeMultiplier(player));
        var telemetryMeta = new SkillEffects.TelemetryMeta(
                castSeq, definition.id(), definition.implementationId(), skill.level(),
                List.copyOf(resolved.sigils()), Math.max(0L, plannedCastTicks) * 50L,
                primaryResourceType, primaryResourceCost);

        var result = state.casting.start(player, definition, resolved, stats, () -> active.getAsBoolean()
                        && sameCastOwner.getAsBoolean() && player.getOpenInventory() == null && !state.connection.reloading
                        && weaponStillHeld.getAsBoolean() && !SkillConditions.castBlocked(player)
                        && stillPermitted(player, state, binding, weaponSlot, weapon),
                () -> {
                    state.lastSkillCastTick.set(player.getAliveTicks());
                    return effects.executeResult(player, implementation, resolved.params(), stats,
                            resolved.sigils(), resolved.behaviors(), state.casting::recoverEnergy, state.casting::recoverMana,
                            () -> active.getAsBoolean() && sameCastOwner.getAsBoolean(),
                            build.stats().weaponTag(), weaponStillHeld, telemetryMeta);
                },
                finished -> {
                    report(player, state, finished);
                    if (finished == SkillCasting.Result.ACCEPTED) {
                        if (!NORMAL.equals(definition.id())) attacks.clearDegradation(player);
                        signal.record(player, "SKILL_CAST", definition.id());
                        dispatchSkillCastHook(player, state, definition.id(), implementation, build.stats().weaponTag());
                    }
                    var listener = telemetry;
                    if (listener != null) listener.onSkillCast(player, telemetryMeta, finished);
                    completion.accept(finished);
                });
        if (result == SkillCasting.Result.ACCEPTED) {
            state.lastSkillCastTick.set(player.getAliveTicks());
        } else {
            var listener = telemetry;
            if (listener != null) listener.onSkillCast(player, telemetryMeta, result);
        }
        return report(player, state, result);
    }

    private boolean stillPermitted(Player player, Runtime state, String binding, int weaponSlot, ItemStack weapon) {
        var loadout = state.syncedLoadout();
        var skill = loadout == null ? null : loadout.learned(binding);
        var build = state.build(state.connection.character, weaponSlot, masters.snapshot());
        var definition = definition(build.masters(), skill == null ? null : skill.id());
        if (definition == null || !weapon.equals(weapon(player, build)) || eligibilityDenial(state, build, definition) != null)
            return false;
        return effects.supports(definition.implementationId());
    }

    private String denial(Runtime state, Build build, SkillDefinition definition) {
        String denial = eligibilityDenial(state, build, definition);
        if (denial != null) return denial;
        return effects.supports(definition.implementationId()) ? null : "skill_unavailable_effect";
    }

    public void dynamicScripts(ScriptSkillExecutor executor) {
        effects.dynamicScripts(executor);
    }

    private String eligibilityDenial(Runtime state, Build build, SkillDefinition definition) {
        String requirement = skillRequirementDenial(state, build, definition);
        return requirement != null ? requirement : definition.passive() ? "skill_unavailable_effect" : null;
    }

    private String skillRequirementDenial(Runtime state, Build build, SkillDefinition definition) {
        if (!permitted(state, build, definition.id())) return "skill_forbidden";
        if (build.character().level() < definition.requiredLevel()) return "skill_level_required";
        if (!definition.meetsStatuses(build.stats().values())) return "skill_status_required";
        return null;
    }

    public Function<SkillDefinition, Component> skillDisplayDenial(Player player) {
        var state = current(player);
        if (state == null) return definition -> null;
        return skillDisplayDenial(state, build(player, state));
    }

    private Function<SkillDefinition, Component> skillDisplayDenial(Runtime state, Build build) {
        return definition -> {
            String key = skillRequirementDenial(state, build, definition);
            if (key == null) return null;
            if ("skill_level_required".equals(key)) {
                return Component.text("必要レベル不足（現在 Lv." + build.character().level()
                        + " / 必要 Lv." + definition.requiredLevel() + "）", NamedTextColor.RED);
            }
            if ("skill_status_required".equals(key)) {
                var stats = build.stats().values();
                var missing = new ArrayList<String>();
                for (var req : definition.requiredStatuses()) {
                    double current = stats.getOrDefault(req.status(), 0d);
                    if (current < req.value()) {
                        String label = dev.astralrecord.server.shared.item.ItemTooltip.statusLabel(req.status());
                        String cur = dev.astralrecord.server.shared.item.ItemTooltip.formatStatusValue(req.status(), current);
                        String need = dev.astralrecord.server.shared.item.ItemTooltip.formatStatusValue(req.status(), req.value());
                        missing.add(label + " " + cur + "/" + need);
                    }
                }
                if (!missing.isEmpty()) {
                    return Component.text("必要能力値不足: " + String.join(", ", missing), NamedTextColor.RED);
                }
            }
            return api.messages().component(state.connection.language, key);
        };
    }

    private boolean permitted(Runtime state, Build build, String id) {
        return build.stats().permissions().contains(id) || state.treeSkills.contains(id);
    }

    private static Map<String, Double> castStats(Build build, SkillDefinition.Resolved resolved) {
        var stats = new HashMap<>(build.stats().values());
        resolved.bonuses().forEach((key, value) -> stats.merge(key, value, Double::sum));
        return stats;
    }

    private static SkillDefinition definition(MasterData.Snapshot masters, String id) {
        if (masters == null || id == null) return null;
        // 同一 Snapshot 内ではマスター JSON が不変のため、SkillDefinition をキャッシュして毎回の deepCopy() を避ける。
        DefinitionCache cache = definitionCache;
        if (cache == null || cache.masters() != masters) {
            cache = new DefinitionCache(masters, new ConcurrentHashMap<>());
            definitionCache = cache;
        }
        var found = cache.entries().computeIfAbsent(id, key -> {
            var row = masters.skill(key);
            return row == null ? java.util.Optional.empty() : java.util.Optional.of(new SkillDefinition(row));
        });
        return found.orElse(null);
    }

    private void tick() {
        justDodgeSprite.tick();
        players.forEach((player, state) -> {
            if (!current(player, state, state.connection.character)) return;
            if (StellaSeedTransfer.isLoading(player)) {
                // 読み込みを始める直前の詠唱や回避だけを止め、獲得済みのバフは残す。
                closeActionRing(player);
                state.casting.cancel(player, false); // 詠唱のタイトルは読み込み案内に切り替わっている。
                state.footwork.clear();
                return;
            }
            if (!AttackActions.canFight(player)) {
                interrupt(player);
                return;
            }
            state.syncedLoadout();
            Build build = build(player, state);
            SkillBuffs.setAttributeBase(player, build.stats().values());
            var stats = SkillEffects.modifiers(player, build.stats().values());
            state.casting.tick(player, stats);
            footwork(player, state, build, stats);
            if (!player.isSneaking()) {
                state.lastUnsneakTick.set(player.getAliveTicks());
            }
            if (player.getAliveTicks() % 5 == 0) {
                dispatchPassiveTicks(player, state, build, stats);
            }
        });
    }

    private void dispatchPassiveTicks(Player player, Runtime state, Build build, Map<String, Double> baseStats) {
        var dynamic = effects.dynamicScripts();
        if (dynamic == null) return;
        Instance world = player.getInstance();
        long activity = state.activity.get();
        BooleanSupplier active = () -> current(player) == state && state.activity.get() == activity
                && AttackActions.canFight(player) && player.getInstance() == world;
        var loadout = state.syncedLoadout();
        var passives = (loadout != null && loadout.selectedPreset().unlocked())
                ? activePassives(state, build) : List.<PreparedSkill>of();
        Set<String> currentTickIds = null;
        long now = player.getAliveTicks();
        boolean sneaking = player.isSneaking();
        boolean casting = state.casting.isCasting();
        boolean inSeat = InputSeat.active(player);
        long lastAtk = state.lastAttackTick.get();
        long lastCast = state.lastSkillCastTick.get();
        long lastDmg = state.lastDamagedTick.get();
        long lastUnsneak = state.lastUnsneakTick.get();
        for (var prepared : passives) {
            String implId = prepared.definition().implementationId();
            if (!dynamic.supportsHook(implId, "onTick")) continue;
            if (currentTickIds == null) currentTickIds = new HashSet<>(4);
            currentTickIds.add(implId);
            state.activeTickPassives.add(implId);
            if (dynamic.canSkipIdlePassiveTick(player, implId, sneaking, casting, inSeat)) {
                continue;
            }
            var resolved = prepared.resolved();
            Map<String, Double> mergedStats;
            if (resolved.bonuses().isEmpty()) {
                mergedStats = baseStats;
            } else {
                mergedStats = new HashMap<>(baseStats);
                resolved.bonuses().forEach((k, v) -> mergedStats.merge(k, v, Double::sum));
            }
            var cast = effects.createCast(player, resolved.params(), mergedStats, resolved.sigils(),
                    resolved.behaviors(), state.casting::recoverEnergy, state.casting::recoverMana, active,
                    build.stats().weaponTag(), active, id -> resources.passive(player, id), null);
            dynamic.executePassiveTick(implId, cast, now, sneaking, casting, inSeat, lastAtk, lastCast, lastDmg, lastUnsneak);
        }
        if (!state.activeTickPassives.isEmpty()) {
            for (String previousId : List.copyOf(state.activeTickPassives)) {
                if (currentTickIds != null && currentTickIds.contains(previousId)) continue;
                state.activeTickPassives.remove(previousId);
                var cast = effects.createCast(player, new com.google.gson.JsonObject(), baseStats, Set.of(),
                        state.casting::recoverEnergy, state.casting::recoverMana, active,
                        build.stats().weaponTag(), active, id -> resources.passive(player, id), null);
                dynamic.deactivatePassive(previousId, cast);
            }
        }
    }

    private void footwork(Player player, Runtime state, Build build, Map<String, Double> stats) {
        long now = player.getAliveTicks();
        var movement = state.footwork;
        movement.recharge(now, stats.getOrDefault("DODGE_COUNT", 0d));
        boolean sneaking = player.isSneaking();
        if (!movement.needsSneakCheck(sneaking)) return;
        boolean blocked = state.connection.reloading || state.connection.inventory.skillPending() || state.casting.isCasting()
                || SkillConditions.movementBlocked(player) || player.getOpenInventory() != null
                || InputSeat.active(player);
        if (!movement.observeSneak(sneaking, blocked)) return;
        if (!sneaking) {
            var start = movement.release();
            if (start == null || now - start.tick() >= SkillFootwork.SNEAK_DODGE_WINDOW_TICKS
                    || !player.isOnGround() || weapon(player, build).isAir()) return;
            boolean[] dodgedNow = { false };
            synchronized (state.casting) {
                GroundDodge.execute(player, movement, state.casting, start.point(), now, () -> {
                    state.footwork.dodged(now, DEFAULT_DODGE_INVULN_TICKS, DEFAULT_DODGE_ENERGY_RECOVERY);
                    dodgedNow[0] = true;
                });
            }
            if (dodgedNow[0]) {
                dispatchPassiveHook(player, state, "onDodge", null, 0d, false);
            }
            return;
        }
        if (player.isOnGround() && !weapon(player, build).isAir()) {
            movement.start(player.getPosition().asVec(), now);
        }
    }

    private PreparedSkill passive(Runtime state, Build build, String id) {
        if (state.connection.inventory.skillPending()) return null;
        var loadout = state.syncedLoadout();
        if (loadout == null || !loadout.selectedPreset().unlocked() || !permitted(state, build, id)) return null;
        var definition = definition(build.masters(), id);
        if (definition == null || !definition.passive() || build.character().level() < definition.requiredLevel()
                || !definition.meetsStatuses(build.stats().values())) return null;
        CharacterState.Skill selected = null;
        if (!definition.bindRequired()) {
            for (var skill : loadout.skills()) if (id.equals(skill.id()) && skill.learnedId() != null
                    && (selected == null || skill.level() > selected.level())) selected = skill;
        } else {
            int slots = loadout.usablePassiveSlots(state.player);
            for (int index = 0; index < slots; index++) {
                var skill = loadout.learned(loadout.selectedPreset().passive().get(index));
                if (skill != null && id.equals(skill.id()) && (selected == null || skill.level() > selected.level())) selected = skill;
            }
        }
        return state.prepare(build.masters(), loadout, selected);
    }

    public boolean isSelectingBedrockSkill(Player player) {
        return ring.isSelectingBedrock(player);
    }

    public void closeActionRing(Player player) {
        ring.close(player);
    }

    public void interrupt(Player player) {
        closeActionRing(player);
        SkillConditions.clear(player);
        SkillBuffs.clear(player);
        effects.clear(player);
        var state = players.get(player);
        if (state != null) synchronized (state.casting) {
            state.activity.incrementAndGet();
            state.activeTickPassives.clear();
            state.footwork.clear();
            state.casting.close(player);
        }
    }

    public void forget(Player player) {
        if (player.isOnline()) ring.close(player);
        ring.forget(player);
        SkillConditions.clear(player);
        SkillBuffs.clear(player);
        SkillBuffs.setAttributeBase(player, null);
        effects.clear(player);
        disks.forget(player);
        var state = players.remove(player);
        if (state != null) synchronized (state.casting) {
            state.casting.close(player);
        }
    }

    public void open(Player player, InventoryActions inventory) {
        var state = current(player);
        if (state == null) {
            var session = sessions.get(player);
            if (session != null && !session.transferring)
                api.messages().sendSystem(player, session.language, "inventory_loading");
            return;
        }
        var loadout = state.syncedLoadout();
        if (loadout == null) {
            reload(player, state);
            deny(player, state, "skill_loading");
            return;
        }
        showMenu(player, inventory, state, loadout);
    }

    public void openForgetFromNpc(Player player, InventoryActions inventory, BooleanSupplier reachable) {
        if (!reachable.getAsBoolean()) return;
        var state = current(player);
        if (state == null) {
            var session = sessions.get(player);
            if (session != null && !session.transferring)
                api.messages().sendSystem(player, session.language, "inventory_loading");
            return;
        }
        var loadout = state.syncedLoadout();
        if (loadout == null) {
            reload(player, state);
            deny(player, state, "skill_loading");
            return;
        }
        showForgetMenu(player, inventory, state, loadout, reachable, true);
    }

    private SkillMenus buildSkillMenus(Player player, InventoryActions inventory, Runtime state, SkillLoadout loadout) {
        var build = build(player, state);
        var allowed = new HashSet<>(build.stats().permissions());
        allowed.addAll(state.treeSkills);
        var ownedItems = new TreeMap<String, Long>(String.CASE_INSENSITIVE_ORDER);
        var invView = state.connection.inventory.view();
        if (invView != null && invView.accountId().equals(state.account)) {
            accumulateSkillMaterials(ownedItems, invView.entries());
            if (StorageService.hasStorageRemoteAccessToken(invView)) {
                var storage = invView.container("STORAGE");
                if (storage != null && storage.enabled()) accumulateSkillMaterials(ownedItems, storage.rows());
            }
        }
        return new SkillMenus(player, loadout, build.masters(), allowed, skillDisplayDenial(state, build),
                proposed -> edit(player, inventory, state, loadout, proposed, null),
                mutation -> edit(player, inventory, state, loadout, null, mutation),
                show -> materials(player, inventory, state, loadout, show),
                () -> inventory.menus.openMain(player), state.menuView, ownedItems,
                state.connection.guiPackReady, skillIconsReady(player),
                skillTooltips(player), api.messages(), state.connection.language);
    }

    private static void accumulateSkillMaterials(Map<String, Long> totals, List<InventoryStore.Entry> entries) {
        for (var entry : entries) {
            if (entry.quantity() <= 0 || entry.itemId() == null || entry.instanceId() != null
                    || (entry.instanceType() != null && !entry.instanceType().isBlank())) continue;
            totals.merge(entry.itemId(), entry.quantity(),
                    (left, right) -> right > Long.MAX_VALUE - left ? Long.MAX_VALUE : left + right);
        }
    }

    private void showMenu(Player player, InventoryActions inventory, Runtime state, SkillLoadout loadout) {
        buildSkillMenus(player, inventory, state, loadout).open();
    }

    private void showSkillDetails(Player player, InventoryActions inventory, Runtime state, SkillLoadout loadout,
                                  String skillId, UUID learnedId) {
        buildSkillMenus(player, inventory, state, loadout).openDetails(skillId, learnedId);
    }

    private void showForgetMenu(Player player, InventoryActions inventory, Runtime state, SkillLoadout loadout,
                                BooleanSupplier reachable, boolean playOpenSound) {
        if (!reachable.getAsBoolean()) {
            player.closeInventory();
            return;
        }
        var build = build(player, state);
        var allowed = new HashSet<>(build.stats().permissions());
        allowed.addAll(state.treeSkills);
        var invView = state.connection.inventory.view();
        var matchingView = invView != null && invView.accountId().equals(state.account) ? invView : null;
        new SkillForgetMenus(player, loadout, build.masters(), allowed, skillDisplayDenial(state, build), matchingView,
                (skill, paid) -> forgetSkill(player, inventory, state, loadout, skill, paid, reachable),
                state.forgetMenuView, state.connection.guiPackReady, skillIconsReady(player),
                skillTooltips(player), api.messages(), state.connection.language).open(playOpenSound);
    }

    private void forgetSkill(Player player, InventoryActions inventory, Runtime state, SkillLoadout expected,
                             CharacterState.Skill target, boolean paidForget, BooleanSupplier reachable) {
        if (current(player) != state || target == null || target.learnedId() == null) return;
        var live = state.syncedLoadout();
        if (live != expected) {
            if (live != null) showForgetMenu(player, inventory, state, live, reachable, false);
            return;
        }
        if (!reachable.getAsBoolean()) {
            player.closeInventory();
            return;
        }
        if (!state.busy.compareAndSet(false, true)) {
            deny(player, state, "request_pending");
            return;
        }
        var page = new OpenPage(player);
        var playerId = player.getUuid();
        var refreshTarget = new RefreshTarget.Forget(reachable);
        var skillDef = definition(masters.snapshot(), target.id());
        String displayName = skillDef != null ? skillDef.plainName() : target.id();
        if (!sessions.submit(state.connection, () -> {
            boolean staged = false;
            try {
                var character = state.connection.character;
                var lease = state.connection.leaseId;
                if (!current(player, state, character) || state.loadout != expected) return;
                if (!api.hasCharacterRuntime(playerId, state.account, lease)) throw new IOException("スキル保存セッションがありません");
                var operation = UUID.randomUUID();
                var snapshot = inventory.definitions(state.connection);
                var result = inventory.stageSkill(player, state.connection, state.account, lease, operation,
                        view -> paidForget
                                ? api.preparePaidForgetSkill(character, operation, expected, view, snapshot,
                                        target.learnedId(), SkillForgetMenus.PAID_FORGET_COST)
                                : api.prepareForgetSkill(character, expected, view, target.learnedId()));
                staged = true;
                result.whenComplete((saved, rejected) -> {
                    try {
                        if (rejected == null) {
                            applyLoadout(player, inventory, state, page, saved, false, refreshTarget);
                            sessions.onTick(player, state.connection, () -> {
                                if (current(player) == state) {
                                    dev.astralrecord.server.shared.gui.GuiSound.SUCCESS.play(player);
                                    String msg = paidForget
                                            ? displayName + " を忘却し、初回習得素材を受け取りました。"
                                            : displayName + " を忘却しました。";
                                    api.messages().sendSystemBody(player, state.connection.language,
                                            Component.text(msg, NamedTextColor.GREEN));
                                }
                            });
                        } else {
                            Throwable cause = rejected instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : rejected;
                            if (cause instanceof InventoryStore.InvalidMove denied) {
                                sessions.onTick(player, state.connection, () -> {
                                    if (current(player) == state) {
                                        dev.astralrecord.server.shared.gui.GuiSound.DENY.play(player);
                                        api.messages().sendSystemBody(player, state.connection.language,
                                                dev.astralrecord.server.shared.text.MessageCatalog.legacy(denied.getMessage())
                                                        .colorIfAbsent(NamedTextColor.RED));
                                    }
                                });
                            } else {
                                if (!(cause instanceof CancellationException)) {
                                    ServerExceptions.report("SkillActions#forgetSkill", cause);
                                }
                                reconcile(player, inventory, state, page, refreshTarget);
                            }
                        }
                    } finally {
                        release(player, state);
                    }
                });
                try {
                    inventory.saveStagedSkill(state.connection);
                } catch (IOException uncertain) {
                    ServerExceptions.report("SkillActions#forgetSkill", uncertain);
                    if (!result.isDone()) sessions.onTick(player, state.connection,
                            () -> deny(player, state, "request_pending"));
                }
            } catch (InventoryStore.InvalidMove denied) {
                sessions.onTick(player, state.connection, () -> {
                    if (current(player) == state) {
                        dev.astralrecord.server.shared.gui.GuiSound.DENY.play(player);
                        api.messages().sendSystemBody(player, state.connection.language,
                                dev.astralrecord.server.shared.text.MessageCatalog.legacy(denied.getMessage())
                                        .colorIfAbsent(NamedTextColor.RED));
                    }
                });
            } catch (IOException | RuntimeException failed) {
                ServerExceptions.report("SkillActions#forgetSkill", failed);
                if (!staged) reconcile(player, inventory, state, page, refreshTarget);
            } finally {
                if (!staged) release(player, state);
            }
        })) {
            state.busy.set(false);
            deny(player, state, "request_pending");
        }
    }

    private void materials(Player player, InventoryActions inventory, Runtime state, SkillLoadout expected,
                           Consumer<List<InventoryStore.Entry>> show) {
        if (current(player) != state || state.connection.inventory.skillPending()) return;
        var live = state.syncedLoadout();
        if (live != expected) {
            if (live != null) showMenu(player, inventory, state, live);
            return;
        }
        var page = new OpenPage(player);
        inventory.readLocal(player, view -> {
            if (current(player) == state && state.syncedLoadout() == expected && page.stillOpen(player)) show.accept(view.entries());
        }, failure -> deny(player, state, "skill_loading"));
    }

    private void edit(Player player, InventoryActions inventory, Runtime state, SkillLoadout expected,
                      SkillLoadout proposal, SkillMenus.Mutation mutation) {
        if (current(player) != state || proposal == expected) return;
        var live = state.syncedLoadout();
        if (live != expected) {
            if (live != null) showMenu(player, inventory, state, live);
            return;
        }
        if (!state.busy.compareAndSet(false, true)) {
            deny(player, state, "request_pending");
            return;
        }
        var page = new OpenPage(player);
        var playerId = player.getUuid();
        int slot = player.getHeldSlot();
        RefreshTarget refreshTarget = mutation != null
                && (mutation.kind() == SkillMenus.Kind.LEARN || mutation.kind() == SkillMenus.Kind.LEVEL_UP)
                ? new RefreshTarget.Details(mutation.skillId(), mutation.learnedId())
                : new RefreshTarget.Main();
        if (!sessions.submit(state.connection, () -> {
            boolean staged = false;
            try {
                var character = state.connection.character;
                var lease = state.connection.leaseId;
                if (!current(player, state, character) || state.loadout != expected) return;
                if (!api.hasCharacterRuntime(playerId, state.account, lease)) throw new IOException("スキル保存セッションがありません");
                var operation = UUID.randomUUID();
                if (proposal != null) {
                    var saved = retry(() -> api.saveSkillLoadout(character, lease, operation, proposal));
                    applyLoadout(player, inventory, state, page, saved, false, refreshTarget);
                    return;
                }

                var snapshot = inventory.definitions(state.connection);
                if (mutation.kind() == SkillMenus.Kind.LEARN
                        && !permitted(state, state.build(character, slot, snapshot), mutation.skillId())) {
                    sessions.onTick(player, state.connection, () -> {
                        if (current(player) == state) deny(player, state, "skill_forbidden");
                    });
                    return;
                }
                var result = inventory.stageSkill(player, state.connection, state.account, lease, operation,
                        view -> switch (mutation.kind()) {
                            case LEARN -> api.prepareLearnSkill(character, operation, expected, view, snapshot, mutation.skillId());
                            case LEVEL_UP -> api.prepareLevelUpSkill(character, expected, view, snapshot, mutation.learnedId());
                            case ATTACH -> api.prepareAttachSkillSigil(character, operation, expected, view, snapshot,
                                    mutation.learnedId(), mutation.orbEntry(), mutation.sigil());
                        });
                staged = true;
                result.whenComplete((saved, rejected) -> {
                    try {
                        if (rejected == null) {
                            applyLoadout(player, inventory, state, page, saved, false, refreshTarget);
                            sessions.onTick(player, state.connection, () -> {
                                if (current(player) == state) {
                                    dev.astralrecord.server.shared.gui.GuiSound.SUCCESS.play(player);
                                }
                            });
                        } else {
                            Throwable cause = rejected instanceof CompletionException ce && ce.getCause() != null ? ce.getCause() : rejected;
                            if (!(cause instanceof InventoryStore.InvalidMove) && !(cause instanceof CancellationException)) {
                                ServerExceptions.report("SkillActions#edit", cause);
                            }
                            reconcile(player, inventory, state, page, refreshTarget);
                        }
                    } finally {
                        release(player, state);
                    }
                });
                try {
                    inventory.saveStagedSkill(state.connection);
                } catch (IOException uncertain) {
                    ServerExceptions.report("SkillActions#edit", uncertain);
                    if (!result.isDone()) sessions.onTick(player, state.connection,
                            () -> deny(player, state, "request_pending"));
                }
            } catch (InventoryStore.InvalidMove denied) {
                // 所持・条件不整合などの仕様上の拒否。
                sessions.onTick(player, state.connection, () -> {
                    if (current(player) == state) {
                        dev.astralrecord.server.shared.gui.GuiSound.DENY.play(player);
                        api.messages().sendSystemBody(player, state.connection.language,
                                dev.astralrecord.server.shared.text.MessageCatalog.legacy(denied.getMessage())
                                        .colorIfAbsent(NamedTextColor.RED));
                    }
                });
            } catch (IOException | RuntimeException failed) {
                ServerExceptions.report("SkillActions#edit", failed);
                if (!staged) reconcile(player, inventory, state, page, refreshTarget);
            } finally {
                if (!staged) release(player, state);
            }
        })) {
            state.busy.set(false);
            deny(player, state, "request_pending");
        }
    }

    private void reconcile(Player player, InventoryActions inventory, Runtime state, OpenPage page, RefreshTarget target) {
        if (current(player) != state) return;
        SkillLoadout saved = null;
        try {
            saved = api.loadSkillLoadout(state.connection.character);
        } catch (IOException | RuntimeException unavailable) {
            // 再読込できない間は既存のスキル表示を使わない。
            ServerExceptions.report("SkillActions#reconcile", unavailable);
        }
        applyLoadout(player, inventory, state, page, saved, true, target);
    }

    private void applyLoadout(Player player, InventoryActions inventory, Runtime state, OpenPage page,
                              SkillLoadout saved, boolean retryMessage, RefreshTarget target) {
        sessions.onTick(player, state.connection, () -> {
            if (players.get(player) != state || state.connection.character == null
                    || !state.account.equals(state.connection.character.accountId())) return;
            var previous = state.loadout;
            SkillLoadout synced = state.replaceLoadout(saved);
            state.bindingActivity.incrementAndGet();
            if (current(player) != state) return;
            if (synced != null && previous != null) recordChanges(player, previous, synced);
            var telemetryListener = this.telemetry;
            if (telemetryListener != null && synced != null && state.connection.character != null) {
                telemetryListener.onBuildSnapshot(player, state.connection.character, synced, state.treeSkills);
            }
            if (retryMessage) deny(player, state, "skill_save_failed");
            if (page.stillOpen(player)) {
                if (synced == null) {
                    player.closeInventory();
                } else if (target instanceof RefreshTarget.Details details) {
                    showSkillDetails(player, inventory, state, synced, details.skillId(), details.learnedId());
                } else if (target instanceof RefreshTarget.Forget forget) {
                    showForgetMenu(player, inventory, state, synced, forget.reachable(), false);
                } else {
                    showMenu(player, inventory, state, synced);
                }
            }
        });
    }

    private void recordChanges(Player player, SkillLoadout previous, SkillLoadout saved) {
        for (var skill : saved.skills()) {
            if (skill.learnedId() == null) continue;
            var before = previous.learned(skill.learnedId().toString());
            if (before == null) signal.record(player, "SKILL_LEARNED", skill.id());
            else if (skill.level() > before.level()) signal.record(player, "SKILL_ENHANCED", skill.id());
        }
        var oldPreset = previous.selectedPreset();
        var preset = saved.selectedPreset();
        if (!preset.unlocked()) return;
        recordBindings(player, saved, oldPreset.active().subList(0, SkillLoadout.RING_SLOTS),
                preset.active().subList(0, SkillLoadout.RING_SLOTS), "SKILL_BOUND");
        recordBindings(player, saved, oldPreset.passive().subList(0, previous.usablePassiveSlots(player)),
                preset.passive().subList(0, saved.usablePassiveSlots(player)), "PASSIVE_SKILL_BOUND");
    }

    private void recordBindings(Player player, SkillLoadout saved, List<String> previous, List<String> bindings, String type) {
        for (String binding : new HashSet<>(bindings)) {
            if (previous.contains(binding)) continue;
            var skill = saved.learned(binding);
            if (skill != null) signal.record(player, type, skill.id());
        }
    }

    private void release(Player player, Runtime state) {
        sessions.onTick(player, state.connection, () -> state.busy.set(false));
    }

    @FunctionalInterface
    private interface Save { SkillLoadout run() throws IOException; }

    private static SkillLoadout retry(Save save) throws IOException {
        try {
            return save.run();
        } catch (AstralApi.SnapshotConflict | InventoryStore.InvalidMove rejected) {
            throw rejected;
        } catch (IOException uncertain) {
            // 応答不明な初回失敗のみ 1 回再試行する（再試行失敗は呼び出し元へ送出）。
            return save.run();
        }
    }

    private boolean report(Player player, Runtime state, SkillCasting.Result result) {
        if (result == SkillCasting.Result.ACCEPTED) return true;
        if (result == SkillCasting.Result.CANCELLED) return false;
        String text = switch (result) {
            case BUSY -> "skill_cast_busy";
            case COOLDOWN -> "skill_cooldown";
            case NO_MANA -> "skill_no_mana";
            case NO_ENERGY -> "skill_no_energy";
            case NO_GUARD -> "skill_no_guard";
            default -> "skill_cast_failed";
        };
        return deny(player, state, text);
    }

    private boolean deny(Player player, Runtime state, String key) {
        dev.astralrecord.server.shared.gui.GuiSound.DENY.play(player);
        api.messages().sendSystem(player, state.connection.language, key);
        return false;
    }
}
