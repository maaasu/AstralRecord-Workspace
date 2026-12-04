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
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerResourcePackStatusEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.server.ServerListPingEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.ping.Status;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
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

import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;

public final class Main {
    private static final String FIRST_WORLD = "starlit_nox";
    private static final List<String> WORLD_NAMES = List.of(FIRST_WORLD, "skill_tree", "skyhaven_isle");
    private static final UUID PACK_ID = UUID.fromString("ce7f8854-90d8-548a-a433-3b3a653042b0");

    private static final class Session {
        volatile String language = "ja";
        volatile CharacterState character;
        // 次の2項目はこの接続の直列キューからだけ更新する。
        UUID leaseAccount;
        UUID leaseId;
        final AtomicBoolean waitingForPack = new AtomicBoolean();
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
    private final AstralApi api;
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
        events.addListener(InventoryPreClickEvent.class, ActionMenu::click);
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
            // Floodgateの識別情報は署名を検証したVelocityのプロフィールから取得する。
            boolean bedrock = player.getUuid().getMostSignificantBits() == 0 || player.getUsername().startsWith(".");
            if (!bedrock) {
                session.waitingForPack.set(true);
                player.sendResourcePacks(packRequest);
                System.out.println("Javaリソースパックの適用を要求しました。");
            }
            requestPlayer(player, session, true, null);
        });
        events.addListener(PlayerDisconnectEvent.class, event -> endSession(event.getPlayer()));
        events.addListener(PlayerResourcePackStatusEvent.class, event -> {
            if (!PACK_ID.equals(event.getPackUuid()) || event.getStatus().intermediate()) return;
            Player player = event.getPlayer();
            Session session = sessions.get(player);
            if (session == null || !session.waitingForPack.getAndSet(false)) return;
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
        if (session == null) return;
        UUID id = player.getUuid();
        boolean accepted = session.submit(requests, () -> {
            if (sessions.get(player) != session) return;
            try {
                JsonObject result = language == null ? api.player(id, joining) : api.language(id, language);
                CharacterLoad loaded = language == null ? api.loadCharacter(id, masters.snapshot()) : null;
                boolean writable = loaded == null || updateLease(session, loaded.state());
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!player.isOnline() || sessions.get(player) != session) return;
                    session.language = result.get("language").getAsString();
                    result.getAsJsonArray("lines").forEach(line -> player.sendMessage(Component.text(line.getAsString())));
                    if (loaded != null) {
                        CharacterState previous = session.character;
                        if (loaded.status() == CharacterLoad.Status.READY) {
                            CharacterState character = loaded.state();
                            boolean switched = previous == null || !previous.accountId().equals(character.accountId());
                            if (previous != null && switched) player.closeInventory();
                            character.apply(player, switched);
                            session.character = character;
                            player.sendMessage(Component.text(api.message(session.language, "character_ready")));
                            if (character.gameplay() && !writable) player.sendMessage(Component.text(api.message(session.language, "quest_read_only")));
                        } else {
                            session.character = null;
                            if (previous != null) {
                                player.closeInventory();
                                CharacterState.clearProjection(player);
                            }
                            player.sendMessage(Component.text(api.message(session.language, "character_not_selected")));
                        }
                    }
                    if (language == null) System.out.println("参加者本人に登録情報の照会結果を表示しました。");
                });
            } catch (Exception error) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    if (!player.isOnline() || sessions.get(player) != session) return;
                    player.sendMessage(Component.text(api.message(session.language, language == null ? "unavailable" : "setting_failed")));
                    System.err.println(language == null ? "登録情報の取得に失敗しました。" : "言語設定の保存に失敗しました。");
                });
            }
        });
        if (!accepted) player.sendMessage(Component.text(api.message(session.language, "request_pending")));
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
        return session == null ? CompletableFuture.completedFuture(null)
                : session.finish(requests, () -> closeLease(session));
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
        if (session == null) return;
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
                default -> System.out.println("使用可能なコマンド　npcs、masters、stop");
            }
        }
    }
}
