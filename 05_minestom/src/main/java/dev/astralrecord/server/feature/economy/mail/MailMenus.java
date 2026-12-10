package dev.astralrecord.server.feature.economy.mail;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.astralrecord.server.feature.economy.currency.GoldCurrency;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.economy.mail.MailService.Entry;
import dev.astralrecord.server.feature.economy.mail.MailService.Filter;
import dev.astralrecord.server.feature.economy.mail.MailService.Inbox;
import dev.astralrecord.server.feature.economy.mail.MailService.Visible;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.DialogMenus;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.dialog.DialogAfterAction;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.inventory.click.Click;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

public final class MailMenus {
    private static final int MAILS_PER_PAGE = 45;
    private static final int DIALOG_MAILS_PER_PAGE = 12;
    private static final int LINES_PER_BODY = 8;
    private static final int LINES_PER_PREVIEW = 4;
    private static final int BODY = 22;
    private static final int PREVIOUS = 45;
    private static final int FILTER = 47;
    private static final int BACK = 49;
    private static final int NEXT = 53;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");
    private static final String TOOLTIP_STYLE = "astralrecord:shared_item";
    private static final Key ICON_FONT = Key.key("astralrecord:tooltip_icons");
    private static final Key SKILL_FONT = Key.key("astralrecord:skill_tooltip");
    private static final Map<String, Integer> SKILL_GEMS = Map.of(
            "10a00019", 0, "10a00025", 1, "10a00028", 2, "10a00030", 3,
            "10a00037", 4, "10a00040", 5, "10a00044", 6, "10a00053", 7);

    /** 選択時点の接続・キャラクター。current はワーカーとゲームスレッドの両方から呼ぶ。 */
    public record Context(UUID accountId, UUID updatedBy, String language, BooleanSupplier current) {
        public Context {
            Objects.requireNonNull(accountId);
            Objects.requireNonNull(updatedBy);
            Objects.requireNonNull(language);
            Objects.requireNonNull(current);
        }
    }

    @FunctionalInterface
    public interface Work {
        /** ワーカー上で通信を行い、現在も同じ接続ならゲームスレッドで実行する反映処理を返す。 */
        Runnable run();
    }

    @FunctionalInterface
    public interface Dispatch {
        /** 接続ごとのワーカーに受付できた場合は true。 */
        boolean submit(Player player, Work work);
    }

    public enum ClaimResult {
        READ(null), CLAIMED("claimed"), NO_SPACE("claim_no_space"), FAILED("claim_failed"),
        UNSUPPORTED("claim_unsupported"), CONFIRMING("claim_confirming"), BUSY("busy");

        private final String message;

        ClaimResult(String message) {
            this.message = message;
        }
    }

    @FunctionalInterface
    public interface Claim {
        /** ワーカーで受け取り、保留後に確定した結果はゲームスレッドで settled に渡す。 */
        ClaimResult receive(Player player, Context context, Entry entry, Consumer<ClaimResult> settled);
    }

    private final MailService service;
    private final Dispatch dispatch;
    private final Claim claim;
    private final MessageCatalog messages;
    private final Function<String, JsonObject> itemById;
    private final Predicate<Player> javaGuiPack;
    private final Predicate<Player> dialogMode;

    public MailMenus(Path root, MailService service, Dispatch dispatch) throws IOException {
        this(root, service, dispatch, id -> null);
    }

    public MailMenus(Path root, MailService service, Dispatch dispatch, Function<String, JsonObject> itemById)
            throws IOException {
        this(root, service, dispatch, itemById, player -> false);
    }

    public MailMenus(Path root, MailService service, Dispatch dispatch, Function<String, JsonObject> itemById,
                     Predicate<Player> javaGuiPack) throws IOException {
        this(root, service, dispatch, itemById, javaGuiPack, (player, context, entry, settled) -> ClaimResult.UNSUPPORTED);
    }

    public MailMenus(Path root, MailService service, Dispatch dispatch, Function<String, JsonObject> itemById,
                     Predicate<Player> javaGuiPack, Claim claim) throws IOException {
        this(root, service, dispatch, itemById, javaGuiPack, claim, player -> false);
    }

    public MailMenus(Path root, MailService service, Dispatch dispatch, Function<String, JsonObject> itemById,
                     Predicate<Player> javaGuiPack, Claim claim, Predicate<Player> dialogMode) throws IOException {
        this.service = service;
        this.dispatch = dispatch;
        this.claim = claim;
        this.itemById = itemById;
        this.javaGuiPack = javaGuiPack;
        this.dialogMode = dialogMode == null ? player -> false : dialogMode;
        this.messages = MessageCatalog.load(root).requireKeys(
                "mail_list", "mail_detail", "mail_empty", "all", "unread", "read", "filter", "filter_selected", "filter_next",
                "page", "previous", "next", "back_to_list", "open_body", "body_here", "published", "expires",
                "attachment", "currency_claimed", "mail_unavailable", "missing", "read_failed", "busy",
                "mail_info", "state", "body", "operations", "close", "close_hint", "back_main", "back_hint",
                "preview_more", "reward", "reward_unknown", "currency_web",
                "claim_hint", "claimed", "claim_no_space", "claim_failed", "claim_unsupported", "claim_confirming",
                "received");
    }

