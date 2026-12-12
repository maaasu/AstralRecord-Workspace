package dev.astralrecord.server.feature.skill;

import dev.astralrecord.server.feature.player.setting.PlayerSettingKey;
import dev.astralrecord.server.feature.player.setting.PlayerSettings;
import dev.astralrecord.server.feature.skill.effect.SkillEffects;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

/**
 * 冒険者スキル（スマッシュ・クイックショット・ブラストアロー・マナバースト・ライトニングボルト）の
 * Java 版 3D モデル演出（ItemDisplay 補間）＋属性カラー対応コアーシェーダー VFX（TextDisplay）。
 * 統合版閲覧者へは一切送信しない。
 */
public final class AdventurerSkillVisuals {
    private static final Key VFX_FONT = Key.key("astralrecord:skill_vfx");
    private static final String GLYPH_RING = "\uE600";
    private static final String GLYPH_FLARE = "\uE601";
    private static final int PALETTE_ASTRAL = 252;
    private static final int PALETTE_AMBER = 251;
    private static final int PALETTE_JADE = 250;
    private static final int PALETTE_VOLT = 249;

    private static final ItemStack SMASH_ARC = modelItem("astralrecord:skill_smash_arc");
    private static final ItemStack SMASH_SHOCKWAVE = modelItem("astralrecord:skill_smash_shockwave");
    private static final ItemStack QUICK_SHOT_BOLT = modelItem("astralrecord:skill_quick_shot_bolt");
    private static final ItemStack QUICK_SHOT_IMPACT = modelItem("astralrecord:skill_quick_shot_impact");
    private static final ItemStack BLAST_ARROW_BOLT = modelItem("astralrecord:skill_blast_arrow_bolt");
    private static final ItemStack BLAST_ARROW_EXPLOSION = modelItem("astralrecord:skill_blast_arrow_explosion");
    private static final ItemStack MANA_BURST_WAVE = modelItem("astralrecord:skill_mana_burst_wave");
    private static final ItemStack MANA_BURST_HIT = modelItem("astralrecord:skill_mana_burst_hit");
    private static final ItemStack LIGHTNING_ORB = modelItem("astralrecord:skill_lightning_bolt_orb");
    private static final ItemStack LIGHTNING_CHAIN = modelItem("astralrecord:skill_lightning_bolt_chain");
    private static final ItemStack LIGHTNING_IMPACT = modelItem("astralrecord:skill_lightning_bolt_impact");

    private static final int MAX_ACTIVE = 128;
    private static final int MAX_VIEWERS = 32;
    private static final double RANGE_SQUARED = 36.0 * 36.0;

    private final Predicate<Player> javaReady;
    private final List<Track> active = new ArrayList<>();
    private long tick;

    public AdventurerSkillVisuals(Predicate<Player> javaReady) {
        this.javaReady = javaReady;
    }

