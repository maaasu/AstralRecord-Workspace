package io.github.maaasu.astralRecord.feature.player.service;

import io.github.maaasu.astralRecord.AstralRecord;
import io.github.maaasu.astralRecord.feature.account.service.AccountDisplayNameFormatter;
import io.github.maaasu.astralRecord.feature.discord.service.GlobalChatBridge;
import io.github.maaasu.astralRecord.feature.item.service.ItemStackFactory;
import io.github.maaasu.astralRecord.feature.item.view.ItemTagLore;
import io.github.maaasu.astralRecord.feature.network.NetworkChatBridge;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.player.model.AstPlayer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * プレイヤー向けメッセージ送信を一元管理するサービス。
 * システムメッセージは必ず共通タグを先頭に付与し、
 * 全体チャット・パーティーチャット・ダイレクトメッセージも
 * このサービス経由で送信する。
 */
public final class PlayerMessageService {
    private static final PlayerMessageService FALLBACK_INSTANCE = new PlayerMessageService();
    private final ChatMessageConverter chatMessageConverter;
    private final ConcurrentMap<UUID, CompletableFuture<Void>> chatDeliveryTails = new ConcurrentHashMap<>();
    private @Nullable GlobalChatBridge globalChatBridge;
    private @Nullable NetworkChatBridge networkChatBridge;

    /**
     * PlayerMessageService を初期化する。
     */
    public PlayerMessageService() {
        this(new GoogleImeChatMessageConverter());
    }

    /**
     * 指定したチャット変換器を使うメッセージサービスを初期化します。
     *
     * @param chatMessageConverter ローマ字チャット本文の変換器
     */
    PlayerMessageService(@NotNull ChatMessageConverter chatMessageConverter) {
        this.chatMessageConverter = chatMessageConverter;
    }

    /**
     * プラグインから保持している単一インスタンスを返す。
     * プラグイン未初期化のテスト環境ではフォールバックインスタンスを返す。
     *
     * @return メッセージ送信サービス
     */
    public static @NotNull PlayerMessageService getInstance() {
        AstralRecord plugin = AstralRecord.getInstance();
        if (plugin != null && plugin.getPlayerMessageService() != null) {
            return plugin.getPlayerMessageService();
        }
        return FALLBACK_INSTANCE;
    }

    /**
     * AstPlayer へシステムメッセージを送信する。
     *
     * @param player 送信先プレイヤー
     * @param msgId メッセージID
     * @param args 置換引数
     */
    public void send(@NotNull AstPlayer player, @NotNull PlayerMsgId msgId, Object... args) {
        send(player.getBukkit(), msgId, args);
    }

    /**
     * プレイヤーへシステムメッセージを送信する。
     *
     * @param player 送信先プレイヤー
     * @param msgId メッセージID
     * @param args 置換引数
     */
    public void send(@NotNull Player player, @NotNull PlayerMsgId msgId, Object... args) {
        sendComponent(player, decorateAccountPlayerArguments(
            PlayerMsgResource.formatComponent(msgId.getId(), args),
            args
        ));
    }

    /**
     * コマンド送信者へシステムメッセージを送信する。
     * プレイヤー送信時のみ共通タグを付与する。
     *
     * @param sender 送信先
     * @param msgId メッセージID
     * @param args 置換引数
     */
    public void send(@NotNull CommandSender sender, @NotNull PlayerMsgId msgId, Object... args) {
        if (sender instanceof Player player) {
            send(player, msgId, args);
            return;
        }
        sender.sendMessage(PlayerMsgResource.format(msgId.getId(), args));
    }

    /**
     * 既存の整形済み文字列をプレイヤーへ送信する。
     * 文字列は共通タグ付きシステムメッセージとして扱う。
     *
     * @param player 送信先プレイヤー
     * @param message 整形済みメッセージ
     */
    public void sendRaw(@NotNull Player player, @NotNull String message) {
        Component decorated = PlayerMsgResource.decorateInteractiveArguments(message);
        sendComponent(player, decorateOnlineAccountPlayers(decorated));
    }

