package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.core.PlayerSessions;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.skill.input.HotbarProjection;
import dev.astralrecord.server.feature.world.BlockReach;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.instance.RemoveEntityFromInstanceEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerHandAnimationEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerTickEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.client.play.ClientAttackPacket;
import net.minestom.server.network.packet.client.play.ClientInteractEntityPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.client.play.ClientUseItemPacket;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.packet.server.play.MapDataPacket;
import net.minestom.server.network.packet.server.play.SetPlayerInventorySlotPacket;
import net.minestom.server.tag.Tag;
import net.minestom.server.utils.inventory.PlayerInventoryUtils;

/** カルトグラフと同様、所有装備を上書きせず本人だけに地図を表示する。 */
public final class StellaCartography {
    private static final int MAP_ID = 1_900_000_001;
    private static final Tag<Frame> FRAME = Tag.Transient("astralrecord.stella_map");
    private static final Tag<StellaMapRaster.Survey> SURVEY = Tag.Transient("astralrecord.stella_survey");
    private static final Tag<Boolean> SNEAK = Tag.Transient("astralrecord.stella_map_sneak");
    private static final Tag<Long> TABLE_UNTIL = Tag.Transient("astralrecord.stella_map_table_until");
    private record Frame(int slot, ItemStack original, ItemStack map, byte[] colors) {}
    private final StellaSeedWorlds worlds;
    private final StellaSeedChallenges challenges;
    private final PlayerSessions sessions;
    private final MasterData masters;
    private final Consumer<Player> closeActionRing;

    public StellaCartography(StellaSeedWorlds worlds, StellaSeedChallenges challenges,
                             PlayerSessions sessions, MasterData masters, Consumer<Player> closeActionRing) {
        this.worlds = worlds;
        this.challenges = challenges;
        this.sessions = sessions;
        this.masters = masters;
        this.closeActionRing = closeActionRing;
    }

