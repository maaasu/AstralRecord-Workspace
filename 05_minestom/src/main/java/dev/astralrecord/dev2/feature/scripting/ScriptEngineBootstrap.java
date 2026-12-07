package dev.astralrecord.dev2.feature.scripting;

import dev.astralrecord.dev2.shared.scripts.ScriptRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.regex.Pattern;

/** Explicit, isolated script deployment boot owner. This slice does not connect game routes or watch files. */
public final class ScriptEngineBootstrap<M, E> implements AutoCloseable {
    public enum Slot {
        CURRENT("current"), LAST_KNOWN_GOOD("last-known-good"), BUNDLED("seed");

        private final String directory;
        Slot(String directory) { this.directory = directory; }
    }

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    /**
     * Fingerprints come from trusted deployment configuration outside both artifact slots. A digest supplied
     * by the artifact itself is not authorization. Both slots are prebuilt, read-only deployment inputs.
     */
    public record TestDeployment(Path trustedRoot, String currentFingerprint,
                                 Optional<String> lastKnownGoodFingerprint, boolean currentFromReceipt) {
        public TestDeployment(Path trustedRoot, String currentFingerprint, Optional<String> lastKnownGoodFingerprint) {
            this(trustedRoot, currentFingerprint, lastKnownGoodFingerprint, false);
        }

        public TestDeployment {
            Objects.requireNonNull(trustedRoot);
            requireFingerprint(currentFingerprint);
            Objects.requireNonNull(lastKnownGoodFingerprint).ifPresent(ScriptEngineBootstrap::requireFingerprint);
        }
    }

    @FunctionalInterface
    public interface ResourceFactory<E> { Resources<E> open() throws Exception; }

    public interface Resources<E> extends ScriptGenerationPublisher.Loader<E>, AutoCloseable {
        /**
         * Stop a returned runtime asynchronously. Complete only when the context and the worker are stopped.
         * The loader must retain responsibility for failed preparation that did not return a runtime.
         */
        CompletionStage<Void> retire(E environment);

        /** May close a shared engine only after all returned and failed preparations have stopped. */
        @Override void close() throws Exception;
    }

    private final Resources<E> resources;
    private final ScriptRegistry<M, E> registry;
    private final Object lifecycle = new Object();
    private final CompletableFuture<Void> termination = new CompletableFuture<>();
    private int activeEnvironments;
    private boolean closing;
    private boolean registryClosed;
    private boolean releaseScheduled;
    private Throwable retirementFailure;
    private Slot bootedFrom;

    private ScriptEngineBootstrap(Resources<E> resources) {
        this.resources = Objects.requireNonNull(resources);
        registry = new ScriptRegistry<>(0, this::retire);
    }

    /**
     * Call before accepting gameplay, off a tick thread. Disabled mode touches no files and does not
     * evaluate the resource factory. Enabled mode fails when no explicitly authorized TS package can boot.
     */
    public static <M, E> Optional<ScriptEngineBootstrap<M, E>> start(
            Optional<TestDeployment> deployment, ScriptRegistry.Master<M> master, ResourceFactory<E> factory)
            throws Exception {
        if (deployment.isEmpty()) return Optional.empty();
        var config = deployment.orElseThrow();
        Path root = config.trustedRoot().toAbsolutePath().normalize();
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Trusted script deployment directory is missing or symbolic");
        root = root.toRealPath();
        Objects.requireNonNull(master);
        var owner = new ScriptEngineBootstrap<M, E>(factory.open());
        try {
            owner.boot(config, root, master);
            return Optional.of(owner);
        } catch (Exception | Error failure) {
            owner.close();
            throw failure;
        }
    }

    /**
     * Start enabled scripting with a release-pinned bundled seed, or an explicitly configured external
     * deployment. A bad external deployment is never replaced by the bundled seed.
     */
    public static <M, E> ScriptEngineBootstrap<M, E> startEnabled(
            Optional<TestDeployment> external, String bundledFingerprint, ScriptRegistry.Master<M> master,
            ResourceFactory<E> factory) throws Exception {
        return startEnabled(external, bundledFingerprint, master, factory, ScriptBundle.class::getResourceAsStream);
    }

