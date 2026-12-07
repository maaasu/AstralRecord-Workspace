package dev.astralrecord.dev2.feature.mail;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryCloseEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.junit.BeforeClass;
import org.junit.Test;

public class MailMenusTest {
    @BeforeClass
    public static void start() {
        MinecraftServer.init();
        MinecraftServer.getGlobalEventHandler()
                .addListener(InventoryCloseEvent.class, BedrockInventoryBridge::inventoryClosed);
    }

    private final MailTestApi api = new MailTestApi();
    private final UUID account = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final AtomicBoolean current = new AtomicBoolean(true);
    private final AtomicInteger backs = new AtomicInteger();
    private final ArrayDeque<MailMenus.Work> requests = new ArrayDeque<>();

    @Test
    public void openingUnreadAttachmentsClaimsAndUpdatesTheVisibleBody() throws Exception {
        var messages = new ArrayList<Component>();
        var player = player(new UUID(0, 101), ".Bedrock", messages::add);
        var row = api.deliver(account, "報酬メール", false);
        row.addProperty("receiveOnRead", true);
        row.addProperty("canClaimCurrency", true);
        row.add("rewards", JsonParser.parseString("""
                [{"itemId":"ore","category":"consumable","amount":2}]
                """));
        var calls = new AtomicInteger();
        var menus = new MailMenus(Path.of("."), new MailService(api), (recipient, work) -> requests.offer(work),
                id -> null, recipient -> false, (recipient, context, entry, settled) -> {
                    assertSame(player, recipient);
                    assertEquals(account, context.accountId());
                    assertTrue(entry.claimRewards().isPresent());
                    assertEquals("更新後の本文", entry.body());
                    calls.incrementAndGet();
                    row.addProperty("isRead", true);
                    row.addProperty("canClaimCurrency", false);
                    return MailMenus.ClaimResult.CLAIMED;
                });
        menus.openList(player, context(), null);
        finish();
        assertTrue(lore(player, 0).contains("クリックで本文を開き、報酬を受け取ります"));
        row.addProperty("body", "更新後の本文");
        click(player, 0);
        finish();
        assertEquals(0, calls.get());
        assertTrue(lore(player, 22).contains("状態　未読"));
        assertTrue(lore(player, 22).contains("通貨はWebで受け取れます"));
        finish();
        assertEquals(1, calls.get());
        assertTrue(lore(player, 22).contains("状態　既読"));
        assertTrue(lore(player, 22).contains(" ▸ 不明な報酬 ×2（受け取り済み）"));
        var styles = player.getOpenInventory().getItemStack(22).get(DataComponents.LORE);
        var reward = styles.stream().filter(line -> plain(line).contains("（受け取り済み）")).findFirst().orElseThrow();
        assertTrue(hasColor(reward, "2", NamedTextColor.YELLOW));
        assertTrue(hasColor(reward, "（受け取り済み）", NamedTextColor.GREEN));
        var body = styles.stream().filter(line -> plain(line).equals("更新後の本文")).findFirst().orElseThrow();
        assertTrue(hasColor(body, "更新後の本文", net.kyori.adventure.text.format.TextColor.color(0xe8e3d6)));
        assertFalse(lore(player, 22).contains("通貨はWebで受け取れます"));
        assertEquals(1, messages.size());
        assertEquals("メール「報酬メール」を既読にし、報酬を受け取りました。", plain(messages.getFirst()));
        assertEquals(NamedTextColor.GREEN, messages.getFirst().color());
        assertTrue(api.writes.isEmpty());

        click(player, 49);
        finish();
        click(player, 0);
        finish();
        assertTrue(requests.isEmpty());
        assertEquals(1, calls.get());
    }

    @Test
    public void builtInCurrencyAndBlankMasterRewardsReadCorrectlyInListAndBody() throws Exception {
        var player = player(user, "Java", ignored -> {});
        var row = api.deliver(account, "通貨報酬", true);
        row.add("rewards", JsonParser.parseString("""
                [{"itemId":"99a00001","category":"currency","amount":3000},
                 {"itemId":"ast_gold","category":"currency","amount":25},
                 {"itemId":"99a00008","category":"currency","amount":5},
                 {"itemId":"ore","category":"consumable","amount":2}]
                """));
        var ore = JsonParser.parseString("{\"name\":\"  \"}").getAsJsonObject();
        var menus = new MailMenus(Path.of("."), new MailService(api), (recipient, work) -> requests.offer(work),
                id -> id.equals("ore") ? ore : null);
        menus.openList(player, context(), null);
        finish();
        assertCurrencyLore(lore(player, 0));
        click(player, 0);
        finish();
        assertCurrencyLore(lore(player, 22));
        assertTrue(api.writes.isEmpty());
    }