    /**
     * 既存の整形済み文字列をコマンド送信者へ送信する。
     * プレイヤー送信時のみ共通タグを付与する。
     *
     * @param sender 送信先
     * @param message 整形済みメッセージ
     */
    public void sendRaw(@NotNull CommandSender sender, @NotNull String message) {
        if (sender instanceof Player player) {
            sendRaw(player, message);
            return;
        }
        sender.sendMessage(message);
    }

    /**
     * Adventure Component をプレイヤーへシステムメッセージとして送信する。
     *
     * @param player 送信先プレイヤー
     * @param message 本文Component
     */
    public void sendComponent(@NotNull Player player, @NotNull Component message) {
        sendUnprefixedComponent(player, systemPrefix().append(message));
    }

    /**
     * 独自の見出しを持つチャプター案内などを、組み立て済みの体裁で送信します。
     * @param player オンラインの送信先プレイヤー
     * @param message 見出しやクリック操作を含む本文コンポーネント
     */
    public void sendUnprefixedComponent(@NotNull Player player, @NotNull Component message) {
        if (player.isOnline()) {
            player.sendMessage(message);
        }
    }

    /**
     * プレイヤー名をプレイヤー情報 GUI のクリック導線として含むメッセージを生成する。
     * Bukkit の参加・退出イベントなど、呼び出し側が配信を担当するメッセージに利用する。
     *
     * @param msgId メッセージ ID
     * @param playerName 対象プレイヤー名
     * @return プレイヤー情報へのクリック導線を含むメッセージ
     */
    public @NotNull Component formatInteractivePlayerMessage(
        @NotNull PlayerMsgId msgId,
        @NotNull String playerName
    ) {
        return PlayerMsgResource.formatPlayerComponent(msgId.getId(), playerName);
    }

    /**
     * アカウント表示名をプレイヤー情報へのクリック導線として埋め込んだメッセージを生成します。
     * 表示文字列はアカウント名とスロット番号、クリック先の識別子は MCID です。
     *
     * @param msgId メッセージ ID
     * @param astPlayer 表示対象プレイヤー
     * @return アカウント表示名を含むメッセージ
     */
    public @NotNull Component formatInteractiveAccountMessage(
        @NotNull PlayerMsgId msgId,
        @NotNull AstPlayer astPlayer
    ) {
        String displayName = AccountDisplayNameFormatter.toPlain(astPlayer.getAccount());
        return replaceAccountDisplay(
            PlayerMsgResource.formatPlainComponent(msgId.getId(), displayName),
            astPlayer
        );
    }

    /**
     * アカウント表示名を使った参加・退出メッセージを全員へ配信します。
     *
     * @param msgId メッセージ ID
     * @param astPlayer 表示対象プレイヤー
     */
    public void broadcastAccountMessage(@NotNull PlayerMsgId msgId, @NotNull AstPlayer astPlayer) {
        Component component = formatInteractiveAccountMessage(msgId, astPlayer);
        for (Player recipient : Bukkit.getOnlinePlayers()) {
            if (recipient.isOnline()) {
                recipient.sendMessage(component);
            }
        }
    }

    /**
     * 全体チャットの外部中継先を設定する。
     *
     * @param globalChatBridge 外部中継先。{@code null} で解除
     */
    public void setGlobalChatBridge(@Nullable GlobalChatBridge globalChatBridge) {
        this.globalChatBridge = globalChatBridge;
    }

    /** Proxy経由の全体チャット中継先を設定します。 */
    public void setNetworkChatBridge(@Nullable NetworkChatBridge networkChatBridge) {
        this.networkChatBridge = networkChatBridge;
    }

    /**
     * クリック時に指定コマンドを実行するシステムメッセージを送信する。
     *
     * @param player 送信先プレイヤー
     * @param msgId メッセージ ID
     * @param command クリック時に実行するスラッシュ付きコマンド
     * @param args 置換引数
     */
    public void sendClickable(
        @NotNull Player player,
        @NotNull PlayerMsgId msgId,
        @NotNull String command,
        Object... args
    ) {
        Component message = PlayerMsgResource.formatPlainComponent(msgId.getId(), args)
            .clickEvent(ClickEvent.runCommand(command));
        sendComponent(
            player,
            decorateAccountPlayerArguments(message, args)
        );
    }

