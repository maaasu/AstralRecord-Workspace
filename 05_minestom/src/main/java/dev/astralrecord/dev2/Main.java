package dev.astralrecord.dev2;

import com.google.gson.JsonObject;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerResourcePackStatusEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.server.ServerListPingEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.PlayerInventory;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.ping.Status;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;

public final class Main {
    private static final String FIRST_WORLD = "starlit_nox";
    private static final List<String> WORLD_NAMES = List.of(FIRST_WORLD, "skill_tree", "skyhaven_isle");
    private static final UUID PACK_ID = UUID.fromString("ce7f8854-90d8-548a-a433-3b3a653042b0");

    private static final class Session {
        volatile String language = "ja";
        volatile CharacterState character;
        volatile boolean transferring;
        volatile boolean joining = true;
        LoginPresentation.Attempt login;
        PlayerControls controls;
        boolean controlsConflict;
        int observedSlot = -1;
        boolean uncertainInventory;
        // 次の2項目はこの接続の直列キューからだけ更新する。
        UUID leaseAccount;
        UUID leaseId;
        final AtomicBoolean waitingForPack = new AtomicBoolean();
        volatile boolean guiPackReady;
        private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);
        private int queued;

        synchronized boolean submit(ExecutorService executor, Runnable action) {
            if (queued >= 8) return false;
            queued++;
            tail = tail.handleAsync((ignored, previousError) -> {
                try {
                    action.run();
                } finally {
                    synchronized (this) { queued--; }
                }
                return null;
            }, executor);
            return true;
        }

