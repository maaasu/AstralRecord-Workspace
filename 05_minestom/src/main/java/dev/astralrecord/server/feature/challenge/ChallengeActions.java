package dev.astralrecord.server.feature.challenge;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.challenge.ChallengeAdmission.PartySnapshot;
import dev.astralrecord.server.feature.social.channelboost.ChannelBoosts;
import dev.astralrecord.server.feature.challenge.ChallengeCatalog.Definition;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.CombatRewardPlaque;
import dev.astralrecord.server.feature.combat.FieldRewardDisplay;
import dev.astralrecord.server.feature.combat.FieldRewardText;
import dev.astralrecord.server.feature.combat.ItemDropAnimation;
import dev.astralrecord.server.feature.player.DeathSpectate;
import dev.astralrecord.server.feature.player.FieldDeathMarker;
import dev.astralrecord.server.feature.player.PlayerDeathPresentation;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.feature.account.history.PlayerActivityEvents;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.mob.DungeonMobProfile;
import dev.astralrecord.server.feature.social.party.PartyFeature;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.Outcome;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.State;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.combat.CombatDisplay;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonBossBlessing;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonLayout;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonRooms;
import dev.astralrecord.server.feature.challenge.panel.BossPanel;
import dev.astralrecord.server.shared.hud.TitleYield;
import dev.astralrecord.server.shared.hud.panel.PanelGlyphs;
import dev.astralrecord.server.feature.challenge.panel.DungeonPanel;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.quest.record.AdventureRecordMobIcon;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.gui.InputSeat;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.condition.CommandCondition;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.network.packet.server.play.BlockActionPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.entity.EntityDeathEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.client.play.ClientInputPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import net.minestom.server.utils.chunk.ChunkUtils;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.core.ServerResourcePack;
import dev.astralrecord.server.core.ShutdownSequence;
import dev.astralrecord.server.feature.account.history.telemetry.PlayerTelemetryService;
import dev.astralrecord.server.feature.quest.guide.GuideActions;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.player.EntryProtectionGlow;
import dev.astralrecord.server.feature.player.FieldAfk;
import dev.astralrecord.server.feature.player.FieldDefeatRewards;
import dev.astralrecord.server.feature.quest.QuestActions;
import dev.astralrecord.server.feature.world.BlockReach;
import dev.astralrecord.server.shared.command.AdminCommandAccess;
import dev.astralrecord.server.feature.challenge.boss.morgras.MorgrasScriptureDrop;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonCartograph;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonClearPortal;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonReturnEffects;
import dev.astralrecord.server.feature.challenge.dungeon.DungeonRoomGuides;

