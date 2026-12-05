package dev.astralrecord.dev2.infrastructure.api;

import com.google.gson.*;
import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;

public final class CharacterRuntimeFixtureTest {
    static final String DEFAULT_ROOT = "skilltree/runtime/servers/Dev2";

    @Test public void checksSessionBoundaries() throws Exception { main(new String[0]); }

    static void writeConfig(Path config) throws IOException {
        writeConfig(config, "{\"nodes\":[],\"classes\":[]}");
    }

    static void writeConfig(Path config, String canonical) throws IOException {
        String hash;
        try { hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception impossible) { throw new AssertionError(impossible); }
        Files.writeString(config.resolve("skilltree-definition.json"),canonical);
        var s=new JsonObject(); s.addProperty("generation",hash); s.addProperty("runtime_key","fixture-runtime"); s.addProperty("publication_revision",2);
        Files.writeString(config.resolve("skilltree-runtime.json"),s.toString());
    }

    static JsonObject body(HttpRequest req) {
        var response=HttpResponse.BodySubscribers.ofByteArray();
        req.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            public void onSubscribe(Flow.Subscription s) { response.onSubscribe(s); }
            public void onNext(ByteBuffer b) { response.onNext(List.of(b)); }
            public void onComplete() { response.onComplete(); }
            public void onError(Throwable t) { response.onError(t); }
        });
        return JsonParser.parseString(new String(response.getBody().toCompletableFuture().join(),StandardCharsets.UTF_8)).getAsJsonObject();
    }

    static final class Server implements CharacterRuntime.Endpoint {
        final List<String> calls = new ArrayList<>();
        boolean renew = true;
        boolean temporaryFailure;
        boolean serverConflict;
        public JsonElement request(String method,String path,JsonObject b,Map<String,String> headers) throws IOException {
            calls.add(path);
            if (path.startsWith("account-skilltree/")) {
                require("Dev2".equals(headers.get("X-SkillTree-Server")) && headers.get("X-SkillTree-Account-Token").length()==64);
                var state=new JsonObject(); state.addProperty("accountId",path.substring(path.indexOf('/')+1));
                state.addProperty("definitionGenerationId",headers.get("X-SkillTree-Generation"));
                return state;
            }
            require(path.startsWith(DEFAULT_ROOT) && "fixture-runtime".equals(headers.get("X-SkillTree-Runtime-Key")));
            if (path.equals(DEFAULT_ROOT) || path.equals(DEFAULT_ROOT+"/heartbeat")) {
                if (temporaryFailure) throw new IOException("一時通信断");
                if (serverConflict) throw new AstralApi.SnapshotConflict("起動世代失効");
                var r=b.deepCopy(); r.addProperty("serverId","Dev2"); return r;
            }
            if (path.endsWith("/sessions")) return JsonParser.parseString("{\"acquired\":true}");
            if (path.endsWith("/session-close")) {
                require(!b.get("editEligible").getAsBoolean() && !b.get("offlineConfirmed").getAsBoolean());
                return JsonParser.parseString("{\"closed\":true}");
            }
            if (path.endsWith("/accounts/heartbeat")) {
                JsonArray r=new JsonArray();
                for(var e:b.getAsJsonArray("items")) {
                    var item=e.getAsJsonObject(); require(!item.has("view"));
                    var row=new JsonObject(); row.add("accountId",item.get("accountId")); row.addProperty("renewed",renew); r.add(row);
                }
                return r;
            }
            throw new AssertionError(path);
        }
        AstralApi.Reply handle(HttpRequest req) throws IOException {
            String path=req.uri().getPath().substring("/api/".length());
            if (!path.startsWith(DEFAULT_ROOT) && !path.startsWith("account-skilltree/")) return null;
            var headers = new TreeMap<String,String>(String.CASE_INSENSITIVE_ORDER);
            req.headers().map().forEach((k,v)->headers.put(k,v.get(0)));
            JsonElement result=request(req.method(),path,req.method().equals("GET")?null:body(req),headers);
            return new AstralApi.Reply(200,result.toString());
        }
    }

    public static void main(String[] args) throws Exception {
        Path d=Files.createTempDirectory("dev2-runtime-fixture-");
        var fake=new Server();
        var now=new AtomicLong(1);
        try {
            writeConfig(d);
            var runtime=new CharacterRuntime(d,"Dev2",fake,now::get);
            var owner=UUID.randomUUID(); var account=UUID.randomUUID();
            try {
                runtime.start();
                UUID first=runtime.open(owner,account);
                var proof=runtime.proof(owner,account,first);
                require("Dev2".equals(proof.get("serverId").getAsString()));
                denied(()->runtime.proof(owner,account,null));
                denied(()->runtime.proof(UUID.randomUUID(),account,first));
                denied(()->runtime.open(owner,account));
                runtime.close(account,first);
                UUID second=runtime.open(owner,account);
                runtime.close(account,first);
                denied(()->runtime.proof(owner,account,first));
                runtime.proof(owner,account,second);
                fake.temporaryFailure=true;
                now.addAndGet(TimeUnit.SECONDS.toNanos(5)); denied(runtime::heartbeat);
                runtime.proof(owner,account,second);
                fake.temporaryFailure=false;
                now.addAndGet(TimeUnit.SECONDS.toNanos(20)); runtime.heartbeat();
                now.addAndGet(TimeUnit.SECONDS.toNanos(21)); runtime.proof(owner,account,second);
                fake.renew=false; runtime.heartbeat(); denied(()->runtime.proof(owner,account,second));
                fake.renew=true; runtime.heartbeat(); denied(()->runtime.proof(owner,account,second));
                now.addAndGet(TimeUnit.SECONDS.toNanos(46)); denied(runtime::heartbeat);
            } finally { runtime.stop(); }
            fake.renew=true;
            var fenced=new CharacterRuntime(d,"Dev2",fake,now::get);
            try {
                fenced.start(); var token=fenced.open(owner,account);
                fake.serverConflict=true; denied(fenced::heartbeat);
                fake.serverConflict=false; denied(()->fenced.proof(owner,account,token)); denied(fenced::start);
            } finally { fenced.stop(); }
            Files.writeString(d.resolve("skilltree-definition.json"),"{\"different\":true}");
            denied(()->new CharacterRuntime(d,"Dev2",fake,now::get));
            require(fake.calls.stream().noneMatch(p->p.contains("publish") || p.contains("login-patch") || p.contains("operations/")));
        } finally {
            try(var files=Files.walk(d)){for(var f:files.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);}
        }
    }
    interface Checked { void run() throws IOException; }
    private static void denied(Checked op) throws IOException {
        try { op.run(); throw new AssertionError("拒否が必要な操作が成功しました"); } catch(IOException expected) {}
    }
    private static void require(boolean v) { if(!v) throw new AssertionError(); }
}
