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
import dev.astralrecord.dev2.feature.scripting.ScriptDeploymentSettings;
import dev.astralrecord.dev2.feature.world.Worlds;
import dev.astralrecord.dev2.infrastructure.master.RuntimeFilebaseCategory;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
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
    private static final Pattern BOUND_PORT = Pattern.compile("待受を開始しました[^\\r\\n]* / ポート ([0-9]{1,5})");
    private static final Pattern STARTUP_ERROR = Pattern.compile(
            "(?m)(Exception in thread|\\bERROR\\b|Caused by:|java\\.lang\\.NullPointerException)");
    private static final String DEFENSE_ID = "paladin_defense_conversion";
    private static final String PILOT_ARTIFACT = "astralrecord.test.pilotArtifact";
    private static final String PILOT_SHA256 = "astralrecord.test.pilotSha256";
    private enum ScriptStart { BUNDLED, APPROVED, RECOVERED, MISSING, UNAPPROVED }
    @Rule public final TemporaryFolder temporary = TemporaryFolder.builder().assureDeletion().build();

    @Test(timeout = 90_000)
    public void startsListeningAndStopsThroughTheConsole() throws Exception {
        startAndStop(false, false, false, ScriptStart.BUNDLED);
    }

    @Test(timeout = 90_000)
    public void explicitFishingPreviewStartsOnlyAgainstTheLoopbackFixture() throws Exception {
        startAndStop(true, false);
    }

    @Test(timeout = 90_000)
    public void boundServerWaitsForSaveRegistrationAndRecoversAfterTheApiReturns() throws Exception {
        startAndStop(false, true);
    }

    @Test(timeout = 90_000)
    public void invalidDisplaySettingsStillAllowStartupWithoutImportingFromAnUnverifiedLocation() throws Exception {
        startAndStop(false, false, true);
    }

    @Test(timeout = 90_000)
    public void incompleteExternalDeploymentDoesNotStartListenerOrRegisterSaveSession() throws Exception {
        startAndStop(false, false, false, ScriptStart.MISSING);
    }

    @Test(timeout = 90_000)
    public void unapprovedScriptManifestDoesNotStartListenerOrRegisterSaveSession() throws Exception {
        startAndStop(false, false, false, ScriptStart.UNAPPROVED);
    }

    @Test(timeout = 90_000)
    public void approvedCurrentTakesEffectAfterProcessRestartWithoutChangingJvmArguments() throws Exception {
        startAndStop(false, false, false, ScriptStart.RECOVERED);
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

    private void startAndStop(boolean fishingPreview, boolean registrationUnavailable) throws Exception {
        startAndStop(fishingPreview, registrationUnavailable, false);
    }

    private void startAndStop(boolean fishingPreview, boolean registrationUnavailable, boolean badDisplaySettings)
            throws Exception {
        startAndStop(fishingPreview, registrationUnavailable, badDisplaySettings, ScriptStart.APPROVED);
    }

    private void startAndStop(boolean fishingPreview, boolean registrationUnavailable, boolean badDisplaySettings,
                              ScriptStart scripting) throws Exception {
        Path root = temporary.getRoot().toPath();
        Path worlds = root.resolve("worlds");
        // 本番と同じ通常移動先を含め、欠落を意図したテストと通常起動を混同しない。
        List<String> worldIds = java.util.stream.Stream.concat(Worlds.availableWorlds(worlds).stream(),
                java.util.stream.Stream.of("arneria_island", "eriva_supercontinent")).distinct().toList();
        writeTerrain(worlds, worldIds);

        var api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var runtimeStopped = new AtomicBoolean();
        var rejectRegistration = new AtomicBoolean(registrationUnavailable);
        var fishingReads = new java.util.concurrent.atomic.AtomicInteger();
        var boostReads = new java.util.concurrent.atomic.AtomicInteger();
        var runtimeRegistrations = new AtomicInteger();
        try {
            api.createContext("/api/", exchange -> {
                if (exchange.getRequestURI().getPath().startsWith("/api/fishing/")) fishingReads.incrementAndGet();
                if (exchange.getRequestURI().getPath().equals("/api/channel-boosts/events")) boostReads.incrementAndGet();
                boolean registering = exchange.getRequestURI().getPath().equals("/api/" + CharacterRuntimeFixtureTest.DEFAULT_ROOT);
                if (registering) runtimeRegistrations.incrementAndGet();
                if (rejectRegistration.get() && registering) {
                    try (exchange) { exchange.sendResponseHeaders(503, -1); }
                    return;
                }
                reply(exchange, worldIds, runtimeStopped);
            });
            api.start();
            writeConfig(root, api.getAddress().getPort());
            if (badDisplaySettings) {
                Files.writeString(root.resolve("config/server-displays.yml"), "legacyDirectory: [");
                Path legacy = Files.createDirectories(root.resolve("plugins/AstralRecord"));
                Files.writeString(legacy.resolve("text_displays.yml"), "textDisplays: []");
                Path data = Files.createDirectories(root.resolve("data"));
                Files.writeString(data.resolve("server_records.yml"), "placements: []");
            }

            var java = Path.of(System.getProperty("java.home"), "bin", "java");
            var command = new java.util.ArrayList<>(List.of(java.toString(), "-Dstdout.encoding=UTF-8",
                    "-Dstderr.encoding=UTF-8",
                    "-Dpolyglot.engine.userResourceCache=" + Files.createDirectory(root.resolve("graal-resource-cache")),
                    "-Dastralrecord.fishing.loopbackPreview=" + fishingPreview,
                    "-Dastralrecord.pet.basicCombatPreview=" + fishingPreview));
            if (scripting == ScriptStart.MISSING) {
                command.add("-D" + ScriptDeploymentSettings.ROOT + "=" + root.resolve("incomplete-scripts"));
            } else if (scripting != ScriptStart.BUNDLED) {
                Path artifacts = Files.createDirectory(root.resolve("trusted-scripts"));
                String reviewedDigest = copyPilot(artifacts);
                if (scripting == ScriptStart.RECOVERED) {
                    // Simulate the separate approval persisted before replacing the live artifact.
                    Files.writeString(artifacts.resolve("approved-current.sha256"), reviewedDigest + "\n");
                }
                command.add("-D" + ScriptDeploymentSettings.ROOT + "=" + artifacts);
                command.add("-D" + ScriptDeploymentSettings.CURRENT + "="
                        + (scripting == ScriptStart.APPROVED ? reviewedDigest : "0".repeat(64)));
            }
            String packagedServer = System.getProperty("astralrecord.test.packagedServer");
            if (packagedServer != null) {
                // 配布時と同じく、起動専用コピーにホットスワップエージェントを付ける。
                Path jar = root.resolve("server-running-fixture.jar");
                Files.copy(Path.of(packagedServer).toAbsolutePath(), root.resolve("server.jar"));
                Files.copy(root.resolve("server.jar"), jar);
                command.addAll(List.of("-Dfile.encoding=UTF-8", "-Xms256m", "-Xmx2g",
                        "-javaagent:" + jar, "-jar", jar.toString()));
            } else {
                // Main がコードの配置先を実行ルートとして使うため、一時ルートに置く。
                Path classes = root.resolve("classes");
                String mainClass = Main.class.getName();
                String mainFile = mainClass.replace('.', '/') + ".class";
                Path mainCopy = classes.resolve(mainFile);
                Files.createDirectories(mainCopy.getParent());
                try (var main = Main.class.getResourceAsStream("/" + mainFile)) {
                    Files.copy(main, mainCopy);
                }
                String classpath = classes + File.pathSeparator + System.getProperty("surefire.test.class.path",
                        System.getProperty("java.class.path"));
                command.addAll(List.of("-cp", classpath, mainClass));
            }
            Path log = root.resolve("startup.log");
            Path stderr = root.resolve("startup.err.log");
            var launch = new ProcessBuilder(command).directory(root.toFile())
                    .redirectOutput(log.toFile()).redirectError(stderr.toFile());
            launch.environment().put("DEV2_BIND", "127.0.0.1");
            launch.environment().put("DEV2_PORT", "0");
            Process child = launch.start();
            try {
                if (scripting == ScriptStart.MISSING || scripting == ScriptStart.UNAPPROVED) {
                    assertTrue("Dev2 が起動を拒否して終了しませんでした", child.waitFor(45, TimeUnit.SECONDS));
                    var output = Files.readString(log);
                    var errors = Files.readString(stderr);
                    var diagnostics = output + "\n標準エラー:\n" + errors;
                    assertTrue(diagnostics, child.exitValue() != 0);
                    String expected = scripting == ScriptStart.MISSING
                            ? "Isolated scripting requires a root and approved SHA-256 manifest hashes"
                            : "Script manifest does not match its approved deployment fingerprint";
                    assertTrue(diagnostics, diagnostics.contains(expected));
                    assertFalse(diagnostics, BOUND_PORT.matcher(output).find());
                    assertFalse(diagnostics, output.contains("AstralRecord Dev2 server started successfully."));
                    assertEquals(diagnostics, 0, runtimeRegistrations.get());
                    assertFalse(diagnostics, Files.exists(root.resolve(".minestom-save-session.json")));
                    return;
                }
                try (var console = child.outputWriter(StandardCharsets.UTF_8)) {
                    int port = awaitListening(child, log, stderr, registrationUnavailable);
                    var status = status(port);
                    assertEquals(777, status.getAsJsonObject("version").get("protocol").getAsInt());
                    String description = status.get("description").toString();
                    assertTrue(description, description.contains("AstralRecord Dev2"));
                    assertEquals(description, registrationUnavailable, description.contains("参加受付準備中"));
                    assertEquals(0, status.getAsJsonObject("players").get("online").getAsInt());
                    var sessionFile = root.resolve(".minestom-save-session.json");
                    if (registrationUnavailable) {
                        var pending = JsonParser.parseString(Files.readString(sessionFile)).getAsJsonObject();
                        assertEquals("PENDING", pending.get("state").getAsString());
                        assertEquals(child.pid(), pending.get("pid").getAsLong());
                        rejectRegistration.set(false);
                    }
                    awaitLiveSaveSession(child, sessionFile, registrationUnavailable ? 25 : 8);
                    if (registrationUnavailable) {
                        String recovered = status(port).get("description").toString();
                        assertTrue(recovered, recovered.contains("AstralRecord Dev2 | Minestom 26.3"));
                        assertFalse(recovered, recovered.contains("参加受付準備中"));
                    }
                    console.write("stop\n");
                }
                boolean stopped = child.waitFor(20, TimeUnit.SECONDS);
                String output = Files.readString(log);
                String errors = Files.readString(stderr);
                String diagnostics = output + "\n標準エラー:\n" + errors;
                if (Boolean.getBoolean("astralrecord.test.echoStartupDiagnostics") && !errors.isBlank())
                    System.out.println("起動検証の標準エラー詳細:\n" + errors);
                assertTrue("Dev2 が停止しませんでした。\n" + diagnostics, stopped);
                assertEquals(diagnostics, 0, child.exitValue());
                assertFalse(diagnostics, STARTUP_ERROR.matcher(errors).find());
                var withoutNotices = withoutExpectedGraalNotices(errors).strip();
                if (!registrationUnavailable && !badDisplaySettings) assertEquals(diagnostics, "", withoutNotices);
                if (!withoutNotices.equals(errors)) {
                    System.out.println("Graal の実行環境に関する既知の通知を確認（エラー検査とは別）。");
                }
                if (badDisplaySettings) {
                    assertTrue(diagnostics, errors.contains("server-displays.yml の内容を読み込めません"));
                    assertTrue(diagnostics, output.contains("サーバーレコードの表示の配置を0件読み込みました。取込元: Dev2"));
                    assertFalse(Files.exists(root.resolve("data/text_displays.yml")));
                    assertEquals("placements: []", Files.readString(root.resolve("data/server_records.yml")));
                    assertEquals("legacyDirectory: [", Files.readString(root.resolve("config/server-displays.yml")));
                }
                assertTrue(diagnostics, output.contains("Running in Velocity mode with modern IP forwarding."));
                assertTrue(diagnostics, output.contains("AstralRecord Dev2 server started successfully."));
                assertFalse(diagnostics, errors.contains("ワールド選択に arneria_island を表示できません"));
                assertFalse(diagnostics, errors.contains("ワールド選択に eriva_supercontinent を表示できません"));
                assertTrue(diagnostics, output.contains("ワールドの読み込みが完了しました　" + worldIds.size() + " ワールド"));
                System.out.println((registrationUnavailable ? "登録不可時の準備中表示・再登録・停止"
                        : "Dev2 の待受・ステータス応答・保存セッション・停止") + "を確認。標準エラー: "
                        + errors.lines().count() + " 行。");
                assertTrue(output, output.contains("待受を開始しました"));
                assertEquals(diagnostics, !registrationUnavailable, output.contains("Dev2 起動完了"));
                if (registrationUnavailable) {
                    assertTrue(diagnostics, output.contains("Dev2 の参加受付は準備中です。保存セッションは未確立です"));
                    assertTrue(diagnostics, errors.contains("共有APIにDev2の保存セッションを登録できませんでした"));
                    assertTrue(diagnostics, output.contains("再試行でDev2の保存セッションを登録しました"));
                    assertFalse(diagnostics, errors.contains("再試行でDev2の保存セッションを登録しました"));
                    assertTrue("再登録待ちの間にイベントAPIも確認する", boostReads.get() > 0);
                    assertFalse(diagnostics, errors.contains("チャンネルブーストの更新結果を取得できませんでした"));
                }
                assertTrue(output, runtimeStopped.get());
                assertEquals(output, fishingPreview ? 3 : 0, fishingReads.get());
                assertEquals(diagnostics, fishingPreview, diagnostics.contains("釣りの隔離プレビューを開始"));
                assertEquals(diagnostics, fishingPreview, diagnostics.contains("ペット基本戦闘の隔離プレビューを開始"));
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

    private static String copyPilot(Path artifacts) throws Exception {
        String path = System.getProperty(PILOT_ARTIFACT);
        String approved = System.getProperty(PILOT_SHA256);
        Path current = Files.createDirectory(artifacts.resolve("current"));
        Path bundles = Files.createDirectory(current.resolve("bundles"));
        if (path != null || approved != null) {
            if (path == null || approved == null || !approved.matches("[a-f0-9]{64}"))
                throw new IllegalArgumentException("実ビルド成果物には承認済み SHA-256 を別に指定");
            Path source = Path.of(path).toAbsolutePath().resolve("current");
            Files.copy(source.resolve("current.json"), current.resolve("current.json"));
            try (var files = Files.newDirectoryStream(source.resolve("bundles"), "*.js")) {
                for (Path file : files) Files.copy(file, bundles.resolve(file.getFileName()));
            }
            return approved; // 呼び出し側が別に渡す承認値。
        }
        // Test the same bytes as the default release instead of inventing a separate startup script.
        String resources = "/dev/astralrecord/dev2/feature/scripting/seed/";
        String seed = "33a3e103a987709541e5f69b21ee8f6e2c614142b7af0831863ed8bfdc101871";
        String masterySourceHash;
        try (var manifest = Dev2StartupTest.class.getResourceAsStream(resources + "current.json")) {
            byte[] bytes = java.util.Objects.requireNonNull(manifest).readAllBytes();
            assertEquals(seed, sha256(bytes));
            var entries = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("entries");
            assertEquals(77, entries.size());
            var mastery = entries.asList().stream().map(row -> row.getAsJsonObject())
                    .filter(row -> "skill".equals(row.get("kind").getAsString())
                            && "sharpshooter_inheritance_mastery".equals(row.get("id").getAsString()))
                    .toList();
            assertEquals(1, mastery.size());
            masterySourceHash = mastery.getFirst().get("sha256").getAsString();
            assertTrue(masterySourceHash.matches("[a-f0-9]{64}"));
            Files.write(current.resolve("current.json"), bytes);
        }
        for (String hash : List.of(
                "7930c4e5c08915eac0f1ad5316ab742c7f5bb238c4923193eb56f0a0add5a1d8",
                "13819beb6506a0faba1b7a4993f42a9ffd988843ba20957bd8d6ea9f35e4a0c7",
                "eb8cad181d6e73fe763a06007fb8765453384d404920c50d7a55c8f400322c10",
                "13196c1594636946c42f18b3b8c59b701837bda53591c7b40329648eff008a2b",
                "47cb7c62eb52ccd4ab8d84d4a66c9f8b375a08eda3638e81e612bcdcce368543",
                "33e47b990bb1fb2f4cc3c32b32f51dd4a5f3ebb16c0ca09de43b5a645f7e5ebe",
                "1375c8154254279377e3a5303747afaf9f603af9d295139df41aaf3f4181ef82",
                "0ba0196f1a0ea9a19840a20ba990990058a7ca9573749a290793c3144942e738",
                "950b408d5a22b621631b856f29a1310d82e9cf2756a3cbd605c11f1dcd886fa8",
                "27ce76b55ebfa603579d51a002f25dd95dbad12037a5f6e850c2bf82aaafdb94",
                "d6fdcf24f93140b75c2545d3b9cf3539d5446ae801ede3fa005adb60d4c317c3",
                "42900f2d2200c00a007e755776808673961eff6437d0e2f6cdc69c618e044a06",
                "52f7db823ea3010c575684ff38b577c4fb955425fc16b7dae667645c03d45138",
                "60ac9e24fcf76d3f0b273d18135f972c9d5b80d21d79e91a65eb000e7dfc639e",
                "4bdf91c5474a5f767f573be1e8c613a95b86e38c8e22fd66bd8723aab1da53b0",
                "89d335b53e96e0af77a1091e1ce707b953819d966f596c3e840867985aef68bb",
                "46a819544668d60752926cbfdeb286236b8d9ff0edd452ca8a8c3b50916ad25b",
                "5fc8faf0ef21ca7c7d89ea10ed3d1d3d7f6077404f770ed5d38c7edfb5eec831",
                "85f67b33ef986f60dd3d9ddd0f6c40c181d424cd47872fcd25d99f9bfc4318da",
                "e19bbb3bddb554fd1dc11429c90b7e119400911473cf24c12ed392d29e6daa28",
                "65427a0690cb6fa71488b7e57d399ba5bae402026950fce7afc49dc7db28ddf9",
                "9467fc4de22e7f6d6de892a6beadd02723333becaced9e1af494d336716dff04",
                "60d5a2895d1a718fd5843ac479d2fdd2952feebee7c1a8dee02a2c071bd59366",
                "f557aed688c0fe5dd6fd5be86bd3a1fa71d4f9fb4bfff1d40b963c60674587dc",
                "f23a364a3aaeb992947a0482e1073befce34d36a875187d4576fd3a58b6eea19",
                "d74b7c9a9290ed3a29aeca2e58931c75c620fde732da8dca4a6d66025157eaa5",
                "7e0cf2e0515498972e6cdbd2eaa17f6b6f075fb96288fae69943042fa1a542ac",
                "8eb8a45138302b9ca5fcf52e766a9ca8aeb7406e9ecf3fb8fc1c464196346cdc",
                "5c5050459bdb247651bc0b1c9eac60405d64ef57fb1a86565fddda82ce8694ea",
                "11f264acdaf319b550c8f9f8815efccbbbd0591790a8a14ab282c38d7f40e49c",
                "793437edafc24085935087782b1b16dee70e853202b26b939e68e4f279f0f55e",
                "5c4e56550fc2a1f56c6824a9b27767ad86bfc50d015fa7f6006098f384814b50",
                "6f497a2ceeb6cc3e352ecb2e73dc60d20bc8f39692bc02c95d87f5a694864443",
                "22c00f2ac47ab03338c928849e42432f7de81f178815387167a232b6c9e82d67",
                "cfd14ce7f240b064ecfdc53bce0eab83bb1ad64b64528e895c5cca0c4f4e0fe9",
                "0211eff313b0d8def771e331d54839c475b1521407247adee0db602d7771ecba",
                "7d3678a31194fd54892dd4d0fca83b0e6e4d69c4104ef4523fa703af1d296d11",
                "1e4f14f00577c5e805ac3b18ad82c89e2d1602553eab11850c793d4cb215b3f0",
                "c594417ec86f3bea495941c489a62cd7e51c86615a43217a39fc5908857df05e",
                "f59634c2dd5b93f7dd4f15d503d1e1d4339f9d7cba4e2c118052bf0fce55e407",
                "7ccf5d1e9c097c7bd7421fb842521fcafb100ed7c3187ba7326e67a025aaec65",
                "58d342bbe4abf39927ca9ab28012871c45287ba3b9119fa299d401a101d246ab",
                "c1b074786835146fcbb235ce0204ec69b9d633052f540d8d7cdf0c9ac88f7740",
                "e7c1c57e68d1b4b2f9e2d4af4d862528e0c6026925f57b465ac79e4c1e416ce3",
                "e1263ab193e269affe8c434eff65c26a81a4c89d1337915bb6f4b5581ab09ddf",
                "8c765c7de7c77af55ff905ad04adb3c2261134990941e7cdb999a66b84858fd3",
                "1a756d09438fcbd9e2fcf94b98cb70b05f7950c6c3473db5d483ee657da78abf",
                "372fea7358107a5cec6b76a1d01dc623ca550e999d639906cb21d4b0b438df82",
                "1bda93083acdd91557d3b6b12ea322ccd1bbcd3801511562022b144d3b15d1f3",
                "d76e27e529a174139250f541c3cc5ca4d9853651d208734e178acda75446f468",
                "88b21a186eadb58d99091f8e9067c0428cfea707d955049721605daee1cc8116",
                "bcf81f673e9614494a6114ad7cc12c36dd6c182b5b057fd42b008b6ca5290b4f",
                "4176fecbf7d41dcf86fc83d8ed4f0f46f35623257bb367ab04bbf1bccaf89641",
                "509966998ab25450941f27483e1ff768020f80f58caf3be1c8f01d04e32a20b0",
                "1c38383aa9fd5634c302f32d5e5bc4a0a8ced35389db705d5211e8bd02a27dd3",
                "a1308d14f3a04d07de3d4e39e8b369772ec54105e459d5906410371f77165b4f", "6ae81c28767112e4309e79eabb09652bab9c5b13d0dd0db9379df8ef2e8fe0d0",
                "0e0f716eca867a9898e470c85beb49e98c9c53921655382d0029ce0bc50f90f7",
                "d98ca619cf496820e441e5aa3b22809051279e1dcc66f4afb1710f11e746e5cd",
                "37838aadf27c9920f4b69dd99ade206962a4c6ef866bfac612a98c873521d0bb",
                "fb97a1721f5991b227c0c8753bcbdb46b0b0ede6e388d9a395a361b52f55d765",
                "a702a2b952fb3f021c2ec61b767dd62529ed3f29c4ac545bd25b9e8f5ca087fb",
                "eb989e5b57d740d13ff4cd8c1942da169750d1758ec0958ae29e6717b19a65ac",
                "ceaa92c97c7c612049f8d170cf3f57b471efbc731eba52d153516906ba7932f2",
                "7320eef19756bcd3c490205f2c778d86936c76f837dedec0675dcda732ad1a1c",
                "17569e3f78c8b6af608db7c1201013a66690f8750e2afe04f9d38c552d3d8614",
                "6c874f47d5587fc7dd1967de5d8d6ff41bb11ac169791e38b9c5e427ff15f136",
                "95e986d47fc51c0f4a2928100fb5d0f5ea2a5b07a2aaadf33e9c0b22b075f152",
                "ab47bdabd94d02e3d559f362967d54ab07a4fb8a1227cf744b5615ccff23fe32",
                "34a5cfbda6f08f2c1d381c446a2a37f725786c0af4d3f9512233d7b555fc7389",
                "d4a5bf6fa28690cedb72214586c3e9bc3090ad67858d038536cd8ccdad2407cd",
                "c0c6f3ac359f26348597480dcb86ad13344828a3e6928f73febad19e38d6333a",
                "994e4ac5008cbcf65552810fde2e54558a8be984a6b0609c3c298983368ebe8c",
                "550b1e62cc1bfe7ec24423acb1b750258666b7c478c485c75013a66fb45d40a0",
                "d0a6724b6e5041c1cdf20c658a1a4c6e844679ca7a044d4609b45f09e582becb",
                "bf20edfbd4a6876f6f6c087e06f95aa5d3707fd2f72ce944f6723ed7a060b03f",
                masterySourceHash)) {
            try (var asset = Dev2StartupTest.class.getResourceAsStream(resources + "bundles/" + hash + ".js")) {
                byte[] bytes = java.util.Objects.requireNonNull(asset).readAllBytes();
                assertEquals(hash, sha256(bytes));
                Files.write(bundles.resolve(hash + ".js"), bytes);
            }
        }
        return seed;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static String withoutExpectedGraalNotices(String errors) {
        // Match whole known notice blocks only. Never hide arbitrary warnings or exceptions.
        var text = errors.replaceAll("(?m)^\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3} JST\\] ", "")
                .replace("\r\n", "\n");
        text = text.replace("""
                [To redirect Truffle log output to a file use one of the following options:
                * '--log.file=<path>' if the option is passed using a guest language launcher.
                * '-Dpolyglot.log.file=<path>' if the option is passed using the host Java launcher.
                * Configure logging using the polyglot embedding API.]
                [engine] WARNING: The polyglot engine uses a fallback runtime that does not support runtime compilation to native code.
                Execution without runtime compilation will negatively impact the guest application performance.
                The following cause was found: JVMCI is not enabled for this JVM. Enable JVMCI using -XX:+EnableJVMCI.
                For more information see: https://www.graalvm.org/latest/reference-manual/embed-languages/#runtime-optimization-support.
                To disable this warning use the '--engine.WarnInterpreterOnly=false' option or the '-Dpolyglot.engine.WarnInterpreterOnly=false' system property.
                """, "");
        text = text.replaceAll("(?m)^WARNING: A restricted method in java\\.lang\\.System has been called\\n"
                + "WARNING: java\\.lang\\.System::load has been called by com\\.oracle\\.truffle\\.polyglot\\.JDKSupport"
                + " in an unnamed module \\(file:[^\\r\\n]+\\.jar\\)\\n"
                + "WARNING: Use --enable-native-access=ALL-UNNAMED to avoid a warning for callers in this module\\n"
                + "WARNING: Restricted methods will be blocked in a future release unless native access is enabled\\n", "");
        return text.replaceAll("(?m)^WARNING: A terminally deprecated method in sun\\.misc\\.Unsafe has been called\\n"
                + "WARNING: sun\\.misc\\.Unsafe::objectFieldOffset has been called by "
                + "com\\.oracle\\.truffle\\.api\\.strings\\.TStringUnsafe \\(file:[^\\r\\n]+\\.jar\\)\\n"
                + "WARNING: Please consider reporting this to the maintainers of class "
                + "com\\.oracle\\.truffle\\.api\\.strings\\.TStringUnsafe\\n"
                + "WARNING: sun\\.misc\\.Unsafe::objectFieldOffset will be removed in a future release\\n", "");
    }

    private static int awaitListening(Process child, Path output, Path error, boolean registrationUnavailable) throws Exception {
        String milestone = registrationUnavailable ? "Dev2 の参加受付は準備中です" : "Dev2 起動完了";
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        while (child.isAlive() && System.nanoTime() < until) {
            String contents = new String(Files.readAllBytes(output), StandardCharsets.UTF_8);
            var matcher = BOUND_PORT.matcher(contents);
            if (contents.contains(milestone) && matcher.find()) {
                int port = Integer.parseInt(matcher.group(1));
                if (port > 0) return port;
                throw new AssertionError("実際の待受ポートを記録していません。\n" + contents);
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Dev2 の起動を確認できません。\n" + Files.readString(output) + "\n" + Files.readString(error));
    }

    private static void awaitLiveSaveSession(Process child, Path marker, int timeoutSeconds) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (child.isAlive() && System.nanoTime() < until) {
            if (Files.isRegularFile(marker)) {
                var state = JsonParser.parseString(Files.readString(marker)).getAsJsonObject();
                if ("LIVE".equals(state.get("state").getAsString())) {
                    assertEquals(child.pid(), state.get("pid").getAsLong());
                    assertTrue("保存セッションが期限切れ", Instant.parse(state.get("expiresAtUtc").getAsString())
                            .isAfter(Instant.now()));
                    return;
                }
            }
            Thread.sleep(40);
        }
        throw new AssertionError("起動プロセスの保存セッションがLIVEになりませんでした。");
    }

    /** 通常のJava Editionステータス照会。外部ネットワークやログインは使わない。 */
    private static JsonObject status(int port) throws IOException {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            socket.setSoTimeout(3000);
            var out = new DataOutputStream(socket.getOutputStream());
            var handshake = new ByteArrayOutputStream();
            var contents = new DataOutputStream(handshake);
            writeVarInt(contents, 0);
            writeVarInt(contents, 777);
            byte[] host = "127.0.0.1".getBytes(StandardCharsets.UTF_8);
            writeVarInt(contents, host.length);
            contents.write(host);
            contents.writeShort(port);
            writeVarInt(contents, 1);
            writeVarInt(out, handshake.size());
            handshake.writeTo(out);
            writeVarInt(out, 1);
            writeVarInt(out, 0);
            out.flush();

            var in = new DataInputStream(socket.getInputStream());
            int length = readVarInt(in);
            if (length < 3 || length > 1_048_576) throw new IOException("不正なステータス応答長");
            if (readVarInt(in) != 0) throw new IOException("ステータス応答の種別が不正です");
            int jsonLength = readVarInt(in);
            if (jsonLength < 1 || jsonLength >= length) throw new IOException("不正なJSON応答長");
            byte[] json = in.readNBytes(jsonLength);
            if (json.length != jsonLength) throw new EOFException("ステータス応答が途中で終了しました");
            return JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static void writeVarInt(DataOutputStream out, int value) throws IOException {
        while ((value & ~0x7f) != 0) {
            out.writeByte((value & 0x7f) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    private static int readVarInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int next = in.readUnsignedByte();
            value |= (next & 0x7f) << shift;
            if ((next & 0x80) == 0) return value;
        }
        throw new IOException("長すぎるステータス値");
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
                case "Class/details" -> """
                        {"generation":"fixture","total":1,"items":[{"master":{"schemaVersion":1,"id":"paladin",
                         "usableSkills":["paladin_defense_conversion"]}}]}
                        """;
                case "Skill/details" -> """
                        {"generation":"fixture","total":77,"items":[
                        {"master":{"schemaVersion":1,"id":"sharpshooter_inheritance_mastery","implementationId":"sharpshooter_inheritance_mastery","requiredLevel":1,"maxLevel":1,"passive":{"bindRequired":true},"sigilSlotsByLevel":[],"kind":"PASSIVE","params":{"normalAttackDamageMultiplier":0.5,"inheritedSkillDamageMultiplier":0.5,"inheritanceBuffs":[
                          {"buffId":"buff:hunter_arrow_rain_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:hunter_arrow_rain"},
                          {"buffId":"buff:adventurer_blast_arrow_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:adventurer_blast_arrow"},
                          {"buffId":"buff:adventurer_quick_shot_inheritance_critical","durationConsumptionTicks":600,"sourceSkillId":"skill:adventurer_quick_shot","consumeSourceSkillResources":false},
                          {"buffId":"buff:hunter_crash_arrow_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:hunter_crash_arrow"},
                          {"buffId":"buff:sharpshooter_fire_arrow_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_fire_arrow","consumeSourceSkillResources":false},
                          {"buffId":"buff:sharpshooter_ice_arrow_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_ice_arrow","consumeSourceSkillResources":false},
                          {"buffId":"buff:sharpshooter_spreading_ambition_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_spreading_ambition","consumeSourceSkillResources":false},
                          {"buffId":"buff:sharpshooter_phantom_shot_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_phantom_shot","consumeSourceSkillResources":false,"normalAttackExtraCount":2,"normalAttackExtraIntervalTicks":5},
                          {"buffId":"buff:sharpshooter_piercing_line_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_piercing_line","consumeSourceSkillResources":true},
                          {"buffId":"buff:sharpshooter_thermal_break_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_thermal_break","consumeSourceSkillResources":true},
                          {"buffId":"buff:sharpshooter_ricochet_arrow_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_ricochet_arrow","consumeSourceSkillResources":true},
                          {"buffId":"buff:sharpshooter_glacial_trap_inheritance","durationConsumptionTicks":600,"sourceSkillId":"skill:sharpshooter_glacial_trap","consumeSourceSkillResources":true}
                        ]}}},
                        {"master":{"schemaVersion":1,"id":"sharpshooter_fire_arrow","implementationId":"sharpshooter_fire_arrow","params":{"range":16,"damageRatio":1.15,"projectileSpeed":1.6,"projectileHitRadius":0.6,"conditionChance":24.5,"inheritedConditionChance":25,"conditionDurationTicks":100,"inheritanceDurationTicks":2980}}},
                        {"master":{"schemaVersion":1,"id":"sharpshooter_glacial_trap","implementationId":"sharpshooter_glacial_trap","maxLevel":5,"resourceType":"MANA","resourceCost":32,"cooldownTicks":240,"params":{"range":16,"radius":3,"maxTargets":5,"damageRatio":0.9,"conditionChance":35,"conditionTicks":40,"inheritanceDurationTicks":2980}}},
                        {"master":{"schemaVersion":1,"id":"sharpshooter_ice_arrow","implementationId":"sharpshooter_ice_arrow","params":{"range":16,"damageRatio":1.15,"projectileSpeed":1.6,"projectileHitRadius":0.6,"conditionChance":50,"inheritedConditionChance":50,"conditionDurationTicks":40,"inheritanceDurationTicks":2980}}},
                        {"master":{"schemaVersion":1,"id":"sharpshooter_phantom_shot","implementationId":"sharpshooter_phantom_shot","maxLevel":10,"resourceType":"ENERGY","resourceCost":20,"cooldownTicks":60,"params":{"range":16,"damageRatio":1.7,"projectileSpeed":1.8,"projectileHitRadius":1.1,"shotCount":3,"shotIntervalTicks":5,"successiveHitWindowTicks":40,"resourceRecoveryRatio":0.0,"inheritanceDurationTicks":2980}}},
                        {"master":{"schemaVersion":1,"id":"phantom_archer_shadow_stitch","implementationId":"phantom_archer_shadow_stitch","maxLevel":10,"resourceType":"ENERGY","params":{"range":20,"damageRatio":2.6,"projectileSpeed":2.2,"projectileHitRadius":0.4,"conditionChance":70,"conditionTicks":100}}},
                        {"master":{"schemaVersion":1,"id":"phantom_archer_soul_pierce","implementationId":"phantom_archer_soul_pierce","maxLevel":10,"resourceType":"ENERGY","params":{"range":24,"damageRatio":2.8,"projectileSpeed":2.6,"projectileHitRadius":0.45,"maxHits":4,"markDamageRatio":0.65,"conditionBonusRatio":0.4}}},
                        {"master":{"schemaVersion":1,"id":"sharpshooter_spreading_ambition","implementationId":"sharpshooter_spreading_ambition","maxLevel":5,"resourceType":"MANA","resourceCost":20,"cooldownTicks":120,"params":{"range":24,"projectileSpeed":1.6,"projectileHitRadius":0.6,"pelletCount":1,"spreadAngle":20,"damageRatio":2,"explosionDamageRatio":1,"explosionRadius":3,"maxExplosionTargets":6,"inheritanceDurationTicks":2980},"levels":[{"level":3,"paramDeltas":{"pelletCount":2}},{"level":5,"paramDeltas":{"pelletCount":2}}]}},
                        {"master":{"schemaVersion":1,"id":"sharpshooter_thermal_break","implementationId":"sharpshooter_thermal_break","maxLevel":5,"resourceType":"MANA","resourceCost":26,"cooldownTicks":160,"params":{"range":18,"projectileSpeed":1.8,"projectileHitRadius":0.6,"damageRatio":1.2,"statusBonusRatio":0.9,"inheritanceDurationTicks":2980}}},
                        {"master":{"schemaVersion":1,"id":"adventurer_astral_edge","implementationId":"adventurer_astral_edge"}},
                        {"master":{"schemaVersion":1,"id":"adventurer_blast_arrow","implementationId":"adventurer_blast_arrow"}},
                        {"master":{"schemaVersion":1,"id":"hunter_arrow_rain","implementationId":"hunter_arrow_rain"}},
                        {"master":{"schemaVersion":1,"id":"paladin_holy_smite","implementationId":"paladin_holy_smite"}},
                        {"master":{"schemaVersion":1,"id":"archer_heal_arrow_alpha","implementationId":"archer_heal_arrow_alpha"}},
                        {"master":{"schemaVersion":1,"id":"hunter_heal_arrow","implementationId":"hunter_heal_arrow"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_serene_mend","implementationId":"swordmaster_serene_mend"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_thunder_line","implementationId":"swordmaster_thunder_line"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_crimson_drive","implementationId":"swordmaster_crimson_drive"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_frost_bloom","implementationId":"swordmaster_frost_bloom"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_flame_lotus","implementationId":"swordmaster_flame_lotus"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_trinity_edge","implementationId":"swordmaster_trinity_edge"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_overdrive","implementationId":"swordmaster_overdrive"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_revenge_accel","implementationId":"swordmaster_revenge_accel"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_riposte","implementationId":"swordmaster_riposte"}},
                        {"master":{"schemaVersion":1,"id":"swordsman_exept_stamp","implementationId":"swordsman_exept_stamp"}},
                        {"master":{"schemaVersion":1,"id":"swordsman_shield_drain","implementationId":"swordsman_shield_drain"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_gale_reaper","implementationId":"swordmaster_gale_reaper"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_heartseeker","implementationId":"swordmaster_heartseeker"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_crescent_duet","implementationId":"swordmaster_crescent_duet"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_mirage_retreat","implementationId":"swordmaster_mirage_retreat"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_blade_tempest","implementationId":"swordmaster_blade_tempest"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_star_cleave","implementationId":"swordmaster_star_cleave"}},
                        {"master":{"schemaVersion":1,"id":"swordmaster_vortex_edge","implementationId":"swordmaster_vortex_edge"}},
                        {"master":{"schemaVersion":1,"id":"mage_frost_blizzard","implementationId":"mage_frost_blizzard"}},
                        {"master":{"schemaVersion":1,"id":"paladin_shield_impact","implementationId":"paladin_shield_impact"}},
                        {"master":{"schemaVersion":1,"id":"sharpshooter_ricochet_arrow","implementationId":"sharpshooter_ricochet_arrow"}},
                        {"master":{"schemaVersion":1,"id":"adventurer_quick_shot","implementationId":"adventurer_quick_shot"}},
                        {"master":{"schemaVersion":1,"id":"adventurer_smash","implementationId":"adventurer_smash"}},
                        {"master":{"schemaVersion":1,"id":"swordsman_challenging_roar","implementationId":"swordsman_challenging_roar"}},
                        {"master":{"schemaVersion":1,"id":"wizard_storm_chain","implementationId":"wizard_storm_chain"}},
                        {"master":{"schemaVersion":1,"id":"adventurer_lightning_bolt","implementationId":"adventurer_lightning_bolt"}},
                        {"master":{"schemaVersion":1,"id":"hunter_fade_shot","implementationId":"hunter_fade_shot"}},
                         {"master":{"schemaVersion":1,"id":"wizard_rime_nova","implementationId":"wizard_rime_nova"}},
                         {"master":{"schemaVersion":1,"id":"sharpshooter_piercing_line","implementationId":"sharpshooter_piercing_line"}},
                         {"master":{"schemaVersion":1,"id":"adventurer_mana_burst","implementationId":"adventurer_mana_burst","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"swordsman_flame_rush","implementationId":"swordsman_flame_rush","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"hunter_crash_arrow","implementationId":"hunter_crash_arrow","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"hunter_build_up","implementationId":"hunter_build_up","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"wizard_mana_veil","implementationId":"wizard_mana_veil","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"wizard_arcane_overload","implementationId":"wizard_arcane_overload","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"mage_frost_ball","implementationId":"mage_frost_ball","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"paladin_holy_smash","implementationId":"paladin_holy_smash","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"wizard_arcane_lance","implementationId":"wizard_arcane_lance","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"hunter_spell_step","implementationId":"hunter_spell_step","passive":{"bindRequired":true},"params":{"windowTicks":20}}},
                         {"master":{"schemaVersion":1,"id":"adventurer_meditation","implementationId":"adventurer_meditation","passive":{"bindRequired":true}}},
                         {"master":{"schemaVersion":1,"id":"paladin_divine_chaser","implementationId":"paladin_divine_chaser","passive":{"bindRequired":true}}},
                         {"master":{"schemaVersion":1,"id":"phantom_archer_spectral_attunement","implementationId":"phantom_archer_spectral_attunement","kind":"PASSIVE","passive":{"bindRequired":true},"maxLevel":1}},
                         {"master":{"schemaVersion":1,"id":"wizard_burn_meteor_strike","implementationId":"wizard_burn_meteor_strike","passive":{"bindRequired":true}}},
                         {"master":{"schemaVersion":1,"id":"wizard_lightning_strike","implementationId":"wizard_lightning_strike","passive":{"bindRequired":true}}},
                         {"master":{"schemaVersion":1,"id":"wizard_prism_condition","implementationId":"wizard_prism_condition","passive":{"bindRequired":true}}},
                         {"master":{"schemaVersion":1,"id":"archer_air_shift","implementationId":"archer_air_shift","passive":{"bindRequired":false}}},
                         {"master":{"schemaVersion":1,"id":"wizard_spectral_orrery","implementationId":"wizard_spectral_orrery","passive":{"bindRequired":true},"maxLevel":5,"resourceType":"MANA","resourceCost":12,"cooldownTicks":160}},
                         {"master":{"schemaVersion":1,"id":"archer_starweave_followup","implementationId":"archer_starweave_followup","maxLevel":5,"passive":{"bindRequired":true},"resourceType":"ENERGY","resourceCost":0,"cooldownTicks":120,"params":{"range":30,"flightTicks":6,"followupRatio":0.8,"comboBonusRatio":0.4},"levels":[{"level":2,"paramDeltas":{"followupRatio":0.1}},{"level":3,"paramDeltas":{"followupRatio":0.1}},{"level":4,"paramDeltas":{"followupRatio":0.1}},{"level":5,"paramDeltas":{"followupRatio":0.1}}]}},
                         {"master":{"schemaVersion":1,"id":"melee_dual_crest","implementationId":"melee_dual_crest","maxLevel":5,"passive":{"bindRequired":true},"resourceType":"ENERGY","resourceCost":2,"cooldownTicks":80,"params":{"hitThreshold":3,"hitIntervalTicks":10,"crestDurationTicks":120,"targetRange":7,"damageRatio":0.35},"levels":[{"level":2,"paramDeltas":{"damageRatio":0.05}},{"level":3,"paramDeltas":{"damageRatio":0.05}},{"level":4,"paramDeltas":{"damageRatio":0.05}},{"level":5,"paramDeltas":{"damageRatio":0.05}}]}},
                         {"master":{"schemaVersion":1,"id":"phantom_archer_curse_weaving","implementationId":"phantom_archer_curse_weaving","passive":{"bindRequired":true},"maxLevel":1,"params":{"markBonusRatio":0.25}}},
                         {"master":{"schemaVersion":1,"id":"phantom_archer_wraith_step","implementationId":"phantom_archer_wraith_step","passive":{"bindRequired":true},"params":{"readyDurationTicks":120,"phantomDamageRatio":0.6}}},
                         {"master":{"schemaVersion":1,"id":"swordsman_bastion_strike","implementationId":"swordsman_bastion_strike","passive":{"bindRequired":true}}},
                         {"master":{"schemaVersion":1,"id":"mage_fireball","implementationId":"mage_fireball","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"wizard_mana_siphon","implementationId":"wizard_mana_siphon","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"wizard_prismatic_dart","implementationId":"wizard_prismatic_dart","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"administrator_shield_recharge","implementationId":"administrator_shield_recharge","passive":{"bindRequired":true},"params":{"maxShield":30,"rechargeDelaySeconds":8,"rechargePercentPerSecond":2}}},
                         {"master":{"schemaVersion":1,"id":"paladin_guard_convert","implementationId":"paladin_guard_convert","passive":{"bindRequired":true}}},
                         {"master":{"schemaVersion":1,"id":"mage_heal_aura","implementationId":"mage_heal_aura","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"mage_arcane_flow","implementationId":"mage_arcane_flow","passive":{"bindRequired":true}}},
                         {"master":{"schemaVersion":1,"id":"paladin_defense_conversion","implementationId":"paladin_defense_conversion",
                         "requiredLevel":10,"passive":{"bindRequired":true}}},
                         {"master":{"schemaVersion":1,"id":"wizard_self_heal","implementationId":"wizard_self_heal","requiredLevel":1}},
                         {"master":{"schemaVersion":1,"id":"swordsman_shield_activate","implementationId":"swordsman_shield_activate","passive":{"bindRequired":false}}}
                        ]}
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
                case "channel-boosts/events" -> """
                        {"eventCursor":0,"events":[]}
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
                """.formatted(id, id, id.equals(Worlds.FIRST_WORLD) ? "BASE"
                        : id.equals("arneria_island") || id.equals("eriva_supercontinent") ? "OVERWORLD" : "HUB");
    }
}
