package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.feature.challenge.hud.ChallengeHud.Cell;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud.Row;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud.Tone;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapViewState.Bounds;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapViewState.ControlAction;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapViewState.ViewSnapshot;
import dev.astralrecord.server.feature.world.stellaseed.StellaMapViewState.ZoomLevel;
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

/** 北固定の星標一覧。拡大縮小・移動・全体表示・選択・案内をすべて左クリック／タップのみで操作できる。 */
final class StellaSeedAtlas {
    private static final String[] DIRECTIONS = {"北", "北東", "東", "南東", "南", "南西", "西", "北西"};
    private static final String[] ARROWS = {"north", "north_east", "east", "south_east", "south", "south_west", "west", "north_west"};
    private static final int GRID_COLS = 9;
    private static final int GRID_ROWS = 4;

    private final Player player;
    private final Supplier<SectorCoord> location;
    private final Supplier<MapInfo> snapshot;
    private final StellaMapViewState view;
    private final BiPredicate<SectorCoord, SectorCoord> navigate;
    private final Runnable onViewChanged;
    private final Map<SectorCoord, MapNode> nodes = new HashMap<>();
    private final Set<SectorCoord> frontier = new HashSet<>();
    private MapInfo info;
    private Bounds bounds = Bounds.EMPTY;
    private SectorCoord focus;

    StellaSeedAtlas(Player player, Supplier<SectorCoord> location, Supplier<MapInfo> snapshot,
                    StellaMapViewState view, BiPredicate<SectorCoord, SectorCoord> navigate,
                    Runnable onViewChanged) {
        this.player = player;
        this.location = location;
        this.snapshot = snapshot;
        this.view = view;
        this.navigate = navigate;
        this.onViewChanged = onViewChanged;
    }

    boolean open() {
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
            var coords = new ArrayList<SectorCoord>(current.nodes().size());
            for (var node : current.nodes()) {
                nodes.put(node.sector(), node);
                coords.add(node.sector());
                frontier.addAll(node.neighbors());
                if (info == null && node.selected()) focus = node.sector();
            }
            frontier.removeAll(nodes.keySet());
            bounds = Bounds.of(coords);
            info = current;
            if (focus == null) focus = view.selected();
            if (focus != null && !nodes.containsKey(focus)) focus = null;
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
        ViewSnapshot snap = view.snapshot(bounds);
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW,
                Component.text("ステラマップ　" + info.name() + "　[" + snap.shortLabel() + "]"));
        var here = currentSector();
        var focused = focus == null ? null : nodes.get(focus);
        int facing = Math.floorMod((int) Math.floor((player.getPosition().yaw() + 22.5) / 45) + 4, 8);
        var panel = ActionMenu.control(icon("panel", Material.GRAY_STAINED_GLASS_PANE, " "));
        var fog = ActionMenu.control(icon("cartograph_room_locked", Material.BLACK_STAINED_GLASS_PANE, "未解放"));
        var next = ActionMenu.control(icon("cartograph_room_available", Material.YELLOW_STAINED_GLASS_PANE,
                "選んだ星標をクリアすると解放"));

