package dev.astralrecord.server.feature.life.pet;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.Entry;
import dev.astralrecord.server.feature.inventory.persistence.InventoryStore.View;
import dev.astralrecord.server.feature.life.pet.PetData.Account;
import dev.astralrecord.server.feature.life.pet.PetData.Cost;
import dev.astralrecord.server.feature.life.pet.PetData.Master;
import dev.astralrecord.server.feature.life.pet.PetData.Pet;
import dev.astralrecord.server.feature.life.pet.PetData.Species;
import dev.astralrecord.server.feature.life.pet.PetFeature.State;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.entity.Player;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 個体の装備、ペット施設での孵化・配合・復活を共通のインベントリ入力で扱う。 */
final class PetMenus {
    private static final int PAGE_SIZE = 27;

    private enum Mode {
        BAG("pet_equipment_title", Material.SADDLE, ""),
        HATCH("pet_tab_hatch", Material.EGG, "pet_execute_hatch"),
        BREED("pet_tab_breed", Material.WHEAT, "pet_execute_breed"),
        REVIVE("pet_tab_revive", Material.GHAST_TEAR, "pet_execute_revive");

        final String label;
        final Material icon;
        final String action;

        Mode(String label, Material icon, String action) {
            this.label = label;
            this.icon = icon;
            this.action = action;
        }
    }

    private final PetFeature feature;
    private final Consumer<Player> returnToEquipment;

    PetMenus(PetFeature feature, Consumer<Player> returnToEquipment) {
        this.feature = feature;
        this.returnToEquipment = returnToEquipment;
    }

    void bag(Player player, State state, Account data) {
        open(player, state, data, new Screen(Mode.BAG, null, () -> true, false));
    }

    void facility(Player player, State state, Account data, UUID orbEntry, BooleanSupplier nearby, boolean admin) {
        open(player, state, data, new Screen(orbEntry == null ? Mode.HATCH : Mode.REVIVE, orbEntry, nearby, admin));
    }

    private void open(Player player, State state, Account data, Screen screen) {
        state.screen = screen;
        if (!render(player, state, data, screen)) state.screen = null;
        else GuiSound.OPEN.play(player);
    }

    void refresh(Player player, State state, Account data) {
        Screen screen = state.screen;
        if (screen == null) return;
        if (!current(player, state, screen)) {
            state.screen = null;
        } else {
            render(player, state, data, screen);
        }
    }

    private boolean current(Player player, State state, Screen screen) {
        return state.screen == screen && feature.current(player, state) != null
                && screen.menu != null && screen.menu == BedrockInventoryBridge.page(player.getOpenInventory());
    }

