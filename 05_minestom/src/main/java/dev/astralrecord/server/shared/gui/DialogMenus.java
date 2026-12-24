package dev.astralrecord.server.shared.gui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.ByteBinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.NumberBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.dialog.Dialog;
import net.minestom.server.dialog.DialogAction;
import net.minestom.server.dialog.DialogActionButton;
import net.minestom.server.dialog.DialogAfterAction;
import net.minestom.server.dialog.DialogBody;
import net.minestom.server.dialog.DialogInput;
import net.minestom.server.dialog.DialogMetadata;
import net.minestom.server.entity.Player;
import net.minestom.server.event.inventory.InventoryOpenEvent;
import net.minestom.server.event.player.PlayerCustomClickEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.tag.Tag;

/**
 * Java 版のネイティブ Dialog（{@link Dialog} / {@link PlayerCustomClickEvent}）を安全に扱う共通基盤。
 * 表示ごとに一意なトークンを発行し、古いパケットや他画面からの誤操作を防ぐ。
 */
public final class DialogMenus {
    public static final int DEFAULT_BUTTON_WIDTH = 165;
    public static final int WIDE_BUTTON_WIDTH = 220;
    public static final int BODY_WIDTH = 340;
    private static final Key ICON_FONT = Key.key("astralrecord", "dialog_icons");
    private static final String NAMESPACE = "astralrecord";
    private static final String KEY_PREFIX = "d/";
    private static final Tag<Session> ACTIVE = Tag.Transient("astralrecord.dialog_session");
    public static final Tag<Boolean> SUPPRESS_CLOSE_WINDOW_PACKET =
            Tag.Transient("astralrecord.suppress_close_window_packet");
    private static final AtomicLong TOKENS = new AtomicLong(1L);
    private static final Map<String, Character> ICON_GLYPHS = Map.ofEntries(
            Map.entry("status", '\uE700'),
            Map.entry("profile", '\uE700'),
            Map.entry("equipment", '\uE701'),
            Map.entry("skill", '\uE702'),
            Map.entry("currency", '\uE703'),
            Map.entry("quest", '\uE704'),
            Map.entry("guide", '\uE705'),
            Map.entry("adventure", '\uE706'),
            Map.entry("party", '\uE707'),
            Map.entry("players", '\uE708'),
            Map.entry("mail", '\uE709'),
            Map.entry("warp", '\uE70A'),
            Map.entry("item_protection", '\uE70B'),
            Map.entry("settings", '\uE70C'),
            Map.entry("trash", '\uE70D'),
            Map.entry("close", '\uE70E'),
            Map.entry("menu", '\uE70F'),
            Map.entry("setting_screen_hud", '\uE710'),
            Map.entry("back", '\uE711'));

    private static volatile Predicate<Player> packReady = player -> false;
    private static volatile Consumer<Player> beforeOpen = player -> {};
    private static volatile boolean registered;

    private DialogMenus() {}

    public static void configure(Predicate<Player> iconPackReady, Consumer<Player> beforeOpenHook) {
        packReady = iconPackReady == null ? player -> false : iconPackReady;
        beforeOpen = beforeOpenHook == null ? player -> {} : beforeOpenHook;
    }

    public static void register() {
        if (registered) return;
        registered = true;
        var events = MinecraftServer.getGlobalEventHandler();
        events.addListener(PlayerCustomClickEvent.class, DialogMenus::onCustomClick);
        events.addListener(PlayerDisconnectEvent.class, event -> event.getPlayer().removeTag(ACTIVE));
        events.addListener(InventoryOpenEvent.class, event -> {
            // 次の画面（OpenWindowPacket）がダイアログを直接置き換えるため ClearDialogPacket は送らずセッションのみ解除する。
            event.getPlayer().removeTag(ACTIVE);
        });
    }

    /** Java 版のオンラインプレイヤーなら Dialog を利用できる。統合版はチェスト画面へフォールバックする。 */
    public static boolean canUse(Player player) {
        return player != null && player.isOnline() && !BedrockInventoryBridge.isBedrock(player);
    }

    public static boolean isOpen(Player player) {
        return player != null && player.hasTag(ACTIVE);
    }

    public static boolean isOpen(Player player, String category) {
        if (player == null || category == null) return false;
        Session session = player.getTag(ACTIVE);
        return session != null && category.equals(session.category);
    }

    public static long activeToken(Player player) {
        if (player == null) return 0L;
        Session session = player.getTag(ACTIVE);
        return session == null ? 0L : session.token;
    }