        // 近距離（9×9 以下）は 1 区画 = 1 スロット。広域・全体表示は縦横別の区画幅で全範囲を漏れなく集約する。
        boolean overviewGrid = snap.effectiveSpan() > GRID_COLS;
        if (!overviewGrid) {
            int cx = (int) Math.round(snap.centerX());
            int cz = (int) Math.round(snap.centerZ());
            for (int slot = 0; slot < GRID_COLS * GRID_ROWS; slot++) {
                int col = slot % GRID_COLS - GRID_COLS / 2;
                int row = slot / GRID_COLS - 1;
                SectorCoord at = new SectorCoord(cx + col, cz + row);
                var node = nodes.get(at);
                if (node != null) {
                    menu.button(slot, marker(node, at.equals(here), facing), () -> {
                        focus = at;
                        view.select(at, false, bounds);
                        if (Math.abs(col) >= GRID_COLS / 2 || row <= -1 || row >= GRID_ROWS - 2) {
                            view.centerOn(at, bounds);
                        }
                        onViewChanged.run();
                        show(GuiSound.SELECT);
                    });
                } else if (frontier.contains(at)) {
                    menu.setItemStack(slot, focused != null && focused.neighbors().contains(at) ? next : fog);
                } else {
                    menu.setItemStack(slot, panel);
                }
            }
        } else {
            double cellSizeX = snap.effectiveSpan() / (double) GRID_COLS;
            double cellSizeZ = snap.effectiveSpan() / (double) GRID_ROWS;
            double startX = snap.centerX() - (GRID_COLS / 2.0) * cellSizeX;
            double startZ = snap.centerZ() - (GRID_ROWS / 2.0) * cellSizeZ;
            var buckets = new HashMap<Integer, List<MapNode>>();
            for (MapNode n : nodes.values()) {
                int col = (int) Math.floor((n.x() - startX) / cellSizeX);
                int row = (int) Math.floor((n.z() - startZ) / cellSizeZ);
                if (col < 0 || col >= GRID_COLS || row < 0 || row >= GRID_ROWS) continue;
                buckets.computeIfAbsent(row * GRID_COLS + col, k -> new ArrayList<>()).add(n);
            }
            for (int slot = 0; slot < GRID_COLS * GRID_ROWS; slot++) {
                List<MapNode> group = buckets.get(slot);
                if (group == null || group.isEmpty()) {
                    menu.setItemStack(slot, panel);
                } else if (group.size() == 1) {
                    MapNode only = group.getFirst();
                    SectorCoord at = only.sector();
                    menu.button(slot, marker(only, at.equals(here), facing), () -> {
                        focus = at;
                        view.select(at, false, bounds);
                        onViewChanged.run();
                        show(GuiSound.SELECT);
                    });
                } else {
                    int cleared = 0;
                    boolean containsHere = false;
                    boolean containsHub = false;
                    double avgX = 0, avgZ = 0;
                    for (MapNode n : group) {
                        if (n.cleared()) cleared++;
                        if (n.sector().equals(here)) containsHere = true;
                        if (n.area() == null) containsHub = true;
                        avgX += n.x();
                        avgZ += n.z();
                    }
                    double tx = avgX / group.size();
                    double tz = avgZ / group.size();
                    int total = group.size();
                    Material mat = containsHub ? Material.EMERALD_BLOCK
                            : cleared == total ? Material.GOLD_BLOCK
                            : cleared > 0 ? Material.COPPER_BLOCK : Material.OXIDIZED_COPPER;
                    String title = (containsHere ? "現在地周辺　" : "") + total + " エリア";
                    ItemStack stack = ItemStack.of(mat)
                            .withCustomName(Component.text(title, cleared == total ? NamedTextColor.GOLD : NamedTextColor.AQUA))
                            .withLore(List.of(
                                    Component.text("攻略済み　" + cleared + "/" + total, NamedTextColor.WHITE),
                                    Component.text("クリックしてこの地域を拡大表示", NamedTextColor.GRAY)));
                    menu.button(slot, stack, () -> {
                        view.zoomInto(tx, tz, bounds);
                        onViewChanged.run();
                        show(GuiSound.PAGE);
                    });
                }
            }
        }

        // 5 段目 (36..44): 移動・拡大縮小・全体表示・中央・現在地
        int panStep = snap.panStep();
        pan(menu, 36, "previous", "西へ移動（" + panStep + "区画）", -1, 0);
        pan(menu, 37, "up", "北へ移動（" + panStep + "区画）", 0, -1);
        pan(menu, 38, "down", "南へ移動（" + panStep + "区画）", 0, 1);
        pan(menu, 39, "next", "東へ移動（" + panStep + "区画）", 1, 0);

        boolean canZoomOut = snap.zoom() != ZoomLevel.FIT_ALL;
        var outBtn = icon(canZoomOut ? "minus" : "disabled",
                canZoomOut ? Material.COPPER_INGOT : Material.GRAY_DYE,
                canZoomOut ? "縮小（" + snap.zoom().zoomOut().label() + "）" : "最小倍率（全体表示中）",
                "現在: " + snap.shortLabel());
        if (canZoomOut) {
            menu.button(40, outBtn, () -> {
                view.zoomOut(bounds);
                onViewChanged.run();
                show(GuiSound.PAGE);
            });
        } else {
            menu.setItemStack(40, ActionMenu.control(outBtn));
        }

