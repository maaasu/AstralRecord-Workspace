package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.infrastructure.master.MasterData;
import dev.astralrecord.dev2.feature.skill.SkillDefinition;
import dev.astralrecord.dev2.shared.scripts.GraalScriptRuntime;
import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.graalvm.polyglot.Engine;

/** Isolated cutover. Combat consumes only an immutable validated TypeScript rule. */
public final class DefensePilotDeployment implements AutoCloseable {
    private static final ScriptRegistry.Key KEY = PaladinDefensePilot.KEY;
    private static final String SEED_FINGERPRINT =
            "7eda53ee736d10811d00a14680a363c9930bb1ac5052a6b31f7f612dc78aa521";
    private final Optional<ScriptEngineBootstrap.TestDeployment> deployment;
    private record Active(AtomicReference<DefensePrograms.Snapshot> rules) {}
    private final MasterData.AttachmentKey<Active> key = new MasterData.AttachmentKey<>(Active.class);
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Object publication = new Object();
    private ScriptBundleWatcher watcher;
    // Guarded by the same monitor that serializes MasterData.refresh.
    private ScriptBundle approved;

    public DefensePilotDeployment(ScriptEngineBootstrap.TestDeployment deployment) {
        this(Optional.of(deployment));
    }

    public DefensePilotDeployment(Optional<ScriptEngineBootstrap.TestDeployment> deployment) {
        this.deployment = Objects.requireNonNull(deployment);
    }

    public MasterData createMasterData(MasterData.Source source) {
        return new MasterData(source, key, master -> new Active(new AtomicReference<>(prepare(master))));
    }

    public DefensePrograms programs(MasterData masters) {
        return () -> active(masters.snapshot()).rules().get();
    }

    private Active active(MasterData.Snapshot master) {
        return master.attachment(key).orElseThrow(
                () -> new IllegalStateException("Validated TypeScript defense rule is unavailable"));
    }

    /** The independent approved receipt must be in place before replacing current/current.json. */
    public synchronized void watch(MasterData masters, Consumer<Exception> report) throws IOException {
        if (watcher != null || closed.get()) throw new IllegalStateException("Script watcher already used");
        if (deployment.isEmpty()) return; // 同梱の初期版は変更しない。
        watcher = new ScriptBundleWatcher(deployment.orElseThrow().trustedRoot().resolve("current"), Duration.ofMillis(150),
                next -> refresh(masters, next), report);
    }

    private void refresh(MasterData masters, ScriptBundle next) throws Exception {
        synchronized (masters) {
            if (closed.get()) return;
            if (approved != null && approved.fingerprint().equals(next.fingerprint())) return;
            var external = deployment.orElseThrow();
            if (approved == null && external.currentFingerprint().equals(next.fingerprint())) return;
            if (!approvedDigestMatches(external.trustedRoot().resolve("approved-current.sha256"), next.fingerprint()))
                throw new IOException("Unapproved defense script update");
            var master = masters.snapshot();
            var prepared = compile(master, next);
            synchronized (publication) {
                if (closed.get()) return;
                active(master).rules().set(prepared);
                approved = next;
            }
        }
    }

    private static boolean approvedDigestMatches(Path path, String expected) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return false;
        try (var input = Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            return expected.equals(new String(input.readNBytes(67), StandardCharsets.US_ASCII).strip());
        }
    }

    private DefensePrograms.Snapshot prepare(MasterData.Snapshot master) throws IOException {
        try {
            if (closed.get()) throw new IOException("Script deployment is closed");
            return approved == null ? boot(master) : compile(master, approved);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new IOException("Defense script preparation interrupted", cancelled);
        } catch (Exception rejected) {
            throw new IOException("Unable to validate an approved TypeScript defense rule for the master", rejected);
        }
    }

    private DefensePrograms.Snapshot compile(MasterData.Snapshot master, ScriptBundle next) throws Exception {
        var identity = identity(master);
        try (var resources = new Resources()) {
            var program = resources.load(next);
            var prepared = new ScriptRegistry.Prepared<>(next.fingerprint(), identity,
                    Map.of(KEY, next.fingerprint()), program);
            return snapshot(master, prepared);
        }
    }

    private DefensePrograms.Snapshot boot(MasterData.Snapshot master) throws Exception {
        var bootstrap = ScriptEngineBootstrap.startEnabled(deployment, SEED_FINGERPRINT, identity(master), Resources::new);
        try (bootstrap; var lease = bootstrap.acquire(KEY).orElseThrow()) {
            return snapshot(master, lease.prepared());
        } finally {
            bootstrap.termination().toCompletableFuture().get(15, TimeUnit.SECONDS);
        }
    }

    private static DefensePrograms.Snapshot snapshot(MasterData.Snapshot master,
            ScriptRegistry.Prepared<MasterData.Snapshot, PassiveDefenseProgram> prepared) {
        return new DefensePrograms.Snapshot(master, Map.of(KEY.id(), new PassiveDefenseProgram.Published<>(prepared)));
    }

    private static ScriptRegistry.Master<MasterData.Snapshot> identity(MasterData.Snapshot master) throws IOException {
        var row = master.skill(KEY.id());
        if (row == null) throw new IOException("Required defense skill is absent from the REST master");
        var def = new SkillDefinition(row);
        if (!def.passive() || !KEY.id().equals(def.id()) || !KEY.id().equals(def.implementationId())) {
            throw new IOException("Required defense rule does not match the REST master");
        }
        return new ScriptRegistry.Master<>(master.revision() + ":" + master.generation(), master, Set.of(KEY));
    }

    @Override public synchronized void close() throws IOException {
        synchronized (publication) {
            if (!closed.compareAndSet(false, true)) return;
        }
        if (watcher != null) watcher.close();
    }

    private static final class Resources implements ScriptEngineBootstrap.Resources<PassiveDefenseProgram> {
        private final Engine engine = Engine.create();
        private final ArrayList<GraalScriptRuntime> allocated = new ArrayList<>();
        private final PaladinDefensePilot loader = new PaladinDefensePilot(engine,
                new GraalScriptRuntime.Limits(2, Duration.ofSeconds(12), Duration.ofSeconds(3), 100_000, 4096, 4096),
                allocated::add);

        @Override public PassiveDefenseProgram load(ScriptBundle bundle) throws Exception { return loader.load(bundle); }
        @Override public java.util.concurrent.CompletionStage<Void> retire(PassiveDefenseProgram program) {
            return CompletableFuture.completedFuture(null);
        }
        @Override public void close() throws Exception {
            try {
                for (var worker : allocated) {
                    worker.close();
                    worker.termination().toCompletableFuture().get(15, TimeUnit.SECONDS);
                }
                engine.close();
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                throw cancelled;
            }
        }
    }
}