    static <M, E> ScriptEngineBootstrap<M, E> startEnabled(
            Optional<TestDeployment> external, String bundledFingerprint, ScriptRegistry.Master<M> master,
            ResourceFactory<E> factory, ScriptBundle.BundledResources bundledResources) throws Exception {
        if (external.isPresent()) return start(external, master, factory).orElseThrow();
        requireFingerprint(bundledFingerprint);
        Objects.requireNonNull(master);
        var bundle = ScriptBundle.readBundled(bundledResources);
        validatePackage(bundle, bundledFingerprint);
        var owner = new ScriptEngineBootstrap<M, E>(factory.open());
        try {
            owner.publisher(master).publish(bundle);
            owner.bootedFrom = Slot.BUNDLED;
            return owner;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            owner.close();
            throw interrupted;
        } catch (Exception | Error failure) {
            owner.close();
            throw failure;
        }
    }

    public Slot bootedFrom() { return bootedFrom; }

    public ScriptRegistry.State state() { return registry.state(); }

    public Optional<ScriptRegistry<M, E>.Lease> acquire(ScriptRegistry.Key key) {
        synchronized (lifecycle) {
            if (closing) return Optional.empty();
            return registry.acquire(key);
        }
    }

    /** Close admission immediately. Existing pins must be closed by their owning casts/tasks/runs. */
    @Override public void close() {
        synchronized (lifecycle) {
            if (closing) return;
            closing = true;
        }
        registry.close();
        synchronized (lifecycle) {
            registryClosed = true;
            scheduleReleaseIfDrained();
        }
    }

    public CompletionStage<Void> termination() { return termination.minimalCompletionStage(); }

    private void boot(TestDeployment config, Path root, ScriptRegistry.Master<M> master) throws Exception {
        var publisher = publisher(master);
        try {
            publish(publisher, root, Slot.CURRENT, config.currentFingerprint());
            bootedFrom = Slot.CURRENT;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw interrupted;
        } catch (Exception currentFailure) {
            if (config.lastKnownGoodFingerprint().isEmpty()) {
                throw new IOException("Enabled scripting cannot boot its authorized current package", currentFailure);
            }
            try {
                publish(publisher, root, Slot.LAST_KNOWN_GOOD, config.lastKnownGoodFingerprint().orElseThrow());
                bootedFrom = Slot.LAST_KNOWN_GOOD;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                interrupted.addSuppressed(currentFailure);
                throw interrupted;
            } catch (Exception lastGoodFailure) {
                var failure = new IOException("Enabled scripting cannot boot either authorized package", lastGoodFailure);
                failure.addSuppressed(currentFailure);
                throw failure;
            }
        }
    }

    private static <M, E> void publish(ScriptGenerationPublisher<M, E> publisher, Path root, Slot slot,
                                       String expectedFingerprint) throws Exception {
        var bundle = ScriptBundle.read(root.resolve(slot.directory));
        validatePackage(bundle, expectedFingerprint);
        publisher.publish(bundle);
    }

    private ScriptGenerationPublisher<M, E> publisher(ScriptRegistry.Master<M> master) {
        return new ScriptGenerationPublisher<>(registry, () -> master, this::load, this::retire);
    }

    private static void validatePackage(ScriptBundle bundle, String expectedFingerprint) throws IOException {
        if (!bundle.fingerprint().equals(expectedFingerprint))
            throw new IOException("Script manifest does not match its approved deployment fingerprint");
        if (bundle.entries().isEmpty()) throw new IOException("Script bundle is empty");
    }

    private E load(ScriptBundle bundle) throws Exception {
        E next = Objects.requireNonNull(resources.load(bundle));
        synchronized (lifecycle) { activeEnvironments++; }
        return next;
    }

    private void retire(E environment) {
        try {
            Objects.requireNonNull(resources.retire(environment)).whenComplete((ignored, failure) -> retired(failure));
        } catch (RuntimeException failure) {
            retired(failure);
        }
    }

    private void retired(Throwable failure) {
        synchronized (lifecycle) {
            activeEnvironments--;
            if (failure != null && retirementFailure == null) retirementFailure = failure;
            scheduleReleaseIfDrained();
        }
    }

    private void scheduleReleaseIfDrained() {
        if (!registryClosed || releaseScheduled || activeEnvironments != 0) return;
        releaseScheduled = true;
        var failure = retirementFailure;
        Thread.ofVirtual().name("astral-script-bootstrap-shutdown").start(() -> {
            // An unconfirmed stop is not permission to close the shared engine underneath a worker.
            if (failure != null) {
                termination.completeExceptionally(failure);
                return;
            }
            try {
                resources.close();
                termination.complete(null);
            } catch (Throwable closeFailure) {
                termination.completeExceptionally(closeFailure);
            }
        });
    }

    private static void requireFingerprint(String value) {
        if (!SHA256.matcher(Objects.requireNonNull(value)).matches())
            throw new IllegalArgumentException("Expected an approved SHA-256 manifest fingerprint");
    }
}
