package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import dev.astralrecord.dev2.feature.user.UserAccess;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class AdministratorPermissionTransportTest {
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private final ArrayDeque<AstralApi.Reply> replies = new ArrayDeque<>();
    private final AtomicBoolean holdReply = new AtomicBoolean();
    private final CountDownLatch requestStarted = new CountDownLatch(1);
    private final CountDownLatch releaseReply = new CountDownLatch(1);
    private UserAccess access;
    private String authorities = "[]";

    /** 実 API に接続せず、本人のユーザー情報に対する GET を検証します。 */
    @Before
    public void setUp() throws IOException {
        Path root = temp.getRoot().toPath();
        Path config = root.resolve("config");
        Files.createDirectories(config.resolve("lang"));
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.copy(Path.of("config/lang/user-management-ja.json"), config.resolve("lang/user-management-ja.json"));
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/fixture.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
        Files.writeString(config.resolve("user-management.yml"), "network: {enabled: false}");
        var api = new AstralApi(root, request -> {
            assertEquals("GET", request.method());
            assertEquals("fixture", request.headers().firstValue("X-Api-Key").orElseThrow());
            if ("/api/network/authorities".equals(request.uri().getPath())) {
                return new AstralApi.Reply(200, authorities);
            }
            assertEquals("/api/User/" + PLAYER, request.uri().getPath());
            AstralApi.Reply response = replies.removeFirst();
            if (holdReply.compareAndSet(true, false)) {
                requestStarted.countDown();
                if (!releaseReply.await(5, TimeUnit.SECONDS)) throw new IOException("権限の模擬応答が解放されませんでした");
            }
            return response;
        });
        access = new UserAccess(root, api);
    }

    /** 前の照会の許可を保持せず、本人・数値の権限・削除状態を応答ごとに確認します。 */
    @Test
    public void allowsOnlyMatchingActiveAdministrator() throws IOException {
        replies.add(new AstralApi.Reply(200, user(PLAYER, false, "99")));
        assertTrue(access.isAdministrator(PLAYER));

        replies.add(new AstralApi.Reply(200, user(OTHER_PLAYER, false, "99")));
        assertThrows(IOException.class, () -> access.isAdministrator(PLAYER));
        assertFalse(access.maySuggest(PLAYER, false));
        replies.add(new AstralApi.Reply(200, user(PLAYER, false, "98")));
        assertFalse("権限が基準未満", access.isAdministrator(PLAYER));
        replies.add(new AstralApi.Reply(200, user(PLAYER, false, "\"99\"")));
        assertThrows(IOException.class, () -> access.isAdministrator(PLAYER));
        replies.add(new AstralApi.Reply(200, user(PLAYER, true, "99")));
        assertThrows(IOException.class, () -> access.isAdministrator(PLAYER));
        replies.add(new AstralApi.Reply(404, user(PLAYER, false, "99")));
        assertFalse("ユーザーが見つからない", access.isAdministrator(PLAYER));
        assertTrue(replies.isEmpty());
    }

    /** API 停止時は権限拒否との区別を呼び出し元に渡します。 */
    @Test
    public void propagatesUnavailableUserLookup() {
        replies.add(new AstralApi.Reply(503, ""));
        assertThrows(IOException.class, () -> access.isAdministrator(PLAYER));
        assertTrue(replies.isEmpty());
    }

    @Test
    public void checksNetworkAuthorityForRegisteredLocalPlayers() throws IOException {
        authorities = "[\"" + PLAYER + "\"]";
        replies.add(new AstralApi.Reply(200, user(PLAYER, false, "0")));
        assertTrue(access.isAdministrator(PLAYER));

        authorities = "[]";
        replies.add(new AstralApi.Reply(200, user(PLAYER, false, "0")));
        assertFalse(access.isAdministrator(PLAYER));
    }

    @Test
    public void oldAdministratorLookupCannotRestoreRevokedVisibility() throws Exception {
        replies.add(new AstralApi.Reply(200, user(PLAYER, false, "99")));
        replies.add(new AstralApi.Reply(200, user(PLAYER, false, "0")));
        holdReply.set(true);
        var finished = new CompletableFuture<Boolean>();
        Thread.startVirtualThread(() -> {
            try {
                finished.complete(access.isAdministrator(PLAYER));
            } catch (Exception failure) {
                finished.completeExceptionally(failure);
            }
        });
        try {
            assertTrue(requestStarted.await(5, TimeUnit.SECONDS));
            access.forget(PLAYER);
            assertFalse(access.isAdministrator(PLAYER));
        } finally {
            releaseReply.countDown();
        }
        assertFalse(finished.get(5, TimeUnit.SECONDS));
        assertFalse(access.maySuggest(PLAYER, false));
    }

    /**
     * 指定した JSON 型の権限を含むユーザー応答を組み立てます。
     *
     * @param uuid API が返すユーザーの UUID
     * @param deleted API が返す削除フラグ
     * @param permissionJson エスケープ済みの JSON 権限値
     * @return 模擬応答の JSON 本文
     */
    private static String user(UUID uuid, boolean deleted, String permissionJson) {
        return """
                {"uuid":"%s","mcid":"Fixture","isDeleted":%s,"banIndefinite":false,"permission":%s}
                """.formatted(uuid, deleted, permissionJson);
    }
}
