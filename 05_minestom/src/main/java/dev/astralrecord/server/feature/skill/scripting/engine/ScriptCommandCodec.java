package dev.astralrecord.server.feature.skill.scripting.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.particle.Particle;

/** TypeScript コンテンツスクリプトとの JSON スナップショット／コマンド変換。 */
public final class ScriptCommandCodec {
    private ScriptCommandCodec() {}

    public static JsonObject vecToJson(Vec vec) {
        var obj = new JsonObject();
        obj.addProperty("x", vec.x());
        obj.addProperty("y", vec.y());
        obj.addProperty("z", vec.z());
        return obj;
    }

    public static Vec jsonToVec(JsonElement element, Vec fallback) {
        if (!(element instanceof JsonObject obj)) return fallback;
        double fx = fallback != null ? fallback.x() : 0.0;
        double fy = fallback != null ? fallback.y() : 0.0;
        double fz = fallback != null ? fallback.z() : 0.0;
        double x = number(obj, "x", fx);
        double y = number(obj, "y", fy);
        double z = number(obj, "z", fz);
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return fallback;
        return new Vec(x, y, z);
    }

    public static JsonObject entitySnapshot(LivingEntity entity, Vec referenceOrigin) {
        Pos pos = entity.getPosition();
        Vec feet = pos.asVec();
        Vec eye = feet.add(0, entity.getEyeHeight(), 0);
        Vec dir = pos.direction();
        double health = entity instanceof CombatMob mob ? mob.currentHealth() : entity.getHealth();
        double maxHealth = entity instanceof CombatMob mob
                ? mob.maximumHealth()
                : entity.getAttributeValue(Attribute.MAX_HEALTH);
        String name = entity instanceof Player player
                ? player.getUsername()
                : entity.getCustomName() != null
                        ? PlainTextComponentSerializer.plainText().serialize(entity.getCustomName())
                        : entity.getEntityType().name();

        var obj = new JsonObject();
        obj.addProperty("id", entity.getUuid().toString());
        obj.addProperty("name", name);
        obj.add("position", vecToJson(feet));
        obj.add("eyePosition", vecToJson(eye));
        obj.add("direction", vecToJson(dir));
        obj.addProperty("health", health);
        obj.addProperty("maxHealth", maxHealth);
        if (referenceOrigin != null) {
            obj.addProperty("distance", feet.distance(referenceOrigin));
        }
        return obj;
    }

    public static String string(JsonObject obj, String key, String fallback) {
        if (obj == null || !obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        return el.isJsonPrimitive() && el.getAsJsonPrimitive().isString() ? el.getAsString() : fallback;
    }

    public static double number(JsonObject obj, String key, double fallback) {
        if (obj == null || !obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        if (!el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return fallback;
        double value = el.getAsDouble();
        return Double.isFinite(value) ? value : fallback;
    }

    public static int integer(JsonObject obj, String key, int fallback) {
        double value = number(obj, key, fallback);
        return (int) Math.clamp(Math.round(value), Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    public static boolean bool(JsonObject obj, String key, boolean fallback) {
        if (obj == null || !obj.has(key)) return fallback;
        JsonElement el = obj.get(key);
        return el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean() ? el.getAsBoolean() : fallback;
    }

    public static JsonObject object(JsonObject obj, String key) {
        if (obj == null || !obj.has(key)) return new JsonObject();
        JsonElement el = obj.get(key);
        return el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
    }

    public static JsonArray array(JsonObject obj, String key) {
        if (obj == null || !obj.has(key)) return new JsonArray();
        JsonElement el = obj.get(key);
        return el.isJsonArray() ? el.getAsJsonArray() : new JsonArray();
    }

    public static SkillDamage.Attack parseAttack(String raw) {
        if (raw == null) return SkillDamage.Attack.MAGIC;
        return switch (raw.toUpperCase(Locale.ROOT)) {
            case "MELEE" -> SkillDamage.Attack.MELEE;
            case "RANGED" -> SkillDamage.Attack.RANGED;
            default -> SkillDamage.Attack.MAGIC;
        };
    }

    public static SkillDamage.Element parseElement(String raw) {
        if (raw == null || raw.isBlank()) return SkillDamage.Element.NONE;
        try {
            return SkillDamage.Element.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return SkillDamage.Element.NONE;
        }
    }

    public static SkillConditions.Type parseCondition(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return switch (raw.toUpperCase(Locale.ROOT)) {
            case "BURN", "BURNING" -> SkillConditions.Type.BURNING;
            case "FREEZE", "FROZEN" -> SkillConditions.Type.FROZEN;
            case "CHILL", "CHILLED" -> SkillConditions.Type.CHILLED;
            case "SHOCK", "SHOCKED" -> SkillConditions.Type.SHOCKED;
            case "POISON", "POISONED" -> SkillConditions.Type.POISON;
            case "BLIND", "BLINDNESS" -> SkillConditions.Type.BLINDNESS;
            case "WEAK", "WEAKNESS" -> SkillConditions.Type.WEAKNESS;
            case "HEALING_INHIBITION", "ANTI_HEAL" -> SkillConditions.Type.HEALING_INHIBITION;
            default -> null;
        };
    }

    public static List<SkillBuffs.Modifier> parseModifiers(JsonArray array) {
        var modifiers = new ArrayList<SkillBuffs.Modifier>();
        for (JsonElement element : array) {
            if (!(element instanceof JsonObject obj)) continue;
            String status = string(obj, "status", "");
            if (status.isBlank()) continue;
            String opName = string(obj, "operation", "FLAT").toUpperCase(Locale.ROOT);
            SkillBuffs.Operation op;
            try {
                op = SkillBuffs.Operation.valueOf(opName);
            } catch (IllegalArgumentException ignored) {
                op = SkillBuffs.Operation.FLAT;
            }
            double value = number(obj, "value", 0d);
            modifiers.add(new SkillBuffs.Modifier(status, op, value));
        }
        return modifiers;
    }

    public static Particle resolveParticle(String name) {
        if (name == null || name.isBlank()) return Particle.CRIT;
        String key = name.toLowerCase(Locale.ROOT);
        if (!key.contains(":")) key = "minecraft:" + key;
        Particle resolved = Particle.fromKey(key);
        return resolved != null ? resolved : Particle.CRIT;
    }

    public static Vec normalizeOrDefault(Vec v, Vec fallback) {
        double len = v.length();
        return len > 1.0e-6 ? v.div(len) : fallback;
    }

    public static Vec rightVector(Vec forward) {
        Vec horizontal = new Vec(forward.x(), 0, forward.z());
        if (horizontal.lengthSquared() <= 1.0e-6) return new Vec(1, 0, 0);
        return horizontal.normalize().cross(new Vec(0, 1, 0)).normalize();
    }
}
