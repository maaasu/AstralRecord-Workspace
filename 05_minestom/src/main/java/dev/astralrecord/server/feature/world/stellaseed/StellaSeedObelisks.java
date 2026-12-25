package dev.astralrecord.server.feature.world.stellaseed;

import dev.astralrecord.server.ServerExceptions;
import dev.astralrecord.server.feature.inventory.gui.InventoryMenusPaperArt;
import dev.astralrecord.server.shared.gui.ActionMenu;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.gui.GuiSound;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.MinecraftServer;
import net.minestom.server.color.Color;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.ItemEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.ServerPacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.particle.Particle;

/**
 * ステラシードの各開拓セクターに配置する「小台座＋星標（オベリスク）」、
 * 開拓設定 GUI（ActionMenu）、および星標横へ展開する一時的な挑戦ゲートを管理する補助クラス。
 */
final class StellaSeedObelisks {
    /** 保存単位は区画のまま、広場から歩いて見える間隔に圧縮する。 */
    static final int SECTOR_SIZE = 20;
    static final int SECTOR_HALF = SECTOR_SIZE / 2;
    static final int MIN_TIER = 1;
    static final int MAX_TIER = 10;
    private static final long GATE_LIFETIME_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final int GATE_OPEN_ANIM_TICKS = 14;
    private static final double GATE_STEP_RADIUS_SQUARED = 1.35 * 1.35;
    private static final double VIEW_RADIUS_SQUARED = 32.0 * 32.0;
    private static final int MIN_Y = -64;
    private static final int MAX_Y = 320;
    private static final int SEA_LEVEL = 63;

    private StellaSeedObelisks() {}

    /** 北を -Z とする地図・開拓履歴の共通座標。原点だけは星標の代わりに広場を置く。 */
    record SectorCoord(int x, int z) {
        static final SectorCoord ORIGIN = new SectorCoord(0, 0);

        int minBlockX() { return x * SECTOR_SIZE - SECTOR_HALF; }
        int maxBlockX() { return x * SECTOR_SIZE + SECTOR_HALF - 1; }
        int minBlockZ() { return z * SECTOR_SIZE - SECTOR_HALF; }
        int maxBlockZ() { return z * SECTOR_SIZE + SECTOR_HALF - 1; }
        int centerBlockX() { return x * SECTOR_SIZE; }
        int centerBlockZ() { return z * SECTOR_SIZE; }
        int depth() { return Math.abs(x) + Math.abs(z); }
        int recommendedTier() { return Math.clamp(depth(), MIN_TIER, MAX_TIER); }
        int minChunkX() { return minBlockX() >> 4; }
        int maxChunkX() { return maxBlockX() >> 4; }
        int minChunkZ() { return minBlockZ() >> 4; }
        int maxChunkZ() { return maxBlockZ() >> 4; }

        boolean containsBlock(int bx, int bz) {
            return bx >= minBlockX() && bx <= maxBlockX() && bz >= minBlockZ() && bz <= maxBlockZ();
        }

        List<SectorCoord> cardinalNeighbors() {
            return List.of(
                    new SectorCoord(x + 1, z),
                    new SectorCoord(x - 1, z),
                    new SectorCoord(x, z + 1),
                    new SectorCoord(x, z - 1));
        }

        /** 四方には必ず進める。対角線は両端から同じ正方形の北西角を使って引き、交差を避ける。 */
        List<SectorCoord> neighbors(long seed) {
            var result = new ArrayList<>(cardinalNeighbors());
            for (int dx = -1; dx <= 1; dx += 2) {
                for (int dz = -1; dz <= 1; dz += 2) {
                    int west = Math.min(x, x + dx);
                    int north = Math.min(z, z + dz);
                    boolean descending = dx == dz;
                    if ((west == -1 || west == 0) && (north == -1 || north == 0)) {
                        // 広場に接する4隅から空集合と全件を除く14通りを選ぶ。初期星標は計5〜7基。
                        int mask = 1 + Math.floorMod(StellaSeedArea.mix(seed, 0, 0), 14);
                        int bit = (west + 1) + 2 * (north + 1);
                        if (descending != (west == north) || (mask & (1 << bit)) == 0) continue;
                    } else {
                        int edge = Math.floorMod(StellaSeedArea.mix(seed, west, north), 3);
                        if (edge != (descending ? 1 : 2)) continue;
                    }
                    result.add(new SectorCoord(x + dx, z + dz));
                }
            }
            return List.copyOf(result);
        }

        String serialize() { return x + "," + z; }

        static SectorCoord ofBlock(int bx, int bz) {
            return new SectorCoord(Math.floorDiv(bx + SECTOR_HALF, SECTOR_SIZE),
                    Math.floorDiv(bz + SECTOR_HALF, SECTOR_SIZE));
        }

