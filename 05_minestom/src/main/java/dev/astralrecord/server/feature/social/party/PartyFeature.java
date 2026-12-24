package dev.astralrecord.server.feature.social.party;

import dev.astralrecord.server.infrastructure.api.ApiConnectionStatus;
import static net.minestom.server.command.builder.arguments.ArgumentType.Literal;
import static net.minestom.server.command.builder.arguments.ArgumentType.StringArray;
import static net.minestom.server.command.builder.arguments.ArgumentType.Word;

import dev.astralrecord.server.feature.social.party.PartyRoster.Notice;
import dev.astralrecord.server.feature.social.party.PartyRoster.PartyName;
import dev.astralrecord.server.feature.social.party.PartyRoster.Result;
import dev.astralrecord.server.feature.social.party.PartyRoster.View;
import dev.astralrecord.server.infrastructure.api.AstralApi;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerChatEvent;

/** パーティーのコマンド、画面、接続中の通知を扱う。 */
public final class PartyFeature {
    private final Predicate<Player> administrator;
    private final MessageCatalog messages;
    private final Function<Player, String> language;
    private final Predicate<Player> ready;
    private final Function<Player, MemberDetails> memberDetails;
    private final PublicChatRelay publicChatRelay;
    private final Supplier<? extends Collection<Player>> publicAudience;

    /** 外部送信を実装しない隔離用の境界。呼び出し先は自身の接続・送信先を検証する。 */
    @FunctionalInterface
    interface PublicChatRelay {
        PublicChatRelay DISABLED = (sender, body) -> false;

        /** false は未送信が確実な場合だけ。キュー受理後や送信成否不明なら true にする。 */
        boolean takesDelivery(Player sender, String body);
    }
    public interface ChatObserver {
        void onGlobalChat(Player sender, String body);
        void onPartyChat(Player sender, UUID partyId, List<Player> recipients, String body);
    }

    private volatile Function<Player, ChatProfile> chatProfiles = player -> null;
    private volatile ChatObserver chatObserver;
    private final PartyRoster roster = new PartyRoster();
    private final PartyMenus menus = new PartyMenus(this, roster);
    private final Map<UUID, Player> listRequests = new ConcurrentHashMap<>();

    public PartyFeature(AstralApi api, Function<Player, String> language, Predicate<Player> ready,
                        Predicate<Player> administrator) throws IOException {
        this(api, language, ready, administrator, player -> null);
    }

    public PartyFeature(AstralApi api, Function<Player, String> language, Predicate<Player> ready,
                        Predicate<Player> administrator,
                        Function<Player, MemberDetails> memberDetails) throws IOException {
        this(api, language, ready, administrator, memberDetails, PublicChatRelay.DISABLED, List::of);
    }

    PartyFeature(AstralApi api, Function<Player, String> language, Predicate<Player> ready,
                 Predicate<Player> administrator,
                 Function<Player, MemberDetails> memberDetails, PublicChatRelay publicChatRelay,
                 Supplier<? extends Collection<Player>> publicAudience) throws IOException {
        this.administrator = administrator;
        this.publicChatRelay = Objects.requireNonNull(publicChatRelay);
        this.publicAudience = Objects.requireNonNull(publicAudience);
        this.messages = api.messages().withPackagedJapaneseFallback();
        this.language = language;
        this.ready = ready;
        this.memberDetails = memberDetails;
    }

    public void challengePartyGuard(Predicate<UUID> guard) {
        roster.challengePartyGuard(guard);
    }

    public record ChatProfile(String name, int slot, Component job, int level, boolean maximum, boolean afk,
                              boolean accountOnly) {}

    public void chatProfiles(Function<Player, ChatProfile> profiles) {
        chatProfiles = Objects.requireNonNull(profiles);
    }

    public void chatObserver(ChatObserver observer) {
        this.chatObserver = observer;
    }

    MemberDetails detailsOf(UUID member) {
        Player player = online(member);
        return player == null ? null : memberDetails.apply(player);
    }

    Component chatLine(Player sender, Player recipient, String body) {
        return chatLine(sender, recipient, "P_5942", body);
    }

