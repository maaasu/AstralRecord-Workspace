package dev.astralrecord.server.feature.world.builder;

import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.world.builder.BuilderEdits.Cell;
import dev.astralrecord.server.feature.world.builder.BuilderEdits.Clipboard;
import dev.astralrecord.server.feature.world.builder.BuilderEdits.Direction;
import dev.astralrecord.server.feature.world.builder.BuilderEdits.Edit;
import dev.astralrecord.server.feature.world.builder.BuilderEdits.Operation;
import dev.astralrecord.server.feature.world.builder.BuilderEdits.Options;
import dev.astralrecord.server.feature.world.builder.BuilderEdits.Region;
import dev.astralrecord.server.feature.world.builder.BuilderEdits.Request;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.world.Worlds;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.infrastructure.api.BuilderSchematicApi;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.Player;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerRespawnEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** Paper の /builder と /bg に対応する建築 GUI。確認後に現在の接続・ワールド・選択を照合する。 */
public final class BuilderCommands implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(BuilderCommands.class.getName());
    private static final int PAGE = 45;
    private static final int DEFAULT_LIMIT = 100_000;
    private static final int MAX_SCHEMATIC_REQUESTS = 16;
    private static final List<Block> MATERIALS = List.of(Block.STONE, Block.DIRT, Block.GRASS_BLOCK,
            Block.OAK_PLANKS, Block.SPRUCE_PLANKS, Block.STONE_BRICKS, Block.COBBLESTONE,
            Block.DEEPSLATE_BRICKS, Block.SANDSTONE, Block.BRICKS, Block.GLASS, Block.QUARTZ_BLOCK,
            Block.WHITE_CONCRETE, Block.BLACK_CONCRETE, Block.AIR);

    private final Map<Player, State> states = new ConcurrentHashMap<>();
    private final Set<Player> schematicRequests = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean editing = new AtomicBoolean();
    private final AtomicBoolean polling = new AtomicBoolean();
    private final Worlds worlds;
    private final AdminCommandAccess access;
    private final PlayerSessions sessions;
    private final MessageCatalog messages;
    private final BuilderSchematicApi schematics;
    private final URI uploadPage;
    private final int maxBlocks;
    private Task poll;
    private Task previewRefresh;
    private volatile boolean closed;
    private long lastPollWarning;

    private static final class State {
        public final BuilderSelectionPreview preview = new BuilderSelectionPreview();
        public InstanceContainer selectionWorld;
        public Cell first;
        public Cell second;
        public Clipboard clipboard;
        public Edit undo;
        public Edit redo;
        public Request pending;
        public Options options = new Options(Block.STONE, Block.DIRT, 3, 5, 1, Direction.NORTH, true);

        public Region selection(InstanceContainer world) {
            return selectionWorld == world && first != null && second != null ? Region.between(first, second) : null;
        }

        public void select(InstanceContainer world, Cell point, boolean start) {
            if (selectionWorld != world) {
                selectionWorld = world;
                first = null;
                second = null;
            }
            if (start) first = point;
            else second = point;
        }
    }

    private BuilderCommands(Path root, Worlds worlds, AstralApi api, PlayerSessions sessions, AdminCommandAccess access,
                            BuilderSchematicApi schematics) throws IOException {
        this.worlds = worlds;
        this.sessions = sessions;
        this.schematics = schematics;
        this.access = access;
        messages = api.messages();
        var config = config(root.resolve("config/builder.json"));
        maxBlocks = config.has("max_blocks") ? config.get("max_blocks").getAsInt() : DEFAULT_LIMIT;
        if (maxBlocks < 1 || maxBlocks > 1_000_000) throw new IOException("builder.json の max_blocks が範囲外です");
        uploadPage = config.has("web_base_url") ? webPage(config.get("web_base_url").getAsString()) : null;
    }

    public static BuilderCommands register(Path root, Worlds worlds, AstralApi api, PlayerSessions sessions, AdminCommandAccess access,
                                    BuilderSchematicApi schematics) throws IOException {
        var actions = new BuilderCommands(root, worlds, api, sessions, access, schematics);
        var command = new Command("builder", "bg");
        command.setCondition(access.condition(false));
        command.setDefaultExecutor(actions::execute);
        command.addSyntax(actions::execute, Literal("upload"));
        command.addSyntax(actions::execute, Literal("load"));
        MinecraftServer.getCommandManager().register(command);
        new BuilderWorldEditCommands(actions, access).register();
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(RemoveEntityFromInstanceEvent.class, event -> {
            if (event.getEntity() instanceof Player player) actions.hidePreview(player);
        });
        events.addListener(PlayerRespawnEvent.class, event -> actions.hidePreview(event.getPlayer()));
        actions.previewRefresh = MinecraftServer.getSchedulerManager().scheduleTask(
                () -> actions.states.forEach(actions::updatePreview), TaskSchedule.seconds(1), TaskSchedule.seconds(1));
        events.addListener(PlayerDisconnectEvent.class,
                event -> {
                    var state = actions.states.remove(event.getPlayer());
                    if (state != null) state.preview.clear(event.getPlayer());
                    actions.schematicRequests.remove(event.getPlayer());
                });
        if (schematics != null) {
            actions.poll = MinecraftServer.getSchedulerManager().scheduleTask(actions::poll,
                    TaskSchedule.tick(100), TaskSchedule.tick(100));
        }
        return actions;
    }

    private void execute(CommandSender sender, CommandContext context) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(messages.component("ja", "player_only"));
            return;
        }
        String[] input = context.getInput().strip().split("\\s+");
        access.run(player, session -> {
            if (closed) return;
            if (input.length == 1) open(player, session);
            else if (input.length == 2 && input[1].equalsIgnoreCase("upload")) upload(player, session);
            else if (input.length == 2 && input[1].equalsIgnoreCase("load")) registered(player, session);
            else tell(player, session, "builder_usage");
        });
    }

    private void open(Player player, Session session) {
        open(player, session, GuiSound.OPEN);
    }

    private void open(Player player, Session session, GuiSound openSound) {
        var state = states.computeIfAbsent(player, ignored -> new State());
        state.pending = null;
        var menu = menu(session, "builder_title");
        add(menu, 0, Material.WOODEN_AXE, session, "builder_selection", () -> {
            GuiSound.SELECT.play(player);
            selection(player, session);
        });
        add(menu, 1, Material.CHEST, session, "builder_options", () -> {
            GuiSound.SELECT.play(player);
            options(player, session);
        });
        var positions = state.selection(loadedWorld(player));
        if (positions != null) {
            menu.setItemStack(4, ActionMenu.control(icon(Material.PAPER, label(session, "builder_amount_blocks", positions.volume()))
                    .withLore(Component.text(positions.min().toString()), Component.text(positions.max().toString()))));
        }
        int slot = 9;
        for (Operation operation : Operation.values()) {
            add(menu, slot++, operation.icon, session, operation.key(),
                    () -> authorized(player, menu, current -> prepare(player, current, operation)));
        }
        if (schematics != null) {
            add(menu, 45, Material.WRITABLE_BOOK, session, "builder_upload",
                    () -> authorized(player, menu, current -> {
                        GuiSound.SELECT.play(player);
                        upload(player, current);
                    }));
            add(menu, 53, Material.BOOKSHELF, session, "builder_registered",
                    () -> authorized(player, menu, current -> {
                        GuiSound.SELECT.play(player);
                        registered(player, current);
                    }));
        }
        menu.button(49, InventoryMenusPaperArt.icon("close", icon(Material.BARRIER, label(session, "world_menu_close"))), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        if (BedrockInventoryBridge.open(player, menu) != null && openSound != null) openSound.play(player);
    }

    private void selection(Player player, Session session) {
        var state = states.get(player);
        if (state == null) return;
        var menu = menu(session, "builder_selection");
        add(menu, 10, Material.LIME_WOOL, session, "builder_pos1",
                () -> authorized(player, menu, current -> select(player, current, true, false)));
        add(menu, 12, Material.RED_WOOL, session, "builder_pos2",
                () -> authorized(player, menu, current -> select(player, current, false, false)));
        add(menu, 14, Material.SPYGLASS, session, "builder_target1",
                () -> authorized(player, menu, current -> select(player, current, true, true)));
        add(menu, 16, Material.SPYGLASS, session, "builder_target2",
                () -> authorized(player, menu, current -> select(player, current, false, true)));
        add(menu, 19, Material.PISTON, session, "builder_expand",
                () -> authorized(player, menu, current -> resize(player, current, state.options.amount())));
        add(menu, 21, Material.STICKY_PISTON, session, "builder_contract",
                () -> authorized(player, menu, current -> resize(player, current, -state.options.amount())));
        if (state.selectionWorld == loadedWorld(player)) {
            if (state.first != null) menu.setItemStack(28, ActionMenu.control(icon(Material.LIME_DYE, label(session, "builder_pos1"))
                    .withLore(Component.text(state.first.toString()))));
            if (state.second != null) menu.setItemStack(30, ActionMenu.control(icon(Material.RED_DYE, label(session, "builder_pos2"))
                    .withLore(Component.text(state.second.toString()))));
        }
        menu.button(49, InventoryMenusPaperArt.navigation("back", icon(Material.COMPASS, label(session, "builder_back"))),
                () -> open(player, session, GuiSound.SELECT));
        BedrockInventoryBridge.open(player, menu);
    }

    private void select(Player player, Session session, boolean start, boolean targeted) {
        if (selectPoint(player, session, start,
                () -> targeted ? player.getTargetBlockPosition(6) : player.getPosition())) {
            GuiSound.SELECT.play(player);
            selection(player, session);
        }
    }

    public boolean selectPoint(Player player, Session session, boolean start, Supplier<Point> target) {
        var world = loadedWorld(player);
        if (closed) return false;
        if (world == null) {
            tell(player, session, "builder_world");
            return false;
        }
        Point position = target.get();
        if (position == null) {
            tell(player, session, "builder_no_target");
            return false;
        }
        var state = states.computeIfAbsent(player, ignored -> new State());
        Cell point = Cell.at(position);
        state.select(world, point, start);
        state.pending = null;
        updatePreview(player, state);
        tell(player, session, "builder_point_set", start ? 1 : 2, point);
        return true;
    }

    public void clearSelection(Player player, Session session) {
        var state = states.get(player);
        if (state != null) {
            state.first = null;
            state.second = null;
            state.selectionWorld = null;
            if (state.pending != null && state.pending.operation().usesSelection()) state.pending = null;
            state.preview.clear(player);
        }
        tell(player, session, "builder_selection_cleared");
    }

    private void hidePreview(Player player) {
        var state = states.get(player);
        if (state != null) state.preview.clear(player);
    }

    private void updatePreview(Player player, State state) {
        synchronized (state.preview) {
            if (closed || states.get(player) != state || state.selectionWorld == null
                    || player.getInstance() != state.selectionWorld || !access.ready(player, sessions.get(player))
                    || !access.maySuggest(player)) {
                state.preview.clear(player);
                return;
            }
            var a = state.first == null ? state.second : state.first;
            var b = state.second == null ? state.first : state.second;
            state.preview.show(player, Region.between(a, b), state.first != null && state.second != null,
                    BedrockInventoryBridge.isBedrock(player));
        }
    }

    private void resize(Player player, Session session, int change) {
        var state = states.get(player);
        Region selection = state.selection(loadedWorld(player));
        if (selection == null) {
            tell(player, session, "builder_no_selection");
            return;
        }
        Region resized = selection.resize(state.options.direction(), change);
        state.first = resized.min();
        state.second = resized.max();
        updatePreview(player, state);
        state.pending = null;
        GuiSound.SELECT.play(player);
        selection(player, session);
    }

    private void options(Player player, Session session) {
        var state = states.get(player);
        if (state == null) return;
        var options = state.options;
        var menu = menu(session, "builder_options");
        menu.button(10, icon(options.material().air() ? Material.BARRIER : options.material().material(),
                label(session, "builder_material")).withLore(blockName(options.material())), () -> {
            GuiSound.SELECT.play(player);
            chooseMaterial(player, session, false);
        });
        menu.button(11, icon(options.replaceFrom().air() ? Material.BARRIER : options.replaceFrom().material(),
                label(session, "builder_replace_from")).withLore(blockName(options.replaceFrom())), () -> {
            GuiSound.SELECT.play(player);
            chooseMaterial(player, session, true);
        });
        number(player, menu, 19, session, "builder_radius", options.radius(), 32,
                value -> setOptions(player, session, new Options(options.material(), options.replaceFrom(), value,
                        options.height(), options.amount(), options.direction(), options.ignoreAir())));
        number(player, menu, 23, session, "builder_height", options.height(), 64,
                value -> setOptions(player, session, new Options(options.material(), options.replaceFrom(),
                        options.radius(), value, options.amount(), options.direction(), options.ignoreAir())));
        number(player, menu, 28, session, "builder_amount", options.amount(), 64,
                value -> setOptions(player, session, new Options(options.material(), options.replaceFrom(),
                        options.radius(), options.height(), value, options.direction(), options.ignoreAir())));
        add(menu, 32, Material.COMPASS, session, options.direction().key(), () -> {
            GuiSound.TOGGLE.play(player);
            var values = Direction.values();
            var next = values[(options.direction().ordinal() + 1) % values.length];
            setOptions(player, session, new Options(options.material(), options.replaceFrom(),
                    options.radius(), options.height(), options.amount(), next, options.ignoreAir()));
        });
        var ignoreAirIcon = icon(options.ignoreAir() ? Material.LIME_DYE : Material.GRAY_DYE,
                label(session, options.ignoreAir() ? "builder_ignore_air_on" : "builder_ignore_air_off"));
        if (!options.ignoreAir()) ignoreAirIcon = InventoryMenusPaperArt.icon("unset", ignoreAirIcon);
        menu.button(33, ignoreAirIcon, () -> {
            GuiSound.TOGGLE.play(player);
            setOptions(player, session, new Options(options.material(), options.replaceFrom(),
                    options.radius(), options.height(), options.amount(), options.direction(), !options.ignoreAir()));
        });
        menu.button(49, InventoryMenusPaperArt.navigation("back", icon(Material.COMPASS, label(session, "builder_back"))),
                () -> open(player, session, GuiSound.SELECT));
        BedrockInventoryBridge.open(player, menu);
    }

    private void chooseMaterial(Player player, Session session, boolean replaceFrom) {
        var menu = menu(session, replaceFrom ? "builder_replace_from" : "builder_material");
        int i = 0;
        for (Block block : MATERIALS) {
            var item = icon(block.air() ? Material.BARRIER : block.material(), blockName(block));
            menu.button(i++, item, () -> {
                GuiSound.SELECT.play(player);
                changeMaterial(player, session, replaceFrom, block);
            });
        }
        var held = Block.fromKey(player.getItemInMainHand().material().key());
        if (held != null && !held.air() && held.blockEntityType() == null && !MATERIALS.contains(held)) {
            menu.button(26, icon(held.material(), label(session, "builder_use_held")).withLore(blockName(held)), () -> {
                GuiSound.SELECT.play(player);
                changeMaterial(player, session, replaceFrom, held);
            });
        }
        menu.button(49, InventoryMenusPaperArt.navigation("back", icon(Material.COMPASS, label(session, "builder_back"))), () -> {
            GuiSound.SELECT.play(player);
            options(player, session);
        });
        BedrockInventoryBridge.open(player, menu);
    }

    private void changeMaterial(Player player, Session session, boolean replaceFrom, Block block) {
        var previous = states.get(player).options;
        setOptions(player, session, new Options(replaceFrom ? previous.material() : block,
                replaceFrom ? block : previous.replaceFrom(), previous.radius(), previous.height(),
                previous.amount(), previous.direction(), previous.ignoreAir()));
    }

    private void setOptions(Player player, Session session, Options options) {
        var state = states.get(player);
        if (state == null) return;
        state.options = options;
        state.pending = null;
        options(player, session);
    }

    private void number(Player player, ActionMenu menu, int from, Session session, String key, int value, int max,
                        java.util.function.IntConsumer update) {
        menu.button(from, InventoryMenusPaperArt.icon("decrease", icon(Material.RED_CONCRETE, label(session, "builder_minus"))), () -> {
            GuiSound.TOGGLE.play(player);
            update.accept(Math.max(1, value - 1));
        });
        menu.setItemStack(from + 1, ActionMenu.control(icon(Material.PAPER, label(session, key, value))));
        menu.button(from + 2, InventoryMenusPaperArt.icon("increase", icon(Material.LIME_CONCRETE, label(session, "builder_plus"))), () -> {
            GuiSound.TOGGLE.play(player);
            update.accept(Math.min(max, value + 1));
        });
    }

    private void prepare(Player player, Session session, Operation operation) {
        var state = states.get(player);
        if (state == null) return;
        var request = prepareRequest(player, session, state, operation, state.options);
        if (request == null) return;
        state.pending = request;
        var menu = menu(session, "builder_confirm");
        menu.setItemStack(13, ActionMenu.control(icon(operation.icon, label(session, operation.key())).withLore(
                label(session, "builder_amount_blocks", request.estimate()), Component.text(request.origin().toString()))));
        menu.button(29, InventoryMenusPaperArt.icon("confirm", icon(Material.LIME_CONCRETE, label(session, "builder_apply"))),
                () -> authorized(player, menu, current -> {
                    GuiSound.CONFIRM.play(player);
                    apply(player, current, state, request, true);
                }));
        menu.button(33, InventoryMenusPaperArt.icon("cancel", icon(Material.RED_CONCRETE, label(session, "builder_cancel"))),
                () -> open(player, session, GuiSound.CANCEL));
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.SELECT.play(player);
    }

    public void executeWorldEdit(Player player, Session session, Operation operation, Block material, Block replaceFrom,
                          boolean ignoreAir) {
        if (closed) return;
        var state = states.computeIfAbsent(player, ignored -> new State());
        var prior = state.options;
        var options = new Options(material == null ? prior.material() : material,
                replaceFrom == null ? prior.replaceFrom() : replaceFrom,
                prior.radius(), prior.height(), prior.amount(), prior.direction(), ignoreAir);
        var request = prepareRequest(player, session, state, operation, options);
        if (request == null) return;
        state.pending = request;
        apply(player, session, state, request, false);
    }

    private Request prepareRequest(Player player, Session session, State state, Operation operation, Options options) {
        var world = loadedWorld(player);
        if (world == null) {
            tell(player, session, "builder_world");
            return null;
        }
        var region = state.selection(world);
        if (operation.usesSelection() && region == null) {
            tell(player, session, "builder_no_selection");
            return null;
        }
        if (operation.usesClipboard() && state.clipboard == null) {
            tell(player, session, "builder_no_clipboard");
            return null;
        }
        Edit previous = operation == Operation.UNDO ? state.undo : operation == Operation.REDO ? state.redo : null;
        if ((operation == Operation.UNDO || operation == Operation.REDO) && (previous == null || previous.world() != world)) {
            tell(player, session, "builder_no_history");
            return null;
        }
        if (operation == Operation.STACK && options.amount() > 16) {
            tell(player, session, "builder_stack_limit");
            return null;
        }
        var request = new Request(world, operation, region, Cell.at(player.getPosition()), state.clipboard, options, previous);
        if (request.estimate() > maxBlocks) {
            tell(player, session, "builder_limit", request.estimate(), maxBlocks);
            return null;
        }
        return request;
    }

    private void apply(Player player, Session session, State state, Request request, boolean closeMenu) {
        var operation = request.operation();
        if (states.get(player) != state || state.pending != request || loadedWorld(player) != request.world()
                || operation.usesSelection() && !Objects.equals(state.selection(request.world()), request.selection())
                || operation.usesClipboard() && state.clipboard != request.clipboard()
                || operation.usesOrigin() && !Cell.at(player.getPosition()).equals(request.origin())
                || operation == Operation.UNDO && state.undo != request.previous()
                || operation == Operation.REDO && state.redo != request.previous()) {
            tell(player, session, "builder_stale");
            return;
        }
        if (!editing.compareAndSet(false, true)) {
            tell(player, session, "request_pending");
            return;
        }
        state.pending = null;
        if (closeMenu) player.closeInventory();
        long generation = session.characterGeneration;
        workers.execute(ApiConnectionStatus.forSender(player, () -> {
            BuilderEdits.Result result = null;
            String failure = "builder_stale";
            try {
                BooleanSupplier canWrite = () -> !closed && access.ready(player, session)
                        && access.maySuggest(player) && generation == session.characterGeneration
                        && player.getInstance() == request.world()
                        && (!operation.usesOrigin() || Cell.at(player.getPosition()).equals(request.origin()));
                if (canWrite.getAsBoolean()) result = BuilderEdits.execute(request, maxBlocks, canWrite);
            } catch (IllegalArgumentException rejected) {
                var key = rejected.getMessage();
                failure = key != null && key.startsWith("builder_") ? key : "builder_failed";
                if (failure.equals("builder_failed")) LOG.log(System.Logger.Level.WARNING, "建築操作を完了できませんでした。", rejected);
            } catch (RuntimeException rejected) {
                failure = "builder_failed";
                LOG.log(System.Logger.Level.WARNING, "建築操作を完了できませんでした。", rejected);
            }
            var completed = result;
            var error = failure;
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                try {
                    if (closed || !sessions.isCurrent(player, session) || states.get(player) != state) return;
                    if (completed != null) rememberEdit(state, operation, completed);
                    if (!access.ready(player, session) || generation != session.characterGeneration
                            || player.getInstance() != request.world()) return;
                    if (completed == null) tell(player, session, error);
                    else finish(player, session, state, request, completed);
                } finally {
                    editing.set(false);
                }
            });
        }));
    }

    private static void rememberEdit(State state, Operation operation, BuilderEdits.Result result) {
        if (result.edit() == null || result.blocks() == 0) return;
        if (operation == Operation.UNDO) {
            state.redo = result.edit();
            state.undo = null;
        } else {
            state.undo = result.edit();
            state.redo = null;
        }
    }

    private void finish(Player player, Session session, State state, Request request, BuilderEdits.Result result) {
        if (result.clipboard() != null) state.clipboard = result.clipboard();
        if (result.blocks() > 0 && request.operation() == Operation.MOVE
                && Objects.equals(state.selection(request.world()), request.selection())) {
            Region moved = request.selection().moved(request.options().direction(), request.options().amount());
            state.first = moved.min();
            state.second = moved.max();
            updatePreview(player, state);
        }
        tell(player, session, result.saved() ? "builder_done" : "builder_save_failed", result.blocks());
    }

    private void upload(Player player, Session session) {
        if (schematics == null || uploadPage == null) {
            tell(player, session, "builder_web_unavailable");
            return;
        }
        request(player, session, () -> schematics.issueTicket(player.getUuid()), ticket -> {
            if (ticket == null || ticket.isBlank()) {
                tell(player, session, "builder_web_failed");
                return;
            }
            var url = uploadPage + "?token=" + URLEncoder.encode(ticket, StandardCharsets.UTF_8);
            player.closeInventory();
            player.sendMessage(messages.system(session.language, "builder_web_link").clickEvent(ClickEvent.openUrl(url)));
        });
    }

    private void registered(Player player, Session session) {
        if (schematics == null) {
            tell(player, session, "builder_web_unavailable");
            return;
        }
        request(player, session, () -> schematics.registered(player.getUuid()), entries -> {
            if (entries.isEmpty()) tell(player, session, "builder_web_empty");
            else showRegistered(player, session, entries, 0);
        });
    }

    private void showRegistered(Player player, Session session, List<BuilderSchematicApi.Entry> entries, int page) {
        var menu = menu(session, "builder_registered");
        int start = page * PAGE, end = Math.min(start + PAGE, entries.size());
        for (int i = start; i < end; i++) {
            var entry = entries.get(i);
            menu.button(i - start, icon(Material.PAPER, Component.text(entry.name())).withLore(label(session, "builder_web_load")),
                    () -> authorized(player, menu, current -> {
                        GuiSound.SELECT.play(player);
                        load(player, current, entry);
                    }));
        }
        if (page > 0) add(menu, 45, Material.ARROW, session, "world_menu_previous", () -> {
            GuiSound.PAGE.play(player);
            showRegistered(player, session, entries, page - 1);
        });
        menu.button(49, InventoryMenusPaperArt.navigation("back", icon(Material.COMPASS, label(session, "builder_back"))),
                () -> open(player, session, GuiSound.SELECT));
        if (end < entries.size()) add(menu, 53, Material.ARROW, session, "world_menu_next", () -> {
            GuiSound.PAGE.play(player);
            showRegistered(player, session, entries, page + 1);
        });
        BedrockInventoryBridge.open(player, menu);
    }

    private void load(Player player, Session session, BuilderSchematicApi.Entry entry) {
        request(player, session, () -> SchematicImportValidator.read(schematics.read(entry.id(), player.getUuid()), maxBlocks),
                clipboard -> {
                    var state = states.computeIfAbsent(player, ignored -> new State());
                    state.clipboard = clipboard;
                    tell(player, session, "builder_web_loaded", entry.name(), clipboard.cells().size());
                    open(player, session);
                });
    }

    private <T> void request(Player player, Session session, Callable<T> query, Consumer<T> response) {
        if (closed) return;
        if (schematicRequests.size() >= MAX_SCHEMATIC_REQUESTS || !schematicRequests.add(player)) {
            tell(player, session, "request_pending");
            return;
        }
        var page = BedrockInventoryBridge.page(player.getOpenInventory());
        var world = player.getInstance();
        workers.execute(ApiConnectionStatus.forSender(player, () -> {
            T value = null;
            try {
                if (!closed && access.ready(player, session)) value = query.call();
            } catch (Exception failure) {
                LOG.log(System.Logger.Level.WARNING, "建築ファイルの処理に失敗しました。", failure);
            }
            T result = value;
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                schematicRequests.remove(player);
                if (closed || !access.ready(player, session) || world != player.getInstance()
                        || page != BedrockInventoryBridge.page(player.getOpenInventory())) return;
                if (result == null) {
                    tell(player, session, "builder_web_failed");
                } else {
                    access.run(player, current -> {
                        if (!closed && player.getInstance() == world
                                && page == BedrockInventoryBridge.page(player.getOpenInventory())) response.accept(result);
                    });
                }
            });
        }));
    }


    private void poll() {
        if (closed || !polling.compareAndSet(false, true)) return;
        workers.execute(() -> {
            try {
                for (var entry : schematics.pending().stream().limit(16).toList()) {
                    if (closed) return;
                    byte[] input = schematics.read(entry.id(), null);
                    if (input == null) continue;
                    String error = null;
                    try {
                        SchematicImportValidator.read(input, maxBlocks);
                    } catch (SchematicImportValidator.Incompatible incompatible) {
                        error = "incompatible_schematic";
                    } catch (IOException invalid) {
                        error = "invalid_schematic";
                    }
                    if (!closed) schematics.decide(entry.id(), error);
                }
            } catch (IOException | RuntimeException failure) {
                long now = System.nanoTime();
                if (lastPollWarning == 0 || now - lastPollWarning >= TimeUnit.MINUTES.toNanos(1)) {
                    lastPollWarning = now;
                    LOG.log(System.Logger.Level.WARNING, "検証待ちの建築ファイルを処理できませんでした。", failure);
                }
            } finally {
                polling.set(false);
            }
        });
    }

    private void authorized(Player player, ActionMenu menu, Consumer<Session> action) {
        if (closed) return;
        access.run(player, session -> {
            if (!closed && BedrockInventoryBridge.page(player.getOpenInventory()) == menu) action.accept(session);
        });
    }

    public InstanceContainer loadedWorld(Player player) {
        if (!(player.getInstance() instanceof InstanceContainer instance)) return null;
        return worlds.names().stream().anyMatch(id -> worlds.instance(id) == instance) ? instance : null;
    }

    private static JsonObject config(Path file) throws IOException {
        if (Files.notExists(file)) return new JsonObject();
        try {
            return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        } catch (RuntimeException invalid) {
            throw new IOException("builder.json の形式が不正です。", invalid);
        }
    }

    private static URI webPage(String base) throws IOException {
        if (base.isBlank()) return null;
        try {
            URI uri = URI.create(base);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getQuery() == null && uri.getFragment() == null) {
                return URI.create(uri.toASCIIString().replaceAll("/+$", "") + "/Builder/Schematics");
            }
        } catch (IllegalArgumentException invalid) {
            throw new IOException("builder.json の Web URL が不正です。", invalid);
        }
        throw new IOException("builder.json の Web URL が不正です。");
    }

    private ActionMenu menu(Session session, String key) {
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, label(session, key));
        var panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(
                ItemStack.of(Material.GRAY_STAINED_GLASS_PANE).withCustomName(Component.space())));
        for (int slot = 0; slot < menu.getSize(); slot++) menu.setItemStack(slot, panel);
        return menu;
    }

    private void add(ActionMenu menu, int slot, Material material, Session session, String key, Runnable action) {
        menu.button(slot, icon(material, label(session, key)), action);
    }

    public Component label(Session session, String key, Object... values) {
        return messages.component(session.language, key,
                java.util.Arrays.stream(values).map(value -> Component.text(String.valueOf(value))).toArray(Component[]::new));
    }

    public void tell(Player player, Session session, String key, Object... values) {
        player.sendMessage(messages.system(session.language, key,
                java.util.Arrays.stream(values).map(value -> Component.text(String.valueOf(value))).toArray(Component[]::new)));
    }

    private static Component blockName(Block block) {
        return Component.translatable(block.translationKey());
    }

    private static ItemStack icon(Material material, Component name) {
        return ItemStack.of(material).withCustomName(name.decoration(TextDecoration.ITALIC, false));
    }

    @Override public void close() {
        closed = true;
        if (poll != null) poll.cancel();
        if (previewRefresh != null) previewRefresh.cancel();
        states.forEach((player, state) -> state.preview.clear(player));
        workers.shutdown();
        try {
            if (!workers.awaitTermination(15, TimeUnit.SECONDS)) workers.shutdownNow();
        } catch (InterruptedException interrupted) {
            workers.shutdownNow();
            Thread.currentThread().interrupt();
        }
        states.clear();
        schematicRequests.clear();
    }
}
