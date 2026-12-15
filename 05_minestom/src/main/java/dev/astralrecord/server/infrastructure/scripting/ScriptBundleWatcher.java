package dev.astralrecord.server.infrastructure.scripting;

import static java.nio.file.StandardWatchEventKinds.ENTRY_CREATE;
import static java.nio.file.StandardWatchEventKinds.ENTRY_DELETE;
import static java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY;
import static java.nio.file.StandardWatchEventKinds.OVERFLOW;

import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Loads only atomic manifest updates, outside game and instance threads. */
public final class ScriptBundleWatcher implements AutoCloseable {
    @FunctionalInterface
    public interface Validator {
        /** Called serially; validate and publish atomically or throw without changing active scripts. */
        void accept(ScriptBundle candidate) throws Exception;
    }

    private static final String MANIFEST = "current.json";
    private final WatchService watch;
    private final Thread runner;
    private final AtomicBoolean closed = new AtomicBoolean();

    public ScriptBundleWatcher(Path root, Duration debounce, Validator validator, Consumer<Exception> failure)
            throws IOException {
        Objects.requireNonNull(validator);
        Objects.requireNonNull(failure);
        if (debounce.isNegative() || debounce.compareTo(Duration.ofSeconds(5)) > 0) {
            throw new IllegalArgumentException("debounce must be between zero and five seconds");
        }
        Path directory = root.toAbsolutePath().normalize();
        watch = directory.getFileSystem().newWatchService();
        try {
            directory.register(watch, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE);
            runner = Thread.ofVirtual().name("script-bundle-watch")
                    .start(() -> run(directory, debounce.toNanos(), validator, failure));
        } catch (IOException | RuntimeException e) {
            try {
                watch.close();
            } catch (IOException closeError) {
                e.addSuppressed(closeError);
            }
            throw e;
        }
    }

    private void run(Path directory, long waitNanos, Validator validator, Consumer<Exception> failure) {
        String lastAccepted = null;
        // Skip initial read only when directory is a real directory and current.json definitely does not exist.
        boolean pending = !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !Files.notExists(directory.resolve(MANIFEST), LinkOption.NOFOLLOW_LINKS);
        long due = System.nanoTime();
        try {
            while (!closed.get()) {
                WatchKey key = pending
                        ? watch.poll(Math.max(0L, due - System.nanoTime()), TimeUnit.NANOSECONDS)
                        : watch.take();
                if (key != null) {
                    boolean relevant = key.pollEvents().stream().anyMatch(
                            event -> event.kind() == OVERFLOW || Path.of(MANIFEST).equals(event.context()));
                    if (!key.reset()) throw new IOException("script artifact watch directory disappeared");
                    if (relevant) {
                        pending = true;
                        due = System.nanoTime() + waitNanos;
                    }
                    if (!pending || System.nanoTime() - due < 0L) continue;
                }
                pending = false;
                try {
                    var bundle = ScriptBundle.read(directory);
                    if (!closed.get() && !bundle.fingerprint().equals(lastAccepted)) {
                        validator.accept(bundle);
                        lastAccepted = bundle.fingerprint();
                    }
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    if (!closed.get()) failure.accept(e);
                }
            }
        } catch (ClosedWatchServiceException ignored) {
            // shutdown
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            if (!closed.get()) failure.accept(e);
        }
    }

    @Override public void close() throws IOException {
        if (closed.compareAndSet(false, true)) {
            runner.interrupt();
            watch.close();
        }
    }
}
