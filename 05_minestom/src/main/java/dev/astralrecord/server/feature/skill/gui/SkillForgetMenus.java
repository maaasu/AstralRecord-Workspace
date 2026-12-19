package dev.astralrecord.server.feature.skill.gui;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.account.character.CharacterState;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore;
import dev.astralrecord.server.feature.skill.SkillDefinition;
import dev.astralrecord.server.feature.skill.SkillLoadout;
import dev.astralrecord.server.infrastructure.master.MasterData;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.ChestGuiTitle;
import dev.astralrecord.server.shared.gui.GuiSound;
import dev.astralrecord.server.shared.item.ItemAppearance;
import dev.astralrecord.server.shared.item.ItemLoreReference;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 忘却の偉人 NPC 専用のスキル忘却一覧と確認画面を描画する。 */
public final class SkillForgetMenus {
    public static final long PAID_FORGET_COST = 100L;
    private static final int PAGE_SIZE = 45;
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.builder().character('&').hexColors().build();

    /** 忘却後の再描画でも一覧のページ位置を維持する。 */
    public static final class ViewState {
        int page;
    }

    private record PaidQuote(JsonObject itemMaster, int amount, long ownedAstrald, boolean hasSpace) {
        boolean available() {
            return ownedAstrald >= PAID_FORGET_COST && hasSpace;
        }
    }

    private final Player player;
    private final SkillLoadout loadout;
    private final MasterData.Snapshot masters;
    private final Set<String> allowed;
    private final Function<SkillDefinition, Component> useDenial;
    private final InventoryStore.View inventoryView;
    private final BiConsumer<CharacterState.Skill, Boolean> onForget;
    private final ViewState viewState;
    private final boolean themedItems;
    private final boolean spriteIcons;
    private final SkillGuiIcons.Tooltip skillTooltips;
    private final boolean bedrock;
    private final MessageCatalog messages;
    private final String language;

    public SkillForgetMenus(Player player, SkillLoadout loadout, MasterData.Snapshot masters, Set<String> allowed,
                            Function<SkillDefinition, Component> useDenial, InventoryStore.View inventoryView,
                            BiConsumer<CharacterState.Skill, Boolean> onForget, ViewState viewState,
                            boolean themedItems, boolean spriteIcons, SkillGuiIcons.Tooltip skillTooltips,
                            MessageCatalog messages, String language) {
        this.player = player;
        this.loadout = loadout;
        this.masters = masters;
        this.allowed = Set.copyOf(allowed);
        this.useDenial = useDenial;
        this.inventoryView = inventoryView;
        this.onForget = onForget;
        this.viewState = viewState == null ? new ViewState() : viewState;
        this.bedrock = BedrockInventoryBridge.isBedrock(player);
        this.themedItems = themedItems && !bedrock;
        this.spriteIcons = spriteIcons;
        this.skillTooltips = skillTooltips;
        this.messages = messages;
        this.language = language;
    }

    /** 忘却一覧画面を開く。初回表示のときのみ開く音を鳴らす。 */
    public void open(boolean playOpenSound) {
        openList(viewState.page);
        if (playOpenSound) GuiSound.OPEN.play(player);
    }

    private void openList(int requestedPage) {
        var skills = learnedSkills();
        int totalPages = Math.max(1, Math.ceilDiv(skills.size(), PAGE_SIZE));
        int page = Math.clamp(requestedPage, 0, totalPages - 1);
        viewState.page = page;

        String titleText = totalPages > 1
                ? "スキル忘却 " + (page + 1) + "/" + totalPages
                : "スキル忘却";
        var menu = menu(InventoryType.CHEST_6_ROW, titleText);
        fill(menu);

        int start = page * PAGE_SIZE;
        int end = Math.min(skills.size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            var skill = skills.get(i);
            ItemStack icon = withHint(skillIcon(skill), "クリックして忘却確認を開く", NamedTextColor.YELLOW);
            menu.button(i - start, icon, () -> {
                GuiSound.CONFIRM.play(player);
                openConfirm(skill, page);
            });
        }
        if (skills.isEmpty()) {
            menu.setItemStack(22, ActionMenu.control(button(Material.PAPER, "忘却できるスキルがありません")
                    .withCustomName(Component.text("忘却できるスキルがありません", NamedTextColor.GRAY))));
        }

        pages(menu, page, skills.size(), next -> openList(next));
        show(menu);
    }