    /** ゲームスレッドから呼ぶ。戻る操作は、その接続・キャラクターが現在も有効なときだけ実行する。 */
    public void openList(Player player, Context context, Runnable back) {
        if (DialogMenus.canUse(player) && dialogMode.test(player)) {
            new DialogVisit(player, context, back).load(Filter.ALL, 0, true);
            return;
        }
        var visit = new Visit(player, context, back);
        visit.load(visit.logical(), Filter.ALL, 0);
    }

    @FunctionalInterface
    private interface Load {
        Runnable run() throws IOException;
    }

    private final class Visit {
        private final Player player;
        private final Context context;
        private final Runnable back;
        private boolean pending;

        Visit(Player player, Context context, Runnable back) {
            this.player = player;
            this.context = context;
            this.back = back;
        }

        AbstractInventory logical() {
            return BedrockInventoryBridge.page(player.getOpenInventory());
        }

        boolean showing(AbstractInventory source) {
            return context.current().getAsBoolean() && logical() == source;
        }

        void submit(AbstractInventory source, Load load) {
            if (!showing(source) || pending) return;
            pending = true;
            var stillVisiting = BedrockInventoryBridge.watchPageRequest(player);
            boolean accepted = dispatch.submit(player, () -> {
                Runnable result;
                try {
                    result = context.current().getAsBoolean() ? load.run() : null;
                } catch (IOException unavailable) {
                    result = () -> player.sendMessage(label("mail_unavailable"));
                }
                Runnable display = result;
                return () -> {
                    pending = false;
                    if (display != null && showing(source) && stillVisiting.getAsBoolean()) display.run();
                };
            });
            if (!accepted) {
                pending = false;
                player.sendMessage(label("busy"));
            }
        }

        void load(AbstractInventory source, Filter filter, int index) {
            submit(source, () -> {
                Inbox inbox = service.load(context.accountId(), filter);
                return () -> list(inbox, index);
            });
        }

        void list(Inbox inbox, int index) {
            int pages = pages(inbox.entries().size(), MAILS_PER_PAGE);
            int shown = Math.clamp(index, 0, pages - 1);
            ActionMenu menu = menu("mail_list", shown, pages);
            int start = shown * MAILS_PER_PAGE;
            List<Entry> visible = inbox.entries().subList(start, Math.min(start + MAILS_PER_PAGE, inbox.entries().size()));
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            for (int slot = 0; slot < visible.size(); slot++) {
                Entry entry = visible.get(slot);
                var preview = MailText.lines(entry.body());
                menu.buttonClick(slot, card(entry, preview.subList(0, Math.min(preview.size(), LINES_PER_PREVIEW)), now,
                        true, preview.size() > LINES_PER_PREVIEW), click -> {
                            if (click instanceof Click.Left || click instanceof Click.LeftShift) {
                                open(menu, inbox, entry, shown);
                            }
                        });
            }
            if (visible.isEmpty()) menu.setItemStack(BODY, ActionMenu.control(item(Material.PAPER, label("mail_empty"))));
            Filter filter = inbox.filter();
            var control = item(Material.HOPPER, label("filter").color(NamedTextColor.AQUA)).withLore(List.of(
                    label("filter_selected", "filter", messages.text(context.language(), filter.key)).color(NamedTextColor.YELLOW),
                    label("filter_next", "filter", messages.text(context.language(), filter.next().key))));
            menu.button(FILTER, decorateTooltip(control), () -> load(menu, filter.next(), 0));
            ItemStack returnIcon = back == null ? closeButton() : backButton(Material.PLAYER_HEAD, "back_main");
            menu.button(BACK, returnIcon, () -> {
                if (!showing(menu)) return;
                if (back == null) player.closeInventory();
                else back.run();
            });
            pageButtons(menu, shown, pages, () -> list(inbox, shown - 1), () -> list(inbox, shown + 1));
            BedrockInventoryBridge.open(player, menu);
        }

        void open(ActionMenu source, Inbox inbox, Entry displayed, int listIndex) {
            submit(source, () -> {
                Visible mail = service.findVisible(inbox, displayed, context.accountId(), context.current());
                if (mail == null) return () -> player.sendMessage(label("missing"));
                Entry entry = mail.entry();
                var lines = MailText.lines(entry.body());
                return () -> {
                    var body = new Body(inbox.filter(), listIndex, entry, lines);
                    if (body.show(0) && !entry.read()) {
                        if (entry.protectedAttachment()) body.receive();
                        else body.markRead(mail);
                    }
                };
            });
        }

        private final class Body {
            private final Filter filter;
            private final int listIndex;
            private final List<Component> lines;
            private Entry entry;
            private ActionMenu shown;
            private int index;

            Body(Filter filter, int listIndex, Entry entry, List<Component> lines) {
                this.filter = filter;
                this.listIndex = listIndex;
                this.entry = entry;
                this.lines = lines;
            }

