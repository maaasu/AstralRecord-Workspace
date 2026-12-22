package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.feature.challenge.hud.ChallengeHud.Cell;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud.Row;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud.Tone;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorCoord;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedObelisks.SectorNode;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedWorlds.MapInfo;
import dev.astralrecord.server.feature.world.stellaseed.StellaSeedWorlds.MapNode;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

/** 北固定の星標一覧。画面内の選択と、ワールドに残す案内先を分けて扱う。 */
final class StellaSeedAtlas {
    private static final String[] DIRECTIONS = {"北", "北東", "東", "南東", "南", "南西", "西", "北西"};
    private static final String[] ARROWS = {"north", "north_east", "east", "south_east", "south", "south_west", "west", "north_west"};

    private final Player player;
    private final Supplier<SectorCoord> location;
    private final Supplier<MapInfo> snapshot;
    private final BiPredicate<SectorCoord, SectorCoord> navigate;
    private final Map<SectorCoord, MapNode> nodes = new HashMap<>();
    private final Set<SectorCoord> frontier = new HashSet<>();
    private MapInfo info;
    private SectorCoord center;
    private SectorCoord focus;

    StellaSeedAtlas(Player player, Supplier<SectorCoord> location, Supplier<MapInfo> snapshot,
                    BiPredicate<SectorCoord, SectorCoord> navigate) {
        this.player = player;
        this.location = location;
        this.snapshot = snapshot;
        this.navigate = navigate;
    }

    boolean open() {
        center = currentSector();
        return show(GuiSound.OPEN);
    }

    private SectorCoord currentSector() {
        return location.get();
    }