    private void openConfirm(CharacterState.Skill skill, int returnPage) {
        var menu = menu(InventoryType.CHEST_3_ROW, "スキル忘却の確認");
        fill(menu);

        var detailIcon = skillIcon(skill);
        var detailLore = new ArrayList<>(detailIcon.get(DataComponents.LORE, List.of()));
        detailLore.add(Component.empty());
        detailLore.add(Component.text("忘却したとき", NamedTextColor.RED, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
        detailLore.add(Component.text("このスキルが習得一覧から削除されます。", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        detailLore.add(Component.text("強化素材・装着シジルは返却されません。", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        menu.setItemStack(4, detailIcon.withLore(detailLore));

        var regularLore = List.<Component>of(
                Component.text("通常の忘却", NamedTextColor.RED, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false),
                Component.text("消費: なし", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("返却: なし", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.empty(),
                Component.text("クリックして忘却を実行", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
        var regularButton = InventoryMenusPaperArt.icon("confirm", button(Material.LIME_CONCRETE, "はい、忘却する")
                .withCustomName(Component.text("はい、忘却する", NamedTextColor.RED, TextDecoration.BOLD))
                .withLore(regularLore));
        menu.button(11, ActionMenu.control(regularButton), () -> {
            GuiSound.CONFIRM.play(player);
            onForget.accept(skill, false);
        });

        PaidQuote quote = buildPaidQuote(skill);
        menu.button(13, paidButton(quote), () -> {
            if (quote == null) {
                GuiSound.DENY.play(player);
                player.sendMessage(messages.withSystemPrefix(language,
                        Component.text("返却素材を確認できないため有償忘却を利用できません。", NamedTextColor.RED)));
                return;
            }
            if (quote.ownedAstrald() < PAID_FORGET_COST) {
                GuiSound.DENY.play(player);
                player.sendMessage(messages.withSystemPrefix(language,
                        Component.text("アストラルドが不足しています。（必要: " + PAID_FORGET_COST + "）", NamedTextColor.RED)));
                return;
            }
            if (!quote.hasSpace()) {
                GuiSound.DENY.play(player);
                player.sendMessage(messages.withSystemPrefix(language,
                        Component.text("バッグの空き枠が不足しています。", NamedTextColor.RED)));
                return;
            }
            GuiSound.CONFIRM.play(player);
            onForget.accept(skill, true);
        });

        var cancelButton = styled("cancel", Material.RED_CONCRETE, "一覧へ戻る")
                .withCustomName(Component.text("一覧へ戻る", NamedTextColor.GREEN, TextDecoration.BOLD))
                .withLore(Component.text("忘却をキャンセルして一覧へ戻ります", NamedTextColor.GRAY));
        menu.button(15, ActionMenu.control(cancelButton), () -> {
            GuiSound.SELECT.play(player);
            openList(returnPage);
        });

        show(menu);
    }

    private PaidQuote buildPaidQuote(CharacterState.Skill skill) {
        var def = definition(skill.id());
        if (def == null) return null;
        var costs = def.ingredients(false);
        if (costs.size() != 1 || costs.get(0).amount() <= 0) return null;
        var cost = costs.get(0);
        var master = masters.item(cost.id());
        if (master == null) return null;
        var catElem = master.get("category");
        String category = catElem != null && catElem.isJsonPrimitive() ? catElem.getAsString() : "";
        if (category.isBlank() || "equipment".equalsIgnoreCase(category) || "pet".equalsIgnoreCase(category)) {
            return null;
        }
        long ownedAstrald = InventoryStore.astraldBalance(inventoryView);
        boolean hasSpace = InventoryStore.canReturnSkillItem(inventoryView, master, cost.amount());
        return new PaidQuote(master, cost.amount(), ownedAstrald, hasSpace);
    }

    private ItemStack paidButton(PaidQuote quote) {
        var lore = new ArrayList<Component>();
        lore.add(Component.text("有償の忘却", NamedTextColor.GOLD, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
        if (quote == null) {
            lore.add(Component.text("返却素材を確認できないため利用不可", NamedTextColor.RED).decoration(TextDecoration.ITALIC, false));
        } else {
            boolean enoughAstrald = quote.ownedAstrald() >= PAID_FORGET_COST;
            lore.add(Component.text("消費: ", NamedTextColor.GRAY)
                    .append(Component.text(PAID_FORGET_COST + " アストラルド", NamedTextColor.YELLOW))
                    .append(Component.text("（所持 " + quote.ownedAstrald() + "）",
                            enoughAstrald ? NamedTextColor.GREEN : NamedTextColor.RED))
                    .decoration(TextDecoration.ITALIC, false));
            var field = quote.itemMaster().get("name");
            Component itemName = field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isString()
                    && !field.getAsString().isBlank()
                    ? COLORS.deserialize(field.getAsString().replace('§', '&'))
                    : messages.component(language, "P_5748");
            lore.add(Component.text("返却: ", NamedTextColor.GRAY)
                    .append(ItemLoreReference.name(quote.itemMaster(), itemName, themedItems, bedrock))
                    .append(Component.text(" ×" + quote.amount() + "（初回習得分）", NamedTextColor.YELLOW))
                    .decoration(TextDecoration.ITALIC, false));
            if (!enoughAstrald) {
                lore.add(Component.text("アストラルドが不足しています", NamedTextColor.RED).decoration(TextDecoration.ITALIC, false));
            }
            if (!quote.hasSpace()) {
                lore.add(Component.text("バッグの空き枠が不足しています", NamedTextColor.RED).decoration(TextDecoration.ITALIC, false));
            }
        }
        lore.add(Component.text("強化素材・装着シジルは返却されません。", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        if (quote != null && quote.available()) {
            lore.add(Component.empty());
            lore.add(Component.text("クリックして有償忘却を実行", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
        }
        return ActionMenu.control(button(Material.GOLD_INGOT, "忘却の代償を払う")
                .withCustomName(Component.text("忘却の代償を払う", NamedTextColor.GOLD, TextDecoration.BOLD))
                .withLore(lore));
    }

    private List<CharacterState.Skill> learnedSkills() {
        return loadout.skills().stream()
                .filter(skill -> skill != null && skill.learnedId() != null)
                .sorted(Comparator
                        .comparing((CharacterState.Skill s) -> allowed.contains(s.id()) ? 0 : 1)
                        .thenComparing(s -> sortName(s.id()), String.CASE_INSENSITIVE_ORDER)
                        .thenComparingInt(CharacterState.Skill::level)
                        .thenComparing(CharacterState.Skill::learnedId))
                .toList();
    }

    private String sortName(String id) {
        var def = definition(id);
        return def == null ? id : def.plainName();
    }

    private SkillDefinition definition(String id) {
        var row = masters.skill(id);
        return row == null ? null : new SkillDefinition(row);
    }

    private ItemStack skillIcon(CharacterState.Skill learned) {
        String id = learned.id();
        var row = masters.skill(id);
        if (row == null) {
            return SkillGuiIcons.skill(id, button(Material.BARRIER, "未登録のスキル"),
                    true, Component.text("スキルの情報を確認できません"), spriteIcons);
        }
        var definition = new SkillDefinition(row);
        int displayLevel = learned.level();
        boolean max = displayLevel >= definition.maxLevel();
        Component name = definition.name()
                .append(Component.text(" Lv." + displayLevel + "/" + definition.maxLevel(),
                        max ? NamedTextColor.GOLD : NamedTextColor.YELLOW));
        if (max) name = name.append(Component.text(" 最大", NamedTextColor.AQUA, TextDecoration.BOLD));

        var lore = new ArrayList<Component>();
        lore.add(Component.text(kindLabel(definition.kind()),
                definition.passive() ? NamedTextColor.AQUA : NamedTextColor.GOLD));
        if (!definition.tags().isEmpty()) {
            lore.add(Component.text("タグ: " + String.join(" / ", definition.tags()), NamedTextColor.DARK_GRAY));
        }

        var resolved = SkillPerformanceLore.resolve(definition, learned, masters::item);
        Component desc = resolved != null ? definition.description(resolved, displayLevel) : definition.description();
        if (!desc.equals(Component.empty())) lore.add(desc.colorIfAbsent(NamedTextColor.GRAY));
        if (resolved != null) {
            lore.addAll(definition.lore(resolved, displayLevel));
            lore.addAll(definition.conditionalLore(resolved, displayLevel, allowed));
        }

        var perf = SkillPerformanceLore.rows(definition, learned, masters::item);
        if (!perf.isEmpty()) {
            lore.add(Component.empty());
            lore.addAll(perf);
        }

        var bound = boundSlotLabels(learned.learnedId().toString());
        if (!bound.isEmpty()) {
            lore.add(Component.empty());
            lore.add(Component.text("設定先: " + String.join(", ", bound), NamedTextColor.GREEN));
        }
        int sigilMax = definition.sigilSlots(displayLevel);
        if (sigilMax > 0 || !learned.sigils().isEmpty()) {
            lore.add(Component.text("シジル枠: " + learned.sigils().size() + " / " + sigilMax, NamedTextColor.LIGHT_PURPLE));
        }

        var item = ItemAppearance.from(row).stack(1, true).withCustomName(name).withLore(lore);
        return SkillGuiIcons.tooltip(
                SkillGuiIcons.skill(id, item, true, useDenial.apply(definition), spriteIcons),
                id, skillTooltips);
    }

    private List<String> boundSlotLabels(String learnedId) {
        var labels = new ArrayList<String>();
        var preset = loadout.selectedPreset();
        if (learnedId.equals(preset.leftClick())) labels.add("左クリック");
        for (int i = 0; i < preset.active().size(); i++) {
            if (learnedId.equals(preset.active().get(i))) labels.add("アクション" + (i + 1));
        }
        for (int i = 0; i < preset.passive().size(); i++) {
            if (learnedId.equals(preset.passive().get(i))) labels.add("パッシブ" + (i + 1));
        }
        return labels;
    }

    private static String kindLabel(SkillDefinition.Kind kind) {
        return switch (kind) {
            case ACTIVE -> "アクティブスキル";
            case PASSIVE -> "パッシブスキル（要セット）";
            case PASSIVE_NO_BIND -> "パッシブスキル（常時発動）";
        };
    }

    private static ItemStack withHint(ItemStack item, String hint, NamedTextColor color) {
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        if (!lore.isEmpty()) lore.add(Component.empty());
        lore.add(Component.text(hint, color).decoration(TextDecoration.ITALIC, false));
        return item.withLore(lore);
    }

    private void pages(ActionMenu menu, int page, int count, IntConsumer move) {
        int total = Math.max(1, Math.ceilDiv(count, PAGE_SIZE));
        page(menu, 45, page - 1, total, false, move);
        var closeButton = styled("close", Material.BARRIER, "閉じる")
                .withCustomName(Component.text("閉じる", NamedTextColor.RED, TextDecoration.BOLD))
                .withLore(Component.text("クリックして画面を閉じます", NamedTextColor.GRAY));
        menu.button(49, ActionMenu.control(closeButton), () -> {
            GuiSound.CLOSE.play(player);
            player.closeInventory();
        });
        page(menu, 53, page + 1, total, true, move);
    }

    private void page(ActionMenu menu, int slot, int index, int total, boolean next, IntConsumer move) {
        String label = next ? "次のページ" : "前のページ";
        boolean enabled = index >= 0 && index < total;
        var icon = paging(label + " " + (index + 1) + " / " + total, "クリック: " + label, next, enabled);
        if (enabled) menu.button(slot, icon, () -> { GuiSound.PAGE.play(player); move.accept(index); });
        else menu.button(slot, icon, () -> GuiSound.DENY.play(player));
    }

    private static ItemStack paging(String label, String hint, boolean next, boolean enabled) {
        var name = enabled ? Component.text(label, NamedTextColor.AQUA)
                : Component.text("これ以上操作できません", NamedTextColor.DARK_GRAY, TextDecoration.BOLD);
        var lore = enabled ? Component.text(hint, NamedTextColor.YELLOW)
                : Component.text("移動できるページがありません", NamedTextColor.DARK_GRAY);
        return ActionMenu.control(InventoryMenusPaperArt.navigation(enabled ? next ? "next" : "previous" : "disabled",
                ItemStack.of(Material.PLAYER_HEAD).withCustomName(name).withLore(lore)));
    }

    private static ItemStack styled(String role, Material material, String label) {
        return InventoryMenusPaperArt.icon(role, button(material, label));
    }

    private static ItemStack fillerPane() {
        return ActionMenu.control(styled("frame", Material.BLACK_STAINED_GLASS_PANE, " "));
    }

    private static void fill(ActionMenu menu) {
        ItemStack pane = fillerPane();
        for (int slot = 0; slot < menu.getSize(); slot++) {
            menu.setItemStack(slot, pane);
        }
    }

    private ActionMenu menu(InventoryType type, String title) {
        return new ActionMenu(type, ChestGuiTitle.plain(Component.text(title)));
    }

    private static ItemStack button(Material material, String label) {
        return ItemStack.of(material).withCustomName(Component.text(label));
    }

    private void show(ActionMenu menu) {
        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu existing
                && existing.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, existing);
            return;
        }
        BedrockInventoryBridge.open(player, menu);
    }
}
