package io.github.maaasu.astralRecord.core;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.builder.command.BuilderCommand;
import io.github.maaasu.astralRecord.feature.builder.command.BuilderTabCompleter;
import io.github.maaasu.astralRecord.feature.builder.gui.BuilderGui;
import io.github.maaasu.astralRecord.core.command.MasterDataCommand;
import io.github.maaasu.astralRecord.feature.account.command.AccountCommand;
import io.github.maaasu.astralRecord.feature.account.command.AccountCloneCommand;
import io.github.maaasu.astralRecord.feature.account.command.AccountDeleteCommand;
import io.github.maaasu.astralRecord.feature.account.command.AccountModeCommand;
import io.github.maaasu.astralRecord.feature.account.command.AccountModeTabCompleter;
import io.github.maaasu.astralRecord.feature.account.command.AccountSwitchCommand;
import io.github.maaasu.astralRecord.feature.account.command.AccountTabCompleter;
import io.github.maaasu.astralRecord.feature.account.command.LevelCommand;
import io.github.maaasu.astralRecord.feature.account.command.ExpCommand;
import io.github.maaasu.astralRecord.feature.account.command.ExpTabCompleter;
import io.github.maaasu.astralRecord.feature.account.command.LevelTabCompleter;
import io.github.maaasu.astralRecord.feature.boss.command.BossCommand;
import io.github.maaasu.astralRecord.feature.boss.command.BossTabCompleter;
import io.github.maaasu.astralRecord.feature.currency.command.CurrencyCommand;
import io.github.maaasu.astralRecord.feature.dungeon.command.DungeonCommand;
import io.github.maaasu.astralRecord.feature.dungeon.command.DungeonDropCommand;
import io.github.maaasu.astralRecord.feature.gathering.command.GatheringCommand;
import io.github.maaasu.astralRecord.feature.gathering.command.GatheringTabCompleter;
import io.github.maaasu.astralRecord.feature.gathering.service.GatheringService;
import io.github.maaasu.astralRecord.feature.gathering.spawner.service.GatheringSpawnerService;
import io.github.maaasu.astralRecord.feature.guide.command.GuideCommand;
import io.github.maaasu.astralRecord.feature.hud.command.AdminMessageCommand;
import io.github.maaasu.astralRecord.feature.hud.service.AdminMessageBossBarService;
import io.github.maaasu.astralRecord.feature.inventory.command.InventoryCommand;
import io.github.maaasu.astralRecord.feature.inventory.command.InventoryTabCompleter;
import io.github.maaasu.astralRecord.feature.item.command.ItemCommand;
import io.github.maaasu.astralRecord.feature.item.command.EnhanceCommand;
import io.github.maaasu.astralRecord.feature.item.command.EnhanceTabCompleter;
import io.github.maaasu.astralRecord.feature.item.command.ItemChatShareCommand;
import io.github.maaasu.astralRecord.feature.item.command.ItemChatShareTabCompleter;
import io.github.maaasu.astralRecord.feature.item.command.ItemTabCompleter;
import io.github.maaasu.astralRecord.feature.item.service.ItemChatShareService;
import io.github.maaasu.astralRecord.feature.item.service.ItemEnhanceService;
import io.github.maaasu.astralRecord.feature.item.service.ItemService;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.market.command.MarketCommand;
import io.github.maaasu.astralRecord.feature.menu.command.MenuCommand;
import io.github.maaasu.astralRecord.feature.menu.command.PlayerInfoCommand;
import io.github.maaasu.astralRecord.feature.menu.command.PlayerInfoTabCompleter;
import io.github.maaasu.astralRecord.feature.menu.command.TrashCommand;
import io.github.maaasu.astralRecord.feature.mob.command.MobCommand;
import io.github.maaasu.astralRecord.feature.mob.command.MobSpawnerDisplayCommand;
import io.github.maaasu.astralRecord.feature.mob.command.MobSpawnerDisplayTabCompleter;
import io.github.maaasu.astralRecord.feature.mob.command.MobTabCompleter;
import io.github.maaasu.astralRecord.feature.mob.command.NpcCommand;
import io.github.maaasu.astralRecord.feature.mob.command.NpcTabCompleter;
import io.github.maaasu.astralRecord.feature.mob.service.MobService;
import io.github.maaasu.astralRecord.feature.mob.service.NpcPlacementService;
import io.github.maaasu.astralRecord.feature.spawner.service.MobSpawnerService;
import io.github.maaasu.astralRecord.feature.party.command.PartyCommand;
import io.github.maaasu.astralRecord.feature.party.command.PartyTabCompleter;
import io.github.maaasu.astralRecord.feature.particle.command.ParticleCommand;
import io.github.maaasu.astralRecord.feature.particle.command.ParticleTabCompleter;
import io.github.maaasu.astralRecord.feature.playersetting.command.PlayerSettingCommand;
import io.github.maaasu.astralRecord.feature.playersetting.command.PlayerSettingTabCompleter;
import io.github.maaasu.astralRecord.feature.player.command.CreativeFlySpeedCommand;
import io.github.maaasu.astralRecord.feature.player.command.DirectMessageCommand;
import io.github.maaasu.astralRecord.feature.player.command.DirectMessageTabCompleter;
import io.github.maaasu.astralRecord.feature.player.command.UuidCommand;
import io.github.maaasu.astralRecord.feature.player.command.UuidTabCompleter;
import io.github.maaasu.astralRecord.feature.playerclass.command.ClassCommand;
import io.github.maaasu.astralRecord.feature.playerclass.command.ClassTabCompleter;
import io.github.maaasu.astralRecord.feature.quest.command.QuestCommand;
import io.github.maaasu.astralRecord.feature.skill.command.SkillCommand;
import io.github.maaasu.astralRecord.feature.skilltree.command.SkillTreeCommand;
import io.github.maaasu.astralRecord.feature.skilltree.command.SkillTreeTabCompleter;
import io.github.maaasu.astralRecord.feature.skilltree.service.SkillTreeService;
import io.github.maaasu.astralRecord.feature.sell.command.SellCommand;
import io.github.maaasu.astralRecord.feature.shop.command.ShopCommand;
import io.github.maaasu.astralRecord.feature.shop.command.ShopTabCompleter;
import io.github.maaasu.astralRecord.feature.sound.command.SoundCommand;
import io.github.maaasu.astralRecord.feature.sound.command.SoundTabCompleter;
import io.github.maaasu.astralRecord.feature.storage.command.StorageCommand;
import io.github.maaasu.astralRecord.feature.status.command.StatusCommand;
import io.github.maaasu.astralRecord.feature.status.command.StatusBuffCommand;
import io.github.maaasu.astralRecord.feature.status.command.StatusBuffTabCompleter;
import io.github.maaasu.astralRecord.feature.status.command.StatusTabCompleter;
import io.github.maaasu.astralRecord.feature.textdisplay.command.TextDisplayCommand;
import io.github.maaasu.astralRecord.feature.textdisplay.command.TextDisplayTabCompleter;
import io.github.maaasu.astralRecord.feature.textdisplay.service.TextDisplayPlacementService;
import io.github.maaasu.astralRecord.feature.serverrecord.command.ServerRecordCommand;
import io.github.maaasu.astralRecord.feature.serverrecord.command.ServerRecordTabCompleter;
import io.github.maaasu.astralRecord.feature.serverrecord.service.ServerRecordDisplayService;
import io.github.maaasu.astralRecord.feature.serverrecord.service.ServerRecordWorldService;
import io.github.maaasu.astralRecord.feature.teleporter.command.TeleporterCommand;
import io.github.maaasu.astralRecord.feature.worldplacement.command.WorldPlacementCommand;
import io.github.maaasu.astralRecord.feature.worldplacement.repository.WorldPlacementRepository;
import io.github.maaasu.astralRecord.feature.teleporter.command.TeleporterTabCompleter;
import io.github.maaasu.astralRecord.feature.teleporter.service.TeleporterService;
import io.github.maaasu.astralRecord.feature.trade.command.SendCommand;
import io.github.maaasu.astralRecord.feature.trainingdummy.command.TrainingDummyCommand;
import io.github.maaasu.astralRecord.feature.trainingdummy.command.TrainingDummyTabCompleter;
import io.github.maaasu.astralRecord.feature.trainingdummy.gui.TrainingDummyGui;
import io.github.maaasu.astralRecord.feature.trainingdummy.service.TrainingDummyService;
import io.github.maaasu.astralRecord.feature.trade.command.SendTabCompleter;
import io.github.maaasu.astralRecord.feature.user.command.UserCommand;
import io.github.maaasu.astralRecord.feature.user.command.BanCommand;
import io.github.maaasu.astralRecord.feature.user.command.BanTabCompleter;
import io.github.maaasu.astralRecord.feature.user.command.UserPermissionCommand;
import io.github.maaasu.astralRecord.feature.user.command.UserPermissionTabCompleter;
import io.github.maaasu.astralRecord.feature.user.command.UserTabCompleter;
import io.github.maaasu.astralRecord.feature.webauth.command.WebAuthCommand;
import io.github.maaasu.astralRecord.feature.webauth.repository.WebAuthRepository;
import io.github.maaasu.astralRecord.feature.webauth.service.WebAuthService;
import io.github.maaasu.astralRecord.feature.whitelist.command.WhitelistCommand;
import io.github.maaasu.astralRecord.feature.whitelist.command.WhitelistTabCompleter;
import io.github.maaasu.astralRecord.feature.whitelist.service.WhitelistService;
import io.github.maaasu.astralRecord.feature.world.command.WorldCommand;
import io.github.maaasu.astralRecord.feature.world.command.AdminWorldTeleportItemCommand;
import io.github.maaasu.astralRecord.feature.world.command.InstanceTeleportCommand;
import io.github.maaasu.astralRecord.feature.world.command.WorldTabCompleter;
import io.github.maaasu.astralRecord.feature.world.command.WorldTeleportCommand;
import io.github.maaasu.astralRecord.feature.world.command.WorldTeleportTabCompleter;
import io.github.maaasu.astralRecord.feature.world.service.AdminWorldTeleportItemService;
import io.github.maaasu.astralRecord.feature.world.service.WorldService;
import io.github.maaasu.astralRecord.feature.world.model.InstanceTeleportFilter;
import io.github.maaasu.astralRecord.infrastructure.command.CommandManager;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.github.maaasu.astralRecord.test.SkillTreeSpawnCheckCommand;
import io.github.maaasu.astralRecord.test.SkillTreeSpawnCheckTabCompleter;
import io.github.maaasu.astralRecord.test.TestCommand;
import io.github.maaasu.astralRecord.feature.network.command.LobbyCommand;
import io.github.maaasu.astralRecord.feature.channelboost.ServerInfoCommand;

