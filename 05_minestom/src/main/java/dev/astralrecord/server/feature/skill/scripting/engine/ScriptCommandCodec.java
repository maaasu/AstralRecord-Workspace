package dev.astralrecord.server.feature.skill.scripting.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.mob.CombatMob;
import dev.astralrecord.server.feature.skill.effect.ScriptEntityTags;
import dev.astralrecord.server.feature.skill.effect.SkillBuffs;
import dev.astralrecord.server.feature.skill.effect.SkillConditions;
import dev.astralrecord.server.feature.skill.effect.SkillDamage;
import dev.astralrecord.server.feature.combat.CombatDisplay;
import dev.astralrecord.server.feature.skill.effect.SkillVisuals;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import net.minestom.server.color.Color;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.Instance;
import net.minestom.server.particle.Particle;

/** TypeScript コンテンツスクリプトとの JSON スナップショット／コマンド・演出変換。 */
public final class ScriptCommandCodec {
    private static final Predicate<Player> ALL_VIEWERS = ignored -> true;
    private static final Predicate<Player> JAVA_VIEWERS = player -> !BedrockInventoryBridge.isBedrock(player);
    private static final Predicate<Player> BEDROCK_VIEWERS = BedrockInventoryBridge::isBedrock;

    private static final Map<String, SkillDamage.Attack> ATTACK_LOOKUP = buildEnumLookup(SkillDamage.Attack.values());
    private static final Map<String, SkillDamage.Element> ELEMENT_LOOKUP = buildEnumLookup(SkillDamage.Element.values());
    private static final Map<String, SkillBuffs.Operation> BUFF_OP_LOOKUP = buildEnumLookup(SkillBuffs.Operation.values());
    private static final Map<String, SkillConditions.Type> CONDITION_LOOKUP = buildConditionLookup();

    private ScriptCommandCodec() {}

    private static <E extends Enum<E>> Map<String, E> buildEnumLookup(E[] values) {
        Map<String, E> map = new HashMap<>(values.length * 4);
        for (E value : values) {
            String upper = value.name();
            map.put(upper, value);
            map.put(upper.toLowerCase(Locale.ROOT), value);
        }
        return Map.copyOf(map);
    }

    private static Map<String, SkillConditions.Type> buildConditionLookup() {
        Map<String, SkillConditions.Type> map = new HashMap<>(64);
        putAlias(map, "BURN", SkillConditions.Type.BURNING);
        putAlias(map, "BURNING", SkillConditions.Type.BURNING);
        putAlias(map, "FREEZE", SkillConditions.Type.FROZEN);
        putAlias(map, "FROZEN", SkillConditions.Type.FROZEN);
        putAlias(map, "CHILL", SkillConditions.Type.CHILLED);
        putAlias(map, "CHILLED", SkillConditions.Type.CHILLED);
        putAlias(map, "SHOCK", SkillConditions.Type.SHOCKED);
        putAlias(map, "SHOCKED", SkillConditions.Type.SHOCKED);
        putAlias(map, "POISON", SkillConditions.Type.POISON);
        putAlias(map, "POISONED", SkillConditions.Type.POISON);
        putAlias(map, "BLIND", SkillConditions.Type.BLINDNESS);
        putAlias(map, "BLINDNESS", SkillConditions.Type.BLINDNESS);
        putAlias(map, "WEAK", SkillConditions.Type.WEAKNESS);
        putAlias(map, "WEAKNESS", SkillConditions.Type.WEAKNESS);
        putAlias(map, "HEALING_INHIBITION", SkillConditions.Type.HEALING_INHIBITION);
        putAlias(map, "ANTI_HEAL", SkillConditions.Type.HEALING_INHIBITION);
        return Map.copyOf(map);
    }

    private static void putAlias(Map<String, SkillConditions.Type> map, String upper, SkillConditions.Type type) {
        map.put(upper, type);
        map.put(upper.toLowerCase(Locale.ROOT), type);
    }