    private static void assertCurrencyLore(List<String> rows) {
        assertTrue(rows.contains(" ▸ ゴールド ×3000"));
        assertTrue(rows.contains(" ▸ ゴールド ×25"));
        assertTrue(rows.contains(" ▸ アストラルド ×5"));
        assertTrue(rows.contains(" ▸ 不明な報酬 ×2"));
    }

    @Test
    public void rejectedClaimsShowTheReasonAndLeaveTheBodyUnread() throws Exception {
        var messages = new ArrayList<Component>();
        var player = player(user, "Java", messages::add);
        var row = api.deliver(account, "報酬メール", false);
        row.addProperty("receiveOnRead", true);
        row.add("rewards", JsonParser.parseString("""
                [{"itemId":"ore","category":"consumable","amount":2}]
                """));
        var notices = Map.of(
                MailMenus.ClaimResult.NO_SPACE, "メール「報酬メール」の報酬を受け取れませんでした。インベントリの空きを確認してください。",
                MailMenus.ClaimResult.FAILED, "メール報酬を保存できませんでした。時間をおいて再度お試しください。");
        for (var notice : notices.entrySet()) {
            var menus = new MailMenus(Path.of("."), new MailService(api), (recipient, work) -> requests.offer(work),
                    id -> null, recipient -> false, (recipient, context, entry, settled) -> notice.getKey());
            menus.openList(player, context(), null);
            finish();
            click(player, 0);
            finish();
            finish();
            assertEquals(notice.getValue(), plain(messages.getLast()));
            assertEquals(NamedTextColor.RED, messages.getLast().color());
            assertTrue(lore(player, 22).contains("状態　未読"));
            assertFalse(lore(player, 22).stream().anyMatch(line -> line.contains("（受け取り済み）")));
        }
    }

    @Test
    public void confirmationAfterClosingTheBodySendsChatWithoutUpdatingTheCard() throws Exception {
        var messages = new ArrayList<Component>();
        var player = player(user, "Java", messages::add);
        var row = api.deliver(account, "mail", false);
        row.addProperty("canClaimCurrency", true);
        var completion = new AtomicReference<Consumer<MailMenus.ClaimResult>>();
        var menus = new MailMenus(Path.of("."), new MailService(api), (recipient, work) -> requests.offer(work),
                id -> null, recipient -> false, (recipient, context, entry, settled) -> {
                    completion.set(settled);
                    return MailMenus.ClaimResult.CONFIRMING;
                });
        menus.openList(player, context(), null);
        finish();
        click(player, 0);
        finish();
        finish();
        assertEquals("メール報酬の受け取り結果を確認しています。", plain(messages.getLast()));

        var body = player.getOpenInventory();
        var unreadCard = body.getItemStack(22);
        player.closeInventory();
        completion.get().accept(MailMenus.ClaimResult.CLAIMED);
        assertNull(player.getOpenInventory());
        assertEquals(unreadCard, body.getItemStack(22));
        assertEquals(2, messages.size());
        assertEquals("メール「mail」を既読にし、報酬を受け取りました。", plain(messages.getLast()));
    }

    @Test
    public void claimResultAfterCharacterSwitchDoesNotSendChatOrUpdateTheCard() throws Exception {
        var messages = new ArrayList<Component>();
        var player = player(user, "Java", messages::add);
        var row = api.deliver(account, "mail", false);
        row.addProperty("canClaimCurrency", true);
        var menus = new MailMenus(Path.of("."), new MailService(api), (recipient, work) -> requests.offer(work),
                id -> null, recipient -> false, (recipient, context, entry, settled) -> MailMenus.ClaimResult.CLAIMED);
        menus.openList(player, context(), null);
        finish();
        click(player, 0);
        finish();
        var body = player.getOpenInventory();
        var unreadCard = body.getItemStack(22);
        var display = requests.removeFirst().run();

        current.set(false);
        display.run();
        assertEquals(unreadCard, body.getItemStack(22));
        assertTrue(messages.isEmpty());
    }