import org.bukkit.entity.Player;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Registers plugin commands before {@link CommandManager#initialize(AstralRecord)} runs.
 */
public class CommandRegister {
    private final ItemService itemService;
    private final ItemStackFactory itemStackFactory;
    private final MobService mobService;
    private final MobSpawnerService spawnerService;
    private final NpcPlacementService npcPlacementService;
    private final WorldService worldService;
    private final AdminWorldTeleportItemService adminWorldTeleportItemService;
    private final Consumer<Player> openAdminWorldGui;
    private final SkillTreeService skillTreeService;
    private final GatheringService gatheringService;
    private final GatheringSpawnerService gatheringSpawnerService;
    private final TextDisplayPlacementService textDisplayPlacementService;
    private final ServerRecordDisplayService serverRecordDisplayService;
    private final ServerRecordWorldService serverRecordWorldService;
    private final TeleporterService teleporterService;
    private final WorldPlacementRepository worldPlacementRepository;
    private final TrainingDummyService trainingDummyService;
    private final TrainingDummyGui trainingDummyGui;
    private final AdminMessageBossBarService adminMessageBossBarService;
    private final Supplier<ParticleDisplayService> particleDisplayServiceSupplier;
    private final AccountCommand accountCommand;
    private final BuilderGui builderGui;

    /**
     * 各機能のコマンドを構築し、CommandManagerの初期化前に登録します。
     * @param itemService アイテムサービス
     * @param itemStackFactory アイテム生成処理
     * @param mobService Mobサービス
     * @param spawnerService Mobスポナーサービス
     * @param npcPlacementService NPC配置サービス
     * @param worldService ワールドサービス
     * @param adminWorldTeleportItemService 管理者用転送アイテムサービス
     * @param openAdminWorldGui 初期化後に管理者用ワールド GUI を開く処理
     * @param skillTreeService スキルツリーサービス
     * @param gatheringService 採集サービス
     * @param gatheringSpawnerService 採集スポナーサービス
     * @param textDisplayPlacementService 表示文字の配置サービス
     * @param serverRecordDisplayService ランキング表示管理
     * @param serverRecordWorldService ランキング閲覧ワールドへの入退場
     * @param teleporterService ウェイストーンサービス
     * @param worldPlacementRepository 配置 API リポジトリ
     * @param trainingDummyService カカシサービス
     * @param trainingDummyGui カカシ調整GUI
     * @param adminMessageBossBarService 管理者告知サービス
     * @param particleDisplayServiceSupplier 初期化後のパーティクルサービス取得先
     * @param builderGui プレイヤー自身のWorldEdit建築GUI
     */
    public CommandRegister(
            ItemService itemService,
            ItemStackFactory itemStackFactory,
            MobService mobService,
            MobSpawnerService spawnerService,
            NpcPlacementService npcPlacementService,
            WorldService worldService,
            AdminWorldTeleportItemService adminWorldTeleportItemService,
            Consumer<Player> openAdminWorldGui,
            SkillTreeService skillTreeService,
            GatheringService gatheringService,
            GatheringSpawnerService gatheringSpawnerService,
            TextDisplayPlacementService textDisplayPlacementService,
            ServerRecordDisplayService serverRecordDisplayService,
            ServerRecordWorldService serverRecordWorldService,
            TeleporterService teleporterService,
            WorldPlacementRepository worldPlacementRepository,
            TrainingDummyService trainingDummyService,
            TrainingDummyGui trainingDummyGui,
            AdminMessageBossBarService adminMessageBossBarService,
            Supplier<ParticleDisplayService> particleDisplayServiceSupplier,
            BuilderGui builderGui
    ) {
        this.itemService = itemService;
        this.itemStackFactory = itemStackFactory;
        this.mobService = mobService;
        this.spawnerService = spawnerService;
        this.npcPlacementService = npcPlacementService;
        this.worldService = worldService;
        this.adminWorldTeleportItemService = adminWorldTeleportItemService;
        this.openAdminWorldGui = openAdminWorldGui;
        this.skillTreeService = skillTreeService;
        this.gatheringService = gatheringService;
        this.gatheringSpawnerService = gatheringSpawnerService;
        this.textDisplayPlacementService = textDisplayPlacementService;
        this.serverRecordDisplayService = serverRecordDisplayService;
        this.serverRecordWorldService = serverRecordWorldService;
        this.teleporterService = teleporterService;
        this.worldPlacementRepository = worldPlacementRepository;
        this.trainingDummyService = trainingDummyService;
        this.trainingDummyGui = trainingDummyGui;
        this.adminMessageBossBarService = adminMessageBossBarService;
        this.particleDisplayServiceSupplier = particleDisplayServiceSupplier;
        this.accountCommand = new AccountCommand();
        this.builderGui = builderGui;
        registerCommand();
    }

    /**
     * アカウント削除コマンドのイベントハンドラを取得します。
     *
     * @return コマンド登録時に生成したアカウント削除コマンド
     */
    public AccountDeleteCommand getAccountDeleteCommand() {
        return accountCommand.getDeleteCommand();
    }

    /**
     * アカウント切替コマンドのイベントハンドラを取得します。
     *
     * @return コマンド登録時に生成したアカウント切替コマンド
     */
    public AccountSwitchCommand getAccountSwitchCommand() {
        return accountCommand.getSwitchCommand();
    }

    /**
     * 複製中の操作凍結を管理するイベントハンドラを取得します。
     * @return 登録済みアカウント複製コマンド
     */
    public AccountCloneCommand getAccountCloneCommand() {
        return accountCommand.getCloneCommand();
    }

    /** CommandManagerの初期化前に、機能コマンドと別名を登録します。 */
    public final void registerCommand() {
        CommandManager cm = CommandManager.getInstance();

        cm.registerCommand("status", new StatusCommand(), new StatusTabCompleter());
        cm.registerCommand("statusbuff", new StatusBuffCommand(), new StatusBuffTabCompleter());
        cm.registerCommand("inventory", new InventoryCommand(), new InventoryTabCompleter());
        cm.registerCommand("menu", new MenuCommand());
        cm.registerCommand("guide", new GuideCommand());
        PlayerInfoCommand playerInfoCommand = new PlayerInfoCommand();
        cm.registerCommand("player", playerInfoCommand, new PlayerInfoTabCompleter());
        cm.registerCommand(
            "pi",
            new PlayerInfoCommand("pi", "/pi [<playerName>]", true),
            new PlayerInfoTabCompleter(true)
        );
        TrashCommand trashCommand = new TrashCommand();
        cm.registerCommand("trash", trashCommand);
        cm.registerCommand("g", trashCommand);
        cm.registerCommand("gomi", trashCommand);
        CurrencyCommand currencyCommand = new CurrencyCommand();
        cm.registerCommand("currency", currencyCommand);
        cm.registerCommand("c", currencyCommand);
        cm.registerCommand("gold", currencyCommand);
        cm.registerCommand("sell", new SellCommand());
        cm.registerCommand("pet", new io.github.maaasu.astralRecord.feature.pet.command.PetCommand(),
            new io.github.maaasu.astralRecord.feature.pet.command.PetTabCompleter());
        cm.registerCommand("storage", new StorageCommand());
        cm.registerCommand("item", new ItemCommand(itemService), new ItemTabCompleter(itemService));
        ItemChatShareService itemChatShareService = new ItemChatShareService();
        ItemChatShareCommand itemChatShareCommand = new ItemChatShareCommand(itemChatShareService);
        ItemChatShareTabCompleter itemChatShareTabCompleter = new ItemChatShareTabCompleter(itemChatShareService);
        cm.registerCommand("showitem", itemChatShareCommand, itemChatShareTabCompleter);
        cm.registerCommand("si", itemChatShareCommand, itemChatShareTabCompleter);
        ItemEnhanceService itemEnhanceService = new ItemEnhanceService(
            itemService, AstralRecord.getInstance().getInventoryService(), itemChatShareService);
        cm.registerCommand("enhance", new EnhanceCommand(itemEnhanceService, AstralRecord.getInstance().getInventoryService()),
            new EnhanceTabCompleter(itemEnhanceService));
        NpcCommand npcCommand = new NpcCommand(AstralRecord.getInstance(), mobService, spawnerService,
            npcPlacementService, worldPlacementRepository);
        NpcTabCompleter npcTabCompleter = new NpcTabCompleter(mobService, npcPlacementService);
        cm.registerCommand("mob", new MobCommand(mobService, spawnerService, npcCommand),
            new MobTabCompleter(mobService, spawnerService, npcTabCompleter));
        cm.registerCommand("npc", npcCommand, npcTabCompleter);
        cm.registerCommand("mobspawnerdisplay", new MobSpawnerDisplayCommand(spawnerService, gatheringSpawnerService), new MobSpawnerDisplayTabCompleter(spawnerService));
        cm.registerCommand("dummy", new TrainingDummyCommand(trainingDummyService, trainingDummyGui), new TrainingDummyTabCompleter(trainingDummyService));
        cm.registerCommand("gathering", new GatheringCommand(gatheringService, gatheringSpawnerService), new GatheringTabCompleter(gatheringService, gatheringSpawnerService));
        WorldCommand worldCommand = new WorldCommand(worldService, openAdminWorldGui);
        cm.registerCommand("world", worldCommand, new WorldTabCompleter(worldService));
        cm.registerCommand("wtp", new WorldTeleportCommand(worldCommand), new WorldTeleportTabCompleter(worldService));
        cm.registerCommand("adminitem", new AdminWorldTeleportItemCommand(adminWorldTeleportItemService));
        BuilderCommand builderCommand = new BuilderCommand(builderGui);
        BuilderTabCompleter builderTabCompleter = new BuilderTabCompleter(builderGui);
        cm.registerCommand("builder", builderCommand, builderTabCompleter);
        cm.registerCommand("bg", builderCommand, builderTabCompleter);
        cm.registerCommand("boss", new BossCommand(), new BossTabCompleter());
        cm.registerCommand("dungeon", new DungeonCommand());
        cm.registerCommand("defense", new io.github.maaasu.astralRecord.feature.defense.DefenseCommand(
            AstralRecord.getInstance().getDefenseService()));
        cm.registerCommand("bosstp", new InstanceTeleportCommand("bosstp", InstanceTeleportFilter.BOSS));
        cm.registerCommand("dungeontp", new InstanceTeleportCommand("dungeontp", InstanceTeleportFilter.DUNGEON));
        cm.registerCommand("instancetp", new InstanceTeleportCommand("instancetp", InstanceTeleportFilter.ALL));
        cm.registerCommand("drop", new DungeonDropCommand());
        cm.registerCommand("user", new UserCommand(), new UserTabCompleter());
        cm.registerCommand(
                "ban",
                new BanCommand(null),
                new BanTabCompleter(null)
        );
        cm.registerCommand("uperm", new UserPermissionCommand("uperm", "/uperm <permission> [<player|uuid>]"), new UserPermissionTabCompleter());
        cm.registerCommand("account", accountCommand, new AccountTabCompleter());
        cm.registerCommand("level", new LevelCommand(), new LevelTabCompleter());
        cm.registerCommand("exp", new ExpCommand(), new ExpTabCompleter());
        cm.registerCommand("flyspeed", new CreativeFlySpeedCommand());
        cm.registerCommand("am", new AccountModeCommand("am", "/am <mode> [<player|accountUuid>]"), new AccountModeTabCompleter());
        cm.registerCommand("setting", new PlayerSettingCommand(), new PlayerSettingTabCompleter());
        cm.registerCommand("message", new DirectMessageCommand(), new DirectMessageTabCompleter());
        cm.registerCommand("uuid", new UuidCommand(), new UuidTabCompleter());
        AdminMessageCommand adminMessageCommand = new AdminMessageCommand(adminMessageBossBarService);
        cm.registerCommand("adminmessage", adminMessageCommand);
        cm.registerCommand("adminmsg", adminMessageCommand);
        cm.registerCommand("class", new ClassCommand(), new ClassTabCompleter());
        cm.registerCommand("skill", new SkillCommand());
        cm.registerCommand("skilltree", new SkillTreeCommand(skillTreeService), new SkillTreeTabCompleter());
        PartyCommand partyCommand = new PartyCommand();
        PartyTabCompleter partyTabCompleter = new PartyTabCompleter();
        cm.registerCommand("party", partyCommand, partyTabCompleter);
        cm.registerCommand("pt", partyCommand, partyTabCompleter);
        ParticleCommand particleCommand = new ParticleCommand(AstralRecord.getInstance(), particleDisplayServiceSupplier);
        ParticleTabCompleter particleTabCompleter = new ParticleTabCompleter();
        cm.registerCommand("particle", particleCommand, particleTabCompleter);
        cm.registerCommand("p", particleCommand, particleTabCompleter);
        cm.registerCommand("sound", new SoundCommand(), new SoundTabCompleter());
        cm.registerCommand("send", new SendCommand(), new SendTabCompleter());
        cm.registerCommand("shop", new ShopCommand(), new ShopTabCompleter());
        cm.registerCommand("market", new MarketCommand());
        cm.registerCommand("quest", new QuestCommand());
        cm.registerCommand("web", new WebAuthCommand(new WebAuthService(new WebAuthRepository())));
        cm.registerCommand("textdisplay", new TextDisplayCommand(textDisplayPlacementService), new TextDisplayTabCompleter(textDisplayPlacementService));
        cm.registerCommand("serverrecord", new ServerRecordCommand(serverRecordDisplayService, serverRecordWorldService), new ServerRecordTabCompleter(serverRecordDisplayService));
        cm.registerCommand("teleporter", new TeleporterCommand(AstralRecord.getInstance(), teleporterService,
            worldPlacementRepository), new TeleporterTabCompleter(teleporterService));
        cm.registerCommand("test", new TestCommand(mobService));
        cm.registerCommand("testskilltree", new SkillTreeSpawnCheckCommand(), new SkillTreeSpawnCheckTabCompleter());
        cm.registerCommand("masterdata", new MasterDataCommand(AstralRecord.getInstance()));
        cm.registerCommand("worldplacements", new WorldPlacementCommand(AstralRecord.getInstance()));
        cm.registerCommand("lobby", new LobbyCommand());
        cm.registerCommand("server-info", new ServerInfoCommand());
        WhitelistCommand whitelistCommand = new WhitelistCommand(
            WhitelistService.getInstance(),
            AstralRecord.getInstance().getUserService()
        );
        WhitelistTabCompleter whitelistTabCompleter = new WhitelistTabCompleter();
        cm.registerCommand("whitelist", whitelistCommand, whitelistTabCompleter);
        cm.registerCommand("wl", whitelistCommand, whitelistTabCompleter);
    }
}