    private Component chatLine(Player sender, Player recipient, String prefix, String body) {
        ChatProfile profile = chatProfiles.apply(sender);
        var label = Component.text();
        if (profile == null) {
            label.append(Component.text(sender.getUsername(), NamedTextColor.WHITE));
        } else {
            if (!profile.accountOnly()) {
                var level = Component.text("Lv.", NamedTextColor.GRAY).append(profile.maximum()
                        ? Component.text("max", NamedTextColor.RED, TextDecoration.BOLD)
                        : Component.text(Math.max(1, profile.level()), NamedTextColor.YELLOW));
                label.append(text(recipient, "P_5948", profile.job() == null
                        ? text(recipient, "P_7122") : profile.job(), level)).append(Component.space());
                if (profile.afk()) label.append(text(recipient, "P_7121")).append(Component.space());
            }
            label.append(Component.text(profile.name(), NamedTextColor.WHITE))
                    .append(Component.text("#" + profile.slot(), NamedTextColor.GRAY));
        }
        return text(recipient, prefix).append(Component.space()).append(label.build())
                .append(Component.text(": ", NamedTextColor.WHITE))
                .append(Component.text(body, NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
    }

    public record MemberDetails(Component className, int classLevel, int playerLevel) {}

    Component boardMember(Player viewer, UUID member) {
        Player player = online(member);
        MemberDetails details = player == null ? null : memberDetails.apply(player);
        return details == null
                ? text(viewer, "party_board_member_unavailable", member)
                : text(viewer, "party_board_member_details", member, details.className(), details.classLevel(),
                        details.playerLevel());
    }

    public Command command() {
        Command command = new Command("party", "pt");
        command.setCondition((sender, input) -> sender instanceof Player);
        command.setDefaultExecutor((sender, context) -> {
            if (!(sender instanceof Player player)) return;
            if (tokenCount(context, 1)) open(player);
            else send(player, "party_usage");
        });
        simple(command, "gui", this::open);
        simple(command, "create", player -> {
            menus.clearPendingChatInput(player.getUuid());
            result(player, roster.create(player.getUuid()));
        });
        simple(command, "accept", this::acceptOnlyInvite);
        simple(command, "leave", player -> {
            menus.clearPendingChatInput(player.getUuid());
            result(player, roster.leave(player.getUuid()));
        });
        simple(command, "disband", player -> {
            menus.clearPendingChatInput(player.getUuid());
            result(player, roster.disband(player.getUuid()));
        });
        simple(command, "list", this::showList);
        simple(command, "chat", player -> result(player, roster.toggleChat(player.getUuid())));
        simple(command, "board", player -> openBoard(player, () -> open(player)));
        simple(command, "recruit", player -> menus.openSettings(player, null));
        target(command, "invite", this::inviteCandidates,
                (player, target) -> roster.invite(player.getUuid(), target.getUuid()));
        target(command, "accept", this::inviteLeaders,
                (player, leader) -> {
                    menus.clearPendingChatInput(player.getUuid());
                    return roster.accept(player.getUuid(), leader.getUuid());
                });
        target(command, "decline", this::inviteLeaders,
                (player, leader) -> roster.decline(player.getUuid(), leader.getUuid()));
        target(command, "approve", player -> players(roster.requests(player.getUuid())),
                (player, requester) -> roster.approve(player.getUuid(), requester.getUuid()));
        target(command, "kick", this::otherMembers,
                (player, target) -> roster.kick(player.getUuid(), target.getUuid()));
        target(command, "promote", this::otherMembers,
                (player, target) -> {
                    menus.clearPendingChatInput(player.getUuid());
                    return roster.promote(player.getUuid(), target.getUuid());
                });

        var chat = StringArray("message");
        command.addSyntax((sender, context) -> {
            if (sender instanceof Player player && requireReady(player)) {
                publishChat(player, roster.party(player.getUuid()), String.join(" ", context.get(chat)));
            }
        }, Literal("chat"), chat);
        var recruitment = StringArray("message");
        command.addSyntax((sender, context) -> {
            if (sender instanceof Player player && requireReady(player)) {
                menus.clearPendingChatInput(player.getUuid());
                result(player, roster.setRecruitmentMessage(player.getUuid(), String.join(" ", context.get(recruitment))));
            }
        }, Literal("recruit"), Literal("message"), recruitment);
        return command;
    }

    private void simple(Command command, String name, Consumer<Player> action) {
        command.addSyntax((sender, context) -> {
            if (!(sender instanceof Player player)) return;
            if (!tokenCount(context, 2)) send(player, "party_usage");
            else if (requireReady(player)) action.accept(player);
        }, Literal(name));
    }

    private void target(Command command, String subcommand, Function<Player, List<Player>> candidates,
                        BiFunction<Player, Player, Result> action) {
        var target = Word("player");
        target.setSuggestionCallback((sender, context, suggestion) -> {
            if (!(sender instanceof Player player) || !canUse(player)) return;
            String input = suggestion.getInput();
            String prefix = input.substring(input.lastIndexOf(' ') + 1).replace("\0", "").toLowerCase(Locale.ROOT);
            if (input.endsWith("\0")) suggestion.setLength(0);
            candidates.apply(player).stream().map(Player::getUsername)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .forEach(name -> suggestion.addEntry(new SuggestionEntry(name)));
        });
        command.addSyntax((sender, context) -> {
            if (!(sender instanceof Player player)) return;
            if (!tokenCount(context, 3)) {
                send(player, "party_usage");
                return;
            }
            if (!requireReady(player)) return;
            String name = context.get(target);
            Player other = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);
            if (other == null || !canUse(other)) send(player, "P_5905", name);
            else result(player, action.apply(player, other));
        }, Literal(subcommand), target);
    }

    private static boolean tokenCount(CommandContext context, int count) {
        return context.getInput().strip().split("\\s+").length == count;
    }

    private void acceptOnlyInvite(Player player) {
        List<Player> inviters = inviteLeaders(player);
        if (inviters.size() != 1) {
            send(player, "party_usage");
            return;
        }
        menus.clearPendingChatInput(player.getUuid());
        result(player, roster.accept(player.getUuid(), inviters.getFirst().getUuid()));
    }

    public void open(Player player) {
        open(player, null);
    }

    public void open(Player player, Runnable back) {
        if (requireReady(player)) menus.open(player, back);
    }

    public void openBoard(Player player, Runnable back) {
        if (requireReady(player)) menus.openBoard(player, 0, back);
    }

    public void clearPendingChatInput(Player player) {
        menus.clearPendingChatInput(player.getUuid());
    }

    public void disconnect(Player player) {
        menus.clearPendingChatInput(player.getUuid());
        listRequests.remove(player.getUuid(), player);
        deliver(roster.disconnect(player.getUuid(), player.getUsername()));
    }

    public record Membership(UUID id, UUID leader, List<UUID> members) {}

    /** 挑戦受付が、現在のリーダーと構成メンバーを同じ状態から参照する。 */
    public Membership membership(UUID playerId) {
        View party = roster.party(playerId);
        return party == null ? null : new Membership(party.id(), party.leader(), party.members());
    }

    public List<UUID> members(UUID playerId) {
        View party = roster.party(playerId);
        return party == null ? List.of() : party.members();
    }

    /** パーティー有効時は公開配信を止め、それ以外は既存の配信先のまま全体表示を整える。 */
    public void chat(PlayerChatEvent event) {
        if (event.isCancelled()) return;
        Player player = event.getPlayer();
        if (menus.consumeChatInput(player, event.getRawMessage())) {
            event.setCancelled(true);
            return;
        }
        View party = roster.chatParty(player.getUuid());
        if (party == null) {
            String body = chatBody(event.getRawMessage());
            if (body.isBlank()) {
                event.setCancelled(true);
                return;
            }
            var observer = this.chatObserver;
            if (offerPublicChat(event, body)) {
                event.setCancelled(true);
                if (observer != null) observer.onGlobalChat(player, body);
            } else {
                event.setFormattedMessage(chatLine(player, player, "P_5941", body));
                if (observer != null) observer.onGlobalChat(player, body);
            }
            return;
        }
        event.setCancelled(true);
        if (canUse(player)) publishChat(player, party, event.getRawMessage());
    }

    private boolean offerPublicChat(PlayerChatEvent event, String body) {
        if (publicChatRelay == PublicChatRelay.DISABLED) return false;
        Player sender = event.getPlayer();
        if (!canUse(sender)) return false;
        var recipients = event.getRecipients();
        var audience = new HashSet<>(publicAudience.get());
        // Proxy に渡すとサーバー内より配信範囲が広がる。既に限定された宛先は一切渡さない。
        if (!audience.contains(sender) || recipients.size() != audience.size()
                || !audience.equals(new HashSet<>(recipients))) return false;
        return publicChatRelay.takesDelivery(sender, body);
    }

    private void publishChat(Player player, View party, String input) {
        if (party == null) {
            send(player, "P_5902");
            return;
        }
        String body = chatBody(input);
        if (body.isEmpty()) {
            send(player, "P_5946");
            return;
        }
        List<Player> recipients = players(party.members());
        for (Player recipient : recipients) {
            recipient.sendMessage(chatLine(player, recipient, body));
        }
        var observer = this.chatObserver;
        if (observer != null) observer.onPartyChat(player, party.id(), recipients, body);
    }

    private static String chatBody(String input) {
        return input.replaceAll("\\p{Cc}", " ").strip();
    }

    private void showList(Player player) {
        UUID id = player.getUuid();
        if (listRequests.putIfAbsent(id, player) != null) {
            send(player, "request_pending");
            return;
        }
        Thread.startVirtualThread(ApiConnectionStatus.forSender(player, () -> {
            boolean showAll = administrator.test(player);
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                if (!listRequests.remove(id, player) || !canUse(player)) return;
                if (showAll) listAll(player);
                else listOwn(player);
            });
        }));
    }

    private void listOwn(Player player) {
        View party = roster.party(player.getUuid());
        if (party == null) send(player, "P_5902");
        else messages.sendSystemBody(player, language.apply(player), listMembers(player, party));
    }

    private void listAll(Player player) {
        List<View> parties = roster.parties();
        send(player, "P_5928", parties.size());
        for (View party : parties) {
            String partyId = party.id().toString();
            Component copyableId = Component.text(partyId).clickEvent(ClickEvent.copyToClipboard(partyId));
            player.sendMessage(text(player, "P_5929", copyableId, party.members().size(),
                    PartyRoster.MAX_MEMBERS, party.leader()).hoverEvent(HoverEvent.showText(listMembers(player, party))));
        }
    }

    private Component listMembers(Player player, View party) {
        Component lines = text(player, "P_5909", party.members().size(), PartyRoster.MAX_MEMBERS);
        for (UUID member : party.members()) {
            Component mark = party.isLeader(member) ? text(player, "P_6708") : Component.empty();
            lines = lines.append(Component.newline()).append(text(player, "P_5910", member, mark));
        }
        return lines;
    }

    boolean canUse(Player player) {
        return player.isOnline() && ready.test(player);
    }

    boolean requireReady(Player player) {
        if (canUse(player)) return true;
        send(player, "request_pending");
        return false;
    }

    List<Player> inviteCandidates(Player player) {
        return MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                .filter(target -> !target.getUuid().equals(player.getUuid())).filter(this::canUse)
                .sorted(Comparator.comparing(Player::getUsername, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    List<Player> inviteLeaders(Player player) {
        return players(roster.invitations(player.getUuid()));
    }

    private List<Player> otherMembers(Player player) {
        return players(members(player.getUuid())).stream()
                .filter(member -> !member.getUuid().equals(player.getUuid())).toList();
    }

    List<Player> players(List<UUID> ids) {
        return ids.stream().map(this::online).filter(java.util.Objects::nonNull).filter(this::canUse).toList();
    }

    Player online(UUID id) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(id);
        return player != null && player.isOnline() ? player : null;
    }

    String name(UUID id) {
        Player player = online(id);
        return player == null ? id.toString() : player.getUsername();
    }

    void result(Player player, Result result) {
        send(player, result.key(), result.args());
        deliver(result.notices());
    }

    private void deliver(List<Notice> notices) {
        for (Notice notice : notices) {
            Player player = online(notice.recipient());
            if (player == null || !canUse(player)) continue;
            String lang = language.apply(player);
            Component body = messages.component(lang, notice.key(), values(player, notice.args()));
            if (notice.action() != null) {
                body = body.clickEvent(ClickEvent.runCommand("/party " + notice.action() + " " + name(notice.target())));
            }
            messages.sendSystemBody(player, lang, body);
        }
    }

    Component text(Player player, String key, Object... args) {
        return messages.component(language.apply(player), key, values(player, args));
    }

    void send(Player player, String key, Object... args) {
        messages.sendSystem(player, language.apply(player), key, values(player, args));
    }

    private Component[] values(Player player, Object... args) {
        return Arrays.stream(args).map(value -> switch (value) {
            case UUID id -> Component.text(name(id));
            case PartyName party -> text(player, "party_name", party.leader());
            case Component text -> text;
            default -> Component.text(String.valueOf(value));
        }).toArray(Component[]::new);
    }
}
