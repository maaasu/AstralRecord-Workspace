package dev.astralrecord.server.feature.world.builder;

import static net.minestom.server.command.builder.arguments.ArgumentType.BlockState;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;

import dev.astralrecord.server.core.PlayerSessions.Session;
import dev.astralrecord.server.feature.world.builder.BuilderEdits.Operation;
import java.util.Arrays;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;
import dev.astralrecord.server.core.GameCommands;
import dev.astralrecord.server.shared.command.AdminCommandAccess;

/** WorldEdit の基本操作を既存の建築セッションと編集キューにつなぐ。 */
public final class BuilderWorldEditCommands {
    private static final Tag<Boolean> WAND = Tag.Boolean("astralrecord:builder_wand");

    private final BuilderCommands builder;
    private final AdminCommandAccess access;

    public BuilderWorldEditCommands(BuilderCommands builder, AdminCommandAccess access) {
        this.builder = builder;
        this.access = access;
    }

    public void register() {
        var material = BlockState("block");
        var source = BlockState("from");
        var commands = MinecraftServer.getCommandManager();
        commands.register(
                command("wand", "", (player, session, context) -> giveWand(player, session)),
                command("desel", "", (player, session, context) -> builder.clearSelection(player, session)),
                corner("pos1", true, false),
                corner("pos2", false, false),
                corner("hpos1", true, true),
                corner("hpos2", false, true),
                command("set", " <ブロック>", (player, session, context) ->
                        paint(player, session, Operation.SET, context.get(material), null), material),
                command("replace", " <置換元のブロックID> <置換先のブロック>", (player, session, context) ->
                        paint(player, session, Operation.REPLACE, context.get(material),
                                context.getRaw(source).contains("[") ? null : context.get(source)),
                        source, material),
                edit("copy", Operation.COPY),
                pasteCommand(),
                edit("undo", Operation.UNDO),
                edit("redo", Operation.REDO));

        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerBlockBreakEvent.class, event -> {
            var player = event.getPlayer();
            if (!holdingWand(player)) return;
            event.setCancelled(true);
            selectWithWand(player, event.getInstance(), event.getBlockPosition(), true);
        });
        events.addListener(PlayerBlockInteractEvent.class, event -> {
            var player = event.getPlayer();
            if (event.getHand() != PlayerHand.MAIN || !holdingWand(player)) return;
            event.setCancelled(true);
            event.setBlockingItemUse(true);
            selectWithWand(player, event.getInstance(), event.getBlockPosition(), false);
        });
    }

    private Command corner(String name, boolean first, boolean targeted) {
        return command(name, "", (player, session, context) ->
                builder.selectPoint(player, session, first,
                        () -> targeted ? player.getTargetBlockPosition(6) : player.getPosition()));
    }

    private Command edit(String name, Operation operation) {
        return command(name, "", (player, session, context) ->
                builder.executeWorldEdit(player, session, operation, null, null, false));
    }

    private Command pasteCommand() {
        var command = command("paste", "", (player, session, context) ->
                builder.executeWorldEdit(player, session, Operation.PASTE, null, null, false));
        command.addSyntax(authorized("//paste [-a]", 2, (player, session, context) ->
                builder.executeWorldEdit(player, session, Operation.PASTE, null, null, true)), Literal("-a"));
        return command;
    }

    private Command command(String name, String arguments, WorldEditAction action, Argument<?>... syntax) {
        // The Java client removes the first slash before transmitting the command.
        var command = new Command("/" + name);
        command.setCondition(access.condition(false));
        String usage = "//" + name + arguments;
        if (syntax.length == 0) {
            command.setDefaultExecutor(authorized(usage, 1, action));
        } else {
            command.setDefaultExecutor(authorized(usage, 0, action));
            command.addSyntax(authorized(usage, syntax.length + 1, action), syntax);
        }
        return command;
    }

    private CommandExecutor authorized(String usage, int words, WorldEditAction action) {
        return (sender, context) -> {
            if (!(sender instanceof Player player)) return;
            access.run(player, session -> {
                if (!GameCommands.hasTokenCount(context, words)) {
                    builder.tell(player, session, "builder_worldedit_usage", usage);
                    return;
                }
                action.run(player, session, context);
            });
        };
    }

    private void paint(Player player, Session session, Operation operation, Block block, Block source) {
        if (block == null || block.blockEntityType() != null || (operation == Operation.REPLACE && source == null)) {
            builder.tell(player, session, "builder_worldedit_block");
            return;
        }
        builder.executeWorldEdit(player, session, operation, block, source, false);
    }

    private void giveWand(Player player, Session session) {
        if (builder.loadedWorld(player) == null) {
            builder.tell(player, session, "builder_world");
            return;
        }
        if (player.getGameMode() != GameMode.CREATIVE) {
            builder.tell(player, session, "builder_wand_creative");
            return;
        }
        var inventory = player.getInventory();
        var wand = ItemStack.of(Material.WOODEN_AXE)
                .withCustomName(builder.label(session, "builder_wand_name").decoration(TextDecoration.ITALIC, false))
                .withTag(WAND, true);
        if (Arrays.stream(inventory.getItemStacks()).noneMatch(BuilderWorldEditCommands::isWand)
                && !inventory.addItemStack(wand)) {
            builder.tell(player, session, "builder_wand_full");
            return;
        }
        builder.tell(player, session, "builder_wand_use");
    }

    private void selectWithWand(Player player, Instance instance, Point position, boolean first) {
        access.run(player, session -> {
            if (player.getInstance() == instance && holdingWand(player)) {
                builder.selectPoint(player, session, first, () -> position);
            }
        });
    }

    private static boolean holdingWand(Player player) {
        return player.getGameMode() == GameMode.CREATIVE && isWand(player.getItemInMainHand());
    }

    private static boolean isWand(ItemStack item) {
        return item != null && item.material() == Material.WOODEN_AXE && Boolean.TRUE.equals(item.getTag(WAND));
    }

    @FunctionalInterface
    private interface WorldEditAction {
        void run(Player player, Session session, CommandContext context);
    }
}
