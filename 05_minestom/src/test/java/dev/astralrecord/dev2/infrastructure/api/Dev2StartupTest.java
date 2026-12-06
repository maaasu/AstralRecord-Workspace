package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.astralrecord.dev2.Main;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.master.RuntimeFilebaseCategory;
import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.instance.block.Block;
import net.minestom.server.world.DimensionType;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class Dev2StartupTest {
    private static final Gson JSON = new Gson();
    private static final String SHA1 = "0000000000000000000000000000000000000000";
    @Rule public final TemporaryFolder temporary = TemporaryFolder.builder().assureDeletion().build();

    @Test(timeout = 90_000)
    public void startsListeningAndStopsThroughTheConsole() throws Exception {
        startAndStop(false);
    }

    @Test(timeout = 90_000)
    public void explicitFishingPreviewStartsOnlyAgainstTheLoopbackFixture() throws Exception {
        startAndStop(true);
    }

    @Test public void fishingPreviewEndpointCheckRequiresBothServicesToBeNumericLoopback() throws Exception {
        var root = temporary.getRoot().toPath();
        writeConfig(root, 12345);
        AstralApi.Transport prohibited = ignored -> { throw new AssertionError("起動条件の確認では通信しない"); };
        assertTrue(new AstralApi(root, prohibited).usesNumericLoopbackEndpoints());

        Path file = root.resolve("config/api.json");
        var config = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        config.addProperty("placement_base", "https://fixture.example.invalid/api");
        Files.writeString(file, config.toString());
        assertFalse(new AstralApi(root, prohibited).usesNumericLoopbackEndpoints());

        config.addProperty("api_base", "http://[::1]:12345/api");
        config.addProperty("placement_base", "http://[::1]:12346/api");
        Files.writeString(file, config.toString());
        assertTrue(new AstralApi(root, prohibited).usesNumericLoopbackEndpoints());
    }

    private void startAndStop(boolean fishingPreview) throws Exception {
        Path root = temporary.getRoot().toPath();
        Path worlds = root.resolve("worlds");
        List<String> worldIds = Worlds.availableWorlds(worlds);
        writeTerrain(worlds, worldIds);

        var api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var runtimeStopped = new AtomicBoolean();
        var fishingReads = new java.util.concurrent.atomic.AtomicInteger();
        try {
            api.createContext("/api/", exchange -> {
                if (exchange.getRequestURI().getPath().startsWith("/api/fishing/")) fishingReads.incrementAndGet();
                reply(exchange, worldIds, runtimeStopped);
            });
            api.start();
            writeConfig(root, api.getAddress().getPort());

            // Main がコードの配置先を実行ルートとして使うため、同じ Main.class を一時ルートに置く。
            Path classes = root.resolve("classes");
            String mainClass = Main.class.getName();
            String mainFile = mainClass.replace('.', '/') + ".class";
            Path mainCopy = classes.resolve(mainFile);
            Files.createDirectories(mainCopy.getParent());
            try (var main = Main.class.getResourceAsStream("/" + mainFile)) {
                Files.copy(main, mainCopy);
            }
            Path java = Path.of(System.getProperty("java.home"), "bin", "java");
            String classpath = classes + File.pathSeparator + System.getProperty("surefire.test.class.path",
                    System.getProperty("java.class.path"));
            Path log = root.resolve("startup.log");
            var launch = new ProcessBuilder(java.toString(), "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                    "-Dastralrecord.fishing.loopbackPreview=" + fishingPreview,
                    "-Dastralrecord.pet.basicCombatPreview=" + fishingPreview, "-cp", classpath, mainClass).directory(root.toFile())
                    .redirectErrorStream(true).redirectOutput(log.toFile());
            launch.environment().put("DEV2_BIND", "127.0.0.1");
            launch.environment().put("DEV2_PORT", "0");
            Process child = launch.start();
            try {
                try (var console = child.outputWriter(StandardCharsets.UTF_8)) {
                    console.write("stop\n");
                }
                boolean stopped = child.waitFor(60, TimeUnit.SECONDS);
                String output = Files.readString(log);
                assertTrue("Dev2 が停止しませんでした。\n" + output, stopped);
                assertEquals(output, 0, child.exitValue());
                assertTrue(output, output.contains("待受を開始しました"));
                assertTrue(output, output.contains("Dev2 起動完了"));
                assertTrue(output, runtimeStopped.get());
                assertEquals(output, fishingPreview ? 3 : 0, fishingReads.get());
                assertEquals(output, fishingPreview, output.contains("釣りの隔離プレビューを開始"));
                assertEquals(output, fishingPreview, output.contains("ペット基本戦闘の隔離プレビューを開始"));
                assertEquals(output, fishingPreview, Files.isDirectory(root.resolve("data/fishing-preview")));
            } finally {
                if (child.isAlive()) {
                    child.destroyForcibly();
                    child.waitFor(5, TimeUnit.SECONDS);
                }
            }
        } finally {
            api.stop(0);
        }
    }

    private static void writeTerrain(Path worlds, List<String> worldIds) throws Exception {
        MinecraftServer.init();
        try {
            var instances = MinecraftServer.getInstanceManager();
            for (String id : worldIds) {
                Path folder = Files.createDirectories(worlds.resolve(id));
                BinaryTagIO.writer().write(CompoundBinaryTag.empty(), folder.resolve("level.dat"),
                        BinaryTagIO.Compression.GZIP);
                var instance = instances.createInstanceContainer(new AnvilLoader(folder, DimensionType.OVERWORLD.key()));
                try {
                    var chunk = instance.loadChunk(0, 0).get(5, TimeUnit.SECONDS);
                    instance.setBlock(0, 64, 0, Block.STONE);
                    instance.saveChunkToStorage(chunk).get(5, TimeUnit.SECONDS);
                } finally {
                    instance.unloadChunk(0, 0);
                    instances.unregisterInstance(instance);
                }
            }
        } finally {
            MinecraftServer.stopCleanly();
        }
    }

    private static void writeConfig(Path root, int apiPort) throws Exception {
        Path config = root.resolve("config");
        Path lang = Files.createDirectories(config.resolve("lang"));
        try (var catalogs = Files.newDirectoryStream(Path.of("config/lang"), "*.json")) {
            for (Path catalog : catalogs) Files.copy(catalog, lang.resolve(catalog.getFileName()));
        }
        String api = "http://127.0.0.1:" + apiPort + "/api";
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"%s","placement_base":"%s","api_key":"fixture"}
                """.formatted(api, api));
        Files.writeString(config.resolve("forwarding.secret"), "fixture");
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/pack.zip","sha1":"%s"}
                """.formatted(SHA1));
        CharacterRuntimeFixtureTest.writeConfig(config);
        // API クライアントはループバック HTTP の場合も公開 CA ファイルを読み込む。
        Path trustStore = Path.of(System.getProperty("java.home"), "lib", "security", "cacerts");
        var certificates = KeyStore.getInstance(trustStore.toFile(), "changeit".toCharArray());
        var certificate = certificates.getCertificate(certificates.aliases().nextElement());
        Files.write(config.resolve("api-ca.der"), certificate.getEncoded());
    }

    private static void reply(HttpExchange exchange, List<String> worldIds, AtomicBoolean runtimeStopped)
            throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath().substring("/api/".length());
            String response = switch (path) {
                case "master-data/health" -> """
                        {"lastSeedRunStatus":"SUCCEEDED","lastSucceededAt":"2026-01-01T00:00:00Z",
                         "lastSeedRunId":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"}
                        """;
                case "Class/details", "Skill/details" -> """
                        {"generation":"fixture","total":0,"items":[]}
                        """;
                case "Item/details" -> """
                        {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,
                         "id":"preview_catch","name":"試験魚素材","category":"material","icon":"COD","maxStack":64}}]}
                        """;
                case "master-data/runtime-filebase" -> """
                        {"schemaVersion":1,"categories":%s,"files":[]}
                        """.formatted(JSON.toJson(Arrays.stream(RuntimeFilebaseCategory.values())
                                .map(RuntimeFilebaseCategory::directory).toList()));
                case "World" -> JSON.toJson(worldIds.stream().map(id -> Map.of("id", id)).toList());
                case "world-placements/dev" -> """
                        {"schemaVersion":1,"revision":"1","placements":[]}
                        """;
                case "Mob", "Loot/pool", "Loot/table", "guide" -> "[]";
                case "fishing/fish" -> """
                        [{"schemaVersion":1,"id":"preview_cod","name":"試験魚","entityType":"COD","maxHealth":20,
                          "swimSpeed":0.13,"fleeSpeed":0.26,"pullPerTick":0.008,"biteChancePercent":45,
                          "landFleeSpeed":0.16,"hopSpeed":0.32,"caughtItemId":"preview_catch","caughtAmount":1}]
                        """;
                case "fishing/rules" -> JSON.toJson(List.of(
                        dev.astralrecord.dev2.feature.fishing.service.FishingFixtures.rules()));
                case "fishing/areas" -> """
                        [{"schemaVersion":1,"id":"preview_river","name":"試験の水辺","worldId":"%s",
                          "rulesId":"fixture_rules","enabled":true,"levelRanges":[
                            {"minLevel":1,"maxLevel":1,"fish":[{"fishId":"preview_cod","chancePercent":100}]}]}]
                        """.formatted(Worlds.FIRST_WORLD);
                case "resource-packs/manifest" -> """
                        {"java":{"sha1":"%s","dodgeChargesHud":"2","actionRingCooldownHud":"2"}}
                        """.formatted(SHA1);
                case "channel-boosts" -> """
                        {"eventCursor":0,"channels":[]}
                        """;
                case CharacterRuntimeFixtureTest.DEFAULT_ROOT, CharacterRuntimeFixtureTest.DEFAULT_ROOT + "/heartbeat" -> {
                    String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    JsonObject body = JsonParser.parseString(request).getAsJsonObject();
                    if (path.endsWith("/heartbeat") && !body.get("ready").getAsBoolean()) runtimeStopped.set(true);
                    body.addProperty("serverId", "Dev2");
                    yield body.toString();
                }
                default -> worldResponse(path, worldIds);
            };
            byte[] payload = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(response.isEmpty() ? 404 : 200, payload.length);
            exchange.getResponseBody().write(payload);
        }
    }

    private static String worldResponse(String path, List<String> worldIds) {
        if (!path.startsWith("World/")) return "";
        String id = path.substring("World/".length());
        if (!worldIds.contains(id)) return "";
        return """
                {"id":"%s","baseWorldPath":"%s","worldType":"%s","maxPlayers":10,
                 "spawnLocation":{"x":0,"y":64,"z":0,"yaw":0,"pitch":0}}
                """.formatted(id, id, id.equals(Worlds.FIRST_WORLD) ? "BASE" : "HUB");
    }
}