    private boolean render(Player player, State state, Account data, Screen screen) {
        PetFeature.Access access = feature.current(player, state);
        if (access == null) return false;
        View inventory = access.inventory();
        Master master = data.master();
        var candidates = candidates(data, inventory, screen.mode);
        clearMissing(candidates, screen);
        List<Pet> visible = candidates.stream().filter(pet -> !screen.chosen(pet.id())).toList();
        int pages = Math.max(1, (visible.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        screen.page = Math.clamp(screen.page, 0, pages - 1);
        String title = screen.mode == Mode.BAG ? "pet_equipment_title"
                : screen.orbEntry == null ? "pet_facility_title" : "pet_revive_title";
        var menu = new ActionMenu(InventoryType.CHEST_6_ROW, label(player, title));
        screen.render++;
        if (screen.mode == Mode.BAG) {
            Pet equipped = data.equipped(inventory);
            if (equipped == null) menu.setItemStack(4, item(Material.SADDLE, label(player, "pet_current_empty"), List.of()));
            else button(player, state, screen, menu, 4, profile(player, master, equipped, "pet_unequip"),
                    () -> {
                        if (current(player, state, screen)) {
                            GuiSound.SELECT.play(player);
                            feature.equip(player, state, null, true);
                        }
                    });
        } else if (screen.orbEntry == null) {
            facilityTab(player, state, screen, menu, Mode.HATCH, 0);
            facilityTab(player, state, screen, menu, Mode.BREED, 1);
            facilityTab(player, state, screen, menu, Mode.REVIVE, 2);
        }
        menu.setItemStack(8, item(Material.PAPER, label(player, "pet_page", "page", screen.page + 1, "pages", pages), List.of()));
        for (int i = screen.page * PAGE_SIZE; i < Math.min(visible.size(), (screen.page + 1) * PAGE_SIZE); i++) {
            Pet pet = visible.get(i);
            button(player, state, screen, menu, 9 + i % PAGE_SIZE, profile(player, master, pet, screen.mode == Mode.BAG ? "pet_equip" : "pet_selection"),
                    () -> choose(player, state, screen, pet));
        }
        if (candidates.isEmpty()) {
            menu.setItemStack(22, InventoryMenusPaperArt.icon("unset", item(Material.GRAY_DYE,
                    label(player, screen.mode == Mode.BAG ? "pet_bag_empty" : "pet_facility_empty"), List.of())));
        }
        var panel = InventoryMenusPaperArt.icon("panel",
                item(Material.GRAY_STAINED_GLASS_PANE, Component.space(), List.of()));
        for (int slot = 45; slot < 54; slot++) menu.setItemStack(slot, panel);
        if (screen.mode != Mode.BAG) renderFacility(player, state, screen, data, inventory, menu);
        pageButton(player, state, screen, menu, 45, "previous", screen.page > 0, -1);
        pageButton(player, state, screen, menu, 53, "next", screen.page + 1 < pages, 1);
        var exit = screen.mode == Mode.BAG
                ? InventoryMenusPaperArt.navigation("back", item(Material.NETHERITE_CHESTPLATE,
                        label(player, "pet_back").color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD),
                        List.of(label(player, "gui_back_help"))))
                : InventoryMenusPaperArt.icon("close", item(Material.BARRIER,
                        label(player, "pet_close").color(NamedTextColor.RED).decorate(TextDecoration.BOLD),
                        List.of(label(player, "gui_close_help"))));
        button(player, state, screen, menu, 49, exit,
                () -> {
                    if (!current(player, state, screen)) return;
                    state.screen = null;
                    if (screen.mode == Mode.BAG) {
                        GuiSound.SELECT.play(player);
                        returnToEquipment.accept(player);
                    } else {
                        GuiSound.CLOSE.play(player);
                        player.closeInventory();
                    }
                });
        if (screen.menu != null && current(player, state, screen) && !BedrockInventoryBridge.isBedrock(player)) {
            return screen.menu.refreshFrom(menu);
        }
        if (BedrockInventoryBridge.open(player, menu) == null) return false;
        screen.menu = menu;
        return true;
    }

    private void pageButton(Player player, State state, Screen screen, ActionMenu menu,
                            int slot, String role, boolean enabled, int direction) {
        var base = enabled
                ? item(Material.PLAYER_HEAD, label(player, "pet_" + role)
                        .color(NamedTextColor.WHITE).decorate(TextDecoration.BOLD), List.of())
                : item(Material.PLAYER_HEAD, label(player, "gui_page_disabled"),
                        List.of(label(player, "gui_page_disabled_help")));
        var icon = InventoryMenusPaperArt.navigation(enabled ? role : "disabled", base);
        if (enabled) button(player, state, screen, menu, slot, icon, () -> page(player, state, screen, direction));
        else menu.setItemStack(slot, icon);
    }

    private void button(Player player, State state, Screen screen, ActionMenu menu,
                        int slot, ItemStack item, Runnable action) {
        long render = screen.render;
        menu.button(slot, item, () -> feature.onTick(player, state, () -> {
            if (screen.render == render && current(player, state, screen)) action.run();
        }));
    }

    private static List<Pet> candidates(Account data, View inventory, Mode mode) {
        List<Pet> bag = data.bag(inventory);
        return switch (mode) {
            case BAG, BREED -> bag.stream().filter(pet -> !pet.egg()).toList();
            case HATCH -> bag.stream().filter(Pet::egg).toList();
            case REVIVE -> {
                var dead = new ArrayList<>(bag.stream().filter(Pet::dead).toList());
                Pet equipped = data.equipped(inventory);
                if (equipped != null && equipped.dead()) dead.add(equipped);
                yield List.copyOf(dead);
            }
        };
    }

    private static void clearMissing(List<Pet> candidates, Screen screen) {
        if (screen.target != null && candidates.stream().noneMatch(pet -> pet.id().equals(screen.target))) screen.target = null;
        if (screen.male != null && candidates.stream().noneMatch(pet -> pet.id().equals(screen.male))) screen.male = null;
        if (screen.female != null && candidates.stream().noneMatch(pet -> pet.id().equals(screen.female))) screen.female = null;
    }

    private void facilityTab(Player player, State state, Screen screen, ActionMenu menu, Mode mode, int slot) {
        var tab = item(mode.icon, label(player, mode.label), List.of());
        if (screen.mode == mode) menu.setItemStack(slot, tab);
        else button(player, state, screen, menu, slot, tab, () -> {
            if (!current(player, state, screen)) return;
            GuiSound.SELECT.play(player);
            screen.mode = mode;
            screen.page = 0;
            screen.target = screen.male = screen.female = null;
            render(player, state, state.data, screen);
        });
    }

    private void page(Player player, State state, Screen screen, int direction) {
        if (!current(player, state, screen)) return;
        GuiSound.PAGE.play(player);
        screen.page += direction;
        render(player, state, state.data, screen);
    }

    private void choose(Player player, State state, Screen screen, Pet pet) {
        if (!current(player, state, screen)) return;
        if (screen.mode == Mode.BAG) {
            GuiSound.SELECT.play(player);
            feature.equip(player, state, pet, true);
            return;
        }
        if (screen.mode == Mode.BREED) {
            if ("MALE".equals(pet.sex())) screen.male = pet.id();
            else if ("FEMALE".equals(pet.sex())) screen.female = pet.id();
            else {
                GuiSound.DENY.play(player);
                feature.tell(player, "P_9609");
                return;
            }
        } else {
            screen.target = pet.id();
        }
        GuiSound.SELECT.play(player);
        render(player, state, state.data, screen);
    }

    private void renderFacility(Player player, State state, Screen screen, Account data, View inventory, ActionMenu menu) {
        Master master = data.master();
        List<Component> instructions = new ArrayList<>();
        List<Cost> costs = List.of();
        switch (screen.mode) {
            case HATCH -> {
                Pet pet = lookup(data, screen.target);
                choice(player, state, screen, menu, 36, pet, "pet_select_target", () -> screen.target = null);
                Species species = pet == null ? null : master.species().get(pet.species());
                if (species != null) costs = species.hatchMaterials();
            }
            case BREED -> {
                choice(player, state, screen, menu, 47, lookup(data, screen.male), "pet_select_male", () -> screen.male = null);
                choice(player, state, screen, menu, 48, lookup(data, screen.female), "pet_select_female", () -> screen.female = null);
                instructions.add(label(player, "pet_breed_level", "level", master.breedMinLevel()));
                costs = master.breedMaterials();
            }
            case REVIVE -> {
                choice(player, state, screen, menu, 36, lookup(data, screen.target), "pet_select_target", () -> screen.target = null);
                if (screen.orbEntry == null) costs = master.reviveMaterials();
                else instructions.add(label(player, "pet_orb_cost"));
            }
            case BAG -> throw new IllegalArgumentException("バッグの画面です。");
        }
        for (Cost cost : costs) {
            long owned = inventory.entries().stream().filter(row -> "BAG".equals(row.container()))
                    .filter(row -> row.instanceId() == null && cost.itemId().equals(row.itemId()))
                    .mapToLong(Entry::quantity).sum();
            String material = feature.uiOr(player, "pet_material_" + cost.itemId(), cost.itemId());
            instructions.add(label(player, "pet_material_count", "material", material, "owned", owned, "required", cost.amount())
                    .color(owned < cost.amount() ? NamedTextColor.RED : NamedTextColor.GRAY));
        }
        int actionSlot = switch (screen.mode) {
            case HATCH -> 50;
            case BREED -> 51;
            case REVIVE -> 52;
            case BAG -> throw new IllegalArgumentException("バッグの画面です。");
        };
        boolean unset = screen.mode == Mode.HATCH && screen.target == null;
        ItemStack actionItem = item(unset ? Material.GRAY_DYE : screen.mode.icon, label(player, screen.mode.action), instructions);
        if (unset) actionItem = InventoryMenusPaperArt.icon("unset", actionItem);
        button(player, state, screen, menu, actionSlot, actionItem, () -> operate(player, state, screen));
    }

    private void choice(Player player, State state, Screen screen, ActionMenu menu, int slot, Pet pet,
                        String empty, Runnable clear) {
        if (pet == null) {
            menu.setItemStack(slot, InventoryMenusPaperArt.icon("unset", item(Material.GRAY_DYE, label(player, empty), List.of())));
            return;
        }
        button(player, state, screen, menu, slot, profile(player, state.data.master(), pet, "pet_clear_target"), () -> {
            if (!current(player, state, screen)) return;
            GuiSound.SELECT.play(player);
            clear.run();
            render(player, state, state.data, screen);
        });
    }

    private void operate(Player player, State state, Screen screen) {
        if (!current(player, state, screen)) return;
        Mode action = screen.mode;
        UUID target = screen.target, male = screen.male, female = screen.female;
        Runnable submit = () -> {
            if (!current(player, state, screen) || action != screen.mode || !java.util.Objects.equals(target, screen.target)
                    || !java.util.Objects.equals(male, screen.male) || !java.util.Objects.equals(female, screen.female)) return;
            if (!screen.nearby.getAsBoolean()) {
                GuiSound.DENY.play(player);
                feature.tell(player, "P_9602");
                return;
            }
            sendFacility(player, state, screen, action, target, male, female);
        };
        if (screen.admin) feature.withPermission(player, state, submit);
        else submit.run();
    }

    private void sendFacility(Player player, State state, Screen screen, Mode action, UUID target, UUID male, UUID female) {
        PetFeature.Access access = feature.current(player, state);
        if (access == null || state.data == null) return;
        View view = access.inventory();
        Account data = state.data;
        var required = new HashSet<UUID>();
        var body = new JsonObject();
        String suffix;
        if (screen.orbEntry == null) body.addProperty("facilityId", data.master().facilityId());
        switch (action) {
            case HATCH -> {
                if (target == null) {
                    GuiSound.DENY.play(player);
                    feature.tell(player, "P_9620");
                    return;
                }
                Pet pet = lookup(data, target);
                Entry egg = data.bagRow(view, pet);
                if (egg == null || !pet.egg()) {
                    GuiSound.DENY.play(player);
                    feature.tell(player, "P_9615");
                    return;
                }
                suffix = "/" + target + "/hatch";
                required.add(egg.id());
            }
            case BREED -> {
                Pet father = lookup(data, male), mother = lookup(data, female);
                if (father == null || mother == null || !father.species().equals(mother.species())) {
                    GuiSound.DENY.play(player);
                    feature.tell(player, "P_9609");
                    return;
                }
                Entry maleRow = data.bagRow(view, father), femaleRow = data.bagRow(view, mother);
                if (maleRow == null || femaleRow == null) {
                    GuiSound.DENY.play(player);
                    feature.tell(player, "P_9607");
                    return;
                }
                body.addProperty("maleId", male.toString());
                body.addProperty("femaleId", female.toString());
                suffix = "/breed";
                required.add(maleRow.id());
                required.add(femaleRow.id());
            }
            case REVIVE -> {
                if (target == null) {
                    GuiSound.DENY.play(player);
                    feature.tell(player, "P_9621");
                    return;
                }
                Pet pet = lookup(data, target);
                Entry selected = data.bagRow(view, pet);
                if (selected == null && (pet == null || !pet.equals(data.equipped(view)))) {
                    GuiSound.DENY.play(player);
                    feature.tell(player, "P_9615");
                    return;
                }
                if (!pet.dead()) {
                    GuiSound.DENY.play(player);
                    feature.tell(player, "P_9613");
                    return;
                }
                if (selected != null) required.add(selected.id());
                if (screen.orbEntry != null) {
                    if (!PetFeature.validOrb(view.row(screen.orbEntry), data.master())) {
                        GuiSound.DENY.play(player);
                        feature.tell(player, "P_9614");
                        return;
                    }
                    body.addProperty("orbInventoryEntryId", screen.orbEntry.toString());
                    required.add(screen.orbEntry);
                }
                suffix = "/" + target + "/revive";
            }
            default -> throw new IllegalArgumentException("ペット施設の操作ではありません。");
        }
        GuiSound.CONFIRM.play(player);
        feature.submit(player, state, "POST", suffix, body, true, Set.copyOf(required), "P_9601", null);
    }

    ItemStack profile(Player player, Master master, Pet pet, String action) {
        Species species = master.species().get(pet.species());
        Material icon = pet.egg() ? Material.EGG : species == null ? Material.SADDLE : species.icon();
        Component title = pet.egg() ? label(player, "pet_egg_name", "species", species == null ? pet.species() : species.name())
                : Component.text(pet.title(master));
        List<Component> lore = new ArrayList<>();
        if (!pet.egg()) {
            lore.add(label(player, "pet_profile_level", "level", pet.level()));
            var progress = master.experience().progress(pet.level(), pet.experience(), master.maxLevel());
            if (progress != null) {
                if (progress.maxed()) lore.add(label(player, "pet_profile_exp_max").color(NamedTextColor.GOLD));
                else lore.add(label(player, "pet_profile_exp", "current", progress.current(),
                        "required", progress.required()).color(NamedTextColor.AQUA));
            }
            if (pet.dead()) lore.add(label(player, "pet_profile_dead").color(NamedTextColor.RED));
            else lore.add(label(player, "pet_profile_hp", "hp", Math.round(pet.health() * 100)));
            if ("MALE".equals(pet.sex())) lore.add(label(player, "pet_profile_male"));
            if ("FEMALE".equals(pet.sex())) lore.add(label(player, "pet_profile_female"));
        }
        lore.add(label(player, action).color(NamedTextColor.GREEN));
        return item(icon, title, lore);
    }

    private Component label(Player player, String key, Object... pairs) {
        return Component.text(feature.ui(player, key, pairs));
    }

    private static Pet lookup(Account data, UUID id) { return id == null ? null : data.pets().get(id); }

    private static ItemStack item(Material material, Component title, List<Component> lore) {
        return ActionMenu.control(ItemStack.of(material).withCustomName(title).withLore(lore));
    }

    static final class Screen {
        final UUID orbEntry;
        final BooleanSupplier nearby;
        final boolean admin;
        Mode mode;
        int page;
        long render;
        UUID target;
        UUID male;
        UUID female;
        ActionMenu menu;

        Screen(Mode mode, UUID orbEntry, BooleanSupplier nearby, boolean admin) {
            this.mode = mode;
            this.orbEntry = orbEntry;
            this.nearby = nearby;
            this.admin = admin;
        }

        boolean chosen(UUID id) { return id.equals(target) || id.equals(male) || id.equals(female); }
    }
}