    private boolean show(GuiSound sound) {
        MapInfo current = snapshot.get();
        if (current == null) {
            GuiSound.DENY.play(player);
            return false;
        }
        if (info != current) {
            nodes.clear();
            frontier.clear();
            for (var node : current.nodes()) {
                nodes.put(node.sector(), node);
                frontier.addAll(node.neighbors());
                if (info == null && node.selected()) focus = node.sector();
            }
            frontier.removeAll(nodes.keySet());
            info = current;
        }
        var page = render();
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu menu && menu.refreshFrom(page)) {
            BedrockInventoryBridge.refresh(player, menu);
        } else if (BedrockInventoryBridge.open(player, page) == null) {
            return false;
        }
        sound.play(player);
        return true;
    }

    private ActionMenu render() {
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("ステラマップ　" + info.name()));
        var here = currentSector();
        var focused = nodes.get(focus);
        int facing = Math.floorMod((int) Math.floor((player.getPosition().yaw() + 22.5) / 45) + 4, 8);
        var panel = ActionMenu.control(icon("panel", Material.GRAY_STAINED_GLASS_PANE, " "));
        var fog = ActionMenu.control(icon("cartograph_room_locked", Material.BLACK_STAINED_GLASS_PANE, "未解放"));
        var next = ActionMenu.control(icon("cartograph_room_available", Material.YELLOW_STAINED_GLASS_PANE,
                "選んだ星標をクリアすると解放"));
        for (int slot = 0; slot < 45; slot++) {
            SectorCoord at = new SectorCoord(center.x() + slot % 9 - 4, center.z() + slot / 9 - 2);
            var node = nodes.get(at);
            if (node != null) {
                menu.button(slot, marker(node, at.equals(here), facing), () -> {
                    focus = at;
                    if (Math.abs(at.x() - center.x()) == 4 || Math.abs(at.z() - center.z()) == 2) center = at;
                    show(GuiSound.SELECT);
                });
            } else if (frontier.contains(at)) {
                menu.setItemStack(slot, focused != null && focused.neighbors().contains(at) ? next : fog);
            } else {
                menu.setItemStack(slot, panel);
            }
        }

        pan(menu, 45, "previous", "西", -4, 0);
        pan(menu, 46, "up", "北", 0, -2);
        pan(menu, 47, "down", "南", 0, 2);
        pan(menu, 48, "next", "東", 4, 0);
        menu.button(49, icon("cartograph_direction_" + ARROWS[facing], Material.ARROW,
                "現在地に戻す", "北が上 ・ 現在の向きは" + DIRECTIONS[facing],
                "光る星標はクリア済み、暗い印は未解放",
                "星標を選ぶと解放予定の場所が黄色になります"), () -> {
            center = currentSector();
            focus = null;
            show(GuiSound.PAGE);
        });
        if (focused == null) {
            menu.setItemStack(50, ActionMenu.control(icon("guide", Material.KNOWLEDGE_BOOK,
                    "星標を選んでください", "星標を選択して案内や移動を利用できます。")));
            menu.setItemStack(51, panel);
            menu.setItemStack(52, panel);
        } else {
            menu.button(50, marker(focused, false, facing)
                    .withCustomName(Component.text(focused.name() + "を地図の中央に表示", NamedTextColor.GOLD)), () -> {
                center = focus;
                show(GuiSound.PAGE);
            });
            var route = route(info, focused, here);
            if (focused.selected()) {
                menu.button(51, icon("cancel", Material.RED_CONCRETE, "案内をやめる"), () -> apply(null, null));
            } else if (focused.area() != null && route.via() != null) {
                menu.button(51, icon("guide", Material.KNOWLEDGE_BOOK, "ここまで案内", focused.name(),
                        description(player.getPosition(), focused.position())), () -> apply(focused.sector(), null));
            } else {
                menu.setItemStack(51, panel);
            }
            var action = route.via() == null
                    ? icon("guide", Material.KNOWLEDGE_BOOK, route.action(), focused.name(),
                            description(player.getPosition(), focused.position()))
                    : icon("confirm", Material.LIME_CONCRETE, route.action(),
                        "移動先　" + route.via().name() + "（無料）",
                        focused.cleared() ? "クリア済みの場所へ移動します。"
                                : "到着後　" + focused.name() + "まで" + description(route.via().position(), focused.position()));
            menu.button(52, action, () -> apply(route.goal(), route.travel()));
        }
        menu.button(53, icon("close", Material.BARRIER, "地図を閉じる"), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        return menu;
    }

    record Route(SectorCoord goal, MapNode via) {
        SectorCoord travel() { return via == null ? null : via.sector(); }
        String action() {
            if (goal == null) return "ここへ移動";
            return via == null ? "ここから案内" : "近くまで移動して案内";
        }
    }

    /** GUI と測量卓で同じ移動先を使う。未攻略の台座そのものには転送しない。 */
    static Route route(MapInfo info, MapNode focused, SectorCoord here) {
        if (focused.cleared()) return new Route(null, focused);
        MapNode via = info.nodes().stream().filter(MapNode::cleared)
                .min(Comparator.comparingDouble(n -> n.position().distanceSquared(focused.position())))
                .orElse(info.nodes().getFirst());
        return new Route(focused.sector(), here.equals(via.sector()) ? null : via);
    }

    private void apply(SectorCoord goal, SectorCoord travel) {
        if (snapshot.get() != info) {
            show(GuiSound.DENY);
            return;
        }
        if (navigate.test(goal, travel)) {
            GuiSound.CONFIRM.play(player);
        } else {
            GuiSound.DENY.play(player);
        }
    }

    private void pan(ActionMenu menu, int slot, String role, String name, int dx, int dz) {
        // 星標が存在する範囲を越えてページを送らない。離れた枝は空白のページを経由しても参照できる。
        boolean enabled = frontier.stream().anyMatch(s -> (s.x() - center.x()) * dx > dx * dx
                || (s.z() - center.z()) * dz > dz * dz);
        var button = InventoryMenusPaperArt.navigation(enabled ? role : "disabled",
                ItemStack.of(Material.PLAYER_HEAD).withCustomName(Component.text(name + "側を表示",
                        enabled ? NamedTextColor.AQUA : NamedTextColor.GRAY)));
        if (!enabled) menu.setItemStack(slot, ActionMenu.control(button));
        else menu.button(slot, button, () -> {
            center = new SectorCoord(center.x() + dx, center.z() + dz);
            show(GuiSound.PAGE);
        });
    }

    private ItemStack marker(MapNode node, boolean here, int facing) {
        boolean hub = node.area() == null;
        SectorCoord at = node.sector();
        String title = (here ? "現在地　" : "") + node.name();
        var lore = new ArrayList<Component>();
        if (!hub) {
            lore.add(Component.text((node.cleared() ? "クリア済み・再挑戦可" : "挑戦可")
                    + "　推奨 Tier " + at.recommendedTier(), node.cleared() ? NamedTextColor.GOLD : NamedTextColor.AQUA));
            lore.addAll(node.area().features());
            long count = node.neighbors().stream().filter(frontier::contains).count();
            lore.add(Component.text("新規解放　" + count + " か所", NamedTextColor.WHITE));
        }
        lore.add(Component.text(description(player.getPosition(), node.position()), NamedTextColor.GRAY));
        lore.add(Component.text("区画　" + at.x() + ", " + at.z(), NamedTextColor.GRAY));
        if (node.selected()) lore.add(Component.text("案内中", NamedTextColor.GREEN));
        if (at.equals(focus)) lore.add(Component.text("選択中", NamedTextColor.GOLD));

        Material material = here ? Material.RECOVERY_COMPASS : hub ? Material.EMERALD_BLOCK : node.area().icon();
        String role = here ? "cartograph_room_current_" + ARROWS[facing] : hub ? "cartograph_room_entrance"
                : "stella_" + node.area().id();
        return InventoryMenusPaperArt.icon(role, ItemStack.of(material)
                .withCustomName(Component.text(title, hub ? NamedTextColor.AQUA : node.area().accentColor()))
                .withLore(lore).with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, node.cleared() && !hub));
    }

    private static ItemStack icon(String role, Material material, String name, String... lore) {
        var item = ItemStack.of(material).withCustomName(Component.text(name, NamedTextColor.AQUA));
        if (lore.length > 0) item = item.withLore(List.of(lore).stream().<Component>map(
                s -> Component.text(s, NamedTextColor.GRAY)).toList());
        return InventoryMenusPaperArt.icon(role, item);
    }

    static String description(Pos from, Pos to) {
        double dx = to.x() - from.x(), dz = to.z() - from.z();
        int dy = to.blockY() - from.blockY();
        int direction = Math.floorMod((int) Math.round(Math.atan2(dx, -dz) / (Math.PI / 4)), 8);
        long distance = Math.round(Math.hypot(dx, dz));
        String height = dy == 0 ? "同じ高さ" : Math.abs(dy) + "m" + (dy > 0 ? "上" : "下");
        return (distance == 0 ? "足元" : DIRECTIONS[direction] + " " + distance + "m") + "・" + height;
    }

    static List<Row> hud(Pos pos, SectorNode current, SectorNode goal, int cleared, int total) {
        var count = new Row(new Cell("開拓", cleared + "/" + total, Tone.GOLD),
                new Cell("未攻略", String.valueOf(total - cleared), Tone.WHITE));
        var here = new Row(new Cell("現在地", current == null ? "中央広場" : current.area.displayName(), Tone.WHITE));
        if (goal == null) return List.of(count, here);
        return List.of(count, here,
                new Row(new Cell("目的地", goal.area.displayName() + " T" + goal.sector.recommendedTier(), Tone.GOLD)),
                new Row(new Cell("方角", description(pos, goal.origin), Tone.WHITE)));
    }

    static List<Row> tableHud(Player player, String name, String action) {
        return List.of(new Row(new Cell("測量卓", name, Tone.GOLD)),
                new Row(new Cell(BedrockInventoryBridge.isBedrock(player) ? "タップ" : "クリック", action, Tone.WHITE)));
    }

    /** 案内は本人だけに送り、遠距離でも足元に進行方向を出す。 */
    static void guide(Player player, SectorNode goal) {
        Pos from = player.getPosition(), to = goal.origin;
        double dx = to.x() - from.x(), dz = to.z() - from.z();
        double distance = Math.hypot(dx, dz);
        var dust = Particle.DUST.withProperties(new Color(goal.area.particleRgb()), 1.25f);
        if (distance < 48) {
            player.sendPacket(new ParticlePacket(dust, false, false, to.x(), to.y() + 7, to.z(),
                    .12f, 2f, .12f, 0, 10));
        }
        if (distance < 1) return;
        for (int i = 1; i <= 4; i++) {
            double t = Math.min(distance, i * .7) / distance;
            player.sendPacket(new ParticlePacket(dust, false, false, from.x() + dx * t,
                    from.y() + .25 + Math.clamp(to.y() - from.y(), -1.0, 1.0) * t,
                    from.z() + dz * t, .05f, .04f, .05f, 0, 1));
        }
    }
}