    public synchronized Set<Player> showSmashSwing(Player source, Vec origin, Vec direction, double reach) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return Set.of();
        var pos = new Pos(origin.x(), origin.y(), origin.z()).withDirection(direction);
        var viewers = eligibleViewers(source, world, pos);
        if (viewers.isEmpty()) return Set.of();
        double size = Math.max(2.0, reach);
        spawnItemTrack(world, pos, viewers, SMASH_ARC, new Vec(size * 0.45, size * 0.9, size * 0.9),
                qAxisX(-42.0), 7, (entity, age) -> {
            if (age == 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(3);
                    meta.setLeftRotation(qAxisX(36.0));
                    meta.setScale(new Vec(size * 0.55, size * 1.05, size * 1.05));
                });
                return true;
            }
            if (age == 4) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(3);
                    meta.setLeftRotation(qAxisX(52.0));
                    meta.setScale(new Vec(0.05, size * 1.1, size * 1.1));
                });
                return true;
            }
            return false;
        });
        return Set.copyOf(viewers);
    }

    public synchronized Set<Player> showSmashImpact(Player source, Vec impact, double radius) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return Set.of();
        var pos = new Pos(impact.x(), impact.y() + 0.08, impact.z());
        var viewers = eligibleViewers(source, world, pos);
        if (viewers.isEmpty()) return Set.of();
        double diam = Math.max(1.6, radius * 2.0);
        spawnItemTrack(world, pos, viewers, SMASH_SHOCKWAVE, new Vec(diam * 0.35, diam * 0.55, diam * 0.35),
                qAxisY(0.0), 8, (entity, age) -> {
            if (age == 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(3);
                    meta.setLeftRotation(qAxisY(45.0));
                    meta.setScale(new Vec(diam, diam * 0.72, diam));
                });
                return true;
            }
            if (age == 4) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(4);
                    meta.setLeftRotation(qAxisY(90.0));
                    meta.setScale(new Vec(diam * 1.15, 0.06, diam * 1.15));
                });
                return true;
            }
            return false;
        });
        var ringPos = new Pos(impact.x(), impact.y() + 0.12, impact.z(), 0f, 90f);
        spawnShaderVfx(world, ringPos, viewers, GLYPH_RING, PALETTE_AMBER, 0, diam * 0.45, diam * 1.15, 8, BillboardConstraints.FIXED);
        return Set.copyOf(viewers);
    }

    public synchronized SkillEffects.ProjectileVisual launchQuickShot(Player source, Vec origin, Vec aim) {
        return launchProjectile(source, origin, aim, QUICK_SHOT_BOLT, new Vec(0.42, 0.42, 1.35), 24.0, PALETTE_JADE, 0.9);
    }

    public synchronized Set<Player> showQuickShotImpact(Player source, Vec impact) {
        return showBurst(source, impact, QUICK_SHOT_IMPACT, 0.5, 1.45, 6, PALETTE_JADE, 1, 0.85, 1.65);
    }

    public synchronized SkillEffects.ProjectileVisual launchBlastArrow(Player source, Vec origin, Vec aim) {
        return launchProjectile(source, origin, aim, BLAST_ARROW_BOLT, new Vec(0.55, 0.55, 1.55), 18.0, PALETTE_AMBER, 1.1);
    }

    public synchronized Set<Player> showBlastArrowExplosion(Player source, Vec center, double radius) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return Set.of();
        var pos = new Pos(center.x(), center.y(), center.z());
        var viewers = eligibleViewers(source, world, pos);
        if (viewers.isEmpty()) return Set.of();
        double diam = Math.max(2.0, radius * 2.0);
        spawnItemTrack(world, pos, viewers, BLAST_ARROW_EXPLOSION, new Vec(diam * 0.32), qAxisY(0.0), 9, (entity, age) -> {
            if (age == 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(3);
                    meta.setLeftRotation(qAxisY(55.0));
                    meta.setScale(new Vec(diam * 1.02, diam * 0.95, diam * 1.02));
                });
                return true;
            }
            if (age == 4) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(5);
                    meta.setLeftRotation(qAxisY(120.0));
                    meta.setScale(new Vec(diam * 1.18, 0.08, diam * 1.18));
                });
                return true;
            }
            return false;
        });
        var ringPos = new Pos(center.x(), center.y() + 0.08, center.z(), 0f, 90f);
        spawnShaderVfx(world, ringPos, viewers, GLYPH_RING, PALETTE_AMBER, 0, diam * 0.4, diam * 1.18, 8, BillboardConstraints.FIXED);
        spawnShaderVfx(world, pos, viewers, GLYPH_FLARE, PALETTE_AMBER, 1, 1.0, diam * 0.75, 6, BillboardConstraints.CENTER);
        return Set.copyOf(viewers);
    }

    public synchronized Set<Player> showManaBurst(Player source, Vec origin, Vec forward, double extent) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return Set.of();
        var pos = new Pos(origin.x(), origin.y(), origin.z()).withDirection(forward);
        var viewers = eligibleViewers(source, world, pos);
        if (viewers.isEmpty()) return Set.of();
        double reach = Math.max(1.8, extent);
        spawnItemTrack(world, pos, viewers, MANA_BURST_WAVE, new Vec(reach * 0.35, reach * 0.35, reach * 0.30),
                qAxisZ(0.0), 8, (entity, age) -> {
            if (age == 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(3);
                    meta.setScale(new Vec(reach * 1.02, reach * 0.55, reach * 1.02));
                });
                return true;
            }
            if (age == 4) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(4);
                    meta.setScale(new Vec(reach * 1.16, 0.06, reach * 1.14));
                });
                return true;
            }
            return false;
        });
        var ringPos = new Pos(origin.x() + forward.x() * (reach * 0.45), origin.y() - 0.35,
                origin.z() + forward.z() * (reach * 0.45), pos.yaw(), 90f);
        spawnShaderVfx(world, ringPos, viewers, GLYPH_RING, PALETTE_ASTRAL, 0, 1.2, reach * 1.1, 8, BillboardConstraints.FIXED);
        return Set.copyOf(viewers);
    }

    public synchronized Set<Player> showManaBurstHit(Player source, Vec center) {
        return showBurst(source, center, MANA_BURST_HIT, 0.55, 1.5, 6, PALETTE_ASTRAL, 1, 0.85, 1.75);
    }

    public synchronized SkillEffects.ProjectileVisual launchLightningBolt(Player source, Vec origin, Vec aim) {
        return launchProjectile(source, origin, aim, LIGHTNING_ORB, new Vec(0.75, 0.75, 0.75), 35.0, PALETTE_VOLT, 1.05);
    }

    public synchronized Set<Player> showLightningBoltImpact(Player source, Vec impact) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return Set.of();
        var pos = new Pos(impact.x(), impact.y(), impact.z());
        var viewers = eligibleViewers(source, world, pos);
        if (viewers.isEmpty()) return Set.of();
        spawnBurstTo(world, pos, viewers, LIGHTNING_IMPACT, 0.65, 1.85, 7);
        var ringPos = new Pos(impact.x(), impact.y() + 0.08, impact.z(), 0f, 90f);
        spawnShaderVfx(world, ringPos, viewers, GLYPH_RING, PALETTE_VOLT, 0, 0.9, 2.5, 7, BillboardConstraints.FIXED);
        spawnShaderVfx(world, pos, viewers, GLYPH_FLARE, PALETTE_VOLT, 2, 0.9, 2.0, 6, BillboardConstraints.CENTER);
        return Set.copyOf(viewers);
    }

    public synchronized Set<Player> showLightningBoltChain(Player source, Vec from, Vec to) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return Set.of();
        Vec delta = to.sub(from);
        double dist = delta.length();
        if (dist < 0.05) return Set.of();
        Vec dir = delta.div(dist);
        var startPos = new Pos(from.x(), from.y(), from.z()).withDirection(dir);
        var endPos = new Pos(to.x(), to.y(), to.z()).withDirection(dir);
        var viewers = eligibleViewers(source, world, endPos);
        if (viewers.isEmpty()) return Set.of();

        spawnItemTrack(world, startPos, viewers, LIGHTNING_CHAIN, new Vec(0.52, 0.52, dist), qAxisZ(0.0), 6, (entity, age) -> {
            if (age == 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(2);
                    meta.setLeftRotation(qAxisZ(75.0));
                    meta.setScale(new Vec(0.64, 0.64, dist));
                });
                return true;
            }
            if (age == 3) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(3);
                    meta.setLeftRotation(qAxisZ(150.0));
                    meta.setScale(new Vec(0.08, 0.08, dist));
                });
                return true;
            }
            return false;
        });
        spawnBurstTo(world, endPos, viewers, LIGHTNING_IMPACT, 0.5, 1.4, 6);
        spawnShaderVfx(world, endPos, viewers, GLYPH_FLARE, PALETTE_VOLT, 2, 0.75, 1.6, 5, BillboardConstraints.CENTER);
        return Set.copyOf(viewers);
    }

    public synchronized void tick() {
        tick++;
        active.removeIf(track -> {
            int age = (int) (tick - track.started());
            var entity = track.entity();
            int id = entity.getEntityId();
            if (age >= track.duration()) {
                track.viewers().forEach(viewer -> destroy(viewer, id));
                return true;
            }
            boolean changed = track.updater().update(entity, age);
            var metadata = changed ? entity.getMetadataPacket() : null;
            track.viewers().removeIf(viewer -> {
                if (eligible(viewer, track.world(), track.position())) {
                    try {
                        if (metadata != null) viewer.sendPacket(metadata);
                        return false;
                    } catch (RuntimeException failed) {
                        // 送信失敗の閲覧者だけ外す。
                    }
                }
                destroy(viewer, id);
                return true;
            });
            return track.viewers().isEmpty();
        });
    }

    private SkillEffects.ProjectileVisual launchProjectile(Player source, Vec origin, Vec aim, ItemStack model,
                                                           Vec scale, double spinPerTick, int palette, double flareWidth) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return SkillEffects.ProjectileVisual.NONE;
        var pos = new Pos(origin.x(), origin.y(), origin.z()).withDirection(aim);
        var viewers = eligibleViewers(source, world, pos);
        if (viewers.isEmpty()) return SkillEffects.ProjectileVisual.NONE;

        spawnShaderVfx(world, pos, viewers, GLYPH_FLARE, palette, 1, flareWidth * 0.65, flareWidth * 1.4, 5, BillboardConstraints.CENTER);

        var entity = new Entity(EntityType.ITEM_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(model);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setBrightness(15, 15);
            meta.setShadowRadius(0f);
            meta.setShadowStrength(0f);
            meta.setScale(scale);
            meta.setPosRotInterpolationDuration(1);
            meta.setTransformationInterpolationDuration(1);
        });
        var spawn = new SpawnEntityPacket(entity.getEntityId(), UUID.randomUUID(), EntityType.ITEM_DISPLAY,
                pos, pos.yaw(), 0, Vec.ZERO);
        var metadata = entity.getMetadataPacket();
        var shown = new ArrayList<Player>(viewers.size());
        for (Player viewer : viewers) {
            try {
                viewer.sendPacket(spawn);
                viewer.sendPacket(metadata);
                shown.add(viewer);
            } catch (RuntimeException failed) {
                destroy(viewer, entity.getEntityId());
            }
        }
        if (shown.isEmpty()) return SkillEffects.ProjectileVisual.NONE;

        Set<Player> viewerSet = Set.copyOf(shown);
        int id = entity.getEntityId();
        float yaw = pos.yaw();
        float pitch = pos.pitch();
        return new SkillEffects.ProjectileVisual() {
            private int step;
            private boolean closed;

            @Override public Set<Player> viewers() { return viewerSet; }

            @Override public void move(Vec point) {
                if (closed) return;
                step++;
                var next = new Pos(point.x(), point.y(), point.z(), yaw, pitch);
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(1);
                    meta.setLeftRotation(qAxisZ(step * spinPerTick));
                });
                var tp = new EntityTeleportPacket(id, next, Vec.ZERO, 0, false);
                var metaPacket = entity.getMetadataPacket();
                for (Player viewer : shown) {
                    if (!playing(viewer) || viewer.getInstance() != world) continue;
                    try {
                        viewer.sendPacket(tp);
                        viewer.sendPacket(metaPacket);
                    } catch (RuntimeException ignored) { /* 終了時に撤去 */ }
                }
            }

            @Override public void close() {
                if (closed) return;
                closed = true;
                shown.forEach(viewer -> destroy(viewer, id));
            }
        };
    }

    private Set<Player> showBurst(Player source, Vec center, ItemStack model, double startScale, double endScale,
                                  int duration, int palette, int kind, double flareStart, double flareEnd) {
        var world = source.getInstance();
        if (world == null || active.size() >= MAX_ACTIVE) return Set.of();
        var pos = new Pos(center.x(), center.y(), center.z());
        var viewers = eligibleViewers(source, world, pos);
        if (viewers.isEmpty()) return Set.of();
        spawnBurstTo(world, pos, viewers, model, startScale, endScale, duration);
        spawnShaderVfx(world, pos, viewers, GLYPH_FLARE, palette, kind, flareStart, flareEnd, Math.max(5, duration), BillboardConstraints.CENTER);
        return Set.copyOf(viewers);
    }

    private void spawnBurstTo(Instance world, Pos pos, List<Player> viewers, ItemStack model,
                              double startScale, double endScale, int duration) {
        int mid = Math.max(2, duration / 2);
        spawnItemTrack(world, pos, viewers, model, new Vec(startScale), qAxisY(0.0), duration, (entity, age) -> {
            if (age == 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(mid);
                    meta.setLeftRotation(qMul(qAxisZ(35.0), qAxisY(80.0)));
                    meta.setScale(new Vec(endScale));
                });
                return true;
            }
            if (age == mid + 1) {
                entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(Math.max(1, duration - age));
                    meta.setLeftRotation(qMul(qAxisZ(75.0), qAxisY(150.0)));
                    meta.setScale(new Vec(0.12));
                });
                return true;
            }
            return false;
        });
    }

    private void spawnItemTrack(Instance world, Pos position, List<Player> viewers, ItemStack item,
                                Vec scale, float[] rotation, int duration, Updater updater) {
        if (active.size() >= MAX_ACTIVE) return;
        var entity = new Entity(EntityType.ITEM_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(ItemDisplayMeta.class, meta -> {
            meta.setItemStack(item);
            meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
            meta.setBrightness(15, 15);
            meta.setShadowRadius(0f);
            meta.setShadowStrength(0f);
            meta.setScale(scale);
            meta.setLeftRotation(rotation);
            meta.setTransformationInterpolationDuration(0);
        });
        sendSpawn(entity, world, position, viewers, duration, updater);
    }

    private void spawnShaderVfx(Instance world, Pos position, List<Player> viewers, String glyph, int paletteG,
                                int kind, double startWidth, double endWidth, int duration, BillboardConstraints billboard) {
        if (active.size() >= MAX_ACTIVE) return;
        var entity = new Entity(EntityType.TEXT_DISPLAY);
        entity.setNoGravity(true);
        entity.editEntityMeta(TextDisplayMeta.class, meta -> {
            meta.setTranslation(new Vec(0, -startWidth / 2.0, 0));
            meta.setScale(new Vec(startWidth / 0.4));
            meta.setBillboardRenderConstraints(billboard);
            meta.setBrightness(15, 15);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setText(shaderGlyph(glyph, paletteG, kind, 0));
        });
        sendSpawn(entity, world, position, viewers, duration, (display, age) -> {
            double progress = Math.min(1.0, age / (double) Math.max(1, duration - 1));
            int phase = Math.min(15, Math.max(1, (int) Math.round(progress * 15.0)));
            double width = startWidth + (endWidth - startWidth) * progress;
            display.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setTransformationInterpolationStartDelta(0);
                meta.setTransformationInterpolationDuration(1);
                meta.setTranslation(new Vec(0, -width / 2.0, 0));
                meta.setScale(new Vec(width / 0.4));
                meta.setText(shaderGlyph(glyph, paletteG, kind, phase));
            });
            return true;
        });
    }

    private void sendSpawn(Entity entity, Instance world, Pos position, List<Player> viewers,
                           int duration, Updater updater) {
        var spawn = new SpawnEntityPacket(entity.getEntityId(), UUID.randomUUID(), entity.getEntityType(),
                position, position.yaw(), 0, Vec.ZERO);
        var metadata = entity.getMetadataPacket();
        var shown = new ArrayList<Player>(viewers.size());
        for (Player viewer : viewers) {
            try {
                viewer.sendPacket(spawn);
                viewer.sendPacket(metadata);
                shown.add(viewer);
            } catch (RuntimeException failed) {
                destroy(viewer, entity.getEntityId());
            }
        }
        if (!shown.isEmpty()) {
            active.add(new Track(entity, world, position, shown, tick, duration, updater));
        }
    }

    private List<Player> eligibleViewers(Player source, Instance world, Pos position) {
        var candidates = new ArrayList<Player>();
        if (eligible(source, world, position)) candidates.add(source);
        for (Player viewer : world.getPlayers()) {
            if (candidates.size() >= MAX_VIEWERS) break;
            if (viewer != source && eligible(viewer, world, position)) candidates.add(viewer);
        }
        return candidates;
    }

    private boolean eligible(Player viewer, Instance world, Pos point) {
        return !BedrockInventoryBridge.isBedrock(viewer)
                && playing(viewer)
                && viewer.getInstance() == world
                && viewer.getPosition().distanceSquared(point) <= RANGE_SQUARED
                && !"OFF".equals(PlayerSettings.value(viewer, PlayerSettingKey.PARTICLE_DENSITY))
                && javaReady.test(viewer);
    }

    private static boolean playing(Player viewer) {
        return viewer.isOnline() && viewer.getPlayerConnection().getServerState() == ConnectionState.PLAY;
    }

    private static void destroy(Player viewer, int id) {
        if (!playing(viewer)) return;
        try { viewer.sendPacket(new DestroyEntitiesPacket(id)); }
        catch (RuntimeException failed) { /* 接続終了時の自動撤去に任せる。 */ }
    }

    private static Component shaderGlyph(String glyph, int paletteG, int kind, int phase) {
        int g = Math.max(249, Math.min(252, paletteG));
        int blue = Math.max(1, Math.min(63, ((kind & 3) << 4) | (phase & 15)));
        return Component.text(glyph).font(VFX_FONT).color(TextColor.color(254, g, blue));
    }

    private static ItemStack modelItem(String modelId) {
        return ItemStack.builder(Material.PAPER).set(DataComponents.ITEM_MODEL, modelId).build();
    }

    private static float[] qAxisX(double degrees) {
        double half = Math.toRadians(degrees) * 0.5;
        return new float[]{(float) Math.sin(half), 0f, 0f, (float) Math.cos(half)};
    }

    private static float[] qAxisY(double degrees) {
        double half = Math.toRadians(degrees) * 0.5;
        return new float[]{0f, (float) Math.sin(half), 0f, (float) Math.cos(half)};
    }

    private static float[] qAxisZ(double degrees) {
        double half = Math.toRadians(degrees) * 0.5;
        return new float[]{0f, 0f, (float) Math.sin(half), (float) Math.cos(half)};
    }

    private static float[] qMul(float[] a, float[] b) {
        return new float[]{
                a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
                a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
                a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
                a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]
        };
    }

    @FunctionalInterface
    private interface Updater {
        boolean update(Entity entity, int age);
    }

    private record Track(Entity entity, Instance world, Pos position, List<Player> viewers,
                         long started, int duration, Updater updater) {}
}