    public void register() {
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerTickEvent.class, e -> tick(e.getPlayer()));
        events.addListener(PlayerDisconnectEvent.class, e -> leave(e.getPlayer(), false));
        events.addListener(RemoveEntityFromInstanceEvent.class, e -> {
            if (e.getEntity() instanceof Player player) leave(player, true);
        });
        events.addListener(PlayerUseItemEvent.class, e -> {
            if (!e.isCancelled() && e.getHand() == PlayerHand.MAIN && use(e.getPlayer())) e.setCancelled(true);
        });
        events.addListener(PlayerHandAnimationEvent.class, e -> {
            if (!e.isCancelled() && e.getHand() == PlayerHand.MAIN && use(e.getPlayer())) e.setCancelled(true);
        });
        events.addListener(PlayerBlockInteractEvent.class, e -> {
            if (e.isCancelled() || e.getHand() != PlayerHand.MAIN) return;
            if (useTable(e.getPlayer(), e.getBlockPosition(), e.getCursorPosition())
                    || !e.isBlockingItemUse() && use(e.getPlayer())) {
                e.setBlockingItemUse(true);
                e.setCancelled(true);
            }
        });
    }

    /** 実ブロックに視線が当たらない上段の縮景・操作部品も、通常攻撃・リングの入力判定より先に受け取る。 */
    public void tablePacket(PlayerPacketEvent event) {
        if (event.isCancelled()) return;
        var player = event.getPlayer();
        switch (event.getPacket()) {
            case ClientAttackPacket attack when worlds.isTableReceiver(player, attack.targetId()) -> {
                event.setCancelled(true);
                useTable(player, player.getPosition(), null, null);
            }
            case ClientInteractEntityPacket interact when worlds.isTableReceiver(player, interact.targetId()) -> {
                event.setCancelled(true);
                if (interact.hand() == PlayerHand.MAIN) useTable(player, player.getPosition(), null, null);
            }
            case ClientPunchPacket ignored -> {
                if (useTable(player, player.getPosition(), null, null)) event.setCancelled(true);
            }
            case ClientUseItemPacket use when use.hand() == PlayerHand.MAIN -> {
                if (useTable(player, player.getPosition().withView(use.yaw(), use.pitch()), null, null)) {
                    event.setCancelled(true);
                    player.sendPacket(new AcknowledgeBlockChangePacket(use.sequence()));
                }
            }
            default -> { }
        }
    }

    public boolean useTable(Player player, Point block, Point cursor) {
        return useTable(player, player.getPosition(), block, cursor);
    }

    private boolean useTable(Player player, Pos view, Point block, Point cursor) {
        if (!worlds.nearMapTable(player)) return false;
        boolean base = block != null && worlds.isMapTable(player.getInstance(), block);
        if (player.getOpenInventory() != null || player.isDead() || player.getGameMode() == GameMode.SPECTATOR
                || StellaSeedTransfer.isLoading(player)) return base;
        var hit = worlds.tableAim(player, view);
        if (hit == null && !base) return false;
        if (hit == null && !(cursor == null ? BlockReach.isVisibleBlock(player, block)
                : BlockReach.canInteractBlock(player, block, cursor))) return true;
        if (recentTableUse(player)) return true;
        player.setTag(TABLE_UNTIL, player.getAliveTicks() + 6L);
        closeActionRing.accept(player);
        hide(player, true);
        if (hit != null && hit.isControl()) {
            if (worlds.applyTableControl(player, hit.control().action())) {
                GuiSound.PAGE.play(player);
            } else {
                GuiSound.DENY.play(player);
            }
        } else if (hit == null || hit.opensMap()) {
            if (!worlds.openMap(player)) GuiSound.DENY.play(player);
        } else if (hit.model().isCluster()) {
            if (worlds.zoomIntoCluster(player, hit.model())) {
                GuiSound.PAGE.play(player);
            } else {
                GuiSound.DENY.play(player);
            }
        } else if (worlds.useModel(player, hit.model())) {
            GuiSound.CONFIRM.play(player);
        } else {
            GuiSound.DENY.play(player);
        }
        return true;
    }

    private static boolean recentTableUse(Player player) {
        Long until = player.getTag(TABLE_UNTIL);
        return until != null && player.getAliveTicks() < until;
    }

    private boolean held(Player player) {
        if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR || StellaSeedTransfer.isLoading(player))
            return false;
        var session = sessions.gameplay(player);
        if (session == null || session.character == null) return false;
        var item = session.character.hotbar().get(player.getHeldSlot() + 1);
        if (item == null || !item.matches(player.getItemInMainHand())) return false;
        var definitions = session.inventoryDefinitions == null ? masters.snapshot() : session.inventoryDefinitions;
        var master = definitions.item(item.id());
        if (master == null || !master.has("equipment") || !master.get("equipment").isJsonObject()) return false;
        var equipment = master.getAsJsonObject("equipment");
        return equipment.has("tag") && equipment.get("tag").isJsonPrimitive()
                && "STELLA_MAP".equals(equipment.get("tag").getAsString());
    }

    private boolean use(Player player) {
        if (player.getOpenInventory() != null || !held(player)) return false;
        if (recentTableUse(player)) return true;
        hide(player, true);
        if (worlds.openMap(player)) return true;
        var info = challenges.mapInfo(player);
        if (info == null) return false;
        var survey = survey(player, info.token());
        showRunMenu(player, info, survey);
        return true;
    }

    private static StellaMapRaster.Survey survey(Player player, UUID token) {
        var survey = player.getTag(SURVEY);
        if (survey == null || !survey.token.equals(token)) {
            survey = new StellaMapRaster.Survey(token);
            player.setTag(SURVEY, survey);
        }
        return survey;
    }

    private void tick(Player player) {
        if (player.getAliveTicks() % 5 != 0) return;
        var instance = player.getInstance();
        boolean atlas = worlds.isStellaSeed(instance);
        var info = atlas ? null : challenges.mapInfo(player);
        if (!atlas && info == null) return;
        StellaMapRaster.Survey survey = null;
        if (info != null && !player.isDead() && player.getGameMode() != GameMode.SPECTATOR) {
            survey = survey(player, info.token());
            survey.walk(instance, player.getPosition());
        }
        boolean sneaking = player.isSneaking();
        boolean pressed = sneaking && !Boolean.TRUE.equals(player.getTag(SNEAK));
        if (pressed) player.setTag(SNEAK, true);
        else if (!sneaking && player.hasTag(SNEAK)) player.removeTag(SNEAK);
        if (player.getOpenInventory() != null || !held(player)) {
            hide(player, true);
            return;
        }
        if (pressed && use(player)) return;
        var party = instance.getPlayers().stream()
                .filter(other -> other != player && other.getGameMode() != GameMode.SPECTATOR)
                .map(Player::getPosition).toList();
        if (atlas) {
            var map = worlds.mapInfo(player);
            var view = worlds.viewSnapshot(player);
            if (map != null) display(player, StellaMapRaster.atlas(map, view, player.getPosition(), party).pixels);
        } else if (survey != null) {
            display(player, survey.draw(info, player.getPosition(), party).pixels);
        }
    }

    static List<ChallengeHud.Row> withSurvey(Player player, StellaSeedChallenges.MapInfo info, List<ChallengeHud.Row> rows) {
        var survey = player.getTag(SURVEY);
        if (survey == null || info == null || !survey.token.equals(info.token())) return rows;
        var result = new ArrayList<>(rows);
        long elapsed = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - survey.started);
        var point = info.exit() != null ? info.exit() : survey.returning ? survey.next(player.getPosition(), info.entry()) : info.entry();
        result.add(new ChallengeHud.Row(new ChallengeHud.Cell("経過", "%d:%02d".formatted(elapsed / 60, elapsed % 60), ChallengeHud.Tone.WHITE)));
        if (point != null) result.add(new ChallengeHud.Row(new ChallengeHud.Cell(
                survey.returning && info.exit() == null ? "帰り道" : "帰還口",
                StellaSeedAtlas.description(player.getPosition(), point), ChallengeHud.Tone.GOLD)));
        return List.copyOf(result);
    }

    private void showRunMenu(Player player, StellaSeedChallenges.MapInfo info, StellaMapRaster.Survey survey) {
        var menu = new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("ステラマップ　" + info.area().displayName()));
        var panel = InventoryMenusPaperArt.icon("panel", ActionMenu.control(ItemStack.of(Material.GRAY_STAINED_GLASS_PANE)
                .withCustomName(Component.empty())));
        for (int i = 0; i < menu.getSize(); i++) menu.setItemStack(i, panel);
        Pos here = player.getPosition();
        menu.setItemStack(10, ActionMenu.control(InventoryMenusPaperArt.icon("stella_" + info.area().id(),
                item(info.area().icon(), info.area().displayName() + "　Tier " + info.tier(),
                        "討伐数　" + info.defeated() + "体", info.cleared() ? "クリア済み" :
                                info.boss() == null ? "探索中" : "ボス　" + StellaSeedAtlas.description(here, info.boss())))));
        menu.button(13, item(Material.FILLED_MAP, "手持ち地図に戻る",
                "北が上。白い矢印が現在地、水色の点が仲間です。",
                "通った道が描かれ、別の高さの通路は暗くなります。"), player::closeInventory);
        var gate = info.exit() != null ? info.exit() : info.entry();
        if (gate != null) menu.button(16, item(Material.COMPASS,
                info.exit() != null ? "クリア後の帰還口" : survey.returning ? "通常の案内に戻す" : "帰り道を表示する",
                "帰還口　" + StellaSeedAtlas.description(here, gate),
                info.exit() != null ? "ボス広場の水色の印へ" : "足跡をたどって黄色の印へ"), () -> {
            var live = challenges.mapInfo(player);
            if (live == null || !live.token().equals(info.token()) || !held(player)) return;
            if (!live.cleared()) survey.returning = !survey.returning;
            GuiSound.SELECT.play(player);
            player.closeInventory();
        });
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }

    private static ItemStack item(Material material, String title, String... lore) {
        return ItemStack.of(material).withCustomName(Component.text(title, NamedTextColor.AQUA))
                .withLore(java.util.Arrays.stream(lore).map(s -> (Component) Component.text(s, NamedTextColor.GRAY)).toList());
    }

    private static void leave(Player player, boolean restore) {
        hide(player, restore);
        if (player.hasTag(SURVEY)) player.removeTag(SURVEY);
        if (player.hasTag(SNEAK)) player.removeTag(SNEAK);
        if (player.hasTag(TABLE_UNTIL)) player.removeTag(TABLE_UNTIL);
    }

    public static ServerPacket project(Player player, ServerPacket packet) {
        var frame = player.getTag(FRAME);
        if (frame == null || frame.slot != player.getHeldSlot() || player.getOpenInventory() != null
                || !frame.original.equals(player.getItemInMainHand())) return packet;
        return HotbarProjection.projectSlot(packet, frame.slot, frame.map);
    }

    private static void hide(Player player, boolean restore) {
        var frame = player.getTag(FRAME);
        if (frame == null) return;
        player.removeTag(FRAME);
        if (restore && player.isOnline()) sendSlot(player, frame.slot, player.getInventory().getItemStack(frame.slot));
    }

    private static void sendSlot(Player player, int slot, ItemStack item) {
        player.sendPacket(new SetPlayerInventorySlotPacket(PlayerInventoryUtils.convertMinestomSlotToPlayerInventorySlot(slot), item));
    }

    private static void display(Player player, byte[] colors) {
        int slot = player.getHeldSlot();
        var original = player.getItemInMainHand();
        var before = player.getTag(FRAME);
        if (before != null && (before.slot != slot || !before.original.equals(original))) {
            hide(player, true);
            before = null;
        }
        int left = 128, top = 128, right = -1, bottom = -1;
        for (int i = 0; i < colors.length; i++) if (before == null || before.colors[i] != colors[i]) {
            int x = i % 128, z = i / 128;
            left = Math.min(left, x); top = Math.min(top, z);
            right = Math.max(right, x); bottom = Math.max(bottom, z);
        }
        if (right < left) return;
        ItemStack map = before == null ? ItemStack.of(Material.FILLED_MAP).with(DataComponents.MAP_ID, MAP_ID)
                .withCustomName(Component.text("ステラマップ", NamedTextColor.AQUA)) : before.map;
        player.setTag(FRAME, new Frame(slot, original, map, colors));
        if (before == null) sendSlot(player, slot, map);
        int width = right - left + 1, height = bottom - top + 1;
        byte[] patch = new byte[width * height];
        for (int i = 0; i < height; i++) System.arraycopy(colors, (top + i) * 128 + left, patch, i * width, width);
        player.sendPacket(new MapDataPacket(MAP_ID, (byte) 0, true, false, List.of(),
                new MapDataPacket.ColorContent((byte) width, (byte) height, (byte) left, (byte) top, patch)));
    }
}
