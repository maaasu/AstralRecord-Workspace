package dev.astralrecord.server.infrastructure.perf;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * JFR の実行サンプルを集計し、プロファイル要約 JSON の {@code threads} / {@code hotspots} /
 * {@code appHotspots} / {@code folded} を作る。JFR に依存しない純粋な集計で、単一スレッドから使う。
 */
final class ProfileAnalyzer {
    static final String APP_PREFIX = "dev.astralrecord.";
    static final String TRUNCATED_FRAME = "…";
    static final int MAX_STACK_DEPTH = 64;
    static final int TOP_ENTRIES = 30;
    static final int MAX_FOLDED_LINES = 2_000;
    /** 要約 JSON が肥大化しないよう、folded 全体の文字数にも上限を設ける。 */
    static final int MAX_FOLDED_CHARS = 4 * 1024 * 1024;

    private final Map<String, Integer> frameIds = new HashMap<>();
    private final List<String> frames = new ArrayList<>();
    private final List<Boolean> appFrames = new ArrayList<>();
    private long[] selfCounts = new long[256];
    private long[] totalCounts = new long[256];
    private long[] appSelfCounts = new long[256];
    private int[] seenStamp = new int[256];
    private int stamp;
    private final Map<String, ThreadCount> threads = new HashMap<>();
    private final Map<StackKey, long[]> stacks = new HashMap<>();
    private long samples;

    private record ThreadCount(String group, long[] samples) {}

    private record StackKey(String group, int[] frames) {
        @Override public boolean equals(Object other) {
            return other instanceof StackKey key && group.equals(key.group) && Arrays.equals(frames, key.frames);
        }

        @Override public int hashCode() {
            return group.hashCode() * 31 + Arrays.hashCode(frames);
        }
    }

    record Entry(String frame, long samples) {}

    /**
     * 1 サンプルを加える。
     *
     * @param threadName スレッド名
     * @param group {@code tick} / {@code async} / {@code other}
     * @param framesLeafFirst 先頭が最も深い（実行中の）フレーム
     * @param truncated JFR 側でスタックが打ち切られていたか
     */
    void addSample(String threadName, String group, List<String> framesLeafFirst, boolean truncated) {
        samples++;
        threads.computeIfAbsent(threadName, ignored -> new ThreadCount(group, new long[1])).samples()[0]++;
        int depth = Math.min(framesLeafFirst.size(), MAX_STACK_DEPTH);
        boolean cut = truncated || framesLeafFirst.size() > MAX_STACK_DEPTH;
        int[] rootFirst = new int[depth + (cut ? 1 : 0)];
        int offset = 0;
        if (cut) rootFirst[offset++] = intern(TRUNCATED_FRAME);
        stamp++;
        boolean appSelfCounted = false;
        for (int i = 0; i < framesLeafFirst.size(); i++) {
            int id = intern(framesLeafFirst.get(i));
            if (i == 0) selfCounts[id]++;
            if (seenStamp[id] != stamp) {
                seenStamp[id] = stamp;
                totalCounts[id]++;
            }
            if (!appSelfCounted && appFrames.get(id)) {
                appSelfCounts[id]++;
                appSelfCounted = true;
            }
            if (i < depth) rootFirst[offset + depth - 1 - i] = id;
        }
        stacks.computeIfAbsent(new StackKey(group, rootFirst), ignored -> new long[1])[0]++;
    }

    long samples() {
        return samples;
    }

    List<Entry> selfHotspots() {
        return top(selfCounts, false);
    }

    List<Entry> totalHotspots() {
        return top(totalCounts, false);
    }

    List<Entry> appSelfHotspots() {
        return top(appSelfCounts, true);
    }

    List<Entry> appTotalHotspots() {
        return top(totalCounts, true);
    }

