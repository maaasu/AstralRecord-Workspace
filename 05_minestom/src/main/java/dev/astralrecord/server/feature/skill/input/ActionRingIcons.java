package dev.astralrecord.server.feature.skill.input;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** Paper と配布パックが共有するスプライト台帳。 */
public final class ActionRingIcons {
    private static final int MODEL_DATA_BASE = 920_000;
    private static final Catalog CATALOG = load();

    private ActionRingIcons() {}

    private record Catalog(Map<String, Integer> sprites, String revision, String bedrockRevision) {}

    static int sprite(String id) {
        return id == null ? 0 : CATALOG.sprites().getOrDefault(id, 0);
    }

    /** リングとスキル管理画面で同じスプライトを使う。 */
    public static ItemStack apply(ItemStack fallback, String skillId) {
        int sprite = sprite(skillId);
        return sprite == 0 ? fallback : fallback.builder().material(Material.PAPER)
                .set(net.minestom.server.component.DataComponents.ITEM_MODEL, Material.PAPER.key().asString())
                .build()
                .withCustomModelData(List.of((float) (MODEL_DATA_BASE + sprite)),
                        List.of(), List.of(), List.of());
    }

    static String revision() {
        return CATALOG.revision();
    }

    /** 統合版のスキル絵とリングが共有する配布台帳の版。 */
    public static String bedrockRevision() {
        return CATALOG.bedrockRevision();
    }

    public static String tooltipGlyph(String skillId) {
        int sprite = sprite(skillId);
        return sprite == 0 ? null : Character.toString(0xE800 + sprite);
    }

    static ItemStack icon(ActionRing.Slot slot) {
        if (slot.binding() == null) return ItemStack.AIR;
        int sprite = sprite(slot.skillId());
        ItemStack icon = ItemStack.of(sprite == 0 ? slot.material() : Material.PAPER)
                .withCustomName(slot.name().decoration(TextDecoration.ITALIC, false));
        return sprite == 0 ? icon : icon.withCustomModelData(
                List.of((float) (MODEL_DATA_BASE + sprite)), List.of(), List.of(), List.of());
    }

    private static Catalog load() {
        try (var resource = ActionRingIcons.class.getResourceAsStream("action-ring-icons.json")) {
            if (resource == null) throw new IOException("アクションリングのアイコン台帳がありません");
            String json = new String(resource.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            var sprites = new HashMap<String, Integer>();
            JsonParser.parseString(json).getAsJsonObject().entrySet().forEach(
                    entry -> sprites.put(entry.getKey(), entry.getValue().getAsInt()));
            var sha256 = MessageDigest.getInstance("SHA-256");
            String revision = HexFormat.of().formatHex(sha256.digest(
                    ("action-ring-hud-v2\n" + json).getBytes(StandardCharsets.UTF_8)));
            String bedrockRevision = HexFormat.of().formatHex(sha256.digest(
                    ("action-ring-hud-bedrock-v3\n" + json).getBytes(StandardCharsets.UTF_8)));
            return new Catalog(Map.copyOf(sprites), revision, bedrockRevision);
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("アクションリングのアイコン台帳を読み込めません", e);
        }
    }
}
