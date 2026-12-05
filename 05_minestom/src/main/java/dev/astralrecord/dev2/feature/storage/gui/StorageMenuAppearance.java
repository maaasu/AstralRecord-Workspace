package dev.astralrecord.dev2.feature.storage.gui;

import com.google.gson.JsonObject;
import dev.astralrecord.dev2.shared.item.ItemAppearance;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;

final class StorageMenuAppearance {
    private static final Key FONT = Key.key("astralrecord:gui");
    private static final LegacyComponentSerializer COLORS = LegacyComponentSerializer.legacyAmpersand();
    private static final String GUI_RESOURCE = "/dev/astralrecord/dev2/feature/inventory/gui/";
    // バッグ・装備と同じJAR内の台帳を参照する。
    private static final Map<String, String> MODELS = table("inventory-menu-icons.tsv", true);
    private static final Map<String, String> HEADS = table("inventory-navigation-heads.tsv", false);

    private StorageMenuAppearance() {}

    enum Cue {
        OPEN("open", "block.chest.open", 0.6f, 1.28f),
        SELECT("select", "ui.button.click", 0.6f, 1.4f),
        PAGE("page", "item.book.page_turn", 0.55f, 1.3f),
        DENY("deny", "block.note_block.bass", 0.5f, 0.7f),
        DUMMY("dummy", "block.note_block.hat", 0.28f, 0.85f),
        CLOSE("close", "block.chest.close", 0.6f, 1.16f);

        private final Key packSound, vanillaSound;
        private final float volume, pitch;

        Cue(String path, String fallback, float volume, float pitch) {
            packSound = Key.key("astralrecord", "gui." + path);
            vanillaSound = Key.key("minecraft", fallback);
            this.volume = volume;
            this.pitch = pitch;
        }

        void play(Player player, boolean packReady) {
            player.playSound(Sound.sound(packReady ? packSound : vanillaSound,
                    Sound.Source.PLAYER, volume, packReady ? 1.0f : pitch));
        }
    }

    static Component title(String text, NamedTextColor color, boolean packReady) {
        if (!packReady) return Component.text(text, color);
        Component panel = Component.text("\uea00\uea15\uea01", NamedTextColor.WHITE).font(FONT)
                .decoration(TextDecoration.BOLD, false).decoration(TextDecoration.ITALIC, false);
        return panel.append(Component.text(text, TextColor.color(0xf7dea0)).font(Key.key("minecraft:default")));
    }

    static Component text(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    static ItemStack control(Material material, String name, NamedTextColor color, Component... lore) {
        return ItemAppearance.hideVanillaTooltip(ItemStack.of(material).withCustomName(text(name, color)).withLore(lore));
    }

    static ItemStack themed(String role, ItemStack item) {
        String model = MODELS.get(role + "/" + item.material().key().asString());
        if (model == null) return item;
        var data = new CustomModelData(List.of(Float.parseFloat(model)), List.of(), List.of(), List.of());
        if (item.material() == Material.PLAYER_HEAD && HEADS.containsKey(role)) {
            var appearance = new ItemAppearance("PLAYER_HEAD", HEADS.get(role), 64, 0, false,
                    null, null, null);
            var profile = appearance.stack(1, false).get(DataComponents.PROFILE);
            if (profile != null) item = item.with(DataComponents.PROFILE, profile);
        }
        return item.with(DataComponents.CUSTOM_MODEL_DATA, data);
    }

    static ItemStack storedItem(StorageMenuLayout.Row row, JsonObject instance, boolean javaPack, boolean bedrock,
                                Function<String, JsonObject> items) {
        var entry = row.entry();
        String name = StorageMenuLayout.text(row.master(), "name", entry.itemId());
        var item = ItemAppearance.displayStack(row.master(), entry.itemId(), name, entry.quantity(),
                entry.instanceId() != null, javaPack, bedrock, instance, items);
        var lore = new ArrayList<>(item.get(DataComponents.LORE, List.of()));
        lore.add(text("スタック: " + entry.quantity(), NamedTextColor.GRAY));
        lore.add(text("獲得: " + row.acquiredLabel(), NamedTextColor.DARK_GRAY));
        return item.withLore(lore);
    }

    static Component itemName(StorageMenuLayout.Row row) {
        return colored(StorageMenuLayout.text(row.master(), "name", row.entry().itemId()));
    }

    private static Component colored(String value) {
        return COLORS.deserialize(value.replace('§', '&')).decoration(TextDecoration.ITALIC, false);
    }

    private static Map<String, String> table(String file, boolean models) {
        Map<String, String> entries = new HashMap<>();
        try (var reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(StorageMenuAppearance.class.getResourceAsStream(GUI_RESOURCE + file), file),
                StandardCharsets.UTF_8))) {
            for (String line : reader.lines().toList()) {
                String[] columns = line.split("\t");
                String key = models ? columns[0] + "/" + columns[1] : columns[0];
                entries.put(key, columns[models ? 2 : 1]);
            }
        } catch (IOException failure) {
            throw new IllegalStateException(file, failure);
        }
        return Map.copyOf(entries);
    }
}
