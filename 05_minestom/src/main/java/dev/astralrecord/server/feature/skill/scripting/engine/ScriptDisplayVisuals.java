package dev.astralrecord.server.feature.skill.scripting.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.infrastructure.perf.PerfSection;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/**
 * TypeScript コマンド（spawnDisplay / playSprite / setEntityModel）を
 * ItemDisplay・BlockDisplay・TextDisplay（コアシェーダー VFX 含む）＋多段キーフレーム補間で描画する汎用エンジン。
 */
public final class ScriptDisplayVisuals {
    private static final int MAX_DURATION_TICKS = 20 * 60;
    private static final int MAX_SPRITE_FRAMES = 64;
    private static final int MAX_KEYFRAMES = 64;
    private static final PerfSection PERF_FOLLOW = Perf.section("skill.visual.follow");
    private static final PerfSection PERF_ANIMATION = Perf.section("skill.visual.animation");
    private static final PerfSection PERF_CLEANUP = Perf.section("skill.visual.cleanup");
    private static final PerfSection PERF_SPRITE = Perf.section("skill.visual.sprite");

    private record Keyframe(
            int atTick,
            int durationTicks,
            Vec scale,
            Vec translation,
            float[] leftRotation,
            float[] rightRotation,
            Vec position,
            Float yaw,
            Float pitch,
            String text,
            TextColor color,
            CustomModelData customModelData) {}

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
        Vec translation = cmd.has("translation") ? ScriptCommandCodec.jsonToVec(cmd.get("translation"), Vec.ZERO) : null;
        float[] leftRot = parseQuaternion(cmd.get("leftRotation"));
        float[] rightRot = parseQuaternion(cmd.get("rightRotation"));
        float yaw = (float) ScriptCommandCodec.number(cmd, "yaw", defaultYaw);
        float pitch = (float) ScriptCommandCodec.number(cmd, "pitch", 0.0);
        int durationTicks = Math.clamp(ScriptCommandCodec.integer(cmd, "durationTicks", 20), 1, MAX_DURATION_TICKS);
        int interpolationTicks = Math.clamp(
                ScriptCommandCodec.integer(cmd, "interpolationTicks", Math.max(1, durationTicks - 1)),
                0, MAX_DURATION_TICKS);
        BillboardConstraints billboard = parseBillboard(ScriptCommandCodec.string(cmd, "billboard", "fixed"));
        boolean glowing = ScriptCommandCodec.bool(cmd, "glowing", false);
        int[] brightness = parseBrightness(cmd.get("brightness"));
        String viewerMode = ScriptCommandCodec.string(cmd, "viewers", "all");
        List<Keyframe> keyframes = parseKeyframes(ScriptCommandCodec.array(cmd, "keyframes"));

        Entity followTarget = resolveEntityById(world, followEntityId);
        if (followTarget != null) {
            origin = followTarget.getPosition().asVec().add(offset);
        }
        if (!world.isChunkLoaded(origin)) return null;

        Key textFont = "text".equals(kind)
                ? parseKeyOrDefault(ScriptCommandCodec.string(cmd, "font", "astralrecord:skill_vfx"),
                        Key.key("astralrecord:skill_vfx"))
                : null;
        String initialText = "text".equals(kind) ? ScriptCommandCodec.string(cmd, "text", "") : "";
        TextColor initialColor = "text".equals(kind) ? parseRgbColor(cmd.get("color")) : null;

        String itemMaterial = "item".equals(kind) ? ScriptCommandCodec.string(cmd, "material", "minecraft:paper") : "minecraft:paper";
        String itemModelKey = "item".equals(kind) ? ScriptCommandCodec.string(cmd, "itemModel", "") : "";
        CustomModelData initialCmdData = "item".equals(kind) ? parseCustomModelData(cmd.get("customModelData")) : null;

