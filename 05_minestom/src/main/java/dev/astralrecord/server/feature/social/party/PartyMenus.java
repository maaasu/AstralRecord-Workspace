package dev.astralrecord.server.feature.social.party;

import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.social.party.PartyRoster.View;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.DialogMenus;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.dialog.DialogAfterAction;
import net.minestom.server.dialog.DialogInput;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** Java 版と統合版に共通のパーティー画面。画面を開いた時点の対象 ID をクリック時に照合する。 */
final class PartyMenus {
    private static final List<Integer> MEMBER_SLOTS = List.of(31, 30, 32, 29, 33);
    private static final int PAGE_SIZE = 45;
    private static final int INPUT_WIDTH = 300;
    private static final int CHAT_INPUT_TIMEOUT_SECONDS = 60;
    private static final TextColor GOLD_TITLE = TextColor.color(0xFFE9A0);
    private static final TextColor MUTED = TextColor.color(0xC8BEAA);

    private final PartyFeature feature;
    private final PartyRoster roster;
    private final Map<UUID, PendingChatInput> pendingChatInputs = new ConcurrentHashMap<>();

    PartyMenus(PartyFeature feature, PartyRoster roster) {
        this.feature = feature;
        this.roster = roster;
    }

    void open(Player player, Runnable back) {
        open(player, back, true);
    }

    private static boolean hasOpenPage(Player player) {
        return BedrockInventoryBridge.page(player.getOpenInventory()) != null;
    }

    private void open(Player player, Runnable back, boolean initial) {
        clearPendingChatInput(player.getUuid());
        boolean fresh = !hasOpenPage(player);
        UUID actor = player.getUuid();
        View party = roster.party(actor);
        ActionMenu menu = menu(player, InventoryType.CHEST_6_ROW, "party_title");
        fill(menu, true, 0);
        if (party == null) {
            showInvitations(player, menu, back);
        } else {
            showMembers(player, menu, party, back);
        }
        menu.button(45, item(Material.WRITABLE_BOOK, text(player, "party_board")), () -> {
            GuiSound.SELECT.play(player);
            openBoard(player, 0, () -> reopen(player, back), false);
        });
        if (back == null) {
            var close = item(Material.BARRIER, label(player, "gui_close", NamedTextColor.RED),
                    text(player, "gui_close_help"));
            menu.button(49, InventoryMenusPaperArt.icon("close", close), () -> {
                GuiSound.CLOSE.play(player);
                player.closeInventory();
            });
        } else {
            back(player, menu, 49, Material.PLAYER_HEAD, "gui_main_menu", () -> {
                GuiSound.SELECT.play(player);
                back.run();
            });
        }
        if (BedrockInventoryBridge.open(player, menu) != null && initial && fresh) GuiSound.OPEN.play(player);
    }

    private void reopen(Player player, Runnable back) {
        if (feature.requireReady(player)) open(player, back, false);
    }

    private void showInvitations(Player player, ActionMenu menu, Runnable back) {
        UUID actor = player.getUuid();
        menu.setItemStack(4, item(Material.WRITABLE_BOOK, label(player, "party_no_party", NamedTextColor.YELLOW),
                text(player, "party_no_party_help")));
        menu.button(22, item(Material.EMERALD, label(player, "party_create", NamedTextColor.GREEN),
                        text(player, "party_create_help", PartyRoster.MAX_MEMBERS)),
                () -> act(player, () -> roster.create(actor), () -> reopen(player, back)));
        List<Player> leaders = feature.inviteLeaders(player);
        for (int index = 0; index < Math.min(MEMBER_SLOTS.size(), leaders.size()); index++) {
            Player leader = leaders.get(index);
            menu.button(29 + index,
                    head(leader.getUuid(), label(player, "party_invite_from", NamedTextColor.AQUA, leader.getUuid()),
                            text(player, "party_accept_invite")),
                    () -> act(player, () -> feature.canUse(leader) ? roster.accept(actor, leader.getUuid())
                                    : PartyRoster.Result.of("P_5905", leader.getUsername()),
                            () -> reopen(player, back)));
        }
    }