/** コマンド・ゲーム入力・キャラクターセッションを挑戦ランタイムに接続する。 */
public final class ChallengeActions implements ChallengeCommands.Actions, ChallengeRuns.Hooks,
        ChallengeAdmission.Hooks, ShutdownSequence.Challenges {
    private static final net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer LEGACY =
            net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand();
    /** 毎秒のカウントダウン表示と、開始の瞬間に続けて送る挑戦パネルのコマ（約 1.5 秒）が消えるまでの tick 数。 */
    private static final int COUNTDOWN_TITLE_TICKS = 32;
    private static final Tag<Boolean> LOADING_MENU = Tag.Transient("astralrecord.challenge_loading_menu");
    private static final System.Logger LOG = System.getLogger(ChallengeActions.class.getName());

    private final AstralApi api;
    private final MasterData masters;
    private final Worlds worlds;
    private final PlayerSessions sessions;
    private final ChallengeVictoryDisplays victoryDisplays = new ChallengeVictoryDisplays();
    private final Map<UUID, ChallengeCancelMarker> cancelMarkers = new ConcurrentHashMap<>();
    private final ChallengeRuns runs;
    private final ChallengeRewards rewards;
    private final ChallengeProgress progress;
    private final DungeonCartograph cartograph;
    private final DungeonRoomGuides roomGuides = new DungeonRoomGuides();
    private final QuestActions quests;
    private final GuideActions guide;
    private final PartyFeature parties;
    private final AdminCommandAccess adminAccess;
    private final ChannelBoosts boosts;
    private final FieldAfk afk;
    private final ChallengeAdmission admission;
    private final Map<UUID, ChallengeCatalog> runMasters = new ConcurrentHashMap<>();
    private final Map<Player, UUID> enrolledAccounts = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> runParties = new ConcurrentHashMap<>();
    private final Map<Player, UUID> readyAccounts = new ConcurrentHashMap<>();
    private final Set<Player> shifting = ConcurrentHashMap.newKeySet();
    private final Set<Player> traveling = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService masterReads = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("dev-challenge-masters").factory());
    private final Task admissionTimer;
    private final Task dungeonReturnEffectsTimer;
    private final ChallengeReceptionDisplay receptions;
    private final DungeonClearPortal clearPortals;
    private volatile PlayerTelemetryService telemetry;

    public void telemetry(PlayerTelemetryService telemetry) {
        this.telemetry = telemetry;
    }

    public Run activeRun(Player player) {
        return player == null ? null : runs.find(player).orElse(null);
    }
    private volatile ChallengeCatalog catalog = ChallengeCatalog.empty();
    private volatile Consumer<Player> skillReviveNotice = ignored -> {};
    private volatile Consumer<Player> revivalRefill = ignored -> {};
    private volatile Consumer<Player> restRecover = ignored -> {};
    private final Map<UUID, ActionMenu> activeBlessingMenus = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> activeBlessingRooms = new ConcurrentHashMap<>();
    private final Map<UUID, Long> restCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> chestCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, FieldDeathMarker> deathMarkers = new ConcurrentHashMap<>();
    private final Object catalogLock = new Object();
    private volatile String appliedRevision;
    private volatile boolean challengeCountdownPack;
    private volatile Predicate<Player> dungeonClearJavaPack = player -> false;
    private volatile Predicate<Player> dungeonClearBedrockPack = player -> false;
    private volatile Predicate<Player> combatRewardPlaquePack = player -> false;
    private volatile java.util.function.Predicate<Player> challengeCountdownBedrockPack = player -> false;
    private volatile Predicate<Player> challengePanelPack = player -> false;
    private volatile Predicate<Player> dungeonReturnPortalPack = player -> false;
    private final ChallengePanelPlayback panels = new ChallengePanelPlayback();
    private final EntryProtectionGlow entryGlow = new EntryProtectionGlow();

    public void enableChallengeCountdownPack(boolean available) { challengeCountdownPack = available; }
    public void enableDungeonClearSound(Predicate<Player> javaPack, Predicate<Player> bedrockPack) {
        dungeonClearJavaPack = Objects.requireNonNull(javaPack);
        dungeonClearBedrockPack = Objects.requireNonNull(bedrockPack);
    }

    public void enableCombatRewardPlaque(Predicate<Player> ready) {
        combatRewardPlaquePack = Objects.requireNonNull(ready);
    }

    public void enableChallengeCountdownBedrockPack(java.util.function.Predicate<Player> ready) {
        challengeCountdownBedrockPack = Objects.requireNonNull(ready);
    }

    /** Java 版で挑戦開始パネルの字形を適用済みか判定する条件を設定する。 */
    public void enableChallengePanel(Predicate<Player> ready) {
        challengePanelPack = Objects.requireNonNull(ready);
    }

    /** Java 版でダンジョンクリア帰還ポータルの3Dモデルを適用済みか判定する条件を設定する。 */
    public void enableDungeonReturnPortal(Predicate<Player> ready) {
        dungeonReturnPortalPack = Objects.requireNonNull(ready);
    }

    /** 帰還ポータルの右クリック判定エンティティか返す（ActionRing / AttackActions の優先対象判定用）。 */
    public boolean isClearPortalInteraction(Entity entity) {
        return clearPortals.isInteraction(entity);
    }

    public ChallengeActions(Path root, AstralApi api, MasterData masters, Worlds worlds, PlayerSessions sessions,
                     InventoryActions inventory, QuestActions quests, PartyFeature parties,
                     AdminCommandAccess adminAccess, ChannelBoosts boosts, GuideActions guide, FieldAfk afk,
                     Predicate<Player> javaReceptionReady, MessageCatalog receptionMessages) {
        this.api = api;
        this.masters = masters;
        this.worlds = worlds;
        this.sessions = sessions;
        receptions = new ChallengeReceptionDisplay(javaReceptionReady, (viewer, definition) ->
                ChallengeReceptionPrompt.text(receptionMessages, sessions.language(viewer), definition));
        clearPortals = new DungeonClearPortal(
                viewer -> dungeonReturnPortalPack.test(viewer),
                viewer -> receptionMessages.component(sessions.language(viewer), "dungeon_clear_return_portal_prompt"));
        runs = new ChallengeRuns(root.resolve("worlds"), worlds, this, ChallengeRuns.Limits.fromEnvironment(System.getenv()));
        this.quests = quests;
        this.parties = parties;
        this.adminAccess = adminAccess;
        this.boosts = boosts;
        this.guide = guide;
        this.afk = afk;
        admission = new ChallengeAdmission(this);
        rewards = new ChallengeRewards(sessions, inventory, api, afk);
        progress = new ChallengeProgress(sessions, inventory);
        cartograph = new DungeonCartograph(inventory, sessions, masters, runs, api.messages(), api, () -> catalog);
        runs.onDungeonMapChanged(this::refreshDungeonGuides);
        ChallengeCommands.register(this);
        registerEvents();
        receptions.start(() -> allEntries(catalog), worlds::findInstance);
        admissionTimer = MinecraftServer.getSchedulerManager().buildTask(admission::tick)
                .delay(TaskSchedule.seconds(1)).repeat(TaskSchedule.seconds(1)).schedule();
        var returnEffectInterval = TaskSchedule.tick(DungeonReturnEffects.INTERVAL_TICKS);
        dungeonReturnEffectsTimer = MinecraftServer.getSchedulerManager().buildTask(this::showDungeonReturnEffects)
                .delay(returnEffectInterval).repeat(returnEffectInterval).schedule();
    }

    public void onSkillRevivePending(Consumer<Player> listener) {
        skillReviveNotice = Objects.requireNonNull(listener);
    }

    /** 挑戦中の死亡から復帰したときのステータス回復（MP 等）を登録する。 */
    public void onRevivalComplete(Consumer<Player> listener) {
        revivalRefill = Objects.requireNonNull(listener);
    }

    public boolean inChallenge(Player player) { return runs.find(player).isPresent(); }

    /** 報酬チェストや帰還ブロックへ近づきながら右クリックしてもクライアント側で弾かれないよう、リーチ制限を解除する余裕距離。 */
    private static final double BLOCK_REACH_APPROACH_MARGIN = 3.0;

    public void onRestRecover(Consumer<Player> listener) {
        this.restRecover = Objects.requireNonNull(listener);
    }

    /** 通常のリーチ周辺にある、プレイヤー自身のダンジョンの操作だけを例外にする。 */
    public boolean hasDungeonBlockInReach(Player player) {
        Run run = dungeonWithBlockInputs(player);
        if (run == null) return false;
        if (reachableBlock(player, run.returnPosition(), Block.LODESTONE)
                || run.state() == State.RESULT && reachableBlock(player, run.rewardPosition(), Block.CHEST)
                && rewards.canOpen(player, run)) {
            return true;
        }
        DungeonRooms rooms = runs.dungeonRooms(run);
        if (rooms == null) return false;
        for (Pos pos : rooms.specialInteractPositions()) {
            if (BlockReach.inRange(player, pos, BLOCK_REACH_APPROACH_MARGIN)) return true;
        }
        Point target = player.getTargetBlockPosition(7);
        if (target != null && rooms.gateConnectionAt(target) != null
                && BlockReach.inRange(player, target, BLOCK_REACH_APPROACH_MARGIN)) {
            return true;
        }
        return false;
    }

    private static boolean reachableBlock(Player player, Point position, Block block) {
        var instance = player.getInstance();
        return position != null && BlockReach.inRange(player, position, BLOCK_REACH_APPROACH_MARGIN)
                && ChunkUtils.isLoaded(instance.getChunkAt(position)) && instance.getBlock(position).compare(block);
    }

    /** 報酬と帰還のクリックを、手持ち武器の操作より先に処理する。 */
    public boolean useDungeonBlock(PlayerBlockInteractEvent event) {
        return interactDungeonBlock(event.getPlayer(), event.getBlockPosition(), event.getBlock(),
                event.getCursorPosition(), false);
    }

    /** 左クリック／タップ（採掘開始）でも宝箱や扉・祭壇などを操作できるようにする（統合版対応）。 */
    public boolean attackDungeonBlock(Player player, Point position) {
        if (position == null || player.getInstance() == null) return false;
        var chunk = player.getInstance().getChunkAt(position);
        if (!ChunkUtils.isLoaded(chunk)) return false;
        return interactDungeonBlock(player, position, player.getInstance().getBlock(position), null, true);
    }

    private boolean interactDungeonBlock(Player player, Point position, Block block, Point cursor, boolean attack) {
        Run run = dungeonWithBlockInputs(player);
        if (run == null || position == null || block == null) return false;
        boolean visible = attack ? BlockReach.isVisibleBlock(player, position)
                : BlockReach.canInteractBlock(player, position, cursor);
        boolean reward = run.state() == State.RESULT && block.compare(Block.CHEST)
                && position.sameBlock(run.rewardPosition()) && rewards.canOpen(player, run);
        Point returnPosition = run.returnPosition();
        boolean exit = returnPosition != null && block.compare(Block.LODESTONE)
                && position.sameBlock(returnPosition);
        if (reward || exit) {
            if (visible) {
                if (reward) openRewardChest(player, run);
                else if (player.isSneaking()) openCancelFromDrop(player);
                else runs.returnGate(player);
            }
            return true;
        }
        DungeonRooms rooms = runs.dungeonRooms(run);
        if (rooms == null) return false;
        Integer gateConn = rooms.gateConnectionAt(position);
        if (gateConn != null) {
            if (visible) {
                handleGateInteract(player, run, rooms, gateConn);
            }
            return true;
        }
        Integer restRoom = rooms.restRoomAt(position);
        if (restRoom != null) {
            if (visible) {
                handleRestInteract(player, run, restRoom, position);
            }
            return true;
        }
        Integer treasureRoom = rooms.treasureRoomAt(position);
        if (treasureRoom != null && block.compare(Block.CHEST)) {
            if (visible) {
                handleTreasureInteract(player, run, treasureRoom, position);
            }
            return true;
        }
        Integer altarRoom = rooms.eliteAltarRoomAt(position);
        if (altarRoom != null && block.compare(Block.ENCHANTING_TABLE)) {
            if (visible) {
                handleAltarInteract(player, run, altarRoom);
            }
            return true;
        }
        return false;
    }

    private void openRewardChest(Player player, Run run) {
        if (!acquireChestCooldown(player)) return;
        rewards.open(player, run);
    }

    private boolean acquireChestCooldown(Player player) {
        long now = player.getAliveTicks();
        Long last = chestCooldowns.get(player.getUuid());
        if (last != null && now - last < 6L) return false;
        chestCooldowns.put(player.getUuid(), now);
        return true;
    }

    private boolean tryOpenNearestDungeonChest(Player player, Run run) {
        Pos pos = player.getPosition();
        var instance = run.instance();
        if (instance == null) return false;
        if (run.state() == State.RESULT && run.rewardPosition() != null
                && rewards.canOpen(player, run)
                && pos.distanceSquared(run.rewardPosition()) <= 2.5 * 2.5
                && instance.isChunkLoaded(run.rewardPosition())
                && instance.getBlock(run.rewardPosition()).compare(Block.CHEST)
                && BlockReach.isVisibleBlock(player, run.rewardPosition())) {
            openRewardChest(player, run);
            return true;
        }
        DungeonRooms rooms = runs.dungeonRooms(run);
        if (rooms == null) return false;
        for (int roomId : rooms.treasureRoomIds()) {
            if (runs.isRoomKeyLocked(run, roomId)) continue;
            Pos chest = rooms.treasureChestPosition(roomId);
            if (chest != null && pos.distanceSquared(chest) <= 2.5 * 2.5
                    && instance.isChunkLoaded(chest)
                    && instance.getBlock(chest).compare(Block.CHEST)
                    && BlockReach.isVisibleBlock(player, chest)) {
                handleTreasureInteract(player, run, roomId, chest);
                return true;
            }
        }
        return false;
    }

    private Run dungeonWithBlockInputs(Player player) {
        if (player.getGameMode() == GameMode.SPECTATOR || player.isDead()) return null;
        Run run = runs.find(player).orElse(null);
        return run != null && run.definition().type() == ChallengeType.DUNGEON && run.instance() != null
                && player.getInstance() == run.instance() && (run.state() == State.RUNNING || run.state() == State.RESULT)
                && run.containsMember(player) ? run : null;
    }

    public ChallengeType typeOf(Player player) {
        return runs.find(player).map(run -> run.definition().type()).orElse(null);
    }

    public List<ChallengeHud.Row> hudRows(Player player) {
        if (!player.isActive() || player.getInstance() == null || !isCurrent(player)) return List.of();
        var view = runs.hud(player);
        if (view == null && player.getGameMode() != GameMode.SPECTATOR)
            view = admission.hud(player, this::resultMemberName);
        return ChallengeHud.rows(view, api.messages(), sessions.language(player));
    }

    public boolean partyMutationBlocked(UUID id) { return runs.partyMutationBlocked(id); }

    public boolean skillRevivePending(Player player) {
        return runs.find(player).isPresent() && runs.skillRevivePending(player);
    }

    public boolean reviveWithSkill(Player player, Pos position) {
        return runs.find(player).isPresent() && runs.reviveWithSkill(player, position);
    }

    public void start() {
        masterReads.scheduleWithFixedDelay(
                ServerExceptions.guarded("ChallengeActions#refreshCatalog", this::refreshCatalog),
                0, 15, TimeUnit.SECONDS);
    }

    /** 定期ポーリングを待たずに現在のマスター版で挑戦・ボスカタログを即座に更新する。 */
    public void refreshCatalogNow() throws java.io.IOException {
        synchronized (catalogLock) {
            if (masterReads.isShutdown()) return;
            String revision = masters.snapshot().revision();
            var next = ChallengeCatalog.load(api, revision);
            if (masterReads.isShutdown()) return;
            var warnedWorlds = new HashSet<String>();
            for (var definition : allEntries(next)) {
                var entrance = definition.entrance();
                try {
                    worlds.prepareChallengeEntrance(entrance.world(), entrance.position());
                } catch (Exception unavailable) {
                    if (catalogCancellation(masterReads.isShutdown(), unavailable)) return;
                    if (warnedWorlds.add(entrance.world())) {
                        LOG.log(System.Logger.Level.WARNING, "挑戦受付の地形を読み込めません　"
                                + entrance.world() + " (" + definition.id() + ")", unavailable);
                    }
                }
            }
            if (masterReads.isShutdown()) return;
            catalog = next;
            appliedRevision = revision;
        }
    }

    private void refreshCatalog() {
        synchronized (catalogLock) {
            if (masterReads.isShutdown()) return;
            String revision = masters.snapshot().revision();
            if (!revision.equals(appliedRevision)) {
                try {
                    refreshCatalogNow();
                } catch (Exception unavailable) {
                    if (!catalogCancellation(masterReads.isShutdown(), unavailable))
                        LOG.log(System.Logger.Level.WARNING, "挑戦マスターを更新できません　" + unavailable.getMessage());
                }
            }
        }
    }

    /** 終了時に自分で中断した取得だけは正常な停止。稼働中の中断や通信失敗は警告を残す。 */
    public static boolean catalogCancellation(boolean shuttingDown, Throwable failure) {
        if (!shuttingDown) return false;
        for (int depth = 0; depth < 8 && failure != null; depth++, failure = failure.getCause()) {
            if (failure instanceof InterruptedException) return true;
        }
        return false;
    }

    private void registerEvents() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerDisconnectEvent.class, event -> {
            var player = event.getPlayer();
            victoryDisplays.clear(player);
            entryGlow.clear(player);
            UUID disconnectedAccount = readyAccounts.remove(player);
            cartograph.disconnect(player, disconnectedAccount);
            admission.disconnected(player);
            runs.disconnected(player);
            enrolledAccounts.remove(player);
            shifting.remove(player);
            traveling.remove(player);
        });
        events.addListener(PlayerTickEvent.class, event -> {
            var player = event.getPlayer();
            cartograph.tickHeldDisplay(player);
            var enrolled = enrolledAccounts.get(player);
            var session = sessions.get(player);
            if (enrolled != null && session != null && !session.reloading && !session.transferring
                    && (session.character == null || !enrolled.equals(session.character.accountId()))) {
                runs.leave(player);
                enrolledAccounts.remove(player, enrolled);
            }
            UUID account = account(player);
            if (account == null) {
                UUID previous = readyAccounts.remove(player);
                if (previous != null) cartograph.clearAccount(previous);
            } else {
                UUID previous = readyAccounts.put(player, account);
                if (previous != null && !previous.equals(account)) cartograph.clearAccount(previous);
                if (!account.equals(previous)) runs.reconnect(player);
            }
            if (clearPortals.hasActiveIn(player.getInstance())) {
                var run = runs.find(player).orElse(null);
                if (run != null && run.state() == State.RESULT
                        && clearPortals.shouldStepInReturn(run.id(), player)) {
                    returnThroughClearPortal(run, player);
                }
            }
        });
        events.addListener(PlayerPacketEvent.class, event -> {
            if (event.isCancelled()) return;
            if (event.getPacket() instanceof ClientPlayerActionPacket action && isDropShortcut(action.status())) {
                if (openCancelFromDrop(event.getPlayer())) event.setCancelled(true);
                return;
            }
            if (!(event.getPacket() instanceof ClientInputPacket input)) return;
            var player = event.getPlayer();
            if (!input.shift()) shifting.remove(player);
            else if (shifting.add(player) && !InputSeat.active(player)) {
                var run = runs.find(player).orElse(null);
                if (run != null && run.definition().type() == ChallengeType.DUNGEON
                        && run.instance() == player.getInstance()) {
                    if (run.returnPosition() != null
                            && run.returnPosition().distanceSquared(player.getPosition()) <= 4) {
                        runs.returnGate(player);
                        return;
                    }
                    if (run.state() == State.RESULT && clearPortals.isInSneakRange(run.id(), player)) {
                        returnThroughClearPortal(run, player);
                        return;
                    }
                    if (tryOpenNearestDungeonChest(player, run)) {
                        return;
                    }
                }
                allEntries(catalog).stream().filter(definition -> inEntrance(player, definition))
                        .min(Comparator.comparingDouble(d -> d.entrance().position().distanceSquared(player.getPosition())))
                        .ifPresent(definition -> {
                            if (definition.type() == ChallengeType.DUNGEON) startDungeon(player, definition.id());
                            else offer(player, definition);
                        });
            }
        });
        events.addListener(net.minestom.server.event.player.PlayerEntityInteractEvent.class, event -> {
            var player = event.getPlayer();
            if (event.getHand() != PlayerHand.MAIN) return;
            var run = runs.find(player).orElse(null);
            if (run == null) return;
            if (run.state() == State.RESULT && clearPortals.matchesInteraction(run.id(), event.getTarget())) {
                returnThroughClearPortal(run, player);
                return;
            }
            if (!player.isSneaking()) return;
            var marker = cancelMarkers.get(run.id());
            if (marker != null && marker.matches(event.getTarget())) openCancelFromDrop(player);
        });
        events.addListener(PlayerMoveEvent.class, event -> {
            if (event.isCancelled()) return;
            var player = event.getPlayer();
            Pos requested = event.getNewPosition();
            // 歩いた区間は記録し、戦闘中の部屋への着地点補正（requested→resolved）だけをテレポート扱いで除く。
            runs.find(player).ifPresent(run -> sessions.activity.moved(run, player, player.getInstance(),
                    player.getPosition(), requested));
            event.setNewPosition(runs.moved(player, requested));
        });
        events.addListener(PlayerUseItemEvent.class, event -> {
            if (!event.isCancelled() && event.getHand() == PlayerHand.MAIN && cartograph.rightClick(event.getPlayer())) event.setCancelled(true);
        });
        events.addListener(PlayerBlockInteractEvent.class, event -> {
            if (event.isCancelled() || event.isBlockingItemUse() || event.getHand() != PlayerHand.MAIN) return;
            if (cartograph.rightClick(event.getPlayer())) {
                event.setBlockingItemUse(true);
                event.setCancelled(true);
            }
        });
        events.addListener(EntityDamageEvent.class, event -> {
            if (event.isCancelled() || !(event.getEntity() instanceof Player player)) return;
            Run run = runs.find(player).filter(value -> player.getInstance() == value.instance()).orElse(null);
            if (run == null) return;
            if (blockedIncomingDamage(run, player)) {
                event.setCancelled(true);
                return;
            }
            float amount = event.getDamage().getAmount();
            double available = player.getHealth() + (double) player.getAdditionalHearts();
            if (Float.isFinite(amount) && amount > 0) runs.recordTaken(player, Math.min(amount, available));
            if (amount >= available) {
                confirmChallengeDeath(run,player,event.getDamage().getAttacker() instanceof CombatMob mob ? mob : null,
                        false, ()->event.setCancelled(true));
            }
        });
        events.addListener(PlayerDisconnectEvent.class, event -> {
            FieldRewardDisplay.clear(event.getPlayer());
            ItemDropAnimation.clear(event.getPlayer());
            PlayerDeathPresentation.clear(event.getPlayer(), false, false);
            clearPortals.forget(event.getPlayer(), false);
        });
        events.addListener(PlayerDeathEvent.class, event -> {
            FieldRewardDisplay.clear(event.getPlayer());
            ItemDropAnimation.clear(event.getPlayer());
            victoryDisplays.clear(event.getPlayer());
        });
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) {
                FieldRewardDisplay.clear(player);
                ItemDropAnimation.clear(player);
                victoryDisplays.clear(player);
                entryGlow.clear(player);
                clearPortals.forget(player, true);
            }
        });
        events.addListener(EntityDeathEvent.class, event -> {
            if (!(event.getEntity() instanceof CombatMob mob) || !mob.inChallenge() || mob.isFishingMob()) return;
            var damage = mob.getLastDamageSource();
            Player killer = damage == null ? null : challengeKiller(damage.getAttacker());
            Instance instance = mob.getInstance();
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                Run run = runs.active().stream().filter(candidate -> candidate.instance() == instance)
                        .findFirst().orElse(null);
                if (run == null || instance == null) return;
                var recipients = run.members().stream().filter(this::isCurrent)
                        .filter(player -> player.getInstance() == instance).toList();
                var snapshot = runMasters.getOrDefault(run.id(), catalog);
                if (runs.defeated(instance, mob, killer)) {
                    for (Player recipient : recipients) {
                        try {
                            boolean morgrasScripture = MorgrasScriptureDrop.roll(run.definition().type(),
                                    run.definition().id(), mob.mobId(), mob.mobCategory(),
                                    run.finalRewardCandidate(mob.getUuid()) && mob.getUuid().equals(run.victoryDefeatedMobId()),
                                    recipient == killer && recipient.isOnline() && run.containsMember(recipient)
                                            && isCurrent(recipient) && recipient.getInstance() == instance,
                                    ThreadLocalRandom.current()::nextDouble);
                            settleDefeat(run, snapshot, mob, recipient, morgrasScripture);
                        } catch (RuntimeException invalid) {
                            LOG.log(System.Logger.Level.WARNING, "討伐報酬を処理できません　" + mob.mobId(), invalid);
                        }
                    }
                }
            });
        });
    }

    public void recordEncounterDamage(Player player, CombatMob enemy, float applied) {
        runs.recordDamage(player, enemy, applied);
    }

    public boolean blocksIncomingDamage(Player player) {
        return runs.find(player).filter(run -> player.getInstance() == run.instance())
                .map(run -> blockedIncomingDamage(run, player)).orElse(false);
    }

    private boolean blockedIncomingDamage(Run run, Player player) {
        return run.state() != State.RUNNING || runs.entryProtected(run, player);
    }

    public boolean handleRedirectedLethalDamage(Player player, double damage) {
        if (damage < player.getHealth()) return false;
        Run run = runs.find(player).filter(value -> player.getInstance() == value.instance()).orElse(null);
        if (run == null) return false;
        runs.recordTaken(player, player.getHealth());
        return confirmChallengeDeath(run, player, null, false, () -> {});
    }

    public void recordEncounterTaken(Player target, double applied) {
        runs.recordTaken(target, applied);
    }

    public void recordEncounterHealing(Player source, Player target, float applied) {
        runs.recordHealing(source, target, applied);
    }

    public void fieldDefeated(Player killer, CombatMob mob) {
        if (mob.inChallenge() || !mob.claimDefeat()) return;
        var localTelemetry = this.telemetry;
        if (localTelemetry != null) localTelemetry.recordMobDefeated(mob);
        UUID killerId = killer.getUuid();
        var attackers = mob.attackers();
        var party = parties.members(killerId);
        var manager = MinecraftServer.getConnectionManager();
        var players = new HashMap<UUID, Player>();
        players.put(killerId, killer);
        var candidates = new HashMap<UUID, FieldDefeatRewards.Candidate>();
        candidates.put(killerId, fieldCandidate(killer));
        for (UUID id : Stream.concat(attackers.stream(), party.stream()).distinct().toList()) {
            if (id.equals(killerId)) continue;
            Player player = manager.getOnlinePlayerByUuid(id);
            if (player == null) continue;
            players.put(id, player);
            candidates.put(id, fieldCandidate(player));
        }
        for (UUID id : FieldDefeatRewards.recipients(attackers, killerId, party, candidates)) {
            try {
                settleFieldDefeat(mob, players.get(id));
            } catch (RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "討伐報酬を処理できません　" + mob.mobId(), failure);
            }
        }
    }

    private FieldDefeatRewards.Candidate fieldCandidate(Player player) {
        var instance = player.getInstance();
        var position = player.getPosition();
        return new FieldDefeatRewards.Candidate(instance == null ? null : instance.getUuid(),
                position.x(), position.y(), position.z(), player.isOnline(), player.isDead(), account(player) != null);
    }

    private static Player challengeKiller(Entity attacker) {
        if (attacker instanceof Player player) return player;
        var pet = attacker == null ? null : attacker.getTag(CombatMob.PREVIEW_PET_TARGET);
        return pet == null ? null : pet.owner();
    }

    private void settleDefeat(Run run, ChallengeCatalog snapshot, CombatMob mob, Player recipient,
                              boolean morgrasScripture) {
        quests.recordKill(recipient, mob.getUuid(), mob.mobId(), mob.mobLevel());
        guide.defeated(recipient, mob.mobId(), mob.mobLevel());
        var type = run.definition().type();
        boolean idle = afk.isAfk(recipient);
        var defeated = mob.getUuid();
        boolean finalCandidate = run.finalRewardCandidate(defeated);
        Consumer<ChallengeProgress.Event> presentation = null;
        if (finalCandidate) {
            var death = mob.getPosition();
            var mobId = mob.mobId();
            var session = sessions.get(recipient);
            presentation = event -> {
                if (!idle && !event.drops().isEmpty()) {
                    playDropAnimation(recipient, session, run.instance(), death, mobId, event.drops());
                }
                settledChallengeDefeat(run, defeated, recipient, event);
            };
        } else if (type == ChallengeType.DUNGEON && !idle) {
            presentation = defeatNotice(recipient, run.instance(), mob, true);
        }
        var loot = challengeKillLoot(type, idle, () -> {
            var rates = boosts.rates();
            var character = sessions.get(recipient).character;
            JsonObject drops = mob.drops();
            var random = ThreadLocalRandom.current();
            long gold = rollGold(drops, random);
            var rolled = type == ChallengeType.BOSS || type == ChallengeType.DUNGEON
                    ? FieldDefeatRewards.rates(recipient, character.combat(), rates, random) : null;
            long exp = challengeExperience(type, mob.experience(), character.level(), mob.mobLevel(),
                    rolled == null ? rates.exp() * 100d : rolled.expPercent());
            var items = type == ChallengeType.DUNGEON
                    ? snapshot.roll(drops, rolled.luck(), rolled.dropPercent(), random)
                    : List.<ChallengeLoot.Reward>of();
            return new ChallengeKillLoot(exp, items, gold);
        });
        // 離席中でも討伐記録は渡す。クリア報酬の判定はこの経路とは別。
        progress.recordDefeat(recipient, defeated, mob.mobId(), mob.mobCategory(), loot.experience(), loot.items(), loot.gold(),
                presentation, morgrasScripture);
    }

    public record ChallengeKillLoot(long experience, List<ChallengeLoot.Reward> items, long gold) {}

    public static ChallengeKillLoot challengeKillLoot(ChallengeType type, boolean afk,
                                               java.util.function.Supplier<ChallengeKillLoot> roll) {
        if (afk && (type == ChallengeType.BOSS || type == ChallengeType.DUNGEON))
            return new ChallengeKillLoot(0, List.of(), 0);
        return roll.get();
    }

    private void settledChallengeDefeat(Run run, UUID defeated, Player recipient, ChallengeProgress.Event event) {
        if (!defeated.equals(run.victoryDefeatedMobId()) || !event.account().equals(account(recipient))
                || recipient.getInstance() != run.instance() || !run.containsMember(recipient)
                || run.state() != State.RESULT) return;
        try {
            var lines = rewards.settledDefeatLines(recipient, event);
            if (lines.isEmpty()) return;
            var result = run.victorySummary();
            var language = sessions.language(recipient);
            var clearRewards = rewards.resultRewardLines(run, recipient);
            victoryDisplays.replacePages(run.id(), recipient, run.victoryReturnSeconds(),
                    initial -> ChallengeVictoryNotice.plaqueBook(api.messages(), language,
                            run.definition().type() == ChallengeType.BOSS,
                            run.definition().name(), result, initial, clearRewards, lines));
        } catch (RuntimeException presentation) {
            LOG.log(System.Logger.Level.WARNING, "討伐報酬の受領表示を更新できません　" + run.id(), presentation);
        }
    }

    public static long challengeExperience(ChallengeType type, long experience, int playerLevel, int mobLevel, double ratePercent) {
        if (type == ChallengeType.BOSS || type == ChallengeType.DUNGEON)
            return FieldDefeatRewards.experience(experience, playerLevel, mobLevel, ratePercent);
        long gap = Math.abs((long) playerLevel - mobLevel);
        return experience <= 0 ? 0 : Math.max(1, Math.round(experience * Math.max(.1, 1 - gap * .05) * ratePercent / 100d));
    }

    // ステラシードは弱体化したモブを群れで出現させるため、EXPを半減以上抑える。
    private static final double STELLA_ENEMY_EXP_MULTIPLIER = 0.30;
    private static final double STELLA_BOSS_EXP_MULTIPLIER = 0.40;

    static long stellaExperience(long baseExperience, String category) {
        if (baseExperience <= 0) return 0;
        double multiplier = "BOSS".equalsIgnoreCase(category) ? STELLA_BOSS_EXP_MULTIPLIER : STELLA_ENEMY_EXP_MULTIPLIER;
        return Math.max(1, Math.round(baseExperience * multiplier));
    }

    /** 開拓記録の所有者とは独立に、同じ挑戦に入場した各キャラクターへ討伐分を精算する。 */
    public void stellaDefeated(CombatMob mob, Player recipient) {
        if (!isCurrent(recipient) || !mob.inChallenge() || mob.getInstance() == null
                || recipient.getInstance() != mob.getInstance()) return;
        settleMobDefeat(mob, recipient, true);
    }

    private void settleFieldDefeat(CombatMob mob, Player recipient) {
        settleMobDefeat(mob, recipient, false);
    }

    private void settleMobDefeat(CombatMob mob, Player recipient, boolean stella) {
        UUID owner = account(recipient);
        if (owner == null) return;
        var session = sessions.get(recipient);
        var character = session == null ? null : session.character;
        if (character == null || !owner.equals(character.accountId())) return;
        quests.recordKill(recipient, mob.getUuid(), mob.mobId(), mob.mobLevel());
        guide.defeated(recipient, mob.mobId(), mob.mobLevel());
        long exp = 0;
        long gold = 0;
        List<ChallengeLoot.Reward> items = List.of();
        boolean idle = afk.isAfk(recipient);
        var presentation = idle ? null : defeatNotice(recipient, mob.getInstance(), mob, stella);
        if (!idle) {
            var random = ThreadLocalRandom.current();
            var rates = FieldDefeatRewards.rates(recipient, character.combat(), boosts.rates(), random);
            long baseExp = stella ? stellaExperience(mob.experience(), mob.mobCategory()) : mob.experience();
            exp = FieldDefeatRewards.experience(baseExp, character.level(), mob.mobLevel(), rates.expPercent());
            if (!stella) {
                gold = mob.rollFieldGold(random);
                items = mob.rollFieldLoot(rates.luck(), rates.dropPercent(), random);
            }
            // ステラシードは既存モブのドロップを使用しない。将来シジル等の専用ドロップをここで抽選する。
        }
        if (stella) {
            // ステラシードの討伐は冒険記録の討伐判定に含めない。
            progress.recordUnrecordedDefeat(recipient, mob.getUuid(), mob.mobId(), mob.mobCategory(),
                    exp, items, gold, presentation);
        } else {
            progress.recordDefeat(recipient, mob.getUuid(), mob.mobId(), mob.mobCategory(),
                    exp, items, gold, presentation);
        }
    }

    private Consumer<ChallengeProgress.Event> defeatNotice(Player recipient, Instance world, CombatMob mob,
                                                           boolean inDungeon) {
        var session = sessions.get(recipient);
        if (session == null) return null;
        var title = mob.displayName();
        var death = mob.getPosition();
        String mobId = mob.mobId();
        var tier = rewardTier(mob.mobCategory(), inDungeon);
        boolean inFocus = FieldRewardDisplay.isInFocus(recipient, death);
        return receipt -> {
            if (!receipt.drops().isEmpty()) {
                playDropAnimation(recipient, session, world, death, mobId, receipt.drops());
            }
            String mode = PlayerSettings.value(recipient, PlayerSettingKey.DEFEAT_LOG_DISPLAY);
            boolean hasDrop = !receipt.drops().isEmpty();
            boolean hasRare = receipt.drops().stream().anyMatch(drop -> drop.rare(receipt.category()));
            if (!FieldRewardDisplay.shouldShow(mode, inFocus, hasDrop, hasRare)) return;
            var definitions = session.inventoryDefinitions == null ? masters.snapshot() : session.inventoryDefinitions;
            boolean plaque = combatRewardPlaquePack.test(recipient);
            var text = FieldRewardText.render(api.messages(), session.language, title,
                    receipt.experience(), receipt.gold(), receipt.drops(), plaque, id -> {
                        var item = definitions.item(id);
                        return item == null ? null : LEGACY.deserialize(item.get("name") instanceof com.google.gson.JsonPrimitive label
                                && label.isString() ? label.getAsString() : id);
                    });
            try {
                FieldRewardDisplay.show(recipient, world, death, text, plaque, tier, hasRare);
            } catch (RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "討伐通知を表示できません　" + mobId, failure);
            }
        };
    }

    private void playDropAnimation(Player recipient, PlayerSessions.Session session, Instance world, Pos death,
                                   String mobId, List<ChallengeLoot.Reward> drops) {
        try {
            var definitions = session == null || session.inventoryDefinitions == null
                    ? masters.snapshot() : session.inventoryDefinitions;
            var stacks = new ArrayList<net.minestom.server.item.ItemStack>();
            for (var drop : drops) {
                JsonObject master = definitions.item(drop.itemId());
                boolean equipment = master != null && master.get("equipment") instanceof JsonObject;
                var appearance = ItemAppearance.from(master);
                if (equipment) {
                    int count = Math.max(1, drop.amount());
                    for (int i = 0; i < count && stacks.size() < ItemDropAnimation.MAX_ITEMS_PER_DEFEAT; i++) {
                        stacks.add(appearance.stack(1, true));
                    }
                } else {
                    stacks.add(appearance.stack(Math.max(1, drop.amount()), false));
                }
                if (stacks.size() >= ItemDropAnimation.MAX_ITEMS_PER_DEFEAT) break;
            }
            ItemDropAnimation.play(recipient, world, death, stacks);
        } catch (RuntimeException failure) {
            LOG.log(System.Logger.Level.WARNING, "ドロップ演出を表示できません　" + mobId, failure);
        }
    }

    static CombatRewardPlaque.Tier rewardTier(String mobCategory, boolean inDungeon) {
        if ("BOSS".equalsIgnoreCase(mobCategory)) {
            return inDungeon ? CombatRewardPlaque.Tier.DUNGEON_BOSS : CombatRewardPlaque.Tier.FIELD_BOSS;
        }
        return CombatRewardPlaque.Tier.COMMON;
    }

    private static long rollGold(JsonObject drops, ThreadLocalRandom random) {
        if (!(drops.get("money") instanceof JsonObject range)) return 0;
        int low = Math.max(0, range.get("min").getAsInt());
        int high = Math.max(0, range.get("max").getAsInt());
        return random.nextLong(Math.min(low, high), (long) Math.max(low, high) + 1);
    }

    @Override public boolean maySuggestAdmin(Player player) {
        return adminAccess.maySuggest(player);
    }

    @Override public CommandCondition adminPlayerCondition() {
        return adminAccess.condition(false);
    }

    @Override public void authorizeAdmin(Player player, Runnable action) {
        adminAccess.run(player, "challenge_permission", "world_admin_permission_unavailable", session -> action.run());
    }

    @Override public UUID account(Player player) {
        var session = sessions.get(player);
        if (session == null || session.joining || session.reloading || session.transferring
                || !sessions.isCurrent(player, session) || !player.isOnline()) return null;
        var character = session.character;
        return character == null || !character.gameplay() ? null : character.accountId();
    }

    @Override public UUID accountId(Player player) { return account(player); }

    public boolean isAfk(Player player) { return afk.isAfk(player); }

    public CombatDefense defense(Player player) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        return character == null ? CombatDefense.NONE : character.combat().defense(player.getHeldSlot());
    }

    @Override public boolean isCurrent(Player player) {
        var account = account(player);
        var enrolled = enrolledAccounts.get(player);
        return account != null && (enrolled == null || account.equals(enrolled));
    }

    @Override public String message(CommandSender sender, String key, Object... args) {
        var session = sender instanceof Player player ? sessions.get(player) : null;
        String template = api.messages().text(session == null ? "ja" : session.language, key);
        return args.length == 0 ? template : MessageFormat.format(template, args);
    }

    @Override public Component notice(CommandSender sender, String key, Object... args) {
        if (!(sender instanceof Player player)) return playerNotice(api.messages(), "ja", key, args);
        return playerNotice(api.messages(), sessions.language(player), key, args);
    }

    public static Component playerNotice(MessageCatalog messages, String language, String key, Object... args) {
        var parts = Arrays.stream(args)
                .map(value -> value instanceof Component component ? component
                        : value instanceof Number number ? Component.text(MessageFormat.format("{0}", number))
                        : Component.text(String.valueOf(value)))
                .toArray(Component[]::new);
        return messages.system(language, key, parts);
    }

    @Override public void message(Player player, String key, Object... args) {
        if (player.isOnline()) player.sendMessage(notice(player, key, args));
    }

    public static Component timedRunNotice(MessageCatalog messages, String language, ChallengeRuns.Notice notice, int value) {
        boolean countdown = notice == ChallengeRuns.Notice.COUNTDOWN_START;
        String key = countdown ? "challenge_countdown_announced" : "challenge_dungeon_doors_opened";
        try {
            return countdown ? playerNotice(messages, language, key, value) : playerNotice(messages, language, key);
        } catch (IllegalArgumentException missing) {
            var prefix = LEGACY.deserialize("&8[&6AstralRecord&8]&r");
            var text = LEGACY.deserialize(countdown ? "&e挑戦を" + value + "秒後に開始します。"
                    : "&a扉が開きました。次の部屋へ進んでください。");
            return prefix.append(Component.space()).append(text);
        }
    }

    @Override public void notice(Player player, ChallengeRuns.Notice notice, int value) {
        switch (notice) {
            case COUNTDOWN_START, DOORS_OPENED -> {
                if (player.isOnline())
                    player.sendMessage(timedRunNotice(api.messages(), sessions.language(player), notice, value));
            }
            case TRANSFER_FAILED -> message(player, "challenge_transfer_failed");
            case RETURNED -> sendChallengeSystem(player, "P_7015");
            case RETURN_FAILED -> sendChallengeSystem(player, "P_7017");
            case GATE_REJOINED -> sendChallengeSystem(player, "P_7025");
            case EMERGENCY_JOIN_FAILED -> sendChallengeSystem(player, "challenge_emergency_failed");
        }
    }

    private boolean inEntrance(Player player, Definition definition) {
        var entrance = definition.entrance();
        return worlds.contains(entrance.world()) && worlds.instance(entrance.world()) == player.getInstance()
                && player.getPosition().distanceSquared(entrance.position()) <= entrance.radius() * entrance.radius();
    }

    @Override public void startDungeon(Player player, String id) {
        catalog.find(ChallengeType.DUNGEON, id.toLowerCase(Locale.ROOT)).ifPresentOrElse(
                definition -> {
                    if (isCurrent(player) && inEntrance(player, definition)
                            && runs.active().stream().anyMatch(run -> run.definition().id().equals(definition.id())
                                    && run.definition().type() == definition.type() && runs.rejoin(player, run, false))) return;
                    offer(player, definition);
                },
                () -> message(player, "challenge_definition_missing", id));
    }

    private void offer(Player player, Definition definition) {
        if (!admissible(player, definition)) return;
        var session = sessions.get(player);
        UUID account = session.character.accountId();
        String name = plain(definition.name());
        var group = party(player);
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW,
                Component.text(message((CommandSender) player, "challenge_confirm_title", name)));
        String start = session.character.level() < definition.recommendedLevel()
                ? message((CommandSender) player, "challenge_confirm_low_level", definition.recommendedLevel())
                : message((CommandSender) player, "challenge_confirm_begin");
        fillChallengePanel(menu);
        menu.setItemStack(4, InventoryMenusPaperArt.icon("guide", ActionMenu.control(
                ItemStack.of(Material.KNOWLEDGE_BOOK).withCustomName(Component.text(name)))));
        var submitted = new AtomicBoolean(false);
        menu.button(12, InventoryMenusPaperArt.icon("confirm",
                ItemStack.of(Material.LIME_CONCRETE).withCustomName(Component.text(start))), () -> {
            if (!submitted.compareAndSet(false, true)) return;
            GuiSound.CONFIRM.play(player);
            showPreparingMenu(player, menu, definition);
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!account.equals(account(player)) || !admissible(player, definition)) {
                    closeLoadingMenu(player, menu);
                    if (player.isOnline()) GuiSound.DENY.play(player);
                    return;
                }
                if (catalog.find(definition.type(), definition.id()).orElse(null) != definition) {
                    closeLoadingMenu(player, menu);
                    if (player.isOnline()) GuiSound.DENY.play(player);
                    message(player, "challenge_definition_changed");
                    return;
                }
                admission.confirmed(player, definition, group);
                // 受付拒否やパーティー全員の確認待ちで会場生成が始まらなかった場合はロード画面を閉じる。
                if (runs.find(player).isEmpty()) {
                    closeLoadingMenu(player, menu);
                }
            });
        });
        menu.button(14, InventoryMenusPaperArt.icon("cancel", ItemStack.of(Material.RED_CONCRETE).withCustomName(
                Component.text(message((CommandSender) player, "challenge_entry_close")))), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }

    private void showPreparingMenu(Player player, ActionMenu menu, Definition definition) {
        var loading = new ActionMenu(menu.getInventoryType(), menu.getTitle());
        fillChallengePanel(loading);
        String titleKey = definition.type() == ChallengeType.DUNGEON
                ? "challenge_preparing_dungeon" : "challenge_preparing_boss";
        loading.setItemStack(4, menu.getItemStack(4));
        loading.setItemStack(13, InventoryMenusPaperArt.icon("processing", ActionMenu.control(
                ItemStack.of(Material.CLOCK)
                        .withCustomName(legacyChallengeMessage(player, titleKey))
                        .withLore(List.of(legacyChallengeMessage(player, "challenge_preparing_wait"))))));
        menu.setTag(LOADING_MENU, Boolean.TRUE);
        menu.refreshFrom(loading);
        BedrockInventoryBridge.refresh(player, menu);
    }

    private static void closeLoadingMenu(Player player, ActionMenu target) {
        if (player == null || !player.isOnline()) return;
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu open
                && (target == null ? open.hasTag(LOADING_MENU) : open == target)) {
            player.closeInventory();
        }
    }

    private boolean admissible(Player player, Definition definition) {
        if (!isCurrent(player) || player.isDead() || player.getGameMode() == GameMode.SPECTATOR) {
            message(player, "challenge_gameplay_required");
            return false;
        }
        if (!available(player, definition)) {
            message(player, "challenge_conflict");
            return false;
        }
        if (!inEntrance(player, definition)) {
            message(player, "challenge_entry_required");
            return false;
        }
        return true;
    }

    @Override public boolean available(Player player, Definition definition) {
        if (!isCurrent(player) || player.isDead() || traveling.contains(player)
                || runs.find(player).isPresent() || player.getGameMode() == GameMode.SPECTATOR) return false;
        var party = parties.membership(player.getUuid());
        return party == null || !runParties.containsValue(party.id());
    }

    @Override public Object revision() { return catalog; }

    @Override public PartySnapshot party(Player player) {
        var membership = parties.membership(player.getUuid());
        if (membership == null) return new PartySnapshot(null, player.getUuid(), List.of(player));
        var manager = MinecraftServer.getConnectionManager();
        var online = membership.members().stream().map(manager::getOnlinePlayerByUuid)
                .filter(java.util.Objects::nonNull).toList();
        return online.size() == membership.members().size()
                ? new PartySnapshot(membership.id(), membership.leader(), online) : null;
    }

    @Override public void start(Definition definition, List<Player> players, Player initiator) {
        var current = catalog;
        if (current.find(definition.type(), definition.id()).orElse(null) != definition) {
            message(initiator, "challenge_definition_changed");
            return;
        }
        UUID id = UUID.randomUUID();
        for (Player member : players) {
            if (account(member) == null) {
                message(initiator, "challenge_admission_changed");
                return;
            }
        }
        runMasters.put(id, current);
        var membership = parties.membership(initiator.getUuid());
        if (membership != null) runParties.put(id, membership.id());
        players.forEach(member -> {
            UUID selected = account(member);
            if (selected != null) enrolledAccounts.put(member, selected);
        });
        sessions.activity.admitted(id, definition.type(), players);
        runs.start(definition, id, players, initiator,
                (mob, level) -> DungeonMobProfile.resolve(current.mob(mob).orElseThrow(), level)).whenComplete((run, failure) -> {
            if (failure == null) return;
            Throwable cause = failure instanceof java.util.concurrent.CompletionException wrapped && wrapped.getCause() != null
                    ? wrapped.getCause() : failure;
            if (!(cause instanceof ChallengeRuns.CapacityReached)) {
                ServerExceptions.report("ChallengeActions#start", cause);
            }
            sessions.activity.closed(id);
            runMasters.remove(id);
            runParties.remove(id);
            players.forEach(member -> {
                enrolledAccounts.remove(member);
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    closeLoadingMenu(member, null);
                    if (member.isOnline()) GuiSound.DENY.play(member);
                });
                message(member, cause instanceof ChallengeRuns.CapacityReached
                        ? "challenge_server_capacity_full" : "challenge_start_failed");
            });
        });
    }

    private boolean confirmChallengeDeath(Run run,Player player,CombatMob cause,boolean recordDamageToTelemetry,Runnable accepted) {
        float healthBefore=player.getHealth();
        boolean wasSpectator=player.getGameMode()==GameMode.SPECTATOR;
        if (!runs.death(player)) return false;
        accepted.run();
        // The challenge death pathway owns revive state, history and notice even without a native PlayerDeathEvent.
        CombatMob.forgetAttackerEverywhere(player.getUuid());
        if (!wasSpectator && run.definition().type()==ChallengeType.BOSS)
            sessions.activity.bossDeath(run,player);
        if (!wasSpectator && (player.getGameMode()==GameMode.SPECTATOR || run.state()!=State.RUNNING)) {
            var localTelemetry = this.telemetry;
            if (localTelemetry != null) {
                if (recordDamageToTelemetry) {
                    localTelemetry.recordPlayerDamageTaken(player, cause, healthBefore, true);
                } else {
                    localTelemetry.recordPlayerDeathInCombat(player, cause);
                }
                localTelemetry.recordPlayerDeath(player,
                        cause == null ? null : cause.mobId(),
                        cause == null ? null : cause.historyName(),
                        cause == null ? 0 : cause.mobLevel(),
                        true, run.definition().id());
            }
            if (cause!=null) {
                PlayerActivityEvents.mobHit(player,cause.mobId(),cause.historyName(),healthBefore,true);
            }
        }
        if (skillRevivePending(player) && runs.claimSkillReviveNotice(player)) {
            try { skillReviveNotice.accept(player); }
            catch (RuntimeException failure) { LOG.log(System.Logger.Level.WARNING,"挑戦中の死亡を復活陣へ通知できません",failure); }
        }
        return true;
    }

    @Override public CompletableFuture<? extends Entity> spawn(Instance instance, String mobId, int level, Pos point) {
        Run run = runs.active().stream().filter(candidate -> candidate.instance() == instance).findFirst().orElse(null);
        if (run == null) return CompletableFuture.failedFuture(new IllegalStateException("挑戦が終了しました"));
        var snapshot = runMasters.getOrDefault(run.id(), catalog);
        var master = snapshot.mob(mobId).orElse(null);
        if (master == null) return CompletableFuture.failedFuture(new IllegalArgumentException("挑戦Mobがありません　" + mobId));
        var mod = run.inDungeonBossRoom(point) ? runs.bossModifiers(run) : DungeonBossBlessing.Modifiers.IDENTITY;
        var mob = CombatMob.challenge(master, level, point,
                player -> player.getGameMode() != GameMode.SPECTATOR && isCurrent(player)
                        && player.getInstance() == instance && run.members().contains(player),
                this::defense, null, mod.hpScale(), mod.attackScale(), mod.defenseScale(),
                mod.speedScale(), mod.attackIntervalScale(), 0, 0);
        if (run.definition().type() == ChallengeType.BOSS) {
            mob.eventNode().addListener(EntityDamageEvent.class, event -> sessions.activity.bossDamage(run, mob, event));
        }
        return mob.setInstance(instance, point).thenApply(ignored -> mob);
    }

    @Override public void rejoined(Run run, Player player) {
        var account = account(player);
        if (account != null) enrolledAccounts.put(player, account);
    }

    @Override public void entering(Run run, Player player) {
        closeLoadingMenu(player, null);
    }

    @Override public void countdown(Run run, Player player, int seconds) {
        closeLoadingMenu(player, null);
        var style = countdownStyle(player);
        try {
            TitleYield.before(player, COUNTDOWN_TITLE_TICKS);
            if (!showChallengePanel(run, player, seconds)) {
                var definition = run.definition();
                player.showTitle(ChallengeCountdownView.title(definition.name(), definition.type() == ChallengeType.BOSS,
                        seconds, style));
            }
        } finally {
            ChallengeCountdownView.playSound(player, seconds, style != ChallengeCountdownView.Style.FALLBACK);
        }
    }

    /** ダンジョンとボスでは、パネルの字形を持つ Java 版の参加者に生成・討伐前の演出を送る。 */
    private boolean showChallengePanel(Run run, Player player, int seconds) {
        var definition = run.definition();
        var type = definition.type();
        if (type != ChallengeType.DUNGEON && type != ChallengeType.BOSS) return false;
        if (sessions.get(player) == null || BedrockInventoryBridge.isBedrock(player)
                || !challengePanelPack.test(player)) return false;
        var glyphs = PanelGlyphs.challenge();
        if (glyphs == null) return false;
        var messages = api.messages();
        return panels.play(run, player, sessions.language(player), seconds, language -> {
            if (type == ChallengeType.BOSS)
                return BossPanel.create(glyphs, ChallengePanelLabels.boss(messages, language, definition))::frame;
            var layout = runs.plannedLayout(run);
            return layout == null ? null
                    : DungeonPanel.create(glyphs, layout, ChallengePanelLabels.dungeon(messages, language, definition))::frame;
        });
    }

    @Override public void roomEntryProtected(Run run, Player player, int ticks) {
        entryGlow.show(player, ticks);
    }

    private ChallengeCountdownView.Style countdownStyle(Player player) {
        if (sessions.get(player) == null) return ChallengeCountdownView.Style.FALLBACK;
        if (BedrockInventoryBridge.isBedrock(player))
            return challengeCountdownBedrockPack.test(player) ? ChallengeCountdownView.Style.BEDROCK
                    : ChallengeCountdownView.Style.FALLBACK;
        return challengeCountdownPack && ServerResourcePack.isApplied(player) ? ChallengeCountdownView.Style.JAVA
                : ChallengeCountdownView.Style.FALLBACK;
    }

    @Override public void started(Run run) {
        sessions.activity.started(run);
        var localTelemetry = this.telemetry;
        if (localTelemetry != null) localTelemetry.recordChallengeStarted(run);
        if (run.definition().type() == ChallengeType.DUNGEON) refreshDungeonGuides(run);
        showChallengeCancelMarker(run);
    }

    private void showDungeonReturnEffects() {
        for (var run : runs.active()) {
            if (run.definition().type() == ChallengeType.DUNGEON && DungeonReturnEffects.isVisible(run.state())) {
                DungeonReturnEffects.show(run.instance(), run.returnPosition());
            }
        }
    }

    private void refreshDungeonGuides(Run run) {
        if (run.instance() == null) return;
        String language = sessions.language(run.leader());
        roomGuides.refresh(run.id(), run.instance(), runs.roomGuides(run), api.messages(), language);
        roomGuides.refreshGates(run.id(), run.instance(), runs.gateGuides(run), api.messages(), language);
        roomGuides.refreshAltars(run.id(), run.instance(), runs.altarGuides(run), api.messages(), language);
        invalidateDungeonHud(run);
    }

    private void invalidateDungeonHud(Run run) {
        for (var member : run.members()) {
            if (member.isOnline() && member.getInstance() == run.instance()) {
                CombatDisplay.invalidateHud(member);
            }
        }
    }

    private void showChallengeCancelMarker(Run run) {
        var instance = run.instance();
        var center = cancelCenter(run);
        if (instance == null || center == null) return;
        boolean boss = run.definition().type() == ChallengeType.BOSS;
        ChallengeCancelMarker.bestEffort(() -> instance.loadChunk(center).whenComplete((chunk, failure) ->
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!ChallengeCancelMarker.canAttach(instance, run.instance(), run.state())
                            || cancelMarkers.containsKey(run.id())) return;
                    ChallengeCancelMarker.bestEffort(() -> {
                        if (failure != null) throw new IllegalStateException("中止装置の地形を読めません", failure);
                        var text = cancelMarkerText(run, run.state() == State.RESULT);
                        var marker = boss ? ChallengeCancelMarker.show(instance, center, text)
                                : ChallengeCancelMarker.showHint(instance, center, text);
                        if (marker != null) cancelMarkers.put(run.id(), marker);
                    });
                })));
    }

    private Component cancelMarkerText(Run run, boolean result) {
        return challengeControlHint(run.definition().type() == ChallengeType.BOSS, result,
                key -> legacyChallengeMessage(run.leader(), key));
    }

    public static Component challengeControlHint(boolean boss, boolean result,
                                          java.util.function.Function<String, Component> message) {
        if (boss) return message.apply(result ? "P_7721" : "P_7720");
        return Component.empty().append(message.apply("P_7034")).append(Component.newline())
                .append(message.apply(result ? "P_7728" : "P_7036"));
    }

    @Override public void resolved(Run run, Outcome outcome, List<Player> eligible) {
        var localTelemetry = this.telemetry;
        if (localTelemetry != null) {
            var movement = sessions.activity.dungeonMovementSnapshot(run.id());
            localTelemetry.recordChallengeResolved(run, outcome, eligible,
                    runs.telemetrySummary(run),
                    movement.distances(),
                    movement.samples());
        }
        if (outcome == Outcome.VICTORY) {
            var marker = cancelMarkers.get(run.id());
            if (marker != null) ChallengeCancelMarker.bestEffort(
                    () -> marker.showResult(cancelMarkerText(run, true)));
            var result = run.victorySummary();
            if (result != null) {
                for (var player : eligible) {
                    if (player.getInstance() != run.instance()) continue;
                    try {
                        var language = sessions.language(player);
                        boolean boss = run.definition().type() == ChallengeType.BOSS;
                        String name = run.definition().name();
                        ChallengeVictoryNotice.chatLines(api.messages(), language, boss, name, result)
                                .forEach(player::sendMessage);
                    } catch (RuntimeException rendering) {
                        LOG.log(System.Logger.Level.WARNING, "勝利時の戦績を表示できません　" + run.id(), rendering);
                    }
                }
            }
            if (run.definition().type() == ChallengeType.DUNGEON) {
                try {
                    clearPortals.show(run.id(), run.instance(), run.clearReturnPortalPosition(), run.members());
                } catch (RuntimeException portalFailure) {
                    LOG.log(System.Logger.Level.WARNING, "ダンジョン帰還ポータルを生成できません　" + run.id(), portalFailure);
                }
                for (var player : eligible) {
                    if (!player.isOnline() || player.getInstance() != run.instance()) continue;
                    try {
                        playDungeonClear(player, dungeonClearJavaPack, dungeonClearBedrockPack);
                    } catch (RuntimeException failed) {
                        LOG.log(System.Logger.Level.WARNING, "ダンジョンクリア音を送信できません　" + run.id(), failed);
                    }
                }
            }
            sessions.activity.cleared(run);
            rewards.cleared(run, eligible, runMasters.getOrDefault(run.id(), catalog), boosts.rates().drop());
            if (result != null) for (var player : eligible) {
                if (player.getInstance() != run.instance()) continue;
                var owner = account(player);
                if (owner == null) continue;
                try {
                    var language = sessions.language(player);
                    boolean boss = run.definition().type() == ChallengeType.BOSS;
                    var rewardLines = rewards.resultRewardLines(run, player);
                    int initial = run.victoryReturnSeconds();
                    victoryDisplays.show(run.id(), run.instance(), run.victoryNoticePosition(), player, initial,
                            () -> owner.equals(account(player)) && run.containsMember(player),
                            combatRewardPlaquePack.test(player),
                            boss ? CombatRewardPlaque.Tier.BOSS : CombatRewardPlaque.Tier.DUNGEON_BOSS,
                            ChallengeVictoryNotice.plaqueBook(api.messages(), language, boss,
                                    run.definition().name(), result, initial, rewardLines, List.of()));
                } catch (RuntimeException rendering) {
                    LOG.log(System.Logger.Level.WARNING, "個人リザルトを表示できません　" + run.id(), rendering);
                }
            }
            if (run.definition().type() == ChallengeType.DUNGEON)
                eligible.forEach(player -> {
                    progress.recordDungeonClear(player, run.id(), run.definition().id());
                    UUID owner = account(player);
                    if (owner != null) cartograph.recordDungeonClear(player.getUuid(), owner, run.definition().id());
                    guide.record(player, "DUNGEON_CLEARED", run.definition().id());
                });
        }
        else {
            String key = switch (outcome) {
                case TIMEOUT -> "challenge_result_timeout";
                case DEFEAT -> "challenge_result_defeat";
                case FAILED -> "challenge_start_failed";
                default -> "challenge_result_stopped";
            };
            run.members().forEach(player -> message(player, key));
        }
    }

    /** ダンジョンクリア時にバニラ音源の組み合わせを再生する（javaPack/bedrockPack は互換維持用で現在は未使用）。 */
    public static void playDungeonClear(Player player, Predicate<Player> javaPack, Predicate<Player> bedrockPack) {
        var world = player.getInstance();
        if (!player.isOnline() || world == null) return;
        // 進捗達成ファンファーレとビーコン起動を土台に、D 基音の五度・オクターブの鐘とアメジストで余韻を足す。
        playClearSound(player, "ui.toast.challenge_complete", .72f, 1f);
        playClearSound(player, "block.beacon.activate", .34f, 1.12f);
        scheduleClearSound(player, world, 10, "block.note_block.bell", .36f, 1.189f);
        scheduleClearSound(player, world, 16, "block.note_block.bell", .40f, 1.587f);
        scheduleClearSound(player, world, 16, "block.amethyst_block.chime", .32f, 1f);
    }

    private static void scheduleClearSound(Player player, net.minestom.server.instance.Instance world,
                                           int delayTicks, String name, float volume, float pitch) {
        player.scheduler().scheduleTask(() -> {
            if (player.isOnline() && !player.isRemoved() && !player.isDead() && player.getInstance() == world) {
                playClearSound(player, name, volume, pitch);
            }
        }, net.minestom.server.timer.TaskSchedule.tick(delayTicks), net.minestom.server.timer.TaskSchedule.stop());
    }

    private static void playClearSound(Player player, String name, float volume, float pitch) {
        player.playSound(net.kyori.adventure.sound.Sound.sound(
                net.kyori.adventure.key.Key.key("minecraft:" + name),
                net.kyori.adventure.sound.Sound.Source.PLAYER, volume, pitch),
                net.kyori.adventure.sound.Sound.Emitter.self());
    }

    @Override public void resultCountdown(Run run, int seconds) {
        try {
            victoryDisplays.tick(run.id(), seconds);
        } catch (RuntimeException presentation) {
            LOG.log(System.Logger.Level.WARNING, "帰還の残り時間を更新できません　" + run.id(), presentation);
        }
    }

    @Override public String resultMemberName(Player player) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        return character == null || !player.getUuid().equals(character.playerId())
                ? player.getUsername() : character.name() + "#" + character.slotIndex();
    }

    @Override public void entryExcluded(Run run, Player player) {
        enrolledAccounts.remove(player);
        closeLoadingMenu(player, null);
    }

    @Override public void revivalStarted(Run run, Player player, Pos position, int seconds, int totalSeconds) {
        FieldRewardDisplay.clear(player);
        ItemDropAnimation.clear(player);
        victoryDisplays.clear(player);
        String language = sessions.language(player);
        var session = sessions.gameplay(player);
        var character = session == null ? null : session.character;
        String name = character == null || character.name() == null || character.name().isBlank()
                ? player.getUsername() : character.name();
        clearDeathMarker(player.getUuid());
        var world = run.instance();
        if (world != null && position != null) {
            var marker = FieldDeathMarker.show(player, world, position,
                    api.messages().component(language, "P_5082", Component.text(name)));
            if (marker != null) {
                var previous = deathMarkers.put(player.getUuid(), marker);
                if (previous != null) previous.close();
            }
        }
        PlayerDeathPresentation.begin(player, api.messages(), language, seconds, totalSeconds, world, position);
        DeathSpectate.begin(player, world, position, api.messages(), language, this::partySpectateCandidates);
    }

    @Override public void revivalTick(Run run, Player player, int remainingSeconds, int totalSeconds) {
        if (!DeathSpectate.active(player)) {
            Pos anchor = runs.revivalPosition(player);
            if (anchor != null && run.instance() != null) {
                DeathSpectate.begin(player, run.instance(), anchor, api.messages(), sessions.language(player),
                        this::partySpectateCandidates);
            }
        }
        PlayerDeathPresentation.updateCountdown(player, api.messages(), sessions.language(player),
                remainingSeconds, totalSeconds);
    }

    @Override public void revivalEnded(Run run, Player player, boolean revived) {
        clearDeathMarker(player.getUuid());
        DeathSpectate.end(player);
        PlayerDeathPresentation.clear(player, true, revived);
        if (revived && player.isOnline()) {
            try {
                revivalRefill.accept(player);
            } catch (RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING, "挑戦復帰後のリソース回復に失敗しました", failure);
            }
        }
    }

    private List<Player> partySpectateCandidates(Player player) {
        return runs.find(player).map(Run::members).orElse(List.of());
    }

    private void clearDeathMarker(UUID playerId) {
        var marker = deathMarkers.remove(playerId);
        if (marker != null) marker.close();
    }

    @Override public void closed(Run run) {
        clearPortals.closeRun(run.id());
        victoryDisplays.clearRun(run.id());
        var marker = cancelMarkers.remove(run.id());
        if (marker != null) ChallengeCancelMarker.bestEffort(marker::close);
        sessions.activity.closed(run.id());
        var localTelemetry = this.telemetry;
        if (localTelemetry != null) localTelemetry.recordChallengeClosed(run.id());
        rewards.close(run);
        cartograph.closed(run);
        roomGuides.close(run.id());
        runMasters.remove(run.id());
        runParties.remove(run.id());
        panels.closed(run);
        run.members().forEach(member -> {
            clearDeathMarker(member.getUuid());
            entryGlow.clear(member);
            restCooldowns.remove(member.getUuid());
            chestCooldowns.remove(member.getUuid());
            activeBlessingRooms.remove(member.getUuid());
            var blessingMenu = activeBlessingMenus.remove(member.getUuid());
            if (blessingMenu != null && member.getOpenInventory() instanceof ActionMenu open
                    && BedrockInventoryBridge.logical(open) == blessingMenu) {
                member.closeInventory();
            }
        });
        run.members().forEach(enrolledAccounts::remove);
    }

    private void handleGateInteract(Player player, Run run, DungeonRooms rooms, int connection) {
        var result = runs.tryUnlockGate(player, connection);
        String language = sessions.language(player);
        switch (result) {
            case UNLOCKED -> {
                var edge = rooms.layout.connections().get(connection);
                var role = rooms.layout.rooms().get(edge.toRoomId()).role();
                String key = role == DungeonLayout.RoomRole.TREASURE
                        ? "challenge_dungeon_gate_unlocked_treasure" : "challenge_dungeon_gate_unlocked_elite";
                for (var member : run.members()) {
                    if (member.isOnline() && member.getInstance() == run.instance()) {
                        api.messages().sendSystem(member, sessions.language(member), key, Component.text(player.getUsername()));
                    }
                }
                refreshDungeonGuides(run);
            }
            case NO_KEY -> {
                var edge = rooms.layout.connections().get(connection);
                var role = rooms.layout.rooms().get(edge.toRoomId()).role();
                String key = role == DungeonLayout.RoomRole.TREASURE
                        ? "challenge_dungeon_gate_need_treasure_key" : "challenge_dungeon_gate_need_elite_key";
                api.messages().sendSystem(player, language, key);
                GuiSound.DENY.play(player);
            }
            case PARENT_LOCKED -> {
                api.messages().sendSystem(player, language, "challenge_dungeon_gate_parent_locked");
                GuiSound.DENY.play(player);
            }
            case BUSY -> GuiSound.DENY.play(player);
            case NOT_LOCKED, INVALID -> {}
        }
    }

    private void handleRestInteract(Player player, Run run, int roomId, Point pos) {
        long now = player.getAliveTicks();
        Long last = restCooldowns.get(player.getUuid());
        if (last != null && now - last < 10L) {
            return;
        }
        restCooldowns.put(player.getUuid(), now);
        restRecover.accept(player);
        var instance = run.instance();
        if (instance != null) {
            Pos p = new Pos(pos.x() + 0.5, pos.y() + 1.1, pos.z() + 0.5);
            var pkt = new ParticlePacket(Particle.HEART, p, new Vec(0.45, 0.35, 0.45), 0.02f, 8);
            for (var viewer : instance.getPlayers()) {
                if (viewer.getPosition().distanceSquared(p) <= 32 * 32) viewer.sendPacket(pkt);
            }
        }
        String language = sessions.language(player);
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW,
                api.messages().component(language, "challenge_dungeon_rest_dialog_title"));
        fillChallengePanel(menu);
        var yes = ItemStack.of(Material.LIME_CONCRETE)
                .withCustomName(api.messages().component(language, "challenge_dungeon_rest_respawn_yes"))
                .withLore(List.of(api.messages().component(language, "challenge_dungeon_rest_respawn_yes_lore")));
        var no = ItemStack.of(Material.RED_CONCRETE)
                .withCustomName(api.messages().component(language, "challenge_dungeon_rest_respawn_no"))
                .withLore(List.of(api.messages().component(language, "challenge_dungeon_rest_respawn_no_lore")));
        menu.button(11, yes, () -> {
            if (runs.setRespawnRoom(player, roomId)) {
                GuiSound.SUCCESS.play(player);
                api.messages().sendSystem(player, language, "challenge_dungeon_rest_respawn_updated");
            }
            player.closeInventory();
        });
        menu.button(15, no, () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }

    private void handleTreasureInteract(Player player, Run run, int roomId, Point pos) {
        if (!acquireChestCooldown(player)) return;
        boolean firstOpen = runs.claimTreasure(player, roomId);
        var instance = run.instance();
        if (firstOpen && instance != null) {
            Pos center = new Pos(pos.blockX() + 0.5, pos.blockY() + 0.8, pos.blockZ() + 0.5);
            var openSound = Sound.sound(SoundEvent.BLOCK_CHEST_OPEN, Sound.Source.BLOCK, 0.9f, 1.0f);
            var pkt = new ParticlePacket(Particle.TOTEM_OF_UNDYING, center, new Vec(0.4, 0.4, 0.4), 0.1f, 20);
            var action = new BlockActionPacket(new Pos(pos.blockX(), pos.blockY(), pos.blockZ()), (byte) 1, (byte) 1, Block.CHEST);
            for (var viewer : instance.getPlayers()) {
                if (viewer.getPosition().distanceSquared(center) <= 32 * 32) {
                    viewer.playSound(openSound, center);
                    viewer.sendPacket(pkt);
                    viewer.sendPacket(action);
                }
            }
        }
        var currentCatalog = runMasters.getOrDefault(run.id(), catalog);
        if (!rewards.openTreasure(run, player, roomId, currentCatalog, boosts.rates().drop())) {
            api.messages().sendSystem(player, sessions.language(player), "challenge_dungeon_treasure_empty");
            GuiSound.DENY.play(player);
        }
    }

    @Override public void keyDropped(Run run, Player killer, ChallengeRuns.DungeonKeyKind kind, Pos position) {
        var instance = run.instance();
        if (instance == null || position == null) return;
        Material keyMat = kind == ChallengeRuns.DungeonKeyKind.TREASURE
                ? Objects.requireNonNullElse(Material.fromKey("minecraft:trial_key"), Material.GOLD_INGOT)
                : Objects.requireNonNullElse(Material.fromKey("minecraft:ominous_trial_key"), Material.NETHER_STAR);
        var particle = kind == ChallengeRuns.DungeonKeyKind.TREASURE ? Particle.HAPPY_VILLAGER : Particle.SOUL_FIRE_FLAME;
        var sound = Sound.sound(SoundEvent.BLOCK_AMETHYST_BLOCK_CHIME, Sound.Source.AMBIENT, 1.0f,
                kind == ChallengeRuns.DungeonKeyKind.TREASURE ? 1.25f : 0.9f);
        String msgKey = kind == ChallengeRuns.DungeonKeyKind.TREASURE
                ? "challenge_dungeon_key_dropped_treasure" : "challenge_dungeon_key_dropped_elite";
        for (var member : run.members()) {
            if (member.isOnline() && member.getInstance() == instance) {
                member.playSound(sound, position);
                api.messages().sendSystem(member, sessions.language(member), msgKey);
            }
        }
        refreshDungeonGuides(run);
        // 鍵獲得アニメーション（浮上・回転しながらパーティクルを散らして消滅）
        Entity display = new Entity(EntityType.ITEM_DISPLAY);
        display.setNoGravity(true);
        display.setHasPhysics(false);
        display.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(ItemStack.of(keyMat));
            meta.setScale(new Vec(0.85, 0.85, 0.85));
            meta.setTransformationInterpolationDuration(2);
        });
        Pos startPos = position.add(0, 0.8, 0);
        display.setInstance(instance, startPos).thenAccept(ignored -> {
            int[] tick = {0};
            MinecraftServer.getSchedulerManager().submitTask(() -> {
                if (display.isRemoved() || display.getInstance() != instance || tick[0] >= 24) {
                    if (!display.isRemoved()) display.remove();
                    return TaskSchedule.stop();
                }
                int t = tick[0]++;
                Pos next = startPos.add(0, t * 0.06, 0).withYaw((t * 18f) % 360f);
                display.teleport(next);
                var burst = new ParticlePacket(particle, next, new Vec(0.22, 0.22, 0.22), 0.03f, 4);
                var spark = new ParticlePacket(Particle.END_ROD, next, new Vec(0.15, 0.15, 0.15), 0.02f, 2);
                for (var viewer : instance.getPlayers()) {
                    if (viewer.getPosition().distanceSquared(next) <= 48 * 48) {
                        viewer.sendPacket(burst);
                        if (t % 2 == 0) viewer.sendPacket(spark);
                    }
                }
                return TaskSchedule.tick(1);
            });
        });
    }

    @Override public void eliteCleared(Run run, int roomId) {
        for (var member : run.members()) {
            if (member.isOnline() && member.getInstance() == run.instance()) {
                api.messages().sendSystem(member, sessions.language(member),
                        "challenge_dungeon_altar_spawned", Component.text(roomId + 1));
            }
        }
        refreshDungeonGuides(run);
    }

    private void handleAltarInteract(Player player, Run run, int roomId) {
        var view = runs.blessingAltarView(run, roomId);
        if (view == null) return;
        String language = sessions.language(player);
        if (view.resolved() != null) {
            api.messages().sendSystem(player, language, "challenge_dungeon_altar_already_resolved",
                    Component.text(view.resolved().name()), Component.text(view.resolved().description()));
            GuiSound.DENY.play(player);
            return;
        }
        openBlessingAltarMenu(player, run, roomId, view, GuiSound.OPEN);
    }

    private void openBlessingAltarMenu(Player player, Run run, int roomId,
                                       ChallengeRuns.BlessingAltarView view, GuiSound sound) {
        String language = sessions.language(player);
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW,
                api.messages().component(language, "challenge_dungeon_blessing_title"));
        fillChallengePanel(menu);
        int[] slots = {11, 13, 15};
        String myVote = view.votes().get(player.getUuid());
        for (int i = 0; i < view.choices().size() && i < slots.length; i++) {
            var blessing = view.choices().get(i);
            int votes = view.voteCount(blessing.id());
            boolean mine = blessing.id().equals(myVote);
            var lore = new ArrayList<Component>();
            lore.add(Component.text(blessing.description(), NamedTextColor.YELLOW));
            lore.add(api.messages().component(language, "challenge_dungeon_blessing_votes",
                    Component.text(votes), Component.text(view.eligibleVoters())));
            lore.add(api.messages().component(language, mine
                    ? "challenge_dungeon_blessing_voted_mine" : "challenge_dungeon_blessing_vote_click"));
            var icon = ItemStack.of(blessing.icon())
                    .withCustomName(Component.text(blessing.name(), mine ? NamedTextColor.GREEN : NamedTextColor.GOLD))
                    .withLore(lore);
            menu.button(slots[i], icon, () -> handleBlessingVote(player, run, roomId, blessing));
        }
        if (runs.canForceConfirmBlessing(run, player) && !view.votes().isEmpty()) {
            var confirm = ItemStack.of(Material.EMERALD_BLOCK)
                    .withCustomName(api.messages().component(language, "challenge_dungeon_blessing_force_confirm"))
                    .withLore(List.of(api.messages().component(language, "challenge_dungeon_blessing_force_confirm_lore")));
            menu.button(22, confirm, () -> {
                var outcome = runs.forceFinalizeBlessing(player, roomId);
                if (outcome.accepted() && outcome.resolved() != null) {
                    announceBlessingResolved(run, roomId, outcome.resolved(), outcome.bossUnlocked());
                }
            });
        }
        activeBlessingMenus.put(player.getUuid(), menu);
        activeBlessingRooms.put(player.getUuid(), roomId);
        if (BedrockInventoryBridge.open(player, menu) != null && sound != null) sound.play(player);
    }

    @Override public void blessingResolved(Run run, int roomId, DungeonBossBlessing chosen, boolean bossUnlocked) {
        announceBlessingResolved(run, roomId, chosen, bossUnlocked);
    }

    @Override public void memberDeparted(Run run, Player player) {
        UUID departedId = player.getUuid();
        restCooldowns.remove(departedId);
        chestCooldowns.remove(departedId);
        activeBlessingRooms.remove(departedId);
        activeBlessingMenus.remove(departedId);
        // 残存メンバーが開いている祭壇投票GUIの分母・リーダー確定ボタンを最新化する
        for (var member : run.members()) {
            if (!member.isOnline() || member.getInstance() != run.instance()) continue;
            Integer openRoom = activeBlessingRooms.get(member.getUuid());
            var opened = activeBlessingMenus.get(member.getUuid());
            if (openRoom != null && opened != null
                    && member.getOpenInventory() instanceof ActionMenu cur
                    && BedrockInventoryBridge.logical(cur) == opened) {
                var view = runs.blessingAltarView(run, openRoom);
                if (view != null && view.resolved() == null) {
                    openBlessingAltarMenu(member, run, openRoom, view, null);
                }
            }
        }
        refreshDungeonGuides(run);
    }

    private void handleBlessingVote(Player voter, Run run, int roomId, DungeonBossBlessing blessing) {
        var outcome = runs.voteBlessing(voter, roomId, blessing.id());
        if (!outcome.accepted()) return;
        if (outcome.resolved() != null) {
            announceBlessingResolved(run, roomId, outcome.resolved(), outcome.bossUnlocked());
            return;
        }
        GuiSound.SELECT.play(voter);
        var updated = runs.blessingAltarView(run, roomId);
        if (updated == null) return;
        for (var member : run.members()) {
            if (!member.isOnline() || member.getInstance() != run.instance()) continue;
            api.messages().sendSystem(member, sessions.language(member), "challenge_dungeon_blessing_voted_notice",
                    Component.text(voter.getUsername()), Component.text(blessing.name()),
                    Component.text(updated.votes().size()), Component.text(updated.eligibleVoters()));
            Integer openRoom = activeBlessingRooms.get(member.getUuid());
            var opened = activeBlessingMenus.get(member.getUuid());
            if (openRoom != null && openRoom == roomId && opened != null
                    && member.getOpenInventory() instanceof ActionMenu cur
                    && BedrockInventoryBridge.logical(cur) == opened) {
                openBlessingAltarMenu(member, run, roomId, updated, null);
            }
        }
        refreshDungeonGuides(run);
    }

    private void announceBlessingResolved(Run run, int roomId, DungeonBossBlessing chosen, boolean bossUnlocked) {
        for (var target : run.members()) {
            Integer openRoom = activeBlessingRooms.get(target.getUuid());
            if (openRoom != null && openRoom == roomId) {
                activeBlessingRooms.remove(target.getUuid());
                var opened = activeBlessingMenus.remove(target.getUuid());
                if (opened != null && target.getOpenInventory() instanceof ActionMenu cur
                        && BedrockInventoryBridge.logical(cur) == opened) {
                    target.closeInventory();
                }
            }
            if (target.isOnline() && target.getInstance() == run.instance()) {
                GuiSound.SUCCESS.play(target);
                api.messages().sendSystem(target, sessions.language(target),
                        "challenge_dungeon_blessing_resolved",
                        Component.text(chosen.name()),
                        Component.text(chosen.description()));
                if (bossUnlocked) {
                    api.messages().sendSystem(target, sessions.language(target), "challenge_dungeon_boss_unlocked");
                }
            }
        }
        refreshDungeonGuides(run);
    }

    @Override public List<ChallengeCommands.Active> activeChallenges() {
        return runs.active().stream()
                .filter(run -> run.state() != State.CLOSING && run.state() != State.CLOSED)
                .map(run -> new ChallengeCommands.Active(kind(run.definition()), run.id(),
                        plain(run.definition().name()) + "　" + run.leader().getUsername() + "　"
                                + run.members().size() + "人　" + run.id())).toList();
    }

    @Override public boolean stopBoss(String selector) {
        var matches = runs.active().stream().filter(run -> run.definition().type() == ChallengeType.BOSS)
                .filter(run -> run.id().toString().startsWith(selector.toLowerCase(Locale.ROOT))
                        || run.leader().getUuid().toString().equalsIgnoreCase(selector)
                        || ("solo:" + run.leader().getUuid()).equalsIgnoreCase(selector)
                        || matchesParty(run, selector)).toList();
        if (matches.size() != 1) return false;
        runs.stop(matches.getFirst());
        return true;
    }

    private boolean matchesParty(Run run, String selector) {
        UUID party = runParties.get(run.id());
        return party != null && (party.toString().equalsIgnoreCase(selector) || ("party:" + party).equalsIgnoreCase(selector));
    }

    public static boolean isDropShortcut(ClientPlayerActionPacket.Status status) {
        return status == ClientPlayerActionPacket.Status.DROP_ITEM
                || status == ClientPlayerActionPacket.Status.DROP_ITEM_STACK;
    }

    public static boolean canOpenCancel(State state, Instance playerInstance, Instance runInstance, Pos player, Pos center) {
        return (state == State.RUNNING || state == State.RESULT)
                && playerInstance != null && playerInstance == runInstance && center != null
                && center.distanceSquared(player) <= 3.5 * 3.5;
    }

    private static Pos cancelCenter(Run run) {
        var type = run.definition().type();
        if (type == ChallengeType.BOSS) return run.definition().bossSpawn();
        if (type != ChallengeType.DUNGEON) return null;
        var gate = run.returnPosition();
        return gate == null ? null : gate.add(.5, 0, 0);
    }

    private boolean canOpenCancel(Player player, Run run) {
        return isCurrent(player) && !player.isDead()
                && canOpenCancel(run.state(), player.getInstance(), run.instance(), player.getPosition(), cancelCenter(run));
    }

    private boolean openCancelFromDrop(Player player) {
        Run run = runs.find(player).orElse(null);
        if (run == null || !canOpenCancel(player, run)) return false;
        boolean boss = run.definition().type() == ChallengeType.BOSS;
        if (run.leader() != player) {
            sendChallengeSystem(player, boss ? "P_6526" : "P_7028");
            GuiSound.DENY.play(player);
            return true;
        }
        UUID account = account(player);
        boolean ending = run.state() == State.RESULT;
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW,
                legacyChallengeMessage(player, boss ? "P_7726" : "P_7037"));
        fillChallengePanel(menu);
        var label = boss ? (ending ? "P_7724" : "P_7722") : (ending ? "P_7729" : "P_7038");
        menu.button(13, InventoryMenusPaperArt.icon("cancel",
                ItemStack.of(Material.RED_CONCRETE).withCustomName(legacyChallengeMessage(player, label))
                        .withLore(List.of(legacyChallengeMessage(player, boss ? (ending ? "P_7725" : "P_7723") : "P_7039")))), () -> {
            if (account == null || !account.equals(account(player)) || runs.find(player).orElse(null) != run
                    || !canOpenCancel(player, run) || run.leader() != player || ending != (run.state() == State.RESULT)) {
                GuiSound.CLOSE.play(player);
                player.closeInventory();
                return;
            }
            player.closeInventory();
            runs.stop(run);
            String feedback = boss ? (ending ? "P_7727" : "P_6528") : (ending ? "P_7730" : "P_7030");
            sendChallengeSystem(player, feedback);
            (boss ? GuiSound.SUCCESS : GuiSound.CANCEL).play(player);
        });
        if (!boss) {
            var snapshot = runs.dungeonMap(player, run);
            var button = ItemStack.of(Material.ENDER_PEARL).withCustomName(legacyChallengeMessage(player, "P_7092"))
                    .withLore(List.of(legacyChallengeMessage(player, "P_7096"), legacyChallengeMessage(player, "P_7097"),
                            legacyChallengeMessage(player, snapshot != null && snapshot.cooldown() > 0 ? "P_7095" : "P_7098")));
            menu.button(26, button, () -> cartograph.openEmergencyFromCancel(player, run,
                    sessions.language(player), 0, () -> account != null && account.equals(account(player))
                            && runs.find(player).orElse(null) == run && run.leader() == player && canOpenCancel(player, run)));
        }
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
        return true;
    }

    private static void fillChallengePanel(ActionMenu menu) {
        var panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
    }

    private void sendChallengeSystem(Player viewer, String key) {
        var session = sessions.get(viewer);
        api.messages().sendSystem(viewer, session == null ? "ja" : session.language, key);
    }

    private Component legacyChallengeMessage(Player viewer, String key) {
        var session = sessions.get(viewer);
        return api.messages().component(session == null ? "ja" : session.language, key);
    }

    @Override public void cancelBoss(Player player) {
        if (admission.leave(player, ChallengeType.BOSS)) return;
        Run run = runs.find(player).filter(value -> value.definition().type() == ChallengeType.BOSS).orElse(null);
        if (run == null) message(player, "challenge_boss_none");
        else if (run.leader() != player) message(player, "challenge_boss_leader_only");
        else {
            runs.stop(run);
            message(player, "challenge_boss_stopped", plain(run.definition().name()));
        }
    }

    @Override public boolean teleportToLeader(Player player, ChallengeCommands.Kind kind, UUID id) {
        return runs.active().stream().filter(run -> run.id().equals(id) && run.definition().type() == type(kind))
                .findFirst().map(run -> runs.spectate(player, run)).orElse(false);
    }

    @Override public void leaveDungeon(Player player) {
        if (admission.leave(player, ChallengeType.DUNGEON)) return;
        if (runs.find(player).filter(run -> run.definition().type() == ChallengeType.DUNGEON).isEmpty()) {
            message(player, "challenge_dungeon_none");
        } else {
            runs.leave(player);
            message(player, "challenge_dungeon_left");
        }
    }

    @Override public void skipDungeon(Player player) {
        runs.skipDungeonToBoss(player).whenComplete((result, failure) -> {
            if (failure != null) ServerExceptions.report("ChallengeActions#skipDungeon", failure);
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!player.isOnline()) return;
                if (failure != null) {
                    message(player, "challenge_dungeon_skip_failed");
                    return;
                }
                String key = switch (result) {
                    case SKIPPED -> "challenge_dungeon_skipped";
                    case NOT_IN_DUNGEON -> "challenge_dungeon_none";
                    case INVALID_STATE -> "challenge_dungeon_skip_invalid_state";
                    case ALREADY_IN_BOSS -> "challenge_dungeon_skip_already_boss";
                };
                message(player, key);
            });
        });
    }

    @Override public boolean joinEmergency(Player player, UUID sessionId, int roomId) {
        return runs.find(player).filter(run -> run.definition().type() == ChallengeType.DUNGEON
                && run.id().equals(sessionId)).map(run -> runs.joinEmergency(player, run, roomId)).orElse(false);
    }

    @Override public List<ChallengeCommands.Entry> entries() {
        return allEntries(catalog).stream().map(definition -> new ChallengeCommands.Entry(kind(definition),
                definition.id(), plain(definition.name()),
                definition.recommendedLevel() > 0 ? definition.recommendedLevel() : null,
                List.of(formatEntryDetails(definition)), worlds.contains(definition.entrance().world()))).toList();
    }

    @Override public ItemStack entryIcon(ChallengeCommands.Entry entry, Component title, List<Component> lore) {
        var definition = catalog.find(type(entry.kind()), entry.id()).orElse(null);
        if (definition == null) return null;
        JsonObject raw = definition.raw();
        if (definition.type() == ChallengeType.DUNGEON) {
            return ItemStack.of(ChallengeCatalog.dungeonIcon(raw)).withCustomName(title).withLore(lore);
        }
        String variantKind = raw.has("variant") && raw.get("variant").isJsonObject()
                ? optionalText(raw.getAsJsonObject("variant"), "kind", "") : "";
        return AdventureRecordMobIcon.create(definition.id(),
                optionalText(raw, "entityType", "ZOMBIE"),
                optionalText(raw, "icon", ""),
                optionalText(raw, "iconModel", ""),
                optionalText(raw, "iconTexture", ""),
                variantKind, title, lore);
    }

    private static String optionalText(JsonObject raw, String key, String fallback) {
        var element = ChallengeMasterValues.value(raw, key);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
                ? element.getAsString() : fallback;
    }

    private String formatEntryDetails(Definition definition) {
        return message((CommandSender) null, "challenge_entry_capacity", definition.minimumPlayers(),
                definition.maximumPlayers(), definition.entrance().world());
    }

    @Override public void teleportToEntry(Player player, ChallengeCommands.Kind kind, String id) {
        if (!traveling.add(player)) return;
        var definition = catalog.find(type(kind), id).orElse(null);
        var session = sessions.get(player);
        if (definition == null || session == null || session.transferring || session.reloading
                || !worlds.contains(definition.entrance().world())) {
            traveling.remove(player);
            message(player, "challenge_entry_unavailable");
            return;
        }
        player.closeInventory();
        var entrance = definition.entrance();
        Instance target = worlds.instance(entrance.world());
        Pos position = entrance.position().withView(player.getPosition());
        target.loadChunk(position).thenCompose(chunk -> {
            var active = new CompletableFuture<Void>();
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!adminAccess.maySuggest(player) || !sessions.isCurrent(player, session) || session.transferring
                        || session.reloading || chunk.getSections().stream().allMatch(s -> s.blockPalette().isEmpty())) {
                    active.completeExceptionally(new IllegalStateException("転送条件が変わりました"));
                    return;
                }
                try {
                    var travel = player.getInstance() == target ? player.teleport(position) : player.setInstance(target, position);
                    travel.whenComplete((nothing, failure) -> {
                        if (failure == null) active.complete(null);
                        else active.completeExceptionally(failure);
                    });
                } catch (RuntimeException failure) {
                    active.completeExceptionally(failure);
                }
            });
            return active;
        }).whenComplete((nothing, failure) -> {
            if (failure != null) ServerExceptions.report("ChallengeActions#teleportToEntry", failure);
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                traveling.remove(player);
                if (sessions.isCurrent(player, session)) {
                    if (failure == null) {
                        runs.leave(player);
                        player.setRespawnPoint(position);
                        message(player, "challenge_entry_arrived", plain(definition.name()));
                    }
                    else message(player, "challenge_entry_unavailable");
                }
            });
        });
    }

    @Override public boolean openDrop(Player player) {
        return runs.find(player).filter(run -> run.definition().type() == ChallengeType.DUNGEON
                && run.state() == State.RESULT && player.getInstance() == run.instance())
                .map(run -> rewards.open(player, run)).orElse(false);
    }

    private static List<Definition> allEntries(ChallengeCatalog snapshot) {
        return Stream.concat(snapshot.definitions(ChallengeType.BOSS).stream(),
                snapshot.definitions(ChallengeType.DUNGEON).stream()).toList();
    }

    private static ChallengeCommands.Kind kind(Definition definition) {
        return definition.type() == ChallengeType.BOSS ? ChallengeCommands.Kind.BOSS : ChallengeCommands.Kind.DUNGEON;
    }

    private static ChallengeType type(ChallengeCommands.Kind kind) { return ChallengeType.valueOf(kind.name()); }

    private static String plain(String name) {
        return PlainTextComponentSerializer.plainText().serialize(
                LegacyComponentSerializer.legacyAmpersand().deserialize(name.replace('§', '&')));
    }

    @Override public CompletableFuture<Void> suspend() {
        var stopped = new CompletableFuture<Void>();
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            try {
                admission.close();
                suspendRuns(rewards::claiming, runs::shutdown, stopped);
            } catch (RuntimeException failure) {
                stopped.completeExceptionally(failure);
            }
        });
        return stopped;
    }

    public static void suspendRuns(BooleanSupplier claiming, Supplier<CompletableFuture<Void>> shutdown,
                            CompletableFuture<Void> stopped) {
        try {
            if (claiming.getAsBoolean()) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> suspendRuns(claiming, shutdown, stopped));
                return;
            }
            shutdown.get().whenComplete((ignored, failure) -> {
                if (failure == null) stopped.complete(null);
                else stopped.completeExceptionally(failure);
            });
        } catch (RuntimeException failure) {
            stopped.completeExceptionally(failure);
        }
    }

    private void returnThroughClearPortal(Run run, Player player) {
        if (!clearPortals.tryClaimReturn(run.id(), player)) return;
        if (runs.returnGate(player)) {
            clearPortals.playReturnEffect(run.id(), player);
        } else {
            clearPortals.releaseReturnClaim(run.id(), player);
        }
    }

    @Override public void finish() {
        admissionTimer.cancel();
        dungeonReturnEffectsTimer.cancel();
        receptions.close();
        clearPortals.close();
        masterReads.shutdownNow();
    }
}