    private static <T> T lookupCaseInsensitive(Map<String, T> map, String raw, T fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        T exact = map.get(raw);
        if (exact != null) return exact;
        T upper = map.get(raw.toUpperCase(Locale.ROOT));
        return upper != null ? upper : fallback;
    }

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
        obj.addProperty("onGround", entity.isOnGround());
        obj.addProperty("sneaking", entity.isSneaking());
        if (referenceOrigin != null) {
            obj.addProperty("distance", feet.distance(referenceOrigin));
            if (entity.getInstance() != null) {
                obj.addProperty("visible", dev.astralrecord.server.feature.skill.effect.SkillTargeting.visible(
                        entity.getInstance(), referenceOrigin.add(0, 1.5, 0),
                        dev.astralrecord.server.feature.skill.effect.SkillTargeting.center(entity)));
            }
        }
        var condArr = new JsonArray();
        for (SkillConditions.Type type : SkillConditions.Type.values()) {
            if (SkillConditions.has(entity, type)) {
                condArr.add(type.name());
            }
        }
        obj.add("conditions", condArr);

        var ccArr = new JsonArray();
        for (String cc : SkillConditions.activeCrowdControls(entity)) {
            ccArr.add(cc);
        }
        obj.add("crowdControls", ccArr);

        var buffArr = new JsonArray();
        for (String buffId : SkillBuffs.activeIds(entity)) {
            buffArr.add(buffId);
        }
        obj.add("buffs", buffArr);

