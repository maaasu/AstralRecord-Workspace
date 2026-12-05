package dev.astralrecord.dev2.core;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.feature.combat.CombatDefense;
import dev.astralrecord.dev2.feature.login.LoginPresentation;
import dev.astralrecord.dev2.feature.mob.CombatMob;
import dev.astralrecord.dev2.feature.mob.CombatMobs;
import dev.astralrecord.dev2.feature.network.TickMetricsPublisher;
import dev.astralrecord.dev2.feature.user.UserAccess;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.api.AccountManagementApi;
import dev.astralrecord.dev2.infrastructure.api.AstralApi;
import dev.astralrecord.dev2.infrastructure.hotswap.Dev2HotSwap;
import dev.astralrecord.dev2.infrastructure.master.MasterData;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;

/** 起動時に各機能を組み立て、コンソールとサーバー全体のライフサイクルを管理する。 */
public final class Dev2Server {
    private static final Set<String> CONSOLE_COMMANDS =
            Set.of("uuid", "web", "user", "uperm", "ban", "whitelist", "wl", "account", "am");
    private final Path root;
    private final AstralApi api;
    private final MasterData masters;
    private final Worlds worlds;
    private final CombatMobs mobs;
    private final int placementCount;
    private final PlayerSessions sessions = new PlayerSessions();
    private final LobbyTransfers transfers;
    private final OperationalCommands operations;
    private final ScheduledExecutorService masterUpdates =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().name("astral-master-refresh").daemon(true).factory());

    public Dev2Server(Path root) throws Exception {
        this.root = root;
        api = new AstralApi(root);
        masters = new MasterData(api::readMaster);
        masters.refresh();
        operations = new OperationalCommands(masters, masterUpdates, this::masterStatus);
        var login = new LoginPresentation(root, masters);
        var userAccess = new UserAccess(root, api);
        var accounts = new AccountManagementApi(api);
        var quests = new QuestActions(root, api, masters, sessions);
        var mail = new MailActions(root, api, sessions);
        var navigation = new PlayerMenus(api, sessions, quests.menus, mail);
        var inventories = new InventoryActions(root, api, masters, sessions, navigation);
        quests.bindInventory(inventories);
        var storage = new StorageActions(api, sessions, inventories);
        var trash = new TrashActions(api, sessions, inventories);
        var orbs = new OrbActions(api, sessions, inventories);
        navigation.itemMenus(trash::open, orbs::open);
        transfers = new LobbyTransfers(api, sessions, login, inventories);
        var profiles = new PlayerProfiles(api, masters, inventories, sessions, login, transfers, trash,
                quests::refreshTracking);

        Path worldsRoot = root.resolve("worlds");
        JsonObject bootstrap = api.bootstrap(Worlds.availableWorlds(worldsRoot));
        worlds = new Worlds(worldsRoot, bootstrap);
        mobs = new CombatMobs(worlds, bootstrap.getAsJsonArray("spawners"), api::readMaster,
                this::isCombatPlayer, this::playerDefense);
        placementCount = bootstrap.getAsJsonArray("npcs").size();
        var packs = new ServerResourcePack(bootstrap.getAsJsonObject("pack"));
        var combatDisplay = new CombatDisplay(sessions, quests::tracking);
        GameEvents.inventory(sessions, inventories.menus, storage, trash::click, trash::close, orbs::click);
        GameEvents.storage(storage, worlds::npc);
        GameEvents.quests(quests, worlds);
        GameEvents.combat(new AttackActions(sessions, entity -> worlds.npc(entity) != null,
                (player, npc) -> quests.visitBoard(worlds, player, npc, "leftClick"), api.messages(),
                (player, target, applied, critical, defeated) -> {
                    if (defeated && target instanceof CombatMob mob)
                        quests.recordKill(player, mob.getUuid(), mob.mobId(), mob.mobLevel());
                    combatDisplay.hit(player, target, applied, critical);
                }));
        GameEvents.combatDisplay(combatDisplay);
        GameEvents.worlds(worlds, userAccess, accounts, sessions, transfers);
        var effects = DiagnosticEffectCommands.register(sessions, api);
        GameEvents.connections(sessions, profiles, transfers, packs, effects, userAccess);
        inventories.scheduleSaves();
        transfers.retryDepartures();
        GameEvents.resourcePacks(sessions, inventories.menus, packs, api);
        GameCommands.menus(inventories.menus, quests.menus, navigation, trash);
        CharacterCommands.register(sessions, api);
        UserManagementCommands.register(api, sessions, userAccess);
        AccountManagementCommands.register(root, accounts, sessions, profiles, userAccess::isAdministrator,
                id -> userAccess.maySuggest(id, false));
        CommunicationCommands.register(sessions, api);
        ItemShareCommands.register(sessions, api, inventories.menus);
        GameCommands.registerPlayerCommand("storage", storage::openFromCommand);
        GameCommands.registerPlayerCommand("trash", trash::open, "g", "gomi");
        GameCommands.registerPlayerCommand("lobby", player -> transfers.returnToLobby(player, profiles));
        GameCommands.astral(sessions, navigation, profiles, worlds, api, this::npcStatus);
    }

    public void run(MinecraftServer server, String address, int port) throws IOException {
        TickMetricsPublisher.register();
        server.start(address, port);
        mobs.start();
        MinecraftServer.getSchedulerManager().buildShutdownTask(mobs::close);
        try {
            api.startCharacterRuntime();
        } catch (Exception unavailable) {
            System.err.println("共有APIでDev2の保存セッションを開始できませんでした。キャラクター情報は閲覧できます。");
        }
        masterUpdates.scheduleWithFixedDelay(operations::refreshMastersIfChanged, 30, 30, TimeUnit.SECONDS);
        System.out.printf(
                "Dev2 起動完了　Minestom %s / protocol %d / port %d%n",
                MinecraftServer.VERSION_NAME, MinecraftServer.PROTOCOL_VERSION, port);
        System.out.println(npcStatus("ja"));
        System.out.println(masterStatus());
        readConsole();
    }

    private boolean isCombatPlayer(Player player) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        return character != null && character.gameplay()
                && !session.joining && !session.reloading && !session.transferring;
    }

    private CombatDefense playerDefense(Player player) {
        var session = sessions.get(player);
        var character = session == null ? null : session.character;
        return character == null ? CombatDefense.NONE : character.combat().defense(player.getHeldSlot());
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
                .replace("{definitions}", Integer.toString(placementCount))
                .replace("{visible}", Integer.toString(worlds.npcCount()));
    }

    private void readConsole() throws IOException {
        BufferedReader input =
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = input.readLine()) != null) {
            if (operations.executeConsole(line)) continue;
            String commandText = line.strip();
            if (commandText.startsWith("/")) commandText = commandText.substring(1);
            String commandName = commandText.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
            if (CONSOLE_COMMANDS.contains(commandName)) {
                var manager = MinecraftServer.getCommandManager();
                manager.execute(manager.getConsoleSender(), commandText);
                continue;
            }
            switch (line.strip().toLowerCase(Locale.ROOT)) {
                case "stop", "/stop" -> {
                    if (!transfers.prepareShutdown()) {
                        System.err.println("所持品の保存が未確定のため停止を保留しました。保存結果を再確認しています。");
                        continue;
                    }
                    operations.close();
                    masterUpdates.shutdownNow();
                    MinecraftServer.stopCleanly();
                    try {
                        sessions.shutdown(transfers::endSession);
                    } finally {
                        api.stopCharacterRuntime();
                    }
                    return;
                }
                case "npcs", "astral npcs", "/astral npcs" -> System.out.println(npcStatus("ja"));
                case "masters" -> System.out.println(masterStatus());
                default -> {
                    if (line.startsWith("hotswap ")) {
                        try {
                            Dev2HotSwap.apply(root, UUID.fromString(line.substring(8).strip()));
                        } catch (Exception failed) {
                            System.err.println(
                                    "ホットスワップ要求が失敗しました　" + failed.getClass().getSimpleName());
                        }
                    } else System.out.println("使用可能なコマンド　npcs、masters、masterdata reload、uuid、web login、flyspeed、adminmessage、user、uperm、ban、whitelist（wl）、account、am、stop");
                }
            }
        }
    }
}