    JsonArray threadsJson() {
        var array = new JsonArray();
        threads.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, ThreadCount> e) -> e.getValue().samples()[0])
                        .reversed().thenComparing(Map.Entry::getKey))
                .limit(TOP_ENTRIES)
                .forEach(entry -> {
                    var item = new JsonObject();
                    item.addProperty("name", entry.getKey());
                    item.addProperty("group", entry.getValue().group());
                    item.addProperty("samples", entry.getValue().samples()[0]);
                    array.add(item);
                });
        return array;
    }

    JsonArray entriesJson(List<Entry> entries) {
        var array = new JsonArray();
        for (var entry : entries) {
            var item = new JsonObject();
            item.addProperty("frame", entry.frame());
            item.addProperty("samples", entry.samples());
            item.addProperty("pct", pct(entry.samples()));
            array.add(item);
        }
        return array;
    }

    double pct(long count) {
        return samples == 0L ? 0.0 : PerfJson.round(count * 100.0 / samples, 2);
    }

    /** Brendan Gregg 形式の折り畳みスタック（件数降順）と、切り捨ての有無を返す。 */
    Folded folded() {
        var sorted = new ArrayList<>(stacks.entrySet());
        sorted.sort(Comparator.comparingLong((Map.Entry<StackKey, long[]> e) -> e.getValue()[0]).reversed());
        var lines = new ArrayList<String>(Math.min(sorted.size(), MAX_FOLDED_LINES));
        long chars = 0L;
        boolean truncated = false;
        for (var entry : sorted) {
            if (lines.size() >= MAX_FOLDED_LINES) {
                truncated = true;
                break;
            }
            var builder = new StringBuilder(entry.getKey().group());
            for (int id : entry.getKey().frames()) builder.append(';').append(frames.get(id));
            builder.append(' ').append(entry.getValue()[0]);
            if (chars + builder.length() > MAX_FOLDED_CHARS) {
                truncated = true;
                break;
            }
            chars += builder.length();
            lines.add(builder.toString());
        }
        return new Folded(lines, truncated);
    }

    record Folded(List<String> lines, boolean truncated) {}

    private List<Entry> top(long[] counts, boolean appOnly) {
        var entries = new ArrayList<Entry>();
        for (int id = 0; id < frames.size(); id++) {
            if (counts[id] == 0L || (appOnly && !appFrames.get(id))) continue;
            if (frames.get(id).equals(TRUNCATED_FRAME)) continue;
            entries.add(new Entry(frames.get(id), counts[id]));
        }
        entries.sort(Comparator.comparingLong(Entry::samples).reversed().thenComparing(Entry::frame));
        return entries.size() > TOP_ENTRIES ? List.copyOf(entries.subList(0, TOP_ENTRIES)) : entries;
    }

    private int intern(String frame) {
        Integer existing = frameIds.get(frame);
        if (existing != null) return existing;
        int id = frames.size();
        frames.add(frame);
        appFrames.add(frame.startsWith(APP_PREFIX));
        frameIds.put(frame, id);
        if (id >= selfCounts.length) {
            int size = selfCounts.length * 2;
            selfCounts = Arrays.copyOf(selfCounts, size);
            totalCounts = Arrays.copyOf(totalCounts, size);
            appSelfCounts = Arrays.copyOf(appSelfCounts, size);
            seenStamp = Arrays.copyOf(seenStamp, size);
        }
        return id;
    }

    /** スレッド名から集計グループを決める。 */
    static String threadGroup(String name, boolean virtual) {
        if (virtual) return "async";
        if (name == null || name.isEmpty() || name.equals("unknown")) return "other";
        if (name.startsWith("Ms-Tick")) return "tick";
        if (name.equals("Reference Handler") || name.equals("Finalizer") || name.equals("Signal Dispatcher")
                || name.equals("Attach Listener") || name.equals("Common-Cleaner") || name.equals("Notification Thread")
                || name.equals("DestroyJavaVM") || name.startsWith("JFR ") || name.startsWith("C1 ")
                || name.startsWith("C2 ") || name.startsWith("GC ") || name.startsWith("G1 ")) {
            return "other";
        }
        return "async";
    }
}
