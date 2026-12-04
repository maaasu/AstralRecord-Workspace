package dev.astralrecord.dev2.feature.mail;

import dev.astralrecord.dev2.shared.item.ItemAppearance;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** 共通パックの既存モデル番号と、パック未適用時のヘッドをバッグ画面と共用する。 */
final class MailNavigation {
    private static final String ASSETS = "/dev/astralrecord/dev2/feature/inventory/gui/";
    private final Map<String, ItemAppearance> icons;

    MailNavigation() throws IOException {
        var textures = new HashMap<String, String>();
        try (var reader = reader("inventory-navigation-heads.tsv")) {
            for (String line; (line = reader.readLine()) != null;) {
                var row = line.split("\t");
                if (row.length == 2) textures.put(row[0], row[1]);
            }
        }
        var loaded = new HashMap<String, ItemAppearance>();
        try (var reader = reader("inventory-menu-icons.tsv")) {
            for (String line; (line = reader.readLine()) != null;) {
                var row = line.split("\t");
                if (row.length < 3 || !"minecraft:player_head".equals(row[1]) || !textures.containsKey(row[0])) {
                    continue;
                }
                var appearance = new ItemAppearance(row[1], textures.get(row[0]), 0,
                        Integer.parseInt(row[2]), false, null, null, null);
                loaded.put(row[0], appearance);
            }
        }
        icons = Map.copyOf(loaded);
    }

    ItemStack icon(String role, Component name) {
        ItemAppearance appearance = icons.get(role);
        ItemStack base = appearance == null ? ItemStack.of(Material.ARROW) : appearance.stack(1, false);
        return base.withCustomName(name);
    }

    private static BufferedReader reader(String name) throws IOException {
        var stream = MailNavigation.class.getResourceAsStream(ASSETS + name);
        if (stream == null) throw new IOException("ナビゲーション画像定義が見つかりません　" + name);
        return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    }
}