    public static boolean isTokenActive(Player player, long token) {
        return token != 0L && activeToken(player) == token;
    }

    public static void refresh(Player player) {
        if (player == null || !player.isOnline()) return;
        Session session = player.getTag(ACTIVE);
        if (session != null && session.onRefresh != null) session.onRefresh.run();
    }

    /** 進行中のセッションだけを解除し、ClearDialogPacket は送らない（別画面へ直接遷移する場合に使用）。 */
    public static void detach(Player player) {
        if (player != null) player.removeTag(ACTIVE);
    }

    public static void close(Player player) {
        if (player == null) return;
        Session previous = player.getTag(ACTIVE);
        if (previous != null) player.removeTag(ACTIVE);
        if (player.isOnline() && !BedrockInventoryBridge.isBedrock(player)) {
            player.closeDialog();
        }
    }

    /** リソースパック適用時はアイコン字形、未適用時は見やすい記号をラベル先頭に付与する。 */
    public static Component iconLabel(Player player, String role, Component text) {
        Component prefix;
        Character glyph = role == null ? null : ICON_GLYPHS.get(role);
        if (glyph != null && player != null && packReady.test(player)) {
            prefix = Component.empty()
                    .append(Component.text(String.valueOf(glyph), NamedTextColor.WHITE).font(ICON_FONT))
                    .append(Component.space());
        } else {
            prefix = Component.text("▸ ", TextColor.color(0xD9A93A));
        }
        return Component.empty().decoration(TextDecoration.ITALIC, false).append(prefix).append(text);
    }

    /** プレイヤーの頭アイテム（DialogBody.Item 用）を生成する。 */
    public static ItemStack playerHead(Player online) {
        return playerHead(online.getUuid(), online.getUsername(), online);
    }

    public static ItemStack playerHead(UUID id, String fallbackName, Player online) {
        ItemStack head = ItemStack.of(Material.PLAYER_HEAD);
        if (online != null) {
            var skin = online.getSkin();
            ResolvableProfile profile = skin != null && skin.textures() != null && !skin.textures().isBlank()
                    ? new ResolvableProfile(skin)
                    : new ResolvableProfile(new ResolvableProfile.Partial(online.getUsername(), online.getUuid(), List.of()));
            return head.with(DataComponents.PROFILE, profile);
        }
        String name = fallbackName == null || fallbackName.isBlank() ? id.toString().substring(0, 8) : fallbackName;
        if (name.length() > 16) name = name.substring(0, 16);
        return head.with(DataComponents.PROFILE, new ResolvableProfile(new ResolvableProfile.Partial(name, id, List.of())));
    }

    public static boolean readBoolean(CompoundBinaryTag payload, String key, boolean fallback) {
        if (payload == null || key == null) return fallback;
        BinaryTag tag = payload.get(key);
        if (tag instanceof ByteBinaryTag b) return b.value() != 0;
        if (tag instanceof NumberBinaryTag n) return n.intValue() != 0;
        if (tag instanceof StringBinaryTag s) {
            String value = s.value().trim();
            if ("true".equalsIgnoreCase(value) || "on".equalsIgnoreCase(value) || "1".equals(value)) return true;
            if ("false".equalsIgnoreCase(value) || "off".equalsIgnoreCase(value) || "0".equals(value)) return false;
        }
        return fallback;
    }

    public static String readString(CompoundBinaryTag payload, String key, String fallback) {
        if (payload == null || key == null) return fallback;
        BinaryTag tag = payload.get(key);
        if (tag instanceof StringBinaryTag s) return s.value();
        if (tag instanceof NumberBinaryTag n) return String.valueOf(Math.round(n.doubleValue()));
        return fallback;
    }