            boolean show(int page) {
                int pages = pages(lines.size(), LINES_PER_BODY);
                ActionMenu menu = menu("mail_detail", page, pages);
                menu.setItemStack(BODY, bodyCard(page));
                menu.setItemStack(4, ActionMenu.control(item(Material.BOOK, label("body_here"))));
                menu.button(BACK, backButton(Material.CHEST, "back_to_list"), () -> load(menu, filter, listIndex));
                pageButtons(menu, page, pages, () -> show(page - 1), () -> show(page + 1));
                if (BedrockInventoryBridge.open(player, menu) == null) return false;
                shown = menu;
                index = page;
                return true;
            }

            void markRead(Visible mail) {
                boolean accepted = dispatch.submit(player, () -> {
                    var result = service.markVisibleRead(mail, context.updatedBy(), context.current());
                    return () -> {
                        if (!showing(shown)) return;
                        if (result == null) {
                            player.sendMessage(label("missing"));
                            load(shown, filter, listIndex);
                            return;
                        }
                        if (result.readFailed()) {
                            player.sendMessage(label("read_failed"));
                            return;
                        }
                        updateCard(result.entry());
                    };
                });
                if (!accepted) player.sendMessage(label("read_failed"));
            }

            void receive() {
                Entry displayed = entry;
                boolean accepted = dispatch.submit(player, () -> {
                    if (!context.current().getAsBoolean()) return null;
                    var result = claim.receive(player, context, displayed, this::showClaim);
                    return () -> showClaim(result);
                });
                if (!accepted) showClaim(ClaimResult.BUSY);
            }

            private void showClaim(ClaimResult result) {
                if (!context.current().getAsBoolean()) return;
                if ((result == ClaimResult.READ || result == ClaimResult.CLAIMED) && logical() == shown)
                    updateCard(entry.withRead());
                if (result.message == null) return;
                NamedTextColor color = switch (result) {
                    case CLAIMED -> NamedTextColor.GREEN;
                    case CONFIRMING -> NamedTextColor.YELLOW;
                    default -> NamedTextColor.RED;
                };
                String title = PlainTextComponentSerializer.plainText().serialize(MailText.parse(entry.title()));
                player.sendMessage(label(result.message, "title", title).color(color));
            }

            private void updateCard(Entry updated) {
                entry = updated;
                ItemStack card = bodyCard(index);
                shown.setItemStack(BODY, card);
                // 統合版では論理画面の内容が物理チェストに複製される。
                var physical = player.getOpenInventory();
                if (physical != shown && BedrockInventoryBridge.page(physical) == shown) {
                    physical.setItemStack(BODY, card);
                }
            }

            private ItemStack bodyCard(int page) {
                int start = page * LINES_PER_BODY;
                return card(entry, lines.subList(start, Math.min(start + LINES_PER_BODY, lines.size())),
                        LocalDateTime.now(ZoneOffset.UTC), false, false);
            }
        }

        ActionMenu menu(String title, int index, int pages) {
            Component caption = label(title);
            caption = caption.color(NamedTextColor.DARK_AQUA).decorate(TextDecoration.BOLD);
            if (pages > 1) caption = caption.append(Component.space()).append(pageLabel(index, pages).color(NamedTextColor.GRAY));
            var menu = new ActionMenu(InventoryType.CHEST_6_ROW, caption);
            var spacer = InventoryMenusPaperArt.icon("panel",
                    ActionMenu.control(item(Material.GRAY_STAINED_GLASS_PANE, Component.space())));
            for (int slot = MAILS_PER_PAGE; slot < menu.getSize(); slot++) menu.setItemStack(slot, spacer);
            return menu;
        }

        void pageButtons(ActionMenu menu, int index, int pages, Runnable previous, Runnable next) {
            pageButton(menu, PREVIOUS, "previous", index > 0, index - 1, pages, previous);
            pageButton(menu, NEXT, "next", index + 1 < pages, index + 1, pages, next);
        }

        void pageButton(ActionMenu menu, int slot, String role, boolean enabled, int target, int pages, Runnable action) {
            var button = InventoryMenusPaperArt.navigation(enabled ? role : "disabled",
                    item(Material.PLAYER_HEAD, label(role)))
                    .withLore(List.of(pageLabel(Math.clamp(target, 0, pages - 1), pages)));
            if (enabled) {
                menu.button(slot, button, () -> {
                    if (showing(menu) && !pending) action.run();
                });
            } else {
                menu.setItemStack(slot, ActionMenu.control(button));
            }
        }

