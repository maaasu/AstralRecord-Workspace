package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

/** 管理者権限の照会だけを受け付けるコマンド試験用の共有 API。 */
public final class DiagnosticEffectApiFixture {
    private static final String USER_PATH = "/api/User/";

    private DiagnosticEffectApiFixture() {}

    /** マップにない UUID の照会は API の応答失敗として扱う。 */
    public static AstralApi connect(Path root, Map<UUID, Integer> permissions) throws IOException {
        Path config = root.resolve("config");
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("user-management.yml"), "network: {enabled: false}");
        Files.copy(Path.of("config/lang/ja.json"), config.resolve("lang/ja.json"));
        Files.copy(Path.of("config/lang/user-management-ja.json"), config.resolve("lang/user-management-ja.json"));
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        return new AstralApi(root, request -> {
            assertEquals("GET", request.method());
            String path = request.uri().getPath();
            if ("/api/network/authorities".equals(path)) return new AstralApi.Reply(200, "[]");
            assertTrue(path.startsWith(USER_PATH));
            UUID id = UUID.fromString(path.substring(USER_PATH.length()));
            Integer permission = permissions.get(id);
            if (permission == null) return new AstralApi.Reply(503, "");
            return new AstralApi.Reply(200, """
                    {"uuid":"%s","mcid":"Fixture","isDeleted":false,"banIndefinite":false,"permission":%d}
                    """.formatted(id, permission));
        });
    }
}
