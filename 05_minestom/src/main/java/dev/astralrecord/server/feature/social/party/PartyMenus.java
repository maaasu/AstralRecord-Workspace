package dev.astralrecord.server.feature.social.party;

import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.social.party.PartyRoster.View;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.DialogMenus;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
import net.minestom.server.dialog.DialogAfterAction;
import net.minestom.server.dialog.DialogBody;
import net.minestom.server.dialog.DialogInput;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerAnvilInputEvent;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.tag.Tag;

/** Java 版と統合版に共通のパーティー画面。画面を開いた時点の対象 ID をクリック時に照合する。 */
final class PartyMenus {
    private static final List<Integer> MEMBER_SLOTS = List.of(31, 30, 32, 29, 33);
    private static final int PAGE_SIZE = 45;
    private static final Tag<RecruitmentInput> RECRUITMENT_INPUT = Tag.Transient("astralrecord.party.recruitment_input");

    private final PartyFeature feature;
    private final PartyRoster roster;

    PartyMenus(PartyFeature feature, PartyRoster roster) {
        this.feature = feature;
        this.roster = roster;
    }

    void open(Player player, Runnable back) {
        if (DialogMenus.canUse(player) && feature.useDialog(player)) {
            openDialog(player, back);
            return;
        }
        UUID actor = player.getUuid();
        View party = roster.party(actor);
        ActionMenu menu = menu(player, InventoryType.CHEST_6_ROW, "party_title");
        fill(menu, true, 0);
        if (party == null) {
            showInvitations(player, menu, back);
        } else {
            showMembers(player, menu, party, back);
        }
        menu.button(45, item(Material.WRITABLE_BOOK, text(player, "party_board")),
                () -> openBoard(player, 0, () -> feature.open(player, back)));
        if (back == null) {
            var close = item(Material.BARRIER, label(player, "gui_close", NamedTextColor.RED),
                    text(player, "gui_close_help"));
            menu.button(49, InventoryMenusPaperArt.icon("close", close), player::closeInventory);
        } else {
            back(player, menu, 49, Material.PLAYER_HEAD, "gui_main_menu", back);
        }
        BedrockInventoryBridge.open(player, menu);
    }

    private void showInvitations(Player player, ActionMenu menu, Runnable back) {
        UUID actor = player.getUuid();
        menu.setItemStack(4, item(Material.WRITABLE_BOOK, label(player, "party_no_party", NamedTextColor.YELLOW),
                text(player, "party_no_party_help")));
        menu.button(22, item(Material.EMERALD, label(player, "party_create", NamedTextColor.GREEN),
                        text(player, "party_create_help", PartyRoster.MAX_MEMBERS)),
                () -> act(player, () -> roster.create(actor), () -> feature.open(player, back)));
        List<Player> leaders = feature.inviteLeaders(player);
        for (int index = 0; index < Math.min(MEMBER_SLOTS.size(), leaders.size()); index++) {
            Player leader = leaders.get(index);
            menu.button(29 + index,
                    head(leader.getUuid(), label(player, "party_invite_from", NamedTextColor.AQUA, leader.getUuid()),
                            text(player, "party_accept_invite")),
                    () -> act(player, () -> feature.canUse(leader) ? roster.accept(actor, leader.getUuid())
                                    : PartyRoster.Result.of("P_5905", leader.getUsername()),
                            () -> feature.open(player, back)));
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
            if (leader) menu.button(slot, head, () -> openMemberActions(player, party, member, back));
            else menu.setItemStack(slot, head);
        }
        if (leader && party.members().size() < PartyRoster.MAX_MEMBERS) {
            menu.button(15, item(Material.WRITABLE_BOOK, label(player, "party_invite", NamedTextColor.GREEN),
                            text(player, "party_invite_help")),
                    () -> openInvitePicker(player, party, 0, back));
        }
        if (leader) {
            boolean published = party.published();
            menu.button(47, item(published ? Material.WRITABLE_BOOK : Material.LECTERN,
                            label(player, published ? "party_recruitment_edit" : "party_publish",
                                    published ? NamedTextColor.YELLOW : NamedTextColor.GREEN),
                            text(player, published ? "party_recruitment_edit_help" : "party_recruitment_open_help")),
                    () -> {
                        if (checkParty(player, party)) openSettings(player, back);
                    });
        }
        menu.button(51, item(leader ? Material.TNT : Material.OAK_DOOR,
                        label(player, leader ? "party_disband" : "party_leave",
                                leader ? NamedTextColor.RED : NamedTextColor.YELLOW),
                        text(player, leader ? "party_disband_help" : "party_leave_help")),
                () -> actOnParty(player, party, () -> leader ? roster.disband(actor) : roster.leave(actor),
                        () -> feature.open(player, back)));
    }