        menu.button(41, icon("globe", Material.FILLED_MAP,
                "全体表示（" + bounds.fitSpan() + "×" + bounds.fitSpan() + "）",
                "現在の表示: " + snap.shortLabel(),
                "開拓数: " + Math.max(0, nodes.size() - 1) + " エリア",
                "クリックで開拓範囲全体を表示"), () -> {
            view.fitAll(bounds);
            onViewChanged.run();
            show(GuiSound.PAGE);
        });

        boolean canZoomIn = snap.zoom() != ZoomLevel.ULTRA_CLOSE;
        var inBtn = icon(canZoomIn ? "plus" : "disabled",
                canZoomIn ? Material.GOLD_INGOT : Material.GRAY_DYE,
                canZoomIn ? "拡大（" + snap.zoom().zoomIn().label() + "）" : "最大倍率（超拡大中）",
                "現在: " + snap.shortLabel());
        if (canZoomIn) {
            menu.button(42, inBtn, () -> {
                view.zoomIn(bounds);
                onViewChanged.run();
                show(GuiSound.PAGE);
            });
        } else {
            menu.setItemStack(42, ActionMenu.control(inBtn));
        }

        menu.button(43, icon("cartograph_room_entrance", Material.LODESTONE,
                "中央広場へ戻す", "表示中心を原点 (0, 0) へ移動"), () -> {
            view.centerOnHub(bounds);
            onViewChanged.run();
            show(GuiSound.PAGE);
        });

        menu.button(44, icon("cartograph_direction_" + ARROWS[facing], Material.ARROW,
                "現在地に戻す", "北が上 ・ 向き: " + DIRECTIONS[facing],
                "現在区画: " + here.x() + ", " + here.z()), () -> {
            view.centerOn(here, bounds);
            onViewChanged.run();
            show(GuiSound.PAGE);
        });

        // 6 段目 (45..53): 選択中星標の詳細・中心表示・案内・移動・閉じる
        for (int s = 45; s < 53; s++) menu.setItemStack(s, panel);
        if (focused == null) {
            menu.setItemStack(45, ActionMenu.control(icon("guide", Material.KNOWLEDGE_BOOK,
                    "星標を選んでください", "星標を選択して案内や移動を利用できます。")));
        } else {
            menu.setItemStack(45, ActionMenu.control(marker(focused, focused.sector().equals(here), facing)));
            menu.button(47, icon("compass", Material.COMPASS,
                    focused.name() + "を中心に表示", "区画 " + focused.x() + ", " + focused.z()), () -> {
                view.centerOn(focused.sector(), bounds);
                onViewChanged.run();
                show(GuiSound.PAGE);
            });
            var route = route(info, focused, here);
            if (focused.selected()) {
                menu.button(49, icon("cancel", Material.RED_CONCRETE, "案内をやめる"), () -> apply(null, null));
            } else if (focused.area() != null && route.via() != null) {
                menu.button(49, icon("guide", Material.KNOWLEDGE_BOOK, "ここまで案内", focused.name(),
                        description(player.getPosition(), focused.position())), () -> apply(focused.sector(), null));
            }
            var action = route.via() == null
                    ? icon("guide", Material.KNOWLEDGE_BOOK, route.action(), focused.name(),
                            description(player.getPosition(), focused.position()))
                    : icon("confirm", Material.LIME_CONCRETE, route.action(),
                            "移動先　" + route.via().name() + "（無料）",
                            focused.cleared() ? "クリア済みの場所へ移動します。"
                                    : "到着後　" + focused.name() + "まで" + description(route.via().position(), focused.position()));
            menu.button(51, action, () -> apply(route.goal(), route.travel()));
        }
        menu.button(53, icon("close", Material.BARRIER, "地図を閉じる"), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        return menu;
    }

    /** 測量卓の模型をクリックしたときの確認 GUI（誤操作テレポート防止・Java/Bedrock 左クリック完結）。 */
    static boolean openConfirm(
            Player player,
            MapInfo info,
            MapNode focused,
            SectorCoord here,
            BiPredicate<SectorCoord, SectorCoord> navigate,
            Runnable onOpenFullMap) {
        if (info == null || focused == null || focused.area() == null) return false;
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW,
                Component.text("星標の確認　" + focused.name(), focused.area().accentColor()));
        var panel = ActionMenu.control(icon("panel", Material.GRAY_STAINED_GLASS_PANE, " "));
        for (int i = 0; i < menu.getSize(); i++) menu.setItemStack(i, panel);

