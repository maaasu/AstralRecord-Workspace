package dev.astralrecord.dev2.feature.world;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.tag.Tag;
import net.minestom.server.world.DimensionType;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class NpcPlacementLifecycleTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void keepsBlockNpcInteractionThroughReloadAndRollsBackFailedReplacements() throws Exception {
        MinecraftServer.init();
        var manager = MinecraftServer.getInstanceManager();
        Path root = temp.getRoot().toPath();
        var bootstrap = new JsonObject();
        var worlds = new JsonArray();
        for (String id : Worlds.availableWorlds(root)) {
            Path folder = Files.createDirectories(root.resolve(id));
            var original = manager.createInstanceContainer(new AnvilLoader(folder, DimensionType.OVERWORLD.key()));
            try {
                original.setTag(Tag.String("fixture"), id);
                original.loadChunk(0, 0).join();
                original.setBlock(1, 63, 1, Block.STONE);
                original.saveChunksToStorage().join();
                original.saveInstance().join();
            } finally {
                manager.unregisterInstance(original);
            }
            var world = coordinates();
            world.addProperty("id", id);
            world.addProperty("world_name", "plugins/AstralRecord/worlds/base/" + id);
            worlds.add(world);
        }
        bootstrap.add("worlds", worlds);
        var npc = npc("storage-1", "chest");
        npc.addProperty("x", 1.25);
        npc.addProperty("z", 1.75);
        npc.addProperty("yaw", 90);
        npc.addProperty("pitch", -15);
        var placements = new JsonArray();
        placements.add(npc);
        bootstrap.add("npcs", placements);
        var loaded = new Worlds(root, bootstrap);
        var instance = loaded.instance(Worlds.FIRST_WORLD);
        try {
            assertSame(instance, loaded.findInstance("plugins/AstralRecord/worlds/base/starlit_nox"));
            assertSame(instance, loaded.findInstance(".\\plugins\\AstralRecord\\worlds\\base\\starlit_nox"));
            assertEquals(1, loaded.npcPlacementCount());
            assertEquals(4, instance.getEntities().size());
            for (Entity entity : instance.getEntities()) {
                if (entity.getEntityType() == EntityType.TEXT_DISPLAY) assertEquals(null, loaded.npc(entity));
                else assertNotNull(loaded.npc(entity));
            }
            var center = new Pos(1.25, 64, 1.75, 90, 0);
            var hitbox = instance.getEntities().stream()
                    .filter(e -> e.getEntityType() == EntityType.INTERACTION).findFirst().orElseThrow();
            assertEquals("旧Paperと同じ中心・向きに置く", center, hitbox.getPosition());
            assertEquals(1f, ((InteractionMeta) hitbox.getEntityMeta()).getWidth(), .001f);
            var visual = instance.getEntities().stream()
                    .filter(e -> e.getEntityType() == EntityType.ITEM_DISPLAY).findFirst().orElseThrow();
            assertEquals(center, visual.getPosition());
            assertEquals(null, visual.get(DataComponents.CUSTOM_NAME));
            var label = instance.getEntities().stream().filter(e -> e.getEntityType() == EntityType.TEXT_DISPLAY
                    && !(e instanceof NpcBlockModel.WireEntity)).findFirst().orElseThrow();
            assertEquals(center.add(0, 1.1, 0), label.getPosition());
            var labelMeta = (net.minestom.server.entity.metadata.display.TextDisplayMeta) label.getEntityMeta();
            assertEquals(false, labelMeta.isSeeThrough());
            assertEquals(npc.get("name").getAsString(),
                    net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(labelMeta.getText()));
            var display = (ItemDisplayMeta) visual.getEntityMeta();
            assertEquals(new Vec(.75), display.getScale());
            assertEquals(new Vec(0, .375, 0), display.getTranslation());
            assertEquals(java.util.List.of("astralrecord:world/storage"),
                    display.getItemStack().get(DataComponents.CUSTOM_MODEL_DATA).strings());
            assertEquals(1, loaded.removeNpcEntities("storage"));
            assertEquals(1, loaded.npcPlacementCount());
            assertEquals(0, loaded.npcCount());
            assertEquals(0, instance.getEntities().size());
            loaded.prepareNpcs(placements);
            loaded.replaceNpcs(placements);
            assertEquals(4, instance.getEntities().size());

            var broken = new JsonArray();
            broken.add(npc("different-id", "villager"));
            broken.add(npc("different-id", "villager"));
            assertThrows(IllegalArgumentException.class, () -> loaded.replaceNpcs(broken));
            assertEquals(1, loaded.npcCount());
            assertEquals(4, instance.getEntities().size());
            for (Entity entity : instance.getEntities()) {
                if (entity.getEntityType() != EntityType.TEXT_DISPLAY) assertEquals(npc, loaded.npc(entity));
            }
            var furnace = npc("furnace-1", "blast_furnace");
            var revised = new JsonArray();
            revised.add(furnace);
            loaded.replaceNpcs(revised);
            for (Entity entity : instance.getEntities()) {
                boolean isNameplate = entity.getEntityType() == EntityType.TEXT_DISPLAY
                        && !(entity instanceof NpcBlockModel.WireEntity);
                assertEquals(new Pos(1, isNameplate ? 65.1 : 64, 1), entity.getPosition());
            }
            var furnaceMeta = (BlockDisplayMeta) instance.getEntities().stream()
                    .filter(e -> e.getEntityType() == EntityType.BLOCK_DISPLAY)
                    .findFirst().orElseThrow().getEntityMeta();
            assertEquals(new Vec(-.375, 0, -.375), furnaceMeta.getTranslation());
            assertEquals(new Vec(.75), furnaceMeta.getScale());
            assertEquals(5, instance.getEntities().size());
            var furnaceJava = (ItemDisplayMeta) instance.getEntities().stream()
                    .filter(e -> e.getEntityType() == EntityType.ITEM_DISPLAY)
                    .findFirst().orElseThrow().getEntityMeta();
            assertEquals(new Vec(0, .375, 0), furnaceJava.getTranslation());
            assertEquals(java.util.List.of("astralrecord:world/blast_furnace"),
                    furnaceJava.getItemStack().get(DataComponents.CUSTOM_MODEL_DATA).strings());
            for (Entity entity : instance.getEntities()) {
                if (entity instanceof NpcBlockModel.WireEntity marked) {
                    var packet = marked.markerPacket();
                    boolean model = packet.type() == EntityType.TEXT_DISPLAY;
                    assertEquals(model ? 0x415354574d4f444cL : 0x4153545746414c4cL,
                            packet.uuid().getMostSignificantBits());
                    assertEquals(3, packet.uuid().getLeastSignificantBits() >>> 32);
                    assertEquals(entity.getEntityId(), (int) packet.uuid().getLeastSignificantBits());
                }
            }
            verifyFurnaceViews(instance);
            var avatar = npc("avatar-1", "player");
            var skin = new JsonObject();
            skin.addProperty("texture", java.util.Base64.getEncoder().encodeToString(
                    ("{\"textures\":{\"SKIN\":{\"url\":\"https://textures.minecraft.net/texture/"
                            + "ab".repeat(32) + "\"}}}").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            skin.addProperty("signature", "U0lHTkFUVVJF");
            avatar.add("skin", skin);
            revised = new JsonArray();
            revised.add(avatar);
            loaded.replaceNpcs(revised);
            assertEquals(1, loaded.npcCount());
            assertEquals(3, instance.getEntities().size());
            var avatarClick = instance.getEntities().stream()
                    .filter(e -> e.getEntityType() == EntityType.INTERACTION).findFirst().orElseThrow();
            var bounds = (InteractionMeta) avatarClick.getEntityMeta();
            assertEquals(.6f, bounds.getWidth(), .001f);
            assertEquals(1.8f, bounds.getHeight(), .001f);
            assertEquals(new Pos(1, 64, 1), avatarClick.getPosition());
            assertEquals(avatar, loaded.npc(avatarClick));
            var mannequin = instance.getEntities().stream()
                    .filter(e -> e.getEntityType() == EntityType.MANNEQUIN).findFirst().orElseThrow();
            var appearance = (net.minestom.server.entity.metadata.avatar.MannequinMeta) mannequin.getEntityMeta();
            assertEquals(NpcSkin.profile(mannequin.getUuid(), skin).orElseThrow(), appearance.getProfile());
            var outside = skin.deepCopy();
            outside.addProperty("texture", java.util.Base64.getEncoder().encodeToString(
                    "{\"textures\":{\"SKIN\":{\"url\":\"https://example.invalid/texture/abcd\"}}}"
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            assertEquals(java.util.Optional.empty(), NpcSkin.profile(mannequin.getUuid(), outside));
            assertEquals(1, loaded.removeNpcEntities("storage"));
            assertEquals(0, instance.getEntities().size());
        } finally {
            loaded.replaceNpcs(new JsonArray());
            for (String id : loaded.names()) manager.unregisterInstance(loaded.instance(id));
        }
    }

    private static void verifyFurnaceViews(net.minestom.server.instance.Instance instance) {
        var java = viewer(instance, "JavaFixture");
        var bedrock = viewer(instance, ".BedrockFixture");
        try {
            for (var display : instance.getEntities()) {
                var type = display.getEntityType();
                if (type == EntityType.ITEM_DISPLAY) {
                    assertEquals(true, display.getViewers().contains(java));
                    assertEquals(false, display.getViewers().contains(bedrock));
                } else if (display instanceof NpcBlockModel.WireEntity) {
                    assertEquals(false, display.getViewers().contains(java));
                    assertEquals(true, display.getViewers().contains(bedrock));
                } else if (type == EntityType.INTERACTION) {
                    assertEquals(true, display.getViewers().contains(java));
                    assertEquals(true, display.getViewers().contains(bedrock));
                }
            }
        } finally {
            java.remove();
            bedrock.remove();
        }
    }

    private static net.minestom.server.entity.Player viewer(net.minestom.server.instance.Instance instance, String name) {
        var connection = new net.minestom.server.network.player.PlayerConnection() {
            @Override public void sendPacket(net.minestom.server.network.packet.server.SendablePacket packet) {}
            @Override public java.net.SocketAddress getRemoteAddress() { return new java.net.InetSocketAddress("127.0.0.1", 0); }
        };
        connection.setServerState(net.minestom.server.network.ConnectionState.PLAY);
        connection.setClientState(net.minestom.server.network.ConnectionState.PLAY);
        var profile = new net.minestom.server.network.player.GameProfile(java.util.UUID.randomUUID(), name);
        var player = new net.minestom.server.entity.Player(connection, profile);
        player.setInstance(instance, new Pos(3, 64, 3)).join();
        return player;
    }

    private static JsonObject npc(String id, String entityType) {
        var npc = coordinates();
        npc.addProperty("id", id);
        npc.addProperty("template", "storage");
        npc.addProperty("name", "倉庫");
        npc.addProperty("world_id", Worlds.FIRST_WORLD);
        npc.addProperty("entity_type", entityType);
        return npc;
    }

    private static JsonObject coordinates() {
        var row = new JsonObject();
        row.addProperty("x", 1);
        row.addProperty("y", 64);
        row.addProperty("z", 1);
        row.addProperty("yaw", 0);
        row.addProperty("pitch", 0);
        return row;
    }
}