        ItemStack closeButton() {
            return InventoryMenusPaperArt.icon("close",
                    item(Material.BARRIER, label("close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD))
                            .withLore(List.of(label("close_hint").color(NamedTextColor.GRAY))));
        }

        ItemStack backButton(Material material, String key) {
            return InventoryMenusPaperArt.navigation("back",
                    item(material, label(key).color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD))
                            .withLore(List.of(label("back_hint").color(NamedTextColor.GRAY))));
        }

        ItemStack card(Entry entry, List<Component> body, LocalDateTime now, boolean preview, boolean truncated) {
            String title = PlainTextComponentSerializer.plainText().serialize(MailText.parse(entry.title()));
            Component name = entry.read() ? Component.text(title, NamedTextColor.GRAY)
                    : Component.text(title, NamedTextColor.GOLD, TextDecoration.BOLD);
            var lore = new ArrayList<Component>();
            lore.add(section("mail_info", NamedTextColor.AQUA));
            lore.add(label("state", "status", messages.text(context.language(), entry.read() ? "read" : "unread"))
                    .color(entry.read() ? NamedTextColor.GRAY : NamedTextColor.YELLOW));
            dateLine(lore, "published", entry.publishFrom(), now);
            dateLine(lore, "expires", entry.publishTo(), now);
            if (!PlainTextComponentSerializer.plainText().serialize(MailText.parse(entry.body())).isBlank()) {
                lore.add(Component.empty());
                lore.add(section("body", NamedTextColor.GOLD));
                for (var line : body) {
                    if (PlainTextComponentSerializer.plainText().serialize(line).isEmpty()) {
                        // 一覧では詰め、本文では旧版と同じように段落間の空行を保つ。
                        if (!preview || !lore.getLast().equals(Component.empty())) lore.add(Component.empty());
                    } else lore.add(MailText.bodyColor(line));
                }
                if (preview && lore.getLast().equals(Component.empty())) lore.removeLast();
            }
            String texture = entry.iconTexture();
            if (entry.protectedAttachment()) {
                lore.add(Component.empty());
                lore.add(section("attachment", NamedTextColor.GREEN));
                for (var reward : entry.rewards()) {
                    var master = itemById.apply(reward.id());
                    String rewardName = rewardName(reward.id(), master);
                    Component line = noItalic(MailText.bodyColor(MailText.parse(messages.format(
                            context.language(), "reward", "name", rewardName, "amount", "&r&e&l" + reward.amount()))));
                    if (entry.read() && entry.receiveOnRead() && reward.amount() > 0)
                        line = line.append(label("received").color(NamedTextColor.GREEN));
                    if (hasJavaPack()) lore.add(prepend(rewardGlyph(reward.id()), line));
                    else lore.add(noItalic(Component.text(" ▸ ", net.kyori.adventure.text.format.TextColor.color(0xc5d0e1))
                            .append(line)));
                    if ((texture == null || texture.isBlank()) && master != null) {
                        ItemAppearance appearance = ItemAppearance.from(master);
                        if ("PLAYER_HEAD".equalsIgnoreCase(appearance.icon())) texture = appearance.iconTexture();
                    }
                }
                if (entry.hasRewards() && entry.rewards().isEmpty() && !entry.canClaimCurrency()) {
                    lore.add(label("reward_unknown").color(NamedTextColor.GRAY));
                }
                if (entry.canClaimCurrency()) lore.add(label("currency_web").color(NamedTextColor.GRAY));
                if (entry.currencyClaimed()) lore.add(label("currency_claimed").color(NamedTextColor.GRAY));
            }
            if (preview) {
                lore.add(Component.empty());
                lore.add(section("operations", NamedTextColor.GRAY));
                String hint = !entry.read() && entry.receiveOnRead() && entry.hasRewards()
                        ? "claim_hint" : truncated ? "preview_more" : "open_body";
                lore.add(label(hint).color(NamedTextColor.GRAY));
            }
            return decorateTooltip(new ItemAppearance(entry.icon(), texture, 0, 0, !entry.read(), null, null, null)
                    .stack(1, false).withCustomName(noItalic(name)).withLore(lore));
        }

        private String rewardName(String itemId, JsonObject master) {
            // 通貨報酬の数量は額面で表示する。組み込み通貨は配布マスターの有無に依存しない。
            String currencyId = GoldCurrency.canonicalId(itemId);
            if (GoldCurrency.Denomination.NUGGET.itemId().equals(currencyId)) return "ゴールド";
            if (GoldCurrency.ASTRALD_ITEM_ID.equals(currencyId)) return "アストラルド";
            if (master != null && master.get("name") instanceof JsonPrimitive name
                    && name.isString() && !name.getAsString().isBlank()) return name.getAsString();
            return messages.text(context.language(), "reward_unknown");
        }

        private boolean hasJavaPack() {
            return javaGuiPack.test(player) && !BedrockInventoryBridge.isBedrock(player);
        }

        private ItemStack decorateTooltip(ItemStack item) {
            if (!hasJavaPack()) return item;
            Component name = item.get(DataComponents.CUSTOM_NAME);
            return item.with(DataComponents.TOOLTIP_STYLE, TOOLTIP_STYLE)
                    .withCustomName(prepend(glyph("\uE600", ICON_FONT), name));
        }

        private static Component prepend(Component glyph, Component text) {
            return noItalic(Component.empty().append(glyph).append(Component.space()).append(text));
        }

        private static Component rewardGlyph(String itemId) {
            Integer variant = SKILL_GEMS.get(itemId);
            return variant == null ? glyph("\uE60D", ICON_FONT)
                    : glyph(Character.toString(0xe900 + variant), SKILL_FONT);
        }

        private static Component glyph(String value, Key font) {
            return noItalic(Component.text(value, NamedTextColor.WHITE).font(font));
        }

        private void dateLine(List<Component> lore, String key, String date, LocalDateTime now) {
            if (date == null) return;
            try {
                LocalDateTime local = LocalDateTime.parse(date, DateTimeFormatter.ISO_DATE_TIME);
                NamedTextColor color = "expires".equals(key) && !local.isAfter(now.plusDays(3))
                        ? NamedTextColor.RED : NamedTextColor.GRAY;
                lore.add(label(key, "date", local.format(DATE)).color(color));
            } catch (DateTimeParseException invalid) {
                lore.add(label(key, "date", date).color(NamedTextColor.GRAY));
            }
        }

        Component section(String key, NamedTextColor color) {
            return noItalic(Component.text("❖ " + messages.text(context.language(), key), color));
        }

        Component pageLabel(int index, int pages) {
            return label("page", "current", index + 1, "total", pages);
        }

        Component label(String key, Object... arguments) {
            return noItalic(Component.text(messages.format(context.language(), key, arguments)));
        }
    }

