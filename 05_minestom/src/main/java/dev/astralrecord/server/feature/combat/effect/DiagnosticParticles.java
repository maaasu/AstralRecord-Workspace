package dev.astralrecord.server.feature.combat.effect;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.particle.Particle;

/** 管理コマンドで確認できる標準粒子と Paper から引き継いだ粒子定義を提供する。 */
public final class DiagnosticParticles {
    private static final String CUSTOM_DEFINITIONS = "diagnostic-particles.json";
    private static final Map<String, Definition> DEFINITIONS = loadDefinitions();
    private static final List<String> IDS = DEFINITIONS.keySet().stream().sorted().toList();

    private DiagnosticParticles() {}

    public record Definition(String id, Particle particle, float speed, boolean hideForBedrock) {}

    /** Paper と同じ表記ゆれを受け付け、補完で提示する ID の定義を返す。 */
    public static Definition find(String input) {
        if (input == null) return null;
        String id = input.trim().replace(' ', '_').replace('-', '_').toLowerCase(Locale.ROOT);
        return DEFINITIONS.get(id);
    }

    public static List<String> ids() {
        return IDS;
    }

    private static Map<String, Definition> loadDefinitions() {
        Map<String, Definition> definitions = new HashMap<>();
        for (Particle particle : Particle.values()) {
            if (particle instanceof Particle.Simple) {
                String id = particle.key().value();
                definitions.put(id, new Definition(id, particle, 0, false));
            }
        }

        try (var reader = new InputStreamReader(Objects.requireNonNull(
                DiagnosticParticles.class.getResourceAsStream(CUSTOM_DEFINITIONS), CUSTOM_DEFINITIONS),
                StandardCharsets.UTF_8)) {
            JsonObject custom = JsonParser.parseReader(reader).getAsJsonObject();
            for (var entry : custom.entrySet()) {
                String id = entry.getKey();
                JsonObject data = entry.getValue().getAsJsonObject();
                Particle particle = readParticle(data);
                float speed = data.has("speed") ? data.get("speed").getAsFloat() : 0;
                boolean hideForBedrock = data.has("hideForBedrock") && data.get("hideForBedrock").getAsBoolean();
                definitions.put(id, new Definition(id, particle, speed, hideForBedrock));
            }
        } catch (IOException failure) {
            throw new ExceptionInInitializerError(failure);
        }
        return Map.copyOf(definitions);
    }

    private static Particle readParticle(JsonObject data) {
        String name = data.get("particle").getAsString();
        Particle particle = Objects.requireNonNull(Particle.fromKey(name), name);
        return switch (particle) {
            case Particle.Simple simple -> simple;
            case Particle.Dust dust ->
                    dust.withProperties(color(data, "color"), data.get("scale").getAsFloat());
            case Particle.DustColorTransition dust ->
                    dust.withProperties(color(data, "color"), color(data, "transitionColor"),
                            data.get("scale").getAsFloat());
            case Particle.Flash flash -> flash.withColor(255, color(data, "color"));
            case Particle.Block block -> block.withBlock(Block.fromKey(data.get("block").getAsString()));
            case Particle.Item item -> item.withItem(ItemStack.of(Material.fromKey(data.get("item").getAsString())));
            default -> throw new IllegalArgumentException("Unsupported diagnostic particle: " + name);
        };
    }

    private static TextColor color(JsonObject data, String name) {
        String value = data.get(name).getAsString();
        return Objects.requireNonNull(TextColor.fromHexString(value), value);
    }
}
