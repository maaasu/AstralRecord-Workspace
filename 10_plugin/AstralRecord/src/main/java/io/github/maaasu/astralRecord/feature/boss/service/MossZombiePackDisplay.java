package io.github.maaasu.astralRecord.feature.boss.service;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.WrappedDataValue;
import com.comphenix.protocol.wrappers.WrappedDataWatcher;
import io.github.maaasu.astralRecord.feature.mob.skill.middleearth.MossZombieMotion;
import io.github.maaasu.astralRecord.feature.player.AstPlayerCache;
import io.github.maaasu.astralRecord.feature.resourcepack.service.ResourcePackService;
import io.github.maaasu.astralRecord.infrastructure.logging.LogId;
import io.github.maaasu.astralRecord.infrastructure.logging.Logger;
import io.github.maaasu.astralRecord.shared.display.PacketEntityIdAllocator;
import io.github.maaasu.astralRecord.shared.effect.ParticleDisplayService;
import io.papermc.paper.event.packet.PlayerChunkUnloadEvent;
import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 遺跡ボスの実体と通常攻撃は維持し、対応パックにだけ外観を出します。
 * Mob スキルが要求した攻撃姿勢を、Java は姿勢モデル、統合版は {@code astralrecord:motion} で表示します。
 */
final class MossZombiePackDisplay implements Listener {
    static final String BOSS_ID = "morgras";
    // Geyser 拡張と共有する表示専用 UUID マーカー。実体の entity ID は変えない。
    private static final long BEDROCK_MARKER = 0x4153544D4F535331L;
    // ASTMOSM1。統合版の攻撃姿勢を Geyser 拡張へ渡す一時 TextDisplay の UUID 上位64bit。
    private static final long BEDROCK_MOTION = 0x4153544D4F534D31L;
    // ASTMOSF1。技の演出を Geyser 拡張へ渡す TextDisplay の UUID 上位64bit。下位は形状・幅・長さ・高さ。
    private static final long BEDROCK_EFFECT = 0x4153544D4F534631L;
    private static final int INVISIBLE = 0x20;
    private static final int GLOWING = 0x40;
    private static final int STEP_TICKS = 5;
    private static final int EFFECT_FRAMES = 4;
    private static final int MAX_EFFECTS = 48;
    private static final double EFFECT_VIEW_DISTANCE = 64.0D;
    private final Plugin plugin;
    private final ResourcePackService packs;
    private final MorgrasRefugeDisplay refuges;
    private final NamespacedKey templateKey;
    private final ProtocolManager protocol = ProtocolLibrary.getProtocolManager();
    private final Map<Integer, Tracking> tracking = new ConcurrentHashMap<>();
    private final Map<UUID, Body> bodies = new HashMap<>();
    private final ModelFrames normal = new ModelFrames(false);
    private final ModelFrames hurt = new ModelFrames(true);
    private final Map<MossZombieMotion.EffectStyle, List<ItemStack>> effectItems = effectItems();
    private final Map<UUID, List<Effect>> effects = new HashMap<>();
    private final PacketAdapter packets;
    private @Nullable MossZombieMotion motion;
    private long clock;

    MossZombiePackDisplay(Plugin plugin, ResourcePackService packs, ParticleDisplayService particles) {
        this.plugin = plugin;
        this.packs = packs;
        this.refuges = new MorgrasRefugeDisplay(plugin, particles,
            player -> !isBedrock(player) && packs.hasJavaMossZombieRefuge(player.getUniqueId()));
        this.templateKey = new NamespacedKey(plugin, "mob_template_id");
        packets = new PacketAdapter(plugin, PacketType.Play.Server.BUNDLE,
            PacketType.Play.Server.SPAWN_ENTITY, PacketType.Play.Server.ENTITY_METADATA) {
            @Override
            public void onPacketSending(PacketEvent event) {
                if (tracking.isEmpty()) return;
                try {
                    PacketContainer old = event.getPacket();
                    PacketContainer updated = rewrite(event.getPlayer(), old);
                    if (old != updated) event.setPacket(updated);
                } catch (RuntimeException exception) {
                    Logger.log(LogId.E_6515, exception);
                }
            }
        };
    }