        synchronized CompletableFuture<Void> finish(ExecutorService executor, Runnable cleanup) {
            tail = tail.handleAsync((ignored, error) -> { cleanup.run(); return null; }, executor);
            return tail;
        }
    }

    private final ExecutorService requests = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentHashMap<Player, Session> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, CompletableFuture<Void>> departures = new ConcurrentHashMap<>();
    private final AstralApi api;
    private final InventoryStore inventory;
    private final InventoryMenus inventories;
    private final LoginPresentation login;
    private final MasterData masters;
    private final QuestMenus questMenus;
    private final ScheduledExecutorService masterUpdates = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("astral-master-refresh").daemon(true).factory());
    private final Worlds worlds;
    private final ResourcePackRequest packRequest;
    private final int placementCount;

    private Main(Path root) throws Exception {
        api = new AstralApi(root);
        masters = new MasterData(api);
        masters.refresh();
        inventory = new InventoryStore(api);
        inventories = new InventoryMenus(root, this::dispatchInventory, player -> {
            Session session = sessions.get(player);
            return session != null && session.guiPackReady;
        }, this::navigateMenu);
        login = new LoginPresentation(root, masters);
        questMenus = new QuestMenus(root, new QuestService(masters, api), this::submitQuest);
        JsonObject bootstrap = api.bootstrap();
        worlds = new Worlds(root.resolve("worlds"), bootstrap);
        placementCount = bootstrap.getAsJsonArray("npcs").size();
        JsonObject pack = bootstrap.getAsJsonObject("pack");
        URI uri = URI.create(pack.get("url").getAsString());
        String sha1 = pack.get("sha1").getAsString();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || !sha1.matches("[0-9a-fA-F]{40}")) {
            throw new IOException("リソースパックの配信設定が不正です。");
        }
        ResourcePackInfo info = ResourcePackInfo.resourcePackInfo(PACK_ID, uri, sha1);
        packRequest = ResourcePackRequest.resourcePackRequest().packs(info)
                .required(pack.get("force").getAsBoolean()).replace(false).build();
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
        String secret = Files.readString(root.resolve("config/forwarding.secret"), StandardCharsets.UTF_8).strip();
        if (secret.isEmpty()) throw new IOException("Velocity転送用の共有鍵が設定されていません。");
        if (MinecraftServer.PROTOCOL_VERSION != 777) throw new IllegalStateException("26.3のプロトコル777が必要です。");
        String address = System.getenv().getOrDefault("DEV2_BIND", "0.0.0.0");
        int port = Integer.parseInt(System.getenv().getOrDefault("DEV2_PORT", "25574"));
        MinecraftServer server = MinecraftServer.init(new Auth.Velocity(secret));
        MinecraftServer.setBrandName("AstralRecord Dev2");
        Main app = new Main(root);
        app.registerEvents();
        app.registerCommands();
        server.start(address, port);
        try {
            app.api.startCharacterRuntime();
        } catch (Exception unavailable) {
            System.err.println("共有APIでDev2の保存セッションを開始できませんでした。キャラクター情報は閲覧できます。");
        }
        app.masterUpdates.scheduleWithFixedDelay(app::refreshMasters, 30, 30, TimeUnit.SECONDS);
        System.out.printf("Dev2 起動完了　Minestom %s / protocol %d / port %d%n",
                MinecraftServer.VERSION_NAME, MinecraftServer.PROTOCOL_VERSION, port);
        System.out.println(app.npcStatus("ja"));
        System.out.println(app.masterStatus());
        app.readConsole();
    }

    private void registerEvents() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerMoveEvent.class, event -> {
            Session session = sessions.get(event.getPlayer());
            if (session != null && (session.joining || session.transferring)) event.setCancelled(true);
        });
        events.addListener(InventoryPreClickEvent.class, ActionMenu::click);
        events.addListener(PlayerUseItemEvent.class, event -> {
            if (inventories.useMainMenuTool(event.getPlayer(), event.getHand() == PlayerHand.OFF)) event.setCancelled(true);
        });
        events.addListener(InventoryPreClickEvent.class, event -> {
            Player player = event.getPlayer();
            if (!(event.getInventory() instanceof PlayerInventory)) return;
            Session session = sessions.get(player);
            if (session == null || session.character == null || session.transferring) return;
            if (event.getClick() instanceof Click.Left || event.getClick() instanceof Click.Right) {
                event.setCancelled(true);
                inventories.clickNative(player, event.getSlot());
            }
        });
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            if (event.getHand() == PlayerHand.MAIN) visitBoard(event.getPlayer(), event.getTarget(), "rightClick");
        });
        events.addListener(EntityAttackEvent.class, event -> {
            if (event.getEntity() instanceof Player p) visitBoard(p, event.getTarget(), "leftClick");
        });
        DisplayedItems.register(events, player -> {
            Session session = sessions.get(player);
            return session != null && session.character != null;
        });
        events.addListener(ServerListPingEvent.class, event -> event.setStatus(Status.builder()
                .description(Component.text("AstralRecord Dev2 | Minestom 26.3"))
                .playerInfo(new Status.PlayerInfo(MinecraftServer.getConnectionManager().getOnlinePlayers().size(), 6, List.of()))
                .build()));
        events.addListener(AsyncPlayerConfigurationEvent.class, event -> {
            event.setSpawningInstance(worlds.instance(FIRST_WORLD));
            Player player = event.getPlayer();
            player.setRespawnPoint(worlds.spawn(FIRST_WORLD));
            player.setGameMode(GameMode.ADVENTURE);
        });
        events.addListener(PlayerSpawnEvent.class, event -> {
            if (!event.isFirstSpawn()) return;
            Player player = event.getPlayer();
            Session session = new Session();
            sessions.put(player, session);
            try { session.language = api.playerLanguage(player.getUuid()); }
            catch (IOException invalid) { System.err.println("表示言語を取得できないため日本語を使用します。"); }
            session.login = login.begin(player, session.language);
            // Floodgateの識別情報は署名を検証したVelocityのプロフィールから取得する。
            boolean bedrock = BedrockInventoryBridge.isBedrock(player);
            if (!bedrock) {
                session.waitingForPack.set(true);
                player.sendResourcePacks(packRequest);
                System.out.println("Javaリソースパックの適用を要求しました。");
            }
            requestPlayer(player, session, true, null);
        });
        events.addListener(PlayerDisconnectEvent.class, event -> endSession(event.getPlayer()));
        // サーバー側の setHeldItemSlot はクライアントのスクロールイベントを発生させない。
        // 両方の入口を同じ周期で集約し、変更がある接続だけを保存する。
        MinecraftServer.getSchedulerManager().buildTask(() -> sessions.forEach((player, session) -> {
            CharacterState character = session.character;
            if (character == null || session.joining || session.transferring || !player.isOnline()
                    || session.observedSlot == player.getHeldSlot()) return;
            var values = captureControls(player);
            inventories.refreshMainHand(player);
            boolean queued = session.submit(requests, () -> {
                try { flushControls(session, character, values); }
                catch (IOException failure) { System.err.println("選択スロットの保存応答を確認できません。移動・退出時に再照合します。"); }
            });
            if (queued) session.observedSlot = values.slot();
        })).delay(net.minestom.server.timer.TaskSchedule.seconds(1))
                .repeat(net.minestom.server.timer.TaskSchedule.seconds(1)).schedule();
        events.addListener(PlayerResourcePackStatusEvent.class, event -> {
            if (!PACK_ID.equals(event.getPackUuid()) || event.getStatus().intermediate()) return;
            Player player = event.getPlayer();
            Session session = sessions.get(player);
            if (session == null || BedrockInventoryBridge.isBedrock(player)) return;
            boolean requested = session.waitingForPack.getAndSet(false);
            boolean loaded = event.getStatus() == net.kyori.adventure.resource.ResourcePackStatus.SUCCESSFULLY_LOADED;
            if (!requested && (!session.guiPackReady || loaded)) return;
            session.guiPackReady = loaded;
            inventories.themeChanged(player);
            String key = switch (event.getStatus()) {
                case SUCCESSFULLY_LOADED -> "pack_loaded";
                case DECLINED -> "pack_declined";
                default -> "pack_failed";
            };
            player.sendMessage(Component.text(api.message(session.language, key)));
            System.out.println("Javaリソースパック適用結果　" + event.getStatus());
        });
    }

    private void registerCommands() {
        registerPlayerCommand("menu", inventories::openMain);
        registerPlayerCommand("inventory", inventories::refreshInventory);
        registerPlayerCommand("equipment", inventories::openEquipment);
        registerPlayerCommand("lobby", this::returnToLobby);
        Command quest = new Command("quest");
        quest.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player p) questMenus.openList(p);
        });
        MinecraftServer.getCommandManager().register(quest);
        Command settings = new Command("setting", "settings");
        settings.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player p) showLanguageMenu(p);
        });
        settings.addSyntax((sender, ctx) -> {
            if (sender instanceof Player p) showLanguageMenu(p);
        }, Literal("gui"));
        MinecraftServer.getCommandManager().register(settings);
        Command astral = new Command("astral");
        astral.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player p)) return;
            Session session = sessions.get(p);
            if (session == null) return;
            CharacterState character = session.character;
            if (character == null) requestPlayer(p, session, false, null);
            else character.describe(api, session.language).forEach(line -> p.sendMessage(Component.text(line)));
        }, Literal("character"));
        astral.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player p) requestPlayer(p, sessions.get(p), false, null);
            else sender.sendMessage(Component.text(api.message("ja", "player_only")));
        });
        for (String language : List.of("ja", "en")) {
            astral.addSyntax((sender, ctx) -> {
                if (sender instanceof Player p) requestPlayer(p, sessions.get(p), false, language);
                else sender.sendMessage(Component.text(api.message("ja", "player_only")));
            }, Literal("language"), Literal(language));
        }
        astral.addSyntax((sender, ctx) -> {
            if (sender instanceof Player p) showLanguageMenu(p);
        }, Literal("language"));
        for (String world : WORLD_NAMES) {
            astral.addSyntax((sender, ctx) -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text(api.message("ja", "player_only")));
                    return;
                }
                Session session = sessions.get(p);
                if (session == null) return;
                worlds.travel(p, world).exceptionally(error -> {
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        if (p.isOnline()) p.sendMessage(Component.text(api.message(session.language, "world_unavailable")));
                    });
                    return null;
                });
            }, Literal("world"), Literal(world));
        }
        astral.addSyntax((sender, ctx) -> {
            Session session = sender instanceof Player p ? sessions.get(p) : null;
            sender.sendMessage(Component.text(npcStatus(session == null ? "ja" : session.language)));
        }, Literal("npcs"));
        MinecraftServer.getCommandManager().register(astral);
    }

    private static void registerPlayerCommand(String name, Consumer<Player> action) {
        Command command = new Command(name);
        command.setDefaultExecutor((sender, ctx) -> { if (sender instanceof Player player) action.accept(player); });
        MinecraftServer.getCommandManager().register(command);
    }

    private void navigateMenu(Player player, String target) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        switch (target) {
            case "status" -> {
                player.closeInventory();
                if (session.character != null) session.character.describe(api, session.language)
                        .forEach(line -> player.sendMessage(Component.text(line)));
            }
            case "settings" -> showLanguageMenu(player);
            case "quest" -> questMenus.openList(player);
            default -> throw new IllegalArgumentException("不明なメニュー遷移: " + target);
        }
    }

    private void showLanguageMenu(Player player) {
        Session session = sessions.get(player);
        if (session == null) return;
        ActionMenu menu = new ActionMenu(InventoryType.CHEST_1_ROW,
                Component.text(api.message(session.language, "language_title")));
        for (String option : List.of("ja", "en")) {
            boolean selected = option.equals(session.language);
            ItemStack item = ItemStack.of(selected ? Material.WRITABLE_BOOK : Material.BOOK)
                    .withCustomName(Component.text(api.message(session.language, "option_" + option)))
                    .withLore(Component.text(api.message(session.language, selected ? "option_current" : "option_select")));
            menu.button(option.equals("ja") ? 2 : 6, item, () -> {
                player.closeInventory();
                requestPlayer(player, session, false, option);
            });
        }
        player.openInventory(menu);
    }

    private void requestPlayer(Player player, Session session, boolean joining, String language) {
        if (session == null || session.transferring) return;
        UUID id = player.getUuid();
        boolean accepted = session.submit(requests, () -> {
            if (sessions.get(player) != session) return;
            try {
                if (joining) {
                    var previousDeparture = departures.get(id);
                    if (previousDeparture != null) previousDeparture.join();
                }
                JsonObject result = joining ? null : language == null ? api.player(id, false) : api.language(id, language);
                var snapshot = masters.snapshot();
                CharacterLoad loaded = language == null ? api.loadCharacter(id, snapshot) : null;
                boolean writable = loaded == null || updateLease(session, loaded.state());
                CharacterState next = loaded == null ? null : loaded.state();
                InventoryStore.View bag = next != null && next.gameplay() ? inventory.load(id, next.accountId(), snapshot) : null;
                boolean resetControls = next != null && session.controlsConflict;
                if (next != null && (session.controls == null || resetControls || !next.accountId().equals(session.controls.account()))) {
                    session.controls = new PlayerControls(next);
                    session.controlsConflict = false;
                }
                if (loaded != null) session.uncertainInventory = false;
                Boolean sameIp = joining && next != null ? sameIp(player) : null;
                int unread = joining && next != null ? unreadCount(next) : 0;
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!player.isOnline() || sessions.get(player) != session) return;
                    if (joining) session.joining = false;
                    if (result != null) {
                        session.language = result.get("language").getAsString();
                        result.getAsJsonArray("lines").forEach(line -> player.sendMessage(Component.text(line.getAsString())));
                    }
                    if (loaded != null) {
                        CharacterState previous = session.character;
                        if (loaded.status() == CharacterLoad.Status.READY) {
                            CharacterState character = loaded.state();
                            boolean switched = previous == null || !previous.accountId().equals(character.accountId());
                            if (previous != null && switched) player.closeInventory();
                            try {
                                character.apply(player, switched);
                                if (resetControls && !switched) {
                                    player.setHeldItemSlot((byte)character.selectedHotbarSlot());
                                    player.setView(character.yaw(), character.pitch());
                                }
                                if (bag != null) inventories.projectBag(player, inventoryData(bag, snapshot, session, character));
                                else inventories.invalidate(player);
                            } catch (RuntimeException badItem) {
                                inventories.invalidate(player);
                                CharacterState.clearProjection(player);
                                session.character = null;
                                if (joining) login.failed(session.login, null);
                                else player.sendMessage(Component.text(api.message(session.language, "unavailable")));
                                System.err.println("プレイヤーへの所持品反映に失敗しました　" + badItem.getClass().getSimpleName());
                                return;
                            }
                            session.character = character;
                            if (switched || resetControls) session.observedSlot = character.selectedHotbarSlot();
                            if (joining) {
                                login.ready(session.login, character, character.slotIndex(), sameIp,
                                        line -> MinecraftServer.getConnectionManager().getOnlinePlayers().forEach(viewer -> viewer.sendMessage(line)));
                                login.unread(player, session.language, unread);
                            } else player.sendMessage(Component.text(api.message(session.language, "character_ready")));
                            if (character.gameplay() && !writable) player.sendMessage(Component.text(api.message(session.language, "quest_read_only")));
                        } else {
                            session.character = null;
                            inventories.invalidate(player);
                            if (previous != null) {
                                player.closeInventory();
                                CharacterState.clearProjection(player);
                            }
                            if (joining) login.failed(session.login, loaded.status());
                            else player.sendMessage(Component.text(api.message(session.language, "character_not_selected")));
                        }
                    }
                    if (language == null && loaded != null && loaded.status() == CharacterLoad.Status.READY) {
                        System.out.println("キャラクターの装備・ホットバーをプレイヤーに反映しました。");
                    }
                });
            } catch (Exception error) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!player.isOnline() || sessions.get(player) != session) return;
                    if (joining) { session.joining = false; login.failed(session.login, null); }
                    else player.sendMessage(Component.text(api.message(session.language, language == null ? "unavailable" : "setting_failed")));
                    System.err.println(language == null ? "登録情報の取得に失敗しました。" : "言語設定の保存に失敗しました。");
                });
            }
        });
        if (!accepted) player.sendMessage(Component.text(api.message(session.language, "request_pending")));
    }

    private Boolean sameIp(Player player) {
        if (!(player.getPlayerConnection().getRemoteAddress() instanceof InetSocketAddress peer) || peer.getAddress() == null) return null;
        try { return api.hasOtherByGlobalIp(player.getUuid(), peer.getAddress()); }
        catch (IOException unavailable) { return null; }
    }

    private int unreadCount(CharacterState state) {
        try { return api.unreadMailCount(state.accountId()); }
        catch (IOException unavailable) { return 0; }
    }

    private void dispatchInventory(Player player, AbstractInventory expected, InventoryStore.View shown,
                                   InventoryMenus.Change change, Consumer<InventoryMenus.Data> render) {
        Session session = sessions.get(player);
        if (session == null || session.transferring || player.getOpenInventory() != expected) return;
        CharacterState character = session.character;
        if (character == null || !character.gameplay()) {
            player.sendMessage(Component.text(api.message(session.language, "inventory_loading")));
            return;
        }
        UUID owner = player.getUuid(), account = character.accountId();
        boolean accepted = session.submit(requests, () -> {
            try {
                if (!account.equals(session.leaseAccount) && change != null) throw new IOException("保存対象が変わりました");
                if (change != null) {
                    if (session.uncertainInventory || shown == null || !api.hasCharacterRuntime(owner, account, session.leaseId)) {
                        throw new IOException("所持品の状態または保存権限を確認できません");
                    }
                    UUID operation = UUID.randomUUID();
                    if (change instanceof InventoryMenus.Move m) inventory.move(shown, m.from(), m.to(), session.leaseId, operation);
                    else if (change instanceof InventoryMenus.ApplyPreset preset) inventory.applyPreset(shown, preset.id(), session.leaseId, operation);
                }
                var snapshot = masters.snapshot();
                var view = inventory.load(owner, account, snapshot);
                var updated = api.loadCharacter(owner, snapshot).state();
                if (updated == null || !account.equals(updated.accountId())) throw new IOException("キャラクターの選択が変わりました");
                session.uncertainInventory = false;
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!player.isOnline() || sessions.get(player) != session || session.character == null
                            || !account.equals(session.character.accountId())) return;
                    updated.apply(player, false);
                    session.character = updated;
                    var data = inventoryData(view, snapshot, session, updated);
                    if (player.getOpenInventory() == expected) render.accept(data);
                    else inventories.projectBag(player, data);
                });
            } catch (InventoryStore.InvalidMove denied) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!player.isOnline() || sessions.get(player) != session || shown == null) return;
                    player.sendMessage(Component.text(denied.getMessage()));
                    var data = inventoryData(shown, masters.snapshot(), session, character);
                    if (player.getOpenInventory() == expected) render.accept(data);
                    else inventories.projectBag(player, data);
                });
            } catch (Exception error) {
                if (change != null) session.uncertainInventory = true;
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!player.isOnline() || sessions.get(player) != session) return;
                    inventories.invalidate(player);
                    player.sendMessage(Component.text(api.message(session.language, "inventory_retry")));
                });
                System.err.println("所持品操作の完了を確認できません　" + error.getClass().getSimpleName());
            }
        });
        if (!accepted) {
            inventories.invalidate(player);
            player.sendMessage(Component.text(api.message(session.language, "request_pending")));
        }
    }

    private static InventoryMenus.Data inventoryData(InventoryStore.View view, MasterData.Snapshot masters,
                                                     Session session, CharacterState character) {
        return new InventoryMenus.Data(view, masters, session.language, character.name() + "#" + character.slotIndex());
    }

    private boolean updateLease(Session session, CharacterState next) {
        if (session.leaseId != null && (next == null || !next.gameplay() || !next.accountId().equals(session.leaseAccount))) {
            closeLease(session);
        }
        if (next == null || !next.gameplay()) return false;
        if (session.leaseId != null) {
            if (api.hasCharacterRuntime(next.playerId(), next.accountId(), session.leaseId)) return true;
            closeLease(session);
        }
        try {
            UUID lease = api.openCharacterRuntime(next);
            session.leaseAccount = next.accountId();
            session.leaseId = lease;
            return lease != null;
        } catch (Exception unavailable) {
            return false;
        }
    }

    private void closeLease(Session session) {
        if (session.leaseId == null) return;
        try {
            api.closeCharacterRuntime(session.leaseAccount, session.leaseId);
        } catch (Exception unavailable) {
            System.err.println("キャラクター保存セッションの終了応答を確認できませんでした。");
        } finally {
            session.leaseAccount = null;
            session.leaseId = null;
        }
    }

    private CompletableFuture<Void> endSession(Player player) {
        Session session = sessions.remove(player);
        if (session == null) return CompletableFuture.completedFuture(null);
        session.transferring = true;
        login.cancel(session.login);
        inventories.forget(player);
        CharacterState character = session.character;
        PlayerControls.Values last = captureControls(player);
        CompletableFuture<Void> done = session.finish(requests, () -> {
            try {
                flushControls(session, character, last);
            } catch (IOException failure) {
                System.err.println("退出時の選択スロット・視線の保存結果を確認できませんでした。");
            } finally { closeLease(session); }
        });
        departures.put(player.getUuid(), done);
        done.whenComplete((ignored, failure) -> departures.remove(player.getUuid(), done));
        return done;
    }

    private static PlayerControls.Values captureControls(Player player) {
        var position = player.getPosition();
        return new PlayerControls.Values(player.getHeldSlot(), position.yaw(), position.pitch());
    }

    private void flushControls(Session session, CharacterState character, PlayerControls.Values values) throws IOException {
        if (character == null || !character.gameplay() || session.leaseId == null || session.controls == null
                || !session.controls.account().equals(character.accountId())) return;
        if (session.controlsConflict) throw new IOException("保存先の版を再取得してください");
        try {
            session.controls.flush(values, (operation, version, v) -> api.saveControls(character.playerId(),
                    character.accountId(), session.leaseId, operation, version, v.slot(), v.yaw(), v.pitch()));
        } catch (AstralApi.SnapshotConflict conflict) {
            session.controlsConflict = true;
            throw conflict;
        }
    }

    private void returnToLobby(Player player) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        if (session.character == null) {
            player.sendMessage(Component.text(api.message(session.language, "inventory_loading")));
            return;
        }
        session.transferring = true;
        player.closeInventory();
        var controls = captureControls(player);
        CharacterState character = session.character;
        session.finish(requests, () -> {
            try {
                if (sessions.get(player) != session) return;
                if (session.uncertainInventory) throw new IOException("所持品の保存結果を確認できません");
                flushControls(session, character, controls);
                if (session.leaseId != null) {
                    api.closeCharacterRuntime(session.leaseAccount, session.leaseId);
                    session.leaseId = null;
                    session.leaseAccount = null;
                }
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!player.isOnline() || sessions.get(player) != session) return;
                    player.sendPluginMessage("astralrecord:network", lobbyPayload());
                    MinecraftServer.getSchedulerManager().buildTask(() -> {
                        if (sessions.get(player) != session || !player.isOnline()) return;
                        session.transferring = false;
                        player.sendMessage(Component.text(api.message(session.language, "transfer_retry")));
                        requestPlayer(player, session, false, null);
                    }).delay(net.minestom.server.timer.TaskSchedule.seconds(10)).schedule();
                });
            } catch (Exception error) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    session.transferring = false;
                    if (player.isOnline() && sessions.get(player) == session)
                        player.sendMessage(Component.text(api.message(session.language, "transfer_save_failed")));
                });
            }
        });
    }

    static byte[] lobbyPayload() {
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) {
            data.writeUTF("connect");
            data.writeUTF("Lobby");
        } catch (IOException impossible) { throw new IllegalStateException(impossible); }
        return bytes.toByteArray();
    }

    private void visitBoard(Player player, Entity entity, String click) {
        JsonObject npc = worlds.npc(entity);
        if (npc == null || !near(player, entity)) return;
        String template = npc.get("template").getAsString();
        String board = masters.snapshot().boardForNpc(template, click);
        if (board != null) questMenus.openBoard(player, board, template, () -> near(player, entity));
    }

    private static boolean near(Player player, Entity entity) {
        return player.isOnline() && entity.isActive() && player.getInstance() == entity.getInstance()
                && player.getDistanceSquared(entity) <= 36.0;
    }

    private void submitQuest(Player player, QuestMenus.Work work) {
        Session session = sessions.get(player);
        if (session == null || session.transferring) return;
        CharacterState character = session.character;
        if (character == null || !character.gameplay()) {
            player.sendMessage(Component.text(api.message(session.language, "quest_character_required")));
            return;
        }
        boolean accepted = session.submit(requests, () -> {
            if (sessions.get(player) != session || session.character != character) return;
            try {
                UUID lease = api.hasCharacterRuntime(player.getUuid(), character.accountId(), session.leaseId)
                        ? session.leaseId : null;
                Runnable display = work.run(player.getUuid(), character.accountId(), lease, character.questLimit(), session.language);
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (display != null && player.isOnline() && sessions.get(player) == session && session.character == character) display.run();
                });
            } catch (Exception error) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (player.isOnline() && sessions.get(player) == session) {
                        player.sendMessage(Component.text(api.message(session.language, "quest_unavailable")));
                    }
                });
                System.err.println("クエスト操作を完了できませんでした　" + error.getClass().getSimpleName());
            }
        });
        if (!accepted) player.sendMessage(Component.text(api.message(session.language, "request_pending")));
    }

    private void refreshMasters() {
        try {
            if (masters.refreshIfChanged()) System.out.println(masterStatus());
        } catch (Exception error) {
            System.err.println("マスター更新に失敗しました。直前の版を継続使用します　" + error.getClass().getSimpleName());
        }
    }

    private String masterStatus() {
        var s = masters.snapshot();
        return "マスター " + s.revision() + "　職業 " + s.classCount() + "、アイテム " + s.itemCount()
                + "、スキル " + s.skillCount() + "、クエスト " + s.questCount() + "、掲示板 " + s.boardCount();
    }

    private String npcStatus(String language) {
        return api.message(language, "npc_status").replace("{definitions}", Integer.toString(placementCount))
                .replace("{visible}", Integer.toString(worlds.npcCount()));
    }

    private void readConsole() throws IOException {
        BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = input.readLine()) != null) {
            switch (line.strip().toLowerCase(Locale.ROOT)) {
                case "stop", "/stop" -> {
                    masterUpdates.shutdownNow();
                    MinecraftServer.stopCleanly();
                    CompletableFuture.allOf(sessions.keySet().stream().map(this::endSession)
                            .toArray(CompletableFuture[]::new)).join();
                    requests.shutdown();
                    try {
                        if (!requests.awaitTermination(40, TimeUnit.SECONDS)) requests.shutdownNow();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        requests.shutdownNow();
                    } finally {
                        api.stopCharacterRuntime();
                    }
                    return;
                }
                case "npcs", "astral npcs", "/astral npcs" -> System.out.println(npcStatus("ja"));
                case "masters" -> System.out.println(masterStatus());
                default -> {
                    if (line.startsWith("hotswap ")) {
                        try { Dev2HotSwap.apply(Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent(),
                                UUID.fromString(line.substring(8).strip())); }
                        catch (Exception failed) { System.err.println("ホットスワップ要求が失敗しました　" + failed.getClass().getSimpleName()); }
                    } else System.out.println("使用可能なコマンド　npcs、masters、stop");
                }
            }
        }
    }
}