    private void showMembers(Player player, ActionMenu menu, View party, Runnable back) {
        UUID actor = player.getUuid();
        boolean leader = party.isLeader(actor);
        menu.setItemStack(4, item(Material.NETHER_STAR, label(player, "party_party_summary", NamedTextColor.GOLD,
                party.members().size(), PartyRoster.MAX_MEMBERS), text(player, "party_leader_info", party.leader())));
        menu.setItemStack(13, head(party.leader(),
                Component.text(feature.name(party.leader()) + " ★", NamedTextColor.GOLD, TextDecoration.BOLD),
                text(player, "party_leader_role")));
        List<UUID> otherMembers = party.members().stream().filter(member -> !party.isLeader(member)).toList();
        for (int index = 0; index < MEMBER_SLOTS.size(); index++) {
            int slot = MEMBER_SLOTS.get(index);
            if (index >= otherMembers.size()) {
                menu.setItemStack(slot, item(Material.LIGHT_GRAY_STAINED_GLASS_PANE,
                        text(player, "party_empty_seat").color(NamedTextColor.DARK_GRAY),
                        text(player, "party_empty_seat_help")));
                continue;
            }
            UUID member = otherMembers.get(index);
            Component memberName = Component.text(feature.name(member), NamedTextColor.WHITE, TextDecoration.BOLD);
            ItemStack head = leader
                    ? head(member, memberName, text(player, "party_member_help"))
                    : head(member, memberName);
            if (leader) menu.button(slot, head, () -> {
                GuiSound.SELECT.play(player);
                openMemberActions(player, party, member, back);
            });
            else menu.setItemStack(slot, head);
        }
        if (leader && party.members().size() < PartyRoster.MAX_MEMBERS) {
            menu.button(15, item(Material.WRITABLE_BOOK, label(player, "party_invite", NamedTextColor.GREEN),
                            text(player, "party_invite_help")),
                    () -> {
                        GuiSound.SELECT.play(player);
                        openInvitePicker(player, party, 0, back);
                    });
        }
        if (leader) {
            boolean published = party.published();
            menu.button(47, item(published ? Material.WRITABLE_BOOK : Material.LECTERN,
                            label(player, published ? "party_recruitment_edit" : "party_publish",
                                    published ? NamedTextColor.YELLOW : NamedTextColor.GREEN),
                            text(player, published ? "party_recruitment_edit_help" : "party_recruitment_open_help")),
                    () -> {
                        if (checkParty(player, party)) {
                            GuiSound.SELECT.play(player);
                            openSettings(player, back);
                        }
                    });
        }
        menu.button(51, item(leader ? Material.TNT : Material.OAK_DOOR,
                        label(player, leader ? "party_disband" : "party_leave",
                                leader ? NamedTextColor.RED : NamedTextColor.YELLOW),
                        text(player, leader ? "party_disband_help" : "party_leave_help")),
                () -> actOnParty(player, party, () -> leader ? roster.disband(actor) : roster.leave(actor),
                        () -> reopen(player, back)));
    }

    private void openMemberActions(Player player, View party, UUID member, Runnable back) {
        if (!checkParty(player, party)) return;
        View current = roster.party(player.getUuid());
        if (current == null || !current.isLeader(player.getUuid()) || !current.members().contains(member)) return;
        ActionMenu menu = menu(player, InventoryType.CHEST_3_ROW, "party_member_actions");
        fill(menu, true, 0);
        menu.setItemStack(4, head(member, Component.text(feature.name(member))));
        Runnable reopen = () -> reopen(player, back);
        menu.button(11, item(Material.GOLDEN_HELMET, text(player, "party_promote")),
                () -> memberAction(player, party, member, () -> roster.promote(player.getUuid(), member), reopen));
        menu.button(15, InventoryMenusPaperArt.icon("cancel", item(Material.RED_CONCRETE, text(player, "party_kick"))),
                () -> memberAction(player, party, member, () -> roster.kick(player.getUuid(), member), reopen));
        back(player, menu, 22, Material.IRON_CHAIN, "party_title", () -> {
            GuiSound.SELECT.play(player);
            reopen.run();
        });
        BedrockInventoryBridge.open(player, menu);
    }