    @Test
    public void textOnlyMailUsesPutAndMailAlreadyReadDuringLookupDoesNothing() throws Exception {
        var player = player(user, "Java");
        api.deliver(account, "text", false);
        var row = api.deliver(account, "read-elsewhere", false);
        row.addProperty("receiveOnRead", true);
        row.add("rewards", JsonParser.parseString("""
                [{"itemId":"ore","category":"consumable","amount":2}]
                """));
        var menus = new MailMenus(Path.of("."), new MailService(api), (recipient, work) -> requests.offer(work),
                id -> null, recipient -> false, (recipient, context, entry, settled) -> {
                    throw new AssertionError("このメールの添付報酬は受け取らない");
                });
        menus.openList(player, context(), null);
        finish();
        row.addProperty("isRead", true);
        click(player, 1);
        finish();
        assertTrue(lore(player, 22).contains("状態　既読"));
        assertTrue(requests.isEmpty());
        assertTrue(api.writes.isEmpty());

        click(player, 49);
        finish();
        click(player, 0);
        finish();
        finish();
        assertTrue(lore(player, 22).contains("状態　既読"));
        assertEquals(1, api.writes.size());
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
    public void bedrockMailListPaginationKeepsPageBoundariesAndDisabledNextIsInert() throws Exception {
        Player player = player(new UUID(0, 41), ".Bedrock");
        for (int index = 0; index < 46; index++) api.deliver(account, "mail-" + index, false);

        menus().openList(player, context(), backs::incrementAndGet);
        finish();
        assertEquals("mail-0", name(player, 0));
        click(player, 53);
        assertEquals("mail-45", name(player, 0));
        var secondPage = BedrockInventoryBridge.page(player.getOpenInventory());
        click(player, 53);
        assertSame("最終ページで次へを押してもページは変わらない", secondPage,
                BedrockInventoryBridge.page(player.getOpenInventory()));
        assertEquals("mail-45", name(player, 0));
        click(player, 45);
        assertEquals("mail-0", name(player, 0));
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
    public void sharedBedrockWindowCannotReopenMailAfterLeavingAndReturningToSource() throws Exception {
        Player player = player(new UUID(0, 43), ".Bedrock");
        api.deliver(account, "mail", false);
        var origin = new ActionMenu(InventoryType.CHEST_6_ROW, Component.text("出元"));
        BedrockInventoryBridge.open(player, origin);
        var physical = player.getOpenInventory();
        menus().openList(player, context(), backs::incrementAndGet);
        Runnable delayed = requests.removeFirst().run();

        var settings = new ActionMenu(InventoryType.CHEST_1_ROW, Component.text("設定"));
        BedrockInventoryBridge.open(player, settings);
        BedrockInventoryBridge.open(player, origin);
        assertSame(physical, player.getOpenInventory());
        delayed.run();
        assertSame(origin, BedrockInventoryBridge.page(physical));
        assertTrue(api.writes.isEmpty());
    }

    @Test
    public void closingAndReopeningTheSameJavaPageInvalidatesOldMailRequest() throws Exception {
        Player player = player(user, "Java");
        api.deliver(account, "mail", false);
        var origin = new ActionMenu(InventoryType.CHEST_3_ROW, Component.text("出元"));
        BedrockInventoryBridge.open(player, origin);
        menus().openList(player, context(), backs::incrementAndGet);
        Runnable delayed = requests.removeFirst().run();

        player.closeInventory();
        // 同じ論理インベントリが、前の画面として再度開かれる場合。
        player.openInventory(origin);
        delayed.run();
        assertSame(origin, player.getOpenInventory());
        assertTrue(api.writes.isEmpty());
    }

    @Test
    public void latestMailOpenFromTheSamePageWins() throws Exception {
        Player player = player(user, "Java");
        api.deliver(account, "old", false);
        var menus = menus();
        menus.openList(player, context(), backs::incrementAndGet);
        Runnable oldResult = requests.removeFirst().run();
        api.deliver(account, "new", false);
        menus.openList(player, context(), backs::incrementAndGet);

        oldResult.run();
        assertNull(player.getOpenInventory());
        finish();
        assertEquals("old", name(player, 0));
        assertEquals("new", name(player, 1));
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
    public void detailedMailPreservesParagraphSpacingButListPreviewCompactsIt() throws Exception {
        Player player = player(new UUID(0, 100), ".Bedrock");
        api.deliver(account, "mail", false).addProperty("body", "&a一段目\n\n\n&b二段目");
        menus().openList(player, context(), backs::incrementAndGet);
        finish();
        var preview = player.getOpenInventory().getItemStack(0)
                .get(net.minestom.server.component.DataComponents.LORE).stream().map(MailMenusTest::plain).toList();
        assertEquals(2, preview.indexOf("二段目") - preview.indexOf("一段目"));
        click(player, 0);
        finish();
        var detail = player.getOpenInventory().getItemStack(22)
                .get(net.minestom.server.component.DataComponents.LORE).stream().map(MailMenusTest::plain).toList();
        assertEquals(3, detail.indexOf("二段目") - detail.indexOf("一段目"));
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

    private static boolean hasColor(Component part, String expected,
                                    net.kyori.adventure.text.format.TextColor wanted) {
        return expected.equals(plain(part)) && wanted.equals(part.color())
                || part.children().stream().anyMatch(child -> hasColor(child, expected, wanted));
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static Player player(UUID id, String name) {
        return player(id, name, ignored -> {});
    }

    private static Player player(UUID id, String name, Consumer<Component> messages) {
        var connection = new PlayerConnection() {
            @Override
            public void sendPacket(SendablePacket packet) {}

            @Override
            public SocketAddress getRemoteAddress() {
                return new InetSocketAddress("127.0.0.1", 0);
            }
        };
        return new Player(connection, new GameProfile(id, name)) {
            @Override
            public void sendMessage(Component message) { messages.accept(message); }
        };
    }
}
