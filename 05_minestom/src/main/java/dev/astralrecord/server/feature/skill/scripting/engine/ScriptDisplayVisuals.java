package dev.astralrecord.server.feature.skill.scripting.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/**
 * TypeScript コマンド（spawnDisplay / playSprite / setEntityModel）を
 * リソースパックのカスタムモデル・フォントスプライトとして Minestom 上へ描画する共通ヘルパー。
 */
public final class ScriptDisplayVisuals {
    private static final int MAX_DURATION_TICKS = 20 * 60;
    private static final int MAX_SPRITE_FRAMES = 64;
    private static final PerfSection PERF_FOLLOW = Perf.section("skill.visual.follow");
    private static final PerfSection PERF_ANIMATION = Perf.section("skill.visual.animation");
    private static final PerfSection PERF_CLEANUP = Perf.section("skill.visual.cleanup");
    private static final PerfSection PERF_SPRITE = Perf.section("skill.visual.sprite");

    private ScriptDisplayVisuals() {}

    public static Entity spawnDisplay(
            Instance world,
            JsonObject cmd,
            Vec defaultOrigin,
            float defaultYaw,
            Collection<Entity> trackedEntities,
            Collection<Task> trackedTasks) {
        if (world == null || cmd == null) return null;
        String kind = ScriptCommandCodec.string(cmd, "kind", "item").toLowerCase(Locale.ROOT);
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), defaultOrigin);
        Vec end = cmd.has("end") && cmd.get("end").isJsonObject()
                ? ScriptCommandCodec.jsonToVec(cmd.get("end"), origin) : null;
        String followEntityId = ScriptCommandCodec.string(cmd, "followEntityId", "");
        Vec offset = ScriptCommandCodec.jsonToVec(cmd.get("offset"), Vec.ZERO);
        Vec scale = parseScale(cmd.get("scale"), Vec.ONE);
        Vec endScale = cmd.has("endScale") ? parseScale(cmd.get("endScale"), scale) : null;
        float yaw = (float) ScriptCommandCodec.number(cmd, "yaw", defaultYaw);
        float pitch = (float) ScriptCommandCodec.number(cmd, "pitch", 0.0);
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 20), 1, MAX_DURATION_TICKS);
        int interpolationTicks = Math.clamp(
                ScriptCommandCodec.integer(cmd, "interpolationTicks", Math.max(1, durationTicks - 1)),
                1, MAX_DURATION_TICKS);
        BillboardConstraints billboard = parseBillboard(ScriptCommandCodec.string(cmd, "billboard", "fixed"));
        boolean glowing = ScriptCommandCodec.bool(cmd, "glowing", false);

        Entity followTarget = resolveEntityById(world, followEntityId);
        if (followTarget != null) {
            origin = followTarget.getPosition().asVec().add(offset);
        }
        if (!world.isChunkLoaded(origin)) return null;

        Entity entity;
        if ("block".equals(kind)) {
            Block block = resolveBlock(ScriptCommandCodec.string(cmd, "block", "minecraft:glass"));
            entity = new Entity(EntityType.BLOCK_DISPLAY);
            entity.setNoGravity(true);
            entity.editEntityMeta(BlockDisplayMeta.class, meta -> {
                meta.setBlockState(block);
                meta.setScale(scale);
                meta.setBillboardRenderConstraints(billboard);
                meta.setHasGlowingEffect(glowing);
                meta.setPosRotInterpolationDuration(followTarget != null ? 1 : interpolationTicks);
                meta.setTransformationInterpolationDuration(interpolationTicks);
            });
        } else {
            ItemStack stack = buildItemStack(
                    ScriptCommandCodec.string(cmd, "material", "minecraft:paper"),
                    ScriptCommandCodec.string(cmd, "itemModel", ""));
            entity = new Entity(EntityType.ITEM_DISPLAY);
            entity.setNoGravity(true);
            entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setItemStack(stack);
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                meta.setScale(scale);
                meta.setBillboardRenderConstraints(billboard);
                meta.setHasGlowingEffect(glowing);
                meta.setPosRotInterpolationDuration(followTarget != null ? 1 : interpolationTicks);
                meta.setTransformationInterpolationDuration(interpolationTicks);
            });
        }

        if (trackedEntities != null) trackedEntities.add(entity);
        Vec initialOrigin = origin;
        entity.setInstance(world, new Pos(initialOrigin.x(), initialOrigin.y(), initialOrigin.z(), yaw, pitch))
                .whenComplete((ignored, err) -> world.scheduler().scheduleNextTick(() -> {
                    if (err != null || entity.isRemoved() || entity.getInstance() != world) {
                        if (!entity.isRemoved()) entity.remove();
                        if (trackedEntities != null) trackedEntities.remove(entity);
                        return;
                    }
                    if (followTarget != null) {
                        if (endScale != null) {
                            entity.editEntityMeta(AbstractDisplayMeta.class, meta -> {
                                meta.setTransformationInterpolationStartDelta(0);
                                meta.setTransformationInterpolationDuration(interpolationTicks);
                                meta.setScale(endScale);
                            });
                        }
                        int[] remaining = { durationTicks };
                        Task[] followRef = new Task[1];
                        followRef[0] = world.scheduler().scheduleTask(PERF_FOLLOW.wrapSupplier(() -> {
                            if (entity.isRemoved() || entity.getInstance() != world
                                    || followTarget.isRemoved() || followTarget.getInstance() != world
                                    || remaining[0]-- <= 0) {
                                if (!entity.isRemoved()) entity.remove();
                                if (trackedEntities != null) trackedEntities.remove(entity);
                                if (trackedTasks != null && followRef[0] != null) trackedTasks.remove(followRef[0]);
                                return TaskSchedule.stop();
                            }
                            Pos targetPos = followTarget.getPosition();
                            entity.teleport(new Pos(
                                    targetPos.x() + offset.x(),
                                    targetPos.y() + offset.y(),
                                    targetPos.z() + offset.z(),
                                    targetPos.yaw(), pitch));
                            return TaskSchedule.tick(1);
                        }), TaskSchedule.nextTick());
                        if (trackedTasks != null) trackedTasks.add(followRef[0]);
                        return;
                    }
                    if (end != null || endScale != null) {
                        Task[] animRef = new Task[1];
                        animRef[0] = world.scheduler().scheduleTask(PERF_ANIMATION.wrap(() -> {
                            if (trackedTasks != null && animRef[0] != null) trackedTasks.remove(animRef[0]);
                            if (entity.isRemoved() || entity.getInstance() != world) return;
                            if (endScale != null) {
                                entity.editEntityMeta(AbstractDisplayMeta.class, meta -> {
                                    meta.setTransformationInterpolationStartDelta(0);
                                    meta.setTransformationInterpolationDuration(interpolationTicks);
                                    meta.setScale(endScale);
                                });
                            }
                            if (end != null && world.isChunkLoaded(end)) {
                                entity.teleport(new Pos(end.x(), end.y(), end.z(), yaw, pitch));
                            }
                        }), TaskSchedule.tick(1), TaskSchedule.stop());
                        if (trackedTasks != null) trackedTasks.add(animRef[0]);
                    }
                    Task[] cleanupRef = new Task[1];
                    cleanupRef[0] = world.scheduler().scheduleTask(PERF_CLEANUP.wrap(() -> {
                        if (!entity.isRemoved()) entity.remove();
                        if (trackedEntities != null) trackedEntities.remove(entity);
                        if (trackedTasks != null && cleanupRef[0] != null) trackedTasks.remove(cleanupRef[0]);
                    }), TaskSchedule.tick(durationTicks), TaskSchedule.stop());
                    if (trackedTasks != null) trackedTasks.add(cleanupRef[0]);
                }));
        return entity;
    }

    /** 弾丸・設置ゾーン等の位置に追従する軽量 ItemDisplay モデルを生成する。 */
    public static Entity spawnModelFollower(
            Instance world,
            Vec origin,
            String material,
            String itemModel,
            JsonElement scaleEl,
            Collection<Entity> trackedEntities) {
        if (world == null || origin == null || !world.isChunkLoaded(origin) || itemModel == null || itemModel.isBlank()) return null;
        ItemStack stack = buildItemStack(material == null || material.isBlank() ? "minecraft:paper" : material, itemModel);
        Vec scale = parseScale(scaleEl, Vec.ONE);
        Entity entity = new Entity(EntityType.ITEM_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(stack);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setScale(scale);
            meta.setBillboardRenderConstraints(BillboardConstraints.FIXED);
            meta.setPosRotInterpolationDuration(1);
        });
        if (trackedEntities != null) trackedEntities.add(entity);
        entity.setInstance(world, new Pos(origin.x(), origin.y(), origin.z()))
                .whenComplete((ignored, err) -> {
                    if (err != null) {
                        world.scheduler().scheduleNextTick(() -> {
                            if (!entity.isRemoved()) entity.remove();
                            if (trackedEntities != null) trackedEntities.remove(entity);
                        });
                    }
                });
        return entity;
    }

    private static Entity resolveEntityById(Instance world, String rawId) {
        if (world == null || rawId == null || rawId.isBlank()) return null;
        try {
            UUID id = UUID.fromString(rawId);
            for (Entity entity : world.getEntities()) {
                if (entity.getUuid().equals(id)) return entity;
            }
        } catch (IllegalArgumentException ignored) {
        }
        return null;
    }

    public static Entity playSprite(
            Instance world,
            JsonObject cmd,
            Vec defaultOrigin,
            Collection<Entity> trackedEntities,
            Collection<Task> trackedTasks) {
        if (world == null || cmd == null) return null;
        JsonArray rawFrames = ScriptCommandCodec.array(cmd, "frames");
        List<String> frames = new ArrayList<>();
        for (int i = 0; i < Math.min(rawFrames.size(), MAX_SPRITE_FRAMES); i++) {
            JsonElement el = rawFrames.get(i);
            if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
                frames.add(el.getAsString());
            }
        }
        if (frames.isEmpty()) return null;

        String fontName = ScriptCommandCodec.string(cmd, "font", "astralrecord:skill_effect");
        Key fontKey = parseKeyOrDefault(fontName, Key.key("astralrecord:skill_effect"));
        Vec origin = ScriptCommandCodec.jsonToVec(cmd.get("origin"), defaultOrigin);
        if (!world.isChunkLoaded(origin)) return null;
        double scaleVal = Math.clamp(ScriptCommandCodec.number(cmd, "scale", 1.5), 0.1, 32.0);
        int frameTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "frameTicks", 2), 1, 40);
        BillboardConstraints billboard = parseBillboard(ScriptCommandCodec.string(cmd, "billboard", "center"));

        Entity entity = new Entity(EntityType.TEXT_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setText(Component.text(frames.getFirst()).font(fontKey));
            meta.setBackgroundColor(0);
            meta.setScale(new Vec(scaleVal, scaleVal, scaleVal));
            meta.setBillboardRenderConstraints(billboard);
            meta.setSeeThrough(false);
        });

        if (trackedEntities != null) trackedEntities.add(entity);
        entity.setInstance(world, new Pos(origin.x(), origin.y(), origin.z()))
                .whenComplete((ignored, err) -> world.scheduler().scheduleNextTick(() -> {
                    if (err != null || entity.isRemoved() || entity.getInstance() != world) {
                        if (!entity.isRemoved()) entity.remove();
                        if (trackedEntities != null) trackedEntities.remove(entity);
                        return;
                    }
                    int[] idx = { 1 };
                    Task[] taskRef = new Task[1];
                    taskRef[0] = world.scheduler().scheduleTask(PERF_SPRITE.wrapSupplier(() -> {
                        if (entity.isRemoved() || entity.getInstance() != world) {
                            if (trackedEntities != null) trackedEntities.remove(entity);
                            if (trackedTasks != null && taskRef[0] != null) trackedTasks.remove(taskRef[0]);
                            return TaskSchedule.stop();
                        }
                        if (idx[0] >= frames.size()) {
                            entity.remove();
                            if (trackedEntities != null) trackedEntities.remove(entity);
                            if (trackedTasks != null && taskRef[0] != null) trackedTasks.remove(taskRef[0]);
                            return TaskSchedule.stop();
                        }
                        String glyph = frames.get(idx[0]++);
                        entity.editEntityMeta(TextDisplayMeta.class, meta ->
                                meta.setText(Component.text(glyph).font(fontKey)));
                        return TaskSchedule.tick(frameTicks);
                    }), TaskSchedule.tick(frameTicks));
                    if (trackedTasks != null) trackedTasks.add(taskRef[0]);
                }));
        return entity;
    }

    public static void applyEntityModel(
            LivingEntity target,
            JsonObject cmd,
            AtomicReference<Entity> attachedDisplay,
            Collection<Entity> trackedEntities) {
        if (target == null || cmd == null) return;
        String slot = ScriptCommandCodec.string(cmd, "slot", "display").toLowerCase(Locale.ROOT);
        boolean clear = ScriptCommandCodec.bool(cmd, "clear", false);
        if (cmd.has("invisibleBase")) {
            target.setInvisible(ScriptCommandCodec.bool(cmd, "invisibleBase", false));
        }

        if ("head".equals(slot) || "mainhand".equals(slot) || "offhand".equals(slot)) {
            EquipmentSlot eqSlot = switch (slot) {
                case "head" -> EquipmentSlot.HELMET;
                case "offhand" -> EquipmentSlot.OFF_HAND;
                default -> EquipmentSlot.MAIN_HAND;
            };
            ItemStack item = clear ? ItemStack.AIR : buildItemStack(
                    ScriptCommandCodec.string(cmd, "material", "minecraft:paper"),
                    ScriptCommandCodec.string(cmd, "itemModel", ""));
            target.setEquipment(eqSlot, item);
            return;
        }

        // slot == "display": パッセンジャー ItemDisplay としてカスタム 3D モデルを装着する。
        if (clear) {
            Entity old = attachedDisplay.getAndSet(null);
            if (old != null) {
                if (!old.isRemoved()) {
                    target.removePassenger(old);
                    old.remove();
                }
                if (trackedEntities != null) trackedEntities.remove(old);
            }
            return;
        }

        ItemStack stack = buildItemStack(
                ScriptCommandCodec.string(cmd, "material", "minecraft:paper"),
                ScriptCommandCodec.string(cmd, "itemModel", ""));
        Vec scale = parseScale(cmd.get("scale"), Vec.ONE);
        Vec offset = ScriptCommandCodec.jsonToVec(cmd.get("offset"), Vec.ZERO);

        Entity existing = attachedDisplay.get();
        if (existing != null && !existing.isRemoved() && existing.getInstance() == target.getInstance()) {
            existing.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setItemStack(stack);
                meta.setScale(scale);
                meta.setTranslation(offset);
            });
            return;
        }

        Instance world = target.getInstance();
        if (world == null) return;
        Entity display = new Entity(EntityType.ITEM_DISPLAY);
        display.setNoGravity(true);
        display.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(stack);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setScale(scale);
            meta.setTranslation(offset);
            meta.setBillboardRenderConstraints(BillboardConstraints.FIXED);
        });
        Entity old = attachedDisplay.getAndSet(display);
        if (old != null) {
            if (!old.isRemoved()) {
                target.removePassenger(old);
                old.remove();
            }
            if (trackedEntities != null) trackedEntities.remove(old);
        }
        if (trackedEntities != null) trackedEntities.add(display);
        display.setInstance(world, target.getPosition()).thenRun(() ->
                world.scheduler().scheduleNextTick(() -> {
                    if (!display.isRemoved() && !target.isRemoved()
                            && target.getInstance() == world && attachedDisplay.get() == display) {
                        target.addPassenger(display);
                    } else {
                        if (!display.isRemoved()) display.remove();
                        if (trackedEntities != null) trackedEntities.remove(display);
                    }
                }));
    }

    public static ItemStack buildItemStack(String materialName, String itemModel) {
        Material mat = resolveMaterial(materialName);
        ItemStack stack = ItemStack.of(mat);
        if (itemModel != null && !itemModel.isBlank()) {
            String raw = itemModel.strip().toLowerCase(Locale.ROOT);
            String normalized = raw.contains(":") ? raw : "astralrecord:" + raw;
            if (normalized.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                stack = stack.with(DataComponents.ITEM_MODEL, normalized);
            }
        }
        return stack;
    }

    public static Material resolveMaterial(String raw) {
        if (raw == null || raw.isBlank()) return Material.PAPER;
        String key = raw.strip().toLowerCase(Locale.ROOT);
        if (!key.contains(":")) key = "minecraft:" + key;
        Material resolved = Material.fromKey(key);
        return resolved != null ? resolved : Material.PAPER;
    }

    public static Block resolveBlock(String raw) {
        if (raw == null || raw.isBlank()) return Block.GLASS;
        String key = raw.strip().toLowerCase(Locale.ROOT);
        if (!key.contains(":")) key = "minecraft:" + key;
        Block resolved = Block.fromKey(key);
        return resolved != null ? resolved : Block.GLASS;
    }

    public static Vec parseScale(JsonElement element, Vec fallback) {
        if (element == null || element.isJsonNull()) return fallback;
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            double raw = element.getAsDouble();
            if (!Double.isFinite(raw)) return fallback;
            double v = Math.clamp(raw, 0.05, 32.0);
            return new Vec(v, v, v);
        }
        if (element instanceof JsonObject obj) {
            double x = Math.clamp(ScriptCommandCodec.number(obj, "x", fallback.x()), 0.05, 32.0);
            double y = Math.clamp(ScriptCommandCodec.number(obj, "y", fallback.y()), 0.05, 32.0);
            double z = Math.clamp(ScriptCommandCodec.number(obj, "z", fallback.z()), 0.05, 32.0);
            return new Vec(x, y, z);
        }
        return fallback;
    }

    public static BillboardConstraints parseBillboard(String raw) {
        if (raw == null) return BillboardConstraints.FIXED;
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "vertical" -> BillboardConstraints.VERTICAL;
            case "horizontal" -> BillboardConstraints.HORIZONTAL;
            case "center" -> BillboardConstraints.CENTER;
            default -> BillboardConstraints.FIXED;
        };
    }

    private static Key parseKeyOrDefault(String raw, Key fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Key.key(raw.strip().toLowerCase(Locale.ROOT));
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }
}