    private void memberAction(Player player, View party, UUID member, Supplier<PartyRoster.Result> action, Runnable back) {
        Player target = feature.online(member);
        if (target == null || !feature.canUse(target)) {
            GuiSound.DENY.play(player);
            feature.send(player, "P_5905", member);
        } else actOnParty(player, party, action, back);
    }

    private void openInvitePicker(Player player, View party, int page, Runnable back) {
        if (!checkParty(player, party)) return;
        var candidates = feature.inviteCandidates(player).stream()
                .filter(candidate -> roster.party(candidate.getUuid()) == null
                        && !roster.invitations(candidate.getUuid()).contains(player.getUuid()))
                .toList();
        ActionMenu menu = menu(player, InventoryType.CHEST_6_ROW, "party_invite");
        page(player, menu, page, candidates.size(), next -> openInvitePicker(player, party, next, back),
                () -> {
                    GuiSound.SELECT.play(player);
                    reopen(player, back);
                }, "party_no_candidates", (index, slot) -> {
                    Player target = candidates.get(index);
                    menu.button(slot, head(target.getUuid(), Component.text(target.getUsername())),
                            () -> memberAction(player, party, target.getUuid(),
                                    () -> roster.invite(player.getUuid(), target.getUuid()), () -> reopen(player, back)));
                });
        BedrockInventoryBridge.open(player, menu);
    }

    void openBoard(Player player, int page, Runnable back) {
        openBoard(player, page, back, true);
    }

    private void openBoard(Player player, int page, Runnable back, boolean initial) {
        if (!feature.requireReady(player)) return;
        clearPendingChatInput(player.getUuid());
        boolean fresh = !hasOpenPage(player);
        List<View> parties = roster.recruitmentBoard().stream().filter(party -> leaderAvailable(party.leader())).toList();
        ActionMenu menu = menu(player, InventoryType.CHEST_6_ROW, "party_board");
        page(player, menu, page, parties.size(), next -> openBoard(player, next, back, false), () -> {
            GuiSound.SELECT.play(player);
            back.run();
        }, "party_board_empty",
                (index, slot) -> {
                    View target = parties.get(index);
                    menu.button(slot, boardEntry(player, target), () -> joinFromBoard(player, target, page, back));
                });
        if (BedrockInventoryBridge.open(player, menu) != null && initial && fresh) GuiSound.OPEN.play(player);
    }

    private ItemStack boardEntry(Player player, View target) {
        boolean approval = target.approvalRequired();
        var lore = new ArrayList<Component>();
        lore.add(text(player, approval ? "party_board_approval_required" : "party_board_approval_open")
                .color(approval ? NamedTextColor.YELLOW : NamedTextColor.GREEN));
        lore.add(text(player, "party_member_count", target.members().size(), PartyRoster.MAX_MEMBERS)
                .color(NamedTextColor.WHITE));
        for (UUID member : target.members()) lore.add(feature.boardMember(player, member));
        lore.add(Component.empty());
        lore.add(label(player, "party_recruitment_message", NamedTextColor.AQUA));
        lore.add(Component.text(target.recruitmentMessage(), NamedTextColor.WHITE));
        lore.add(Component.empty());
        lore.add(text(player, approval ? "party_request_to_join" : "party_join_board").color(NamedTextColor.GREEN));
        return head(target.leader(), label(player, "party_name", NamedTextColor.GOLD, target.leader()),
                lore.toArray(Component[]::new));
    }

    private void joinFromBoard(Player player, View target, int page, Runnable back) {
        if (!feature.requireReady(player)) return;
        View current = roster.recruitment(target.id());
        var result = current != null && current.leader().equals(target.leader()) && leaderAvailable(current.leader())
                ? roster.request(player.getUuid(), target.id(), target.leader())
                : PartyRoster.Result.of("P_5977");
        feature.result(player, result);
        (isActionSuccess(result.key()) ? GuiSound.SUCCESS : GuiSound.DENY).play(player);
        if (result.key().equals("P_5982")) back.run();
        else openBoard(player, page, back, false);
    }