    private void openMemberActions(Player player, View party, UUID member, Runnable back) {
        if (!checkParty(player, party)) return;
        View current = roster.party(player.getUuid());
        if (current == null || !current.isLeader(player.getUuid()) || !current.members().contains(member)) return;
        ActionMenu menu = menu(player, InventoryType.CHEST_3_ROW, "party_member_actions");
        fill(menu, true, 0);
        menu.setItemStack(4, head(member, Component.text(feature.name(member))));
        Runnable reopen = () -> feature.open(player, back);
        menu.button(11, item(Material.GOLDEN_HELMET, text(player, "party_promote")),
                () -> memberAction(player, party, member, () -> roster.promote(player.getUuid(), member), reopen));
        menu.button(15, item(Material.BARRIER, text(player, "party_kick")),
                () -> memberAction(player, party, member, () -> roster.kick(player.getUuid(), member), reopen));
        back(player, menu, 22, Material.IRON_CHAIN, "party_title", reopen);
        BedrockInventoryBridge.open(player, menu);
    }

    private void memberAction(Player player, View party, UUID member, Supplier<PartyRoster.Result> action, Runnable back) {
        Player target = feature.online(member);
        if (target == null || !feature.canUse(target)) feature.send(player, "P_5905", member);
        else actOnParty(player, party, action, back);
    }

    private void openInvitePicker(Player player, View party, int page, Runnable back) {
        if (!checkParty(player, party)) return;
        var candidates = feature.inviteCandidates(player).stream()
                .filter(candidate -> roster.party(candidate.getUuid()) == null
                        && !roster.invitations(candidate.getUuid()).contains(player.getUuid()))
                .toList();
        ActionMenu menu = menu(player, InventoryType.CHEST_6_ROW, "party_invite");
        page(player, menu, page, candidates.size(), next -> openInvitePicker(player, party, next, back),
                () -> feature.open(player, back), "party_no_candidates", (index, slot) -> {
                    Player target = candidates.get(index);
                    menu.button(slot, head(target.getUuid(), Component.text(target.getUsername())),
                            () -> memberAction(player, party, target.getUuid(),
                                    () -> roster.invite(player.getUuid(), target.getUuid()), () -> feature.open(player, back)));
                });
        BedrockInventoryBridge.open(player, menu);
    }

    void openBoard(Player player, int page, Runnable back) {
        if (!feature.requireReady(player)) return;
        if (DialogMenus.canUse(player) && feature.useDialog(player)) {
            openDialogBoard(player, page, back);
            return;
        }
        List<View> parties = roster.recruitmentBoard().stream().filter(party -> leaderAvailable(party.leader())).toList();
        ActionMenu menu = menu(player, InventoryType.CHEST_6_ROW, "party_board");
        page(player, menu, page, parties.size(), next -> openBoard(player, next, back), back, "party_board_empty",
                (index, slot) -> {
                    View target = parties.get(index);
                    menu.button(slot, boardEntry(player, target), () -> joinFromBoard(player, target, page, back));
                });
        BedrockInventoryBridge.open(player, menu);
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
        if (result.key().equals("P_5982")) back.run();
        else openBoard(player, page, back);
    }

