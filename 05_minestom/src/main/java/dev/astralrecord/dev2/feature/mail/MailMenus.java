package dev.astralrecord.dev2.feature.mail;

import dev.astralrecord.dev2.feature.mail.MailService.Entry;
import dev.astralrecord.dev2.feature.mail.MailService.Filter;
import dev.astralrecord.dev2.feature.mail.MailService.Inbox;
import dev.astralrecord.dev2.feature.mail.MailService.Visible;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.AbstractInventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

public final class MailMenus {
    private static final int MAILS_PER_PAGE = 45;
    private static final int LINES_PER_BODY = 8;
    private static final int BODY = 22;
    private static final int PREVIOUS = 45;
    private static final int FILTER = 47;
    private static final int BACK = 49;
    private static final int NEXT = 53;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");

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

    private final MailService service;
    private final Dispatch dispatch;
    private final MessageCatalog messages;
    private final MailNavigation navigation;

    public MailMenus(Path root, MailService service, Dispatch dispatch) throws IOException {
        this.service = service;
        this.dispatch = dispatch;
        this.messages = MessageCatalog.load(root, "mail",
                "list", "detail", "empty", "all", "unread", "read", "filter", "filter_selected", "filter_next",
                "page", "previous", "next", "back", "back_to_list", "open_body", "body_here", "published", "expires",
                "attachment", "currency_claimed", "unavailable", "missing", "read_failed", "busy");
        this.navigation = new MailNavigation();
    }

    /** ゲームスレッドから呼ぶ。戻る操作は、その接続・キャラクターが現在も有効なときだけ実行する。 */
    public void openList(Player player, Context context, Runnable back) {
        var visit = new Visit(player, context, Objects.requireNonNull(back));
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
            boolean accepted = dispatch.submit(player, () -> {
                Runnable result;
                try {
                    result = context.current().getAsBoolean() ? load.run() : null;
                } catch (IOException unavailable) {
                    result = () -> player.sendMessage(label("unavailable"));
                }
                Runnable display = result;
                return () -> {
                    pending = false;
                    if (display != null && showing(source)) display.run();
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
            ActionMenu menu = menu("list", shown, pages);
            int start = shown * MAILS_PER_PAGE;
            List<Entry> visible = inbox.entries().subList(start, Math.min(start + MAILS_PER_PAGE, inbox.entries().size()));
            for (int slot = 0; slot < visible.size(); slot++) {
                Entry entry = visible.get(slot);
                menu.button(slot, card(entry, List.of(label("open_body"))), () -> open(menu, inbox, entry, shown));
            }
            if (visible.isEmpty()) menu.setItemStack(BODY, item(Material.PAPER, label("empty")));
            Filter filter = inbox.filter();
            var control = item(Material.HOPPER, label("filter")).withLore(List.of(
                    label("filter_selected", "filter", messages.text(context.language(), filter.key)),
                    label("filter_next", "filter", messages.text(context.language(), filter.next().key))));
            menu.button(FILTER, control, () -> load(menu, filter.next(), 0));
            menu.button(BACK, navigation.icon("back", label("back")), () -> {
                if (showing(menu)) back.run();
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
                    if (body.show(0) && !entry.read() && !entry.protectedAttachment()) body.markRead(mail);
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
                ActionMenu menu = menu("detail", page, pages);
                menu.setItemStack(BODY, bodyCard(page));
                menu.setItemStack(4, item(Material.BOOK, label("body_here")));
                menu.button(BACK, navigation.icon("back", label("back_to_list")), () -> load(menu, filter, listIndex));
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
                        entry = result.entry();
                        ItemStack card = bodyCard(index);
                        shown.setItemStack(BODY, card);
                        // 統合版では論理画面の内容が物理チェストに複製される。
                        var physical = player.getOpenInventory();
                        if (physical != shown && BedrockInventoryBridge.page(physical) == shown) {
                            physical.setItemStack(BODY, card);
                        }
                    };
                });
                if (!accepted) player.sendMessage(label("read_failed"));
            }

            private ItemStack bodyCard(int page) {
                int start = page * LINES_PER_BODY;
                return card(entry, lines.subList(start, Math.min(start + LINES_PER_BODY, lines.size())));
            }
        }

        ActionMenu menu(String title, int index, int pages) {
            Component caption = label(title);
            if (pages > 1) caption = caption.append(Component.space()).append(pageLabel(index, pages));
            var menu = new ActionMenu(InventoryType.CHEST_6_ROW, caption);
            var spacer = item(Material.GRAY_STAINED_GLASS_PANE, Component.space());
            for (int slot = MAILS_PER_PAGE; slot < menu.getSize(); slot++) menu.setItemStack(slot, spacer);
            return menu;
        }

        void pageButtons(ActionMenu menu, int index, int pages, Runnable previous, Runnable next) {
            pageButton(menu, PREVIOUS, "previous", index > 0, index - 1, pages, previous);
            pageButton(menu, NEXT, "next", index + 1 < pages, index + 1, pages, next);
        }

        void pageButton(ActionMenu menu, int slot, String role, boolean enabled, int target, int pages, Runnable action) {
            var button = navigation.icon(enabled ? role : "disabled", label(role))
                    .withLore(List.of(pageLabel(Math.clamp(target, 0, pages - 1), pages)));
            if (enabled) {
                menu.button(slot, button, () -> {
                    if (showing(menu) && !pending) action.run();
                });
            } else {
                menu.setItemStack(slot, button);
            }
        }

        ItemStack card(Entry entry, List<Component> extra) {
            String title = PlainTextComponentSerializer.plainText().serialize(MailText.parse(entry.title()));
            Component name = entry.read() ? Component.text(title, NamedTextColor.GRAY)
                    : Component.text(title, NamedTextColor.GOLD, TextDecoration.BOLD);
            var lore = new ArrayList<Component>();
            lore.add(label(entry.read() ? "read" : "unread"));
            if (entry.publishFrom() != null) lore.add(label("published", "date", date(entry.publishFrom())));
            if (entry.publishTo() != null) lore.add(label("expires", "date", date(entry.publishTo())));
            if (entry.hasRewards() || entry.canClaimCurrency()) lore.add(label("attachment"));
            if (entry.currencyClaimed()) lore.add(label("currency_claimed"));
            lore.add(Component.empty());
            lore.addAll(extra);
            return new ItemAppearance(entry.icon(), entry.iconTexture(), 0, 0, !entry.read(), null, null, null)
                    .stack(1, false).withCustomName(noItalic(name)).withLore(lore);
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

    private static String date(String value) {
        try {
            return LocalDateTime.parse(value, DateTimeFormatter.ISO_DATE_TIME).format(DATE);
        } catch (DateTimeParseException invalid) {
            return value;
        }
    }
}