        Entity entity;
        if ("block".equals(kind)) {
            Block block = resolveBlock(ScriptCommandCodec.string(cmd, "block", "minecraft:glass"));
            entity = new Entity(EntityType.BLOCK_DISPLAY);
            entity.setNoGravity(true);
            entity.editEntityMeta(BlockDisplayMeta.class, meta -> {
                meta.setBlockState(block);
                applyCommonMeta(meta, scale, translation, leftRot, rightRot, billboard, glowing, brightness,
                        followTarget != null ? 1 : (keyframes.isEmpty() ? interpolationTicks : 0));
            });
        } else if ("text".equals(kind)) {
            int bgColor = ScriptCommandCodec.integer(cmd, "backgroundColor", 0);
            boolean seeThrough = ScriptCommandCodec.bool(cmd, "seeThrough", false);
            boolean shadow = ScriptCommandCodec.bool(cmd, "shadow", false);
            entity = new Entity(EntityType.TEXT_DISPLAY);
            entity.setNoGravity(true);
            entity.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setText(buildTextComponent(initialText, textFont, initialColor));
                meta.setUseDefaultBackground(false);
                meta.setBackgroundColor(bgColor);
                meta.setSeeThrough(seeThrough);
                meta.setShadow(shadow);
                applyCommonMeta(meta, scale, translation, leftRot, rightRot, billboard, glowing, brightness,
                        followTarget != null ? 1 : (keyframes.isEmpty() ? interpolationTicks : 0));
            });
        } else {
            ItemStack stack = buildItemStack(itemMaterial, itemModelKey, initialCmdData);
            entity = new Entity(EntityType.ITEM_DISPLAY);
            entity.setNoGravity(true);
            entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setItemStack(stack);
                meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                applyCommonMeta(meta, scale, translation, leftRot, rightRot, billboard, glowing, brightness,
                        followTarget != null ? 1 : (keyframes.isEmpty() ? interpolationTicks : 0));
            });
        }

        applyViewerRule(entity, viewerMode);

        if (trackedEntities != null) trackedEntities.add(entity);
        Vec initialOrigin = origin;
        entity.setInstance(world, new Pos(initialOrigin.x(), initialOrigin.y(), initialOrigin.z(), yaw, pitch))
                .whenComplete((ignored, err) -> {
                    if (err != null) ServerExceptions.report("ScriptDisplayVisuals#spawnDisplay", err);
                    world.scheduler().scheduleNextTick(() -> {
                    if (err != null || entity.isRemoved() || entity.getInstance() != world) {
                        if (!entity.isRemoved()) entity.remove();
                        if (trackedEntities != null) trackedEntities.remove(entity);
                        return;
                    }
                    if (followTarget != null) {
                        if (endScale != null) {
                            entity.editEntityMeta(AbstractDisplayMeta.class, meta -> {
                                meta.setTransformationInterpolationStartDelta(0);
                                meta.setTransformationInterpolationDuration(Math.max(1, interpolationTicks));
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

                    if (!keyframes.isEmpty()) {
                        Map<Integer, Keyframe> byTick = new HashMap<>(keyframes.size());
                        for (Keyframe kf : keyframes) byTick.put(kf.atTick(), kf);
                        int[] age = { 0 };
                        String[] currentText = { initialText };
                        TextColor[] currentColor = { initialColor };
                        Task[] kfRef = new Task[1];
                        kfRef[0] = world.scheduler().scheduleTask(PERF_ANIMATION.wrapSupplier(() -> {
                            age[0]++;
                            if (entity.isRemoved() || entity.getInstance() != world || age[0] >= durationTicks) {
                                if (!entity.isRemoved()) entity.remove();
                                if (trackedEntities != null) trackedEntities.remove(entity);
                                if (trackedTasks != null && kfRef[0] != null) trackedTasks.remove(kfRef[0]);
                                return TaskSchedule.stop();
                            }
                            Keyframe kf = byTick.get(age[0]);
                            if (kf != null) {
                                boolean hasTransform = kf.scale() != null || kf.translation() != null
                                        || kf.leftRotation() != null || kf.rightRotation() != null;
                                if (hasTransform) {
                                    entity.editEntityMeta(AbstractDisplayMeta.class, meta -> {
                                        meta.setTransformationInterpolationStartDelta(0);
                                        meta.setTransformationInterpolationDuration(kf.durationTicks());
                                        if (kf.scale() != null) meta.setScale(kf.scale());
                                        if (kf.translation() != null) meta.setTranslation(kf.translation());
                                        if (kf.leftRotation() != null) meta.setLeftRotation(kf.leftRotation());
                                        if (kf.rightRotation() != null) meta.setRightRotation(kf.rightRotation());
                                    });
                                }
                                if (textFont != null && (kf.text() != null || kf.color() != null)) {
                                    if (kf.text() != null) currentText[0] = kf.text();
                                    if (kf.color() != null) currentColor[0] = kf.color();
                                    entity.editEntityMeta(TextDisplayMeta.class, meta ->
                                            meta.setText(buildTextComponent(currentText[0], textFont, currentColor[0])));
                                }
                                if ("item".equals(kind) && kf.customModelData() != null) {
                                    ItemStack nextStack = buildItemStack(itemMaterial, itemModelKey, kf.customModelData());
                                    entity.editEntityMeta(ItemDisplayMeta.class, meta -> meta.setItemStack(nextStack));
                                }
                                if (kf.position() != null || kf.yaw() != null || kf.pitch() != null) {
                                    Pos cur = entity.getPosition();
                                    Vec nextPos = kf.position() != null ? kf.position() : cur.asVec();
                                    float nextYaw = kf.yaw() != null ? kf.yaw() : cur.yaw();
                                    float nextPitch = kf.pitch() != null ? kf.pitch() : cur.pitch();
                                    if (world.isChunkLoaded(nextPos)) {
                                        entity.editEntityMeta(AbstractDisplayMeta.class, meta ->
                                                meta.setPosRotInterpolationDuration(kf.durationTicks()));
                                        entity.teleport(new Pos(nextPos.x(), nextPos.y(), nextPos.z(), nextYaw, nextPitch));
                                    }
                                }
                            }
                            return TaskSchedule.tick(1);
                        }), TaskSchedule.tick(1));
                        if (trackedTasks != null) trackedTasks.add(kfRef[0]);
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
                                    meta.setTransformationInterpolationDuration(Math.max(1, interpolationTicks));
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
                });
                });
        return entity;
    }

    private static void applyCommonMeta(
            AbstractDisplayMeta meta,
            Vec scale,
            Vec translation,
            float[] leftRot,
            float[] rightRot,
            BillboardConstraints billboard,
            boolean glowing,
            int[] brightness,
            int interpolationTicks) {
        meta.setScale(scale);
        if (translation != null) meta.setTranslation(translation);
        if (leftRot != null) meta.setLeftRotation(leftRot);
        if (rightRot != null) meta.setRightRotation(rightRot);
        meta.setBillboardRenderConstraints(billboard);
        meta.setHasGlowingEffect(glowing);
        meta.setBrightness(brightness[0], brightness[1]);
        meta.setShadowRadius(0f);
        meta.setShadowStrength(0f);
        meta.setPosRotInterpolationDuration(interpolationTicks);
        meta.setTransformationInterpolationDuration(interpolationTicks);
    }

    private static void applyViewerRule(Entity entity, String viewerMode) {
        if (viewerMode == null || viewerMode.isBlank()) return;
        String mode = viewerMode.strip().toLowerCase(Locale.ROOT);
        if ("java".equals(mode)) {
            entity.updateViewableRule(player -> !BedrockInventoryBridge.isBedrock(player));
        } else if ("bedrock".equals(mode)) {
            entity.updateViewableRule(BedrockInventoryBridge::isBedrock);
        }
    }

    private static Component buildTextComponent(String text, Key font, TextColor color) {
        Component comp = Component.text(text == null ? "" : text);
        if (font != null) comp = comp.font(font);
        if (color != null) comp = comp.color(color);
        return comp;
    }

    /** 弾丸・設置ゾーン等の位置に追従する軽量 ItemDisplay モデルを生成する。 */
    public static Entity spawnModelFollower(
            Instance world,
            Vec origin,
            String material,
            String itemModel,
            JsonElement scaleEl,
            Collection<Entity> trackedEntities) {
        return spawnModelFollower(world, origin, material, itemModel, scaleEl, "all", trackedEntities);
    }

    public static Entity spawnModelFollower(
            Instance world,
            Vec origin,
            String material,
            String itemModel,
            JsonElement scaleEl,
            String viewerMode,
            Collection<Entity> trackedEntities) {
        return spawnModelFollower(world, origin, 0f, 0f, material, itemModel, scaleEl, viewerMode, trackedEntities);
    }

    public static Entity spawnModelFollower(
            Instance world,
            Vec origin,
            float yaw,
            float pitch,
            String material,
            String itemModel,
            JsonElement scaleEl,
            String viewerMode,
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
            meta.setBrightness(15, 15);
            meta.setShadowRadius(0f);
            meta.setShadowStrength(0f);
            meta.setBillboardRenderConstraints(BillboardConstraints.FIXED);
            meta.setPosRotInterpolationDuration(1);
            meta.setTransformationInterpolationDuration(1);
        });
        applyViewerRule(entity, viewerMode);
        if (trackedEntities != null) trackedEntities.add(entity);
        entity.setInstance(world, new Pos(origin.x(), origin.y(), origin.z(), yaw, pitch))
                .whenComplete((ignored, err) -> {
                    if (err != null) {
                        ServerExceptions.report("ScriptDisplayVisuals#spawnModelFollower", err);
                        world.scheduler().scheduleNextTick(() -> {
                            if (!entity.isRemoved()) entity.remove();
                            if (trackedEntities != null) trackedEntities.remove(entity);
                        });
                    }
                });
        return entity;
    }

    /** 追従モデルの Z 軸回転を 1 tick 補間で更新する（弾丸の高速スピン演出用）。 */
    public static void applyLeftRotationZ(Entity entity, double degrees) {
        if (entity == null || entity.isRemoved()) return;
        double half = Math.toRadians(degrees) * 0.5;
        float[] q = new float[]{ 0f, 0f, (float) Math.sin(half), (float) Math.cos(half) };
        entity.editEntityMeta(AbstractDisplayMeta.class, meta -> {
            meta.setTransformationInterpolationStartDelta(0);
            meta.setTransformationInterpolationDuration(1);
            meta.setLeftRotation(q);
        });
    }

    private static Entity resolveEntityById(Instance world, String rawId) {
        if (world == null || rawId == null || rawId.isBlank()) return null;
        try {
            UUID id = UUID.fromString(rawId);
            for (Entity entity : world.getEntities()) {
                if (entity.getUuid().equals(id)) return entity;
            }
        } catch (IllegalArgumentException ignored) {
            // 不正な UUID 文字列は無視する。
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
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setBrightness(15, 15);
            meta.setScale(new Vec(scaleVal, scaleVal, scaleVal));
            meta.setBillboardRenderConstraints(billboard);
            meta.setSeeThrough(false);
        });
        applyViewerRule(entity, ScriptCommandCodec.string(cmd, "viewers", "all"));

        if (trackedEntities != null) trackedEntities.add(entity);
        entity.setInstance(world, new Pos(origin.x(), origin.y(), origin.z()))
                .whenComplete((ignored, err) -> {
                    if (err != null) ServerExceptions.report("ScriptDisplayVisuals#playSprite", err);
                    world.scheduler().scheduleNextTick(() -> {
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
                });
                });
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
                    ScriptCommandCodec.string(cmd, "itemModel", ""),
                    parseCustomModelData(cmd.get("customModelData")));
            target.setEquipment(eqSlot, item);
            return;
        }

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
                ScriptCommandCodec.string(cmd, "itemModel", ""),
                parseCustomModelData(cmd.get("customModelData")));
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
        return buildItemStack(materialName, itemModel, null);
    }

    public static ItemStack buildItemStack(String materialName, String itemModel, CustomModelData customModelData) {
        Material mat = resolveMaterial(materialName);
        ItemStack stack = ItemStack.of(mat);
        if (itemModel != null && !itemModel.isBlank()) {
            String raw = itemModel.strip().toLowerCase(Locale.ROOT);
            String normalized = raw.contains(":") ? raw : "astralrecord:" + raw;
            if (normalized.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                stack = stack.with(DataComponents.ITEM_MODEL, normalized);
            }
        }
        if (customModelData != null) {
            stack = stack.with(DataComponents.CUSTOM_MODEL_DATA, customModelData);
        }
        return stack;
    }

    public static CustomModelData parseCustomModelData(JsonElement el) {
        if (!(el instanceof JsonObject obj)) return null;
        List<Float> floats = new ArrayList<>();
        if (obj.get("floats") instanceof JsonArray arr) {
            for (JsonElement item : arr) {
                if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isNumber()) {
                    double v = item.getAsDouble();
                    if (Double.isFinite(v)) floats.add((float) v);
                }
            }
        }
        List<Boolean> flags = new ArrayList<>();
        if (obj.get("flags") instanceof JsonArray arr) {
            for (JsonElement item : arr) {
                if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isBoolean()) {
                    flags.add(item.getAsBoolean());
                }
            }
        }
        List<String> strings = new ArrayList<>();
        if (obj.get("strings") instanceof JsonArray arr) {
            for (JsonElement item : arr) {
                if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                    strings.add(item.getAsString());
                }
            }
        }
        List<net.kyori.adventure.util.RGBLike> colors = new ArrayList<>();
        if (obj.get("colors") instanceof JsonArray arr) {
            for (JsonElement item : arr) {
                if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isNumber()) {
                    colors.add(new Color(item.getAsInt() & 0xFFFFFF));
                }
            }
        }
        if (floats.isEmpty() && flags.isEmpty() && strings.isEmpty() && colors.isEmpty()) return null;
        return new CustomModelData(floats, flags, strings, colors);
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
            double v = Math.clamp(raw, 0.01, 64.0);
            return new Vec(v, v, v);
        }
        if (element instanceof JsonObject obj) {
            double x = Math.clamp(ScriptCommandCodec.number(obj, "x", fallback.x()), 0.01, 64.0);
            double y = Math.clamp(ScriptCommandCodec.number(obj, "y", fallback.y()), 0.01, 64.0);
            double z = Math.clamp(ScriptCommandCodec.number(obj, "z", fallback.z()), 0.01, 64.0);
            return new Vec(x, y, z);
        }
        return fallback;
    }

    private static float[] parseQuaternion(JsonElement el) {
        if (!(el instanceof JsonArray arr) || arr.size() < 4) return null;
        float[] q = new float[4];
        double lenSq = 0.0;
        for (int i = 0; i < 4; i++) {
            JsonElement item = arr.get(i);
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isNumber()) return null;
            double v = item.getAsDouble();
            if (!Double.isFinite(v)) return null;
            q[i] = (float) v;
            lenSq += v * v;
        }
        if (lenSq < 1.0e-8) return null;
        float invLen = (float) (1.0 / Math.sqrt(lenSq));
        for (int i = 0; i < 4; i++) q[i] *= invLen;
        return q;
    }

    private static TextColor parseRgbColor(JsonElement el) {
        if (!(el instanceof JsonArray arr) || arr.size() < 3) return null;
        int r = Math.clamp(jsonInt(arr.get(0), 255), 0, 255);
        int g = Math.clamp(jsonInt(arr.get(1), 255), 0, 255);
        int b = Math.clamp(jsonInt(arr.get(2), 255), 0, 255);
        return TextColor.color(r, g, b);
    }

    private static int[] parseBrightness(JsonElement el) {
        if (el instanceof JsonArray arr && arr.size() >= 2) {
            return new int[]{
                    Math.clamp(jsonInt(arr.get(0), 15), 0, 15),
                    Math.clamp(jsonInt(arr.get(1), 15), 0, 15)
            };
        }
        return new int[]{ 15, 15 };
    }

    private static int jsonInt(JsonElement el, int fallback) {
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) return fallback;
        double v = el.getAsDouble();
        return Double.isFinite(v) ? (int) Math.round(v) : fallback;
    }

    private static List<Keyframe> parseKeyframes(JsonArray arr) {
        if (arr == null || arr.isEmpty()) return List.of();
        int limit = Math.min(arr.size(), MAX_KEYFRAMES);
        List<Keyframe> list = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            if (!(arr.get(i) instanceof JsonObject obj)) continue;
            int atTick = Math.clamp(ScriptCommandCodec.integer(obj, "atTick", 1), 1, MAX_DURATION_TICKS);
            int dur = Math.clamp(ScriptCommandCodec.integer(obj, "durationTicks", 1), 0, MAX_DURATION_TICKS);
            Vec scale = obj.has("scale") ? parseScale(obj.get("scale"), Vec.ONE) : null;
            Vec translation = obj.has("translation") ? ScriptCommandCodec.jsonToVec(obj.get("translation"), Vec.ZERO) : null;
            float[] leftRot = parseQuaternion(obj.get("leftRotation"));
            float[] rightRot = parseQuaternion(obj.get("rightRotation"));
            Vec position = obj.has("position") ? ScriptCommandCodec.jsonToVec(obj.get("position"), null) : null;
            Float yaw = obj.has("yaw") && obj.get("yaw").isJsonPrimitive() && obj.get("yaw").getAsJsonPrimitive().isNumber()
                    ? (float) obj.get("yaw").getAsDouble() : null;
            Float pitch = obj.has("pitch") && obj.get("pitch").isJsonPrimitive() && obj.get("pitch").getAsJsonPrimitive().isNumber()
                    ? (float) obj.get("pitch").getAsDouble() : null;
            String text = obj.has("text") ? ScriptCommandCodec.string(obj, "text", null) : null;
            TextColor color = parseRgbColor(obj.get("color"));
            CustomModelData cmdData = parseCustomModelData(obj.get("customModelData"));
            list.add(new Keyframe(atTick, dur, scale, translation, leftRot, rightRot, position, yaw, pitch, text, color, cmdData));
        }
        return list;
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
            // 不正なキー文字列は既定値へフォールバックする。
            return fallback;
        }
    }
}