    void openSettings(Player player, Runnable back) {
        if (!feature.requireReady(player)) return;
        UUID actor = player.getUuid();
        View party = roster.party(actor);
        if (party == null || !party.isLeader(actor)) {
            feature.send(player, party == null ? "P_5902" : "P_5920");
            return;
        }
        if (DialogMenus.canUse(player) && feature.useDialog(player)) {
            openDialogSettings(player, party, back);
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
            feature.open(player, back);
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
        ActionMenu menu = menu(player, InventoryType.ANVIL, "party_recruitment_anvil_title");
        var draft = new RecruitmentInput(player.getUuid(), party.recruitmentMessage());
        menu.setTag(RECRUITMENT_INPUT, draft);
        menu.button(0, item(Material.PAPER, Component.text(party.recruitmentMessage(), NamedTextColor.WHITE), text(player, "party_save_message")),
                () -> {
                    if (!feature.requireReady(player)) return;
                    var actor = player.getUuid();
                    var result = roster.updateFromMenu(actor, party.id(),
                            () -> roster.setRecruitmentMessage(actor, draft.text));
                    feature.result(player, result);
                    // Paper keeps the text editor (and its draft) open after invalid input.
                    boolean saved = PartyRoster.RECRUITMENT_MESSAGE_UPDATED.equals(result.key());
                    (saved ? GuiSound.SUCCESS : GuiSound.DENY).play(player);
                    if (saved) openSettings(player, back);
                });
        if (BedrockInventoryBridge.open(player, menu) != null) GuiSound.OPEN.play(player);
    }

    void anvilInput(PlayerAnvilInputEvent event) {
        Player player = event.getPlayer();
        RecruitmentInput draft = event.getInventory().getTag(RECRUITMENT_INPUT);
        if (draft != null && draft.owner.equals(player.getUuid()) && player.getOpenInventory() == event.getInventory()
                && feature.canUse(player)) {
            draft.text = event.getInput();
        }
    }

    private boolean leaderAvailable(UUID leader) {
        Player player = feature.online(leader);
        return player != null && feature.canUse(player);
    }

    private boolean checkParty(Player player, View expected) {
        if (!feature.requireReady(player)) return false;
        View current = roster.party(player.getUuid());
        if (current != null && current.id().equals(expected.id())) return true;
        feature.send(player, "party_changed");
        return false;
    }

    private void act(Player player, Supplier<PartyRoster.Result> operation, Runnable next) {
        if (!feature.requireReady(player)) return;
        feature.result(player, operation.get());
        next.run();
    }

    private void page(Player player, ActionMenu menu, int requestedPage, int count, IntConsumer change, Runnable back,
                      String emptyKey, PageEntry entry) {
        int page = Math.max(0, Math.min(requestedPage, Math.max(0, count - 1) / PAGE_SIZE));
        int start = page * PAGE_SIZE;
        for (int index = start; index < Math.min(count, start + PAGE_SIZE); index++) entry.add(index, index - start);
        if (count == 0) menu.setItemStack(22, item(Material.WRITABLE_BOOK, text(player, emptyKey)));
        fill(menu, false, PAGE_SIZE);
        int total = Math.max(0, count - 1) / PAGE_SIZE + 1;
        pageButton(player, menu, 45, "previous", page > 0, page, total, () -> change.accept(page - 1));
        pageButton(player, menu, 53, "next", page + 1 < total, page + 2, total, () -> change.accept(page + 1));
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
        else menu.setItemStack(slot, icon);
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

    private static final class RecruitmentInput {
        private final UUID owner;
        private String text;

        private RecruitmentInput(UUID owner, String text) {
            this.owner = owner;
            this.text = text;
        }
    }

    // ------------------------------------------------------------------ Dialog UI

    private static final TextColor DIALOG_GOLD = TextColor.color(0xFFE9A0);
    private static final TextColor DIALOG_MUTED = TextColor.color(0xC8BEAA);
    private static final int DIALOG_INVITE_PAGE = 10;
    private static final int DIALOG_BOARD_PAGE = 5;

    private void openDialog(Player player, Runnable back) {
        UUID actor = player.getUuid();
        View party = roster.party(actor);
        if (party == null) {
            openDialogNoParty(player, back);
        } else {
            openDialogParty(player, party, back);
        }
    }

    private void openDialogNoParty(Player player, Runnable back) {
        UUID actor = player.getUuid();
        var builder = DialogMenus.builder(Component.text("パーティー", DIALOG_GOLD, TextDecoration.BOLD))
                .category("party")
                .afterAction(DialogAfterAction.NONE)
                .bodyText(text(player, "party_no_party").color(NamedTextColor.YELLOW)
                        .append(Component.newline())
                        .append(text(player, "party_no_party_help").color(DIALOG_MUTED)));

        List<Player> leaders = feature.inviteLeaders(player);
        if (!leaders.isEmpty()) {
            builder.bodyText(Component.text("❖ 届いている招待（" + leaders.size() + " 件）", NamedTextColor.AQUA));
            for (Player leader : leaders) {
                builder.bodyItem(DialogMenus.playerHead(leader),
                        memberProfileLine(player, leader.getUuid(), true, Component.text("招待が届いています", NamedTextColor.GREEN)));
            }
        }

        builder.button(
                DialogMenus.iconLabel(player, "party",
                        text(player, "party_create").color(NamedTextColor.GREEN).decorate(TextDecoration.BOLD)),
                text(player, "party_create_help", PartyRoster.MAX_MEMBERS).color(NamedTextColor.GRAY),
                175,
                () -> {
                    if (!feature.requireReady(player)) return;
                    var result = roster.create(actor);
                    feature.result(player, result);
                    ("P_5900".equals(result.key()) ? GuiSound.SUCCESS : GuiSound.DENY).play(player);
                    openDialog(player, back);
                });

        builder.button(
                DialogMenus.iconLabel(player, "guide", text(player, "party_board").color(NamedTextColor.AQUA)),
                Component.text("公開中のパーティー募集一覧を開きます", NamedTextColor.GRAY),
                175,
                () -> {
                    GuiSound.SELECT.play(player);
                    openDialogBoard(player, 0, () -> feature.open(player, back));
                });

        for (Player leader : leaders) {
            UUID leaderId = leader.getUuid();
            String leaderName = leader.getUsername();
            builder.button(
                    Component.text("✓ 承諾: " + leaderName, NamedTextColor.GREEN),
                    text(player, "party_accept_invite").color(NamedTextColor.GRAY),
                    175,
                    () -> {
                        if (!feature.requireReady(player)) return;
                        var result = feature.canUse(leader) ? roster.accept(actor, leaderId)
                                : PartyRoster.Result.of("P_5905", leaderName);
                        feature.result(player, result);
                        ("P_5912".equals(result.key()) ? GuiSound.SUCCESS : GuiSound.DENY).play(player);
                        openDialog(player, back);
                    });
            builder.button(
                    Component.text("✕ 辞退: " + leaderName, NamedTextColor.RED),
                    Component.text(leaderName + " からの招待を辞退します", NamedTextColor.GRAY),
                    175,
                    () -> {
                        if (!feature.requireReady(player)) return;
                        feature.result(player, roster.decline(actor, leaderId));
                        GuiSound.SELECT.play(player);
                        openDialog(player, back);
                    });
        }

        addDialogExit(player, builder, back);
        builder.showMultiAction(player, 2);
    }

    private void openDialogParty(Player player, View party, Runnable back) {
        UUID actor = player.getUuid();
        boolean isLeader = party.isLeader(actor);
        boolean chatOn = roster.chatParty(actor) != null;

        Component title = Component.text("パーティー（" + party.members().size() + " / " + PartyRoster.MAX_MEMBERS + "人）",
                DIALOG_GOLD, TextDecoration.BOLD);
        var builder = DialogMenus.builder(title)
                .category("party")
                .afterAction(DialogAfterAction.NONE);

        // リーダーを先頭に、全メンバーのプレイヤーヘッドと職業・レベルを整理して表示する
        builder.bodyText(Component.text("❖ メンバー一覧", NamedTextColor.GOLD));
        UUID leaderId = party.leader();
        builder.bodyItem(dialogHead(leaderId), memberProfileLine(player, leaderId, true, null));
        List<UUID> otherMembers = party.members().stream().filter(member -> !party.isLeader(member)).toList();
        for (UUID member : otherMembers) {
            builder.bodyItem(dialogHead(member), memberProfileLine(player, member, false, null));
        }

        int emptySeats = Math.max(0, PartyRoster.MAX_MEMBERS - party.members().size());
        if (emptySeats > 0) {
            builder.bodyText(Component.text("空き枠: あと " + emptySeats + " 人参加できます", DIALOG_MUTED));
        }

        Component statusLine = Component.text("パーティーチャット: ", DIALOG_MUTED)
                .append(Component.text(chatOn ? "ON" : "OFF", chatOn ? NamedTextColor.GREEN : NamedTextColor.GRAY))
                .append(Component.newline())
                .append(Component.text("募集掲示板: ", DIALOG_MUTED))
                .append(party.published()
                        ? Component.text("公開中（" + (party.approvalRequired() ? "承認制" : "自由参加") + "）", NamedTextColor.GREEN)
                                .append(Component.text(" 「" + party.recruitmentMessage() + "」", NamedTextColor.WHITE))
                        : Component.text("非公開", NamedTextColor.GRAY));
        builder.bodyText(statusLine);

        List<Player> requesters = isLeader ? feature.players(roster.requests(actor)) : List.of();
        if (!requesters.isEmpty()) {
            builder.bodyText(Component.text("❖ 届いている参加申請（" + requesters.size() + " 件）", NamedTextColor.YELLOW));
            for (Player requester : requesters) {
                builder.bodyItem(DialogMenus.playerHead(requester),
                        memberProfileLine(player, requester.getUuid(), false, Component.text("参加申請中", NamedTextColor.YELLOW)));
            }
        }

        if (isLeader && party.members().size() < PartyRoster.MAX_MEMBERS) {
            builder.button(
                    DialogMenus.iconLabel(player, "players",
                            text(player, "party_invite").color(NamedTextColor.GREEN).decorate(TextDecoration.BOLD)),
                    text(player, "party_invite_help").color(NamedTextColor.GRAY),
                    175,
                    () -> {
                        GuiSound.SELECT.play(player);
                        if (checkParty(player, party)) openDialogInvitePicker(player, party, 0, back);
                    });
        }
        if (isLeader) {
            builder.button(
                    DialogMenus.iconLabel(player, "settings",
                            text(player, party.published() ? "party_recruitment_edit" : "party_publish")
                                    .color(party.published() ? NamedTextColor.YELLOW : NamedTextColor.GREEN)),
                    text(player, party.published() ? "party_recruitment_edit_help" : "party_recruitment_open_help")
                            .color(NamedTextColor.GRAY),
                    175,
                    () -> {
                        GuiSound.SELECT.play(player);
                        if (checkParty(player, party)) openDialogSettings(player, party, back);
                    });
        }
        if (isLeader && !otherMembers.isEmpty()) {
            builder.button(
                    DialogMenus.iconLabel(player, "party",
                            text(player, "party_member_actions").color(NamedTextColor.GOLD)),
                    Component.text("リーダーの交代やメンバーの追放を行います", NamedTextColor.GRAY),
                    175,
                    () -> {
                        GuiSound.SELECT.play(player);
                        if (checkParty(player, party)) openDialogMemberList(player, party, back);
                    });
        }

        for (Player requester : requesters) {
            UUID reqId = requester.getUuid();
            builder.button(
                    Component.text("✓ 承認: " + requester.getUsername(), NamedTextColor.GREEN),
                    Component.text(requester.getUsername() + " のパーティー参加を承認します", NamedTextColor.GRAY),
                    175,
                    () -> {
                        if (!feature.requireReady(player)) return;
                        var result = roster.updateFromMenu(actor, party.id(), () -> roster.approve(actor, reqId));
                        feature.result(player, result);
                        ("P_5981".equals(result.key()) ? GuiSound.SUCCESS : GuiSound.DENY).play(player);
                        openDialog(player, back);
                    });
        }

        builder.button(
                DialogMenus.iconLabel(player, "mail",
                        Component.text("パーティーチャット: " + (chatOn ? "ON" : "OFF"),
                                chatOn ? NamedTextColor.GREEN : NamedTextColor.WHITE)),
                Component.text("クリックで通常チャットとパーティーチャットを切り替えます", NamedTextColor.GRAY),
                175,
                () -> {
                    if (!feature.requireReady(player)) return;
                    feature.result(player, roster.toggleChat(actor));
                    GuiSound.TOGGLE.play(player);
                    openDialog(player, back);
                });

        builder.button(
                DialogMenus.iconLabel(player, "guide", text(player, "party_board").color(NamedTextColor.AQUA)),
                Component.text("公開中のパーティー募集一覧を確認します", NamedTextColor.GRAY),
                175,
                () -> {
                    GuiSound.SELECT.play(player);
                    openDialogBoard(player, 0, () -> feature.open(player, back));
                });

        Component leaveTitle = text(player, isLeader ? "party_disband" : "party_leave")
                .color(isLeader ? NamedTextColor.RED : NamedTextColor.YELLOW);
        Component leaveHelp = text(player, isLeader ? "party_disband_help" : "party_leave_help").color(NamedTextColor.GRAY);
        builder.button(
                DialogMenus.iconLabel(player, "close", leaveTitle),
                leaveHelp,
                175,
                () -> {
                    GuiSound.SELECT.play(player);
                    if (!checkParty(player, party)) return;
                    Component confirmMsg = isLeader
                            ? Component.text("本当にパーティーを解散しますか？メンバー全員がパーティーから退出します。", NamedTextColor.RED)
                            : Component.text("本当にこのパーティーから抜けますか？", NamedTextColor.YELLOW);
                    DialogMenus.confirm(player,
                            leaveTitle.decorate(TextDecoration.BOLD),
                            List.of(new DialogBody.PlainMessage(confirmMsg, DialogMenus.BODY_WIDTH)),
                            Component.text(isLeader ? "解散する" : "抜ける", NamedTextColor.RED, TextDecoration.BOLD),
                            leaveHelp,
                            () -> {
                                GuiSound.CONFIRM.play(player);
                                actOnParty(player, party, () -> isLeader ? roster.disband(actor) : roster.leave(actor),
                                        () -> openDialog(player, back));
                            },
                            Component.text("キャンセル", NamedTextColor.WHITE),
                            Component.text("パーティー画面へ戻ります", NamedTextColor.GRAY),
                            () -> {
                                GuiSound.SELECT.play(player);
                                openDialog(player, back);
                            });
                });

        addDialogExit(player, builder, back);
        builder.showMultiAction(player, 2);
    }

    private void openDialogMemberList(Player player, View party, Runnable back) {
        if (!checkParty(player, party)) return;
        View current = roster.party(player.getUuid());
        if (current == null || !current.isLeader(player.getUuid())) {
            openDialog(player, back);
            return;
        }
        List<UUID> otherMembers = current.members().stream().filter(member -> !current.isLeader(member)).toList();
        var builder = DialogMenus.builder(text(player, "party_member_actions").color(DIALOG_GOLD).decorate(TextDecoration.BOLD))
                .category("party_members")
                .afterAction(DialogAfterAction.NONE)
                .bodyText(Component.text("操作したいメンバーを選んでください。", DIALOG_MUTED));

        for (UUID member : otherMembers) {
            builder.bodyItem(dialogHead(member), memberProfileLine(player, member, false, null));
            String memberName = feature.name(member);
            builder.button(
                    Component.text(memberName, NamedTextColor.WHITE, TextDecoration.BOLD),
                    text(player, "party_member_help").color(NamedTextColor.GRAY),
                    175,
                    () -> {
                        GuiSound.SELECT.play(player);
                        openDialogMemberActions(player, current, member, back);
                    });
        }

        builder.exitAction(
                DialogMenus.iconLabel(player, "back", Component.text("パーティー画面へ戻る", NamedTextColor.WHITE)),
                text(player, "gui_back_help").color(NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH,
                () -> {
                    GuiSound.SELECT.play(player);
                    openDialog(player, back);
                });
        builder.showMultiAction(player, 2);
    }

    private void openDialogMemberActions(Player player, View party, UUID member, Runnable back) {
        if (!checkParty(player, party)) return;
        View current = roster.party(player.getUuid());
        if (current == null || !current.isLeader(player.getUuid()) || !current.members().contains(member)) {
            openDialog(player, back);
            return;
        }
        String memberName = feature.name(member);
        var builder = DialogMenus.builder(Component.text("メンバー操作 ─ " + memberName, DIALOG_GOLD, TextDecoration.BOLD))
                .category("party_member_action")
                .afterAction(DialogAfterAction.NONE)
                .bodyItem(dialogHead(member), memberProfileLine(player, member, false, null));

        Runnable reopen = () -> openDialog(player, back);
        builder.button(
                DialogMenus.iconLabel(player, "party",
                        text(player, "party_promote").color(NamedTextColor.GOLD).decorate(TextDecoration.BOLD)),
                Component.text(memberName + " を新しいリーダーに任命します", NamedTextColor.GRAY),
                175,
                () -> {
                    GuiSound.CONFIRM.play(player);
                    memberAction(player, current, member, () -> roster.promote(player.getUuid(), member), reopen);
                });
        builder.button(
                DialogMenus.iconLabel(player, "close",
                        text(player, "party_kick").color(NamedTextColor.RED).decorate(TextDecoration.BOLD)),
                Component.text(memberName + " をパーティーから追放します", NamedTextColor.GRAY),
                175,
                () -> {
                    GuiSound.CONFIRM.play(player);
                    memberAction(player, current, member, () -> roster.kick(player.getUuid(), member), reopen);
                });

        builder.exitAction(
                DialogMenus.iconLabel(player, "back", Component.text("メンバー一覧へ戻る", NamedTextColor.WHITE)),
                text(player, "gui_back_help").color(NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH,
                () -> {
                    GuiSound.SELECT.play(player);
                    openDialogMemberList(player, current, back);
                });
        builder.showMultiAction(player, 2);
    }

    private void openDialogInvitePicker(Player player, View party, int requestedPage, Runnable back) {
        if (!checkParty(player, party)) return;
        var candidates = feature.inviteCandidates(player).stream()
                .filter(candidate -> roster.party(candidate.getUuid()) == null
                        && !roster.invitations(candidate.getUuid()).contains(player.getUuid()))
                .toList();
        int totalPages = Math.max(1, (candidates.size() - 1) / DIALOG_INVITE_PAGE + 1);
        int page = Math.clamp(requestedPage, 0, totalPages - 1);
        int start = page * DIALOG_INVITE_PAGE;
        int end = Math.min(candidates.size(), start + DIALOG_INVITE_PAGE);

        Component title = text(player, "party_invite").color(DIALOG_GOLD).decorate(TextDecoration.BOLD);
        if (totalPages > 1) title = title.append(Component.text(" " + (page + 1) + "/" + totalPages, NamedTextColor.GRAY));
        var builder = DialogMenus.builder(title)
                .category("party_invite")
                .afterAction(DialogAfterAction.NONE);

        if (candidates.isEmpty()) {
            builder.bodyText(text(player, "party_no_candidates").color(NamedTextColor.GRAY));
        } else {
            builder.bodyText(Component.text("招待したいプレイヤーをクリックしてください（オンライン " + candidates.size() + " 人）", DIALOG_MUTED));
            for (int i = start; i < end; i++) {
                Player target = candidates.get(i);
                UUID targetId = target.getUuid();
                if (end - start <= 6) {
                    builder.bodyItem(DialogMenus.playerHead(target), memberProfileLine(player, targetId, false, null));
                }
                Component tip = memberProfileLine(player, targetId, false, Component.text("クリックしてパーティーに招待", NamedTextColor.GREEN));
                builder.button(
                        Component.text("＋ " + target.getUsername(), NamedTextColor.WHITE),
                        tip,
                        175,
                        () -> {
                            GuiSound.SELECT.play(player);
                            memberAction(player, party, targetId,
                                    () -> roster.invite(player.getUuid(), targetId), () -> openDialog(player, back));
                        });
            }
        }

        if (totalPages > 1) {
            if (page > 0) {
                builder.button(Component.text("◀ 前のページ", NamedTextColor.WHITE), null, 175, () -> {
                    GuiSound.PAGE.play(player);
                    openDialogInvitePicker(player, party, page - 1, back);
                });
            } else {
                builder.disabledButton(Component.text("◀ 前のページ", NamedTextColor.DARK_GRAY), null, 175);
            }
            if (page + 1 < totalPages) {
                builder.button(Component.text("次のページ ▶", NamedTextColor.WHITE), null, 175, () -> {
                    GuiSound.PAGE.play(player);
                    openDialogInvitePicker(player, party, page + 1, back);
                });
            } else {
                builder.disabledButton(Component.text("次のページ ▶", NamedTextColor.DARK_GRAY), null, 175);
            }
        }

        builder.exitAction(
                DialogMenus.iconLabel(player, "back", Component.text("パーティー画面へ戻る", NamedTextColor.WHITE)),
                text(player, "gui_back_help").color(NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH,
                () -> {
                    GuiSound.SELECT.play(player);
                    openDialog(player, back);
                });
        builder.showMultiAction(player, 2);
    }

    private void openDialogBoard(Player player, int requestedPage, Runnable back) {
        if (!feature.requireReady(player)) return;
        List<View> parties = roster.recruitmentBoard().stream().filter(party -> leaderAvailable(party.leader())).toList();
        int totalPages = Math.max(1, (parties.size() - 1) / DIALOG_BOARD_PAGE + 1);
        int page = Math.clamp(requestedPage, 0, totalPages - 1);
        int start = page * DIALOG_BOARD_PAGE;
        int end = Math.min(parties.size(), start + DIALOG_BOARD_PAGE);

        Component title = text(player, "party_board").color(DIALOG_GOLD).decorate(TextDecoration.BOLD);
        if (totalPages > 1) title = title.append(Component.text(" " + (page + 1) + "/" + totalPages, NamedTextColor.GRAY));
        var builder = DialogMenus.builder(title)
                .category("party_board")
                .afterAction(DialogAfterAction.NONE);

        if (parties.isEmpty()) {
            builder.bodyText(text(player, "party_board_empty").color(NamedTextColor.GRAY));
        } else {
            builder.bodyText(Component.text("参加したいパーティーをクリックしてください。", DIALOG_MUTED));
            for (int i = start; i < end; i++) {
                View target = parties.get(i);
                boolean approval = target.approvalRequired();
                String leaderName = feature.name(target.leader());
                var desc = Component.text();
                desc.append(Component.text(leaderName + " のパーティー", NamedTextColor.GOLD, TextDecoration.BOLD))
                        .append(Component.text(" (" + target.members().size() + "/" + PartyRoster.MAX_MEMBERS + "人) ", NamedTextColor.WHITE))
                        .append(Component.text(approval ? "[承認制]" : "[自由参加]",
                                approval ? NamedTextColor.YELLOW : NamedTextColor.GREEN))
                        .append(Component.newline())
                        .append(Component.text("「" + target.recruitmentMessage() + "」", NamedTextColor.WHITE));
                for (UUID member : target.members()) {
                    desc.append(Component.newline()).append(feature.boardMember(player, member));
                }
                builder.bodyItem(dialogHead(target.leader()), desc.build());

                Component btnLabel = DialogMenus.iconLabel(player, "party",
                        Component.text((approval ? "参加申請: " : "すぐ参加: ") + leaderName
                                + " (" + target.members().size() + "/" + PartyRoster.MAX_MEMBERS + ")",
                                approval ? NamedTextColor.YELLOW : NamedTextColor.GREEN));
                builder.button(btnLabel, desc.build(), 260, () -> {
                    GuiSound.SELECT.play(player);
                    joinFromBoard(player, target, page, back);
                });
            }
        }

        builder.button(
                DialogMenus.iconLabel(player, "settings", Component.text("掲示板を更新", NamedTextColor.AQUA)),
                Component.text("最新の募集一覧を再読み込みします", NamedTextColor.GRAY),
                175,
                () -> {
                    GuiSound.SELECT.play(player);
                    openDialogBoard(player, page, back);
                });

        if (totalPages > 1) {
            if (page > 0) {
                builder.button(Component.text("◀ 前のページ", NamedTextColor.WHITE), null, 175, () -> {
                    GuiSound.PAGE.play(player);
                    openDialogBoard(player, page - 1, back);
                });
            }
            if (page + 1 < totalPages) {
                builder.button(Component.text("次のページ ▶", NamedTextColor.WHITE), null, 175, () -> {
                    GuiSound.PAGE.play(player);
                    openDialogBoard(player, page + 1, back);
                });
            }
        }

        addDialogExit(player, builder, back);
        builder.showMultiAction(player, 1);
    }

    private void openDialogSettings(Player player, View party, Runnable back) {
        UUID actor = player.getUuid();
        var builder = DialogMenus.builder(text(player, "party_recruitment").color(DIALOG_GOLD).decorate(TextDecoration.BOLD))
                .category("party_settings")
                .afterAction(DialogAfterAction.NONE)
                .bodyText(Component.text("募集内容と公開設定を入力して「募集設定を保存」を押してください。", DIALOG_MUTED))
                .input(new DialogInput.Text("message", 280,
                        Component.text("募集内容（最大50文字）", NamedTextColor.WHITE), true,
                        party.recruitmentMessage(), 50, null))
                .input(new DialogInput.Boolean("approval",
                        Component.text("参加時にリーダーの承認を必要にする", NamedTextColor.WHITE),
                        party.approvalRequired(), "true", "false"))
                .input(new DialogInput.Boolean("published",
                        Component.text("パーティー掲示板へ公開する", NamedTextColor.WHITE),
                        party.published(), "true", "false"));

        builder.submitButton(
                DialogMenus.iconLabel(player, "settings",
                        Component.text("募集設定を保存", NamedTextColor.GREEN, TextDecoration.BOLD)),
                Component.text("入力した内容で募集設定を更新します", NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH,
                payload -> {
                    if (!feature.requireReady(player)) return;
                    String rawMessage = DialogMenus.readString(payload, "message", party.recruitmentMessage());
                    boolean approval = DialogMenus.readBoolean(payload, "approval", party.approvalRequired());
                    boolean publish = DialogMenus.readBoolean(payload, "published", party.published());

                    boolean ok = true;
                    if (!rawMessage.strip().isEmpty() && !rawMessage.strip().equals(party.recruitmentMessage())) {
                        var msgRes = roster.updateFromMenu(actor, party.id(),
                                () -> roster.setRecruitmentMessage(actor, rawMessage));
                        feature.result(player, msgRes);
                        if (!PartyRoster.RECRUITMENT_MESSAGE_UPDATED.equals(msgRes.key())) ok = false;
                    }
                    View latest = roster.party(actor);
                    if (latest == null || !latest.id().equals(party.id())) {
                        GuiSound.DENY.play(player);
                        openDialog(player, back);
                        return;
                    }
                    if (approval != latest.approvalRequired()) {
                        var appRes = roster.updateFromMenu(actor, party.id(),
                                () -> roster.setRecruitmentApproval(actor, approval));
                        feature.result(player, appRes);
                    }
                    latest = roster.party(actor);
                    if (latest != null && publish != latest.published()) {
                        var pubRes = roster.updateFromMenu(actor, party.id(),
                                () -> roster.setRecruitmentPublished(actor, publish));
                        feature.result(player, pubRes);
                        if (!"P_5973".equals(pubRes.key()) && !"P_5974".equals(pubRes.key())) ok = false;
                    }
                    (ok ? GuiSound.SUCCESS : GuiSound.DENY).play(player);
                    if (ok) openDialog(player, back);
                    else {
                        View after = roster.party(actor);
                        if (after != null && after.isLeader(actor)) openDialogSettings(player, after, back);
                        else openDialog(player, back);
                    }
                });

        builder.exitAction(
                DialogMenus.iconLabel(player, "back", Component.text("パーティー画面へ戻る", NamedTextColor.WHITE)),
                text(player, "gui_back_help").color(NamedTextColor.GRAY),
                DialogMenus.WIDE_BUTTON_WIDTH,
                () -> {
                    GuiSound.SELECT.play(player);
                    openDialog(player, back);
                });
        builder.showMultiAction(player, 1);
    }

    private void addDialogExit(Player player, DialogMenus.Builder builder, Runnable back) {
        if (back != null) {
            builder.exitAction(
                    DialogMenus.iconLabel(player, "back", text(player, "gui_main_menu").color(NamedTextColor.WHITE)),
                    text(player, "gui_back_help").color(NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH,
                    () -> {
                        GuiSound.SELECT.play(player);
                        back.run();
                    });
        } else {
            builder.exitAndClose(
                    DialogMenus.iconLabel(player, "close", text(player, "gui_close").color(NamedTextColor.RED)),
                    text(player, "gui_close_help").color(NamedTextColor.GRAY),
                    DialogMenus.WIDE_BUTTON_WIDTH,
                    () -> GuiSound.CLOSE.play(player));
        }
    }

    private ItemStack dialogHead(UUID id) {
        Player online = feature.online(id);
        return DialogMenus.playerHead(id, feature.name(id), online);
    }

    private Component memberProfileLine(Player viewer, UUID memberId, boolean leader, Component extraNote) {
        String name = feature.name(memberId);
        Player online = feature.online(memberId);
        var details = feature.detailsOf(memberId);
        var line = Component.text();
        if (leader) {
            line.append(Component.text("★ " + name, NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text(" [リーダー]", NamedTextColor.YELLOW));
        } else {
            line.append(Component.text(name, NamedTextColor.WHITE, TextDecoration.BOLD));
        }
        line.append(Component.text(online != null ? "  ● オンライン" : "  ○ オフライン",
                online != null ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY));
        if (details != null) {
            line.append(Component.newline())
                    .append(details.className())
                    .append(Component.text(" C" + details.classLevel() + "  /  PLv." + details.playerLevel(),
                            DIALOG_MUTED));
        }
        if (extraNote != null) {
            line.append(Component.newline()).append(extraNote);
        }
        return line.build();
    }
}
