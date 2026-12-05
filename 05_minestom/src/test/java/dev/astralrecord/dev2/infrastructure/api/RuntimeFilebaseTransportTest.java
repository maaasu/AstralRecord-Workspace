package dev.astralrecord.dev2.infrastructure.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class RuntimeFilebaseTransportTest {
    private static final String FILEBASE = "master-data/runtime-filebase";
    private static final AstralApi.Reply SNAPSHOT = new AstralApi.Reply(200, """
            {"schemaVersion":1,"files":[{"path":"51.features.quest/quest.yml","content":"id: quest"}]}
            """);

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Before
    public void configure() throws IOException {
        var root = temporary.getRoot().toPath();
        var config = Files.createDirectories(root.resolve("config/lang")).getParent();
        Files.writeString(config.resolve("api.json"), """
                {"api_base":"http://127.0.0.1/api","placement_base":"http://127.0.0.1/api","api_key":"fixture"}
                """);
        Files.writeString(config.resolve("lang/ja.json"), "{}");
        Files.writeString(config.resolve("resource-pack.json"), """
                {"url":"https://example.invalid/pack.zip","sha1":"0000000000000000000000000000000000000000"}
                """);
    }

    @Test
    public void scopedRequestRetainsTheTimeoutAndAcceptsTheExistingSnapshotShape() throws IOException {
        var requests = new ArrayList<HttpRequest>();
        var api = api(request -> {
            requests.add(request);
            return SNAPSHOT;
        });

        var result = api.readMaster(FILEBASE).getAsJsonObject();
        assertEquals(1, result.get("schemaVersion").getAsInt());
        assertEquals("51.features.quest/quest.yml",
                result.getAsJsonArray("files").get(0).getAsJsonObject().get("path").getAsString());
        assertEquals(1, requests.size());
        assertScoped(requests.getFirst());
    }

    @Test
    public void retriesOnceOnEitherRequestOrConnectTimeout() throws IOException {
        for (var timeout : List.of(new HttpTimeoutException("request"), new HttpConnectTimeoutException("connect"))) {
            var requests = new ArrayList<HttpRequest>();
            var api = api(request -> {
                requests.add(request);
                if (requests.size() == 1) throw timeout;
                return SNAPSHOT;
            });

            assertEquals(1, api.readMaster(FILEBASE).getAsJsonObject().get("schemaVersion").getAsInt());
            assertEquals(2, requests.size());
            requests.forEach(RuntimeFilebaseTransportTest::assertScoped);
        }
    }

    @Test
    public void returnsSecondFailureWithTheFirstTimeoutForDiagnosis() throws IOException {
        var first = new HttpTimeoutException("first");
        for (var second : List.of(new HttpTimeoutException("second"), new IOException("transport"))) {
            var requests = new ArrayList<HttpRequest>();
            var api = api(request -> {
                requests.add(request);
                throw requests.size() == 1 ? first : second;
            });

            var failure = assertThrows(IOException.class, () -> api.readMaster(FILEBASE));
            assertSame(second, failure);
            assertEquals(List.of(first), List.of(failure.getSuppressed()));
            assertEquals(2, requests.size());
            requests.forEach(RuntimeFilebaseTransportTest::assertScoped);
        }
    }

    @Test
    public void otherMasterRequestsKeepTheirQueryAndDoNotRetryOnTimeout() throws IOException {
        var timeout = new HttpTimeoutException("request");
        var requests = new ArrayList<HttpRequest>();
        var api = api(request -> {
            requests.add(request);
            throw timeout;
        });
        assertSame(timeout, assertThrows(HttpTimeoutException.class, () -> api.readMaster("Item/details?offset=0&limit=100")));
        assertEquals(1, requests.size());
        assertEquals("/api/Item/details", requests.getFirst().uri().getPath());
        assertEquals("offset=0&limit=100", requests.getFirst().uri().getQuery());
    }

    @Test
    public void doesNotRetryHttpOrJsonFailures() throws IOException {
        for (var reply : List.of(new AstralApi.Reply(503, ""), new AstralApi.Reply(200, "{"))) {
            var requests = new ArrayList<HttpRequest>();
            var api = api(request -> {
                requests.add(request);
                return reply;
            });

            assertThrows(IOException.class, () -> api.readMaster(FILEBASE));
            assertEquals(1, requests.size());
            assertScoped(requests.getFirst());
        }
    }

    @Test
    public void preservesAnInterruptWithoutRetrying() throws IOException {
        var interrupted = new InterruptedException("interrupted");
        var requests = new ArrayList<HttpRequest>();
        var api = api(request -> {
            requests.add(request);
            throw interrupted;
        });
        try {
            var failure = assertThrows(IOException.class, () -> api.readMaster(FILEBASE));
            assertSame(interrupted, failure.getCause());
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, requests.size());
        } finally {
            Thread.interrupted();
        }
    }

    private AstralApi api(AstralApi.Transport transport) throws IOException {
        return new AstralApi(temporary.getRoot().toPath(), transport);
    }

    private static void assertScoped(HttpRequest request) {
        assertEquals("GET", request.method());
        assertEquals("/api/" + FILEBASE, request.uri().getPath());
        assertEquals("scope=dev2", request.uri().getRawQuery());
        assertEquals(Duration.ofSeconds(20), request.timeout().orElseThrow());
    }
}