    /**
     * メッセージ引数がオンラインプレイヤーの MCID である場合、その表示部分をアカウント表示へ置換します。
     * クリック時の識別には引き続き MCID を使用します。
     *
     * @param message 置換対象のメッセージ
     * @param args メッセージ引数
     * @return アカウント表示へ置換したメッセージ
     */
    public @NotNull Component decorateAccountPlayerArguments(
        @NotNull Component message,
        Object... args
    ) {
        Component decorated = message;
        if (args == null) {
            return decorated;
        }
        for (Object arg : args) {
            if (!(arg instanceof String playerName)) {
                continue;
            }
            Player player = Bukkit.getPlayerExact(playerName);
            AstPlayer astPlayer = player == null ? null : AstPlayerCache.get(player);
            if (astPlayer == null) {
                continue;
            }
            decorated = replaceAccountDisplay(decorated, astPlayer, playerName);
        }
        return decorated;
    }

    /**
     * 整形済みメッセージ内のオンラインプレイヤー名を、ロード済みアカウントの表示へ置換します。
     * 既に {@code accountName#slotIndex} 形式になっている箇所は置換対象から除外します。
     *
     * @param message 置換対象のメッセージ
     * @return アカウント表示へ置換したメッセージ
     */
    private @NotNull Component decorateOnlineAccountPlayers(@NotNull Component message) {
        Component decorated = message;
        for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
            AstPlayer astPlayer = AstPlayerCache.get(onlinePlayer);
            if (astPlayer == null || astPlayer.getAccount() == null) {
                continue;
            }
            decorated = replaceAccountDisplay(decorated, astPlayer, onlinePlayer.getName());
        }
        return decorated;
    }

    /**
     * 全体チャットをオンラインプレイヤー全員へ配信する。
     * 発言者ラベルにはTABと同じクラスレベル・VIP色を使う。
     *
     * @param sender 発言者
     * @param message チャット本文
     */
    public void broadcastGlobalChat(@NotNull Player sender, @NotNull String message) {
        String normalizedMessage = ChatMessageSanitizer.normalize(message);
        if (normalizedMessage.isBlank()) {
            return;
        }
        deliverConvertedChat(sender, normalizedMessage, conversion -> broadcastGlobalChatNow(sender, conversion));
    }

    private void broadcastGlobalChatNow(@NotNull Player sender, @NotNull ChatMessageConversion conversion) {
        String chatText = conversion.asPlainText();
        if (!chatText.isBlank() && networkChatBridge != null
            && networkChatBridge.publish(sender, conversion)) {
            return;
        }
        AstPlayer astPlayer = AstPlayerCache.get(sender);
        Component component = PlayerMsgResource.formatPlainComponent(
            PlayerMsgId.P_5941.getId()
        ).append(Component.space()).append(playerLabel(sender, astPlayer)).append(Component.text(": ", NamedTextColor.WHITE))
            .append(chatBodyComponent(conversion));
        for (Player recipient : Bukkit.getOnlinePlayers()) {
            if (recipient.isOnline()) {
                recipient.sendMessage(component);
            }
        }
        if (!chatText.isBlank() && globalChatBridge != null) {
            globalChatBridge.publishMinecraftGlobalChat(sender, chatText);
        }
    }

    /**
     * Discordの全体チャットをオンラインプレイヤーへAstralRecord形式で配信する。
     *
     * @param authorName Discord表示名
     * @param message メッセージ本文
     */
    public void broadcastDiscordGlobalChat(@NotNull String authorName, @NotNull String message) {
        String normalizedAuthorName = ChatMessageSanitizer.normalize(authorName, 64);
        String normalizedMessage = ChatMessageSanitizer.normalize(message);
        if (normalizedAuthorName.isBlank() || normalizedMessage.isBlank()) {
            return;
        }
        Component component = PlayerMsgResource.getComponent(PlayerMsgId.P_6990.getId())
            .append(Component.space())
            .append(Component.text(normalizedAuthorName))
            .append(Component.text(": "))
            .append(Component.text(normalizedMessage));
        for (Player recipient : Bukkit.getOnlinePlayers()) {
            if (recipient.isOnline()) {
                recipient.sendMessage(component);
            }
        }
    }

    /**
     * アイテム名をホバー・コピー操作付きで全体チャットへ配信する。
     * 発言者ラベルにはTABと同じクラスレベル・VIP色を使う。
     * ホバー内のランダムステータス範囲行は受信者のロード済み設定に従って表示する。
     *
     * @param sender 送信者
     * @param itemName チャットへ表示し、クリック時にコピーする装飾なしのアイテム名
     * @param itemTooltip ホバー表示に使うアイテムのスナップショット
     */
    public void broadcastGlobalItemChat(
        @NotNull Player sender,
        @NotNull String itemName,
        @NotNull ItemStack itemTooltip
    ) {
        AstPlayer astPlayer = AstPlayerCache.get(sender);
        Component prefix = PlayerMsgResource.formatPlainComponent(
            PlayerMsgId.P_5941.getId()
        ).append(Component.space()).append(playerLabel(sender, astPlayer)).append(Component.text(": ", NamedTextColor.WHITE));
        AstralRecord plugin = AstralRecord.getInstance();
        var itemService = plugin == null ? null : plugin.getItemService();
        String itemId = itemService != null && itemTooltip.hasItemMeta() ? ItemStackFactory.getAstralItemId(itemTooltip) : null;
        var model = itemId == null ? null : itemService.findLoadedById(itemId);
        ItemStack taggedTooltip = ItemTagLore.forHover(itemTooltip, model);
        for (Player recipient : Bukkit.getOnlinePlayers()) {
            if (recipient.isOnline()) {
                ItemStack tooltip = taggedTooltip;
                if (taggedTooltip.hasItemMeta() && (plugin == null || plugin.getPlayerSettingService() == null
                    || !plugin.getPlayerSettingService().isRandomStatusRangeDisplayEnabled(recipient.getUniqueId()))) {
                    tooltip = taggedTooltip.clone();
                    ItemStackFactory.hideRandomStatusRangeLore(tooltip);
                }
                recipient.sendMessage(prefix.append(Component.text(itemName)
                    .hoverEvent(tooltip.asHoverEvent())
                    .clickEvent(ClickEvent.copyToClipboard(itemName))));
            }
        }
    }

    /**
     * パーティーチャットを対象プレイヤーへ配信する。
     * 発言者のプレイヤーレベルを表示する。
     *
     * @param recipients 受信者一覧
     * @param sender 発言者
     * @param partyName 監視表示に使うパーティー識別名
     * @param message チャット本文
     */
    public void broadcastPartyChat(
        @NotNull Collection<Player> recipients,
        @NotNull Player sender,
        @NotNull String partyName,
        @NotNull String message
    ) {
        String normalizedMessage = ChatMessageSanitizer.normalize(message);
        if (normalizedMessage.isBlank()) {
            return;
        }
        deliverConvertedChat(
            sender,
            normalizedMessage,
            conversion -> broadcastPartyChatNow(recipients, sender, partyName, conversion)
        );
    }

    private void broadcastPartyChatNow(
        @NotNull Collection<Player> recipients,
        @NotNull Player sender,
        @NotNull String partyName,
        @NotNull ChatMessageConversion conversion
    ) {
        String chatText = conversion.asPlainText();
        AstPlayer astPlayer = AstPlayerCache.get(sender);
        String displayName = astPlayer == null
            ? sender.getName()
            : AccountDisplayNameFormatter.toPlain(astPlayer.getAccount());
        Component component = PlayerMsgResource.formatPlainComponent(
            PlayerMsgId.P_5942.getId()
        ).append(Component.space()).append(playerLabel(sender, astPlayer)).append(Component.text(": ", NamedTextColor.WHITE))
            .append(chatBodyComponent(conversion));
        for (Player recipient : recipients) {
            if (recipient.isOnline()) {
                recipient.sendMessage(component);
            }
        }
        NetworkChatBridge bridge = networkChatBridge;
        if (bridge != null) {
            Set<UUID> participantIds = new LinkedHashSet<>();
            participantIds.add(sender.getUniqueId());
            for (Player recipient : recipients) {
                participantIds.add(recipient.getUniqueId());
            }
            bridge.publishPartyMessage(sender, displayName, partyName, participantIds, conversion);
        }
    }

    /**
     * ダイレクトメッセージを送受信者へ配信する。
     * 送受信者はアカウント表示名だけを表示し、クラス・レベル・AFK・チャンネルを付けない。
     *
     * @param sender 送信者
     * @param target 受信者
     * @param message メッセージ本文
     */
    public void sendDirectMessage(@NotNull Player sender, @NotNull Player target, @NotNull String message) {
        String normalizedMessage = ChatMessageSanitizer.normalize(message);
        if (normalizedMessage.isBlank()) {
            return;
        }
        deliverConvertedChat(sender, normalizedMessage, conversion -> sendDirectMessageNow(sender, target, conversion));
    }

    /**
     * 別backendに接続中のプレイヤーへDMの配送を要求します。
     *
     * @param sender 送信者
     * @param targetName 受信者のMCID
     * @param message メッセージ本文
     */
    public void sendRemoteDirectMessage(
        @NotNull Player sender,
        @NotNull String targetName,
        @NotNull String message
    ) {
        String normalizedMessage = ChatMessageSanitizer.normalize(message);
        if (normalizedMessage.isBlank()) {
            return;
        }
        deliverConvertedChat(sender, normalizedMessage, conversion -> {
            NetworkChatBridge bridge = networkChatBridge;
            if (bridge == null || !bridge.publishRemoteDirectMessage(sender, targetName, conversion)) {
                send(sender, PlayerMsgId.P_5905, targetName);
            }
        });
    }

    private void sendDirectMessageNow(
        @NotNull Player sender,
        @NotNull Player target,
        @NotNull ChatMessageConversion conversion
    ) {
        String chatText = conversion.asPlainText();
        AstPlayer senderAstPlayer = AstPlayerCache.get(sender);
        AstPlayer targetAstPlayer = AstPlayerCache.get(target);
        String senderDisplayName = senderAstPlayer == null
            ? sender.getName()
            : AccountDisplayNameFormatter.toPlain(senderAstPlayer.getAccount());
        String targetDisplayName = targetAstPlayer == null
            ? target.getName()
            : AccountDisplayNameFormatter.toPlain(targetAstPlayer.getAccount());
        long frame = System.nanoTime() / 100_000_000L;
        Component senderName = senderAstPlayer == null
            ? Component.text(sender.getName(), NamedTextColor.WHITE)
            : AccountDisplayNameFormatter.toAnimatedComponent(senderAstPlayer.getAccount(), frame);
        Component targetName = targetAstPlayer == null
            ? Component.text(target.getName(), NamedTextColor.WHITE)
            : AccountDisplayNameFormatter.toAnimatedComponent(targetAstPlayer.getAccount(), frame);
        Component names = senderName
            .append(Component.text(" → ", NamedTextColor.WHITE))
            .append(targetName)
            .append(Component.text(": ", NamedTextColor.WHITE));
        Component sent = PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_5943.getId())
            .append(Component.space()).append(names).append(chatBodyComponent(conversion));
        Component received = PlayerMsgResource.formatPlainComponent(PlayerMsgId.P_5944.getId())
            .append(Component.space()).append(names).append(chatBodyComponent(conversion));
        if (sender.isOnline()) {
            sender.sendMessage(sent);
        }
        if (target.isOnline()) {
            target.sendMessage(received);
        }
        NetworkChatBridge bridge = networkChatBridge;
        if (bridge != null) {
            bridge.publishDirectMessage(
                sender,
                senderDisplayName,
                targetDisplayName,
                Set.of(sender.getUniqueId(), target.getUniqueId()),
                conversion
            );
        }
    }

    /**
     * チャット本文を変換し、Bukkit操作は必ずメインスレッドで実行します。
     *
     * @param message 正規化済み本文
     * @param delivery 変換済み本文の配信処理
     */
    private void deliverConvertedChat(
        @NotNull Player sender,
        @NotNull String message,
        @NotNull Consumer<ChatMessageConversion> delivery
    ) {
        UUID senderId = sender.getUniqueId();
        CompletableFuture<Void> next = chatDeliveryTails.compute(senderId, (ignored, previous) -> {
            CompletableFuture<Void> preceding = previous == null
                ? CompletableFuture.completedFuture(null)
                : previous.exceptionally(throwable -> null);
            return preceding.thenCompose(unused -> convertAndDeliver(message, delivery));
        });
        next.whenComplete((unused, throwable) -> chatDeliveryTails.remove(senderId, next));
    }

    private @NotNull CompletableFuture<Void> convertAndDeliver(
        @NotNull String message,
        @NotNull Consumer<ChatMessageConversion> delivery
    ) {
        try {
            return chatMessageConverter.convert(message)
                .exceptionally(ignored -> new ChatMessageConversion(message, message))
                .thenCompose(conversion -> runOnMainThread(
                    () -> delivery.accept(normalizeConversion(conversion))
                ));
        } catch (RuntimeException ignored) {
            return runOnMainThread(() -> delivery.accept(new ChatMessageConversion(message, message)));
        }
    }

    private @NotNull CompletableFuture<Void> runOnMainThread(@NotNull Runnable action) {
        AstralRecord plugin = AstralRecord.getInstance();
        if (plugin == null) {
            action.run();
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> delivered = new CompletableFuture<>();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                action.run();
                delivered.complete(null);
            } catch (RuntimeException exception) {
                delivered.completeExceptionally(exception);
            }
        });
        return delivered;
    }

    private @NotNull ChatMessageConversion normalizeConversion(@NotNull ChatMessageConversion conversion) {
        return new ChatMessageConversion(
            ChatMessageSanitizer.normalize(conversion.original()),
            ChatMessageSanitizer.normalize(conversion.converted())
        );
    }

    private @NotNull Component chatBodyComponent(@NotNull ChatMessageConversion conversion) {
        Component original = Component.text(conversion.original(), NamedTextColor.WHITE)
            .decoration(TextDecoration.ITALIC, false);
        if (!conversion.hasConvertedText()) {
            return original;
        }
        Component bracket = Component.text("[", NamedTextColor.GRAY)
            .decoration(TextDecoration.ITALIC, false);
        Component converted = Component.text(conversion.converted(), NamedTextColor.GOLD, TextDecoration.ITALIC);
        return original.append(bracket).append(converted).append(
            Component.text("]", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
        );
    }

    private @NotNull Component systemPrefix() {
        return PlayerMsgResource.getComponent(PlayerMsgId.P_5940.getId()).append(Component.space());
    }

    private @NotNull Component replaceAccountDisplay(
        @NotNull Component message,
        @NotNull AstPlayer astPlayer,
        @NotNull String matchText
    ) {
        Component display = AccountDisplayNameFormatter.playerLabel(astPlayer)
            .clickEvent(ClickEvent.runCommand("/player info " + astPlayer.getBukkit().getName()))
            .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(
                Component.text("クリックでプレイヤー情報を開く")
            ));
        return message.replaceText(builder -> builder
            .match(Pattern.compile(Pattern.quote(matchText) + "(?!#\\d+)"))
            .replacement(display));
    }

    private @NotNull Component replaceAccountDisplay(
        @NotNull Component message,
        @NotNull AstPlayer astPlayer
    ) {
        return replaceAccountDisplay(
            message,
            astPlayer,
            AccountDisplayNameFormatter.toPlain(astPlayer.getAccount())
        );
    }

    private @NotNull Component playerLabel(@NotNull Player player, @Nullable AstPlayer astPlayer) {
        return astPlayer == null ? Component.text(player.getName(), NamedTextColor.WHITE)
            : AccountDisplayNameFormatter.playerLabel(astPlayer);
    }
}