    private static ItemStack item(Material material, Component name) {
        return ItemStack.of(material).withCustomName(noItalic(name));
    }

    static Component noItalic(Component text) {
        return text.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private static int pages(int size, int capacity) {
        return size == 0 ? 1 : (size - 1) / capacity + 1;
    }

    private final class DialogVisit {
        private final Player player;
        private final Context context;
        private final Runnable back;
        private boolean pending;
        private long shownToken;

        DialogVisit(Player player, Context context, Runnable back) {
            this.player = player;
            this.context = context;
            this.back = back;
        }

        private boolean stillValid(long expectedToken) {
            if (!context.current().getAsBoolean() || !DialogMenus.canUse(player)) return false;
            return expectedToken == 0L || DialogMenus.isTokenActive(player, expectedToken);
        }

        void load(Filter filter, int index, boolean initial) {
            if (!context.current().getAsBoolean() || pending) return;
            long expected = initial ? 0L : shownToken;
            pending = true;
            boolean accepted = dispatch.submit(player, () -> {
                Runnable result;
                try {
                    Inbox inbox = context.current().getAsBoolean() ? service.load(context.accountId(), filter) : null;
                    result = inbox == null ? null : () -> showList(inbox, index);
                } catch (IOException unavailable) {
                    result = () -> player.sendMessage(label("mail_unavailable"));
                }
                Runnable display = result;
                return () -> {
                    pending = false;
                    if (display != null && stillValid(expected)) display.run();
                };
            });
            if (!accepted) {
                pending = false;
                player.sendMessage(label("busy"));
            }
        }

        void showList(Inbox inbox, int index) {
            if (!context.current().getAsBoolean() || !DialogMenus.canUse(player)) return;
            int total = inbox.entries().size();
            long unreadCount = inbox.entries().stream().filter(entry -> !entry.read()).count();
            int pages = pages(total, DIALOG_MAILS_PER_PAGE);
            int shown = Math.clamp(index, 0, pages - 1);
            Filter filter = inbox.filter();
            String filterName = messages.text(context.language(), filter.key);
            String nextFilterName = messages.text(context.language(), filter.next().key);

            Component title = Component.text(messages.text(context.language(), "mail_list"),
                    TextColor.color(0xFFE9A0), TextDecoration.BOLD);
            if (pages > 1) {
                title = title.append(Component.text(" " + (shown + 1) + "/" + pages, NamedTextColor.GRAY));
            }
            var builder = DialogMenus.builder(title)
                    .category("mail")
                    .afterAction(DialogAfterAction.NONE);

            Component summary = Component.text("表示中: " + filterName, NamedTextColor.AQUA)
                    .append(Component.text("  ・  全 " + total + " 件", NamedTextColor.WHITE))
                    .append(Component.text("（未読 " + unreadCount + " 件）",
                            unreadCount > 0 ? NamedTextColor.GOLD : NamedTextColor.GRAY));
            builder.bodyText(summary);

            int start = shown * DIALOG_MAILS_PER_PAGE;
            List<Entry> visible = inbox.entries().subList(start, Math.min(start + DIALOG_MAILS_PER_PAGE, total));
            if (visible.isEmpty()) {
                builder.bodyText(label("mail_empty").color(NamedTextColor.GRAY));
            }

            // フィルター切替と再読み込み
            builder.button(
                    DialogMenus.iconLabel(player, "mail",
                            Component.text("表示切替: " + filterName, NamedTextColor.AQUA)),
                    label("filter_next", "filter", nextFilterName).color(NamedTextColor.GRAY),
                    175,
                    () -> {
                        GuiSound.PAGE.play(player);
                        load(filter.next(), 0, false);
                    });
            builder.button(
                    DialogMenus.iconLabel(player, "settings",
                            Component.text("一覧を更新", NamedTextColor.YELLOW)),
                    Component.text("最新のメール一覧を再読み込みします", NamedTextColor.GRAY),
                    175,
                    () -> {
                        GuiSound.SELECT.play(player);
                        load(filter, shown, false);
                    });

            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            for (Entry entry : visible) {
                String plainTitle = PlainTextComponentSerializer.plainText().serialize(MailText.parse(entry.title()));
                String trimmedTitle = trimTitle(plainTitle, 14);
                Component badge = entry.read()
                        ? Component.text("[既読] ", NamedTextColor.GRAY)
                        : Component.text("[未読] ", NamedTextColor.GOLD, TextDecoration.BOLD);
                Component gift = entry.protectedAttachment()
                        ? Component.text(entry.read() ? "✦ " : "★ ", entry.read() ? NamedTextColor.GRAY : NamedTextColor.GREEN)
                        : Component.empty();
                Component buttonLabel = badge.append(gift).append(Component.text(trimmedTitle,
                        entry.read() ? NamedTextColor.GRAY : NamedTextColor.WHITE));
                Component tooltip = buildPreviewTooltip(entry, now);
                builder.button(buttonLabel, tooltip, 175, () -> {
                    GuiSound.SELECT.play(player);
                    openDetail(inbox, entry, shown);
                });
            }

            if (pages > 1) {
                if (shown > 0) {
                    builder.button(Component.text("◀ " + messages.text(context.language(), "previous"), NamedTextColor.WHITE),
                            label("page", "current", shown, "total", pages).color(NamedTextColor.GRAY),
                            175,
                            () -> {
                                GuiSound.PAGE.play(player);
                                showList(inbox, shown - 1);
                            });
                } else {
                    builder.disabledButton(Component.text("◀ " + messages.text(context.language(), "previous"), NamedTextColor.DARK_GRAY),
                            Component.text("最初のページです", NamedTextColor.GRAY), 175);
                }
                if (shown + 1 < pages) {
                    builder.button(Component.text(messages.text(context.language(), "next") + " ▶", NamedTextColor.WHITE),
                            label("page", "current", shown + 2, "total", pages).color(NamedTextColor.GRAY),
                            175,
                            () -> {
                                GuiSound.PAGE.play(player);
                                showList(inbox, shown + 1);
                            });
                } else {
                    builder.disabledButton(Component.text(messages.text(context.language(), "next") + " ▶", NamedTextColor.DARK_GRAY),
                            Component.text("最後のページです", NamedTextColor.GRAY), 175);
                }
            }

            if (back != null) {
                builder.exitAction(
                        DialogMenus.iconLabel(player, "back", label("back_main").color(NamedTextColor.WHITE)),
                        label("back_hint").color(NamedTextColor.GRAY),
                        DialogMenus.WIDE_BUTTON_WIDTH,
                        () -> {
                            GuiSound.SELECT.play(player);
                            if (context.current().getAsBoolean()) back.run();
                            else DialogMenus.close(player);
                        });
            } else {
                builder.exitAndClose(
                        DialogMenus.iconLabel(player, "close", label("close").color(NamedTextColor.RED)),
                        label("close_hint").color(NamedTextColor.GRAY),
                        DialogMenus.WIDE_BUTTON_WIDTH,
                        () -> GuiSound.CLOSE.play(player));
            }
            shownToken = builder.showMultiAction(player, 2);
        }

        private void openDetail(Inbox inbox, Entry displayed, int listIndex) {
            if (!context.current().getAsBoolean() || pending) return;
            long expected = shownToken;
            pending = true;
            boolean accepted = dispatch.submit(player, () -> {
                Runnable result;
                try {
                    Visible mail = service.findVisible(inbox, displayed, context.accountId(), context.current());
                    if (mail == null) {
                        result = () -> player.sendMessage(label("missing").color(NamedTextColor.RED));
                    } else {
                        Entry entry = mail.entry();
                        result = () -> {
                            var detail = new DialogDetail(inbox.filter(), listIndex, entry);
                            detail.show(null, null, false);
                            if (!entry.read()) {
                                if (entry.protectedAttachment()) detail.receive();
                                else detail.markRead(mail);
                            }
                        };
                    }
                } catch (IOException unavailable) {
                    result = () -> player.sendMessage(label("mail_unavailable").color(NamedTextColor.RED));
                }
                Runnable display = result;
                return () -> {
                    pending = false;
                    if (display != null && stillValid(expected)) display.run();
                };
            });
            if (!accepted) {
                pending = false;
                player.sendMessage(label("busy").color(NamedTextColor.RED));
            }
        }

        private final class DialogDetail {
            private final Filter filter;
            private final int listIndex;
            private Entry entry;
            private long detailToken;

            DialogDetail(Filter filter, int listIndex, Entry entry) {
                this.filter = filter;
                this.listIndex = listIndex;
                this.entry = entry;
            }

            void show(String statusMessage, NamedTextColor statusColor, boolean retryClaimButton) {
                if (!context.current().getAsBoolean() || !DialogMenus.canUse(player)) return;
                String plainTitle = PlainTextComponentSerializer.plainText().serialize(MailText.parse(entry.title()));
                Component title = Component.text(plainTitle, TextColor.color(0xFFE9A0), TextDecoration.BOLD);
                var builder = DialogMenus.builder(title)
                        .category("mail_detail")
                        .afterAction(DialogAfterAction.NONE);

                LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
                Component meta = label("state", "status", messages.text(context.language(), entry.read() ? "read" : "unread"))
                        .color(entry.read() ? NamedTextColor.GRAY : NamedTextColor.YELLOW);
                Component published = formatDate("published", entry.publishFrom(), now);
                if (published != null) meta = meta.append(Component.text("  ・  ", NamedTextColor.DARK_GRAY)).append(published);
                Component expires = formatDate("expires", entry.publishTo(), now);
                if (expires != null) meta = meta.append(Component.newline()).append(expires);
                builder.bodyText(meta);

                if (statusMessage != null && !statusMessage.isBlank()) {
                    builder.bodyText(Component.text(statusMessage,
                            statusColor == null ? NamedTextColor.GREEN : statusColor, TextDecoration.BOLD));
                }

                List<Component> bodyLines = MailText.lines(entry.body());
                if (!PlainTextComponentSerializer.plainText().serialize(MailText.parse(entry.body())).isBlank()) {
                    var body = Component.text();
                    body.append(Component.text("❖ " + messages.text(context.language(), "body"), NamedTextColor.GOLD));
                    for (Component line : bodyLines) {
                        body.append(Component.newline());
                        if (!PlainTextComponentSerializer.plainText().serialize(line).isEmpty()) {
                            body.append(MailText.bodyColor(line));
                        }
                    }
                    builder.bodyText(body.build());
                }

                if (entry.protectedAttachment()) {
                    builder.bodyText(Component.text("❖ " + messages.text(context.language(), "attachment"), NamedTextColor.GREEN));
                    for (var reward : entry.rewards()) {
                        var master = itemById.apply(reward.id());
                        String rewardName = resolveRewardName(reward.id(), master);
                        ItemStack icon = rewardIcon(reward.id(), master, reward.amount());
                        Component desc = MailText.bodyColor(MailText.parse(messages.format(
                                context.language(), "reward", "name", rewardName, "amount", "&r&e&l" + reward.amount())));
                        if (entry.read() && entry.receiveOnRead() && reward.amount() > 0) {
                            desc = desc.append(Component.space()).append(label("received").color(NamedTextColor.GREEN));
                        }
                        builder.bodyItem(icon, desc);
                    }
                    if (entry.hasRewards() && entry.rewards().isEmpty() && !entry.canClaimCurrency()) {
                        builder.bodyText(label("reward_unknown").color(NamedTextColor.GRAY));
                    }
                    if (entry.canClaimCurrency()) builder.bodyText(label("currency_web").color(NamedTextColor.GRAY));
                    if (entry.currencyClaimed()) builder.bodyText(label("currency_claimed").color(NamedTextColor.GRAY));
                }

                if (retryClaimButton && !entry.read() && entry.protectedAttachment()) {
                    builder.button(
                            DialogMenus.iconLabel(player, "mail",
                                    Component.text("報酬をもう一度受け取る", NamedTextColor.GREEN, TextDecoration.BOLD)),
                            Component.text("インベントリの空きを作った後に押してください", NamedTextColor.GRAY),
                            DialogMenus.WIDE_BUTTON_WIDTH,
                            () -> {
                                GuiSound.SELECT.play(player);
                                receive();
                            });
                }

                builder.exitAction(
                        DialogMenus.iconLabel(player, "back", label("back_to_list").color(NamedTextColor.WHITE)),
                        label("back_hint").color(NamedTextColor.GRAY),
                        DialogMenus.WIDE_BUTTON_WIDTH,
                        () -> {
                            GuiSound.SELECT.play(player);
                            load(filter, listIndex, false);
                        });
                detailToken = builder.showMultiAction(player, 1);
                shownToken = detailToken;
            }

            void markRead(Visible mail) {
                boolean accepted = dispatch.submit(player, () -> {
                    var result = service.markVisibleRead(mail, context.updatedBy(), context.current());
                    return () -> {
                        if (!stillValid(detailToken)) return;
                        if (result == null) {
                            player.sendMessage(label("missing").color(NamedTextColor.RED));
                            load(filter, listIndex, false);
                            return;
                        }
                        if (result.readFailed()) {
                            player.sendMessage(label("read_failed").color(NamedTextColor.RED));
                            return;
                        }
                        entry = result.entry();
                        show(null, null, false);
                    };
                });
                if (!accepted) player.sendMessage(label("read_failed").color(NamedTextColor.RED));
            }

            void receive() {
                Entry displayed = entry;
                boolean accepted = dispatch.submit(player, () -> {
                    if (!context.current().getAsBoolean()) return null;
                    var result = claim.receive(player, context, displayed, this::handleClaim);
                    return () -> handleClaim(result);
                });
                if (!accepted) handleClaim(ClaimResult.BUSY);
            }

            private void handleClaim(ClaimResult result) {
                if (!context.current().getAsBoolean()) return;
                String plainTitle = PlainTextComponentSerializer.plainText().serialize(MailText.parse(entry.title()));
                String banner = result.message == null ? null
                        : messages.format(context.language(), result.message, "title", plainTitle);
                NamedTextColor color = switch (result) {
                    case CLAIMED -> NamedTextColor.GREEN;
                    case CONFIRMING -> NamedTextColor.YELLOW;
                    default -> NamedTextColor.RED;
                };
                if (result == ClaimResult.READ || result == ClaimResult.CLAIMED) {
                    entry = entry.withRead();
                    if (result == ClaimResult.CLAIMED) GuiSound.SUCCESS.play(player);
                } else if (result.message != null) {
                    GuiSound.DENY.play(player);
                }
                if (result.message != null) {
                    player.sendMessage(Component.text(banner, color));
                }
                if (DialogMenus.isTokenActive(player, detailToken)) {
                    boolean retry = result == ClaimResult.NO_SPACE || result == ClaimResult.FAILED;
                    show(banner, color, retry);
                }
            }
        }

        private Component buildPreviewTooltip(Entry entry, LocalDateTime now) {
            String plainTitle = PlainTextComponentSerializer.plainText().serialize(MailText.parse(entry.title()));
            var tip = Component.text();
            tip.append(Component.text(plainTitle, entry.read() ? NamedTextColor.GRAY : NamedTextColor.GOLD, TextDecoration.BOLD));
            Component published = formatDate("published", entry.publishFrom(), now);
            if (published != null) tip.append(Component.newline()).append(published);
            Component expires = formatDate("expires", entry.publishTo(), now);
            if (expires != null) tip.append(Component.newline()).append(expires);
            List<Component> preview = MailText.lines(entry.body());
            if (!PlainTextComponentSerializer.plainText().serialize(MailText.parse(entry.body())).isBlank()) {
                tip.append(Component.newline());
                int shownLines = Math.min(preview.size(), LINES_PER_PREVIEW);
                for (int i = 0; i < shownLines; i++) {
                    tip.append(Component.newline()).append(MailText.bodyColor(preview.get(i)));
                }
            }
            if (entry.protectedAttachment()) {
                tip.append(Component.newline()).append(Component.newline())
                        .append(Component.text("❖ " + messages.text(context.language(), "attachment"), NamedTextColor.GREEN));
                for (var reward : entry.rewards()) {
                    var master = itemById.apply(reward.id());
                    String name = resolveRewardName(reward.id(), master);
                    tip.append(Component.newline()).append(Component.text("・" + name + " ×" + reward.amount(), NamedTextColor.YELLOW));
                }
                if (entry.canClaimCurrency()) tip.append(Component.newline()).append(label("currency_web").color(NamedTextColor.GRAY));
            }
            String hint = !entry.read() && entry.receiveOnRead() && entry.hasRewards() ? "claim_hint" : "open_body";
            tip.append(Component.newline()).append(Component.newline()).append(label(hint).color(NamedTextColor.AQUA));
            return tip.build();
        }

        private ItemStack rewardIcon(String itemId, JsonObject master, int amount) {
            int count = Math.clamp(amount, 1, 99);
            String currencyId = GoldCurrency.canonicalId(itemId);
            if (GoldCurrency.Denomination.NUGGET.itemId().equals(currencyId)) {
                return ItemStack.of(Material.GOLD_INGOT, count);
            }
            if (GoldCurrency.ASTRALD_ITEM_ID.equals(currencyId)) {
                return ItemStack.of(Material.NETHER_STAR, count);
            }
            if (master != null) {
                return ItemAppearance.from(master).stack(count, false);
            }
            return ItemStack.of(Material.CHEST, count);
        }

        private String resolveRewardName(String itemId, JsonObject master) {
            String currencyId = GoldCurrency.canonicalId(itemId);
            if (GoldCurrency.Denomination.NUGGET.itemId().equals(currencyId)) return "ゴールド";
            if (GoldCurrency.ASTRALD_ITEM_ID.equals(currencyId)) return "アストラルド";
            if (master != null && master.get("name") instanceof JsonPrimitive name
                    && name.isString() && !name.getAsString().isBlank()) return name.getAsString();
            return messages.text(context.language(), "reward_unknown");
        }

        private Component formatDate(String key, String date, LocalDateTime now) {
            if (date == null) return null;
            try {
                LocalDateTime local = LocalDateTime.parse(date, DateTimeFormatter.ISO_DATE_TIME);
                NamedTextColor color = "expires".equals(key) && !local.isAfter(now.plusDays(3))
                        ? NamedTextColor.RED : NamedTextColor.GRAY;
                return label(key, "date", local.format(DATE)).color(color);
            } catch (DateTimeParseException invalid) {
                return label(key, "date", date).color(NamedTextColor.GRAY);
            }
        }

        private Component label(String key, Object... arguments) {
            return noItalic(Component.text(messages.format(context.language(), key, arguments)));
        }

        private static String trimTitle(String text, int maxCodePoints) {
            if (text.codePointCount(0, text.length()) <= maxCodePoints) return text;
            int end = text.offsetByCodePoints(0, maxCodePoints - 1);
            return text.substring(0, end) + "…";
        }
    }

}