        var tagsObj = new JsonObject();
        ScriptEntityTags.snapshot(entity).forEach(tagsObj::addProperty);
        obj.add("tags", tagsObj);
        return obj;
    }

    public static boolean applyCrowdControl(LivingEntity target, String kind, long durationTicks, double chance) {
        if (target == null || kind == null || kind.isBlank() || durationTicks <= 0) return false;
        double clampedChance = Math.clamp(chance, 0.0, 100.0);
        if (clampedChance < 100.0 && ThreadLocalRandom.current().nextDouble(100.0) >= clampedChance) return false;
        return switch (kind.toUpperCase(Locale.ROOT)) {
            case "STUN" -> SkillConditions.stun(target, durationTicks);
            case "ROOT", "BIND" -> SkillConditions.bind(target, durationTicks);
            case "SILENCE" -> SkillConditions.silence(target, durationTicks);
            default -> false;
        };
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
        return lookupCaseInsensitive(ATTACK_LOOKUP, raw, SkillDamage.Attack.MAGIC);
    }

    public static SkillDamage.Element parseElement(String raw) {
        return lookupCaseInsensitive(ELEMENT_LOOKUP, raw, SkillDamage.Element.NONE);
    }

    public static SkillConditions.Type parseCondition(String raw) {
        return lookupCaseInsensitive(CONDITION_LOOKUP, raw, null);
    }

    public static List<SkillBuffs.Modifier> parseModifiers(JsonArray array) {
        var modifiers = new ArrayList<SkillBuffs.Modifier>();
        for (JsonElement element : array) {
            if (!(element instanceof JsonObject obj)) continue;
            String status = string(obj, "status", "");
            if (status.isBlank()) continue;
            SkillBuffs.Operation op = lookupCaseInsensitive(
                    BUFF_OP_LOOKUP, string(obj, "operation", "FLAT"), SkillBuffs.Operation.FLAT);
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

    public static Particle resolveParticle(JsonObject cmd, String key, String fallback) {
        if (cmd != null && cmd.has("rgb") && cmd.get("rgb").isJsonArray()) {
            JsonArray rgb = cmd.getAsJsonArray("rgb");
            if (rgb.size() >= 3) {
                int r = Math.clamp(jsonInt(rgb.get(0), 255), 0, 255);
                int g = Math.clamp(jsonInt(rgb.get(1), 255), 0, 255);
                int b = Math.clamp(jsonInt(rgb.get(2), 255), 0, 255);
                float size = (float) Math.clamp(number(cmd, "size", 1.2), 0.1, 4.0);
                return Particle.DUST.withColor(new Color(r, g, b)).withScale(size);
            }
        }
        return resolveParticle(string(cmd, key, fallback));
    }

    private static int jsonInt(JsonElement el, int fallback) {
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return fallback;
        double v = el.getAsDouble();
        return Double.isFinite(v) ? (int) Math.round(v) : fallback;
    }

    public static Predicate<Player> parseViewerFilter(String raw) {
        if (raw == null || raw.isBlank()) return ALL_VIEWERS;
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "java" -> JAVA_VIEWERS;
            case "bedrock" -> BEDROCK_VIEWERS;
            default -> ALL_VIEWERS;
        };
    }

    /** Skill / Mob / Boss 共通の 8 パターンパーティクル描画。 */
    public static void renderParticle(Instance world, JsonObject cmd, Vec defaultOrigin, Vec defaultDirection) {
        if (world == null || cmd == null) return;
        Predicate<Player> viewers = parseViewerFilter(string(cmd, "viewers", "all"));
        String pattern = string(cmd, "pattern", "point").toLowerCase(Locale.ROOT);
        Particle particle = "dust".equals(pattern)
                ? resolveParticle(cmd, "particle", "dust")
                : resolveParticle(cmd, "particle", "crit");
        if ("dust".equals(pattern) && !cmd.has("rgb")) {
            float size = (float) Math.clamp(number(cmd, "size", 1.2), 0.1, 4.0);
            particle = Particle.DUST.withColor(new Color(255, 85, 85)).withScale(size);
        }
        Vec origin = jsonToVec(cmd.get("origin"), defaultOrigin);
        switch (pattern) {
            case "cloud", "dust" -> SkillVisuals.cloud(world, origin, particle,
                    jsonToVec(cmd.get("spread"), new Vec(0.3, 0.3, 0.3)),
                    (float) Math.clamp(number(cmd, "speed", 0.05), 0.0, 5.0),
                    Math.clamp(integer(cmd, "count", 10), 1, 120), viewers);
            case "ring" -> SkillVisuals.ring(world, origin,
                    Math.clamp(number(cmd, "radius", 3.0), 0.2, 32.0),
                    Math.clamp(integer(cmd, "points", 24), 4, 96), particle, viewers);
            case "line" -> SkillVisuals.line(world, origin,
                    jsonToVec(cmd.get("end"), origin.add(defaultDirection.mul(6.0))),
                    Math.clamp(number(cmd, "spacing", 0.4), 0.1, 4.0), particle, viewers);
            case "arc" -> {
                Vec dir = normalizeOrDefault(jsonToVec(cmd.get("direction"), defaultDirection), defaultDirection);
                SkillVisuals.arc(world, origin, dir, rightVector(dir),
                        Math.clamp(number(cmd, "radius", 3.0), 0.2, 32.0),
                        number(cmd, "startAngle", -45.0),
                        number(cmd, "endAngle", 45.0),
                        Math.clamp(integer(cmd, "points", 16), 3, 64), particle, viewers);
            }
            case "helix" -> {
                double radius = Math.clamp(number(cmd, "radius", 1.5), 0.2, 16.0);
                double height = Math.clamp(number(cmd, "height", 4.0), 0.2, 24.0);
                double turns = Math.clamp(number(cmd, "turns", 2.0), 0.25, 12.0);
                int points = Math.clamp(integer(cmd, "points", 32), 6, 128);
                for (int i = 0; i < points; i++) {
                    double t = i / (double) Math.max(1, points - 1);
                    double angle = t * turns * Math.PI * 2.0;
                    Vec pt = origin.add(Math.cos(angle) * radius, t * height, Math.sin(angle) * radius);
                    SkillVisuals.point(world, pt, particle, viewers);
                }
            }
            case "sphere" -> {
                double radius = Math.clamp(number(cmd, "radius", 2.5), 0.2, 20.0);
                int points = Math.clamp(integer(cmd, "points", 32), 8, 128);
                double goldenAngle = Math.PI * (3.0 - Math.sqrt(5.0));
                for (int i = 0; i < points; i++) {
                    double y = 1.0 - (i / (double) Math.max(1, points - 1)) * 2.0;
                    double r = Math.sqrt(Math.max(0.0, 1.0 - y * y));
                    double theta = goldenAngle * i;
                    Vec pt = origin.add(Math.cos(theta) * r * radius, y * radius, Math.sin(theta) * r * radius);
                    SkillVisuals.point(world, pt, particle, viewers);
                }
            }
            default -> SkillVisuals.point(world, origin, particle, viewers);
        }
    }

    /** Skill / Mob / Boss 共通の 2D・3D 形状テレグラフ粒子描画。 */
    public static void renderTelegraph(
            Instance world, String shape, Vec origin, Vec direction,
            double radius, double innerRadius, double length, double width, double angle, Particle particle) {
        renderTelegraph(world, shape, origin, direction, radius, innerRadius, length, width, 0.0,
                angle, -angle * 0.5, angle * 0.5, particle, ALL_VIEWERS);
    }

    public static void renderTelegraph(
            Instance world, String shape, Vec origin, Vec direction,
            double radius, double innerRadius, double length, double width, double height,
            double angle, double startAngle, double endAngle, Particle particle, Predicate<Player> viewers) {
        if (world == null) return;
        Predicate<Player> filter = viewers == null ? ALL_VIEWERS : viewers;
        Vec ground = origin.add(0, 0.15, 0);
        Vec flatDir = normalizeOrDefault(direction.withY(0), new Vec(0, 0, 1));
        Vec right = rightVector(flatDir);
        switch (shape) {
            case "ring" -> {
                SkillVisuals.ring(world, ground, radius, 28, particle, filter);
                if (innerRadius > 0.2 && innerRadius < radius) {
                    SkillVisuals.ring(world, ground, innerRadius, 20, particle, filter);
                    double band = radius - innerRadius;
                    if (band >= 3.0) {
                        SkillVisuals.ring(world, ground, innerRadius + Math.min(band * 0.35, 3.0), 18, particle, filter);
                    }
                }
            }
            case "line" -> SkillVisuals.line(world, ground, ground.add(flatDir.mul(length)), 0.5, particle, filter);
            case "beam", "ray" -> {
                Vec dir3 = normalizeOrDefault(direction, new Vec(0, 0, 1));
                Vec end = origin.add(dir3.mul(length));
                SkillVisuals.line(world, origin, end, Math.max(0.5, length / 16.0), particle, filter);
                double r = radius > 0.0 ? radius : Math.max(0.25, width * 0.5);
                Vec ref = Math.abs(dir3.y()) > 0.95 ? new Vec(0, 0, 1) : new Vec(0, 1, 0);
                Vec r3 = normalizeOrDefault(dir3.cross(ref), new Vec(1, 0, 0));
                Vec u3 = r3.cross(dir3).normalize();
                ring3D(world, origin.lerp(end, 0.5), r3, u3, r, 8, particle, filter);
                ring3D(world, end, r3, u3, r, 8, particle, filter);
            }
            case "cone" -> {
                SkillVisuals.arc(world, ground, flatDir, right, radius, -angle / 2.0, angle / 2.0, 18, particle, filter);
                double halfRad = Math.toRadians(angle / 2.0);
                Vec leftEdge = flatDir.mul(Math.cos(halfRad)).add(right.mul(-Math.sin(halfRad)));
                Vec rightEdge = flatDir.mul(Math.cos(halfRad)).add(right.mul(Math.sin(halfRad)));
                SkillVisuals.line(world, ground, ground.add(leftEdge.mul(radius)), 0.6, particle, filter);
                SkillVisuals.line(world, ground, ground.add(rightEdge.mul(radius)), 0.6, particle, filter);
            }
            case "arc" -> {
                double lo = Math.min(startAngle, endAngle);
                double hi = Math.max(startAngle, endAngle);
                SkillVisuals.arc(world, ground, flatDir, right, radius, lo, hi, 18, particle, filter);
                double loRad = Math.toRadians(lo);
                double hiRad = Math.toRadians(hi);
                Vec leftEdge = flatDir.mul(Math.cos(loRad)).add(right.mul(Math.sin(loRad)));
                Vec rightEdge = flatDir.mul(Math.cos(hiRad)).add(right.mul(Math.sin(hiRad)));
                SkillVisuals.line(world, ground, ground.add(leftEdge.mul(radius)), 0.6, particle, filter);
                SkillVisuals.line(world, ground, ground.add(rightEdge.mul(radius)), 0.6, particle, filter);
            }
            case "box" -> {
                double halfW = width * 0.5;
                Vec c1 = ground.add(right.mul(-halfW));
                Vec c2 = ground.add(right.mul(halfW));
                Vec c3 = c2.add(flatDir.mul(length));
                Vec c4 = c1.add(flatDir.mul(length));
                SkillVisuals.line(world, c1, c2, 0.5, particle, filter);
                SkillVisuals.line(world, c2, c3, 0.5, particle, filter);
                SkillVisuals.line(world, c3, c4, 0.5, particle, filter);
                SkillVisuals.line(world, c4, c1, 0.5, particle, filter);
            }
            case "rect" -> {
                double halfW = width * 0.5;
                double halfL = length * 0.5;
                Vec c1 = ground.sub(flatDir.mul(halfL)).sub(right.mul(halfW));
                Vec c2 = ground.sub(flatDir.mul(halfL)).add(right.mul(halfW));
                Vec c3 = ground.add(flatDir.mul(halfL)).add(right.mul(halfW));
                Vec c4 = ground.add(flatDir.mul(halfL)).sub(right.mul(halfW));
                SkillVisuals.line(world, c1, c2, 0.6, particle, filter);
                SkillVisuals.line(world, c2, c3, 0.6, particle, filter);
                SkillVisuals.line(world, c3, c4, 0.6, particle, filter);
                SkillVisuals.line(world, c4, c1, 0.6, particle, filter);
            }
            case "cross" -> {
                double halfL = length * 0.5;
                double halfW = width * 0.5;
                for (Vec axis : new Vec[]{ flatDir, right }) {
                    Vec perp = rightVector(axis).mul(halfW);
                    Vec a = ground.sub(axis.mul(halfL));
                    Vec b = ground.add(axis.mul(halfL));
                    SkillVisuals.line(world, a.add(perp), b.add(perp), 0.7, particle, filter);
                    SkillVisuals.line(world, a.sub(perp), b.sub(perp), 0.7, particle, filter);
                }
            }
            case "sphere" -> {
                int pts = Math.clamp((int) Math.round(radius * 4.0), 12, 24);
                SkillVisuals.ring(world, origin, radius, pts, particle, filter);
                ring3D(world, origin, new Vec(1, 0, 0), new Vec(0, 1, 0), radius, pts, particle, filter);
                ring3D(world, origin, new Vec(0, 0, 1), new Vec(0, 1, 0), radius, pts, particle, filter);
            }
            case "cylinder" -> {
                double h = height > 0.1 ? height : Math.max(2.0, radius);
                int pts = Math.clamp((int) Math.round(radius * 3.5), 12, 24);
                Vec top = origin.add(0, h, 0);
                SkillVisuals.ring(world, ground, radius, pts, particle, filter);
                SkillVisuals.ring(world, top, radius, pts, particle, filter);
                for (int i = 0; i < 4; i++) {
                    double rad = i * Math.PI * 0.5;
                    Vec off = new Vec(Math.cos(rad) * radius, 0, Math.sin(rad) * radius);
                    SkillVisuals.line(world, origin.add(off), top.add(off), Math.max(0.7, h / 6.0), particle, filter);
                }
            }
            case "cuboid", "box3d" -> {
                Vec dir3 = normalizeOrDefault(direction, new Vec(0, 0, 1));
                double h = height > 0.1 ? height : width;
                Vec ref = Math.abs(dir3.y()) > 0.95 ? new Vec(0, 0, 1) : new Vec(0, 1, 0);
                Vec r3 = normalizeOrDefault(dir3.cross(ref), new Vec(1, 0, 0)).mul(width * 0.5);
                Vec u3 = r3.normalize().cross(dir3).normalize().mul(h * 0.5);
                Vec fwd = dir3.mul(length);
                Vec b0 = origin.sub(r3).sub(u3);
                Vec b1 = origin.add(r3).sub(u3);
                Vec b2 = origin.add(r3).add(u3);
                Vec b3 = origin.sub(r3).add(u3);
                SkillVisuals.line(world, b0, b0.add(fwd), 0.8, particle, filter);
                SkillVisuals.line(world, b1, b1.add(fwd), 0.8, particle, filter);
                SkillVisuals.line(world, b2, b2.add(fwd), 0.8, particle, filter);
                SkillVisuals.line(world, b3, b3.add(fwd), 0.8, particle, filter);
                SkillVisuals.line(world, b0, b1, 0.7, particle, filter);
                SkillVisuals.line(world, b2, b3, 0.7, particle, filter);
                SkillVisuals.line(world, b0.add(fwd), b1.add(fwd), 0.7, particle, filter);
                SkillVisuals.line(world, b2.add(fwd), b3.add(fwd), 0.7, particle, filter);
            }
            default -> SkillVisuals.ring(world, ground, radius, 24, particle, filter);
        }
    }

    private static void ring3D(Instance world, Vec center, Vec axisA, Vec axisB, double radius, int points,
                               Particle particle, Predicate<Player> filter) {
        for (int i = 0; i < points; i++) {
            double rad = (i * Math.PI * 2.0) / points;
            Vec pt = center.add(axisA.mul(Math.cos(rad) * radius)).add(axisB.mul(Math.sin(rad) * radius));
            SkillVisuals.point(world, pt, particle, filter);
        }
    }

    public static void sendTitle(Collection<Player> recipients, JsonObject cmd) {
        if (recipients == null || recipients.isEmpty() || cmd == null) return;
        String titleText = string(cmd, "title", "");
        String subtitleText = string(cmd, "subtitle", "");
        if (titleText.isBlank() && subtitleText.isBlank()) return;
        long fadeIn = Math.clamp(integer(cmd, "fadeInTicks", 5), 0, 200) * 50L;
        long stay = Math.clamp(integer(cmd, "stayTicks", 30), 1, 600) * 50L;
        long fadeOut = Math.clamp(integer(cmd, "fadeOutTicks", 10), 0, 200) * 50L;
        Title title = Title.title(
                Component.text(titleText, NamedTextColor.GOLD),
                Component.text(subtitleText, NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(fadeIn), Duration.ofMillis(stay), Duration.ofMillis(fadeOut)));
        for (Player player : recipients) {
            if (player.isOnline()) player.showTitle(title);
        }
    }

    public static void sendActionBar(Collection<Player> recipients, JsonObject cmd) {
        if (recipients == null || recipients.isEmpty() || cmd == null) return;
        String message = string(cmd, "message", "");
        if (message.isBlank()) return;
        Component bar = Component.text(message, NamedTextColor.YELLOW);
        for (Player player : recipients) {
            if (player.isOnline()) CombatDisplay.showScriptActionBar(player, bar);
        }
    }

    public static void safeSound(Instance world, Vec origin, String sound, float volume, float pitch) {
        if (world == null || origin == null || sound == null || sound.isBlank()) return;
        try {
            SkillVisuals.sound(world, origin, sound.strip(), volume, pitch);
        } catch (RuntimeException ignored) {
            // 不正なサウンドキーで後続コマンドを中断しない。
        }
    }

    /** 線分 [a, b] と点 p の最小距離の二乗を返す（高速弾のすり抜け防止）。 */
    public static double distanceSqPointToSegment(Vec a, Vec b, Vec p) {
        Vec ab = b.sub(a);
        double lenSq = ab.lengthSquared();
        if (lenSq <= 1.0e-8) return a.distanceSquared(p);
        double t = Math.clamp(p.sub(a).dot(ab) / lenSq, 0.0, 1.0);
        Vec closest = a.add(ab.mul(t));
        return closest.distanceSquared(p);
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