    /**
     * @param motion Mob スキルと共有する攻撃姿勢と演出。null なら待機・歩行だけを表示します。
     *               演出の受け口は {@link #start()} で接続し、期限切れを回収できる間だけ受け付けます
     */
    void setMotion(@Nullable MossZombieMotion motion) {
        if (this.motion != null) {
            this.motion.setEffectSink(null);
            this.motion.setRefugeSink(null);
        }
        this.motion = motion;
    }

    void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        protocol.addPacketListener(packets);
        if (motion != null) {
            motion.setEffectSink(this::showEffects);
            motion.setRefugeSink(refuges);
        }
    }

    void stop() {
        for (UUID id : List.copyOf(bodies.keySet())) clear(id);
        for (UUID id : List.copyOf(effects.keySet())) clearEffects(id);
        protocol.removePacketListener(packets);
        HandlerList.unregisterAll(this);
        tracking.clear();
        refuges.clearAll();
        if (motion != null) {
            motion.setEffectSink(null);
            motion.setRefugeSink(null);
            motion.clearAll();
        }
    }

    /**
     * Mob スキルの演出を所有個体に関連付けます。危険範囲の正確な形は従来の床粒子も示します。
     * @param bossId 所有個体 @param shapes 表示する演出 @param duration 表示tick数
     * @return この呼び出しで作った演出だけを解除する処理
     */
    private Runnable showEffects(UUID bossId, List<MossZombieMotion.Effect> shapes, long duration) {
        List<Effect> owned = effects.computeIfAbsent(bossId, ignored -> new ArrayList<>());
        List<Effect> created = new ArrayList<>();
        for (MossZombieMotion.Effect shape : shapes) {
            if (owned.size() >= MAX_EFFECTS) break;
            Effect effect = new Effect(shape, clock, clock + duration);
            owned.add(effect);
            created.add(effect);
        }
        syncEffects(owned, clock);
        return () -> {
            for (Effect effect : created) if (owned.remove(effect)) effect.remove();
        };
    }

    /** @param tick 毎tickの共通時計。期限切れと閲覧者を確認し、Java版のフレームを進めます */
    void animate(long tick) {
        clock = tick;
        refuges.tick(tick);
        for (var entry : bodies.entrySet()) {
            Body body = entry.getValue();
            if (!body.source.isValid() || body.source.isDead()
                    || body.world != body.source.getWorld()) continue;
            try {
                MossZombieMotion.Frame next = frame(entry.getKey());
                boolean change = next.bedrockPose() != body.attack.bedrockPose();
                body.attack = next;
                if (change) {
                    Location at = body.source.getLocation();
                    long state = BossBedrockMotion.state(next.bedrockPose().bedrock(), false, at.getYaw());
                    for (Player viewer : body.source.getTrackedBy()) {
                        if (isBedrock(viewer)) syncMotion(body.tracking, viewer, body.source, at, state);
                    }
                }
                if (body.model != null && body.model.isValid()) advanceBody(body);
            } catch (RuntimeException exception) {
                Logger.log(LogId.E_6515, exception);
            }
        }
        effects.values().removeIf(owned -> {
            syncEffects(owned, tick);
            return owned.isEmpty();
        });
    }

    /** @param bossId 破棄・帰還した個体の演出をすべて回収します */
    private void clearEffects(UUID bossId) {
        List<Effect> owned = effects.remove(bossId);
        if (owned != null) for (Effect effect : owned) effect.remove();
    }

    /** @param owned 同じ個体の演出群 @param tick 現在tick */
    private void syncEffects(List<Effect> owned, long tick) {
        Iterator<Effect> iterator = owned.iterator();
        while (iterator.hasNext()) {
            Effect effect = iterator.next();
            try {
                if (tick >= effect.ends) {
                    iterator.remove();
                    effect.remove();
                } else {
                    if (effect.started == tick || tick % STEP_TICKS == 0) effect.syncViewers(tick);
                    effect.animate(tick);
                }
            } catch (RuntimeException exception) {
                iterator.remove();
                effect.remove();
                Logger.log(LogId.E_6515, exception);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(PlayerChunkUnloadEvent event) {
        refuges.forgetChunk(event.getPlayer(), event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrack(PlayerTrackEntityEvent event) {
        Entity source = event.getEntity();
        if (source.getType() != EntityType.ZOMBIE || !BOSS_ID.equals(
            source.getPersistentDataContainer().get(templateKey, PersistentDataType.STRING))) return;
        // 新しい統合版エンティティは姿勢0で生成されるため、次の更新で現在の姿勢を送り直す。
        track(source).bedrockMotion.remove(event.getPlayer().getUniqueId());
    }

    private Tracking track(Entity source) {
        UUID uuid = source.getUniqueId();
        return tracking.compute(source.getEntityId(), (id, previous) -> previous != null && previous.source.equals(uuid)
            ? previous : new Tracking(uuid));
    }

    void update(UUID bossId, Entity source, long tick) {
        if (source.getType() != EntityType.ZOMBIE) return;
        Body body = bodies.get(bossId);
        if (body != null && (body.source != source || body.world != source.getWorld())) {
            clear(bossId);
            body = null;
        }
        Tracking state = track(source);
        if (body == null) {
            body = new Body(source, state);
            bodies.put(bossId, body);
        }
        Set<Player> sourceViewers = source.getTrackedBy();
        Set<Player> suitable = new HashSet<>();
        for (Player viewer : sourceViewers) {
            if (javaReady(viewer)) suitable.add(viewer);
        }
        if (body.model != null && !body.model.isValid()) {
            body.viewers.clear();
            body.model = null;
            body.gait.advance(0.0D, true);
        }
        Location now = source.getLocation();
        now.setPitch(0.0F);
        body.attack = frame(bossId);
        ItemStack item = bodyItem(body);
        if (body.model == null && !suitable.isEmpty()) {
            body.model = source.getWorld().spawn(now, ItemDisplay.class, display -> {
                display.setVisibleByDefault(false);
                display.setPersistent(false);
                display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                display.setItemStack(item);
                display.setViewRange(2.0F);
            });
            body.position = now;
            body.rendered = item;
        }
        if (body.model != null) {
            ItemDisplay display = body.model;
            applyBodyItem(body, item);
            if (display.isGlowing() != source.isGlowing()) display.setGlowing(source.isGlowing());
            body.viewers.removeIf(viewer -> {
                if (suitable.contains(viewer)) return false;
                if (viewer.isOnline()) viewer.hideEntity(plugin, display);
                return true;
            });
            for (Player viewer : suitable) {
                if (body.viewers.add(viewer)) viewer.showEntity(plugin, display);
            }
        }
        Set<UUID> stillTracking = new HashSet<>();
        long bedrockState = BossBedrockMotion.state(body.attack.bedrockPose().bedrock(), false, now.getYaw());
        for (Player viewer : sourceViewers) {
            UUID viewerId = viewer.getUniqueId();
            stillTracking.add(viewerId);
            if (isBedrock(viewer)) {
                syncMotion(state, viewer, source, now, bedrockState);
                continue;
            }
            boolean hide = suitable.contains(viewer) && body.model != null && body.model.getTrackedBy().contains(viewer);
            if (hide) {
                if (state.masked.add(viewerId) && !sendFlags(viewer, source, true)) state.masked.remove(viewerId);
            } else if (state.masked.contains(viewerId) && sendFlags(viewer, source, false)) {
                state.masked.remove(viewerId);
            }
        }
        state.masked.retainAll(stillTracking);
        state.bedrockMotion.keySet().retainAll(stillTracking);
        if (suitable.isEmpty() && body.model != null) {
            body.model.remove();
            body.model = null;
            body.gait.advance(0.0D, true);
        }
    }

    private MossZombieMotion.Frame frame(UUID bossId) {
        return motion == null ? MossZombieMotion.Frame.IDLE : motion.frame(bossId);
    }

    private void syncMotion(Tracking tracking, Player viewer, Entity source, Location position, long state) {
        UUID id = viewer.getUniqueId();
        var sent = tracking.bedrockMotion.get(id);
        if (shouldSendBedrockMotion(sent, state) && sendMotion(viewer, source.getEntityId(), position, state)) {
            // 追跡開始時はマーカーが本体に先行する場合があるので、一度だけ再送する。
            tracking.bedrockMotion.put(id, new BedrockMotionDelivery(state, sent == null));
        }
    }

    /** 生存中にHPが減った個体のモデルを4tick赤くし、統合版には実体の被弾イベントを送ります。 */
    void hurt(UUID bossId, Entity source, long tick) {
        try {
            Body body = bodies.get(bossId);
            if (body == null) {
                body = new Body(source, track(source));
                bodies.put(bossId, body);
            }
            if (body.source != source || body.hurtUntil == tick + 4L) return;
            body.hurtUntil = tick + 4L;
            if (body.model != null && body.model.isValid()) applyBodyItem(body, bodyItem(body));
            PacketContainer packet = null;
            for (Player viewer : source.getTrackedBy()) {
                if (!isBedrock(viewer)) continue;
                if (packet == null) packet = BossBedrockHurt.create(source);
                send(viewer, packet);
            }
        } catch (RuntimeException exception) {
            Logger.log(LogId.E_6515, exception);
        }
    }

    static boolean shouldSendBedrockMotion(BedrockMotionDelivery sent, long state) {
        return sent == null || sent.repeatPending() || sent.state() != state;
    }

    record BedrockMotionDelivery(long state, boolean repeatPending) {}

    void retain(Set<UUID> active) {
        for (UUID id : List.copyOf(bodies.keySet())) {
            if (!active.contains(id)) clear(id);
        }
        for (UUID id : List.copyOf(effects.keySet())) {
            if (!active.contains(id)) clear(id);
        }
        tracking.entrySet().removeIf(e -> plugin.getServer().getEntity(e.getValue().source) == null);
    }

    void clear(UUID bossId) {
        refuges.clear(bossId);
        if (motion != null) motion.clear(bossId);
        clearEffects(bossId);
        Body body = bodies.remove(bossId);
        if (body == null) return;
        tracking.remove(body.source.getEntityId(), body.tracking);
        if (body.model != null) body.model.remove();
        if (body.source.isValid()) {
            for (Player viewer : body.source.getTrackedBy()) {
                if (body.tracking.masked.contains(viewer.getUniqueId())) sendFlags(viewer, body.source, false);
            }
        }
    }

    private PacketContainer rewrite(Player viewer, PacketContainer packet) {
        if (packet.getType() == PacketType.Play.Server.BUNDLE) {
            Iterable<PacketContainer> children = packet.getPacketBundles().readSafely(0);
            if (children == null) return packet;
            List<PacketContainer> result = new ArrayList<>();
            boolean changed = false;
            for (PacketContainer child : children) {
                PacketContainer updated = rewrite(viewer, child);
                result.add(updated);
                changed |= updated != child;
                if (child.getType() == PacketType.Play.Server.SPAWN_ENTITY) {
                    Integer id = child.getIntegers().readSafely(0);
                    Tracking track = id == null ? null : tracking.get(id);
                    if (track != null && track.source.equals(child.getUUIDs().readSafely(0))
                            && track.masked.contains(viewer.getUniqueId()) && javaReady(viewer)) {
                        var serializer = WrappedDataWatcher.Registry.get((Type) Byte.class);
                        result.add(metadata(id, new WrappedDataValue(0, serializer, (byte) INVISIBLE)));
                        changed = true;
                    }
                }
            }
            if (!changed) return packet;
            PacketContainer out = packet.shallowClone();
            out.getPacketBundles().write(0, result);
            return out;
        }
        Integer id = packet.getIntegers().readSafely(0);
        Tracking track = id == null ? null : tracking.get(id);
        if (track == null) return packet;
        if (packet.getType() == PacketType.Play.Server.SPAWN_ENTITY && isBedrock(viewer)
                && track.source.equals(packet.getUUIDs().readSafely(0))) {
            PacketContainer out = packet.shallowClone();
            out.getUUIDs().write(0, new UUID(BEDROCK_MARKER, track.source.getLeastSignificantBits()));
            return out;
        }
        if (packet.getType() == PacketType.Play.Server.ENTITY_METADATA && javaReady(viewer)
                && track.masked.contains(viewer.getUniqueId())) {
            var data = packet.getDataValueCollectionModifier().readSafely(0);
            if (data == null) return packet;
            for (int i = 0; i < data.size(); i++) {
                WrappedDataValue value = data.get(i);
                if (value.getIndex() == 0 && value.getValue() instanceof Byte flags) {
                    List<WrappedDataValue> changed = new ArrayList<>(data);
                    changed.set(i, new WrappedDataValue(0, value.getSerializer(), maskedFlags(flags)));
                    PacketContainer out = packet.shallowClone();
                    out.getDataValueCollectionModifier().write(0, changed);
                    return out;
                }
            }
        }
        return packet;
    }

    /**
     * 統合版の攻撃姿勢を、Geyser 拡張だけが読む一時 TextDisplay で通知します。
     * @param viewer 統合版の閲覧者 @param id 戦闘実体ID @param position 本体位置 @param mode 姿勢・yawの値
     * @return 生成通知を送れた場合 true
     */
    private boolean sendMotion(Player viewer, int id, Location position, long mode) {
        int packetId = PacketEntityIdAllocator.nextEntityId();
        try {
            PacketContainer marker = protocol.createPacket(PacketType.Play.Server.SPAWN_ENTITY);
            marker.getIntegers().write(0, packetId);
            marker.getUUIDs().write(0, new UUID(BEDROCK_MOTION, BossBedrockMotion.payload(id, mode)));
            marker.getEntityTypeModifier().write(0, EntityType.TEXT_DISPLAY);
            marker.getDoubles().write(0, position.getX()).write(1, position.getY()).write(2, position.getZ());
            protocol.sendServerPacket(viewer, marker, false);
            PacketContainer destroy = protocol.createPacket(PacketType.Play.Server.ENTITY_DESTROY);
            destroy.getIntLists().writeSafely(0, List.of(packetId));
            destroy.getIntegerArrays().writeSafely(0, new int[]{packetId});
            protocol.sendServerPacket(viewer, destroy, false);
            return true;
        } catch (RuntimeException exception) {
            Logger.log(LogId.E_6515, exception);
            return false;
        }
    }

    private boolean sendFlags(Player viewer, Entity source, boolean hide) {
        try {
            for (WrappedDataValue value : WrappedDataWatcher.getEntityWatcher(source).toDataValueCollection()) {
                if (value.getIndex() == 0 && value.getValue() instanceof Byte flags) {
                    byte next = hide ? maskedFlags(flags) : flags;
                    protocol.sendServerPacket(viewer, metadata(source.getEntityId(),
                        new WrappedDataValue(0, value.getSerializer(), next)), false);
                    return true;
                }
            }
        } catch (RuntimeException exception) {
            Logger.log(LogId.E_6515, exception);
        }
        return false;
    }

    static byte maskedFlags(byte flags) {
        return (byte) ((flags | INVISIBLE) & ~GLOWING);
    }

    private PacketContainer metadata(int id, WrappedDataValue value) {
        PacketContainer packet = protocol.createPacket(PacketType.Play.Server.ENTITY_METADATA);
        packet.getIntegers().write(0, id);
        packet.getDataValueCollectionModifier().write(0, List.of(value));
        return packet;
    }

    private boolean isBedrock(Player viewer) {
        var player = AstPlayerCache.get(viewer);
        return player == null ? packs.isBedrock(viewer.getName()) : player.isBedrock();
    }

    private boolean javaReady(Player viewer) {
        return !isBedrock(viewer) && packs.hasJavaMossZombiePresentation(viewer.getUniqueId());
    }

    private void advanceBody(Body body) {
        Location now = body.source.getLocation();
        now.setPitch(0.0F);
        // 脚の位相は水平方向の歩みで決める。跳躍や視線だけでは脚を動かさない。
        Location previous = body.position;
        body.position = now;
        boolean teleport = previous == null || previous.distanceSquared(now) > 9.0D;
        double travel = teleport ? 0.0D : Math.hypot(now.getX() - previous.getX(), now.getZ() - previous.getZ());
        body.gait.advance(travel, teleport);
        applyBodyItem(body, bodyItem(body));
        if (!body.model.getLocation().equals(now)) {
            body.model.setTeleportDuration(teleport ? 0 : 1);
            body.model.teleport(now);
        }
    }

    private ItemStack bodyItem(Body body) {
        ModelFrames palette = clock < body.hurtUntil ? hurt : normal;
        if (body.attack.pose() == MossZombieMotion.Pose.NONE) {
            return palette.gait.get(body.gait.frame() + MossZombieGait.LEVELS);
        }
        return palette.attacks.get(body.attack.pose()).get(body.attack.model());
    }

    private static void applyBodyItem(Body body, ItemStack next) {
        if (body.rendered != next) {
            body.model.setItemStack(next);
            body.rendered = next;
        }
    }

    /** アイテムを共有し、毎tickのメタデータ組み立てと同じ姿勢の再送を避けます。 */
    private static final class ModelFrames {
        final List<ItemStack> gait = new ArrayList<>();
        final Map<MossZombieMotion.Pose, List<ItemStack>> attacks = new java.util.EnumMap<>(MossZombieMotion.Pose.class);

        ModelFrames(boolean hurt) {
            for (int i = -MossZombieGait.LEVELS; i <= MossZombieGait.LEVELS; i++) {
                gait.add(item(i == 0 ? null : i > 0 ? "walk_a" : "walk_b", Math.abs(i), hurt));
            }
            for (var pose : MossZombieMotion.Pose.values()) {
                int count = pose.intermediateFrames();
                if (count == 0) continue;
                List<ItemStack> frames = new ArrayList<>();
                for (int i = 0; i <= count; i++) frames.add(item(pose.javaCase(), i, hurt));
                attacks.put(pose, frames);
            }
        }
    }

    private static ItemStack item(String pose, int frame, boolean hurt) {
        ItemStack item = ItemStack.of(Material.PAPER);
        var meta = item.getItemMeta();
        meta.setItemModel(new NamespacedKey("astralrecord", "midgard_moss_zombie"));
        var data = meta.getCustomModelDataComponent();
        if (pose != null) data.setStrings(List.of(pose));
        if (frame > 0) data.setFloats(List.of((float) frame));
        if (hurt) data.setFlags(List.of(true));
        meta.setCustomModelDataComponent(data);
        item.setItemMeta(meta);
        return item;
    }

    /** @return 形状ごとの4フレーム分の Java 版アイテム */
    private static Map<MossZombieMotion.EffectStyle, List<ItemStack>> effectItems() {
        Map<MossZombieMotion.EffectStyle, List<ItemStack>> result = new java.util.EnumMap<>(MossZombieMotion.EffectStyle.class);
        for (MossZombieMotion.EffectStyle style : MossZombieMotion.EffectStyle.values()) {
            List<ItemStack> frames = new ArrayList<>(EFFECT_FRAMES);
            for (int frame = 0; frame < EFFECT_FRAMES; frame++) {
                ItemStack item = ItemStack.of(Material.PAPER);
                var meta = item.getItemMeta();
                meta.setItemModel(new NamespacedKey("astralrecord", style.model()));
                var data = meta.getCustomModelDataComponent();
                data.setFloats(List.of((float) frame));
                meta.setCustomModelDataComponent(data);
                item.setItemMeta(meta);
                frames.add(item);
            }
            result.put(style, List.copyOf(frames));
        }
        return result;
    }

    /** @param blocks 寸法のブロック数 @return 1/32ブロック単位の12ビット値（Geyser 拡張と共有） */
    private static long dimension(float blocks) {
        return Math.clamp(Math.round(blocks * 32), 1, 0xfff);
    }

    /** @param viewer 宛先 @param packet 作成済み通知 @return 送信成功 */
    private boolean send(Player viewer, PacketContainer packet) {
        try {
            protocol.sendServerPacket(viewer, packet, false);
            return true;
        } catch (RuntimeException exception) {
            Logger.log(LogId.E_6515, exception);
            return false;
        }
    }

    /** 技の演出1つの閲覧者・フレーム・寿命を所有します。 */
    private final class Effect {
        private final MossZombieMotion.Effect shape;
        private final long started;
        private final long ends;
        private final Set<Player> java = new HashSet<>();
        private final Set<Player> bedrock = new HashSet<>();
        private ItemDisplay model;
        private PacketContainer spawnPacket;
        private PacketContainer removePacket;
        private int frame = -1;

        private Effect(MossZombieMotion.Effect shape, long started, long ends) {
            this.shape = shape;
            this.started = started;
            this.ends = ends;
        }

        /** @param tick 追跡開始時に必要なフレームの時計 */
        private void syncViewers(long tick) {
            Location position = shape.origin();
            if (position.getWorld() == null
                || !position.getWorld().isChunkLoaded(position.getBlockX() >> 4, position.getBlockZ() >> 4)) return;
            var nearby = position.getWorld().getNearbyPlayers(position, EFFECT_VIEW_DISTANCE);
            if (model != null && !model.isValid()) {
                model = null;
                java.clear();
            }
            java.removeIf(viewer -> {
                if (nearby.contains(viewer) && javaReady(viewer)) return false;
                if (viewer.isOnline() && model != null) viewer.hideEntity(plugin, model);
                return true;
            });
            bedrock.removeIf(viewer -> {
                if (nearby.contains(viewer) && isBedrock(viewer)) return false;
                if (viewer.isOnline() && removePacket != null) send(viewer, removePacket);
                return true;
            });
            for (Player viewer : nearby) {
                if (javaReady(viewer)) {
                    if (model == null) {
                        frame = frameAt(tick);
                        model = spawnEffect(position, effectItems.get(shape.style()).get(frame));
                    }
                    if (java.add(viewer)) viewer.showEntity(plugin, model);
                } else if (isBedrock(viewer) && !bedrock.contains(viewer)) {
                    if (spawnPacket == null) {
                        int entityId = PacketEntityIdAllocator.nextEntityId();
                        long bits = (ThreadLocalRandom.current().nextLong() & ~0xfff_ffff_ffffL)
                            | shape.style().id() | (dimension(shape.width()) << 8)
                            | (dimension(shape.length()) << 20) | (dimension(shape.height()) << 32);
                        spawnPacket = protocol.createPacket(PacketType.Play.Server.SPAWN_ENTITY);
                        spawnPacket.getIntegers().write(0, entityId);
                        spawnPacket.getUUIDs().write(0, new UUID(BEDROCK_EFFECT, bits));
                        spawnPacket.getEntityTypeModifier().write(0, EntityType.TEXT_DISPLAY);
                        spawnPacket.getDoubles().write(0, position.getX()).write(1, position.getY()).write(2, position.getZ());
                        spawnPacket.getBytes().writeSafely(1, (byte) Math.round(position.getYaw() * 256.0F / 360.0F));
                        removePacket = protocol.createPacket(PacketType.Play.Server.ENTITY_DESTROY);
                        removePacket.getIntLists().writeSafely(0, List.of(entityId));
                        removePacket.getIntegerArrays().writeSafely(0, new int[]{entityId});
                    }
                    if (send(viewer, spawnPacket)) bedrock.add(viewer);
                }
            }
            if (java.isEmpty() && model != null) {
                model.remove();
                model = null;
            }
        }

        /** @param tick 共通時計。フレームが変わった Java 表示だけを更新します */
        private void animate(long tick) {
            int next = frameAt(tick);
            if (model == null || !model.isValid() || frame == next) return;
            model.setItemStack(effectItems.get(shape.style()).get(next));
            frame = next;
        }

        /** @param tick 共通時計 @return 予告は3tickごとに巡回、着弾は2tickごとに進めて最後のフレームで保持 */
        private int frameAt(long tick) {
            long age = Math.max(0L, tick - started);
            return shape.style().impact() ? (int) Math.min(EFFECT_FRAMES - 1, age / 2) : (int) (age / 3 % EFFECT_FRAMES);
        }

        /** @param position 床上の中心と向き @param item 最初のフレーム @return 閲覧者限定の拡大表示 */
        private ItemDisplay spawnEffect(Location position, ItemStack item) {
            return position.getWorld().spawn(position, ItemDisplay.class, display -> {
                display.setVisibleByDefault(false);
                display.setPersistent(false);
                display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                display.setItemStack(item);
                display.setViewRange(2.0F);
                display.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
                display.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(),
                    new org.joml.Quaternionf(), new org.joml.Vector3f(shape.width(), shape.height(), shape.length()),
                    new org.joml.Quaternionf()));
            });
        }

        /** 両エディションの表示を回収します。 */
        private void remove() {
            if (model != null) model.remove();
            model = null;
            for (Player viewer : bedrock) if (viewer.isOnline() && removePacket != null) send(viewer, removePacket);
            java.clear();
            bedrock.clear();
        }
    }

    private static final class Tracking {
        private final UUID source;
        private final Set<UUID> masked = ConcurrentHashMap.newKeySet();
        // 統合版の閲覧者ごとに最後に送った姿勢番号。メインスレッドだけで読み書きする。
        private final Map<UUID, BedrockMotionDelivery> bedrockMotion = new ConcurrentHashMap<>();

        private Tracking(UUID source) {
            this.source = source;
        }
    }

    private static final class Body {
        private final Entity source;
        private final org.bukkit.World world;
        private final Tracking tracking;
        private final Set<Player> viewers = new HashSet<>();
        private final MossZombieGait gait = new MossZombieGait();
        private Location position;
        private ItemDisplay model;
        private ItemStack rendered;
        private MossZombieMotion.Frame attack = MossZombieMotion.Frame.IDLE;
        private long hurtUntil;

        private Body(Entity source, Tracking tracking) {
            this.source = source;
            this.world = source.getWorld();
            this.tracking = tracking;
        }
    }
}
