package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;

import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.tag.Tag;
import net.minestom.server.world.DimensionType;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public class ChallengeTemplateTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    /** 指定時は配備済みの Paper 地形を使い、原本全体と2組の変更を照合する。 */
    @Test
    public void originalTemplateSurvivesConcurrentArenas() throws Exception {
        String fixture = System.getProperty("astral.challenge.templateRoot");
        Path root = fixture == null ? temporary.getRoot().toPath() : Path.of(fixture);
        checkSeparateCopies(root, root.resolve("boss_field/umbral_orrery"), fixture == null);
    }

    @Test
    public void originalFlatTemplateSurvivesConcurrentArenas() throws Exception {
        Path root = temporary.getRoot().toPath();
        checkSeparateCopies(root, root.resolve("umbral_orrery"), true);
    }

    private void checkSeparateCopies(Path root, Path source, boolean generateFixture) throws Exception {
        var process = MinecraftServer.updateProcess();
        try {
            var entry = new Pos(10.5, -42, -41.5);
            var floor = entry.sub(0, 1, 0);
            if (generateFixture) createTerrain(source, floor);
            Map<String, String> before = hashes(source);
            var def =
                    new ChallengeCatalog.Definition(
                            ChallengeType.BOSS,
                            "orrery_heart_nyxeron",
                            "天球心臓",
                            new ChallengeCatalog.Entrance("eriva_supercontinent", Pos.ZERO, 3),
                            "umbral_orrery",
                            entry,
                            new Pos(10.5, -42, -64.5),
                            1,
                            6,
                            900,
                            5,
                            5,
                            50,
                            new JsonObject());
            var a = ChallengeArena.open(root, def, UUID.randomUUID());
            try {
                var b = ChallengeArena.open(root, def, UUID.randomUUID());
                try {
                    a.instance().loadChunk(floor).join();
                    b.instance().loadChunk(floor).join();
                    Block original = b.instance().getBlock(floor);
                    assertNotEquals(Block.AIR, original);
                    assertEquals(original, a.instance().getBlock(floor));
                    Block changed =
                            original.equals(Block.GOLD_BLOCK)
                                    ? Block.DIAMOND_BLOCK
                                    : Block.GOLD_BLOCK;
                    a.instance().setBlock(floor, changed);
                    assertEquals(changed, a.instance().getBlock(floor));
                    assertEquals(original, b.instance().getBlock(floor));
                } finally {
                    b.unregister();
                    b.removeCopyAsync().join();
                }
                assertFalse(Files.exists(b.copy()));
            } finally {
                a.unregister();
                a.removeCopyAsync().join();
            }
            assertFalse(Files.exists(a.copy()));
            assertEquals(before, hashes(source));
        } finally {
            process.stop();
        }
    }

    private static void createTerrain(Path source, Pos floor) throws Exception {
        Files.createDirectories(source);
        var manager = MinecraftServer.getInstanceManager();
        var world =
                manager.createInstanceContainer(new AnvilLoader(source, DimensionType.OVERWORLD.key()));
        try {
            world.loadChunk(floor).join();
            world.setBlock(floor, Block.STONE);
            world.saveChunksToStorage().join();
            // 固定版ローダーはタグが空のとき level.dat を作成しない。
            world.setTag(Tag.Boolean("fixture"), true);
            world.saveInstance().join();
        } finally {
            manager.unregisterInstance(world);
        }
    }

    private static Map<String, String> hashes(Path root) throws Exception {
        Map<String, String> result = new TreeMap<>();
        try (var stream = Files.walk(root)) {
            for (var path : stream.filter(Files::isRegularFile).toList()) {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                try (var input = Files.newInputStream(path)) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = input.read(buffer)) >= 0; ) digest.update(buffer, 0, n);
                }
                result.put(
                        root.relativize(path).toString(),
                        HexFormat.of().formatHex(digest.digest()));
            }
        }
        return result;
    }
}
