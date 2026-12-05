package dev.astralrecord.dev2.feature.party;

import dev.astralrecord.dev2.feature.party.PartyRoster.View;
import dev.astralrecord.dev2.shared.gui.ActionMenu;
import dev.astralrecord.dev2.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.component.DataComponents;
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
        UUID actor = player.getUuid();
        View party = roster.party(actor);
        ActionMenu menu = menu(player, InventoryType.CHEST_6_ROW, "party_title");
        if (party == null) {
            showInvitations(player, menu, back);
        } else {
            showMembers(player, menu, party, back);
        }
        menu.button(45, item(Material.WRITABLE_BOOK, text(player, "party_board")),
                () -> openBoard(player, 0, () -> feature.open(player, back)));
        back(player, menu, 49, back);
        BedrockInventoryBridge.open(player, menu);
    }

    private void showInvitations(Player player, ActionMenu menu, Runnable back) {
        UUID actor = player.getUuid();
        menu.setItemStack(4, item(Material.BOOK, text(player, "P_5902")));
        menu.button(22, item(Material.LIME_DYE, text(player, "party_create")),
                () -> act(player, () -> roster.create(actor), () -> feature.open(player, back)));
        List<Player> leaders = feature.inviteLeaders(player);
        for (int index = 0; index < Math.min(MEMBER_SLOTS.size(), leaders.size()); index++) {
            Player leader = leaders.get(index);
            menu.button(29 + index,
                    head(leader.getUuid(), text(player, "party_invite_from", leader.getUsername()),
                            text(player, "party_accept_invite")),
                    () -> act(player, () -> feature.canUse(leader) ? roster.accept(actor, leader.getUuid())
                                    : PartyRoster.Result.of("P_5905", leader.getUsername()),
                            () -> feature.open(player, back)));
        }
    }

    private void showMembers(Player player, ActionMenu menu, View party, Runnable back) {
        UUID actor = player.getUuid();
        boolean leader = party.isLeader(actor);
        menu.setItemStack(4, item(Material.BOOK, text(player, "party_member_count", party.members().size(),
                PartyRoster.MAX_MEMBERS)));
        menu.setItemStack(13, head(party.leader(), text(player, "party_leader", party.leader())));
        List<UUID> otherMembers = party.members().stream().filter(member -> !party.isLeader(member)).toList();
        for (int index = 0; index < MEMBER_SLOTS.size(); index++) {
            int slot = MEMBER_SLOTS.get(index);
            if (index >= otherMembers.size()) {
                menu.setItemStack(slot, item(Material.GRAY_STAINED_GLASS_PANE, text(player, "party_empty_seat")));
                continue;
            }
            UUID member = otherMembers.get(index);
            ItemStack head = head(member, Component.text(feature.name(member)));
            if (leader) menu.button(slot, head, () -> openMemberActions(player, party, member, back));
            else menu.setItemStack(slot, head);
        }
        if (leader) {
            menu.button(15, item(Material.PAPER, text(player, "party_invite")),
                    () -> openInvitePicker(player, party, 0, back));
            menu.button(47, item(Material.WRITABLE_BOOK, text(player, "party_recruitment")),
                    () -> {
                        if (checkParty(player, party)) openSettings(player, back);
                    });
        }
        menu.button(51, item(Material.BARRIER, text(player, leader ? "party_disband" : "party_leave")),
                () -> actOnParty(player, party, () -> leader ? roster.disband(actor) : roster.leave(actor),
                        () -> feature.open(player, back)));
    }

    private void openMemberActions(Player player, View party, UUID member, Runnable back) {
        if (!checkParty(player, party)) return;
        View current = roster.party(player.getUuid());
        if (current == null || !current.isLeader(player.getUuid()) || !current.members().contains(member)) return;
        ActionMenu menu = menu(player, InventoryType.CHEST_3_ROW, "party_member_actions");
        menu.setItemStack(4, head(member, Component.text(feature.name(member))));
        Runnable reopen = () -> feature.open(player, back);
        menu.button(11, item(Material.GOLDEN_HELMET, text(player, "party_promote")),
                () -> memberAction(player, party, member, () -> roster.promote(player.getUuid(), member), reopen));
        menu.button(15, item(Material.BARRIER, text(player, "party_kick")),
                () -> memberAction(player, party, member, () -> roster.kick(player.getUuid(), member), reopen));
        back(player, menu, 22, reopen);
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
                .filter(candidate -> roster.party(candidate.getUuid()) == null).toList();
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
        List<View> parties = roster.recruitmentBoard().stream().filter(party -> leaderAvailable(party.leader())).toList();
        ActionMenu menu = menu(player, InventoryType.CHEST_6_ROW, "party_board");
        page(player, menu, page, parties.size(), next -> openBoard(player, next, back), back, "party_board_empty",
                (index, slot) -> {
                    View target = parties.get(index);
                    var lore = new ArrayList<Component>();
                    lore.add(Component.text(target.recruitmentMessage(), NamedTextColor.WHITE));
                    lore.add(text(player, "party_member_count", target.members().size(), PartyRoster.MAX_MEMBERS));
                    for (UUID member : target.members()) lore.add(Component.text(feature.name(member), NamedTextColor.GRAY));
                    lore.add(text(player, target.approvalRequired() ? "party_request_to_join" : "party_join_board"));
                    ItemStack entry = head(target.leader(), text(player, "party_name", target.leader()),
                            lore.toArray(Component[]::new));
                    menu.button(slot, entry, () -> act(player, () -> {
                        View current = roster.recruitment(target.id());
                        if (current == null || !current.leader().equals(target.leader()) || !leaderAvailable(current.leader())) {
                            return PartyRoster.Result.of("P_5977");
                        }
                        return roster.request(player.getUuid(), target.id(), target.leader());
                    }, () -> openBoard(player, page, back)));
                });
        BedrockInventoryBridge.open(player, menu);
    }

    void openSettings(Player player, Runnable back) {
        if (!feature.requireReady(player)) return;
        UUID actor = player.getUuid();
        View party = roster.party(actor);
        if (party == null || !party.isLeader(actor)) {
            feature.send(player, party == null ? "P_5902" : "P_5920");
            return;
        }
        ActionMenu menu = menu(player, InventoryType.CHEST_3_ROW, "party_recruitment");
        Component currentMessage = party.recruitmentMessage().isBlank() ? text(player, "party_recruitment_no_message")
                : Component.text(party.recruitmentMessage());
        menu.button(11, item(Material.PAPER, text(player, "party_edit_message"), currentMessage),
                () -> openInput(player, party, back));
        Runnable reopen = () -> openSettings(player, back);
        menu.button(13, item(party.approvalRequired() ? Material.RED_DYE : Material.LIME_DYE,
                        text(player, party.approvalRequired() ? "party_approval_required" : "party_open_recruitment")),
                () -> actOnParty(player, party, () -> roster.setRecruitmentApproval(actor, !party.approvalRequired()), reopen));
        menu.button(15, item(party.published() ? Material.BARRIER : Material.EMERALD,
                        text(player, party.published() ? "party_unpublish" : "party_publish")),
                () -> actOnParty(player, party, () -> roster.setRecruitmentPublished(actor, !party.published()), reopen));
        back(player, menu, 21, () -> feature.open(player, back));
        BedrockInventoryBridge.open(player, menu);
    }

    private void actOnParty(Player player, View party, Supplier<PartyRoster.Result> action, Runnable reopen) {
        act(player, () -> roster.updateFromMenu(player.getUuid(), party.id(), action), reopen);
    }

    private void openInput(Player player, View party, Runnable back) {
        if (!checkParty(player, party)) return;
        ActionMenu menu = menu(player, InventoryType.ANVIL, "party_edit_message");
        var draft = new RecruitmentInput(player.getUuid(), party.recruitmentMessage());
        menu.setTag(RECRUITMENT_INPUT, draft);
        menu.button(0, item(Material.PAPER, Component.text(party.recruitmentMessage()), text(player, "party_save_message")),
                () -> actOnParty(player, party, () -> roster.setRecruitmentMessage(player.getUuid(), draft.text),
                        () -> openSettings(player, back)));
        BedrockInventoryBridge.open(player, menu);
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
        if (count == 0) menu.setItemStack(22, item(Material.BOOK, text(player, emptyKey)));
        if (page > 0) menu.button(45, item(Material.ARROW, text(player, "party_page_previous")),
                () -> change.accept(page - 1));
        if (start + PAGE_SIZE < count) menu.button(53, item(Material.ARROW, text(player, "party_page_next")),
                () -> change.accept(page + 1));
        back(player, menu, 49, back);
    }

    private void back(Player player, ActionMenu menu, int slot, Runnable back) {
        menu.button(slot, item(Material.ARROW, text(player, "party_back")), back);
    }

    private ActionMenu menu(Player player, InventoryType type, String title) {
        return new ActionMenu(type, text(player, title).colorIfAbsent(NamedTextColor.AQUA));
    }

    private Component text(Player player, String key, Object... args) {
        return feature.text(player, key, args);
    }

    private static ItemStack item(Material material, Component name, Component... lore) {
        return ItemStack.builder(material).set(DataComponents.CUSTOM_NAME, name.decoration(TextDecoration.ITALIC, false))
                .set(DataComponents.LORE, List.of(lore)).build();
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
}