        var lore = new ArrayList<Component>();
        lore.add(Component.text((focused.cleared() ? "クリア済み・再挑戦可" : "未攻略・挑戦可")
                + "　推奨 Tier " + focused.sector().recommendedTier(),
                focused.cleared() ? NamedTextColor.GOLD : NamedTextColor.AQUA));
        lore.addAll(StellaSectorMeta.features(focused.area(), focused.modifiers()));
        lore.add(Component.text("区画　" + focused.x() + ", " + focused.z(), NamedTextColor.GRAY));
        lore.add(Component.text(description(player.getPosition(), focused.position()), NamedTextColor.GRAY));
        menu.setItemStack(4, ActionMenu.control(InventoryMenusPaperArt.icon("stella_" + focused.area().id(),
                ItemStack.of(focused.area().icon())
                        .withCustomName(Component.text(focused.name(), focused.area().accentColor()))
                        .withLore(lore)
                        .with(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, focused.cleared()))));

        var route = route(info, focused, here);
        if (route.via() == null) {
            menu.button(11, icon("guide", Material.KNOWLEDGE_BOOK, "ここから案内を開始",
                    focused.name(), description(player.getPosition(), focused.position())), () -> {
                if (navigate.test(route.goal(), null)) GuiSound.CONFIRM.play(player);
                else GuiSound.DENY.play(player);
            });
        } else {
            String title = focused.cleared() ? "ここへ移動（無料）" : "最寄りへ移動して案内";
            menu.button(11, icon("confirm", Material.LIME_CONCRETE, title,
                    "移動先　" + route.via().name(),
                    focused.cleared() ? "クリア済みの星標へ直接移動します。"
                            : "到着後　" + focused.name() + "まで" + description(route.via().position(), focused.position())), () -> {
                if (navigate.test(route.goal(), route.travel())) GuiSound.CONFIRM.play(player);
                else GuiSound.DENY.play(player);
            });
            if (!focused.cleared()) {
                menu.button(13, icon("guide", Material.KNOWLEDGE_BOOK, "案内のみ開始",
                        "移動せずに現在地から案内を表示します。"), () -> {
                    if (navigate.test(focused.sector(), null)) GuiSound.CONFIRM.play(player);
                    else GuiSound.DENY.play(player);
                });
            }
        }
        menu.button(15, icon("globe", Material.FILLED_MAP, "全体地図を開く",
                "拡大・縮小・移動や他の星標の確認ができます。"), onOpenFullMap);
        menu.button(22, icon("close", Material.BARRIER, "キャンセル"), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        if (BedrockInventoryBridge.open(player, menu) == null) return false;
        GuiSound.OPEN.play(player);
        return true;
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
                .min(Comparator.comparingDouble(n -> distSq(n, focused)))
                .orElse(info.nodes().getFirst());
        return new Route(focused.sector(), here.equals(via.sector()) ? null : via);
    }

    private static double distSq(MapNode a, MapNode b) {
        double dx = a.x() - b.x();
        double dz = a.z() - b.z();
        return dx * dx + dz * dz;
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
        var button = InventoryMenusPaperArt.navigation(role,
                ItemStack.of(Material.PLAYER_HEAD).withCustomName(Component.text(name, NamedTextColor.AQUA)));
        menu.button(slot, button, () -> {
            view.pan(dx, dz, bounds);
            onViewChanged.run();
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
            lore.addAll(StellaSectorMeta.features(node.area(), node.modifiers()));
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
                new Cell("未攻略", String.valueOf(Math.max(0, total - cleared)), Tone.WHITE));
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
    static void guide(Player player, Pos targetPos, int particleRgb) {
        Pos from = player.getPosition(), to = targetPos;
        double dx = to.x() - from.x(), dz = to.z() - from.z();
        double distance = Math.hypot(dx, dz);
        var dust = Particle.DUST.withProperties(new Color(particleRgb), 1.25f);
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

    static void guide(Player player, SectorNode goal) {
        guide(player, goal.origin, goal.area.particleRgb());
    }
}
