package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.feature.combat.CombatLog;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.NormalAttack;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.inventory.item.PotionRecovery;
import dev.astralrecord.server.feature.skill.scripting.program.CurseWeavingProgram;
import dev.astralrecord.server.feature.skill.scripting.DefensePrograms;
import dev.astralrecord.server.feature.skill.scripting.DefensePilotDeployment.CastRules;
import dev.astralrecord.server.feature.skill.scripting.program.ConditionStrikeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.PrismConditionProgram;
import dev.astralrecord.server.feature.skill.scripting.program.HunterSpellStepProgram;
import dev.astralrecord.server.feature.skill.scripting.HunterSpellStepPublication;
import dev.astralrecord.server.feature.skill.scripting.program.GuardConvertProgram;
import dev.astralrecord.server.feature.skill.scripting.program.ShieldRechargeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.AirShiftProgram;
import dev.astralrecord.server.feature.skill.scripting.program.WraithStepProgram;
import dev.astralrecord.server.feature.skill.scripting.program.MeleeDualCrestProgram;
import dev.astralrecord.server.feature.skill.scripting.program.BastionStrikeProgram;
import dev.astralrecord.server.feature.skill.scripting.program.StarweaveFollowupProgram;
import dev.astralrecord.server.feature.skill.effect.RangedNormalBow;
import dev.astralrecord.server.feature.skill.effect.compiled.CompiledBastionStrikeEffect;
import dev.astralrecord.server.feature.skill.scripting.program.MeditationProgram;
import dev.astralrecord.server.infrastructure.scripting.ActivePrograms;
import dev.astralrecord.server.infrastructure.scripting.ActivePrograms.Route;
import dev.astralrecord.server.feature.skill.scripting.program.PassiveDefenseProgram.Owner;
import dev.astralrecord.server.feature.skill.scripting.ShieldActivationLoader;
import dev.astralrecord.server.feature.skill.scripting.program.ShieldActivationProgram;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.skill.effect.MagicArcaneFlow;
import dev.astralrecord.server.feature.skill.effect.legacy.DefensiveMigrationEffects;
import dev.astralrecord.server.feature.skill.effect.legacy.RangedMigrationEffects;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.ActiveInvocation;
import dev.astralrecord.server.feature.skill.effect.SkillEffects.Execution;
import dev.astralrecord.server.feature.skill.gui.SkillMenus;
import dev.astralrecord.server.feature.skill.gui.SkillGuiIcons.Tooltip;
import dev.astralrecord.server.feature.skill.hud.EquippedSkillHud;
import dev.astralrecord.server.feature.skill.hud.ActionRingCooldownGlyphs;
import dev.astralrecord.server.feature.skill.input.ActionRing;
import dev.astralrecord.server.feature.player.status.CharacterSkillStats;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityPose;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.Damage;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerChangeHeldSlotEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.core.ServerResourcePack;
import dev.astralrecord.server.feature.challenge.ChallengeActions;
import dev.astralrecord.server.feature.combat.AttackActions;
import dev.astralrecord.server.feature.combat.CombatDisplay;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.player.DodgeChargeHud;
import dev.astralrecord.server.feature.player.DodgeEffects;
import dev.astralrecord.server.feature.player.GroundDodge;
import dev.astralrecord.server.feature.player.JustDodgeSprite;

/** 接続の保存キューとサーバーのスキル入力・画面を結ぶ。 */
public final class SkillActions {
    private static final String MEDITATION = MeditationProgram.ID;
    private static final String NORMAL = SkillLoadout.NORMAL_ATTACK;
    private static final String GUARD = "paladin_guard_convert";
    private static final String JUST_DODGE = "administrator_just_dodge";
    private static final String BLINK = "mage_blink";
    private static final String DEFENSE_CONVERSION = "paladin_defense_conversion";
    private static final String SHIELD_ACTIVATION = ShieldActivationLoader.KEY.id();
    private static final Double ZERO_SHIELD = 0d;
    private final AstralApi api;
    private final MasterData masters;
    private final PlayerSessions sessions;
    private final SkillEffects effects;
    private final AttackActions attacks;
    private final DefensePrograms defensePrograms;
    private final ActivePrograms<ActiveInvocation, Execution> activePrograms;
    private final Function<MasterData.Snapshot, ShieldActivationProgram.Published> shieldPrograms;
    private final Function<MasterData.Snapshot, CastRules> castRules;
    private final Predicate<LivingEntity> enemy;
    private final Resources resources = new Resources();
    private final Map<Player, Runtime> players = new ConcurrentHashMap<>();
    private final ActionRing ring;
    private final SkillDisks disks;
    private final boolean javaRingArt;
    private java.util.function.BiConsumer<Player, CombatMob> dodged = (player, attacker) -> {};
    private AttackActions.HitListener hits = (player, target, applied, finalDamage, critical, defeated) -> {};
    private AttackActions.HitListener starweaveHits;
    private BiPredicate<Player, Player> party = (player, other) -> player == other;
    private SkillSignal signal = (player, type, id) -> {};
    private volatile TelemetryListener telemetry;
    private static final AtomicLong CAST_SEQUENCE = new AtomicLong();
    private ChallengeActions challenges;
    private JustDodgeSprite justDodgeSprite = new JustDodgeSprite(player -> false);
    private SkillImpactSprite healArrowImpact = new SkillImpactSprite(player -> false, player -> false);
    private AstralEdgeVisuals astralEdgeVisuals = new AstralEdgeVisuals(player -> false);
    private AdventurerSkillVisuals adventurerSkillVisuals = new AdventurerSkillVisuals(player -> false);
    private Predicate<Player> campfireSoundReady = player -> false;
    private Predicate<Player> skillSoundsReady = player -> false;
    private Predicate<Player> adventurerSkillSoundsReady = player -> false;
    private Predicate<Player> bedrockSkillIcons = player -> false;
    private Predicate<Player> javaSkillTooltips = player -> false;
    private Predicate<Player> bedrockSkillTooltips = player -> false;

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
        public final HunterSpellStepBinding spellStep;
        public final AtomicBoolean busy = new AtomicBoolean();
        public final AtomicLong activity = new AtomicLong();
        public final AtomicLong weaponActivity = new AtomicLong();
        public final AtomicLong bindingActivity = new AtomicLong();
        public volatile SkillLoadout loadout;
        public volatile Set<String> treeSkills = Set.of();
        public boolean treeSkillsConfirmed;
        public SkillEffects.DeathAnchor death;
        public SkillEffects.DeathAnchor resurrection;
        public final SkillFootwork footwork = new SkillFootwork();
        public final SkillMenus.ViewState menuView = new SkillMenus.ViewState();
        private Build build;
        private MasterData.Snapshot definitionMasters;
        private SkillLoadout definitionLoadout;
        private final Map<String, PreparedSkill> prepared = new HashMap<>();

        public Runtime(Player player, Session connection, UUID account, SkillCasting casting) {
            this.player = player;
            this.connection = connection;
            this.account = account;
            this.casting = casting;
            this.spellStep = new HunterSpellStepBinding(() -> Thread.holdsLock(casting), 20);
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
    }

    private record Build(CharacterState character, int slot, MasterData.Snapshot masters, CharacterSkillStats stats) {}
    private record PreparedSkill(SkillDefinition definition, SkillDefinition.Resolved resolved, int level) {}
    private record OpenPage(AbstractInventory window, AbstractInventory content) {
        public OpenPage(Player player) { this(player.getOpenInventory(), BedrockInventoryBridge.page(player.getOpenInventory())); }
        public boolean stillOpen(Player player) {
            return player.getOpenInventory() == window && BedrockInventoryBridge.page(window) == content;
        }
    }

    private enum ShieldGate { ENABLED, DISABLED, STALE_CHARACTER }

    /** 指定のマスターに対応する公開プランだけを、I/O や待機なしで取得する。未公開なら null。 */
    public SkillActions(AstralApi api, MasterData masters, PlayerSessions sessions, InventoryActions inventory,
                 boolean javaRingArt, boolean javaRingLabel, AttackActions attacks, Predicate<Entity> npc,
                 DefensePrograms defensePrograms, ActivePrograms<ActiveInvocation, Execution> activePrograms,
                 Function<MasterData.Snapshot, ShieldActivationProgram.Published> shieldPrograms) {
        this(api, masters, sessions, inventory, javaRingArt, javaRingLabel, attacks, npc, defensePrograms,
                activePrograms, shieldPrograms, null);
    }

