package dev.astralrecord.dev2.feature.challenge;

import static org.junit.Assert.*;

import com.google.gson.JsonObject;

import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;

import org.junit.Assume;
import org.junit.Test;

import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public class ChallengeTemplateTest {
    /** 配備済みの Paper 地形を読み取り専用で使い、原本全体と2組の変更を照合する。 */
    @Test
    public void originalTemplateSurvivesConcurrentArenas() throws Exception {
        String fixture = System.getProperty("astral.challenge.templateRoot");
        Assume.assumeNotNull(fixture);
        Path root = Path.of(fixture);
        Path source = root.resolve("boss_field/umbral_orrery");
        Map<String, String> before = hashes(source);
        var process = MinecraftServer.updateProcess();
        try {
            var entry = new Pos(10.5, -42, -41.5);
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
                    var floor = entry.sub(0, 1, 0);
                    a.instance().loadChunk(floor).join();
                    b.instance().loadChunk(floor).join();
                    Block original = b.instance().getBlock(floor);
                    assertNotEquals(Block.AIR, original);
                    Block changed =
                            original.equals(Block.GOLD_BLOCK)
                                    ? Block.DIAMOND_BLOCK
                                    : Block.GOLD_BLOCK;
                    a.instance().setBlock(floor, changed);
                    assertEquals(original, b.instance().getBlock(floor));
                } finally {
                    b.release();
                }
                assertFalse(Files.exists(b.copy()));
            } finally {
                a.release();
            }
            assertFalse(Files.exists(a.copy()));
            assertEquals(before, hashes(source));
        } finally {
            process.stop();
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