    public static int readInt(CompoundBinaryTag payload, String key, int fallback) {
        if (payload == null || key == null) return fallback;
        BinaryTag tag = payload.get(key);
        if (tag instanceof NumberBinaryTag n) return (int) Math.round(n.doubleValue());
        if (tag instanceof StringBinaryTag s) {
            try {
                return (int) Math.round(Double.parseDouble(s.value().trim()));
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public static Builder builder(Component title) {
        return new Builder(title);
    }

    public static long confirm(Player player, Component title, List<DialogBody> body,
                               Component yesLabel, Component yesTooltip, Runnable onYes,
                               Component noLabel, Component noTooltip, Runnable onNo) {
        Builder b = builder(title).afterAction(DialogAfterAction.NONE);
        for (DialogBody entry : body) b.body(entry);
        return b.showConfirmation(player, yesLabel, yesTooltip, 150, onYes, noLabel, noTooltip, 150, onNo);
    }

    private static void onCustomClick(PlayerCustomClickEvent event) {
        Key key = event.getKey();
        if (!NAMESPACE.equals(key.namespace())) return;
        String value = key.value();
        if (!value.startsWith(KEY_PREFIX)) return;
        int slash = value.indexOf('/', KEY_PREFIX.length());
        if (slash < 0) return;
        long token;
        try {
            token = Long.parseLong(value.substring(KEY_PREFIX.length(), slash));
        } catch (NumberFormatException ignored) {
            return;
        }
        String actionId = value.substring(slash + 1);
        Player player = event.getPlayer();
        Session session = player.getTag(ACTIVE);
        if (session == null || session.token != token) return;
        Handler handler = session.handlers.get(actionId);
        if (handler == null) return;
        if (handler.closesDialog) {
            if (player.getTag(ACTIVE) == session) player.removeTag(ACTIVE);
            player.closeDialog();
        }
        CompoundBinaryTag payload = event.getPayload() instanceof CompoundBinaryTag compound
                ? compound : CompoundBinaryTag.empty();
        handler.action.accept(payload);
    }

    private static void dismissInventory(Player player) {
        if (player.getOpenInventory() == null) return;
        // サーバー側の開中インベントリ状態を閉じて検証しつつ、CloseWindowPacket は抑止して
        // 後続の ShowDialogPacket で直接画面を置き換える（カーソル位置リセットを防ぐ）。
        player.setTag(SUPPRESS_CLOSE_WINDOW_PACKET, Boolean.TRUE);
        try {
            player.closeInventory();
        } finally {
            player.removeTag(SUPPRESS_CLOSE_WINDOW_PACKET);
        }
    }

    private record Handler(Consumer<CompoundBinaryTag> action, boolean closesDialog) {}

    private record Session(long token, String category, Map<String, Handler> handlers, Runnable onRefresh) {}

    public static final class Builder {
        private final long token = TOKENS.getAndIncrement();
        private final Component title;
        private Component externalTitle;
        private String category = "";
        private boolean canCloseWithEscape = true;
        private DialogAfterAction afterAction = DialogAfterAction.NONE;
        private final List<DialogBody> bodies = new ArrayList<>();
        private final List<DialogInput> inputs = new ArrayList<>();
        private final List<DialogActionButton> buttons = new ArrayList<>();
        private DialogActionButton exitButton;
        private final Map<String, Handler> handlers = new HashMap<>();
        private Runnable onRefresh;
        private int nextId;

        private Builder(Component title) {
            this.title = Objects.requireNonNull(title);
        }

        public Builder externalTitle(Component externalTitle) {
            this.externalTitle = externalTitle;
            return this;
        }

        public Builder category(String category) {
            this.category = category == null ? "" : category;
            return this;
        }

        public Builder canCloseWithEscape(boolean value) {
            this.canCloseWithEscape = value;
            return this;
        }

        public Builder afterAction(DialogAfterAction afterAction) {
            this.afterAction = Objects.requireNonNull(afterAction);
            return this;
        }

        public Builder onRefresh(Runnable onRefresh) {
            this.onRefresh = onRefresh;
            return this;
        }

        public Builder body(DialogBody body) {
            bodies.add(Objects.requireNonNull(body));
            return this;
        }

        public Builder bodyText(Component text) {
            return bodyText(text, BODY_WIDTH);
        }

        public Builder bodyText(Component text, int width) {
            bodies.add(new DialogBody.PlainMessage(text, width));
            return this;
        }

        public Builder bodyItem(ItemStack item, Component description) {
            return bodyItem(item, description, 16, 16, false, true);
        }

        public Builder bodyItem(ItemStack item, Component description, int width, int height,
                                boolean showDecoration, boolean showTooltip) {
            DialogBody.PlainMessage desc = description == null ? null : new DialogBody.PlainMessage(description, BODY_WIDTH - 24);
            bodies.add(new DialogBody.Item(item, desc, showDecoration, showTooltip, width, height));
            return this;
        }

        public Builder input(DialogInput input) {
            inputs.add(Objects.requireNonNull(input));
            return this;
        }

        public Builder button(Component label, Component tooltip, int width, Runnable action) {
            buttons.add(staticButton(label, tooltip, width, action, false));
            return this;
        }

        /** 押下後にダイアログを完全に閉じてゲーム画面へ戻るボタン（他画面へ遷移する場合は {@link #button} を使う）。 */
        public Builder buttonAndClose(Component label, Component tooltip, int width, Runnable action) {
            buttons.add(staticButton(label, tooltip, width, action, true));
            return this;
        }

        /** クリック不可・案内専用ボタン（アクション無し）。 */
        public Builder disabledButton(Component label, Component tooltip, int width) {
            buttons.add(new DialogActionButton(label, tooltip, width, null));
            return this;
        }

        /** 入力欄の値を受け取るボタン（DynamicCustom）。 */
        public Builder submitButton(Component label, Component tooltip, int width, Consumer<CompoundBinaryTag> action) {
            String id = "s" + (nextId++);
            handlers.put(id, new Handler(action, false));
            buttons.add(new DialogActionButton(label, tooltip, width,
                    new DialogAction.DynamicCustom(actionKey(id), CompoundBinaryTag.empty())));
            return this;
        }

        /** 下部単独の終了ボタン（押すとダイアログを閉じる）。 */
        public Builder exitClose(Component label, Component tooltip, int width) {
            exitButton = staticButton(label, tooltip, width, () -> {}, true);
            return this;
        }

        /** 下部単独の戻る・切替ボタン（ハンドラ側で次画面を開く）。 */
        public Builder exitAction(Component label, Component tooltip, int width, Runnable action) {
            exitButton = staticButton(label, tooltip, width, action, false);
            return this;
        }

        /** 下部単独の戻る・終了ボタン（押下後にゲーム画面へ戻る場合のみ使用し、他画面へ遷移する場合は {@link #exitAction} を使う）。 */
        public Builder exitAndClose(Component label, Component tooltip, int width, Runnable action) {
            exitButton = staticButton(label, tooltip, width, action, true);
            return this;
        }

        public long showMultiAction(Player player, int columns) {
            DialogMetadata meta = metadata();
            if (buttons.isEmpty()) {
                DialogActionButton fallback = exitButton != null
                        ? exitButton
                        : staticButton(Component.text("閉じる", NamedTextColor.RED), null, WIDE_BUTTON_WIDTH, () -> {}, true);
                return display(player, new Dialog.Notice(meta, fallback));
            }
            Dialog dialog = new Dialog.MultiAction(meta, List.copyOf(buttons), exitButton, Math.max(1, columns));
            return display(player, dialog);
        }

        public long showConfirmation(Player player,
                                     Component yesLabel, Component yesTooltip, int yesWidth, Runnable onYes,
                                     Component noLabel, Component noTooltip, int noWidth, Runnable onNo) {
            DialogMetadata meta = metadata();
            DialogActionButton yes = staticButton(yesLabel, yesTooltip, yesWidth, onYes, false);
            DialogActionButton no = staticButton(noLabel, noTooltip, noWidth, onNo, false);
            return display(player, new Dialog.Confirmation(meta, yes, no));
        }

        public long showNotice(Player player, Component buttonLabel, Component tooltip, int width, Runnable onAction, boolean closes) {
            DialogMetadata meta = metadata();
            DialogActionButton action = staticButton(buttonLabel, tooltip, width, onAction, closes);
            return display(player, new Dialog.Notice(meta, action));
        }

        private DialogActionButton staticButton(Component label, Component tooltip, int width, Runnable action, boolean closes) {
            if (action == null) {
                return new DialogActionButton(label, tooltip, width, null);
            }
            String id = "b" + (nextId++);
            handlers.put(id, new Handler(payload -> action.run(), closes));
            return new DialogActionButton(label, tooltip, width, new DialogAction.Custom(actionKey(id), null));
        }

        private Key actionKey(String id) {
            return Key.key(NAMESPACE, KEY_PREFIX + token + "/" + id);
        }

        private DialogMetadata metadata() {
            return new DialogMetadata(title, externalTitle, canCloseWithEscape, false, afterAction,
                    List.copyOf(bodies), List.copyOf(inputs));
        }

        private long display(Player player, Dialog dialog) {
            if (!canUse(player)) return 0L;
            beforeOpen.accept(player);
            boolean fromGui = player.getOpenInventory() instanceof ActionMenu || isOpen(player);
            GuiSound.recordOpen(player, fromGui);
            GuiSound.runWithoutCloseSound(player, () -> dismissInventory(player));
            player.setTag(ACTIVE, new Session(token, category, Map.copyOf(handlers), onRefresh));
            player.showDialog(dialog);
            return token;
        }
    }
}