    public SkillActions(AstralApi api, MasterData masters, PlayerSessions sessions, InventoryActions inventory,
                 boolean javaRingArt, boolean javaRingLabel, AttackActions attacks, Predicate<Entity> npc,
                 DefensePrograms defensePrograms, ActivePrograms<ActiveInvocation, Execution> activePrograms,
                 Function<MasterData.Snapshot, ShieldActivationProgram.Published> shieldPrograms,
                 Function<MasterData.Snapshot, CastRules> castRules) {
        this.api = api;
        this.masters = masters;
        this.sessions = sessions;
        this.javaRingArt = javaRingArt;
        this.attacks = attacks;
        this.defensePrograms = java.util.Objects.requireNonNull(defensePrograms);
        this.activePrograms = java.util.Objects.requireNonNull(activePrograms);
        this.shieldPrograms = Objects.requireNonNull(shieldPrograms);
        this.castRules = castRules;
        defenseGeneration().required(DEFENSE_CONVERSION);
        enemy = target -> target instanceof CombatMob && AttackActions.combatTarget(target, npc);
        effects = new SkillEffects(this::supportStats, enemy, resources);
        disks = new SkillDisks(api, masters, sessions, inventory, this);
        ring = new ActionRing(this::ringContext, this::cast, javaRingLabel, npc);
        attacks.skills(disks::isHeld, this::leftClick, this::interruptMeditation);
        attacks.prepareSkill(this::prepareWeaponSkill);
        attacks.prepareExtraBow(this::prepareExtraBow);
    }

    public void skillSprites(ServerResourcePack.Features features, BedrockSkillSpriteReadiness bedrock) {
        campfireSoundReady = player -> ServerResourcePack.javaCampfireRecoveryReady(player, features);
        skillSoundsReady = player -> ServerResourcePack.javaSkillSoundsReady(player, features);
        adventurerSkillSoundsReady = player -> ServerResourcePack.javaAdventurerSkillSoundsReady(player, features);
        justDodgeSprite = new JustDodgeSprite(viewer -> ServerResourcePack.javaSkillEffectsReady(viewer, features),
                bedrock::ready);
        healArrowImpact = new SkillImpactSprite(viewer -> ServerResourcePack.javaSkillEffectsReady(viewer, features), bedrock::ready);
        astralEdgeVisuals = new AstralEdgeVisuals(viewer -> ServerResourcePack.javaSkillVisualsReady(viewer, features));
        adventurerSkillVisuals = new AdventurerSkillVisuals(viewer -> ServerResourcePack.javaAdventurerSkillVisualsReady(viewer, features));
        bedrockSkillIcons = bedrock::iconsReady;
        javaSkillTooltips = player -> ServerResourcePack.javaSkillTooltipsReady(player, features);
        bedrockSkillTooltips = bedrock::tooltipsReady;
    }

    public void hitListener(AttackActions.HitListener hits) { this.hits = hits; }

    /** 通常攻撃のペット・装備・スキルブック通知を含まない基本戦闘集計だけを接続する。 */
    public void starweaveHitListener(AttackActions.HitListener hits) {
        this.starweaveHits = Objects.requireNonNull(hits);
    }

    public void dodgeListener(java.util.function.BiConsumer<Player, CombatMob> listener) { this.dodged = listener; }


    public void sameParty(BiPredicate<Player, Player> sameParty) { party = sameParty; }

    public void guideSignals(SkillSignal signal) { this.signal = signal; }

    public void connectChallenges(ChallengeActions challenges) {
        this.challenges = challenges;
        challenges.onSkillRevivePending(this::recordDeath);
    }

    private void recordDeath(Player player) {
        var state = players.get(player);
        if (state != null && player.getInstance() != null) synchronized (state) {
            state.death = new SkillEffects.DeathAnchor(player.getInstance(), player.getPosition().asVec(), UUID.randomUUID());
            state.resurrection = null;
        }
        interrupt(player);
    }

    private static final Double ZERO_DEFENSE_ATTACK = 0d;

    public CombatDefense defense(Player player, CombatDefense base) {
        var state = current(player);
        if (state == null) return base;
        var rules = defenseGeneration();
        // 公開済みのスクリプトと同じマスターで、対象キャラクターの発動条件を解決する。
        long ownerGeneration = state.connection.characterGeneration;
        var character = state.connection.character;
        if (!current(player, state, character)) return base;
        var build = state.build(character, player.getHeldSlot(), rules.masters());
        var bound = passive(state, build, DEFENSE_CONVERSION);
        var owner = new Owner(state.connection.connectionIdentity(), state.account, ownerGeneration);
        boolean eligible = bound != null && state.connection.characterGeneration == ownerGeneration
                && state.connection.character == character && current(player, state, character);
        String implementation = eligible ? bound.definition().implementationId() : DEFENSE_CONVERSION;
        double addition = rules.required(implementation).additionForSnapshot(build.masters(), owner, eligible ? owner : null,
                build.stats().values().getOrDefault("ATTACK", ZERO_DEFENSE_ATTACK));
        var values = SkillEffects.modifiers(player, Map.of("EVASION", base.evasion(), "DEFENSE", base.general() + addition,
                "MELEE_DEFENSE", base.melee(), "RANGED_DEFENSE", base.ranged(), "MAGIC_DEFENSE", base.magic()));
        return new CombatDefense(values.get("EVASION"), values.get("DEFENSE"), values.get("MELEE_DEFENSE"),
                values.get("RANGED_DEFENSE"), values.get("MAGIC_DEFENSE"));
    }

