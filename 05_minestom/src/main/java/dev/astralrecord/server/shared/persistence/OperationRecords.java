package dev.astralrecord.server.shared.persistence;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 稼働中の操作だけを保持する。確定済みの結果は共有APIで照合する。 */
public final class OperationRecords<T> {
    @FunctionalInterface public interface Locked<T> { T run() throws IOException; }
    private final Map<UUID, T> entries = new HashMap<>();

    public synchronized T read(UUID operation) { return entries.get(operation); }
    public synchronized List<UUID> operations() { return entries.keySet().stream().sorted().toList(); }
    public synchronized void write(UUID operation, T value) { entries.put(operation, value); }
    public synchronized boolean remove(UUID operation) { return entries.remove(operation) != null; }

    public synchronized <R> R lock(Locked<R> action) throws IOException { return action.run(); }
}
