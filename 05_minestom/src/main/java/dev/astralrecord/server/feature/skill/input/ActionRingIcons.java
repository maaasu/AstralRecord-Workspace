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
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

/** リソースパックと共有するスキルアイコン台帳。動的マニフェスト更新時に再起動なしで差し替わる。 */
public final class ActionRingIcons {
    private static final int MODEL_DATA_BASE = 920_000;
    private static final AtomicReference<Catalog> CATALOG = new AtomicReference<>(loadInitial());

    private ActionRingIcons() {}

    private record Catalog(Map<String, Integer> sprites, String revision, String bedrockRevision) {}

    /** DynamicResourcePackService から最新の action-ring-icons マップを即時反映する（ベースパック検証用の版ハッシュは維持する）。 */
    public static void updateDynamic(Map<String, Integer> dynamicSprites) {
        if (dynamicSprites == null || dynamicSprites.isEmpty()) return;
        var sorted = new TreeMap<String, Integer>(dynamicSprites);
        CATALOG.updateAndGet(current -> new Catalog(Map.copyOf(sorted), current.revision(), current.bedrockRevision()));
    }

    static int sprite(String id) {
        return id == null ? 0 : CATALOG.get().sprites().getOrDefault(id, 0);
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
        return CATALOG.get().revision();
    }

    /** 統合版のスキル絵とリングが共有する配布台帳の版。 */
    public static String bedrockRevision() {
        return CATALOG.get().bedrockRevision();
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

    private static Catalog loadInitial() {
        try (var resource = ActionRingIcons.class.getResourceAsStream("action-ring-icons.json")) {
            if (resource == null) return buildCatalog(Map.of(), "{}");
            String json = new String(resource.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
            var sprites = new HashMap<String, Integer>();
            JsonParser.parseString(json).getAsJsonObject().entrySet().forEach(
                    entry -> sprites.put(entry.getKey(), entry.getValue().getAsInt()));
            return buildCatalog(Map.copyOf(sprites), json);
        } catch (IOException e) {
            return buildCatalog(Map.of(), "{}");
        }
    }

    private static Catalog buildCatalog(Map<String, Integer> sprites, String canonicalJson) {
        try {
            var sha256 = MessageDigest.getInstance("SHA-256");
            String revision = HexFormat.of().formatHex(sha256.digest(
                    ("action-ring-hud-v2\n" + canonicalJson).getBytes(StandardCharsets.UTF_8)));
            String bedrockRevision = HexFormat.of().formatHex(sha256.digest(
                    ("action-ring-hud-bedrock-v3\n" + canonicalJson).getBytes(StandardCharsets.UTF_8)));
            return new Catalog(sprites, revision, bedrockRevision);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