    void openSettings(Player player, Runnable back) {
        if (!feature.requireReady(player)) return;
        clearPendingChatInput(player.getUuid());
        UUID actor = player.getUuid();
        View party = roster.party(actor);
        if (party == null || !party.isLeader(actor)) {
            GuiSound.DENY.play(player);
            feature.send(player, party == null ? "P_5902" : "P_5920");
            return;
        }
        ActionMenu menu = menu(player, InventoryType.CHEST_3_ROW, "party_recruitment");
        fill(menu, false, 0);
        Component currentMessage = party.recruitmentMessage().isBlank() ? text(player, "party_recruitment_no_message")
                : Component.text(party.recruitmentMessage());
        boolean configured = !party.recruitmentMessage().isBlank();
        menu.button(11, item(Material.PAPER, label(player, "party_edit_message", NamedTextColor.YELLOW),
                        currentMessage.color(configured ? NamedTextColor.WHITE : NamedTextColor.RED),
                        text(player, configured ? "party_edit_message_help" : "party_edit_message_required")),
                () -> openInput(player, party, back));
        Runnable reopen = () -> openSettings(player, back);
        boolean approval = party.approvalRequired();
        menu.button(13, item(approval ? Material.WRITABLE_BOOK : Material.LIME_DYE,
                        label(player, approval ? "party_approval_required" : "party_open_recruitment",
                                approval ? NamedTextColor.YELLOW : NamedTextColor.GREEN),
                        text(player, "party_recruitment_approval_help")),
                () -> applyRecruitmentSetting(player, party, () -> roster.setRecruitmentApproval(actor, !approval), reopen));
        Material publicationIcon = party.published() ? Material.REDSTONE_BLOCK
                : configured ? Material.EMERALD_BLOCK : Material.BARRIER;
        menu.button(15, item(publicationIcon,
                        label(player, party.published() ? "party_unpublish" : "party_publish",
                                configured && !party.published() ? NamedTextColor.GREEN : NamedTextColor.RED),
                        text(player, party.published() ? "party_unpublish_help"
                                : configured ? "party_publish_help" : "party_publish_required")),
                () -> applyRecruitmentSetting(player, party, () -> roster.setRecruitmentPublished(actor, !party.published()), reopen));
        back(player, menu, 21, Material.IRON_CHAIN, "party_title", () -> {
            GuiSound.SELECT.play(player);
            reopen(player, back);
        });
        BedrockInventoryBridge.open(player, menu);
    }

    private void applyRecruitmentSetting(Player player, View party, Supplier<PartyRoster.Result> action, Runnable reopen) {
        if (!feature.requireReady(player)) return;
        var result = roster.updateFromMenu(player.getUuid(), party.id(), action);
        feature.result(player, result);
        boolean saved = switch (result.key()) {
            case "P_5973", "P_5974", "P_5975", "P_5976" -> true;
            default -> false;
        };
        (saved ? GuiSound.SUCCESS : GuiSound.DENY).play(player);
        reopen.run();
    }

    private void actOnParty(Player player, View party, Supplier<PartyRoster.Result> action, Runnable reopen) {
        act(player, () -> roster.updateFromMenu(player.getUuid(), party.id(), action), reopen);
    }

    private void openInput(Player player, View party, Runnable back) {
        if (!checkParty(player, party)) return;
        UUID actor = player.getUuid();
        View current = roster.party(actor);
        if (current == null || !current.id().equals(party.id()) || !current.isLeader(actor)) {
            GuiSound.DENY.play(player);
            feature.send(player, current == null ? "P_5902"
                    : current.id().equals(party.id()) ? "P_5920" : "party_changed");
            return;
        }
        GuiSound.SELECT.play(player);
        if (DialogMenus.canUse(player)) {
            openInputDialog(player, current, current.recruitmentMessage(), null, back);
            return;
        }
        beginChatInput(player, current, back);
    }

