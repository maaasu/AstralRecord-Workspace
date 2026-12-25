package dev.astralrecord.server.feature.life.gathering;

import com.google.gson.JsonObject;
import dev.astralrecord.server.feature.life.gathering.GatheringDefinitions.Category;
import dev.astralrecord.server.feature.life.gathering.GatheringDefinitions.ObjectType;
import dev.astralrecord.server.feature.life.gathering.GatheringDefinitions.Spawner;
import dev.astralrecord.server.feature.life.gathering.GatheringPlacements.Site;
import dev.astralrecord.server.infrastructure.perf.Perf;
import dev.astralrecord.server.shared.entity.DisplayEntities;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.shared.text.ChatActions;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.io.IOException;
import dev.astralrecord.server.feature.world.PlacementCommands;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.CollisionUtils;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.CoordConversion;
import net.minestom.server.instance.EntityTracker;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta.BillboardConstraints;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.tag.Tag;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

/** 採集の定義・管理配置と、現在のワールドに表示する採集物を管理する。 */
public final class Gatherings implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(Gatherings.class.getName());
    private static final int MAX_PLAYER_SCALE = 6;
    private static final int SITES_PER_TICK = 16;
    private static final int COLUMNS_PER_CHECK = 6;
    private static final int BLOCKS_PER_COLUMN = 24;
    private static final int AMBIENT_INTERVAL_TICKS = 20;
    private static final int AMBIENT_NODES_PER_PULSE = 12;
    private static final double EFFECT_RANGE = 48.0d;
    private static final double SPAWN_SOUND_RANGE = 16.0d;
    private static final double AMBIENT_RANGE = 24.0d;
    private static final int SPAWN_ANIM_TICKS = 6;
    private static final int HIT_PULSE_TICKS = 2;
    private static final int WRONG_TOOL_NOTICE_COOLDOWN_TICKS = 20;
    private static final double BEDROCK_MARKER_HEIGHT = 0.35d;
    private static final String MODEL_MINING = "astralrecord:gathering_node_mining";
    private static final String MODEL_HARVESTING = "astralrecord:gathering_node_harvesting";
    private static final Sound RP_MINING_HIT = Sound.sound(Key.key("astralrecord:gathering.mining.hit"), Sound.Source.BLOCK, 0.45f, 1.0f);
    private static final Sound RP_MINING_BREAK = Sound.sound(Key.key("astralrecord:gathering.mining.break"), Sound.Source.BLOCK, 0.55f, 1.0f);
    private static final Sound RP_HARVEST_HIT = Sound.sound(Key.key("astralrecord:gathering.harvesting.hit"), Sound.Source.BLOCK, 0.45f, 1.0f);
    private static final Sound RP_HARVEST_BREAK = Sound.sound(Key.key("astralrecord:gathering.harvesting.break"), Sound.Source.BLOCK, 0.55f, 1.0f);
    private static final Sound RP_SPAWN = Sound.sound(Key.key("astralrecord:gathering.spawn"), Sound.Source.BLOCK, 0.28f, 1.0f);
    private static final Sound VANILLA_SPAWN_MINING = Sound.sound(Key.key("minecraft:block.stone.place"), Sound.Source.BLOCK, 0.22f, 0.85f);
    private static final Sound VANILLA_SPAWN_HARVEST = Sound.sound(Key.key("minecraft:block.grass.place"), Sound.Source.BLOCK, 0.22f, 1.15f);
    static final Tag<String> SPAWNER_ITEM = Tag.String("astralrecord.gathering_spawner_id");

    public record Source(Map<String, JsonObject> gatherings, Map<String, JsonObject> spawners) {}
    public record DisplaySite(Instance instance, Pos center, Material material, Component label) {}
    record Counts(int objects, int spawners) {}
    private static final Tag<Node> PREVIEW_NODE = Tag.Transient("astralrecord.gathering.preview.node");
    private static final Tag<Long> WRONG_TOOL_NOTICE_TICK = Tag.Transient("astralrecord.gathering.wrong_tool_notice_tick");
    private static final BoundingBox RAY = new BoundingBox(0, 0, 0);
    private static final double HARVEST_REACH = 5.5d;
    private static final double HARVEST_RADIUS = .85d;

    public record HeldTool(UUID account, UUID connection, long generation, String item, UUID equipment, String tag,
                           int level, int miningDamage) {
        private GatheringMiningState.Tool miningTool() {
            return new GatheringMiningState.Tool(item, equipment, tag, level, miningDamage, true);
        }
    }
    public record CapturedContributor(UUID player, UUID account, UUID connection, long generation, UUID equipment) {}
    public record HarvestCompletion(UUID nodeId, String gatheringId, String guideTargetId, int level, long occurredAt,
                                    List<CapturedContributor> contributors, Instance instance, Pos position) {}
    private record MiningSession(Node node, HeldTool tool) {
        boolean sameCharacter(HeldTool active) {
            return active != null && tool.account().equals(active.account()) && tool.connection().equals(active.connection())
                    && tool.generation() == active.generation();
        }

        boolean sameTool(HeldTool active) {
            return sameCharacter(active) && tool.miningTool().sameHand(active.miningTool());
        }
    }
    private record Node(Instance instance, Site site, Site source, Entity block, Entity name, Entity aura,
                        Entity marker, ObjectType type, GatheringMiningState mining, Map<UUID, HeldTool> contributors) {
        void remove() {
            block.remove();
            name.remove();
            if (aura != null) aura.remove();
            if (marker != null) marker.remove();
        }
    }

    private PlacementCommands editor;
    private Map<Site, String> placementIds = Map.of();
    private final Supplier<Source> source;
    private final Function<Instance, String> worldId;
    private final Function<String, Instance> findWorld;
    private final Predicate<Player> admin;
    private final Predicate<Player> adminMode;
    private final Predicate<Player> spawnerViewer;
    private final Function<Player, String> language;
    private final MessageCatalog messages;
    private final Map<Site, Node> nodes = new HashMap<>();
    private final Map<Site, Integer> aliveBySource = new HashMap<>();
    private final Map<Instance, Map<Long, List<Node>>> nodesByInstanceChunk = new IdentityHashMap<>();
    private final Map<Instance, Boolean> tickActiveInstances = new IdentityHashMap<>();
    private final Map<Player, MiningSession> previewMiners = new HashMap<>();
    private Function<Player, HeldTool> previewTools;
    private Predicate<Player> resourcePackReady = player -> false;
    private java.util.function.Consumer<HarvestCompletion> previewCompletions = ignored -> {};
    private final Map<Site, Long> nextCheck = new HashMap<>();
    private Map<String, ObjectType> objects;
    private Map<String, Spawner> spawners;
    private Map<Site, String> placements;
    private List<Site> orderedSites = List.of();
    private int nextSite;
    private int nextAmbient;
    private long ticks;
    private Task tickTask;
    private Command command;
    private GatheringInputs inputs;
    private volatile boolean closed;

    public Gatherings(JsonObject snapshot, Supplier<Source> definitions, Function<Instance, String> worldId,
                      Function<String, Instance> findWorld, Predicate<Player> admin, Predicate<Player> adminMode,
                      Predicate<Player> spawnerViewer, Function<Player, String> language,
                      MessageCatalog messages) throws IOException {
        this.source = definitions;
        this.worldId = worldId;
        this.findWorld = findWorld;
        this.admin = admin;
        this.adminMode = adminMode;
        this.spawnerViewer = spawnerViewer;
        this.language = language;
        this.messages = messages;
        reload(false);
        prepareReload(snapshot).run();
    }

    /** 通常攻撃より先に採集の操作を受け取り、管理コマンドと配置編集の権限を確認する。 */
    public synchronized void register(BiConsumer<Player, Runnable> authorize, PlacementCommands editor) {
        this.editor = editor;
        if (closed || command != null) throw new IllegalStateException("採集管理の登録状態が不正です");
        command = new GatheringCommands(this, authorize).command();
        MinecraftServer.getCommandManager().register(command);
        inputs = new GatheringInputs(this, authorize);
        inputs.register(MinecraftServer.getGlobalEventHandler());
        tickTask = MinecraftServer.getSchedulerManager().scheduleTask(Perf.section("life.gathering").wrap(this::tick),
                TaskSchedule.nextTick(), TaskSchedule.nextTick());
    }

    synchronized Counts reload(boolean spawnersOnly) throws IOException {
        Source definitions = source.get();
        Map<String, ObjectType> nextObjects = spawnersOnly ? objects : GatheringDefinitions.objects(definitions.gatherings());
        Map<String, Spawner> nextSpawners = GatheringDefinitions.spawners(definitions.spawners());
        clearNodes();
        objects = nextObjects;
        spawners = nextSpawners;
        nextCheck.clear();
        return new Counts(objects.size(), spawners.size());
    }

    /** Explicitly configured by the numeric-loopback gate; regular startup does not consume mining input. */
    public synchronized void enableMiningPreview(Function<Player, HeldTool> tools) {
        enableMiningPreview(tools, ignored -> {});
    }

    /** Java版リソースパック適用済み接続へ、採集物の専用モデル・効果音を配信する。 */
    public synchronized void enableResourcePack(Predicate<Player> javaPackReady) {
        this.resourcePackReady = java.util.Objects.requireNonNull(javaPackReady);
        nodes.values().forEach(node -> {
            if (node.aura() != null) node.aura().updateViewableRule(this.resourcePackReady);
        });
    }

    public synchronized void enableMiningPreview(Function<Player, HeldTool> tools,
                                                 java.util.function.Consumer<HarvestCompletion> completions) {
        previewTools = java.util.Objects.requireNonNull(tools);
        previewCompletions = java.util.Objects.requireNonNull(completions);
        nodes.values().forEach(node -> node.block().setTag(PREVIEW_NODE, node));
    }

    synchronized boolean previewStart(Player player) {
        if (closed || previewTools == null) return false;
        HeldTool tool = previewTools.apply(player);
        MiningSession previous = previewMiners.get(player);
        Node target;
        if (previous != null && previous.sameTool(tool) && canContinueMining(player, previous.node())) {
            // 採掘中の対象をそのまま狙えている間は、手前に新しい採集物が湧いても切り替えない。
            target = previous.node();
        } else {
            target = tool == null ? null : previewTarget(player);
        }
        if (previous != null && (previous.node() != target || !previous.sameCharacter(tool))) previewStop(player);
        if (target == null) return false;
        var hit = target.mining().start(player.getUuid(), tool.miningTool(), ticks, true);
        if (hit.status() == GatheringMiningState.Status.MISS) {
            previewStop(player);
            return false;
        }
        if (hit.status() == GatheringMiningState.Status.TOOL_MISMATCH) {
            previewStop(player);
            notifyWrongTool(player, target.type().category());
            return true;
        }
        if (hit.status() == GatheringMiningState.Status.LEVEL_REQUIRED) {
            previewStop(player);
            tell(player, "P_5734", Component.text(tool.level()), Component.text(target.type().level()));
            return true;
        }
        if (hit.status() != GatheringMiningState.Status.BROKEN) previewMiners.put(player, new MiningSession(target, tool));
        previewFeedback(player, target, tool, hit);
        return true;
    }

    synchronized boolean previewMining(Player player) { return previewMiners.containsKey(player); }

    synchronized void previewStop(Player player) {
        var previous = previewMiners.remove(player);
        if (previous != null) {
            var node = previous.node();
            node.mining().stop(player.getUuid());
            if (previewMiners.values().stream().noneMatch(active -> active.node() == node)) node.contributors().clear();
            previewLabel(player, node, node.type().name().colorIfAbsent(NamedTextColor.WHITE));
        }
    }

    private void previewTick() {
        if (previewTools == null || previewMiners.isEmpty()) return;
        for (var entry : List.copyOf(previewMiners.entrySet())) {
            Player player = entry.getKey();
            MiningSession current = entry.getValue();
            if (previewMiners.get(player) != current) continue;
            HeldTool tool = previewTools.apply(player);
            Node node = current.node();
            if (!current.sameCharacter(tool) || !canContinueMining(player, node)) {
                previewStop(player);
                continue;
            }
            var pulse = node.mining().pulse(player.getUuid(), tool.miningTool(), ticks, true);
            if (pulse.status() == GatheringMiningState.Status.MISS
                    || pulse.status() == GatheringMiningState.Status.TOOL_MISMATCH
                    || pulse.status() == GatheringMiningState.Status.LEVEL_REQUIRED) previewStop(player);
            else previewFeedback(player, node, tool, pulse);
        }
    }

    private void notifyWrongTool(Player player, Category category) {
        Long last = player.getTag(WRONG_TOOL_NOTICE_TICK);
        if (last != null && ticks >= last && ticks - last < WRONG_TOOL_NOTICE_COOLDOWN_TICKS) return;
        player.setTag(WRONG_TOOL_NOTICE_TICK, ticks);
        tell(player, category == Category.MINING ? "gathering_wrong_tool_mining" : "gathering_wrong_tool_harvesting");
    }

    private void previewFeedback(Player player, Node node, HeldTool tool, GatheringMiningState.Result result) {
        if (result.status() != GatheringMiningState.Status.DAMAGED && result.status() != GatheringMiningState.Status.BROKEN)
            return;
        node.contributors().put(player.getUuid(), tool);
        player.swingMainHand();
        boolean broken = result.status() == GatheringMiningState.Status.BROKEN;
        boolean mining = node.type().category() == Category.MINING;
        var vanillaSound = broken ? node.type().broken() : node.type().hit();
        var rpSound = broken
                ? (mining ? RP_MINING_BREAK : RP_HARVEST_BREAK)
                : (mining ? RP_MINING_HIT : RP_HARVEST_HIT);
        playNodeSound(node, player, vanillaSound, rpSound, EFFECT_RANGE);
        if (!broken) {
            emitHitParticles(node);
            pulseHitScale(node);
            var gauge = previewHealthGauge(result.remaining(), node.type().maxHealth());
            for (var session : previewMiners.entrySet()) {
                if (session.getValue().node() == node) previewLabel(session.getKey(), node, gauge);
            }
        }
        if (broken) {
            if (!removeNode(node)) return;
            previewMiners.entrySet().removeIf(entry -> entry.getValue().node() == node);
            emitBreakParticles(node);
            node.remove();
            var eligible = result.contributions().stream().map(row -> {
                HeldTool captured = node.contributors().get(row.player());
                return captured == null || !java.util.Objects.equals(row.equipment(), captured.equipment()) ? null
                        : new CapturedContributor(row.player(), captured.account(), captured.connection(),
                                captured.generation(), row.equipment());
            }).filter(java.util.Objects::nonNull).toList();
            String source = node.source() == null ? null : placements.get(node.source());
            // Preview startup does not install a mutation sink.
            previewCompletions.accept(new HarvestCompletion(node.block().getUuid(), node.type().id(),
                    source == null ? node.type().id() : source, node.type().level(), System.currentTimeMillis(),
                    eligible, node.instance(), node.site().center()));
        }
    }

    private void playNodeSound(Node node, Player actor, Sound vanillaSound, Sound rpSound, double range) {
        if (vanillaSound == null && rpSound == null) return;
        var origin = node.site().center();
        double rangeSq = range * range;
        var heard = new java.util.HashSet<UUID>();
        node.instance().getEntityTracker().nearbyEntities(origin, range, EntityTracker.Target.PLAYERS, viewer -> {
            if (viewer.getPosition().distanceSquared(origin) > rangeSq) return;
            heard.add(viewer.getUuid());
            if (vanillaSound != null) viewer.playSound(vanillaSound, origin.x(), origin.y(), origin.z());
            if (rpSound != null && resourcePackReady.test(viewer))
                viewer.playSound(rpSound, origin.x(), origin.y(), origin.z());
        });
        if (actor != null && actor.getInstance() == node.instance() && !heard.contains(actor.getUuid())) {
            if (vanillaSound != null) actor.playSound(vanillaSound, origin.x(), origin.y(), origin.z());
            if (rpSound != null && resourcePackReady.test(actor))
                actor.playSound(rpSound, origin.x(), origin.y(), origin.z());
        }
    }

    private void emitSpawnEffects(Node node) {
        var origin = node.site().center().add(0, .4, 0);
        boolean mining = node.type().category() == Category.MINING;
        sendNearbyParticle(node.instance(), origin,
                new ParticlePacket(Particle.BLOCK.withBlock(node.type().block()), origin,
                        new Vec(.28, .22, .28), .03f, 8), EFFECT_RANGE);
        sendNearbyParticle(node.instance(), origin,
                new ParticlePacket(mining ? Particle.CRIT : Particle.HAPPY_VILLAGER, origin.add(0, .2, 0),
                        new Vec(.32, .28, .32), .02f, mining ? 6 : 5), EFFECT_RANGE);
        playNodeSound(node, null, mining ? VANILLA_SPAWN_MINING : VANILLA_SPAWN_HARVEST, RP_SPAWN, SPAWN_SOUND_RANGE);
    }

    private static void emitHitParticles(Node node) {
        var origin = node.site().center().add(0, .45, 0);
        boolean mining = node.type().category() == Category.MINING;
        sendNearbyParticle(node.instance(), origin,
                new ParticlePacket(Particle.BLOCK.withBlock(node.type().block()), origin,
                        new Vec(.24, .28, .24), .04f, 8), EFFECT_RANGE);
        sendNearbyParticle(node.instance(), origin,
                new ParticlePacket(mining ? Particle.ELECTRIC_SPARK : Particle.COMPOSTER, origin.add(0, .1, 0),
                        new Vec(.28, .28, .28), .05f, 3), EFFECT_RANGE);
    }

    private static void emitBreakParticles(Node node) {
        var origin = node.site().center().add(0, .5, 0);
        boolean mining = node.type().category() == Category.MINING;
        sendNearbyParticle(node.instance(), origin,
                new ParticlePacket(Particle.BLOCK.withBlock(node.type().block()), origin,
                        new Vec(.32, .42, .32), .04f, 20), 64);
        sendNearbyParticle(node.instance(), origin,
                new ParticlePacket(mining ? Particle.ELECTRIC_SPARK : Particle.HAPPY_VILLAGER, origin.add(0, .15, 0),
                        new Vec(.4, .38, .4), .04f, mining ? 10 : 8), 64);
    }

    private static void emitAmbientParticles(Node node) {
        var players = node.instance().getPlayers();
        if (players.isEmpty()) return;
        var origin = node.site().center().add(0, node.type().scale().y() * .55, 0);
        double rangeSq = AMBIENT_RANGE * AMBIENT_RANGE;
        boolean hasNearby = false;
        for (Player viewer : players) {
            if (viewer.getPosition().distanceSquared(origin) <= rangeSq) {
                hasNearby = true;
                break;
            }
        }
        if (!hasNearby) return;
        boolean mining = node.type().category() == Category.MINING;
        sendNearbyParticle(node.instance(), origin,
                new ParticlePacket(mining ? Particle.WAX_OFF : Particle.SPORE_BLOSSOM_AIR, origin,
                        new Vec(.32, .25, .32), .01f, 2), AMBIENT_RANGE);
    }

    private static void sendNearbyParticle(Instance instance, Pos origin, ParticlePacket packet, double range) {
        double rangeSq = range * range;
        instance.getEntityTracker().nearbyEntities(origin, range, EntityTracker.Target.PLAYERS, viewer -> {
            if (viewer.getPosition().distanceSquared(origin) <= rangeSq) viewer.sendPacket(packet);
        });
    }

    private void pulseHitScale(Node node) {
        var scale = node.type().scale();
        var squashed = new Vec(scale.x() * 1.08, scale.y() * 0.86, scale.z() * 1.08);
        node.block().editEntityMeta(BlockDisplayMeta.class, meta -> {
            meta.setTransformationInterpolationStartDelta(0);
            meta.setTransformationInterpolationDuration(HIT_PULSE_TICKS);
            meta.setScale(squashed);
            meta.setTranslation(new Vec(-squashed.x() / 2, 0, -squashed.z() / 2));
        });
        MinecraftServer.getSchedulerManager().scheduleTask(() -> {
            synchronized (this) {
                if (closed || nodes.get(node.site()) != node || !node.block().isActive()) return;
                node.block().editEntityMeta(BlockDisplayMeta.class, meta -> {
                    meta.setTransformationInterpolationStartDelta(0);
                    meta.setTransformationInterpolationDuration(HIT_PULSE_TICKS);
                    meta.setScale(scale);
                    meta.setTranslation(new Vec(-scale.x() / 2, 0, -scale.z() / 2));
                });
            }
        }, TaskSchedule.tick(HIT_PULSE_TICKS + 1), TaskSchedule.stop());
    }

    private static void previewLabel(Player player, Node node, Component label) {
        if (player.getInstance() == node.instance() && node.name().isActive()) {
            player.sendPacket(new EntityMetaDataPacket(node.name().getEntityId(),
                    Map.of(MetadataDef.TextDisplay.TEXT.index(), Metadata.Component(label))));
        }
    }

    static Component previewHealthGauge(int remaining, int maximum) {
        int max = Math.max(1, maximum);
        int hp = Math.clamp(remaining, 0, max);
        int filled = (int) Math.round(hp / (double) max * 10d);
        return Component.text("[", NamedTextColor.YELLOW)
                .append(Component.text("|".repeat(filled), NamedTextColor.GREEN))
                .append(Component.text("|".repeat(10 - filled), NamedTextColor.GRAY))
                .append(Component.text("] ", NamedTextColor.YELLOW))
                .append(Component.text(hp, NamedTextColor.WHITE))
                .append(Component.text("/", NamedTextColor.GRAY))
                .append(Component.text(max, NamedTextColor.WHITE));
    }

    private boolean canContinueMining(Player player, Node node) {
        Instance world = player.getInstance();
        if (world == null || node.instance() != world || nodes.get(node.site()) != node || !node.block().isActive())
            return false;
        Pos eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        var chunk = world.getChunkAt(eye);
        if (chunk == null || !chunk.isLoaded()) return false;
        Vec direction = eye.direction();
        var trace = CollisionUtils.handlePhysics(world, chunk, RAY, eye, direction.mul(HARVEST_REACH), null, true);
        double allowed = trace.hasCollision() ? eye.distance(trace.newPosition()) : HARVEST_REACH;
        return Double.isFinite(rayHitDistance(node, eye, direction, allowed));
    }

    private Node previewTarget(Player player) {
        Instance world = player.getInstance();
        if (world == null) return null;
        Pos eye = player.getPosition().add(0, player.getEyeHeight(), 0);
        var chunk = world.getChunkAt(eye);
        if (chunk == null || !chunk.isLoaded()) return null;
        Vec direction = eye.direction();
        var trace = CollisionUtils.handlePhysics(world, chunk, RAY, eye, direction.mul(HARVEST_REACH), null, true);
        double allowed = trace.hasCollision() ? eye.distance(trace.newPosition()) : HARVEST_REACH;
        var nearest = new Node[1];
        var distance = new double[]{allowed};
        world.getEntityTracker().nearbyEntities(eye, HARVEST_REACH + 1d, EntityTracker.Target.ENTITIES, entity -> {
            Node node = entity.getTag(PREVIEW_NODE);
            if (node == null || node.instance() != world || nodes.get(node.site()) != node || !entity.isActive()) return;
            double entry = rayHitDistance(node, eye, direction, distance[0]);
            if (!Double.isFinite(entry)) return;
            if (entry == distance[0] && nearest[0] != null
                    && entity.getUuid().compareTo(nearest[0].block().getUuid()) >= 0) return;
            nearest[0] = node;
            distance[0] = entry;
        });
        return nearest[0];
    }

    private static double rayHitDistance(Node node, Pos eye, Vec direction, double maxDistance) {
        var offset = node.site().center().add(0, .55, 0).sub(eye);
        double along = direction.dot(offset);
        double discriminant = along * along - offset.lengthSquared() + HARVEST_RADIUS * HARVEST_RADIUS;
        if (discriminant < 0) return Double.NaN;
        double chord = Math.sqrt(discriminant);
        double entry = Math.max(0, along - chord);
        return along + chord < 0 || entry > maxDistance ? Double.NaN : entry;
    }

    public synchronized List<DisplaySite> displaySites() {
        List<DisplaySite> result = new ArrayList<>();
        for (var placement : placements.entrySet()) {
            Instance instance = findWorld.apply(placement.getKey().world());
            if (instance == null) continue;
            Spawner type = spawners.get(placement.getValue());
            Material material = type == null ? Material.RESPAWN_ANCHOR : type.material();
            var label = messages.component("ja", "P_5729", nameOf(type));
            result.add(new DisplaySite(instance, placement.getKey().center(), material, label));
        }
        return List.copyOf(result);
    }

    synchronized List<String> objectIds() {
        return List.copyOf(objects.keySet());
    }

    synchronized List<String> spawnerIds() {
        return List.copyOf(spawners.keySet());
    }

    synchronized int nodeCount() {
        return nodes.size();
    }

    synchronized int placementCount() {
        return placements.size();
    }

    synchronized UUID spawn(Player player, String id) {
        Instance instance = player.getInstance();
        Site place = site(instance, player.getPosition());
        return place == null ? null : spawn(instance, place, objects.get(id), null);
    }

    synchronized ItemStack spawnerItem(String id) {
        Spawner spawner = spawners.get(id);
        if (spawner == null) return null;
        List<Component> lore = new ArrayList<>();
        lore.add(messages.component("ja", "gathering_tool_material", Component.text(spawner.material().key().value())));
        lore.add(messages.component("ja", "gathering_tool_conditions",
                Component.text(spawner.radius()), Component.text(spawner.interval())));
        lore.add(messages.component("ja", "gathering_tool_times",
                Component.text(String.join("、", spawner.times().stream().map(GatheringDefinitions.Window::description).toList()))));
        lore.add(messages.component("ja", "gathering_tool_ground",
                spawner.bases().isEmpty() ? messages.component("ja", "gathering_unspecified")
                        : Component.text(String.join("、", spawner.bases().stream().map(b -> b.key().value()).toList()))));
        lore.add(messages.component("ja", "gathering_tool_limits", Component.text(spawner.maxAlive()),
                Component.text(spawner.maxNearby()), Component.text(spawner.perPlayer())));
        for (var entry : spawner.targets()) {
            lore.add(messages.component("ja", "gathering_tool_target", objectName(entry.id()),
                    Component.text(entry.weight())));
        }
        return ItemStack.of(spawner.material()).withCustomName(messages.component("ja", "P_5729", nameOf(spawner)))
                .withLore(lore).withTag(SPAWNER_ITEM, id);
    }

    synchronized Component spawnerName(String id) {
        return nameOf(spawners.get(id));
    }

    private Component nameOf(Spawner spawner) {
        if (spawner == null || spawner.targets().isEmpty()) return messages.component("ja", "gathering_no_targets");
        return Component.join(JoinConfiguration.separator(Component.text("、")),
                spawner.targets().stream().map(entry -> objectName(entry.id())).distinct().toList());
    }

    private Component objectName(String id) {
        ObjectType type = objects.get(id);
        return type == null ? messages.component("ja", "gathering_undefined_target") : type.name();
    }

    boolean canAdmin(Player player) {
        return !closed && admin.test(player);
    }

    boolean inAdminMode(Player player) {
        return !closed && adminMode.test(player);
    }

    boolean canManageTools(Player player) {
        return canAdmin(player) && inAdminMode(player);
    }

    /** 既存の設置権限がある採集スポナーの道具に、ブロック入力を許可する。 */
    public boolean holdsAuthorizedPlacementTool(Player player) {
        return (player.getItemInHand(PlayerHand.MAIN).getTag(SPAWNER_ITEM) != null
                || player.getItemInHand(PlayerHand.OFF).getTag(SPAWNER_ITEM) != null) && canManageTools(player);
    }

    boolean canRemoveBySight(Player player) {
        return canManageTools(player) && spawnerViewer.test(player);
    }

    void tell(Player player, String key, Component... values) {
        messages.sendSystem(player, language.apply(player), key, values);
    }

    Component copyable(Player player, String value) {
        return ChatActions.copyable(value, messages, language.apply(player));
    }

    Site site(Instance instance, Point point) {
        if (instance == null) return null;
        String world = worldId.apply(instance);
        return world == null ? null : Site.at(world, point);
    }

    synchronized Site placementAt(Site position) {
        if (!placements.containsKey(position)) return null;
        return orderedSites.stream().filter(position::equals).findFirst().orElse(null);
    }

    synchronized List<Site> sites(Instance instance) {
        String world = worldId.apply(instance);
        return world == null ? List.of() : orderedSites.stream().filter(site -> world.equals(site.world())).toList();
    }

    synchronized void place(Player player, String id, Site site, Runnable completed) throws IOException {
        if (closed || site == null || !spawners.containsKey(id) || placementIds.containsKey(site)) {
            tell(player, "P_5711", spawnerName(id));
            return;
        }
        var row = editor.createRow("gathering_spawner", null, site.world(), site.x(), site.y(), site.z(), 0, 0);
        row.addProperty("templateId", id);
        editor.save(player, row, completed);
    }

    synchronized void remove(Player player, Site site, Runnable completed) {
        if (closed || orderedSites.stream().noneMatch(current -> current == site)) return;
        editor.remove(player, placementIds.get(site), completed);
    }

    void refresh(Player player, Runnable completed) { editor.reload(player, completed); }

    public Runnable prepareReload(JsonObject snapshot) throws IOException {
        Map<Site, String> ids = new LinkedHashMap<>(), next = new LinkedHashMap<>();
        for (var entry : snapshot.getAsJsonArray("placements")) {
            var row = entry.getAsJsonObject();
            if (!"gathering_spawner".equals(row.get("kind").getAsString())) continue;
            String world = row.get("worldName").getAsString();
            Instance instance = findWorld.apply(world);
            String name = instance == null ? null : worldId.apply(instance);
            var site = new Site(name == null ? world : name, row.get("x").getAsInt(),
                    row.get("y").getAsInt(), row.get("z").getAsInt());
            if (ids.putIfAbsent(site, row.get("placementId").getAsString()) != null)
                throw new IOException("採集スポナーの配置座標が重複しています " + site);
            if (row.get("enabled").getAsBoolean()) next.put(site, row.get("templateId").getAsString());
        }
        return () -> replacePlacements(ids, next);
    }

    private synchronized void replacePlacements(Map<Site, String> ids, Map<Site, String> next) {
        if (closed) return;
        placementIds = ids;
        if (next.equals(placements)) return;
        if (placements != null) {
            nextCheck.keySet().removeIf(site -> !java.util.Objects.equals(next.get(site), placements.get(site)));
            var iterator = nodes.entrySet().iterator();
            while (iterator.hasNext()) {
                var node = iterator.next().getValue();
                var source = node.source();
                if (source == null || java.util.Objects.equals(next.get(source), placements.get(source))) continue;
                iterator.remove();
                unindexNode(node);
                node.remove();
            }
        }
        installPlacements(next);
        if (next.isEmpty()) {
            LOG.log(System.Logger.Level.WARNING,
                    "採集スポナーの配置が0件です。WorldPlacementDB に gathering_spawner を登録してください。");
        } else {
            LOG.log(System.Logger.Level.INFO, "採集スポナー配置を読み込みました: " + next.size() + " 件");
        }
    }

    private void installPlacements(Map<Site, String> locations) {
        placements = locations;
        orderedSites = List.copyOf(locations.keySet());
        nextSite = 0;
    }

    synchronized void tick() {
        if (closed) return;
        ticks++;
        previewTick();
        if (MinecraftServer.getConnectionManager().getOnlinePlayers().isEmpty()) return;
        if (ticks % AMBIENT_INTERVAL_TICKS == 0 && !nodes.isEmpty()) {
            var active = List.copyOf(nodes.values());
            int count = Math.min(AMBIENT_NODES_PER_PULSE, active.size());
            if (nextAmbient >= active.size()) nextAmbient = 0;
            for (int i = 0; i < count; i++) {
                emitAmbientParticles(active.get(nextAmbient++));
                if (nextAmbient >= active.size()) nextAmbient = 0;
            }
        }
        int remaining = Math.min(SITES_PER_TICK, orderedSites.size());
        if (remaining == 0) return;
        try {
            while (remaining-- > 0) {
                Site site = orderedSites.get(nextSite++);
                if (nextSite == orderedSites.size()) nextSite = 0;
                Instance instance = findWorld.apply(site.world());
                if (instance == null || !hasActivePlayer(instance)) continue;
                Spawner spawner = spawners.get(placements.get(site));
                if (spawner == null || spawner.targets().isEmpty() || ticks < nextCheck.getOrDefault(site, 0L)) continue;
                nextCheck.put(site, saturatedAdd(ticks, spawner.interval()));
                if (spawnAtSite(instance, site, spawner)) return;
            }
        } finally {
            tickActiveInstances.clear();
        }
    }

    private boolean hasActivePlayer(Instance instance) {
        Boolean cached = tickActiveInstances.get(instance);
        if (cached != null) return cached;
        boolean active = false;
        var players = instance.getPlayers();
        if (!players.isEmpty()) {
            for (Player player : players) {
                if (player.isOnline() && player.getGameMode() != GameMode.SPECTATOR) {
                    active = true;
                    break;
                }
            }
        }
        tickActiveInstances.put(instance, active);
        return active;
    }

    private boolean spawnAtSite(Instance instance, Site site, Spawner spawner) {
        if (!spawner.activeAt(instance.getTime())) return false;
        Pos origin = site.center();
        double radiusSquared = spawner.radius() * spawner.radius();
        int players = 0;
        for (Player player : instance.getPlayers()) {
            if (!player.isOnline() || player.getGameMode() == GameMode.SPECTATOR) continue;
            if (player.getPosition().distanceSquared(origin) <= radiusSquared) {
                if (++players >= MAX_PLAYER_SCALE) break;
            }
        }
        if (players == 0) return false;
        long desired = Math.min(spawner.maxAlive(), (long) players * spawner.perPlayer());
        int alive = aliveBySource.getOrDefault(site, 0);
        if (alive >= desired) return false;
        if (countNearby(instance, origin, spawner.radius(), radiusSquared, spawner.maxNearby()) >= spawner.maxNearby())
            return false;
        ObjectType type = objects.get(spawner.nextTarget());
        if (type == null) return false;
        Site candidate = findGround(instance, site, spawner, radiusSquared);
        return candidate != null && spawn(instance, candidate, type, site) != null;
    }

    private int countNearby(Instance instance, Pos origin, double radius, double radiusSquared, int limit) {
        if (limit <= 0 || !(radius >= 0d)) return 0;
        var byChunk = nodesByInstanceChunk.get(instance);
        if (byChunk == null || byChunk.isEmpty()) return 0;
        int minChunkX = (int) Math.floor((origin.x() - radius) / 16.0);
        int maxChunkX = (int) Math.floor((origin.x() + radius) / 16.0);
        int minChunkZ = (int) Math.floor((origin.z() - radius) / 16.0);
        int maxChunkZ = (int) Math.floor((origin.z() + radius) / 16.0);
        long spanX = (long) maxChunkX - minChunkX + 1L;
        long spanZ = (long) maxChunkZ - minChunkZ + 1L;
        int nearby = 0;
        if (spanX > 0 && spanZ > 0 && spanX <= byChunk.size() && spanZ <= byChunk.size() / spanX) {
            for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                    var bucket = byChunk.get(CoordConversion.chunkIndex(cx, cz));
                    if (bucket == null) continue;
                    for (int i = 0; i < bucket.size(); i++) {
                        if (bucket.get(i).site().center().distanceSquared(origin) <= radiusSquared) {
                            if (++nearby >= limit) return nearby;
                        }
                    }
                }
            }
        } else {
            for (var bucket : byChunk.values()) {
                for (int i = 0; i < bucket.size(); i++) {
                    if (bucket.get(i).site().center().distanceSquared(origin) <= radiusSquared) {
                        if (++nearby >= limit) return nearby;
                    }
                }
            }
        }
        return nearby;
    }

    /** 1 回の判定で探す列数・高さを制限し、読込済みのチャンクにだけ配置する。 */
    private Site findGround(Instance instance, Site origin, Spawner spawner, double radiusSquared) {
        var random = ThreadLocalRandom.current();
        var dimension = instance.getCachedDimensionType();
        for (int attempt = 0; attempt < COLUMNS_PER_CHECK; attempt++) {
            int x = origin.x() + (int) Math.round(random.nextDouble(-spawner.radius(), spawner.radius()));
            int z = origin.z() + (int) Math.round(random.nextDouble(-spawner.radius(), spawner.radius()));
            double dx = (double) x - origin.x();
            double dz = (double) z - origin.z();
            double horizontalSquared = dx * dx + dz * dz;
            if (horizontalSquared > radiusSquared) continue;
            int vertical = (int) Math.floor(Math.sqrt(radiusSquared - horizontalSquared));
            var chunk = instance.getChunkAt(x, z);
            if (chunk == null) continue;
            int bottom = (int) Math.max(dimension.minY() + 1, (long) origin.y() - vertical);
            int top = (int) Math.min(dimension.maxY() - 1, (long) origin.y() + vertical);
            chunk.lockReadLock();
            try {
                if (!chunk.isLoaded()) continue;
                int localX = CoordConversion.globalToSectionRelative(x);
                int localZ = CoordConversion.globalToSectionRelative(z);
                int surface = chunk.motionBlockingHeightmap().getHeight(localX, localZ) + 1;
                int scanTop = top;
                int scanBottom = bottom;
                if (scanTop - scanBottom >= BLOCKS_PER_COLUMN) {
                    // 屋外スポナーは地表付近から、洞窟など天井下のスポナーは配置座標付近から探す。
                    int anchor = surface >= bottom && surface <= top ? surface : origin.y() + BLOCKS_PER_COLUMN / 2;
                    scanTop = Math.min(top, anchor);
                    scanBottom = Math.max(bottom, scanTop - BLOCKS_PER_COLUMN + 1);
                }
                for (int y = scanTop; y >= scanBottom; y--) {
                    Block floor = chunk.getBlock(x, y - 1, z);
                    if (!floor.solid() || (!spawner.bases().isEmpty()
                            && spawner.bases().stream().noneMatch(base -> base.key().equals(floor.key())))) continue;
                    Block space = chunk.getBlock(x, y, z);
                    if (space.solid() || space.liquid()) continue;
                    var site = new Site(origin.world(), x, y, z);
                    if (!nodes.containsKey(site) && !placements.containsKey(site)) return site;
                    break;
                }
            } finally {
                chunk.unlockReadLock();
            }
        }
        return null;
    }

    private UUID spawn(Instance instance, Site site, ObjectType type, Site origin) {
        if (closed || type == null || nodes.containsKey(site) || !instance.isChunkLoaded(site.center())) return null;
        var dimension = instance.getCachedDimensionType();
        if (site.y() < dimension.minY() || site.y() >= dimension.maxY()) return null;
        var scale = type.scale();
        var startScale = new Vec(scale.x() * 0.15, scale.y() * 0.15, scale.z() * 0.15);
        var block = DisplayEntities.blockDisplay(meta -> {
            meta.setBlockState(type.block());
            meta.setScale(startScale);
            meta.setTranslation(new Vec(-startScale.x() / 2, 0, -startScale.z() / 2));
        });
        var text = DisplayEntities.textDisplay(meta -> {
            meta.setText(type.name().colorIfAbsent(NamedTextColor.WHITE));
            meta.setBillboardRenderConstraints(BillboardConstraints.CENTER);
            meta.setShadow(true);
            meta.setUseDefaultBackground(false);
            meta.setBackgroundColor(0);
            meta.setScale(new Vec(0.65, 0.65, 0.65));
        });
        double auraFootprint = Math.max(scale.x(), scale.z()) * 0.95;
        String auraModel = type.category() == Category.MINING ? MODEL_MINING : MODEL_HARVESTING;
        var aura = DisplayEntities.itemDisplay(meta -> {
            meta.setItemStack(ItemStack.of(Material.PAPER).with(DataComponents.ITEM_MODEL, auraModel));
            meta.setScale(new Vec(auraFootprint, scale.y() * 0.95, auraFootprint));
        });
        // リソースパック未適用・統合版クライアントには専用アイテムを表示しない。
        aura.updateViewableRule(player -> resourcePackReady.test(player));
        // 統合版は BLOCK_DISPLAY の表示に依存せず、非拾得の浮遊アイテムを目印として出す。
        var marker = DisplayEntities.markerItem(meta -> meta.setItem(ItemStack.of(markerMaterial(type))));
        marker.updateViewableRule(BedrockInventoryBridge::isBedrock);
        block.updateViewableRule(player -> !BedrockInventoryBridge.isBedrock(player));
        Node node = new Node(instance, site, origin, block, text, aura, marker, type, type.mining(), new HashMap<>());
        if (previewTools != null) block.setTag(PREVIEW_NODE, node);
        indexNode(node);
        try {
            var blockReady = block.setInstance(instance, site.center());
            var nameReady = text.setInstance(instance, site.center().add(0, scale.y() + 0.25, 0));
            var auraReady = aura.setInstance(instance, site.center().add(0, scale.y() * 0.5, 0));
            var markerReady = marker.setInstance(instance, site.center().add(0, BEDROCK_MARKER_HEIGHT, 0));
            CompletableFuture.allOf(blockReady, nameReady, auraReady, markerReady).whenComplete((ignored, failure) -> {
                synchronized (this) {
                    if (failure != null || nodes.get(site) != node) {
                        removeNode(node);
                        node.remove();
                        if (failure != null) LOG.log(System.Logger.Level.WARNING, "採集物を配置できませんでした " + site, failure);
                        return;
                    }
                    block.editEntityMeta(BlockDisplayMeta.class, meta -> {
                        meta.setTransformationInterpolationStartDelta(0);
                        meta.setTransformationInterpolationDuration(SPAWN_ANIM_TICKS);
                        meta.setScale(scale);
                        meta.setTranslation(new Vec(-scale.x() / 2, 0, -scale.z() / 2));
                    });
                    emitSpawnEffects(node);
                }
            });
        } catch (RuntimeException failure) {
            removeNode(node);
            node.remove();
            LOG.log(System.Logger.Level.WARNING, "採集物を配置できませんでした " + site, failure);
            return null;
        }
        return nodes.get(site) == node ? block.getUuid() : null;
    }

    private void indexNode(Node node) {
        nodes.put(node.site(), node);
        if (node.source() != null) {
            aliveBySource.merge(node.source(), 1, Integer::sum);
        }
        nodesByInstanceChunk
                .computeIfAbsent(node.instance(), ignored -> new HashMap<>())
                .computeIfAbsent(chunkKey(node.site()), ignored -> new ArrayList<>(2))
                .add(node);
    }

    private boolean removeNode(Node node) {
        if (!nodes.remove(node.site(), node)) return false;
        unindexNode(node);
        return true;
    }

    private void unindexNode(Node node) {
        if (node.source() != null) {
            aliveBySource.computeIfPresent(node.source(), (ignored, count) -> count <= 1 ? null : count - 1);
        }
        var byChunk = nodesByInstanceChunk.get(node.instance());
        if (byChunk != null) {
            long key = chunkKey(node.site());
            var bucket = byChunk.get(key);
            if (bucket != null) {
                for (int i = bucket.size() - 1; i >= 0; i--) {
                    if (bucket.get(i) == node) {
                        bucket.remove(i);
                        break;
                    }
                }
                if (bucket.isEmpty()) byChunk.remove(key);
            }
            if (byChunk.isEmpty()) nodesByInstanceChunk.remove(node.instance());
        }
    }

    private static long chunkKey(Site site) {
        return CoordConversion.chunkIndex(
                CoordConversion.globalToChunk(site.x()),
                CoordConversion.globalToChunk(site.z()));
    }

    private static Material markerMaterial(ObjectType type) {
        Material material = Material.fromKey(type.block().key());
        if (material != null && material != Material.AIR) return material;
        return type.category() == Category.MINING ? Material.RAW_IRON : Material.WHEAT;
    }

    private static long saturatedAdd(long now, long interval) {
        return now + Math.min(Long.MAX_VALUE - now, interval);
    }

    private void clearNodes() {
        List<Node> removed = List.copyOf(nodes.values());
        nodes.clear();
        aliveBySource.clear();
        nodesByInstanceChunk.clear();
        previewMiners.clear();
        removed.forEach(Node::remove);
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (tickTask != null) tickTask.cancel();
        if (inputs != null) inputs.close();
        if (command != null) MinecraftServer.getCommandManager().unregister(command);
        clearNodes();
    }
}