        static SectorCoord parse(String raw) {
            if (raw == null || raw.isBlank()) return null;
            int comma = raw.indexOf(',');
            if (comma <= 0 || comma >= raw.length() - 1) return null;
            try {
                return new SectorCoord(
                        Integer.parseInt(raw.substring(0, comma).strip()),
                        Integer.parseInt(raw.substring(comma + 1).strip()));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
    }

    /** 1 セクターに置かれる小台座＋星標（オベリスク）およびその横の挑戦ゲート状態。 */
    static final class SectorNode {
        final UUID ownerUserId;
        final String ownerName;
        final SectorCoord sector;
        final StellaSeedArea area;
        final Pos origin; // 星標中心の足元座標（台座上面 + 1）
        final Pos returnPos; // 挑戦から戻った際の安全着地座標
        final Instance instance;
        final Predicate<Player> javaPackReady;
        volatile boolean cleared;
        final Map<UUID, List<Entity>> viewers = new HashMap<>();
        volatile Entity interaction;
        volatile ChallengeGate activeGate;
        int tickCounter;

        SectorNode(
                UUID ownerUserId,
                String ownerName,
                SectorCoord sector,
                StellaSeedArea area,
                Pos origin,
                Pos returnPos,
                boolean cleared,
                Instance instance,
                Predicate<Player> javaPackReady) {
            this.ownerUserId = ownerUserId;
            this.ownerName = ownerName;
            this.sector = sector;
            this.area = area;
            this.origin = origin;
            this.returnPos = returnPos;
            this.cleared = cleared;
            this.instance = instance;
            this.javaPackReady = javaPackReady;
        }

        synchronized void mountInteraction(Set<Entity> registry) {
            if (interaction != null) return;
            Entity hitbox = new Entity(EntityType.INTERACTION);
            hitbox.setNoGravity(true);
            hitbox.editEntityMeta(InteractionMeta.class, meta -> {
                meta.setWidth(2.2f);
                meta.setHeight(4.5f);
                meta.setResponse(true);
            });
            ServerExceptions.observe("StellaSeedObelisks#mountObelisk", hitbox.setInstance(instance, origin));
            interaction = hitbox;
            registry.add(hitbox);
        }

        synchronized void markCleared() {
            if (cleared) return;
            cleared = true;
            // オベリスク本体のコアブロックを開拓済み（金銀）へ更新し、表示ラベルも張り替える。
            updateObeliskBlocks(instance, origin.blockX(), origin.blockY() - 1, origin.blockZ(), area, true);
            refreshViewers();
        }

        synchronized void openChallengeGate(
                int tier,
                StellaItemData.RunLoadout loadout,
                Set<Entity> gateInteractionRegistry,
                BiConsumer<ChallengeGate, Player> onEnter) {
            closeChallengeGate(gateInteractionRegistry);
            // 右奥の専用足場。南側の帰還点や東西南北の通路からは踏まない。
            Pos gateOrigin = origin.add(3, 0, -3).withView(-135f, 0f);
            ChallengeGate gate = new ChallengeGate(this, gateOrigin, tier, loadout, UUID.randomUUID(), onEnter);
            gate.mountInteraction(gateInteractionRegistry);
            activeGate = gate;
        }

        synchronized void closeChallengeGate(Set<Entity> gateInteractionRegistry) {
            ChallengeGate current = activeGate;
            if (current != null) {
                activeGate = null;
                current.destroyAll(gateInteractionRegistry);
            }
        }

        synchronized void closeIfCurrent(UUID token, Set<Entity> registry) {
            if (activeGate != null && activeGate.runToken.equals(token)) closeChallengeGate(registry);
        }

        synchronized void entered(ChallengeGate gate, Player player, Set<Entity> registry) {
            if (activeGate != gate) return;
            gate.used.add(player.getUuid());
            gate.forgetViewer(player);
            // 同行者がまだ出発していなければ発行時の期限まで合流できる。
            if (instance.getPlayers().stream().noneMatch(gate::canUse)) closeChallengeGate(registry);
        }

        synchronized void tick(Collection<Player> players, Set<Entity> gateInteractionRegistry) {
            tickCounter += 5;
            Set<UUID> nearby = new HashSet<>();
            for (Player player : players) {
                if (!player.isOnline() || player.isRemoved()) continue;
                if (horizontalDistSq(player.getPosition(), origin) <= VIEW_RADIUS_SQUARED) {
                    nearby.add(player.getUuid());
                    if (!viewers.containsKey(player.getUuid())) {
                        spawnVisualsFor(player);
                    }
                }
            }
            for (UUID staleId : List.copyOf(viewers.keySet())) {
                if (!nearby.contains(staleId)) {
                    List<Entity> removed = viewers.remove(staleId);
                    Player stalePlayer = findPlayer(players, staleId);
                    if (stalePlayer != null && stalePlayer.isOnline() && removed != null) {
                        stalePlayer.sendPacket(new DestroyEntitiesPacket(
                                removed.stream().map(Entity::getEntityId).toList()));
                    }
                }
            }
            emitObeliskSparkles(players);

            ChallengeGate gate = activeGate;
            if (gate != null) {
                boolean expired = gate.tick(players, tickCounter);
                if (expired) {
                    closeChallengeGate(gateInteractionRegistry);
                }
            }
        }

        synchronized void forgetViewer(Player player) {
            hide(player, viewers.remove(player.getUuid()));
            ChallengeGate gate = activeGate;
            if (gate != null) gate.forgetViewer(player);
        }

        synchronized boolean hasActiveVisuals() {
            return !viewers.isEmpty() || activeGate != null;
        }

        synchronized void destroyAll(Set<Entity> obeliskRegistry, Set<Entity> gateRegistry) {
            closeChallengeGate(gateRegistry);
            if (interaction != null) {
                obeliskRegistry.remove(interaction);
                interaction.remove();
                interaction = null;
            }
            for (Player player : List.copyOf(instance.getPlayers())) {
                List<Entity> list = viewers.remove(player.getUuid());
                if (list != null && player.isOnline()) {
                    player.sendPacket(new DestroyEntitiesPacket(list.stream().map(Entity::getEntityId).toList()));
                }
            }
            viewers.clear();
        }

        private void refreshViewers() {
            for (Player player : List.copyOf(instance.getPlayers())) {
                List<Entity> old = viewers.remove(player.getUuid());
                if (old != null && player.isOnline()) {
                    player.sendPacket(new DestroyEntitiesPacket(old.stream().map(Entity::getEntityId).toList()));
                    spawnVisualsFor(player);
                }
            }
        }

        private void spawnVisualsFor(Player player) {
            List<Entity> spawned = new ArrayList<>(2);
            // Java 版はオベリスク先端の上に輝く星核クリスタルを浮遊表示する。
            if (!BedrockInventoryBridge.isBedrock(player)) {
                Entity crystal = new Entity(EntityType.ITEM_DISPLAY);
                crystal.setNoGravity(true);
                crystal.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setItemStack(ItemStack.of(cleared ? Material.NETHER_STAR : Material.AMETHYST_CLUSTER));
                    meta.setBillboardRenderConstraints(BillboardConstraints.VERTICAL);
                    meta.setScale(new Vec(0.75, 0.75, 0.75));
                    meta.setBrightness(15, 15);
                    meta.setViewRange(2.5f);
                });
                sendFakeEntity(player, crystal, origin.add(0.0, 4.95, 0.0));
                spawned.add(crystal);
            }

            Entity label = new Entity(EntityType.TEXT_DISPLAY);
            label.setNoGravity(true);
            label.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setText(buildLabelComponent());
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setSeeThrough(false);
                meta.setBackgroundColor(0x6604101C);
                meta.setLineWidth(240);
                meta.setViewRange(2.5f);
            });
            sendFakeEntity(player, label, origin.add(0.0, 5.75, 0.0));
            spawned.add(label);
            viewers.put(player.getUuid(), spawned);
        }

        private Component buildLabelComponent() {
            Component title = Component.text(area.displayName(),
                    cleared ? NamedTextColor.GOLD : area.accentColor(), TextDecoration.BOLD);
            Component status = cleared
                    ? Component.text("[クリア済み] 再挑戦可 / 推奨 Tier." + sector.recommendedTier(), NamedTextColor.YELLOW)
                    : Component.text("[未クリア] 推奨 Tier." + sector.recommendedTier() + " | " + area.sigilHint(),
                            NamedTextColor.AQUA);
            Component hint = Component.text("クリックして挑戦設定を開く", NamedTextColor.GRAY);
            return title.append(Component.newline()).append(status).append(Component.newline()).append(hint);
        }

        private void emitObeliskSparkles(Collection<Player> players) {
            if (players.isEmpty()) return;
            // 近くに複数の星標が見えるので、光柱は本人が選んだ目的地だけに送る。
            ServerPacket sparkle = new ParticlePacket(Particle.END_ROD, false, false,
                    origin.x(), origin.y() + 3.2, origin.z(), 0.55f, 1.8f, 0.55f, 0.01f, 2);
            for (Player player : players) {
                if (!player.isOnline()) continue;
                if (horizontalDistSq(player.getPosition(), origin) <= VIEW_RADIUS_SQUARED) {
                    player.sendPacket(sparkle);
                }
            }
        }
    }

    static void hide(Player player, List<Entity> visuals) {
        if (visuals != null && player.isOnline())
            player.sendPacket(new DestroyEntitiesPacket(visuals.stream().map(Entity::getEntityId).toList()));
    }

    // 無人時や低 TPS 時にも期限と表示の秒数が同じように進む。
    static int remainingSeconds(long openedAt, long now) {
        long left = GATE_LIFETIME_NANOS - (now - openedAt);
        return left <= 0 ? 0 : (int) Math.ceilDiv(left, TimeUnit.SECONDS.toNanos(1));
    }

    /** 星標のすぐ横へ 30 秒間だけ開く神秘的な挑戦ゲート（パーティメンバー共通で突入可能）。 */
    static final class ChallengeGate {
        final SectorNode node;
        final Pos origin;
        final int tier;
        final StellaItemData.RunLoadout loadout;
        final UUID runToken;
        private final BiConsumer<ChallengeGate, Player> onEnter;
        private final Set<UUID> used = new HashSet<>();
        private final Set<UUID> inside = new HashSet<>();
        private final long openedAt = System.nanoTime();
        // 離脱イベントより先に期限が来た場合も、実際の表示先へ削除を送れるように保持する。
        private final Map<Player, List<Entity>> viewers = new HashMap<>();
        final int yawTenths;
        volatile Entity interaction;
        int displayedSeconds;

        ChallengeGate(SectorNode node, Pos origin, int tier, StellaItemData.RunLoadout loadout, UUID runToken,
                      BiConsumer<ChallengeGate, Player> onEnter) {
            this.node = node;
            this.origin = origin;
            this.tier = tier;
            this.loadout = loadout;
            this.runToken = runToken;
            this.onEnter = onEnter;
            this.yawTenths = Math.floorMod(Math.round((origin.yaw() % 360f) * 10f), 3600);
        }

        synchronized void mountInteraction(Set<Entity> registry) {
            if (interaction != null) return;
            Entity hitbox = new Entity(EntityType.INTERACTION);
            hitbox.setNoGravity(true);
            hitbox.editEntityMeta(InteractionMeta.class, meta -> {
                meta.setWidth(2.2f);
                meta.setHeight(3.2f);
                meta.setResponse(true);
            });
            ServerExceptions.observe("StellaSeedObelisks#mountGate", hitbox.setInstance(node.instance, origin));
            interaction = hitbox;
            registry.add(hitbox);
        }

        boolean expired(long now) {
            return remainingSeconds(openedAt, now) == 0;
        }

        private boolean canUse(Player player) {
            return player.isOnline() && !player.isRemoved() && player.getInstance() == node.instance
                    && player.getGameMode() != GameMode.SPECTATOR && !used.contains(player.getUuid());
        }

        void enter(Player player) {
            synchronized (node) {
                if (node.activeGate != this || expired(System.nanoTime()) || !canUse(player)
                        || player.isDead() || StellaSeedTransfer.isLoading(player)) return;
                onEnter.accept(this, player);
            }
        }

        /** 5 tick ごとに更新し、寿命切れなら true を返す。 */
        synchronized boolean tick(Collection<Player> players, int worldTick) {
            long now = System.nanoTime();
            int remainingSec = remainingSeconds(openedAt, now);
            if (remainingSec == 0 || (!used.isEmpty() && players.stream().noneMatch(this::canUse))) return true;
            Set<Player> nearby = new HashSet<>();
            for (Player player : players) {
                if (!canUse(player)) continue;
                Pos pos = player.getPosition();
                if (horizontalDistSq(pos, origin) <= VIEW_RADIUS_SQUARED) {
                    nearby.add(player);
                    if (!viewers.containsKey(player)) {
                        spawnFor(player, remainingSec);
                    } else if (displayedSeconds != remainingSec) {
                        updateCountdownLabel(player, remainingSec);
                    }
                    double dy = pos.y() - origin.y();
                    if (dy < -0.5 || dy > 2.6 || horizontalDistSq(pos, origin) > GATE_STEP_RADIUS_SQUARED) {
                        inside.remove(player.getUuid());
                    } else if (now - openedAt >= TimeUnit.MILLISECONDS.toNanos(GATE_OPEN_ANIM_TICKS * 50L)
                            && !player.isDead() && player.getOpenInventory() == null
                            && !StellaSeedTransfer.isLoading(player) && inside.add(player.getUuid())) {
                        enter(player);
                    }
                }
            }
            for (Player stale : List.copyOf(viewers.keySet())) {
                if (!nearby.contains(stale)) forgetViewer(stale);
            }
            displayedSeconds = remainingSec;
            emitParticles(players, worldTick);
            return false;
        }

        synchronized void forgetViewer(Player player) {
            inside.remove(player.getUuid());
            hide(player, viewers.remove(player));
        }

        synchronized void destroyAll(Set<Entity> registry) {
            if (interaction != null) {
                registry.remove(interaction);
                interaction.remove();
                interaction = null;
            }
            for (Player player : List.copyOf(viewers.keySet())) forgetViewer(player);
        }

        private void spawnFor(Player player, int remainingSec) {
            List<Entity> list = new ArrayList<>(3);
            Pos flatOrigin = origin.withView(0f, 0f);
            if (BedrockInventoryBridge.isBedrock(player)) {
                Entity marker = new Entity(EntityType.TEXT_DISPLAY);
                ItemEntity fallbackItem = new ItemEntity(ItemStack.of(Material.NETHER_STAR));
                marker.setNoGravity(true);
                fallbackItem.setNoGravity(true);
                long yawBits = (long) yawTenths << 40;
                // Geyser 拡張の契約に従い、各エンティティの下位 32bit へ固有の entityId を埋め込む。
                UUID markerUuid = bedrockPortalUuid(yawBits, marker);
                UUID fallbackUuid = bedrockPortalUuid(yawBits, fallbackItem);
                player.sendPacket(new SpawnEntityPacket(
                        marker.getEntityId(), markerUuid, EntityType.TEXT_DISPLAY, flatOrigin, 0f, 0, Vec.ZERO));
                player.sendPacket(marker.getMetadataPacket());
                player.sendPacket(new SpawnEntityPacket(
                        fallbackItem.getEntityId(), fallbackUuid, EntityType.ITEM, flatOrigin.add(0, 1.25, 0), 0f, 0, Vec.ZERO));
                player.sendPacket(fallbackItem.getMetadataPacket());
                list.add(marker);
                list.add(fallbackItem);
            } else {
                double halfAngle = Math.toRadians(-yawTenths / 10.0) / 2.0;
                float[] rotation = {0f, (float) Math.sin(halfAngle), 0f, (float) Math.cos(halfAngle)};
                Entity display = new Entity(EntityType.ITEM_DISPLAY);
                display.setNoGravity(true);
                boolean animateOpen = System.nanoTime() - openedAt < TimeUnit.MILLISECONDS.toNanos(GATE_OPEN_ANIM_TICKS * 50L);
                display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                    meta.setDisplayContext(ItemDisplayMeta.DisplayContext.FIXED);
                    ItemStack stack = node.javaPackReady.test(player)
                            ? ItemStack.of(Material.LIGHT_BLUE_STAINED_GLASS)
                                    .with(DataComponents.ITEM_MODEL, StellaSeedWorlds.PORTAL_ITEM_MODEL)
                            : ItemStack.of(Material.LIGHT_BLUE_STAINED_GLASS);
                    meta.setItemStack(stack);
                    meta.setBrightness(15, 15);
                    meta.setLeftRotation(rotation);
                    meta.setScale(animateOpen ? new Vec(0.12, 0.12, 0.12) : Vec.ONE);
                });
                sendFakeEntity(player, display, flatOrigin);
                if (animateOpen) {
                    display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                        meta.setTransformationInterpolationStartDelta(0);
                        meta.setTransformationInterpolationDuration(GATE_OPEN_ANIM_TICKS);
                        meta.setScale(Vec.ONE);
                    });
                    ServerPacket animMeta = display.getMetadataPacket();
                    // スポーン次 tick で補間メタデータを送り、Java 版の展開アニメーションを確実に発火させる。
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                        synchronized (ChallengeGate.this) {
                            if (canUse(player) && viewers.get(player) == list) {
                                player.sendPacket(animMeta);
                            }
                        }
                    });
                }
                list.add(display);
            }

            Entity label = new Entity(EntityType.TEXT_DISPLAY);
            label.setNoGravity(true);
            label.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setText(gateLabelText(remainingSec));
                meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
                meta.setSeeThrough(false);
                meta.setBackgroundColor(0x5504101C);
                meta.setLineWidth(220);
                meta.setViewRange(2.0f);
            });
            sendFakeEntity(player, label, origin.add(0.0, 3.45, 0.0));
            list.add(label);
            viewers.put(player, list);
        }

        private void updateCountdownLabel(Player player, int remainingSec) {
            List<Entity> list = viewers.get(player);
            if (list == null || list.isEmpty()) return;
            Entity label = list.getLast();
            if (label.getEntityType() != EntityType.TEXT_DISPLAY) return;
            label.editEntityMeta(TextDisplayMeta.class, meta -> meta.setText(gateLabelText(remainingSec)));
            player.sendPacket(label.getMetadataPacket());
        }

        private Component gateLabelText(int remainingSec) {
            return Component.text("挑戦ゲート: " + node.area.displayName() + " Tier." + tier,
                    node.area.accentColor(), TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("触れて入場 / 残り " + remainingSec + " 秒", NamedTextColor.GRAY));
        }

        private void emitParticles(Collection<Player> players, int worldTick) {
            if (players.isEmpty()) return;
            double angle = (worldTick * 0.3) % (Math.PI * 2.0);
            double x = origin.x() + Math.cos(angle) * 1.1;
            double z = origin.z() + Math.sin(angle) * 1.1;
            double y = origin.y() + 0.4 + ((worldTick % 35) / 35.0) * 2.3;
            Particle dust = Particle.DUST.withProperties(new Color(node.area.particleRgb()), 1.0f);
            ServerPacket p1 = new ParticlePacket(dust, false, false, x, y, z, 0.1f, 0.15f, 0.1f, 0.0f, 3);
            ServerPacket p2 = new ParticlePacket(Particle.END_ROD, false, false,
                    origin.x(), origin.y() + 1.5, origin.z(), 0.45f, 0.85f, 0.45f, 0.01f, 2);
            for (Player player : players) {
                if (canUse(player) && horizontalDistSq(player.getPosition(), origin) <= VIEW_RADIUS_SQUARED) {
                    player.sendPacket(p1);
                    player.sendPacket(p2);
                }
            }
        }
    }

    /** 星標クリック時に表示する開拓・挑戦設定 GUI（Java / Bedrock 両対応）。 */
    static void openObeliskMenu(
            Player player,
            SectorNode node,
            int initialTier,
            StellaSeedMapTemplates.TemplateSource templatePreview,
            Runnable onMap,
            Consumer<Integer> onOpenGate) {
        int tier = Math.max(MIN_TIER, Math.min(MAX_TIER, initialTier));
        ActionMenu menu = new ActionMenu(
                InventoryType.CHEST_3_ROW,
                Component.text("星標 ─ " + node.area.displayName(), node.area.accentColor(), TextDecoration.BOLD));

        ItemStack filler = ItemStack.of(Material.GRAY_STAINED_GLASS_PANE)
                .with(DataComponents.CUSTOM_NAME, Component.text(" "));
        for (int slot = 0; slot < 27; slot++) {
            menu.setItemStack(slot, ActionMenu.control(filler));
        }

        List<Component> areaLore = new ArrayList<>();
        areaLore.add(Component.text("セクター座標: (" + node.sector.x() + ", " + node.sector.z() + ")", NamedTextColor.GRAY));
        areaLore.add(Component.text(node.cleared ? "クリア済み（再挑戦可）" : "未クリア",
                node.cleared ? NamedTextColor.GOLD : NamedTextColor.AQUA));
        areaLore.addAll(node.area.features());
        if (templatePreview == null) {
            areaLore.add(Component.text("※挑戦マップが見つかりません", NamedTextColor.RED));
        } else if (templatePreview.fallback()) {
            areaLore.add(Component.text("※" + node.area.displayName() + "未構築のため 平原・丘陵 地形を使用",
                    NamedTextColor.DARK_GRAY));
        } else {
            areaLore.add(Component.text("読込マップ: " + templatePreview.sourceLabel(), NamedTextColor.DARK_GRAY));
        }

        menu.setItemStack(4, ActionMenu.control(InventoryMenusPaperArt.icon("stella_" + node.area.id(), ItemStack.of(node.area.icon())
                .with(DataComponents.CUSTOM_NAME,
                        Component.text(node.area.displayName(), node.area.accentColor(), TextDecoration.BOLD))
                .with(DataComponents.LORE, areaLore))));

        int mobLv = StellaSeedChallenges.mobLevelForTier(tier);
        int packMin = StellaSeedChallenges.packMinCountForTier(tier);
        int packMax = StellaSeedChallenges.packMaxCountForTier(tier);
        long normalHp = Math.round(StellaSeedChallenges.targetHpForTier(StellaSeedChallenges.CombatRole.NORMAL, tier));
        long bossHp = Math.round(StellaSeedChallenges.targetHpForTier(StellaSeedChallenges.CombatRole.BOSS, tier));

        menu.button(11,
                ItemStack.of(Material.RED_STAINED_GLASS_PANE)
                        .with(DataComponents.CUSTOM_NAME, Component.text("◀ 難易度を 1 下げる", NamedTextColor.RED, TextDecoration.BOLD))
                        .with(DataComponents.LORE, List.of(
                                Component.text("現在: Tier." + tier + "（最小 Tier." + MIN_TIER + "）", NamedTextColor.GRAY))),
                () -> {
                    if (tier > MIN_TIER) {
                        GuiSound.SELECT.play(player);
                        openObeliskMenu(player, node, tier - 1, templatePreview, onMap, onOpenGate);
                    } else {
                        GuiSound.DENY.play(player);
                    }
                });

        menu.setItemStack(13, ActionMenu.control(ItemStack.of(Material.NETHER_STAR)
                .with(DataComponents.CUSTOM_NAME, Component.text("挑戦難易度: Tier." + tier, NamedTextColor.GOLD, TextDecoration.BOLD))
                .with(DataComponents.LORE, List.of(
                        Component.text("推奨モブレベル: Lv." + mobLv + "（1群 " + packMin + "〜" + packMax + "体）", NamedTextColor.WHITE),
                        Component.text("基準HP目安: 雑魚 " + normalHp + " (±12%) / ボス " + bossHp + " (±15%)", NamedTextColor.GRAY),
                        Component.text("クリア後に開く場所はステラマップで確認できます。", NamedTextColor.GRAY)))));

        menu.button(15,
                ItemStack.of(Material.LIME_STAINED_GLASS_PANE)
                        .with(DataComponents.CUSTOM_NAME, Component.text("難易度を 1 上げる ▶", NamedTextColor.GREEN, TextDecoration.BOLD))
                        .with(DataComponents.LORE, List.of(
                                Component.text("現在: Tier." + tier + "（最大 Tier." + MAX_TIER + "）", NamedTextColor.GRAY))),
                () -> {
                    if (tier < MAX_TIER) {
                        GuiSound.SELECT.play(player);
                        openObeliskMenu(player, node, tier + 1, templatePreview, onMap, onOpenGate);
                    } else {
                        GuiSound.DENY.play(player);
                    }
                });

        menu.button(18, InventoryMenusPaperArt.icon("guide", ItemStack.of(Material.KNOWLEDGE_BOOK)
                .withCustomName(Component.text("ステラマップ", NamedTextColor.AQUA))
                .withLore(List.of(Component.text("星標の位置を確認・クリア済みの星標へ移動", NamedTextColor.GRAY)))),
                onMap);
        boolean gateOpen = node.activeGate != null;
        menu.button(22,
                ItemStack.of(Material.ENDER_PEARL)
                        .with(DataComponents.CUSTOM_NAME, Component.text(
                                gateOpen ? "挑戦ゲートを開き直す" : "挑戦ゲートを開く",
                                NamedTextColor.AQUA, TextDecoration.BOLD))
                        .with(DataComponents.LORE, List.of(
                                Component.text("星標の横に 30 秒間だけ挑戦ゲートを開きます。", NamedTextColor.GRAY),
                                Component.text("パーティメンバーも一緒に入場できます。", NamedTextColor.AQUA))),
                () -> {
                    player.closeInventory();
                    GuiSound.CONFIRM.play(player);
                    onOpenGate.accept(tier);
                });

        if (BedrockInventoryBridge.page(player.getOpenInventory()) instanceof ActionMenu current
                && current.refreshFrom(menu)) {
            BedrockInventoryBridge.refresh(player, current);
        } else if (BedrockInventoryBridge.open(player, menu) != null) {
            GuiSound.OPEN.play(player);
        }
    }

    /** 指定セクターの安全な地表を探し、小台座＋星標（オベリスク）を構築して SectorNode を返す。 */
    static SectorNode buildSectorObelisk(
            Instance instance,
            UUID ownerUserId,
            String ownerName,
            SectorCoord sector,
            StellaSeedArea area,
            boolean cleared,
            long seed,
            int hubFloor,
            Predicate<Player> javaPackReady) {
        // 星標間の最短距離は14、半径3の台座を除いても8歩あるため、最大8段の高低差を吸収できる。
        long offset = StellaSeedArea.mix(seed, sector.x(), sector.z());
        int ox = sector.centerBlockX() + Math.floorMod(offset, 7) - 3;
        int oz = sector.centerBlockZ() + Math.floorMod(offset >>> 32, 7) - 3;
        int floorY = Math.clamp(findSolidSurfaceY(instance, ox, oz), Math.max(SEA_LEVEL, hubFloor - 4), hubFloor + 4);

        // 半径 3 の円形台座を地形へ自然になじませ、空中の浮きを防止するため下方向へ基礎柱を伸ばす。
        for (int dx = -3; dx <= 4; dx++) {
            for (int dz = -4; dz <= 3; dz++) {
                int distSq = dx * dx + dz * dz;
                if (distSq > 10 && !(dx >= 2 && dz <= -2)) continue;
                int x = ox + dx;
                int z = oz + dz;
                if (!instance.isChunkLoaded(x >> 4, z >> 4)) continue;
                Block topBlock = distSq <= 2 ? Block.POLISHED_DEEPSLATE
                        : ((Math.abs(dx) + Math.abs(dz)) % 2 == 0 ? area.pedestalPrimary() : area.pedestalSecondary());
                prepareFooting(instance, x, floorY, z, topBlock, area.pedestalSecondary(), 7);
            }
        }

        updateObeliskBlocks(instance, ox, floorY, oz, area, cleared);
        Pos origin = new Pos(ox + 0.5, floorY + 1.0, oz + 0.5, 0f, 0f);
        Pos returnPos = new Pos(ox + 0.5, floorY + 1.0, oz + 2.8, 180f, 0f);
        return new SectorNode(ownerUserId, ownerName, sector, area, origin, returnPos, cleared, instance, javaPackReady);
    }

    private static void updateObeliskBlocks(
            Instance instance, int ox, int floorY, int oz, StellaSeedArea area, boolean cleared) {
        if (!instance.isChunkLoaded(ox >> 4, oz >> 4)) return;
        instance.setBlock(ox, floorY + 1, oz, Block.POLISHED_DEEPSLATE);
        Block core = cleared ? Block.PEARLESCENT_FROGLIGHT : area.obeliskCore();
        Block pane = cleared ? Block.YELLOW_STAINED_GLASS_PANE : area.obeliskPane();
        Block upper = cleared ? Block.GOLD_BLOCK : Block.AMETHYST_BLOCK;

        instance.setBlock(ox, floorY + 2, oz, core);
        instance.setBlock(ox, floorY + 3, oz, upper);
        instance.setBlock(ox, floorY + 4, oz, Block.END_ROD);

        int[][] cardinals = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] c : cardinals) {
            int nx = ox + c[0];
            int nz = oz + c[1];
            if (!instance.isChunkLoaded(nx >> 4, nz >> 4)) continue;
            instance.setBlock(nx, floorY + 1, nz, area.pedestalSecondary());
            instance.setBlock(nx, floorY + 2, nz, pane);
        }
    }

    private static int findSolidSurfaceY(Instance instance, int x, int z) {
        for (int y = MAX_Y - 10; y >= SEA_LEVEL - 4; y--) {
            Block ground = instance.getBlock(x, y, z);
            if (ground.air()) continue;
            if (ground.liquid()) return Math.max(SEA_LEVEL, y);
            if (StellaSeedWorlds.isVegetationOrCanopy(ground)) continue;
            if (ground.solid()) return y;
        }
        return SEA_LEVEL + 1;
    }

    /** 東西南北のつながりを地形でも保証。広場・台座の外側だけを各辺につき一度つなぐ。 */
    static void connect(Instance instance, long seed, Pos start, Pos end, boolean eastWest) {
        int dx = end.blockX() - start.blockX();
        int dz = end.blockZ() - start.blockZ();
        int length = Math.abs(eastWest ? dx : dz);
        int from = start.blockX() == 0 && start.blockZ() == 0 ? 7 : 3;
        int to = length - (end.blockX() == 0 && end.blockZ() == 0 ? 7 : 3);
        for (int i = from + 1; i < to; i++) {
            double t = (double) (i - from) / (to - from);
            int cx = start.blockX() + (eastWest ? Integer.signum(dx) * i : (int) Math.round(dx * t));
            int cz = start.blockZ() + (eastWest ? (int) Math.round(dz * t) : Integer.signum(dz) * i);
            int y = start.blockY() - 1 + (int) Math.round((end.blockY() - start.blockY()) * t);
            for (int side = -1; side <= 1; side++) {
                int x = cx + (eastWest ? 0 : side);
                int z = cz + (eastWest ? side : 0);
                if (onGateFooting(start, x, z) || onGateFooting(end, x, z)) continue;
                int patch = Math.floorMod(StellaSeedArea.mix(seed, x, z), 5);
                Block floor = side == 0 ? (patch == 0 ? Block.GRAVEL : Block.COARSE_DIRT)
                        : (patch < 2 ? Block.MOSS_BLOCK : Block.GRASS_BLOCK);
                prepareFooting(instance, x, y, z, floor, Block.MOSSY_COBBLESTONE, 4);
            }
        }
    }

    private static boolean onGateFooting(Pos origin, int x, int z) {
        return Math.abs(origin.blockX() + 3 - x) <= 1 && Math.abs(origin.blockZ() - 3 - z) <= 1;
    }

    private static void prepareFooting(Instance instance, int x, int y, int z, Block floor, Block base, int height) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return;
        for (int below = y - 1; below > MIN_Y; below--) {
            Block block = instance.getBlock(x, below, z);
            if (!StellaSeedWorlds.isVegetationOrCanopy(block) && !block.liquid()) break;
            instance.setBlock(x, below, z, base);
        }
        instance.setBlock(x, y, z, floor);
        for (int above = y + 1; above <= Math.min(MAX_Y - 1, y + height); above++) {
            if (!instance.getBlock(x, above, z).air()) instance.setBlock(x, above, z, Block.AIR);
        }
    }

    private static double horizontalDistSq(Pos a, Pos b) {
        double dx = a.x() - b.x();
        double dz = a.z() - b.z();
        return dx * dx + dz * dz;
    }

    private static Player findPlayer(Collection<Player> players, UUID id) {
        for (Player player : players) {
            if (id.equals(player.getUuid())) return player;
        }
        return null;
    }

    /** Geyser 拡張の StellaSeedPortalEntity.decode 契約に合わせたエンティティ固有 UUID を生成する。 */
    static UUID bedrockPortalUuid(long payloadHighBits, Entity entity) {
        return new UUID(StellaSeedWorlds.BEDROCK_PORTAL_MARKER,
                payloadHighBits | Integer.toUnsignedLong(entity.getEntityId()));
    }

    private static void sendFakeEntity(Player viewer, Entity entity, Pos pos) {
        viewer.sendPacket(new SpawnEntityPacket(
                entity.getEntityId(), entity.getUuid(), entity.getEntityType(),
                pos, pos.yaw(), 0, Vec.ZERO));
        viewer.sendPacket(entity.getMetadataPacket());
    }
}