    private void openInputDialog(Player player, View party, String draftText, Component error, Runnable back) {
        if (!DialogMenus.canUse(player)) return;
        UUID actor = player.getUuid();
        UUID partyId = party.id();
        int dialogMaxLength = PartyRoster.MAX_RECRUITMENT_LENGTH * 2;
        String initial = clampUtf16(draftText == null ? "" : draftText, dialogMaxLength);
        Component title = text(player, "party_recruitment_input_title")
                .color(GOLD_TITLE).decorate(TextDecoration.BOLD);

        var builder = DialogMenus.builder(title)
                .category("party_recruitment")
                .afterAction(DialogAfterAction.NONE)
                .onRefresh(() -> {
                    if (!feature.canUse(player)) {
                        DialogMenus.close(player);
                        return;
                    }
                    View current = roster.party(actor);
                    if (current == null || !current.id().equals(partyId) || !current.isLeader(actor)) {
                        DialogMenus.close(player);
                        return;
                    }
                    openInputDialog(player, current, initial, error, back);
                })
                .bodyText(text(player, "party_recruitment_input_help", PartyRoster.MAX_RECRUITMENT_LENGTH)
                        .color(MUTED));

        if (error != null) {
            builder.bodyText(error);
        }

        builder.input(new DialogInput.Text(
                "message",
                INPUT_WIDTH,
                text(player, "party_recruitment_message").color(NamedTextColor.WHITE),
                true,
                initial,
                dialogMaxLength,
                null));

        Component saveLabel = DialogMenus.iconLabel(player, "party",
                label(player, "party_recruitment_save", NamedTextColor.GREEN));
        builder.submitButton(saveLabel,
                text(player, "party_recruitment_save_help").color(NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH,
                payload -> {
                    if (!feature.requireReady(player)) {
                        DialogMenus.close(player);
                        return;
                    }
                    String raw = DialogMenus.readString(payload, "message", "");
                    var result = roster.updateFromMenu(actor, partyId,
                            () -> roster.setRecruitmentMessage(actor, raw));
                    feature.result(player, result);
                    boolean saved = PartyRoster.RECRUITMENT_MESSAGE_UPDATED.equals(result.key());
                    (saved ? GuiSound.SUCCESS : GuiSound.DENY).play(player);
                    if (saved) {
                        openSettings(player, back);
                        return;
                    }
                    View current = roster.party(actor);
                    if (current == null || !current.id().equals(partyId) || !current.isLeader(actor)) {
                        DialogMenus.close(player);
                        return;
                    }
                    Component reason = feature.text(player, result.key(), result.args()).color(NamedTextColor.RED);
                    openInputDialog(player, current, raw, reason, back);
                });

        Component backLabel = DialogMenus.iconLabel(player, "back",
                text(player, "gui_back_to", text(player, "party_recruitment")).color(NamedTextColor.WHITE));
        builder.exitAction(backLabel,
                text(player, "gui_back_help").color(NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH,
                () -> {
                    if (!feature.requireReady(player)) {
                        GuiSound.DENY.play(player);
                        DialogMenus.close(player);
                        return;
                    }
                    View current = roster.party(actor);
                    if (current == null || !current.id().equals(partyId) || !current.isLeader(actor)) {
                        GuiSound.DENY.play(player);
                        feature.send(player, current == null ? "P_5902"
                                : current.id().equals(partyId) ? "P_5920" : "party_changed");
                        DialogMenus.close(player);
                        return;
                    }
                    GuiSound.SELECT.play(player);
                    openSettings(player, back);
                });

        builder.showMultiAction(player, 1);
    }

    private void beginChatInput(Player player, View party, Runnable back) {
        UUID actor = player.getUuid();
        var pending = new PendingChatInput(party.id(), back);
        PendingChatInput previous = pendingChatInputs.put(actor, pending);
        if (previous != null) previous.cancel();
        player.closeInventory();
        Task timeout = MinecraftServer.getSchedulerManager()
                .buildTask(() -> {
                    boolean expired;
                    synchronized (pending) {
                        expired = pending.isActive() && pendingChatInputs.remove(actor, pending);
                        if (expired) pending.cancelLocked();
                    }
                    if (!expired) return;
                    Player online = feature.online(actor);
                    if (online != null && feature.canUse(online)) {
                        View current = roster.party(actor);
                        if (current != null && current.id().equals(pending.partyId) && current.isLeader(actor)) {
                            GuiSound.CANCEL.play(online);
                            feature.send(online, "party_recruitment_chat_timeout");
                        }
                    }
                })
                .delay(TaskSchedule.seconds(CHAT_INPUT_TIMEOUT_SECONDS))
                .schedule();
        pending.attach(timeout);
        feature.send(player, "party_recruitment_chat_prompt",
                PartyRoster.MAX_RECRUITMENT_LENGTH, CHAT_INPUT_TIMEOUT_SECONDS);
    }

    boolean consumeChatInput(Player player, String rawMessage) {
        UUID actor = player.getUuid();
        PendingChatInput pending = pendingChatInputs.get(actor);
        if (pending == null) return false;

        Runnable postAction;
        synchronized (pending) {
            if (!pending.isActive() || pendingChatInputs.get(actor) != pending) return false;
            if (!feature.canUse(player)) {
                pending.cancelLocked();
                pendingChatInputs.remove(actor, pending);
                postAction = () -> {
                    GuiSound.DENY.play(player);
                    feature.send(player, "request_pending");
                };
            } else {
                View current = roster.party(actor);
                if (current == null || !current.id().equals(pending.partyId) || !current.isLeader(actor)) {
                    pending.cancelLocked();
                    pendingChatInputs.remove(actor, pending);
                    return false;
                }
                String input = rawMessage == null ? "" : rawMessage;
                String trimmed = input.replaceAll("\\p{Cc}", "").strip();
                if ("cancel".equalsIgnoreCase(trimmed) || "キャンセル".equals(trimmed)) {
                    pending.cancelLocked();
                    pendingChatInputs.remove(actor, pending);
                    postAction = () -> {
                        GuiSound.CANCEL.play(player);
                        feature.send(player, "party_recruitment_chat_cancelled");
                        openSettings(player, pending.back);
                    };
                } else {
                    var result = roster.updateFromMenu(actor, pending.partyId,
                            () -> roster.setRecruitmentMessage(actor, input));
                    boolean saved = PartyRoster.RECRUITMENT_MESSAGE_UPDATED.equals(result.key());
                    boolean retryable = "P_5971".equals(result.key()) || "P_5972".equals(result.key());
                    if (!retryable) {
                        pending.cancelLocked();
                        pendingChatInputs.remove(actor, pending);
                    }
                    postAction = () -> {
                        feature.result(player, result);
                        (saved ? GuiSound.SUCCESS : GuiSound.DENY).play(player);
                        if (saved) openSettings(player, pending.back);
                        else if (retryable) feature.send(player, "party_recruitment_chat_retry");
                    };
                }
            }
        }
        postAction.run();
        return true;
    }

    void clearPendingChatInput(UUID playerId) {
        PendingChatInput pending = pendingChatInputs.remove(playerId);
        if (pending != null) pending.cancel();
    }

    private static String clampUtf16(String text, int maxUtf16Length) {
        if (text.length() <= maxUtf16Length) return text;
        int end = maxUtf16Length;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    private boolean leaderAvailable(UUID leader) {
        Player player = feature.online(leader);
        return player != null && feature.canUse(player);
    }

    private boolean checkParty(Player player, View expected) {
        if (!feature.requireReady(player)) return false;
        View current = roster.party(player.getUuid());
        if (current != null && current.id().equals(expected.id())) return true;
        GuiSound.DENY.play(player);
        feature.send(player, "party_changed");
        return false;
    }

    private void act(Player player, Supplier<PartyRoster.Result> operation, Runnable next) {
        if (!feature.requireReady(player)) return;
        var result = operation.get();
        feature.result(player, result);
        (isActionSuccess(result.key()) ? GuiSound.SUCCESS : GuiSound.DENY).play(player);
        next.run();
    }

    private static boolean isActionSuccess(String key) {
        return switch (key) {
            case "P_5900", "P_5907", "P_5912", "P_5914", "P_5916", "P_5918", "P_5921", "P_5923", "P_5978", "P_5982" -> true;
            default -> false;
        };
    }

    private void page(Player player, ActionMenu menu, int requestedPage, int count, IntConsumer change, Runnable back,
                      String emptyKey, PageEntry entry) {
        int page = Math.max(0, Math.min(requestedPage, Math.max(0, count - 1) / PAGE_SIZE));
        int start = page * PAGE_SIZE;
        for (int index = start; index < Math.min(count, start + PAGE_SIZE); index++) entry.add(index, index - start);
        if (count == 0) menu.setItemStack(22, item(Material.WRITABLE_BOOK, text(player, emptyKey)));
        fill(menu, false, PAGE_SIZE);
        int total = Math.max(0, count - 1) / PAGE_SIZE + 1;
        pageButton(player, menu, 45, "previous", page > 0, page, total, () -> {
            GuiSound.PAGE.play(player);
            change.accept(page - 1);
        });
        pageButton(player, menu, 53, "next", page + 1 < total, page + 2, total, () -> {
            GuiSound.PAGE.play(player);
            change.accept(page + 1);
        });
        back(player, menu, 49, Material.IRON_CHAIN, "party_title", back);
    }

    private void pageButton(Player player, ActionMenu menu, int slot, String role, boolean enabled, int targetPage,
                            int total, Runnable click) {
        ItemStack icon = enabled
                ? item(Material.PLAYER_HEAD, label(player, "party_page_" + role, NamedTextColor.WHITE),
                        Component.text(targetPage + " / " + total))
                : item(Material.PLAYER_HEAD, text(player, "gui_page_disabled"), text(player, "gui_page_disabled_help"));
        icon = InventoryMenusPaperArt.navigation(enabled ? role : "disabled", icon);
        if (enabled) menu.button(slot, icon, click);
        else menu.button(slot, icon, () -> GuiSound.DENY.play(player));
    }

    private void back(Player player, ActionMenu menu, int slot, Material material, String destination, Runnable back) {
        ItemStack icon = item(material, text(player, "gui_back_to", text(player, destination)),
                text(player, "gui_back_help"));
        menu.button(slot, InventoryMenusPaperArt.navigation("back", icon), back);
    }

    private ActionMenu menu(Player player, InventoryType type, String title) {
        Component label = text(player, title).colorIfAbsent(NamedTextColor.AQUA);
        return new ActionMenu(type, label);
    }

    private static void fill(ActionMenu menu, boolean frame, int start) {
        var border = InventoryMenusPaperArt.icon("frame", item(Material.BLACK_STAINED_GLASS_PANE, Component.space()));
        var panel = InventoryMenusPaperArt.icon("panel", item(Material.GRAY_STAINED_GLASS_PANE, Component.space()));
        for (int slot = start; slot < menu.getSize(); slot++) {
            boolean edge = slot < 9 || slot >= menu.getSize() - 9 || slot % 9 == 0 || slot % 9 == 8;
            menu.setItemStack(slot, frame && edge ? border : panel);
        }
    }

    private Component text(Player player, String key, Object... args) {
        return feature.text(player, key, args);
    }

    private Component label(Player player, String key, NamedTextColor color, Object... args) {
        return text(player, key, args).color(color).decorate(TextDecoration.BOLD);
    }

    private static ItemStack item(Material material, Component name, Component... lore) {
        return ActionMenu.control(ItemStack.of(material)
                .withCustomName(name.decoration(TextDecoration.ITALIC, false))
                .withLore(List.of(lore).stream()
                        .map(line -> line.decoration(TextDecoration.ITALIC, false).colorIfAbsent(NamedTextColor.GRAY))
                        .toList()));
    }

    private ItemStack head(UUID id, Component name, Component... lore) {
        ItemStack item = item(Material.PLAYER_HEAD, name, lore);
        Player player = feature.online(id);
        if (player == null) return item;
        var skin = player.getSkin();
        ResolvableProfile profile = skin != null && skin.textures() != null && !skin.textures().isBlank()
                ? new ResolvableProfile(skin)
                : new ResolvableProfile(new ResolvableProfile.Partial(player.getUsername(), id, List.of()));
        return item.with(DataComponents.PROFILE, profile);
    }

    @FunctionalInterface
    private interface PageEntry {
        void add(int index, int slot);
    }

    private static final class PendingChatInput {
        private final UUID partyId;
        private final Runnable back;
        private Task timeout;
        private boolean cancelled;

        private PendingChatInput(UUID partyId, Runnable back) {
            this.partyId = partyId;
            this.back = back;
        }

        private boolean isActive() {
            return !cancelled;
        }

        private synchronized void attach(Task task) {
            if (cancelled) {
                task.cancel();
                return;
            }
            this.timeout = task;
        }

        private synchronized void cancel() {
            cancelLocked();
        }

        private void cancelLocked() {
            cancelled = true;
            if (timeout != null) {
                timeout.cancel();
                timeout = null;
            }
        }
    }
}