    private DefensePrograms.Snapshot defenseGeneration() {
        return java.util.Objects.requireNonNull(defensePrograms.current(), "Incoming defense script generation is not ready");
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        ring.register(events, event -> challenges != null && challenges.useDungeonBlock(event));
        disks.register(events);
        events.addListener(PlayerChangeHeldSlotEvent.class, event -> {
            var state = players.get(event.getPlayer());
            if (state != null && !event.isCancelled() && event.getOldSlot() != event.getNewSlot()) {
                state.weaponActivity.incrementAndGet();
                var player = event.getPlayer();
                if (current(player) == state && !state.connection.inventory.skillPending()
                        && SkillEffects.orreryInProgress(player)) {
                    reconcileOrrery(player, state,
                            state.build(state.connection.character, event.getNewSlot(), masters.snapshot()));
                }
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
        MinecraftServer.getSchedulerManager().scheduleTask(this::tick, TaskSchedule.nextTick(), TaskSchedule.tick(1));
    }

    private void receiveDamage(EntityDamageEvent event) {
        if (event.isCancelled() || !(event.getEntity() instanceof Player player)) return;
        if (challenges != null && challenges.blocksIncomingDamage(player)) {
            event.setCancelled(true);
            return;
        }
        var state = current(player);
        if (state == null) return;
        state.casting.interruptMeditation(player);
        double raw = event.getDamage().getAmount();
        var source = event.getDamage().getAttacker();
        if (source instanceof LivingEntity attacker && attacker != player && raw > 0) {
            boolean countered = effects.counter(player, attacker);
            var dodge = countered ? SkillFootwork.Evade.NONE : state.footwork.evade(player.getAliveTicks(), state.casting);
            if (countered || dodge != SkillFootwork.Evade.NONE) {
                event.getDamage().getTag(CombatLog.ATTACK.defaultValue(CombatLog.UNKNOWN)).miss(player, false);
                event.setCancelled(true);
                if (dodge != SkillFootwork.Evade.NONE) {
                    DodgeEffects.negated(player, dodge == SkillFootwork.Evade.FIRST);
                    justDodgeSprite.show(player);
                    if (attacker instanceof CombatMob mob) dodged.accept(player, mob);
                }
                return;
            }
        }
        double incoming = incomingDamageMultiplier(player, event.getDamage());
        if (CombatMob.normalDamageReductionPending(event.getDamage())) {
            // SkillDamage 等の割合適用済みダメージは、この通常攻撃用の処理を通さない。
            String rate = "DAMAGE_REDUCTION_RATE";
            double base = build(player, state).stats().values().getOrDefault(rate, 0d);
            double reduction = SkillBuffs.values(player, Map.of(rate, base)).getOrDefault(rate, 0d);
            if (Double.isFinite(reduction)) incoming *= 1d - Math.clamp(reduction, 0d, 100d) / 100d;
        }
        if (BastionStrikeProgram.shieldBreaking(source instanceof LivingEntity,
                state.casting.currentShield(), raw * incoming)) {
            var build = build(player, state);
            var rules = castRules == null ? null : castRules.apply(build.masters());
            var published = rules == null ? null : rules.bastionStrike();
            var bastion = published == null || !published.matches(build.masters(), rules.active().generation())
                    ? null : passive(state, build, BastionStrikeProgram.ID);
            if (bastion != null && state.casting.remaining(bastion.definition().cooldownId()) == 0
                    && CompiledBastionStrikeEffect.tryNegate(player,
                    published.program().resolve(bastion.resolved(), bastion.level()), state.casting.currentMana(),
                    SkillEffects.modifiers(player, build.stats().values()), resources, enemy)) {
                state.casting.startCooldown(bastion.definition().cooldownId(), bastion.resolved().cooldownTicks());
                event.setCancelled(true);
                return;
            }
        }
        double health = state.casting.shieldDamage(raw * incoming);
        double absorbed = Math.max(0, raw * incoming - health);
        if (absorbed > 0) {
            event.getDamage().setTag(CombatLog.ABSORBED, absorbed);
            if (challenges != null) challenges.recordEncounterTaken(player, absorbed);
        }
        state.casting.recordGuardDamage(raw, health, player.getAttributeValue(Attribute.MAX_HEALTH),
                guardProgram(masters.snapshot()));
        var share = DefensiveMigrationEffects.redirect(player, health);
        if (share != null && current(share.protector()) != null && AttackActions.canFight(share.protector())) {
            var protector = share.protector();
            var encounter = player.getInstance();
            var log = event.getDamage().getTag(CombatLog.ATTACK.defaultValue(CombatLog.UNKNOWN));
            protector.scheduler().scheduleNextTick(() -> {
                if (encounter != protector.getInstance() || encounter != player.getInstance() || !AttackActions.canFight(protector)
                        || protector.isInvulnerable()
                        || challenges != null && challenges.blocksIncomingDamage(protector)) return;
                double before = CombatLog.health(protector);
                boolean defeated = challenges != null && challenges.handleRedirectedLethalDamage(protector, share.protectorDamage());
                if (!defeated) protector.setHealth((float) Math.max(0d, before - share.protectorDamage()));
                double after = defeated ? 0d : CombatLog.health(protector);
                if (after < before) {
                    if (challenges != null && !defeated) challenges.recordEncounterTaken(protector, before - after);
                    var redirectTelemetry = this.telemetry;
                    if (redirectTelemetry != null) {
                        redirectTelemetry.onDamageTaken(protector, source instanceof LivingEntity le ? le : null, before - after);
                    }
                    log.hit(protector, false, before - after, false, before, after, CombatLog.maximum(protector));
                }
            });
            health = share.targetDamage();
        }
        if (health <= 0) event.setCancelled(true);
        else {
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
    }

    public static double incomingDamageMultiplier(Player player, Damage damage) {
        return SkillBuffs.values(player, Map.of("INCOMING_DAMAGE_MULTIPLIER", 1d))
                .getOrDefault("INCOMING_DAMAGE_MULTIPLIER", 1d)
                * DefensiveMigrationEffects.remainingIncomingMultiplier(player, damage);
    }

    private final class Resources implements SkillEffects.Resources {
        @Override public Set<Player> showHealArrowImpact(Player source, Vec center, String implementationId) {
            var variant = SkillImpactSprite.Variant.fromImplementationId(implementationId);
            return variant == SkillImpactSprite.Variant.NORMAL || variant == SkillImpactSprite.Variant.ALPHA
                    ? packedImpact(source, center, variant) : Set.of();
        }

        @Override public Set<Player> showBlastArrowWallImpact(Player source, Vec center) {
            return packedImpact(source, center, SkillImpactSprite.Variant.BLAST_ARROW);
        }

        @Override public void showSpectralAttunementImpact(Player source, Vec center) {
            packedImpact(source, center, SkillImpactSprite.Variant.SPECTRAL_ATTUNEMENT);
        }

        @Override public Set<Player> showAstralEdgeSprite(Player source, Vec center, int phase, double width) {
            try {
                return healArrowImpact.showJavaPhase(source, center, SkillImpactSprite.Variant.ASTRAL_EDGE, phase, width);
            } catch (RuntimeException failed) {
                System.getLogger(SkillActions.class.getName()).log(System.Logger.Level.WARNING,
                        "アストラルエッジの専用演出に失敗しました。標準表示を続けます。", failed);
                return Set.of();
            }
        }

        @Override public Set<Player> showAstralEdgeSweep(Player source, Vec eye, Vec forward, double reach) {
            try {
                return astralEdgeVisuals.showSweep(source, eye, forward, reach);
            } catch (RuntimeException failed) {
                System.getLogger(SkillActions.class.getName()).log(System.Logger.Level.WARNING,
                        "アストラルエッジの3D斬撃演出に失敗しました。標準表示を続けます。", failed);
                return Set.of();
            }
        }

        @Override public Set<Player> showAstralEdgeHit(Player source, Vec center) {
            try {
                return astralEdgeVisuals.showHit(source, center);
            } catch (RuntimeException failed) {
                System.getLogger(SkillActions.class.getName()).log(System.Logger.Level.WARNING,
                        "アストラルエッジの3D命中演出に失敗しました。標準表示を続けます。", failed);
                return Set.of();
            }
        }

        @Override public Set<Player> showAstralEdgeThrust(Player source, Vec eye, Vec impact) {
            try {
                return astralEdgeVisuals.showThrust(source, eye, impact);
            } catch (RuntimeException failed) {
                System.getLogger(SkillActions.class.getName()).log(System.Logger.Level.WARNING,
                        "アストラルエッジの3D突き刺し演出に失敗しました。標準表示を続けます。", failed);
                return Set.of();
            }
        }

        @Override public Set<Player> showSmashSwing(Player source, Vec origin, Vec direction, double reach) {
            return safeVisual(() -> adventurerSkillVisuals.showSmashSwing(source, origin, direction, reach));
        }

        @Override public Set<Player> showSmashImpact(Player source, Vec impact, double radius) {
            return safeVisual(() -> adventurerSkillVisuals.showSmashImpact(source, impact, radius));
        }

        @Override public SkillEffects.ProjectileVisual launchQuickShot(Player source, Vec origin, Vec aim) {
            return safeProjectile(() -> adventurerSkillVisuals.launchQuickShot(source, origin, aim));
        }

        @Override public Set<Player> showQuickShotImpact(Player source, Vec impact) {
            return safeVisual(() -> adventurerSkillVisuals.showQuickShotImpact(source, impact));
        }

        @Override public SkillEffects.ProjectileVisual launchBlastArrow(Player source, Vec origin, Vec aim) {
            return safeProjectile(() -> adventurerSkillVisuals.launchBlastArrow(source, origin, aim));
        }

        @Override public Set<Player> showBlastArrowExplosion(Player source, Vec center, double radius) {
            return safeVisual(() -> adventurerSkillVisuals.showBlastArrowExplosion(source, center, radius));
        }

        @Override public Set<Player> showManaBurst(Player source, Vec origin, Vec forward, double extent) {
            return safeVisual(() -> adventurerSkillVisuals.showManaBurst(source, origin, forward, extent));
        }

        @Override public Set<Player> showManaBurstHit(Player source, Vec center) {
            return safeVisual(() -> adventurerSkillVisuals.showManaBurstHit(source, center));
        }

        @Override public SkillEffects.ProjectileVisual launchLightningBolt(Player source, Vec origin, Vec aim) {
            return safeProjectile(() -> adventurerSkillVisuals.launchLightningBolt(source, origin, aim));
        }

        @Override public Set<Player> showLightningBoltImpact(Player source, Vec impact) {
            return safeVisual(() -> adventurerSkillVisuals.showLightningBoltImpact(source, impact));
        }

        @Override public Set<Player> showLightningBoltChain(Player source, Vec from, Vec to) {
            return safeVisual(() -> adventurerSkillVisuals.showLightningBoltChain(source, from, to));
        }

        private Set<Player> safeVisual(java.util.function.Supplier<Set<Player>> action) {
            try { return action.get(); }
            catch (RuntimeException failed) {
                System.getLogger(SkillActions.class.getName()).log(System.Logger.Level.WARNING,
                        "冒険者スキルの3D演出に失敗しました。標準表示を続けます。", failed);
                return Set.of();
            }
        }

        private SkillEffects.ProjectileVisual safeProjectile(java.util.function.Supplier<SkillEffects.ProjectileVisual> action) {
            try { return action.get(); }
            catch (RuntimeException failed) {
                System.getLogger(SkillActions.class.getName()).log(System.Logger.Level.WARNING,
                        "冒険者スキルの3D飛翔演出に失敗しました。標準表示を続けます。", failed);
                return SkillEffects.ProjectileVisual.NONE;
            }
        }

        @Override public boolean skillSoundReady(Player viewer) {
            return skillSoundsReady.test(viewer);
        }

        @Override public boolean adventurerSkillSoundReady(Player viewer) {
            return adventurerSkillSoundsReady.test(viewer);
        }

        private Set<Player> packedImpact(Player source, Vec center, SkillImpactSprite.Variant variant) {
            try {
                return healArrowImpact.show(source, center, variant);
            } catch (RuntimeException failed) {
                System.getLogger(SkillActions.class.getName()).log(System.Logger.Level.WARNING,
                        "スキルの専用着弾表示に失敗しました。標準表示を続けます。", failed);
                return Set.of();
            }
        }

        private SkillCasting caster(Player player) {
            var state = current(player);
            return state != null && AttackActions.canFight(player) ? state.casting : null;
        }

        @Override public double manaRatio(Player player) {
            var caster = caster(player);
            return caster == null ? 0d : caster.manaRatio();
        }

        @Override public double recover(Player player, SkillDefinition.Resource resource, double amount) {
            var caster = caster(player);
            return caster == null ? 0d : caster.recover(resource, amount);
        }

        @Override public double currentResourceMaximum(Player player, SkillDefinition.Resource resource) {
            var caster = caster(player);
            if (caster == null) return 0d;
            var vitals = caster.vitals();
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

        @Override public Map<String, Double> targetStats(LivingEntity target) {
            var extra = SkillEffects.Resources.super.targetStats(target);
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
            if (state == null || !(player.isDead() || challenges != null && challenges.skillRevivePending(player))) return null;
            synchronized (state) { return state.death; }
        }

        @Override public boolean revive(Player player, SkillEffects.DeathAnchor anchor) {
            var state = current(player);
            if (state == null || anchor == null || anchor.instance() != player.getInstance()) return false;
            boolean pendingChallenge = challenges != null && challenges.skillRevivePending(player);
            if (!player.isDead() && !pendingChallenge) return false;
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
            state = new Runtime(player, connection, character.accountId(), new SkillCasting(effects::hpRecoveryMultiplier, campfireSoundReady));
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
            // 未取得は実際に解放スキルが空だった場合と区別する。
            return null;
        }
    }

    private void applyConfirmedSkillState(Player player, Runtime state, SkillLoadout loadout, Set<String> confirmedTree) {
        state.loadout = loadout;
        state.treeSkills = confirmedTree == null ? Set.of() : confirmedTree;
        state.treeSkillsConfirmed = confirmedTree != null;
        state.bindingActivity.incrementAndGet();
        clearInvalidWraith(player, state);
        clearInvalidDualCrest(player, state);
        if (SkillEffects.orreryInProgress(player)) reconcileOrrery(player, state, build(player, state));
        var telemetryListener = this.telemetry;
        if (telemetryListener != null && state.connection.character != null) {
            telemetryListener.onBuildSnapshot(player, state.connection.character, loadout, state.treeSkills);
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
        return prepareWeaponSkill(player, weapon, slot, eye, active, false);
    }

    private AttackActions.AttackSkill prepareExtraBow(Player player, NormalAttack weapon, int slot, Pos eye,
                                                       BooleanSupplier active) {
        return weapon.kind() == NormalAttack.Kind.RANGED
                ? prepareWeaponSkill(player, weapon, slot, eye, active, true) : AttackActions.AttackSkill.NONE;
    }

    private AttackActions.AttackSkill prepareWeaponSkill(Player player, NormalAttack weapon, int slot, Pos eye,
                                                         BooleanSupplier active, boolean extraBow) {
        var state = current(player);
        if (state == null || state.connection.inventory.skillPending()) return AttackActions.AttackSkill.NONE;
        var build = state.build(state.connection.character, slot, masters.snapshot());
        int selected = player.getHeldSlot();
        long heldGeneration = state.weaponActivity.get();
        var original = weapon(player, build);
        BooleanSupplier held = () -> current(player) == state && player.getHeldSlot() == selected
                && state.weaponActivity.get() == heldGeneration
                && original.equals(weapon(player, state.build(state.connection.character, slot, masters.snapshot())));
        var stats = SkillEffects.modifiers(player, build.stats().values());
        var captured = castRules == null ? null : castRules.apply(build.masters());
        var conditionEvents = conditionEvents(captured,
                () -> prismConditionPlan(state, state.build(state.connection.character, slot, build.masters()), captured),
                build.masters(), null, null,
                weapon.kind() == NormalAttack.Kind.MELEE ? dualCrestEvents(player, state, build, captured) : null);
        long generationAtLaunch = state.connection.characterGeneration;
        BooleanSupplier sameOwner = () -> active.getAsBoolean()
                && (conditionEvents == null || state.connection.characterGeneration == generationAtLaunch);
        java.util.function.Function<String, SkillDefinition.Resolved> passiveLookup = id -> {
            var lookup = conditionStrikeId(id)
                    ? state.build(state.connection.character, slot, build.masters()) : build(player, state);
            var passive = passive(state, lookup, id);
            return passive == null ? null : passive.resolved();
        };
        if (weapon == NormalAttack.SWORD && effects.armCounter(player, eye, stats, build.stats().weaponTag(), active, held))
            return AttackActions.AttackSkill.REPLACED;
        if (weapon == NormalAttack.HAMMER) DefensiveMigrationEffects.onHammerAttack(player);
        var inheritance = captured == null ? null : captured.inheritanceMastery();
        var bow = weapon.kind() != NormalAttack.Kind.RANGED ? null : effects.prepareCompiledNormalBow(
                player, eye, stats, build.stats().weaponTag(), sameOwner, held, conditionEvents, passiveLookup,
                inheritance != null && captured.active() != null
                        && inheritance.matches(build.masters(), captured.active().generation()) ? inheritance.plan() : null,
                extraBow);
        if (bow != null && castRules != null) {
            var master = build.masters();
            var launchedRules = captured;
            if (launchedRules != null && launchedRules.spectralAttunement() != null) {
                bow.spectralAttunement(launchedRules.spectralAttunement().program(), () -> masters.snapshot() == master);
            }
        }
        if (bow != null && starweaveHits != null)
            bindStarweave(bow, player, state, build, captured, active, held, generationAtLaunch);
        var deltas = new HashMap<String, Double>();
        stats.forEach((key, value) -> {
            double delta = value - build.stats().values().getOrDefault(key, 0d);
            if (delta != 0d) deltas.put(key, delta);
        });
        return new AttackActions.AttackSkill(bow, (target, hit) -> {
            if (hit) effects.normalHit(player, target, eye, stats, build.stats().weaponTag(), weapon.kind() == NormalAttack.Kind.MELEE,
                    sameOwner, held, conditionEvents, passiveLookup);
        }, false, Map.copyOf(deltas));
    }

    private void bindStarweave(RangedNormalBow bow, Player player, Runtime state, Build build, CastRules rules,
                               BooleanSupplier active, BooleanSupplier held, long ownerGeneration) {
        var sink = starweaveHits;
        long activity = state.activity.get();
        long binding = state.bindingActivity.get();
        var loadout = state.loadout;
        var master = build.masters();
        var published = rules == null ? null : rules.starweaveFollowup();
        var passive = published == null || rules.active() == null || !published.matches(master, rules.active().generation())
                ? null : passive(state, build, StarweaveFollowupProgram.ID);
        var plan = passive == null || !StarweaveFollowupProgram.ID.equals(passive.definition().implementationId())
                ? null : published.program().resolve(passive.resolved());
        // 現在のスクリプト世代は再取得しない。マスター・キャラクター・装備・バインドが変わった時だけ中断。
        bow.compiledStarweave(plan,
                () -> active.getAsBoolean() && held.getAsBoolean() && current(player) == state && !player.isDead()
                        && !state.connection.reloading && state.connection.characterGeneration == ownerGeneration
                        && state.activity.get() == activity && masters.snapshot() == master
                        && state.bindingActivity.get() == binding && state.loadout == loadout
                        && passive(state, state.build(state.connection.character, build.slot(), master),
                            StarweaveFollowupProgram.ID) == passive,
                sink::hit);
    }

    private static boolean conditionStrikeId(String id) {
        return ConditionStrikeProgram.BURN_METEOR.equals(id) || ConditionStrikeProgram.LIGHTNING.equals(id);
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
        var loadout = state.loadout;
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
        return BedrockInventoryBridge.isBedrock(player) ? bedrockSkillIcons.test(player) : javaRingReady(player, javaRingArt);
    }

    public Tooltip skillTooltips(Player player) {
        if (bedrockSkillTooltips.test(player)) return Tooltip.BEDROCK;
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
        var loadout = state.loadout;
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
                        && activePrograms.resolve(build.masters(), skill.definition().implementationId()).route() != Route.UNAVAILABLE;
                var progress = available ? state.casting.cooldownProgress(skill.definition().cooldownId()) : null;
                entries.add(new ActionRingCooldownGlyphs.Entry(index, progress == null ? 0 : progress.remaining(),
                        progress == null ? 0 : progress.duration(), available));
            }
        }
        return ActionRingCooldownGlyphs.render(entries, dodgeLayout);
    }

    public List<EquippedSkillHud.Entry> resourcePackSkillEntries(Player player) {
        var state = current(player);
        if (state == null || state.connection.reloading || !PlayerSettings.enabled(player, PlayerSettingKey.EQUIPPED_SKILL_COOLDOWN_DISPLAY)
                || !ServerResourcePack.isApplied(player) || BedrockInventoryBridge.isBedrock(player)) return List.of();
        var loadout = state.loadout;
        if (loadout == null || !loadout.selectedPreset().unlocked()) return List.of();
        var build = build(player, state);
        boolean canCast = canPreviewEquippedSkill(player, state.connection.inventory.skillPending(),
                !weapon(player, build).isAir());
        return EquippedSkillHud.collect(loadout, (slot, binding) ->
                equippedSkill(player, state, loadout, build, slot, binding, canCast));
    }

    // CT表示はGUIから独立。入力側では引き続きGUIを開いている間の発動を遮断する。
    public static boolean canPreviewEquippedSkill(Player player, boolean pending, boolean hasWeapon) {
        return AttackActions.canFight(player) && !pending && hasWeapon
                && !SkillConditions.has(player, SkillConditions.Type.FROZEN);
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
        long generation = state.connection.characterGeneration;
        var build = build(player, state);
        var stats = new HashMap<>(SkillEffects.modifiers(player, build.stats().values()));
        var rule = rechargeRule(state, build);
        if (rule != null) stats.merge("MAX_SHIELD", rule.bonusShield(), Double::sum);
        var shield = normalShield(player, state, build, generation, stats);
        if (shield == ShieldGate.STALE_CHARACTER || state.connection.reloading || !AttackActions.canFight(player)) return;
        restoreHealth(player, Double.MAX_VALUE, player.getAttributeValue(Attribute.MAX_HEALTH));
        refillLevelUpResources(state.casting, state.footwork, stats, shield == ShieldGate.ENABLED);
    }

    public static void refillLevelUpResources(SkillCasting casting, SkillFootwork footwork,
                                       Map<String, Double> stats, boolean shieldEnabled) {
        casting.refillAfterLevelUp(stats, shieldEnabled);
        footwork.refillCharges(stats.getOrDefault("DODGE_COUNT", 0d));
    }

    public void refillAfterFieldDeath(Player player) {
        var state = current(player);
        if (state == null || state.connection.reloading || player.isDead()) return;
        long generation = state.connection.characterGeneration;
        var build = build(player, state);
        var stats = new HashMap<>(SkillEffects.modifiers(player, build.stats().values()));
        var shield = normalShield(player, state, build, generation, stats);
        if (shield == ShieldGate.STALE_CHARACTER || state.connection.reloading || player.isDead()) return;
        refillFieldDeathResources(state.casting, state.footwork, stats, shield == ShieldGate.ENABLED);
    }

    private ShieldGate normalShield(Player player, Runtime state, Build build, long generation, Map<String, Double> stats) {
        var learned = passive(state, build, SHIELD_ACTIVATION);
        boolean enabled = learned != null;
        if (enabled) {
            // Bind eligibility/conditions stay in the host. An unavailable or mismatched managed plan never
            // falls back to the old cap, but neither does it stop other resource or footwork processing.
            if (!SHIELD_ACTIVATION.equals(learned.definition().implementationId())) {
                enabled = false;
            } else {
                var published = shieldPrograms.apply(build.masters());
                double resolved = stats.getOrDefault("MAX_SHIELD", ZERO_SHIELD);
                enabled = published != null && published.masters() == build.masters() && Double.isFinite(resolved);
                if (enabled) {
                    double maximum = published.program().normalMaximum(true, resolved);
                    if (maximum != resolved) stats.put("MAX_SHIELD", maximum == 0d ? ZERO_SHIELD : maximum);
                }
            }
        }
        if (state.connection.characterGeneration != generation || state.connection.character != build.character()
                || !current(player, state, build.character())) return ShieldGate.STALE_CHARACTER;
        return enabled ? ShieldGate.ENABLED : ShieldGate.DISABLED;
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
            var plain = PlainTextComponentSerializer.plainText().serialize(
                    net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand()
                            .deserialize(source.replace('§', '&')));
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
        var loadout = state.loadout;
        if (loadout == null) return false;
        if (!loadout.selectedPreset().unlocked()) return true;
        String binding = loadout.selectedPreset().leftClick();
        if (NORMAL.equals(binding)) return state.casting.isCasting();
        if (binding != null) cast(player, binding);
        return true;
    }

    private void interruptMeditation(Player player) {
        var state = players.get(player);
        if (state != null) state.casting.interruptMeditation(player);
    }

    private boolean cast(Player player, String binding) {
        int slot = player.getHeldSlot();
        return cast(player, binding, slot, () -> player.getHeldSlot() == slot, result -> {});
    }

    public SkillLoadout loadout(Player player) {
        var state = current(player);
        return state == null ? null : state.loadout;
    }

    public boolean castFromDisk(Player player, int activeSlot, int weaponSlot, BooleanSupplier diskHeld,
                         Consumer<SkillCasting.Result> completion) {
        var state = current(player);
        var loadout = state == null ? null : state.loadout;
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
        if (state == null || !AttackActions.canFight(player) || player.getOpenInventory() != null) return false;
        if (state.connection.inventory.skillPending()) return deny(player, state, "request_pending");
        var loadout = state.loadout;
        if (loadout == null || !loadout.selectedPreset().unlocked()) return false;
        long characterGeneration = state.connection.characterGeneration;
        Build build = state.build(state.connection.character, weaponSlot, masters.snapshot());
        ItemStack weapon = weapon(player, build);
        if (weapon.isAir() || !holding.getAsBoolean()) return false;
        Instance world = player.getInstance();
        long activity = state.activity.get();
        BooleanSupplier active = () -> current(player) == state && state.activity.get() == activity
                && AttackActions.canFight(player) && player.getInstance() == world;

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
        var capturedRules = castRules == null ? null : castRules.apply(build.masters());
        var route = castRules == null ? activePrograms.resolve(build.masters(), implementation)
                : activePrograms.resolveCaptured(build.masters(), implementation, capturedRules == null ? null : capturedRules.active());
        if (!effectAvailable(route.route(), implementation)) return deny(player, state, "skill_unavailable_effect");
        var program = !effects.supportsDynamic(implementation) && route.route() == Route.SCRIPTED ? route.requireProgram() : null;
        var chaser = capturedRules == null || capturedRules.divineChaser() == null
                ? null : capturedRules.divineChaser().program();
        var wraith = WraithStepProgram.participant(implementation)
                ? wraithStepEvents(player, state, build, capturedRules) : null;
        var curse = CurseWeavingProgram.SOUL.equals(implementation)
                ? curseWeavingEvents(player, state, build, capturedRules) : null;
        var conditionEvents = conditionEvents(capturedRules,
                () -> prismConditionPlan(state, state.build(state.connection.character, weaponSlot, build.masters()), capturedRules),
                build.masters(), wraith, curse, dualCrestEvents(player, state, build, capturedRules));
        var resolved = withCooldown(player, definition, prepared.resolved());
        var stats = new HashMap<>(SkillEffects.modifiers(player, castStats(build, resolved)));
        var flow = passive(state, build, "mage_arcane_flow");
        double additional = capturedRules == null ? 0d
                : MagicArcaneFlow.pinnedCastTimeReduction(player, implementation, definition.tagged("magic"),
                        flow == null ? null : flow.resolved(), build.masters(), capturedRules.active().generation(), capturedRules.arcaneFlow());
        double currentReduction = Math.clamp(stats.getOrDefault("CAST_TIME_REDUCTION", 0d), 0d, 50d);
        if (additional > 0) stats.put("CAST_TIME_REDUCTION", currentReduction + additional * (1d - currentReduction / 100d));
        if (SkillConditions.has(player, SkillConditions.Type.FROZEN)) return deny(player, state, "skill_cast_failed");
        final SkillEffects.ConditionEvents pinnedConditionEvents;
        try {
            pinnedConditionEvents = RangedNormalBow.grantsInheritance(implementation)
                    ? SkillEffects.ConditionEvents.withDeferredPayment(conditionEvents, DeferredSkillPayment.capture(resolved, stats))
                    : conditionEvents;
        } catch (IllegalArgumentException invalidCost) {
            return deny(player, state, "skill_cast_failed");
        }
        // 発動待機に入る時点で固定する。完了時に別世代のプログラムを引き直さない。
        var pinnedMaster = program == null ? null : program.master();
        boolean prismTagged = program != null && definition.tagged("prism");
        BooleanSupplier sameCastOwner = () -> (program == null && chaser == null && pinnedConditionEvents == null)
                || state.connection.characterGeneration == characterGeneration;
        long heldGeneration = state.weaponActivity.get();
        BooleanSupplier weaponStillHeld = () -> holding.getAsBoolean() && state.weaponActivity.get() == heldGeneration
                && weapon.equals(weapon(player, state.build(state.connection.character, weaponSlot,
                        program == null ? masters.snapshot() : pinnedMaster)));
        boolean ranged = definition.tagged("ranged");
        HunterSpellStepBinding.Admission spellStep;
        synchronized (state.casting) {
            var owner = world == null ? null : new HunterSpellStepBinding.Owner(player, world, state, characterGeneration, activity);
            spellStep = ranged && capturedRules != null && active.getAsBoolean() && !state.connection.reloading
                    ? state.spellStep.admit(owner, capturedRules.spellStep(), active) : null;
        }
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
                        && weaponStillHeld.getAsBoolean() && !SkillConditions.has(player, SkillConditions.Type.FROZEN)
                        && stillPermitted(player, state, binding, weaponSlot, weapon, program),
                () -> {
                    var resultEffects = program != null
                        ? effects.executeActive(player, program, resolved.params(), stats, resolved.sigils(),
                                state.casting::recoverEnergy, state.casting::recoverMana,
                                () -> active.getAsBoolean() && sameCastOwner.getAsBoolean(), build.stats().weaponTag(),
                                weaponStillHeld, ranged, prismTagged, id -> {
                                    var latest = state.build(state.connection.character, weaponSlot, pinnedMaster);
                                    var bound = passive(state, latest, id);
                                    return bound == null ? null : bound.resolved();
                                }, chaser, pinnedConditionEvents, telemetryMeta)
                        : effects.executeResult(player, definition.implementationId(), resolved.params(), stats,
                                resolved.sigils(), state.casting::recoverEnergy, state.casting::recoverMana,
                                () -> active.getAsBoolean() && sameCastOwner.getAsBoolean(),
                                build.stats().weaponTag(), weaponStillHeld, ranged, chaser, pinnedConditionEvents, id -> {
                                    var lookup = conditionStrikeId(id)
                                            || (chaser != null && dev.astralrecord.server.feature.skill.scripting.program.DivineChaserProgram.ID.equals(id))
                                            ? state.build(state.connection.character, weaponSlot, build.masters()) : build(player, state);
                                    var bound = passive(state, lookup, id);
                                    return bound == null ? null : bound.resolved();
                                }, telemetryMeta);
                    if (resultEffects.accepted() && spellStep != null) receiveSpellStep(player, state, spellStep, weaponSlot);
                    return resultEffects;
                },
                finished -> {
                    report(player, state, finished);
                    if (finished == SkillCasting.Result.ACCEPTED) signal.record(player, "SKILL_CAST", definition.id());
                    var listener = telemetry;
                    if (listener != null) listener.onSkillCast(player, telemetryMeta, finished);
                    completion.accept(finished);
                });
        if (result != SkillCasting.Result.ACCEPTED) {
            var listener = telemetry;
            if (listener != null) listener.onSkillCast(player, telemetryMeta, result);
        }
        return report(player, state, result);
    }

    private void receiveSpellStep(Player player, Runtime state, HunterSpellStepBinding.Admission captured, int weaponSlot) {
        // SkillCasting.start / tick invokes the effect while holding the exact per-character casting monitor.
        var owner = spellStepOwner(player, state);
        if (owner == null) return;
        var master = masters.snapshot();
        var publication = spellStepPublication(master);
        if (publication != captured.publication()) return;
        var bound = passive(state, state.build(state.connection.character, weaponSlot, master), HunterSpellStepProgram.ID);
        state.spellStep.accept(captured, spellStepOwner(player, state), publication,
                bound == null ? null : bound.resolved().params(), true, true, player.getAliveTicks());
    }

    private HunterSpellStepBinding.Owner spellStepOwner(Player player, Runtime state) {
        var world = player.getInstance();
        return world == null || current(player) != state || state.connection.reloading
                || !AttackActions.canFight(player) ? null : new HunterSpellStepBinding.Owner(player, world, state,
                        state.connection.characterGeneration, state.activity.get());
    }

    private HunterSpellStepPublication spellStepPublication(MasterData.Snapshot master) {
        var rules = castRules == null ? null : castRules.apply(master);
        var approved = rules == null ? null : rules.spellStep();
        return approved != null && approved.matches(master, rules.active().generation()) ? approved : null;
    }

    private static SkillDefinition.Resolved withCooldown(Player player, SkillDefinition definition, SkillDefinition.Resolved resolved) {
        double scale = SkillEffects.cooldownMultiplier(player, definition.implementationId());
        return scale == 1d ? resolved : new SkillDefinition.Resolved(resolved.params(), resolved.bonuses(), resolved.sigils(),
                resolved.castTicks(), (long) Math.ceil(resolved.cooldownTicks() * scale), resolved.costs());
    }

    private boolean stillPermitted(Player player, Runtime state, String binding, int weaponSlot, ItemStack weapon,
                                   ActivePrograms.Program<ActiveInvocation, Execution> program) {
        var loadout = state.loadout;
        var skill = loadout == null ? null : loadout.learned(binding);
        var build = state.build(state.connection.character, weaponSlot,
                program == null ? masters.snapshot() : program.master());
        var definition = definition(build.masters(), skill == null ? null : skill.id());
        if (definition == null || !weapon.equals(weapon(player, build)) || eligibilityDenial(state, build, definition) != null)
            return false;
        String implementation = definition.implementationId();
        return program != null ? program.implementationId().equals(implementation)
                : effects.supportsDynamic(implementation)
                        || (activePrograms.resolve(build.masters(), implementation).route() == Route.LEGACY
                                && effects.supports(implementation));
    }

    private String denial(Runtime state, Build build, SkillDefinition definition) {
        String denial = eligibilityDenial(state, build, definition);
        if (denial != null) return denial;
        String implementation = definition.implementationId();
        return effectAvailable(activePrograms.resolve(build.masters(), implementation).route(), implementation)
                ? null : "skill_unavailable_effect";
    }

    public void dynamicScripts(dev.astralrecord.server.feature.skill.scripting.engine.ScriptSkillExecutor executor) {
        effects.dynamicScripts(executor);
    }

    private boolean effectAvailable(Route route, String implementation) {
        if (effects.supportsDynamic(implementation)) return true;
        return switch (route) {
            case SCRIPTED -> true;
            case LEGACY -> effects.supports(implementation);
            case UNAVAILABLE -> false;
        };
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
        var row = id == null ? null : masters.skill(id);
        return row == null ? null : new SkillDefinition(row);
    }

    private SkillEffects.ConditionEvents conditionEvents(CastRules rules,
            java.util.function.Supplier<PrismConditionProgram.Plan> prism, MasterData.Snapshot capturedMaster,
            SkillEffects.WraithStepEvents wraith, SkillEffects.CurseWeavingEvents curse, SkillEffects.DualCrestEvents crest) {
        if (rules == null || rules.prismCondition() == null && rules.conditionStrikes() == null
                && rules.spectralOrrery() == null && wraith == null && curse == null && crest == null) return null;
        var orrery = rules.spectralOrrery();
        return new SkillEffects.ConditionEvents(rules.conditionStrikes() == null ? null : rules.conditionStrikes().programs(),
                prism, orrery == null ? null : orrery.program(), orrery,
                () -> masters.snapshot() == capturedMaster, () -> {
                    if (orrery == null || masters.snapshot() != capturedMaster) return false;
                    var current = castRules.apply(capturedMaster);
                    return current != null && current.spectralOrrery() == orrery;
                }, wraith, curse, crest);
    }

    private SkillEffects.DualCrestEvents dualCrestEvents(Player player, Runtime state, Build build, CastRules rules) {
        var published = rules == null ? null : rules.dualCrest();
        if (published == null || !published.matches(build.masters(), rules.active().generation())) return null;
        long ownerGeneration = state.connection.characterGeneration;
        return new SkillEffects.DualCrestEvents(state, published, () -> {
            var bound = confirmedPassive(state, build, MeleeDualCrestProgram.ID, false);
            return bound == null || !MeleeDualCrestProgram.ID.equals(bound.definition().implementationId())
                    ? null : published.program().resolve(bound.resolved());
        }, () -> {
            var master = masters.snapshot();
            if (master != build.masters()) return false;
            var live = castRules.apply(master);
            return live != null && live.dualCrest() == published;
        }, () -> current(player) == state && state.connection.characterGeneration == ownerGeneration
                && dualCrestBound(player, state, false),
                () -> SkillEffects.modifiers(player, build(player, state).stats().values())
                        .getOrDefault("ENERGY_COST_REDUCTION", 0d));
    }

    private boolean dualCrestBound(Player player, Runtime state, boolean unknownTree) {
        var bound = confirmedPassive(state, build(player, state), MeleeDualCrestProgram.ID, unknownTree);
        return bound != null && MeleeDualCrestProgram.ID.equals(bound.definition().implementationId());
    }

    private void clearInvalidDualCrest(Player player, Runtime state) {
        if (state.loadout != null && effects.hasDualCrestMarks(player)
                && !dualCrestBound(player, state, !state.treeSkillsConfirmed))
            effects.clearDualCrestMarks(player);
    }

    private SkillEffects.CurseWeavingEvents curseWeavingEvents(Player player, Runtime state, Build build, CastRules rules) {
        var published = rules == null ? null : rules.curseWeaving();
        if (published == null || !published.matches(build.masters(), rules.active().generation())) return null;
        return new SkillEffects.CurseWeavingEvents(() -> {
            // The projectile retains its approved generation, but the passive must still be bound at impact.
            if (current(player) != state || masters.snapshot() != build.masters()) return null;
            var live = state.build(state.connection.character, player.getHeldSlot(), build.masters());
            var bound = passive(state, live, CurseWeavingProgram.ID);
            return bound == null || !CurseWeavingProgram.ID.equals(bound.definition().implementationId())
                    ? null : published.program().resolve(bound.resolved().params());
        });
    }

    private SkillEffects.WraithStepEvents wraithStepEvents(Player player, Runtime state, Build build, CastRules rules) {
        var published = rules == null ? null : rules.wraithStep();
        if (published == null || !published.matches(build.masters(), rules.active().generation())) return null;
        return new SkillEffects.WraithStepEvents(() -> {
            var bound = confirmedPassive(state, build, WraithStepProgram.ID, false);
            return bound == null || !WraithStepProgram.ID.equals(bound.definition().implementationId())
                    ? null : published.resolve(bound.resolved().params());
        }, () -> {
            if (current(player) != state) return false;
            var bound = confirmedPassive(state, build(player, state), WraithStepProgram.ID, false);
            return bound != null && WraithStepProgram.ID.equals(bound.definition().implementationId());
        });
    }

    private void clearInvalidWraith(Player player, Runtime state) {
        if (state.loadout == null || !effects.hasWraithStepReservation(player)) return;
        // 保存結果で再評価する。操作中フラグや未取得のツリーだけを解除とは扱わない。
        var resolved = confirmedPassive(state, build(player, state), WraithStepProgram.ID, !state.treeSkillsConfirmed);
        if (resolved == null || !WraithStepProgram.ID.equals(resolved.definition().implementationId()))
            effects.clearWraithStep(player);
    }

    private PrismConditionProgram.Plan prismConditionPlan(Runtime state, Build build, CastRules rules) {
        var published = rules == null ? null : rules.prismCondition();
        if (published == null || !published.matches(build.masters(), rules.active().generation())) return null;
        var bound = passive(state, build, PrismConditionProgram.ID);
        return bound == null || !PrismConditionProgram.ID.equals(bound.definition().implementationId())
                ? null : published.program().resolve(bound.resolved().params());
    }

    private ShieldRechargeProgram.Plan rechargeRule(Runtime state, Build build) {
        var learned = passive(state, build, ShieldRechargeProgram.ID);
        if (learned == null || !ShieldRechargeProgram.ID.equals(learned.definition().implementationId())) return null;
        var rules = castRules == null ? null : castRules.apply(build.masters());
        var published = rules == null ? null : rules.shieldRecharge();
        return published == null || !published.matches(build.masters(), rules.active().generation()) ? null
                : published.program().resolve(learned.resolved().params());
    }

    private GuardConvertProgram guardProgram(MasterData.Snapshot master) {
        var rules = castRules == null ? null : castRules.apply(master);
        var published = rules == null ? null : rules.guardConvert();
        return published == null || !published.matches(master, rules.active().generation()) ? null : published.program();
    }

    private MeditationProgram meditationProgram(MasterData.Snapshot master) {
        var rules = castRules == null ? null : castRules.apply(master);
        var published = rules == null ? null : rules.meditation();
        return published == null || !published.matches(master, rules.active().generation()) ? null : published.program();
    }

    private void tick() {
        justDodgeSprite.tick();
        healArrowImpact.tick();
        astralEdgeVisuals.tick();
        adventurerSkillVisuals.tick();
        players.forEach((player, state) -> {
            if (!current(player, state, state.connection.character)) return;
            if (!AttackActions.canFight(player)) {
                interrupt(player);
                return;
            }
            long generation = state.connection.characterGeneration;
            Build build = build(player, state);
            SkillBuffs.setAttributeBase(player, build.stats().values());
            if (!state.connection.inventory.skillPending() && SkillEffects.orreryInProgress(player))
                reconcileOrrery(player, state, build);
            var guard = passive(state, build, GUARD);
            var meditation = player.isSneaking() && !InputSeat.active(player) ? passive(state, build, MEDITATION) : null;
            var stats = new HashMap<>(SkillEffects.modifiers(player, build.stats().values()));
            var rule = rechargeRule(state, build);
            if (rule != null) stats.merge("MAX_SHIELD", rule.bonusShield(), Double::sum);
            var shield = normalShield(player, state, build, generation, stats);
            if (shield == ShieldGate.STALE_CHARACTER) return;
            boolean guardBound = guard != null && GUARD.equals(guard.definition().implementationId());
            state.casting.guardLevel(guardBound ? guard.level() : 0, guardBound ? guardProgram(build.masters()) : null);
            state.casting.shieldPolicy(rule == null ? 600 : rule.delayTicks(), rule == null ? 0d : rule.percentPerSecond());
            if (shield == ShieldGate.DISABLED) stats.put("MAX_SHIELD", ZERO_SHIELD);
            boolean meditationBound = meditation != null && MEDITATION.equals(meditation.definition().implementationId());
            state.casting.tick(player, stats, meditationBound ? meditation.resolved() : null,
                    meditationBound ? meditationProgram(build.masters()) : null);
            footwork(player, state, build, stats);
        });
    }

    private void footwork(Player player, Runtime state, Build build, Map<String, Double> stats) {
        long now = player.getAliveTicks();
        var movement = state.footwork;
        Instance dodgeWorld = player.getInstance();
        long dodgeActivity = state.activity.get();
        long dodgeGeneration = state.connection.characterGeneration;
        movement.recharge(now, stats.getOrDefault("DODGE_COUNT", 0d));
        if (player.isOnGround()) RangedMigrationEffects.landed(player);
        boolean sneaking = player.isSneaking();
        if (!movement.needsSneakCheck(sneaking)) return;
        boolean blocked = state.connection.reloading || state.connection.inventory.skillPending() || state.casting.isCasting()
                || SkillConditions.movementBlocked(player) || player.getOpenInventory() != null
                // パネルを閉じる・戻るためのスニークを、回避の入力として扱わない。
                || InputSeat.active(player);
        if (!movement.observeSneak(sneaking, blocked)) return;
        if (!sneaking) {
            var start = movement.release();
            if (start == null || now - start.tick() >= SkillFootwork.SNEAK_DODGE_WINDOW_TICKS || !player.isOnGround() || weapon(player, build).isAir()) return;
            // The same cast monitor owns pending effects and the grant; profile reload uses the
            // session monitor for its admission. The nested section does not render or send messages.
            synchronized (state.casting) {
                var owner = spellStepOwner(player, state);
                if (owner == null || owner.instance() != dodgeWorld || owner.activity() != dodgeActivity
                        || owner.characterGeneration() != dodgeGeneration) return;
                var master = masters.snapshot();
                var publication = spellStepPublication(master);
                var bound = publication == null ? null : passive(state,
                        state.build(state.connection.character, player.getHeldSlot(), master), HunterSpellStepProgram.ID);
                GroundDodge.execute(player, start.point(), () -> {
                    synchronized (state.connection) {
                        if (!owner.same(spellStepOwner(player, state))) return HunterSpellStepBinding.Dodge.DENIED;
                        return state.spellStep.groundDodge(owner, publication, bound != null,
                                now, 15d, energy -> movement.spend(now, state.casting, energy));
                    }
                }, () -> justDodge(player, state, build));
            }
            return;
        }
        if (player.isOnGround()) {
            if (!weapon(player, build).isAir()) movement.start(player.getPosition().asVec(), now);
            return;
        }
        var pose = player.getPose();
        if (player.isFlying() || pose == EntityPose.FALL_FLYING || pose == EntityPose.SWIMMING || player.getVehicle() != null) return;
        var blink = passive(state, build, BLINK);
        Instance world = player.getInstance();
        long activity = state.activity.get();
        BooleanSupplier active = () -> current(player) == state && player.getInstance() == world && state.activity.get() == activity
                && AttackActions.canFight(player);
        if (blink != null) {
            var resolved = blink.resolved();
            var result = state.casting.start(player, blink.definition(), resolved, stats, active,
                    () -> effects.executeResult(player, BLINK, resolved.params(), stats, resolved.sigils(),
                            state.casting::recoverEnergy, state.casting::recoverMana, active), ignored -> {});
            if (result == SkillCasting.Result.ACCEPTED) return;
        }
        var airShift = passive(state, build, AirShiftProgram.ID);
        if (airShift == null || !AirShiftProgram.ID.equals(airShift.definition().implementationId())) return;
        var rules = castRules == null ? null : castRules.apply(build.masters());
        var published = rules == null ? null : rules.airShift();
        if (published == null || !published.matches(build.masters(), rules.active().generation())) return;
        var plan = published.program().resolve(airShift.resolved().params());
        var input = player.inputs();
        Vec forward = player.getPosition().withPitch(0).direction();
        Vec right = forward.cross(new Vec(0, 1, 0));
        Vec direction = forward.mul((input.forward() ? 1 : 0) - (input.backward() ? 1 : 0))
                .add(right.mul((input.right() ? 1 : 0) - (input.left() ? 1 : 0)));
        effects.tryAirShift(player, plan, stats, direction,
                () -> active.getAsBoolean() && state.connection.characterGeneration == dodgeGeneration,
                () -> state.casting.consume(SkillCasting.costs(airShift.resolved(), stats)), () -> justDodge(player, state, build));
    }

    private void justDodge(Player player, Runtime state, Build build) {
        var passive = passive(state, build, JUST_DODGE);
        if (passive == null) return;
        var params = passive.resolved().params();
        int ticks = params.has("invulnerabilityTicks") ? params.get("invulnerabilityTicks").getAsInt() : 8;
        double energy = params.has("energyRecoveryAmount") ? params.get("energyRecoveryAmount").getAsDouble() : 30d;
        state.footwork.dodged(player.getAliveTicks(), ticks, energy);
    }

    private void reconcileOrrery(Player player, Runtime state, Build build) {
        if (state.loadout == null) return;
        var id = dev.astralrecord.server.feature.skill.scripting.program.SpectralOrreryProgram.ID;
        var bound = confirmedPassive(state, build, id, !state.treeSkillsConfirmed);
        if (bound == null || !id.equals(bound.definition().implementationId()))
            SkillEffects.revokeOrreryChain(player);
    }

    private PreparedSkill passive(Runtime state, Build build, String id) {
        if (state.connection.inventory.skillPending()) return null;
        return confirmedPassive(state, build, id, false);
    }

    private PreparedSkill confirmedPassive(Runtime state, Build build, String id, boolean unknownTree) {
        var loadout = state.loadout;
        if (loadout == null || !loadout.selectedPreset().unlocked()
                || (!unknownTree && !permitted(state, build, id))) return null;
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
            state.spellStep.clear();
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
        effects.forgetDualCrest(player);
        RangedNormalBow.forgetStarweaveCooldown(player);
        disks.forget(player);
        var state = players.remove(player);
        if (state != null) synchronized (state.casting) {
            state.spellStep.clear();
            state.casting.close(player);
        }
    }

    public void open(Player player, InventoryActions inventory) {
        var state = current(player);
        if (state == null) {
            var session = sessions.get(player);
            if (session != null && !session.transferring)
                player.sendMessage(Component.text(api.message(session.language, "inventory_loading")));
            return;
        }
        var loadout = state.loadout;
        if (loadout == null) {
            reload(player, state);
            deny(player, state, "skill_loading");
            return;
        }
        showMenu(player, inventory, state, loadout);
    }

    private void showMenu(Player player, InventoryActions inventory, Runtime state, SkillLoadout loadout) {
        var build = build(player, state);
        var allowed = new HashSet<>(build.stats().permissions());
        allowed.addAll(state.treeSkills);
        var ownedItems = new HashMap<String, Long>();
        var invView = state.connection.inventory.view();
        if (invView != null && invView.accountId().equals(state.account)) {
            for (var entry : invView.entries()) {
                if (entry.quantity() > 0 && ("BAG".equals(entry.container()) || "HOTBAR".equals(entry.container()))) {
                    ownedItems.merge(entry.itemId(), (long) entry.quantity(), Long::sum);
                }
            }
        }
        new SkillMenus(player, loadout, build.masters(), allowed, skillDisplayDenial(state, build),
                proposed -> edit(player, inventory, state, loadout, proposed, null),
                mutation -> edit(player, inventory, state, loadout, null, mutation),
                show -> materials(player, inventory, state, loadout, show),
                () -> inventory.menus.openMain(player), state.menuView, ownedItems,
                state.connection.guiPackReady, skillIconsReady(player),
                skillTooltips(player), api.messages(), state.connection.language).open();
    }

    private void materials(Player player, InventoryActions inventory, Runtime state, SkillLoadout expected,
                           Consumer<List<InventoryStore.Entry>> show) {
        if (current(player) != state || state.loadout != expected || state.connection.inventory.skillPending()) return;
        var page = new OpenPage(player);
        inventory.readLocal(player, view -> {
            if (current(player) == state && state.loadout == expected && page.stillOpen(player)) show.accept(view.entries());
        }, failure -> deny(player, state, "skill_loading"));
    }

    private void edit(Player player, InventoryActions inventory, Runtime state, SkillLoadout expected,
                      SkillLoadout proposal, SkillMenus.Mutation mutation) {
        if (current(player) != state || state.loadout != expected || proposal == expected) return;
        if (!state.busy.compareAndSet(false, true)) {
            deny(player, state, "request_pending");
            return;
        }
        var page = new OpenPage(player);
        var playerId = player.getUuid();
        int slot = player.getHeldSlot();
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
                    applyLoadout(player, inventory, state, page, saved, false);
                    return;
                }

                var snapshot = inventory.definitions(state.connection);
                if (mutation.kind() == SkillMenus.Kind.LEARN
                        && !permitted(state, state.build(character, slot, snapshot), mutation.skillId())) {
                    throw new InventoryStore.InvalidMove(api.message(state.connection.language, "skill_forbidden"));
                }
                var result = inventory.stageSkill(player, state.connection, state.account, lease, operation,
                        view -> switch (mutation.kind()) {
                            case LEARN -> api.prepareLearnSkill(character, operation, expected, view, snapshot, mutation.skillId());
                            case LEVEL_UP -> api.prepareLevelUpSkill(character, expected, view, snapshot, mutation.learnedId());
                            case FORGET -> api.prepareForgetSkill(character, expected, view, mutation.learnedId());
                            case ATTACH -> api.prepareAttachSkillSigil(character, operation, expected, view, snapshot,
                                    mutation.learnedId(), mutation.orbEntry(), mutation.sigil());
                            case DETACH -> api.prepareDetachSkillSigil(character, operation, expected, view, snapshot,
                                    mutation.learnedId(), mutation.orbEntry(), mutation.sigil());
                        });
                staged = true;
                result.whenComplete((saved, rejected) -> {
                    try {
                        if (rejected == null) {
                            applyLoadout(player, inventory, state, page, saved, false);
                            sessions.onTick(player, state.connection, () -> {
                                if (current(player) == state) {
                                    dev.astralrecord.server.shared.gui.GuiSound.SUCCESS.play(player);
                                }
                            });
                        } else reconcile(player, inventory, state, page);
                    } finally {
                        release(player, state);
                    }
                });
                try {
                    inventory.saveStagedSkill(state.connection);
                } catch (IOException uncertain) {
                    if (!result.isDone()) sessions.onTick(player, state.connection,
                            () -> deny(player, state, "request_pending"));
                }
            } catch (InventoryStore.InvalidMove denied) {
                sessions.onTick(player, state.connection, () -> {
                    if (current(player) == state) {
                        dev.astralrecord.server.shared.gui.GuiSound.DENY.play(player);
                        player.sendMessage(Component.text(denied.getMessage(), NamedTextColor.RED));
                    }
                });
            } catch (IOException | RuntimeException failed) {
                if (!staged) reconcile(player, inventory, state, page);
            } finally {
                if (!staged) release(player, state);
            }
        })) {
            state.busy.set(false);
            deny(player, state, "request_pending");
        }
    }

    private void reconcile(Player player, InventoryActions inventory, Runtime state, OpenPage page) {
        if (current(player) != state) return;
        SkillLoadout saved = null;
        try {
            saved = api.loadSkillLoadout(state.connection.character);
        } catch (IOException | RuntimeException unavailable) {
            // 再読込できない間は既存のスキル表示を使わない。
        }
        applyLoadout(player, inventory, state, page, saved, true);
    }

    private void applyLoadout(Player player, InventoryActions inventory, Runtime state, OpenPage page,
                              SkillLoadout saved, boolean retryMessage) {
        sessions.onTick(player, state.connection, () -> {
            if (players.get(player) != state || state.connection.character == null
                    || !state.account.equals(state.connection.character.accountId())) return;
            var previous = state.loadout;
            state.loadout = saved;
            state.bindingActivity.incrementAndGet();
            if (current(player) != state) return;
            clearInvalidWraith(player, state);
            clearInvalidDualCrest(player, state);
            if (saved != null && SkillEffects.orreryInProgress(player)) reconcileOrrery(player, state, build(player, state));
            if (saved != null && previous != null) recordChanges(player, previous, saved);
            var telemetryListener = this.telemetry;
            if (telemetryListener != null && saved != null && state.connection.character != null) {
                telemetryListener.onBuildSnapshot(player, state.connection.character, saved, state.treeSkills);
            }
            if (retryMessage) deny(player, state, "skill_save_failed");
            if (page.stillOpen(player)) {
                if (saved == null) player.closeInventory();
                else showMenu(player, inventory, state, saved);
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
        player.sendMessage(Component.text(api.message(state.connection.language, key), NamedTextColor.RED));
        return false;
    }
}
