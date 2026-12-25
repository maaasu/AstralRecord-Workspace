package dev.astralrecord.server.core;

import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.combat.CombatDefense;
import dev.astralrecord.server.feature.combat.CombatDps;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.life.gathering.GatheringRewardRuntime;
import dev.astralrecord.server.feature.life.gathering.Gatherings;
import dev.astralrecord.server.feature.player.hud.StatusHud;
import dev.astralrecord.server.feature.account.login.LoginPresentation;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.mob.CombatMobs;
import dev.astralrecord.server.feature.mob.MobCommands;
import dev.astralrecord.server.feature.mob.SpawnerDisplays;
import dev.astralrecord.server.infrastructure.network.TickMetricsPublisher;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfCommands;
import dev.astralrecord.server.infrastructure.perf.PerfService;
import dev.astralrecord.server.feature.social.party.PartyFeature;
import dev.astralrecord.server.feature.player.DoubleJump;
import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.feature.quest.service.QuestRewardProgress;
import dev.astralrecord.server.feature.skill.hud.EquippedSkillHud;
import dev.astralrecord.server.feature.combat.dummy.TrainingDummies;
import dev.astralrecord.server.feature.account.user.UserAccess;
import dev.astralrecord.server.feature.world.NpcManagement;
import dev.astralrecord.server.feature.world.WorldChunkUnloader;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.feature.skill.tree.view.SkillTreeDisplays;
import dev.astralrecord.server.infrastructure.api.AccountManagementApi;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.hotswap.DevHotSwap;
import dev.astralrecord.server.feature.inventory.gui.ItemProtectionMenus;
import dev.astralrecord.server.feature.quest.record.AdventureRecordMenus;
import dev.astralrecord.server.feature.quest.record.RecordVisits;
import dev.astralrecord.server.feature.world.ReturnPolicy;
import dev.astralrecord.server.feature.world.ReturnToBaseActions;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.InputSeat;
import dev.astralrecord.server.shared.item.ItemTooltip;
import dev.astralrecord.server.shared.text.MessageCatalog;
import dev.astralrecord.server.feature.player.PlayerPlayTimeService;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.feature.account.AccountManagementCommands;
import dev.astralrecord.server.feature.challenge.ChallengeActions;
import dev.astralrecord.server.feature.challenge.ChallengeType;
import dev.astralrecord.server.feature.challenge.ChallengeBedrockReadiness;
import dev.astralrecord.server.feature.social.channelboost.ChannelBoostActions;
import dev.astralrecord.server.feature.social.channelboost.WebPaidPurchaseActions;
import dev.astralrecord.server.feature.account.character.CharacterCommands;
import dev.astralrecord.server.feature.account.character.LevelCommand;
import dev.astralrecord.server.feature.account.character.LevelUpCues;
import dev.astralrecord.server.feature.combat.AttackActions;
import dev.astralrecord.server.feature.combat.CombatDisplay;
import dev.astralrecord.server.feature.economy.currency.CurrencyCommands;
import dev.astralrecord.server.feature.economy.currency.EconomySettlement;
import dev.astralrecord.server.feature.combat.effect.DiagnosticEffectCommands;
import dev.astralrecord.server.feature.combat.effect.DiagnosticTestCommand;
import dev.astralrecord.server.feature.life.fishing.FishingLoopbackPreview;
import dev.astralrecord.server.feature.life.fishing.FishingPacketGate;
import dev.astralrecord.server.feature.quest.guide.GuideActions;
import dev.astralrecord.server.feature.player.hud.BedrockLocationClockReadiness;
import dev.astralrecord.server.feature.player.hud.BedrockQuestPanel;
import dev.astralrecord.server.feature.player.hud.HudPlayer;
import dev.astralrecord.server.feature.player.hud.LocationSidebar;
import dev.astralrecord.server.feature.inventory.BundleOpening;
import dev.astralrecord.server.feature.inventory.InventoryActions;
import dev.astralrecord.server.feature.inventory.ItemPetGrants;
import dev.astralrecord.server.feature.inventory.TrashActions;
import dev.astralrecord.server.feature.inventory.item.ItemCommands;
import dev.astralrecord.server.feature.inventory.item.ItemShareCommands;
import dev.astralrecord.server.feature.inventory.item.NexusScriptureCommand;
import dev.astralrecord.server.feature.inventory.item.NexusScriptureMenus;
import dev.astralrecord.server.feature.inventory.item.PotionUse;
import dev.astralrecord.server.feature.economy.loginbonus.LoginBonusActions;
import dev.astralrecord.server.feature.economy.mail.MailActions;
import dev.astralrecord.server.feature.economy.market.MarketCommands;
import dev.astralrecord.server.feature.inventory.orb.OrbActions;
import dev.astralrecord.server.feature.social.party.CommunicationCommands;
import dev.astralrecord.server.feature.life.pet.PetActions;
import dev.astralrecord.server.feature.player.FieldAfk;
import dev.astralrecord.server.feature.player.DeathSpectate;
import dev.astralrecord.server.feature.player.FieldDeathCountdown;
import dev.astralrecord.server.feature.player.FieldDeathExperienceActions;
import dev.astralrecord.server.feature.player.playerclass.ClassChangeCommands;
import dev.astralrecord.server.feature.player.playerclass.ClassSelectionActions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingActions;
import dev.astralrecord.server.feature.player.setting.PlayerSettingMenu;
import dev.astralrecord.server.feature.quest.QuestActions;
import dev.astralrecord.server.feature.economy.sell.SellCommands;
import dev.astralrecord.server.feature.economy.shop.ShopCommands;
import dev.astralrecord.server.feature.skill.SkillActions;
import dev.astralrecord.server.feature.skill.tree.SkillTreeDiagnosticCommand;
import dev.astralrecord.server.feature.skill.tree.SkillTreePreviewControls;
import dev.astralrecord.server.feature.skill.tree.SkillTreeRoute;
import dev.astralrecord.server.feature.player.status.StatusBuffCommands;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.inventory.storage.StorageActions;
import dev.astralrecord.server.feature.economy.trade.TradeCommands;
import dev.astralrecord.server.feature.account.user.GameModeCommands;
import dev.astralrecord.server.feature.account.user.UserManagementCommands;
import dev.astralrecord.server.feature.world.BlockEntitySupport;
import dev.astralrecord.server.feature.world.BlockReach;
import dev.astralrecord.server.feature.world.DisplayCommands;
import dev.astralrecord.server.feature.account.history.telemetry.PlayerTelemetryService;
import dev.astralrecord.server.feature.world.NavigationNpcActions;
import dev.astralrecord.server.feature.world.NpcMessages;
import dev.astralrecord.server.feature.world.PlacementCommands;
import dev.astralrecord.server.feature.world.SpawnWorldMenus;
import dev.astralrecord.server.feature.world.TeleportCommands;
import dev.astralrecord.server.feature.world.WorldAdminCommands;
import dev.astralrecord.server.feature.world.buildticket.BuildCommands;
import dev.astralrecord.server.feature.world.buildticket.BuilderSessionState;
import dev.astralrecord.server.feature.world.buildticket.TemporaryWorlds;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedChallenges;
import dev.astralrecord.server.feature.world.stellaseed.StellaCartography;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedCommands;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedPortals;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedTemplateWorlds;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedWorlds;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** 起動時に各機能を組み立て、コンソールとサーバー全体のライフサイクルを管理する。 */
public final class DevServer {
    private static final int GUIDE_REMINDER_TICKS = 10 * 60 * 20;
    private static final Set<String> CONSOLE_COMMANDS =
            Set.of("uuid", "web", "user", "uperm", "ban", "whitelist", "wl", "account", "am", "worldplacements",
                    "gamemode", "tp", "teleport", "exp", "level", "masterdata", "content", "flyspeed", "adminmessage", "adminmsg", "setting", "settings", "perf",
                    "stellaseed", "ss", "ステラシード");
    private final Path root;
    private final AstralApi api;
    private final MasterData masters;
    private final dev.astralrecord.server.infrastructure.scripting.DynamicContentRuntime dynamicContent;
    private final DynamicResourcePackService dynamicResourcePack;
    private final Worlds worlds;
    private StellaSeedWorlds stellaSeedWorlds;
    private StellaSeedPortals stellaSeedPortals;
    private StellaSeedChallenges stellaSeedChallenges;
    private final WorldChunkUnloader chunkUnloader;
    private final Predicate<Player> guideHasPackHud;
    private final CombatMobs mobs;
    private final SpawnerDisplays spawnerDisplays;
    private final PlayerSessions sessions = new PlayerSessions();
    private final ChannelBoostActions channel;
    private final PetActions pets;
    private final LobbyTransfers transfers;
    private final MarketCommands market;
    private final EconomySettlement economy;
    private final OperationalCommands operations;
    private final ChallengeActions challenges;
    private final SkillActions skills;
    private final PlayerTelemetryService telemetry;
    private final TickMetricsPublisher tickMetrics = new TickMetricsPublisher();
    private final PerfService perf;
    private final GuideActions guide;
    private final AtomicReference<Function<Player, SkillTreeDisplays.PointBalance>> skillTreePoints =
            new AtomicReference<>();
    private final ScheduledExecutorService masterUpdates =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().name("astral-master-refresh").daemon(true).factory());

    private CombatDisplay.ResourceHud resourceHud(ServerResourcePack.Features features, QuestActions quests, Worlds worlds) {
        return new CombatDisplay.ResourceHud(features, player -> hideQuestHud(player)
                ? Component.empty() : quests.resourcePackTracking(player,
                        PlayerSettings.enabled(player, PlayerSettingKey.QUEST_HUD_DISPLAY),
                        guideHudWorld(player, worlds) ? guide.hud(player) : null),
                (player, session, challengeRows) -> {
                    boolean spectating = player.getGameMode() == GameMode.SPECTATOR;
                    var performance = spectating ? new EquippedSkillHud.Performance(false, false, 0, -1)
                            : hudPerformance(player);
                    return EquippedSkillHud.render(spectating ? List.of() : skills.resourcePackSkillEntries(player),
                            performance, api.messages(), session.language, features.locationHudVersion(),
                            spectating ? null : hudLocation(player, worlds), challengeRows,
                            spectating ? List.of() : hudBuffs(player));
                },
                (player, session, character, details) -> {
                    var vitals = skills.resourcePackVitals(player);
                    var health = new StatusHud.Gauge(player.getHealth(), player.getAttributeValue(Attribute.MAX_HEALTH));
                    var mana = vitals == null ? null : new StatusHud.Gauge(vitals.mana(), vitals.maxMana());
                    var energy = vitals == null ? null : new StatusHud.Gauge(vitals.energy(), vitals.maxEnergy());
                    return StatusHud.render(health, mana, energy, hudProfile(player, session, character), details,
                            features.wideCombatMeter(), player.getAliveTicks());
                },
                // SkillActions は戦闘 HUD の構築後に初期化されるため、描画時に参照する。
                player -> skills.resourcePackCastProgress(player),
                player -> skills.resourcePackDodgeWindowTicks(player),
                player -> skills.resourcePackDodgeCharges(player),
                (player, layout) -> skills.resourcePackRingCooldown(player, layout),
                player -> {
                    if (skills == null) return null;
                    var vitals = skills.resourcePackVitals(player);
                    return vitals == null ? null
                            : new CombatDisplay.Vitals(vitals.mana(), vitals.maxMana(), vitals.energy(), vitals.maxEnergy());
                },
                player -> skills != null && skills.isSelectingBedrockSkill(player));
    }

    private StatusHud.Profile hudProfile(Player player, PlayerSessions.Session session,
                                        dev.astralrecord.server.feature.account.character.CharacterState character) {
        var inventory = session.inventory.view();
        Long gold = inventory == null ? null : GoldCurrency.balance(inventory);
        Integer progress = QuestRewardProgress.classProgressPercent(
                masters.snapshot().characterClass(character.classId()), character.classLevel(), character.classExperience());
        var provider = skillTreePoints.get();
        var balance = provider == null ? null : provider.apply(player);
        var points = balance == null ? null
                : new StatusHud.SkillTreePoints(plainClassName(character), balance.classPoints(), balance.passivePoints());
        return new StatusHud.Profile(character.level(), character.className(), character.classLevel(), gold, progress, points);
    }

    private static String plainClassName(dev.astralrecord.server.feature.account.character.CharacterState character) {
        String raw = character.className();
        if (raw == null || raw.isBlank()) return character.classId();
        String plain = PlainTextComponentSerializer.plainText()
                .serialize(LegacyComponentSerializer.legacyAmpersand().deserialize(raw.replace('§', '&'))).strip();
        return plain.isBlank() ? character.classId() : plain;
    }

    private StatusHud.Profile fallbackHudProfile(Player player, ServerResourcePack.Features features) {
        var session = sessions.get(player);
        if (session == null || session.character == null) return null;
        boolean javaProfile = features.profile() && ServerResourcePack.isApplied(player)
                && !BedrockInventoryBridge.isBedrock(player);
        return javaProfile ? null : hudProfile(player, session, session.character);
    }

    private List<ChallengeHud.Row> challengeHudRows(Player player) {
        if (challenges != null) {
            var rows = challenges.hudRows(player);
            if (!rows.isEmpty()) return rows;
        }
        if (stellaSeedWorlds != null && stellaSeedWorlds.isStellaSeed(player.getInstance()))
            return stellaSeedWorlds.hudRows(player);
        if (stellaSeedChallenges != null) {
            var rows = stellaSeedChallenges.hudRows(player);
            if (!rows.isEmpty()) return rows;
        }
        var provider = skillTreePoints.get();
        return provider == null ? List.of() : SkillTreeDisplays.hudRows(provider.apply(player));
    }

    private boolean hideQuestHud(Player player) {
        var type = challenges == null ? null : challenges.typeOf(player);
        return type == ChallengeType.BOSS;
    }

    private boolean guideHudWorld(Player player, Worlds worlds) {
        // 挑戦ごとに生成するダンジョンやステラシードは通常ワールドの一覧に登録されない。
        return worlds.worldId(player.getInstance()) != null
                || challenges != null && challenges.typeOf(player) == ChallengeType.DUNGEON
                || stellaSeedWorlds != null && stellaSeedWorlds.isStellaSeed(player.getInstance())
                || stellaSeedChallenges != null && stellaSeedChallenges.isRunInstance(player.getInstance());
    }

    private EquippedSkillHud.Performance hudPerformance(Player player) {
        int ping = player instanceof HudPlayer hudPlayer ? hudPlayer.measuredLatency() : -1;
        return new EquippedSkillHud.Performance(
                PlayerSettings.enabled(player, PlayerSettingKey.MSPT_DISPLAY),
                PlayerSettings.enabled(player, PlayerSettingKey.PING_DISPLAY),
                tickMetrics.latestMspt(), ping);
    }

    private EquippedSkillHud.Location hudLocation(Player player, Worlds worlds) {
        var raw = worlds.hudLocation(player.getInstance());
        if (raw == null && stellaSeedWorlds != null) {
            raw = stellaSeedWorlds.hudLocation(player.getInstance());
        }
        if (raw == null && stellaSeedChallenges != null) {
            String runLabel = stellaSeedChallenges.hudLocation(player.getInstance());
            if (runLabel != null) {
                raw = new Worlds.HudLocation("ステラシード", runLabel, null);
            }
        }
        if (raw == null) return null;
        var label = EquippedSkillHud.Location.of(raw,
                PlayerSettings.enabled(player, PlayerSettingKey.WORLD_NAME_DISPLAY),
                PlayerSettings.enabled(player, PlayerSettingKey.AREA_NAME_DISPLAY));
        var worldId = worlds.worldId(player.getInstance());
        if (label.area() != null && worlds.isOverworld(worldId)) {
            var region = mobs.regionHud(player.getInstance(), player.getPosition());
            return label.withRegion(region.name(), region.level());
        }
        return label;
    }

    private List<EquippedSkillHud.BuffEntry> hudBuffs(Player player) {
        boolean showBuffs = PlayerSettings.enabled(player, PlayerSettingKey.BUFF_SIDEBAR_DISPLAY);
        var active = SkillBuffs.active(player);
        if (active.isEmpty()) return List.of();
        var entries = new java.util.ArrayList<EquippedSkillHud.BuffEntry>(active.size());
        for (var buff : active) {
            if (!showBuffs && !buff.negative()) continue;
            entries.add(new EquippedSkillHud.BuffEntry(
                    buffLabel(buff),
                    buff.remainingTicks(),
                    buff.negative(),
                    buffIconGlyph(buff)));
        }
        return List.copyOf(entries);
    }

    private static String buffLabel(SkillBuffs.Active buff) {
        if (!buff.modifiers().isEmpty()) {
            String status = buff.modifiers().getFirst().status();
            String label = ItemTooltip.statusLabel(status);
            if (!label.isBlank()) return label;
        }
        String raw = buff.id();
        int sep = Math.max(raw.lastIndexOf('/'), raw.lastIndexOf(':'));
        if (sep >= 0 && sep + 1 < raw.length()) raw = raw.substring(sep + 1);
        return raw.replace('_', ' ');
    }

    private static int buffIconGlyph(SkillBuffs.Active buff) {
        if (!buff.modifiers().isEmpty()) {
            String status = buff.modifiers().getFirst().status().toUpperCase(Locale.ROOT);
            int glyph = switch (status) {
                case "ATTACK", "PHYSICAL_ATTACK", "STRENGTH" -> 0xEA02;
                case "DEFENSE", "VITALITY" -> 0xEA03;
                case "ATTACK_SPEED", "COOLDOWN_REDUCTION", "HASTE" -> 0xEA04;
                case "MOVEMENT_SPEED", "AGILITY" -> 0xEA05;
                case "MAGIC_ATTACK", "INTELLIGENCE" -> 0xEA06;
                case "MAGIC_DEFENSE" -> 0xEA07;
                case "CRITICAL_RATE", "LUCK" -> 0xEA08;
                case "CRITICAL_DAMAGE" -> 0xEA09;
                case "MP_REGEN", "MAX_MANA" -> 0xEA0A;
                case "HP_REGEN", "MAX_HEALTH" -> 0xEA0D;
                default -> 0;
            };
            if (glyph != 0) return glyph;
        }
        return buff.negative() ? 0xEA01 : 0xEA00;
    }

    private Runnable startGameplaySubsystems = () -> {};

    public DevServer(Path root) throws Exception {
        this.root = root;
        HudPlayer.register();
        // キー操作メニューの操作中の入力は、ブロック入力の制限を含む他のどの処理よりも先に止める。
        InputSeat.registerPacketGate();
        DeathSpectate.registerPacketGate();
        StellaSeedWorlds.registerPacketGate();
        BlockReach.registerPacketLimit();
        long apiStartedAt = System.nanoTime();
        api = new AstralApi(root);
        api.connection().onFailure(target -> sessions.apiUnavailable(target, api.messages()));
        api.placementConnection().onFailure(target -> sessions.apiUnavailable(target, api.messages()));
        sessions.playTime = new PlayerPlayTimeService(api);
        logStartupTime("共有 API の接続設定を読み込みました", apiStartedAt);

        long masterStartedAt = System.nanoTime();
        masters = new MasterData(api::readMaster);
        masters.refresh(stage -> System.out.printf(
                "[起動] マスターデータ %d%%　%s%n", stage.percent(), stage.description()));
        logStartupTime("マスターデータの読み込みが完了しました", masterStartedAt);
        dynamicContent = dev.astralrecord.server.infrastructure.scripting.DynamicContentRuntime.startOrCreate(
                root,
                gen -> System.out.printf("[TS HotReload] 反映完了: skills=%d mobs=%d bosses=%d (%s)%n",
                        gen.ids(dev.astralrecord.server.infrastructure.scripting.ScriptRegistry.Kind.SKILL).size(),
                        gen.ids(dev.astralrecord.server.infrastructure.scripting.ScriptRegistry.Kind.MOB).size(),
                        gen.ids(dev.astralrecord.server.infrastructure.scripting.ScriptRegistry.Kind.BOSS).size(),
                        gen.fingerprint().substring(0, 8)),
                failure -> System.err.println("[TS HotReload] 更新を拒否しました（旧世代を維持）: " + failure.getMessage())
        ).orElse(null);

        long playerFeaturesStartedAt = System.nanoTime();
        operations = new OperationalCommands(masters, masterUpdates, this::masterStatus);
        var login = new LoginPresentation(root, masters);
        var userAccess = new UserAccess(root, api);
        var adminAccess = new AdminCommandAccess(api, sessions, userAccess);
        operations.register(adminAccess, api.messages());
        Predicate<Player> worldAdmin = player -> sessions.worldManagementReady(player) && adminAccess.maySuggest(player);
        Predicate<Player> adminCharacter = sessions::adminCharacter;
        Predicate<Player> spawnerViewer = worldAdmin.and(adminCharacter);
        var accounts = new AccountManagementApi(api);
        var quests = new QuestActions(root, api, masters, sessions);
        var mail = new MailActions(root, api, sessions, masters);
        var navigation = new PlayerMenus(api, sessions, quests.menus, mail);
        navigation.settings = new PlayerSettingActions(api, sessions, userAccess, spawnerViewer);
        MinecraftServer.getGlobalEventHandler().addListener(net.minestom.server.event.inventory.InventoryCloseEvent.class,
                PlayerSettingMenu::closed);
        var inventories = new InventoryActions(root, api, masters, sessions, navigation);
        navigation.itemProtection = new ItemProtectionMenus(api, masters, sessions, inventories);
        navigation.adventureRecord = new AdventureRecordMenus(api, masters, sessions);
        mail.inventories = inventories;
        var storage = new StorageActions(api, sessions, inventories);
        var trash = new TrashActions(api, sessions, inventories);
        var petGrants = new ItemPetGrants(api, sessions, inventories);
        transfers = new LobbyTransfers(api, sessions, login, inventories);
        logStartupTime("接続・キャラクターの基本機能を初期化しました", playerFeaturesStartedAt);

        long worldsStartedAt = System.nanoTime();
        System.out.println("[起動] ワールドの地形と NPC 配置を読み込みます。");
        Path worldsRoot = root.resolve("worlds");
        var worldDefinitions = api.worldDefinitions();
        var terrain = Worlds.inspectStartupTerrain(worldsRoot,worldDefinitions);
        for (var missing : terrain.missingTravelWorlds()) {
            System.getLogger(DevServer.class.getName()).log(System.Logger.Level.WARNING,
                    "ワールド選択に {0} を表示できません: {1}", missing.id(),
                    missing.reason() == Worlds.MissingWorldReason.MASTER ? "ワールドマスターに定義がありません"
                            : "地形の level.dat または region がありません");
        }
        JsonObject bootstrap = api.bootstrap(terrain.worldIds(), worldDefinitions);
        worlds = new Worlds(worldsRoot, bootstrap, worldDefinitions);
        chunkUnloader = new WorldChunkUnloader(worlds);
        dev.astralrecord.server.ServerExceptions.setWorldNameResolver(instance -> {
            String id = worlds.worldId(instance);
            return id != null ? id : instance.getUuid().toString();
        });
        navigation.playerInfo(masters, worlds, this::playerDefense);
        logStartupTime("ワールドの読み込みが完了しました　" + worlds.names().size() + " ワールド", worldsStartedAt);

        long gameplayStartedAt = System.nanoTime();
        System.out.println("[起動] ゲーム機能とコマンドを初期化します。");
        channel = new ChannelBoostActions(api, sessions, inventories);
        var party = new PartyFeature(api, sessions::language, this::isCombatPlayer,
                player -> adminAccess.permissionError(player, "P_5061", "P_5062") == null,
                player -> {
                    var session = sessions.get(player);
                    var character = session == null || session.joining || session.reloading || session.transferring
                            ? null : session.character;
                    if (character == null) return null;
                    var className = LegacyComponentSerializer.legacyAmpersand().deserialize(character.className());
                    return new PartyFeature.MemberDetails(className, character.classLevel(), character.level());
                });
        guide = new GuideActions(api, sessions, masters, worlds, navigation::navigateMenu);
        mail.guideSignals(guide::record);
        var loginBonus = new LoginBonusActions(api, sessions, inventories, guide);
        pets = new PetActions(api, sessions, inventories, adminAccess, guide, inventories.menus::openEquipment);
        var nexusMenus = new NexusScriptureMenus(api, sessions, inventories);
        nexusMenus.register();
        var orbs = new OrbActions(api, sessions, inventories, pets.feature::openReviveOrb,
                (player, orb) -> guide.record(player, "ORB_USED", orb), nexusMenus::openFusion);
        navigation.gameMenus(inventories.menus, party, guide, pets.feature);
        quests.bindInventory(inventories, channel.boosts, guide::recordQuests);
        var dps = new CombatDps(() -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
        var profiles = new PlayerProfiles(api, masters, inventories, sessions, login, transfers, trash,
                player -> {
                    DoubleJump.reset(player);
                    guide.finish(player);
                    pets.feature.remove(player);
                    detachSkills(player);
                }, player -> {
                    var session = sessions.get(player);
                    var character = session == null ? null : session.character;
                    if (character != null) dps.selectCharacter(player.getUuid(), character.accountId());
                    quests.refreshTracking(player);
                    guide.ready(player);
                    pets.feature.observe(player);
                    readySkills(player);
                    adminAccess.syncClient(player, sessions.get(player));
                });
        operations.masterRefreshObserver(() -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            var latest = masters.snapshot();
            sessions.forEach((player, session) -> {
                if (!player.isOnline() || !sessions.isCurrent(player, session)) return;
                if (session.joining || session.transferring || session.reloading
                        || session.inventoryOperationPending() || player.getOpenInventory() != null) return;
                if (session.character == null || !session.character.gameplay()) return;
                if (session.inventoryDefinitions == latest) return;
                profiles.reloadForMasterUpdate(player, session, () -> {});
            });
        }));
        economy = new EconomySettlement(api, sessions, inventories,
                player -> profiles.load(player, sessions.get(player), false));
        var currency = new CurrencyCommands(api, economy, sessions, inventories.menus);
        inventories.menus.currencyDetails(currency::summary);
        var sell = new SellCommands(api, sessions, economy, inventories.menus::storageSource, inventories.menus::visibleBagSlot);
        var shops = new ShopCommands(api, sessions, economy, masters, profiles,
                (player, entryId) -> guide.record(player, "SHOP_PURCHASED", entryId));
        market = new MarketCommands(api, economy, sessions);
        navigation.itemMenus(trash::open, orbs::open, currency::open);
        var trade = new TradeCommands(api, economy, sessions, inventories.menus, worlds);
        mobs = new CombatMobs(worlds, bootstrap.getAsJsonObject("placementSnapshot"), api::readMaster,
                this::isCombatPlayer, this::playerDefense, player -> {
                    var session = sessions.get(player);
                    return session == null || session.character == null ? java.util.Map.of()
                            : dev.astralrecord.server.feature.player.status.CharacterSkillStats.from(
                                    session.character, player.getHeldSlot(), masters.snapshot()).values();
                }, this::mobConditionStats);
        MessageCatalog mobMessages = MessageCatalog.load(root);
        var npcManagement = new NpcManagement(api, worlds, bootstrap, mobMessages,
                worldAdmin, adminCharacter, adminAccess::runWorld);
        var dummies = new TrainingDummies(api, worlds, bootstrap, mobMessages,
                worldAdmin, adminAccess::runWorld);
        this.telemetry = new PlayerTelemetryService(root, api.serverId(), api.channelName(),
                new PlayerTelemetryService.ContextProvider() {
                    @Override public dev.astralrecord.server.feature.account.character.CharacterState character(Player player) {
                        var session = sessions.get(player);
                        return session == null ? null : session.character;
                    }
                    @Override public String worldId(net.minestom.server.instance.Instance instance) {
                        return worlds.worldId(instance);
                    }
                    @Override public dev.astralrecord.server.feature.challenge.ChallengeRuns.Run activeChallenge(Player player) {
                        var currentChallenges = DevServer.this.challenges;
                        return currentChallenges == null ? null : currentChallenges.activeRun(player);
                    }
                    @Override public int partySize(UUID userUuid) {
                        int count = party.members(userUuid).size();
                        return Math.max(1, count);
                    }
                    @Override public boolean isDummy(net.minestom.server.entity.LivingEntity entity) {
                        return dummies.isDummy(entity);
                    }
                    @Override public boolean isAdmin(Player player) {
                        return userAccess.maySuggest(player.getUuid(), false);
                    }
                    @Override public String masterRevision() {
                        return masters.snapshot().revision();
                    }
                });
        this.perf = new PerfService(telemetry.telemetryRoot(), telemetry.serverId(), telemetry::recordPerf);
        sessions.activity.telemetry(this.telemetry);
        quests.onQuestComplete(this.telemetry::recordQuestComplete);
        operations.announcementObserver(this.telemetry::recordAdminAnnouncement);
        party.chatObserver(new PartyFeature.ChatObserver() {
            @Override public void onGlobalChat(Player sender, String body) {
                telemetry.recordGlobalChat(sender, body);
            }
            @Override public void onPartyChat(Player sender, UUID partyId, List<Player> recipients, String body) {
                telemetry.recordPartyChat(sender, partyId, recipients, body);
            }
        });
        MinecraftServer.getGlobalEventHandler().addListener(
                net.minestom.server.event.player.PlayerCommandEvent.class,
                event -> {
                    if (!event.isCancelled()) telemetry.recordCommand(event.getPlayer(), event.getCommand());
                });
        var gatherings = new Gatherings(bootstrap.getAsJsonObject("placementSnapshot"), () -> {
            var snapshot = masters.snapshot();
            return new Gatherings.Source(snapshot.gathering(), snapshot.gatheringSpawners());
        }, instance -> {
            String id = worlds.worldId(instance);
            return id == null ? null : worlds.worldName(id);
        }, worlds::findInstance, worldAdmin, adminCharacter, spawnerViewer,
                sessions::language, mobMessages);

        spawnerDisplays = new SpawnerDisplays(mobs::displaySites,
                () -> gatherings.displaySites().stream()
                        .map(site -> new SpawnerDisplays.Site(
                                site.instance(), site.center(), site.material(), site.label()))
                        .toList(),
                spawnerViewer, navigation.settings.spawnerModes());
        navigation.settings.bind(spawnerDisplays);
        var pack = bootstrap.getAsJsonObject("pack");
        var packFeatures = ServerResourcePack.publishedFeatures(api, pack);
        var packs = new ServerResourcePack(pack, packFeatures);
        dynamicResourcePack = DynamicResourcePackService.startOrCreate(
                root,
                packs.sha1(),
                snap -> {
                    if (snap.overlay() != null) {
                        System.out.printf("[ResourcePack HotReload] オーバーレイ更新 rev=%d sha1=%s%n",
                                snap.overlay().revision(), snap.overlay().sha1().substring(0, 8));
                    }
                },
                failure -> System.err.println("[ResourcePack HotReload] マニフェスト読込エラー: " + failure.getMessage())
        ).orElse(null);
        inventories.menus.enableHotbarEmptySlotPack(
                player -> ServerResourcePack.javaHotbarEmptySlotReady(player, packFeatures));
        dev.astralrecord.server.shared.gui.DialogMenus.register();
        dev.astralrecord.server.shared.gui.DialogMenus.configure(
                player -> ServerResourcePack.isApplied(player) && !BedrockInventoryBridge.isBedrock(player),
                this::closeActionRing);
        var dialogMenus = new DialogMainMenus(api, sessions, navigation, inventories.menus);
        navigation.dialogMenus = dialogMenus;
        var challengeBedrockPack = ChallengeBedrockReadiness.install();
        Predicate<Player> overheadPack = player -> ServerResourcePack.javaMobOverheadReady(player, packFeatures)
                || challengeBedrockPack.mobOverheadReady(player);
        Predicate<Player> combatCuesPack = player -> ServerResourcePack.javaMobCombatCuesReady(player, packFeatures);
        Predicate<Player> combatCuesV3Pack = player -> ServerResourcePack.javaMobCombatCuesV3Ready(player, packFeatures);
        MinecraftServer.getGlobalEventHandler().addListener(net.minestom.server.event.entity.EntitySpawnEvent.class, event -> {
            if (event.getEntity() instanceof CombatMob mob) {
                mob.setOverheadPackReadiness(overheadPack, combatCuesPack, combatCuesV3Pack);
                if (dynamicContent != null) {
                    dev.astralrecord.server.feature.mob.scripting.ScriptEntityController.attachIfScripted(
                            mob, dynamicContent, mobs::spawnDynamicMinion);
                }
            }
        });
        guideHasPackHud = player -> packFeatures.questTracking() && ServerResourcePack.isApplied(player)
                && player.isActive() && !player.isDead() && player.getGameMode() != net.minestom.server.entity.GameMode.SPECTATOR
                && !BedrockInventoryBridge.isBedrock(player)
                && !hideQuestHud(player) && guideHudWorld(player, worlds);
        var bedrockLocationClock = BedrockLocationClockReadiness.install();
        var bedrockQuestPanel = new BedrockQuestPanel(bedrockLocationClock::ready,
                player -> hideQuestHud(player) ? " " : quests.bedrockTracking(player));
        var combatDisplay = new CombatDisplay(sessions,
                player -> hideQuestHud(player) ? Component.empty() : quests.tracking(player),
                resourceHud(packFeatures, quests, worlds), dps,
                player -> LocationSidebar.withBuffs(
                        LocationSidebar.rows(hudLocation(player, worlds), hudPerformance(player),
                                LocationSidebar.clockAvailable(player, bedrockLocationClock::ready),
                                fallbackHudProfile(player, packFeatures)),
                        hudBuffs(player)), bedrockQuestPanel, this::challengeHudRows);
        var displays = DisplayCommands.register(bootstrap.getAsJsonObject("placementSnapshot"), worlds, api, sessions, adminAccess, api::serverRecords);
        var temporaryWorlds = new TemporaryWorlds(worlds, api.developmentServer());
        temporaryWorlds.loadAllFromDisk();
        if (temporaryWorlds.isEnabled()) {
            MinecraftServer.getSchedulerManager().buildShutdownTask(temporaryWorlds::saveAll);
        }
        var stellaSeedTemplateWorlds = new StellaSeedTemplateWorlds(worlds);
        stellaSeedTemplateWorlds.loadAllFromDisk();
        var worldAdministration = WorldAdminCommands.register(
                worlds, temporaryWorlds, stellaSeedTemplateWorlds::definitions,
                api, sessions, adminAccess, worldDefinitions, displays::refreshWorldDisplays);
        TeleportCommands.register(worlds, api, sessions, adminAccess);
        BuildCommands.register(root, worlds, worldAdministration, temporaryWorlds,
                stellaSeedTemplateWorlds::definitions, stellaSeedTemplateWorlds::markDirtyByWorldId,
                api, sessions, adminAccess);
        worlds.setTravelGuard(displays::allowTravel);
        var placements = PlacementCommands.register(worlds, api, sessions, adminAccess, inventories, bootstrap,
                layout -> preparePlacements(npcManagement, dummies, gatherings, displays, layout));
        displays.bind(placements);
        AttackActions.HitListener hits = (player, target, applied, finalDamage, critical, defeated) -> {
            var serverForResult = this;
            var challenge = serverForResult.challenges;
            if (target instanceof CombatMob enemy && enemy.inChallenge() && challenge != null)
                challenge.recordEncounterDamage(player, enemy, applied);
            if (target instanceof CombatMob mob && !mob.inChallenge()) {
                mob.recordAttacker(player.getUuid(), applied);
                if (defeated) {
                    // 後で初期化される挑戦サービスをリスナー実行時に参照する。
                    var server = this;
                    var actions = server.challenges;
                    if (actions != null) actions.fieldDefeated(player, mob);
                }
            }
            var dummyHealth = dummies.vitals(target);
            if (dummyHealth == null) combatDisplay.hit(player, target, applied, finalDamage, critical);
            else combatDisplay.hit(player, target, applied, finalDamage, critical, dummyHealth.current(), dummyHealth.maximum());
        };
        Predicate<Entity> isNpc = entity -> {
            if (worlds.npc(entity) != null || placements.handles(entity)) return true;
            var server = this;
            var challenge = server.challenges;
            if (challenge != null && challenge.isClearPortalInteraction(entity)) return true;
            var stellaPortals = server.stellaSeedPortals;
            if (stellaPortals != null && stellaPortals.isInteraction(entity)) return true;
            var stellaWorldsRef = server.stellaSeedWorlds;
            if (stellaWorldsRef != null && stellaWorldsRef.isReturnPortalInteraction(entity)) return true;
            var stellaChallengesRef = server.stellaSeedChallenges;
            return stellaChallengesRef != null && stellaChallengesRef.isInteraction(entity);
        };
        var recentSkillWearCastSeqs = new java.util.concurrent.ConcurrentHashMap<UUID, java.util.Set<Long>>();
        AttackActions.HitListener ownerHits = (player, target, applied, finalDamage, critical, defeated) -> {
            hits.hit(player, target, applied, finalDamage, critical, defeated);
            if (applied > 0 && !defeated && target instanceof CombatMob mob) pets.feature.ownerCombatHit(player, mob);
        };
        AttackActions.HitListener normalHits = (player, target, applied, finalDamage, critical, defeated) -> {
            ownerHits.hit(player, target, applied, finalDamage, critical, defeated);
            if (applied > 0f && !dummies.isDummy(target)) inventories.wearOnAttackHit(player);
        };
        var npcMessages = new NpcMessages(worlds, sessions, api.messages());
        npcMessages.register();
        var attacks = new AttackActions(sessions, isNpc, (player, npc) -> {
            if (placements.handles(npc)) {
                placements.attack(player, npc);
                return;
            }
            if (stellaSeedPortals != null && stellaSeedPortals.handleLeftClick(player, npc)) {
                return;
            }
            if (stellaSeedWorlds != null && stellaSeedWorlds.handleLeftClick(player, npc)) {
                return;
            }
            if (stellaSeedChallenges != null && stellaSeedChallenges.handleLeftClick(player, npc)) {
                return;
            }
            npcMessages.leftClick(player, npc);
            GameEvents.hintStorage(storage, worlds::npc, player, npc);
            quests.visitBoard(worlds, player, npc, "leftClick");
            loginBonus.visit(worlds, masters, player, npc, "leftClick");
            GameEvents.visitEconomy(worlds, masters, currency, sell, shops, market, player, npc, "leftClick");
        }, api.messages(), dummies, normalHits);
        attacks.telemetry(telemetry::recordNormalAttack);
        skills = new SkillActions(api, masters, sessions, inventories,
                packFeatures.actionRing(), packFeatures.actionRingLabel(), attacks, isNpc);
        if (dynamicContent != null) {
            skills.dynamicScripts(new dev.astralrecord.server.feature.skill.scripting.engine.ScriptSkillExecutor(dynamicContent));
        }
        inventories.onEquipmentBroken((player, itemId) -> guide.record(player, "EQUIPMENT_BROKEN", itemId));
        inventories.onLevelUp((player, level, rebirth, classLevel) -> {
            skills.refillAfterLevelUp(player);
            LevelUpCues.play(player, level, rebirth, classLevel, packFeatures);
            telemetry.recordLevelUp(player, level, rebirth, classLevel);
        });
        skills.configureVisuals(packFeatures);
        skills.hitListener(ownerHits);
        skills.dodgeListener((player, attacker) -> {
            pets.feature.ownerCombatDodge(player, attacker);
            telemetry.recordPlayerDodge(player, attacker, false);
        });
        skills.telemetryListener(new SkillActions.TelemetryListener() {
            @Override public void onSkillHit(Player source, net.minestom.server.entity.LivingEntity target,
                                             dev.astralrecord.server.feature.skill.effect.SkillEffects.TelemetryMeta meta,
                                             dev.astralrecord.server.feature.skill.effect.SkillDamage.Attack attack,
                                             java.util.Map<dev.astralrecord.server.feature.skill.effect.SkillDamage.Element, Double> ratios,
                                             dev.astralrecord.server.feature.skill.effect.SkillDamage.Hit hit) {
                String primaryElement = ratios == null || ratios.isEmpty() ? "NONE"
                        : ratios.entrySet().stream()
                            .max(java.util.Comparator.<java.util.Map.Entry<dev.astralrecord.server.feature.skill.effect.SkillDamage.Element, Double>>comparingDouble(
                                    entry -> entry.getValue() == null ? 0d : entry.getValue())
                                .thenComparing(entry -> entry.getKey().ordinal(), java.util.Comparator.reverseOrder()))
                            .map(entry -> entry.getKey().name())
                            .orElse("NONE");
                double overkill = hit.killed() && hit.finalDamage() > hit.applied() ? hit.finalDamage() - hit.applied() : 0d;
                if ((hit.applied() > 0f || hit.shieldDamage() > 0f) && !dummies.isDummy(target)) {
                    long castSeq = meta == null ? 0L : meta.castSeq();
                    boolean firstHit = castSeq <= 0L;
                    if (!firstHit) {
                        var seenSeqs = recentSkillWearCastSeqs.computeIfAbsent(source.getUuid(),
                                ignored -> java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(
                                        new java.util.LinkedHashMap<Long, Boolean>(24, 0.75f, true) {
                                            @Override protected boolean removeEldestEntry(java.util.Map.Entry<Long, Boolean> eldest) {
                                                return size() > 16;
                                            }
                                        })));
                        firstHit = seenSeqs.add(castSeq);
                    }
                    if (firstHit) inventories.wearOnAttackHit(source);
                }
                telemetry.recordSkillHit(source, target,
                        meta == null ? 0L : meta.castSeq(),
                        meta == null ? null : meta.skillId(),
                        meta == null ? null : meta.implementationId(),
                        meta == null ? 0 : meta.skillLevel(),
                        meta == null ? List.of() : meta.sigils(),
                        attack == null ? "UNKNOWN" : attack.name(),
                        primaryElement,
                        hit.evaded(), hit.critical(), hit.superCritical(),
                        hit.applied(), hit.shieldDamage(), overkill,
                        meta == null ? 0L : meta.castTimeMs(),
                        meta == null ? null : meta.resourceType(),
                        meta == null ? 0d : meta.resourceSpent(),
                        hit.killed());
            }

            @Override public void onDotHit(Player source, net.minestom.server.entity.LivingEntity target,
                                           dev.astralrecord.server.feature.skill.effect.SkillEffects.TelemetryMeta meta,
                                           dev.astralrecord.server.feature.skill.effect.SkillConditions.Type type,
                                           float applied, double finalDamage, boolean defeated) {
                double overkill = defeated && finalDamage > applied ? finalDamage - applied : 0d;
                telemetry.recordDotHit(source, target,
                        meta == null ? null : meta.skillId(),
                        meta == null ? null : meta.implementationId(),
                        type == null ? "DOT" : type.name(),
                        applied, overkill, defeated);
            }

            @Override public void onSkillCast(Player source,
                                              dev.astralrecord.server.feature.skill.effect.SkillEffects.TelemetryMeta meta,
                                              dev.astralrecord.server.feature.skill.SkillCasting.Result result) {
                if (meta == null) return;
                telemetry.recordSkillCastOutcome(source, meta.skillId(), meta.implementationId(), meta.skillLevel(),
                        meta.sigils(), result == dev.astralrecord.server.feature.skill.SkillCasting.Result.ACCEPTED,
                        result == null ? null : result.name(),
                        meta.castTimeMs(), meta.resourceType(), meta.resourceSpent());
            }

            @Override public void onHeal(Player source, float amount) {
                telemetry.recordPlayerHeal(source, amount);
            }

            @Override public void onDamageTaken(Player victim, net.minestom.server.entity.LivingEntity attacker, double amount) {
                if (amount > 0d) inventories.wearOnDamageTaken(victim);
                telemetry.recordPlayerDamageTaken(victim, attacker, amount, false);
            }

            @Override public void onBuildSnapshot(Player player,
                                                  dev.astralrecord.server.feature.account.character.CharacterState character,
                                                  dev.astralrecord.server.feature.skill.SkillLoadout loadout,
                                                  Set<String> treeSkills) {
                telemetry.recordBuildSnapshot(player, character, loadout, treeSkills);
            }
        });
        skills.sameParty((player, other) -> player == other || party.members(player.getUuid()).contains(other.getUuid()));
        skills.guideSignals(guide::record);
        navigation.skillMenu(player -> skills.open(player, inventories));
        // ツリーノードの入力をアクションリング・通常攻撃より先に確保し、スキルツリーワールドでは戦闘・リングを無効化する。
        AttackActions.nonCombatWorld(worlds::isSkillTree);
        SkillTreeDisplays tree = null;
        if (SkillTreeDisplays.previewEnabled()) {
            java.util.function.Function<Player, SkillTreeDisplays.Source> sourceOf = player -> {
                var session = sessions.get(player);
                if (session == null || session.joining || session.transferring || session.reloading || session.departed)
                    return null;
                var generation = session.characterGeneration;
                var character = session.character;
                var lease = session.leaseId;
                if (character == null || lease == null || session.characterGeneration != generation
                        || !character.accountId().equals(session.leaseAccount)) return null;
                return new SkillTreeDisplays.Source(character, lease, generation);
            };
            tree = new SkillTreeDisplays(worlds, api, sourceOf, sessions::language, masters::snapshot,
                    player -> ServerResourcePack.isApplied(player) && !BedrockInventoryBridge.isBedrock(player));
            tree.register();
            skillTreePoints.set(tree::pointBalance);
            SkillTreePreviewControls.register(api, sessions, inventories, tree, sourceOf, profiles, guide,
                    this::readySkills, SkillTreeDisplays::relockEnabled, isNpc);
            SkillTreeDiagnosticCommand.register(adminAccess, api.messages().withPackagedJapaneseFallback(), worlds, tree::diagnose);
        } else {
            SkillTreeDiagnosticCommand.register(adminAccess, api.messages().withPackagedJapaneseFallback(), worlds, null);
        }
        skills.register();
        GameEvents.channelBoosts(channel, inventories.menus);
        var bundles = new BundleOpening(sessions, api.messages(),
                player -> inventories.menus.storageSource(player, player.getHeldSlot()),
                (session, id) -> inventories.definitions(session).item(id), economy::local,
                (player, id) -> guide.record(player, "BUNDLE_OPENED", id));
        bundles.register();
        var potions = new PotionUse(sessions, api.messages(),
                player -> inventories.menus.storageSource(player, player.getHeldSlot()),
                inventories::definitions, economy::local, skills::canUsePotion,
                player -> skills.potionStat(player, "CONSUMABLE_USE_MOVEMENT_ALLOWANCE"),
                player -> skills.potionStat(player, "CONSUMABLE_USE_MOVEMENT_SLOWDOWN_RATE"),
                skills::recoverFromPotion);
        potions.register();
        GameEvents.inventory(sessions, inventories.menus, storage, trash::click, trash::close, orbs::click,
                event -> trade.click(event) || currency.click(event));
        GameEvents.parties(party);
        GameEvents.guides(guide);
        GameEvents.pets(pets, worlds);
        GameEvents.storage(storage, worlds::npc);
        worlds.registerNpcLook(player -> sessions.gameplay(player) != null);
        GameEvents.quests(quests, worlds);
        MinecraftServer.getGlobalEventHandler().addListener(
                net.minestom.server.event.player.PlayerEntityInteractEvent.class, event -> {
                    if (event.getHand() == net.minestom.server.entity.PlayerHand.MAIN)
                        loginBonus.visit(worlds, masters, event.getPlayer(), event.getTarget(), "rightClick");
                });
        GameEvents.economy(worlds, masters, currency, sell, shops, market);
        GameEvents.skillForget(worlds, masters, skills, inventories);
        gatherings.enableResourcePack(player -> ServerResourcePack.javaGatheringPresentationReady(player, packFeatures));
        gatherings.register(adminAccess::runWorld, placements);
        var afk = new FieldAfk(() -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
        var gatheringRewards = new GatheringRewardRuntime(api, masters, sessions, inventories, quests, guide, channel.boosts, afk);
        var fishing = new java.util.concurrent.atomic.AtomicReference<FishingPacketGate>();
        GameEvents.combatDynamic(attacks, fishing::get);
        startGameplaySubsystems = () -> {
            fishing.set(FishingLoopbackPreview.start(root, api, masters,
                    sessions, worlds, inventories, packs, packFeatures, pets.feature::ownerOf, isNpc));
            pets.feature.enableBasicCombatPreview(player -> {
                var active = sessions.gameplay(player);
                if (active == null || !AttackActions.canFight(player)) return null;
                var combat = active.character.combat();
                int held = player.getHeldSlot();
                return stat -> SkillBuffs.values(player, java.util.Map.of(stat, combat.maximumEquipmentStat(held, stat))).get(stat);
            }, target -> AttackActions.combatTarget(target, isNpc),
                    (owner, target, damage, health, critical, defeated) -> {
                        float applied = (float) Math.min(damage, Float.MAX_VALUE);
                        telemetry.recordPetHit(owner, target, applied, 0d, critical, defeated);
                        hits.hit(owner, target, applied, health, critical, defeated);
                    },
                    skills::recoverFromPet);
            MinecraftServer.getGlobalEventHandler().addListener(CombatMob.AttackEvaded.class,
                    event -> {
                        pets.feature.ownerCombatDodge(event.player(), event.attacker());
                        telemetry.recordPlayerDodge(event.player(), event.attacker(), true);
                    });
            gatherings.enableMiningPreview(player -> {
                var session = sessions.gameplay(player);
                if (session == null || !AttackActions.canFight(player) || player.getOpenInventory() != null
                        || session.uncertainInventory || session.inventoryOperationPending()
                        || session.inventory.skillPending() || session.leaseId == null) return null;
                var state = session.character;
                long generation = session.characterGeneration;
                if (state == null || !api.hasCharacterRuntime(player.getUuid(), state.accountId(), session.leaseId)) return null;
                int held = player.getHeldSlot();
                var item = state.hotbar().get(held + 1);
                if (item == null || !item.matches(player.getInventory().getItemStack(held))) return null;
                var tool = state.combat().gatheringTool(held, item.instanceId(), java.util.concurrent.ThreadLocalRandom.current()::nextDouble);
                if (tool == null || session.character != state || session.characterGeneration != generation) return null;
                var effective = SkillBuffs.values(player, java.util.Map.of("GATHERING_LEVEL", (double) tool.level(),
                        "MINING_SPEED", (double) tool.miningDamage()));
                return new Gatherings.HeldTool(state.accountId(), session.connectionIdentity(), generation, item.id(), item.instanceId(),
                        tool.tag(), (int) Math.clamp(effective.get("GATHERING_LEVEL"), 0d, (double) Integer.MAX_VALUE),
                        (int) Math.clamp(Math.round(effective.get("MINING_SPEED")), 1L, Integer.MAX_VALUE));
            }, gatheringRewards::complete);
        };
        GameEvents.combatDisplay(combatDisplay);
        var stellaMessages = api.messages().withPackagedJapaneseFallback();
        var worldSpawnRing = dev.astralrecord.server.feature.world.WorldSpawnRing.register(worlds, stellaMessages);
        Predicate<Player> stellaPortalPack = player -> ServerResourcePack.javaStellaSeedPortalReady(player, packFeatures);
        stellaSeedWorlds = new StellaSeedWorlds(root, worlds, sessions, stellaMessages, stellaPortalPack,
                player -> ServerResourcePack.javaStellaMapTableReady(player, packFeatures)
                        || challengeBedrockPack.stellaMapTableReady(player),
                challengeBedrockPack::stellaMapTableV3Ready);
        stellaSeedChallenges = new StellaSeedChallenges(root, api::readMaster, worlds, sessions,
                stellaMessages, this::playerDefense, stellaPortalPack, stellaSeedTemplateWorlds::flushAreaToDisk);
        stellaSeedWorlds.connectChallenges(stellaSeedChallenges);
        stellaSeedWorlds.connectSettlement(economy);
        stellaSeedWorlds.connectMasterData(masters);
        stellaSeedChallenges.connectSettlement(economy);
        var stellaMap = new StellaCartography(stellaSeedWorlds, stellaSeedChallenges, sessions, masters, this::closeActionRing);
        stellaMap.register();
        stellaSeedPortals = new StellaSeedPortals(worlds, sessions, party, stellaSeedWorlds, stellaMessages, stellaPortalPack);
        StellaSeedCommands.register(stellaSeedWorlds, stellaSeedPortals, sessions, stellaMessages, adminAccess);
        new SpawnWorldMenus(worlds, sessions, api.messages())
                .enableStellaSeed(stellaSeedPortals::toggleForOwner, stellaSeedPortals::hasActiveGate)
                .register();
        GameEvents.worlds(worlds, userAccess, accounts, sessions, api);
        MinecraftServer.getGlobalEventHandler().addListener(PlayerDisconnectEvent.class, event -> {
            var player = event.getPlayer();
            var session = sessions.get(player);
            telemetry.recordLogout(player, session == null ? null : session.character);
            recentSkillWearCastSeqs.remove(player.getUuid());
            dps.clear(player.getUuid());
        });
        DiagnosticEffectCommands.register(sessions, api, adminAccess);
        GameEvents.connections(sessions, profiles, transfers, packs, adminAccess, userAccess, worlds);
        if (dynamicResourcePack != null) {
            // ベースパック（replace=true）の送信後にオーバーレイ（replace=false）を重ねる。
            MinecraftServer.getGlobalEventHandler().addListener(net.minestom.server.event.player.PlayerSpawnEvent.class, event -> {
                if (event.isFirstSpawn()) {
                    dynamicResourcePack.applyToPlayer(event.getPlayer());
                }
            });
        }
        adminAccess.start();
        new TabProfiles(sessions, masters, api.channelName(), afk,
                new TabAccountBenefits(api::loadAccountBenefits)).register();
        party.chatProfiles(player -> {
            var session = sessions.get(player);
            var character = session == null || session.joining || session.reloading || session.transferring
                    ? null : session.character;
            if (character == null) return null;
            var job = masters.snapshot().characterClass(character.classId());
            var tab = TabProfiles.PublicProfile.from(character, job, afk.isAfk(player));
            var display = job == null ? null
                    : LegacyComponentSerializer.legacyAmpersand().deserialize(tab.job().replace('§', '&'));
            return new PartyFeature.ChatProfile(character.name(), character.slotIndex(), display, tab.classLevel(),
                    tab.classLevelMax(), tab.afk(), tab.accountNameOnly());
        });
        var messagesWithFallback = api.messages().withPackagedJapaneseFallback();
        challenges = new ChallengeActions(root, api, masters, worlds, sessions, inventories, quests,
                party, adminAccess, channel.boosts, guide, afk,
                player -> ServerResourcePack.javaReceptionDisplayReady(player, packFeatures), messagesWithFallback);
        challenges.telemetry(telemetry);
        stellaSeedChallenges.onDefeat(challenges::stellaDefeated);
        party.challengePartyGuard(challenges::partyMutationBlocked);
        challenges.enableChallengeCountdownPack(packFeatures.challengeCountdown());
        challenges.enableChallengeCountdownBedrockPack(challengeBedrockPack::ready);
        challenges.enableChallengePanel(player -> ServerResourcePack.javaChallengePanelReady(player, packFeatures));
        challenges.enableCombatRewardPlaque(player -> ServerResourcePack.javaCombatRewardPlaqueReady(player, packFeatures));
        challenges.enableDungeonClearSound(player -> ServerResourcePack.javaDungeonClearSoundReady(player, packFeatures),
                challengeBedrockPack::dungeonClearReady);
        challenges.enableDungeonReturnPortal(player -> ServerResourcePack.javaDungeonReturnPortalReady(player, packFeatures));
        attacks.blockInteract((player, point) -> stellaMap.useTable(player, point, null)
                || challenges.attackDungeonBlock(player, point));
        skills.connectChallenges(challenges, stellaMap);
        challenges.onRevivalComplete(skills::refillAfterFieldDeath);
        challenges.onRestRecover(player -> skills.restoreFromNpc(player, "休息の場"));
        bundles.registerBlockInteraction();
        potions.registerBlockInteraction();
        nexusMenus.registerBlockInteraction();
        var fieldDeaths = new FieldDeathCountdown(sessions, worlds,
                player -> challenges.inChallenge(player)
                        || (stellaSeedChallenges != null && stellaSeedChallenges.inRun(player)),
                messagesWithFallback, System::nanoTime, skills::refillAfterFieldDeath)
                .partyCandidates(player -> party.members(player.getUuid()).stream()
                        .map(id -> MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(id))
                        .filter(java.util.Objects::nonNull)
                        .toList())
                .onAcceptedDeath(new FieldDeathExperienceActions(sessions, api::applyFieldDeathExperience)::start);
        skills.connectFieldDeaths(fieldDeaths);
        fieldDeaths.register();
        operations.flySpeedObserver((player, speed) -> BuilderSessionState.saveFlySpeed(player, speed, p -> {
            var session = sessions.get(p);
            if (session != null) sessions.scheduleSettingsSave(session, api, () -> {});
        }));
        profiles.profileReloadStarted(fieldDeaths::preserveOnCharacterReload);
        profiles.initialLogin(player -> {
            fieldDeaths.rejoin(player, () -> loginBonus.open(player));
            BuilderSessionState.restoreOnLogin(player, worlds, adminAccess);
        });
        GameEvents.doubleJump(sessions, skills);
        GameEvents.fieldCombat(afk);
        afk.registerNotices(player -> {
            var session = sessions.gameplay(player);
            return session == null ? null : session.language;
        }, messagesWithFallback);
        inventories.scheduleSaves();
        var durabilityReminders = inventories.scheduleDurabilityReminders();
        economy.scheduleRecovery();
        GameEvents.resourcePacks(sessions, inventories.menus, packs, api);
        GameCommands.menus(inventories.menus, quests.menus, navigation, trash);
        CharacterCommands.register(sessions, api, channel.boosts, navigation);
        LevelCommand.register(sessions, inventories, profiles, adminAccess, api);
        DiagnosticTestCommand.register(sessions, inventories, adminAccess, api.messages().withPackagedJapaneseFallback());
        NexusScriptureCommand.register(sessions, inventories, adminAccess, api.messages().withPackagedJapaneseFallback());
        StatusBuffCommands.register(sessions, api.messages().withPackagedJapaneseFallback(), adminAccess);
        MinecraftServer.getCommandManager().register(party.command(), pets.feature.command());
        GameCommands.registerPlayerCommand("guide", guide::open);
        var skillTreeTravel = SkillTreeRoute.register(worlds, sessions, api, api.messages().withPackagedJapaneseFallback(),
                tree == null ? null : tree::toggleOverview);
        var returnPolicy = new ReturnPolicy()
                .denyWhen(challenges::inChallenge)
                .allowFreeInstance(stellaSeedWorlds::isStellaSeed)
                .allowFreeInstance(worlds::isSkillTree)
                .allowFreeInstance(instance -> RecordVisits.WORLD.equals(worlds.id(instance)));
        var returnToBase = new ReturnToBaseActions(worlds, sessions, inventories, messagesWithFallback, returnPolicy);
        navigation.returnToBase(returnToBase::request);
        inventories.menus.warpDetails((player, language) -> {
            var session = sessions.get(player);
            int level = session != null && session.character != null ? session.character.level() : 1;
            return returnToBase.menuDetails(player, language, level);
        });
        var classSelection = new ClassSelectionActions(sessions, api, inventories,
                player -> profiles.load(player, sessions.get(player), false),
                player -> adminAccess.permissionError(player, "P_5061", "P_5062") == null);
        ClassChangeCommands.register(sessions, api.messages().withPackagedJapaneseFallback(), adminAccess, classSelection);
        NavigationNpcActions.register(worlds, sessions, skillTreeTravel, guide::open, displays::visitRecordWorld,
                classSelection::open, skills::restoreFromNpc);
        GameCommands.registerPlayerCommand("server-info", channel::show);
        UserManagementCommands.register(api, sessions, userAccess, adminAccess);
        AccountManagementCommands.register(root, accounts, sessions, profiles, adminAccess, api, masters);
        GameModeCommands.register(api, accounts, sessions, profiles, adminAccess);
        CommunicationCommands.register(sessions, api, telemetry::recordWhisper);
        ItemShareCommands.register(sessions, api, inventories.menus, telemetry::recordItemShare);
        ItemCommands.register(sessions, api, masters, inventories, petGrants, profiles, adminAccess, masterUpdates);
        currency.register();
        sell.register(adminAccess);
        shops.register();
        market.register(adminAccess);
        trade.register();
        storage.register(adminAccess);
        GameCommands.registerPlayerCommand("trash", trash::open, "g", "gomi");
        GameCommands.registerPlayerCommand("lobby", player -> transfers.returnToLobby(player, profiles, () -> {
            guide.finish(player);
            skills.interrupt(player);
        }));
        GameCommands.astral(sessions, navigation, profiles, worlds, api, this::npcStatus);
        MinecraftServer.getCommandManager().register(
                npcManagement.command(), dummies.command(),
                MobCommands.mob(mobs, api::worldPlacements,
                        worldAdmin, adminCharacter, adminAccess::runWorld, npcManagement.command(),
                        worlds::removeNpcEntities, worlds::npcSelectors, mobMessages, sessions::language),
                MobCommands.display(spawnerDisplays, worldAdmin, adminCharacter, adminAccess::runWorld,
                        mobMessages, sessions::language));

        var contentReload = new ContentReloadCommands(
                root, api, masters, mobs, challenges, dynamicContent, dynamicResourcePack);
        contentReload.register(adminAccess, messagesWithFallback);
        PerfCommands.register(perf, adminAccess, messagesWithFallback);
        BlockEntitySupport.registerPlacement();
        BlockReach.register(player -> gatherings.holdsAuthorizedPlacementTool(player)
                || challenges.hasDungeonBlockInReach(player) || stellaSeedWorlds.nearMapTable(player));
        var scheduler = MinecraftServer.getSchedulerManager();
        scheduler.buildShutdownTask(contentReload::close);
        scheduler.buildShutdownTask(spawnerDisplays::close);
        scheduler.buildShutdownTask(gatherings::close);
        scheduler.buildShutdownTask(npcManagement::close);
        scheduler.buildShutdownTask(dummies::close);
        scheduler.buildShutdownTask(placements::close);
        scheduler.buildShutdownTask(displays::close);
        scheduler.buildShutdownTask(returnToBase::close);
        scheduler.buildShutdownTask(worldSpawnRing::close);
        scheduler.buildShutdownTask(durabilityReminders::cancel);
        logStartupTime("ゲーム機能とコマンドの初期化が完了しました", gameplayStartedAt);
    }

    private Runnable preparePlacements(NpcManagement npcManagement, TrainingDummies dummies,
                                       Gatherings gatherings, DisplayCommands displays, JsonObject layout) throws IOException {
        var npcs = layout.getAsJsonArray("npcs");
        var snapshot = layout.getAsJsonObject("placementSnapshot");
        long revision = snapshot.get("revision").getAsLong();
        worlds.prepareNpcs(npcs);
        var applySpawnerPlacements = mobs.preparePlacementReload(snapshot);
        var publishNpcMetadata = npcManagement.prepareMetadata(layout);
        var applyDummies = dummies.prepareReload(snapshot);
        var applyGatherings = gatherings.prepareReload(snapshot);
        var applyDisplays = displays.prepareReload(snapshot);
        return () -> {
            mobs.checkPlacementRevision(revision);
            worlds.replaceNpcs(revision, npcs);
            applySpawnerPlacements.run();
            publishNpcMetadata.run();
            applyDummies.run();
            applyGatherings.run();
            applyDisplays.run();
        };
    }

    private void closeActionRing(Player player) { skills.closeActionRing(player); }

    private void detachSkills(Player player) { skills.forget(player); }

    private void readySkills(Player player) {
        var session = sessions.get(player);
        if (session != null) skills.reload(player, session, session.character);
    }

    public void run(MinecraftServer server, String address, int port, long startupStartedAt) throws IOException {
        long listenerStartedAt = System.nanoTime();
        tickMetrics.register();
        sessions.activity.start(api);
        telemetry.start();
        perf.start();
        MinecraftServer.getSchedulerManager().buildShutdownTask(perf::close);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            perf.close();
            telemetry.close();
        }, "astral-telemetry-shutdown"));
        try {
        startGameplaySubsystems.run();
        server.start(address, port);
        int boundPort = MinecraftServer.getServer().getPort();
        logStartupTime("待受を開始しました　アドレス " + address + " / ポート " + boundPort, listenerStartedAt);

        long servicesStartedAt = System.nanoTime();
        mobs.start();
        chunkUnloader.start();
        spawnerDisplays.start();
        channel.boosts.start();
        var scheduler = MinecraftServer.getSchedulerManager();
        scheduler.buildShutdownTask(chunkUnloader::close);
        scheduler.buildShutdownTask(sessions.activity::stop);
        scheduler.buildShutdownTask(sessions::stopPlayTime);
        scheduler.buildShutdownTask(mobs::close);
        scheduler.buildShutdownTask(channel.boosts::close);
        var reminderInterval = TaskSchedule.tick(GUIDE_REMINDER_TICKS);
        var reminders = scheduler.buildTask(() -> guide.sendReminders(guideHasPackHud))
                .delay(reminderInterval).repeat(reminderInterval).schedule();
        scheduler.buildShutdownTask(reminders::cancel);
        var follow = scheduler.buildTask(Perf.section("pet.tick").wrap(pets.feature::tick))
                .repeat(TaskSchedule.nextTick()).schedule();
        scheduler.buildShutdownTask(() -> {
            follow.cancel();
            pets.feature.close();
        });
        try {
            api.startCharacterRuntime();
        } catch (Exception unavailable) {
            ServerExceptions.report("DevServer#startCharacterRuntime", unavailable);
            System.err.println("Devの保存セッションの初期化に失敗しました。設定を確認してください。参加は受け付けません。");
        }
        sessions.startPlayTime();
        if (!api.developmentServer()) {
            market.startWebPurchasePolling();
            startWebServerBoostPurchases();
        }
        challenges.start();
        masterUpdates.execute(ServerExceptions.guarded(
                "DevServer#refreshReminderDefinitions", guide::refreshReminderDefinitions));
        masterUpdates.scheduleWithFixedDelay(ServerExceptions.guarded("DevServer#masterUpdates", () -> {
            operations.refreshMastersIfChanged();
            guide.refreshReminderDefinitions();
        }), 30, 30, TimeUnit.SECONDS);
        logStartupTime("運用サービスの起動処理にかかった時間", servicesStartedAt);
        System.out.println(npcStatusPlain("ja"));
        System.out.println(masterStatus());
        logStartupTime(api.characterRuntimeReady() ? "Dev 起動完了　所要時間"
                : "Dev の参加受付は準備中です。保存セッションは未確立です　起動処理の所要時間", startupStartedAt);
        readConsole();
        } finally {
            perf.close();
            telemetry.close();
        }
    }

    private void startWebServerBoostPurchases() {
        WebPaidPurchaseActions worker = null;
        try {
            worker = new WebPaidPurchaseActions(api, api.serverId(), api.webAstraldBootId(), sessions,
                    economy, channel.boosts, 4, 4096);
            var purchases = worker;
            var scheduler = MinecraftServer.getSchedulerManager();
            var schedule = scheduler.buildTask(() -> {
                if (sessions.draining()) {
                    api.setWebServerBoostProcessorReady(false);
                    return;
                }
                purchases.poll();
            }).delay(TaskSchedule.seconds(5)).repeat(TaskSchedule.seconds(5)).schedule();
            scheduler.buildShutdownTask(() -> {
                api.setWebServerBoostProcessorReady(false);
                schedule.cancel();
                purchases.close();
            });
            api.setWebServerBoostProcessorReady(true);
        } catch (IOException | RuntimeException unavailable) {
            api.setWebServerBoostProcessorReady(false);
            if (worker != null) worker.close();
            ServerExceptions.report("DevServer#startWebServerBoostPurchases", unavailable);
            System.err.println("Webサーバーブースト購入の保留処理を開始できません。決済は実行しません。");
        }
    }

    private static void logStartupTime(String message, long startedAt) {
        double seconds = (System.nanoTime() - startedAt) / 1_000_000_000.0;
        System.out.printf(Locale.ROOT, "[起動] %s（%.3f 秒）%n", message, seconds);
    }

    private boolean isCombatPlayer(Player player) {
        return sessions.gameplay(player) != null;
    }

    private java.util.Map<String, Double> mobConditionStats(Player player) {
        return skills.conditionStats(player);
    }

    private CombatDefense playerDefense(Player player) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        return character == null ? CombatDefense.NONE : skills.defense(player, character.combat().defense(player.getHeldSlot()));
    }

    private String masterStatus() {
        var s = masters.snapshot();
        return "マスター "
                + s.revision()
                + "　職業 "
                + s.classCount()
                + "、アイテム "
                + s.itemCount()
                + "、スキル "
                + s.skillCount()
                + "、クエスト "
                + s.questCount()
                + "、掲示板 "
                + s.boardCount();
    }

    private String npcStatus(String language) {
        return api.message(language, "npc_status")
                .replace("{definitions}", Integer.toString(worlds.npcPlacementCount()))
                .replace("{visible}", Integer.toString(worlds.npcCount()));
    }

    private String npcStatusPlain(String language) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(dev.astralrecord.server.shared.text.MessageCatalog.legacy(npcStatus(language)));
    }

    private void readConsole() throws IOException {
        BufferedReader input =
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = input.readLine()) != null) {
            String commandText = line.strip();
            if (commandText.startsWith("/")) commandText = commandText.substring(1);
            String commandName = commandText.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
            if (commandName.equals("item") || commandName.equals("enhance") || commandName.equals("boss")
                    || commandName.equals("class") || commandName.equals("testskilltree")) {
                String command = commandText;
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    var manager = MinecraftServer.getCommandManager();
                    manager.execute(manager.getConsoleSender(), command);
                });
                continue;
            }
            if (CONSOLE_COMMANDS.contains(commandName)) {
                var manager = MinecraftServer.getCommandManager();
                manager.execute(manager.getConsoleSender(), commandText);
                continue;
            }
            switch (line.strip().toLowerCase(Locale.ROOT)) {
                case "stop", "/stop" -> {
                    ShutdownSequence.Result result;
                    try {
                        result = ShutdownSequence.attempt(challenges, () -> {
                            api.setWebServerBoostProcessorReady(false);
                            transfers.prepareShutdown();
                        }, Duration.ofSeconds(30));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IOException("挑戦会場の回収待機が中断しました", interrupted);
                    }
                    if (result == ShutdownSequence.Result.HELD_CHALLENGES) {
                        System.err.println("挑戦会場を回収中のため停止を保留しました。");
                        continue;
                    }
                    api.setWebServerBoostProcessorReady(false);
                    if (stellaSeedChallenges != null) stellaSeedChallenges.close();
                    if (stellaSeedPortals != null) stellaSeedPortals.close();
                    if (stellaSeedWorlds != null) stellaSeedWorlds.close();
                    if (dynamicResourcePack != null) dynamicResourcePack.close();
                    if (dynamicContent != null) dynamicContent.close();
                    operations.close();
                    market.shutdown();
                    masterUpdates.shutdownNow();
                    MinecraftServer.stopCleanly();
                    try {
                        sessions.shutdown(transfers::endSession);
                    } finally {
                        telemetry.close();
                        api.stopCharacterRuntime();
                    }
                    return;
                }
                case "npcs", "astral npcs", "/astral npcs" -> System.out.println(npcStatusPlain("ja"));
                case "masters" -> System.out.println(masterStatus());
                case "scripts status" -> {
                    if (dynamicContent != null && dynamicContent.current() != null) {
                        var gen = dynamicContent.current();
                        System.out.printf("dynamic_ts generation=%s skills=%d mobs=%d bosses=%d%n",
                                gen.fingerprint().substring(0, 8),
                                gen.ids(dev.astralrecord.server.infrastructure.scripting.ScriptRegistry.Kind.SKILL).size(),
                                gen.ids(dev.astralrecord.server.infrastructure.scripting.ScriptRegistry.Kind.MOB).size(),
                                gen.ids(dev.astralrecord.server.infrastructure.scripting.ScriptRegistry.Kind.BOSS).size());
                    } else {
                        System.out.println("dynamic_ts inactive");
                    }
                }
                default -> {
                    if (line.startsWith("hotswap ")) {
                        try {
                            DevHotSwap.apply(root, UUID.fromString(line.substring(8).strip()));
                        } catch (Exception failed) {
                            System.err.println(
                                    "ホットスワップ要求が失敗しました　" + failed.getClass().getSimpleName());
                        }
                    } else System.out.println("使用可能なコマンド　npcs、masters、masterdata reload、content reload [all|skill|master|pack]、content status、scripts status、worldplacements reload、uuid、web login、item、enhance、flyspeed、adminmessage、user、uperm、ban、whitelist（wl）、account、am、level、exp、class、testskilltree、boss instances、stop");
                }
            }
        }
    }
}
