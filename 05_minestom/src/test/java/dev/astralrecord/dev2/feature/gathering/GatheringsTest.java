package dev.astralrecord.dev2.feature.gathering;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;
import dev.astralrecord.dev2.feature.gathering.GatheringPlacements.Site;
import dev.astralrecord.dev2.shared.text.MessageCatalog;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.EventDispatcher;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.listener.TabCompleteListener;
import net.minestom.server.network.ConnectionState;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.client.play.ClientPunchPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.AcknowledgeBlockChangePacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.tag.Tag;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class GatheringsTest {
    private static final Pos ORIGIN = new Pos(8.5, 40, 8.5, 0, 24);
    private static final Pos FLOOR = new Pos(8, 39, 10);
    private static final String PAPER_WORLD = "plugins/AstralRecord/worlds/base/starlit_nox";
    private static final Site PLACEMENT = new Site("starlit_nox", 8, 40, 10);
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private final AtomicBoolean admin = new AtomicBoolean(true);
    private final AtomicBoolean tools = new AtomicBoolean(true);
    private final AtomicBoolean spawnerViewer = new AtomicBoolean(true);
    private final List<SendablePacket> packets = new ArrayList<>();
    private BiConsumer<Player, Runnable> authorization = (actor, edit) -> edit.run();
    private InstanceContainer instance;
    private Player player;
    private Gatherings gatherings;
    private Path directory;

    @Before
    public void start() throws IOException {
        MinecraftServer.init();
        instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.setGenerator(unit -> unit.modifier().fillHeight(39, 40, Block.GRASS_BLOCK));
        instance.loadChunk(ORIGIN).join();
        var connection = new PlayerConnection() {
            @Override public void sendPacket(SendablePacket packet) { packets.add(packet); }
            @Override public SocketAddress getRemoteAddress() { return new InetSocketAddress("127.0.0.1", 0); }
        };
        player = new Player(connection, new GameProfile(UUID.randomUUID(), "gather_fixture"));
        connection.setPlayer(player);
        connection.setClientState(ConnectionState.PLAY);
        connection.setServerState(ConnectionState.PLAY);
        player.setInstance(instance, ORIGIN).join();
        player.setGameMode(GameMode.ADVENTURE);
        directory = temp.newFolder().toPath();
        var messages = MessageCatalog.load(Path.of("."), "gathering");
        gatherings = new Gatherings(directory, GatheringsTest::definitions,
                world -> world == instance ? "starlit_nox" : null,
                id -> "starlit_nox".equals(id) || PAPER_WORLD.equals(id) ? instance : null,
                ignored -> admin.get(), ignored -> tools.get(), ignored -> spawnerViewer.get(),
                ignored -> "ja", messages);
        gatherings.register((actor, edit) -> authorization.accept(actor, edit));
    }

    @After
    public void close() {
        if (gatherings != null) gatherings.close();
        if (player != null) player.remove();
        if (instance != null) MinecraftServer.getInstanceManager().unregisterInstance(instance);
    }

    @Test
    public void placedToolPersistsAndCanBeRemovedWithoutEditingTheTerrain() throws IOException {
        authorization = (actor, edit) -> {};
        command("gathering spawner item herbs 2");
        assertTrue(player.getItemInMainHand().isAir());
        authorization = (actor, edit) -> edit.run();
        admin.set(false);
        tools.set(false);
        command("gathering spawner item herbs 2");
        assertTrue(player.getItemInMainHand().isAir());
        tools.set(true);
        var placeholder = ItemStack.of(Material.STONE_BUTTON).withTag(Tag.Boolean("astralrecord.bag_display"), true);
        player.getInventory().setItemStack(0, placeholder);
        for (int slot = 1; slot < 9; slot++) player.getInventory().setItemStack(slot, ItemStack.of(Material.STONE));
        command("gathering spawner item herbs 65");
        assertEquals(placeholder, player.getItemInMainHand());
        command("gathering spawner item herbs 2");
        assertEquals("herbs", player.getItemInMainHand().getTag(Gatherings.SPAWNER_ITEM));
        assertEquals(2, player.getItemInMainHand().amount());
        admin.set(true);

        var packet = new ClientPlayerBlockPlacementPacket(PlayerHand.MAIN, FLOOR, BlockFace.TOP,
                0.5f, 1, 0.5f, false, false, 42);
        MinecraftServer.getPacketListenerManager().processClientPacket(packet, player.getPlayerConnection());
        assertTrue(packets.contains(new AcknowledgeBlockChangePacket(42)));
        assertSame(Block.AIR, instance.getBlock(PLACEMENT.center()));
        assertEquals(2, player.getItemInMainHand().amount());
        assertEquals(Map.of(PLACEMENT, "herbs"), new GatheringPlacements(directory).read());
        assertEquals(1, gatherings.displaySites().size());

        MinecraftServer.getPacketListenerManager().processClientPacket(packet, player.getPlayerConnection());
        assertEquals(2, player.getItemInMainHand().amount());
        assertEquals(1, gatherings.placementCount());

        player.addPacketToQueue(new ClientPlayerActionPacket(ClientPlayerActionPacket.Status.CANCELLED_DIGGING,
                FLOOR.withY(-2047), BlockFace.TOP, 43));
        player.interpretPacketQueue();
        assertTrue(packets.contains(new AcknowledgeBlockChangePacket(43)));
        assertEquals(1, gatherings.placementCount());

        spawnerViewer.set(false);
        player.addPacketToQueue(new ClientPunchPacket());
        player.interpretPacketQueue();
        assertEquals(Map.of(PLACEMENT, "herbs"), new GatheringPlacements(directory).read());

        spawnerViewer.set(true);
        player.addPacketToQueue(new ClientPunchPacket());
        player.interpretPacketQueue();
        assertEquals(0, gatherings.placementCount());
        assertTrue(new GatheringPlacements(directory).read().isEmpty());
        assertSame(Block.GRASS_BLOCK, instance.getBlock(FLOOR));
    }

    @Test
    public void reloadPreservesValidStateWhenLegacyYamlIsMalformed() throws IOException {
        Path file = directory.resolve("gathering_spawners.yml");
        Files.writeString(file, """
                spawners:
                - id: herbs
                  world: %s
                  x: 8
                  y: 40
                  z: 10
                - id: retired_spawner
                  world: unloaded_legacy_world
                  x: -25
                  y: 72
                  z: -10
                """.formatted(PAPER_WORLD));
        command("gathering load");
        assertEquals(2, gatherings.placementCount());
        assertEquals(1, gatherings.displaySites().size());
        Files.writeString(file, Files.readString(file) + """
                - id: herbs
                  world: starlit_nox
                  x: 8
                  y: 40
                  z: 10
                """);
        assertThrows(IOException.class, () -> gatherings.reload(true));
        assertEquals(2, gatherings.placementCount());
        assertTrue(gatherings.remove(gatherings.placementAt(PLACEMENT)));
        assertEquals(Map.of(new Site("unloaded_legacy_world", -25, 72, -10), "retired_spawner"),
                new GatheringPlacements(directory).read());

        Files.writeString(file, "spawners: [ { id: herbs, world: starlit_nox, x: invalid } ]");
        assertThrows(IOException.class, () -> gatherings.reload(true));
        assertEquals(1, gatherings.placementCount());
        assertTrue(gatherings.displaySites().isEmpty());
    }

    @Test
    public void spawnsFromCommandsAndMasterPlacementAndClearsOwnedEntitiesOnReload() throws IOException {
        command("gathering spawn gathering:flower");
        assertEquals(1, gatherings.nodeCount());
        command("gathering spawn flower");
        assertEquals(1, gatherings.nodeCount());
        assertTrue(gatherings.place("herbs", PLACEMENT));
        for (int tick = 0; tick < 30; tick++) gatherings.tick();
        assertEquals(2, gatherings.nodeCount());
        assertEquals(5, instance.getEntities().size());

        command("gathering spawner reload");
        assertEquals(1, gatherings.placementCount());
        assertEquals(0, gatherings.nodeCount());
        assertEquals(1, instance.getEntities().size());
    }

    @Test
    public void completesLoadedIdsAndAmountsOnlyForEligibleAdministrators() {
        assertEquals(List.of("flower"), suggestions("/gathering spawn "));
        assertEquals(List.of("flower"), suggestions("/gathering spawn F"));
        assertEquals(List.of("herbs"), suggestions("/gathering spawner item he"));
        assertEquals(List.of("1", "16", "64"), suggestions("/gathering spawner item herbs "));
        assertTrue(suggestions("/gathering spawner item unknown ").isEmpty());
        tools.set(false);
        assertTrue(suggestions("/gathering spawner item ").isEmpty());
        admin.set(false);
        assertTrue(suggestions("/gathering spawn ").isEmpty());
    }

    @Test
    public void cachedPermissionAloneDoesNotPlaceOrRemove() throws IOException {
        command("gathering spawner item herbs");
        var requests = new ArrayList<Runnable>();
        authorization = (actor, edit) -> requests.add(edit);

        usePlacementTool(44);
        assertTrue(packets.contains(new AcknowledgeBlockChangePacket(44)));
        assertTrue(new GatheringPlacements(directory).read().isEmpty());

        assertTrue(gatherings.place("herbs", PLACEMENT));
        instance.setBlock(PLACEMENT.center(), Block.SPAWNER);
        var breakEvent = new PlayerBlockBreakEvent(player, instance, Block.SPAWNER, Block.AIR,
                PLACEMENT.center().asBlockVec(), BlockFace.NORTH);
        EventDispatcher.call(breakEvent);
        assertTrue(breakEvent.isCancelled());
        instance.setBlock(PLACEMENT.center(), Block.AIR);

        player.addPacketToQueue(new ClientPunchPacket());
        player.interpretPacketQueue();
        assertEquals(3, requests.size());
        assertEquals(Map.of(PLACEMENT, "herbs"), new GatheringPlacements(directory).read());
    }

    @Test
    public void delayedEditsRecheckTheToolWorldAndPlacement() throws IOException {
        command("gathering spawner item herbs");
        var requests = new ArrayList<Runnable>();
        authorization = (actor, edit) -> requests.add(edit);
        var tool = player.getItemInMainHand();

        usePlacementTool(45);
        player.setItemInMainHand(ItemStack.AIR);
        requests.removeFirst().run();
        assertTrue(new GatheringPlacements(directory).read().isEmpty());
        player.setItemInMainHand(tool);

        usePlacementTool(46);
        instance.setBlock(FLOOR, Block.STONE);
        requests.removeFirst().run();
        assertTrue(new GatheringPlacements(directory).read().isEmpty());
        instance.setBlock(FLOOR, Block.GRASS_BLOCK);

        usePlacementTool(47);
        var otherWorld = MinecraftServer.getInstanceManager().createInstanceContainer();
        try {
            otherWorld.loadChunk(ORIGIN).join();
            player.setInstance(otherWorld, ORIGIN).join();
            requests.removeFirst().run();
            assertTrue(new GatheringPlacements(directory).read().isEmpty());
        } finally {
            player.setInstance(instance, ORIGIN).join();
            MinecraftServer.getInstanceManager().unregisterInstance(otherWorld);
        }

        usePlacementTool(48);
        requests.removeFirst().run();
        assertEquals(Map.of(PLACEMENT, "herbs"), new GatheringPlacements(directory).read());

        player.addPacketToQueue(new ClientPunchPacket());
        player.interpretPacketQueue();
        player.setView(180, 24);
        requests.removeFirst().run();
        assertEquals(Map.of(PLACEMENT, "herbs"), new GatheringPlacements(directory).read());
        player.setView(0, 24);

        player.addPacketToQueue(new ClientPunchPacket());
        player.interpretPacketQueue();
        assertTrue(gatherings.remove(gatherings.placementAt(PLACEMENT)));
        assertTrue(gatherings.place("herbs", PLACEMENT));
        requests.removeFirst().run();
        assertEquals(Map.of(PLACEMENT, "herbs"), new GatheringPlacements(directory).read());
    }

    @Test public void ordinaryPacketMiningOnlyStartsWithPreviewAndUnobstructedView() throws Exception {
        var pet = new dev.astralrecord.dev2.feature.pet.PetHarvestFixture(
                temp.newFolder("pet-mock-api").toPath(), temp.newFolder("pet-rewards").toPath());
        var account = pet.account();
        var tool = UUID.randomUUID();
        var connection = UUID.randomUUID();
        player.teleport(ORIGIN.add(0, 0, 2)).join();
        assertNotNull(gatherings.spawn(player, "flower"));
        player.teleport(ORIGIN).join();
        admin.set(false);

        player.addPacketToQueue(new ClientPunchPacket());
        player.interpretPacketQueue();
        assertFalse(gatherings.previewMining(player));
        assertEquals(1, gatherings.nodeCount());

        var completions = new ArrayList<Gatherings.HarvestCompletion>();
        var payments = new ArrayList<GatheringRewardJournal.Intent>();
        var journal = new GatheringRewardJournal(temp.newFolder("rewards").toPath());
        var flow = new GatheringRewardFlow(new GatheringRewardSettlement(journal, new GatheringRewardSettlement.Backend() {
            @Override public GatheringRewardJournal.Receipt submit(GatheringRewardJournal.Intent intent) {
                payments.add(intent);
                return new GatheringRewardJournal.Receipt(intent.award().operation(), intent.award().account(), true);
            }
            @Override public GatheringRewardJournal.Receipt receipt(UUID owner, UUID operation) {
                return null;
            }
        }), identity -> identity.equals(player.getUuid())
                ? new GatheringRewardFlow.Session(identity, account, connection, 1, 100, 0, 100, false) : null);
        var drops = GatheringRewardPlan.Drops.parse(JsonParser.parseString("""
                {"exp":7,"items":[{"itemId":"item:10a00004","rate":100,"amount":2}]}
                """).getAsJsonObject(), "flower");
        gatherings.enableMiningPreview(actor -> new Gatherings.HeldTool(account, connection, 1, "hoe", tool, "HOE", 3, 2),
                completion -> {
                    completions.add(completion);
                    try {
                        assertEquals(GatheringRewardSettlement.State.CONFIRMED,
                                flow.complete(completion, drops, null).getFirst().state());
                    } catch (IOException failure) {
                        throw new java.io.UncheckedIOException(failure);
                    }
                });
        var wall = new Pos(8, 41, 9);
        instance.setBlock(wall, Block.STONE);
        player.addPacketToQueue(new ClientPunchPacket());
        player.interpretPacketQueue();
        assertFalse(gatherings.previewMining(player));

        instance.setBlock(wall, Block.AIR);
        player.addPacketToQueue(new ClientPunchPacket());
        player.interpretPacketQueue();
        assertTrue(gatherings.previewMining(player));
        assertTrue(packets.stream().filter(net.minestom.server.network.packet.server.play.EntityMetaDataPacket.class::isInstance)
                .map(net.minestom.server.network.packet.server.play.EntityMetaDataPacket.class::cast)
                .anyMatch(packet -> net.minestom.server.entity.Metadata.Component(Gatherings.previewHealthGauge(4, 6))
                        .equals(packet.entries().get(net.minestom.server.entity.MetadataDef.TextDisplay.TEXT.index()))));
        assertTrue(packets.stream().anyMatch(packet -> packet instanceof net.minestom.server.network.packet.server.play.SoundEffectPacket tone
                && tone.volume() == .65f && tone.pitch() == 1.1f));
        for (int tick = 0; tick < 15; tick++) gatherings.tick();
        assertEquals(1, gatherings.nodeCount());
        assertFalse(packets.stream().anyMatch(net.minestom.server.network.packet.server.play.ParticlePacket.class::isInstance));
        gatherings.tick();
        assertFalse(gatherings.previewMining(player));
        assertEquals(0, gatherings.nodeCount());
        assertEquals(1, completions.size());
        assertEquals("flower", completions.getFirst().gatheringId());
        assertEquals("flower", completions.getFirst().guideTargetId());
        assertEquals(1, payments.size());
        assertEquals(7, payments.getFirst().award().experience());
        assertEquals(2, payments.getFirst().award().items().getFirst().amount());
        assertEquals(tool, payments.getFirst().award().tool());
        flow.complete(completions.getFirst(), drops, null);
        assertEquals(1, payments.size());
        var harvest = completions.getFirst();
        var award = payments.getFirst().award();
        assertTrue(journal.confirmed(award.operation()));
        var guide = new dev.astralrecord.dev2.feature.guide.GatheringGuideFixture(account, player.getUuid(), "flower");
        var guideDelivery = new GatheringGuideDelivery(journal);
        assertEquals(1, guideDelivery.deliver(account, () -> true, guide::apply));
        assertEquals(0, guideDelivery.deliver(account, () -> true, guide::apply));
        assertEquals(1, guide.writes());
        assertFalse(pet.settle(award.operation(), harvest.level(), false));
        long expectedPetExp = 20L + 10L * harvest.level();
        pet.expectExperience(expectedPetExp);
        assertTrue(pet.settle(award.operation(), harvest.level(), journal.confirmed(award.operation())));
        assertTrue(pet.settle(award.operation(), harvest.level(), journal.confirmed(award.operation())));
        assertEquals(expectedPetExp, pet.experience());
        assertEquals(1, pet.writes());
        assertEquals(List.of(new Gatherings.CapturedContributor(player.getUuid(), account, connection, 1, tool)),
                completions.getFirst().contributors());
        assertTrue(packets.stream().anyMatch(packet -> packet instanceof net.minestom.server.network.packet.server.play.SoundEffectPacket tone
                && tone.volume() == .8f && tone.pitch() == 1f));
        var breakPacket = packets.stream().filter(net.minestom.server.network.packet.server.play.ParticlePacket.class::isInstance)
                .map(net.minestom.server.network.packet.server.play.ParticlePacket.class::cast).toList();
        assertEquals(1, breakPacket.size());
        var particles = breakPacket.getFirst();
        assertEquals(net.minestom.server.particle.Particle.BLOCK.withBlock(Block.DANDELION), particles.particle());
        assertEquals(18, particles.particleCount());
        assertEquals(.42f, particles.offsetY(), .00001f);
        assertEquals(.04f, particles.maxSpeedY(), .00001f);
    }

    private void usePlacementTool(int sequence) {
        var packet = new ClientPlayerBlockPlacementPacket(PlayerHand.MAIN, FLOOR, BlockFace.TOP,
                0.5f, 1, 0.5f, false, false, sequence);
        MinecraftServer.getPacketListenerManager().processClientPacket(packet, player.getPlayerConnection());
    }

    private List<String> suggestions(String input) {
        var suggestion = TabCompleteListener.getSuggestion(player, input);
        return suggestion == null ? List.of() : suggestion.getEntries().stream().map(SuggestionEntry::getEntry).toList();
    }

    private void command(String input) {
        MinecraftServer.getCommandManager().execute(player, input);
    }

    private static Gatherings.Source definitions() {
        return new Gatherings.Source(
                Map.of("flower", JsonParser.parseString("""
                        {"name":"&e草花","displayBlock":"DANDELION","displayScale":{"x":0.75,"y":0.65,"z":0.75},
                         "maxHealth":6,"level":2,"requiredToolTags":["HOE"],"sounds":{
                          "hit":{"sound":"block.fungus.hit","volume":0.65,"pitch":1.1},
                          "break":{"sound":"block.fungus.break","volume":0.8,"pitch":1}}}
                        """).getAsJsonObject()),
                Map.of("herbs", JsonParser.parseString("""
                        {"itemMaterial":"SPAWNER","radiusMeters":5,"spawnIntervalTicks":1,
                         "spawnGatherings":[{"gatheringId":"gathering:flower","weight":1}],
                         "spawnLimit":{"maxAlivePerSpawner":1,"spawnPerPlayer":1,"maxNearbyGatherings":4},
                         "requiredBaseBlocks":["GRASS_BLOCK"]}
                        """).getAsJsonObject()));
    }
}
