package dev.astralrecord.dev2.feature.mail;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public class MailMenusTest {
    @BeforeClass
    public static void start() {
        MinecraftServer.init();
    }

    private final MailTestApi api = new MailTestApi();
    private final UUID account = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final AtomicBoolean current = new AtomicBoolean(true);
    private final AtomicInteger backs = new AtomicInteger();
    private final ArrayDeque<MailMenus.Work> requests = new ArrayDeque<>();

    @Test
    public void emptyListShowsNoSelectableMailAndReturnsToItsSource() throws Exception {
        Player player = player(user, "Java");
        var source = new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("出元"));
        BedrockInventoryBridge.open(player, source);
        menus().openList(player, context(), () -> BedrockInventoryBridge.open(player, source));
        assertSame(source, player.getOpenInventory());
        finish();
        assertEquals(54, player.getOpenInventory().getSize());
        assertEquals("メール", plain(((ActionMenu) player.getOpenInventory()).getTitle()));
        assertNull(player.getOpenInventory().getItemStack(47).get(DataComponents.TOOLTIP_STYLE));
        assertTrue(player.getOpenInventory().getItemStack(0).isAir());
        assertEquals("表示できるメールがありません", name(player, 22));
        click(player, 0);
        click(player, 22);
        click(player, 53);
        assertTrue(requests.isEmpty());
        click(player, 49);
        assertSame(source, player.getOpenInventory());
    }

    @Test
    public void bedrockMaintainsOneWindowAcrossFilteredPagesAndBody() throws Exception {
        Player player = player(new UUID(0, 777), ".Bedrock");
        for (int i = 0; i < 46; i++) api.deliver(account, "unread-" + i, false);
        api.deliver(account, "read", true);
        var menus = new MailMenus(Path.of("."), new MailService(api), (ignored, work) -> requests.offer(work),
                id -> null, ignored -> true);
        menus.openList(player, context(), backs::incrementAndGet);
        finish();
        var physical = player.getOpenInventory();
        assertEquals("unread-0", name(player, 0));
        assertNull(physical.getItemStack(0).get(DataComponents.TOOLTIP_STYLE));
        assertNull(physical.getItemStack(47).get(DataComponents.TOOLTIP_STYLE));
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, physical.getItemStack(46).material());
        assertTrue(lore(player, 0).contains("❖ メール情報"));
        assertTrue(lore(player, 0).contains("unread-0 本文"));
        assertTrue(lore(player, 0).contains("クリックで本文を読む"));
        assertEquals("unread-44", name(player, 44));
        assertEquals(Material.HOPPER, physical.getItemStack(47).material());
        assertEquals(List.of(910004f), physical.getItemStack(53).get(DataComponents.CUSTOM_MODEL_DATA).floats());
        assertNotNull(physical.getItemStack(53).get(DataComponents.PROFILE));

        click(player, 53);
        assertTrue(requests.isEmpty());
        assertEquals("unread-45", name(player, 0));
        assertEquals("read", name(player, 1));
        click(player, 47);
        finish();
        assertEquals("unread-0", name(player, 0)); // フィルター切替は先頭ページ。
        click(player, 53);
        assertEquals("unread-45", name(player, 0));
        assertTrue(player.getOpenInventory().getItemStack(1).isAir());

        click(player, 0);
        finish();
        assertSame(physical, player.getOpenInventory());
        assertEquals("unread-45", name(player, 22));
        assertTrue(lore(player, 22).contains("unread-45 本文"));
        assertTrue(lore(player, 22).contains("状態　未読"));
        assertTrue(api.writes.isEmpty());
        finish();
        assertTrue(lore(player, 22).contains("状態　既読"));
        click(player, 49);
        finish();
        assertSame(physical, player.getOpenInventory());
        assertEquals("unread-0", name(player, 0)); // 45件へ減り、最終ページを補正。
        click(player, 47);
        finish();
        assertEquals("unread-45", name(player, 0));
        assertEquals("read", name(player, 1));
        click(player, 47);
        finish();
        assertEquals("unread-0", name(player, 0));
        click(player, 49);
        assertEquals(1, backs.get());
        assertEquals(List.of("all", "unread", "all", "unread", "read", "all"), api.paths.stream()
                .filter(path -> path.startsWith("GET mail?"))
                .map(path -> path.substring(path.indexOf("&filter=") + "&filter=".length())).toList());
    }

    @Test
    public void bodyPreservesTextureColorsAndLineBreaksAcrossPages() throws Exception {
        Player player = player(user, "Java");
        var row = api.deliver(account, "body", true);
        row.addProperty("icon", "PLAYER_HEAD");
        String texture = "{\"textures\":{\"SKIN\":{\"url\":\"https://textures.minecraft.net/texture/123abc\"}}}";
        row.addProperty("iconTexture", Base64.getEncoder().encodeToString(texture.getBytes(StandardCharsets.UTF_8)));
        row.addProperty("body", "&c赤\r\n\r\n§a" + "緑".repeat(30) + "\n" + "行\n".repeat(9) + "末尾");
        menus().openList(player, context(), backs::incrementAndGet);
        finish();
        assertNotNull(player.getOpenInventory().getItemStack(0).get(DataComponents.PROFILE));
        assertTrue(lore(player, 0).contains("続きはクリックして開きます"));
        click(player, 0);
        finish();
        ItemStack card = player.getOpenInventory().getItemStack(22);
        assertEquals(Material.PLAYER_HEAD, card.material());
        assertNotNull(card.get(DataComponents.PROFILE));
        List<Component> lore = card.get(DataComponents.LORE);
        int red = lore(player, 22).indexOf("赤");
        assertEquals(NamedTextColor.RED, lore.get(red).children().getFirst().color());
        assertEquals("", plain(lore.get(red + 1)));
        assertEquals("緑".repeat(24), plain(lore.get(red + 2)));
        assertEquals("緑".repeat(6), plain(lore.get(red + 3)));
        assertEquals(NamedTextColor.GREEN, lore.get(red + 3).children().getFirst().color());
        click(player, 53);
        assertTrue(lore(player, 22).contains("末尾"));
        assertTrue(requests.isEmpty());
    }

    @Test
    public void longLineKeepsAllUnicodeCharactersAndColor() {
        String body = "🪶文".repeat(2000);
        List<Component> lines = MailText.lines("&a" + body);
        var restored = new StringBuilder();
        for (Component line : lines) {
            String plainLine = plain(line);
            assertTrue(plainLine.codePointCount(0, plainLine.length()) <= 24);
            assertEquals(NamedTextColor.GREEN, line.children().getFirst().color());
            restored.append(plainLine);
        }
        assertEquals(body, restored.toString());
    }

    @Test
    public void delayedBedrockResponseCannotReplaceAnotherLogicalPage() throws Exception {
        Player player = player(new UUID(0, 42), ".Bedrock");
        api.deliver(account, "mail", false);
        menus().openList(player, context(), backs::incrementAndGet);
        finish();
        var physical = player.getOpenInventory();
        click(player, 0);
        Runnable result = requests.removeFirst().run();
        var intervening = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("別画面"));
        BedrockInventoryBridge.open(player, intervening);
        result.run();
        assertSame(physical, player.getOpenInventory());
        assertSame(intervening, BedrockInventoryBridge.page(physical));
        assertTrue(requests.isEmpty());
        assertTrue(api.writes.isEmpty());
    }

    @Test
    public void closingOrSwitchingCharacterDuringLookupDoesNotMarkRead() throws Exception {
        Player player = player(user, "Java");
        api.deliver(account, "mail", false);
        var menus = menus();
        menus.openList(player, context(), backs::incrementAndGet);
        finish();
        click(player, 0);
        Runnable closed = requests.removeFirst().run();
        player.closeInventory();
        closed.run();
        assertNull(player.getOpenInventory());
        assertTrue(requests.isEmpty());
        assertTrue(api.writes.isEmpty());

        menus.openList(player, context(), backs::incrementAndGet);
        finish();
        click(player, 0);
        Runnable switched = requests.removeFirst().run();
        var list = player.getOpenInventory();
        current.set(false);
        switched.run();
        assertSame(list, player.getOpenInventory());
        assertTrue(requests.isEmpty());
        assertTrue(api.writes.isEmpty());
    }

    @Test
    public void readingDispatchDoesNotBlockBodyPagesOrReturn() throws Exception {
        Player player = player(new UUID(0, 100), ".Bedrock");
        api.deliver(account, "mail", false).addProperty("body", "前半\n".repeat(10) + "末尾");
        menus().openList(player, context(), backs::incrementAndGet);
        finish();
        click(player, 0);
        finish();
        assertEquals("mail", name(player, 22));
        assertEquals(1, requests.size());
        click(player, 53);
        assertTrue(lore(player, 22).contains("末尾"));
        click(player, 49);
        assertEquals(2, requests.size());
        Runnable readResult = requests.removeFirst().run();
        finish();
        var currentList = BedrockInventoryBridge.page(player.getOpenInventory());
        readResult.run();
        assertSame(currentList, BedrockInventoryBridge.page(player.getOpenInventory()));
        assertEquals("mail", name(player, 0));
        assertTrue(lore(player, 0).contains("状態　既読"));
        assertEquals(1, api.writes.size());
    }

    @Test
    public void mailCardShowsRewardNamesAndOperationsWithAClosedDirectEntry() throws Exception {
        Player player = player(user, "Java");
        var mail = api.deliver(account, "reward", false);
        mail.addProperty("icon", "IRON_CHESTPLATE");
        var reward = new JsonObject();
        reward.addProperty("itemId", "item-01");
        reward.addProperty("amount", 3);
        mail.getAsJsonArray("rewards").add(reward);
        var master = new JsonObject();
        master.addProperty("name", "報酬の装備");
        var menus = new MailMenus(Path.of("."), new MailService(api),
                (ignored, work) -> requests.offer(work), id -> "item-01".equals(id) ? master : null);
        menus.openList(player, context(), null);
        finish();

        var tooltip = player.getOpenInventory().getItemStack(0).get(DataComponents.TOOLTIP_DISPLAY);
        assertFalse(tooltip.hideTooltip());
        assertTrue(tooltip.hiddenComponents().contains(DataComponents.ATTRIBUTE_MODIFIERS));
        assertTrue(lore(player, 0).contains("❖ 添付報酬"));
        assertTrue(lore(player, 0).contains("報酬の装備 ×3"));
        assertEquals("閉じる", name(player, 49));
        ActionMenu.click(new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Right(0)));
        assertTrue(requests.isEmpty());
        ActionMenu.click(new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.LeftShift(0)));
        finish();
        assertEquals("メール一覧に戻る", name(player, 49));
        assertTrue(lore(player, 22).contains("報酬の装備 ×3"));
        assertTrue(requests.isEmpty());
        assertTrue(api.writes.isEmpty());
        click(player, 49);
        finish();
        click(player, 49);
        assertNull(player.getOpenInventory());
    }

    @Test
    public void javaPackAppliesPanelAndTooltipGlyphsToMailAndFilter() throws Exception {
        Player player = player(user, "Java");
        var mail = api.deliver(account, "reward", true);
        var reward = new JsonObject();
        reward.addProperty("itemId", "10a00019");
        reward.addProperty("amount", 3);
        mail.getAsJsonArray("rewards").add(reward);
        var master = new JsonObject();
        master.addProperty("name", "スキルジェム");
        var menus = new MailMenus(Path.of("."), new MailService(api),
                (ignored, work) -> requests.offer(work), id -> master, ignored -> true);
        menus.openList(player, context(), null);
        finish();

        var list = (ActionMenu) player.getOpenInventory();
        assertEquals("\uea00\uea15\uea01メール", plain(list.getTitle()));
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, list.getItemStack(46).material());
        for (int slot : List.of(0, 47)) {
            var stack = list.getItemStack(slot);
            assertEquals("astralrecord:shared_item", stack.get(DataComponents.TOOLTIP_STYLE));
            var title = stack.get(DataComponents.CUSTOM_NAME);
            assertNull(title.font());
            assertEquals(Key.key("astralrecord:tooltip_icons"), title.children().getFirst().font());
        }
        assertTrue(lore(player, 0).contains("\ue900 スキルジェム ×3"));
        click(player, 0);
        finish();
        var body = (ActionMenu) player.getOpenInventory();
        assertEquals("\uea00\uea15\uea01メール本文", plain(body.getTitle()));
        assertEquals("astralrecord:shared_item", body.getItemStack(22).get(DataComponents.TOOLTIP_STYLE));
    }

    @Test
    public void expiredCharacterContextRejectsClickAndInFlightDisplay() throws Exception {
        Player player = player(user, "Java");
        api.deliver(account, "mail", false);
        var menus = menus();
        menus.openList(player, context(), backs::incrementAndGet);
        Runnable loaded = requests.removeFirst().run();
        current.set(false);
        loaded.run();
        assertNull(player.getOpenInventory());
        current.set(true);
        menus.openList(player, context(), backs::incrementAndGet);
        finish();
        current.set(false);
        click(player, 0);
        click(player, 49);
        assertTrue(requests.isEmpty());
        assertTrue(api.writes.isEmpty());
        assertEquals(0, backs.get());
    }

    private MailMenus menus() throws Exception {
        return new MailMenus(Path.of("."), new MailService(api), (player, work) -> requests.offer(work));
    }

    private MailMenus.Context context() {
        return new MailMenus.Context(account, user, "ja", current::get);
    }

    private void finish() {
        requests.removeFirst().run().run();
    }

    private static void click(Player player, int slot) {
        var event = new InventoryPreClickEvent(player.getOpenInventory(), player, new Click.Left(slot));
        ActionMenu.click(event);
        assertTrue(event.isCancelled());
    }

    private static String name(Player player, int slot) {
        return plain(player.getOpenInventory().getItemStack(slot).get(DataComponents.CUSTOM_NAME));
    }

    private static List<String> lore(Player player, int slot) {
        return player.getOpenInventory().getItemStack(slot).get(DataComponents.LORE).stream()
                .map(MailMenusTest::plain).toList();
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static Player player(UUID id, String name) {
        var connection = new PlayerConnection() {
            @Override
            public void sendPacket(SendablePacket packet) {}

            @Override
            public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        return new Player(connection, new GameProfile(id, name));
    }
}
