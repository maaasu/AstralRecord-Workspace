package dev.astralrecord.server.infrastructure.perf;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.LongAdder;
import net.minestom.server.thread.TickSchedulerThread;
import net.minestom.server.thread.TickThread;

/**
 * 機能横断の区間計測の入口。区間はプロセス全体で共有し、名前の種類は {@link #MAX_SECTIONS} 件までに抑える。
 *
 * <p>区間名は小文字・{@code .} 区切りの階層（{@code [a-z0-9_.-]}）で、先頭をドメイン名にする
 * （例: {@code mob.ai}, {@code script.skill.<id>}, {@code api.get.user}）。
 * 上限を超えた新しい名前はすべて {@code other} に集約する。
 */
public final class Perf {
    static final int MAX_SECTIONS = 512;
    static final int MAX_NAME_LENGTH = 96;
    static final String OTHER_NAME = "other";

    private static final ConcurrentHashMap<String, PerfSection> SECTIONS = new ConcurrentHashMap<>();
    private static final PerfSection OTHER = new PerfSection(OTHER_NAME);
    private static final ConcurrentLinkedQueue<PerfSection> TOUCHED = new ConcurrentLinkedQueue<>();
    private static final LongAdder ATTRIBUTED_TICK_NANOS = new LongAdder();
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private Perf() {}

    /** 区間を取得する（同名なら同じインスタンス）。ホットパスではフィールドに保持して使い回す。 */
    public static PerfSection section(String rawName) {
        if (rawName != null) {
            PerfSection existing = SECTIONS.get(rawName);
            if (existing != null) return existing;
        }
        String name = sanitize(rawName);
        if (name.equals(OTHER_NAME)) return OTHER;
        PerfSection existing = SECTIONS.get(name);
        if (existing != null) return existing;
        if (SECTIONS.size() >= MAX_SECTIONS) return OTHER;
        return SECTIONS.computeIfAbsent(name, PerfSection::new);
    }

    /** {@code script.<kind>.<id>} 形式の区間を返す。 */
    public static PerfSection scriptSection(String kind, String id) {
        return section("script." + kind + "." + id);
    }

    /** 区間名の規則に合わせる。使えない文字は {@code _} に置き換える。 */
    static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) return OTHER_NAME;
        String lower = raw.strip().toLowerCase(Locale.ROOT);
        var builder = new StringBuilder(Math.min(lower.length(), MAX_NAME_LENGTH));
        for (int i = 0; i < lower.length() && builder.length() < MAX_NAME_LENGTH; i++) {
            char c = lower.charAt(i);
            boolean allowed = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-';
            builder.append(allowed ? c : '_');
        }
        return builder.isEmpty() ? OTHER_NAME : builder.toString();
    }

    /** 現在のスレッドが Minestom のティック系（ティックスケジューラーまたはインスタンスのティック）か。 */
    public static boolean onTickThread() {
        Thread current = Thread.currentThread();
        return current instanceof TickThread || current instanceof TickSchedulerThread;
    }

    static void enter() {
        DEPTH.get()[0]++;
    }

    /** @return 最も外側の区間を抜けた場合 true */
    static boolean exit() {
        int[] depth = DEPTH.get();
        if (--depth[0] <= 0) {
            depth[0] = 0;
            return true;
        }
        return false;
    }

    static void addAttributedTickNanos(long nanos) {
        ATTRIBUTED_TICK_NANOS.add(nanos);
    }

    static void touched(PerfSection section) {
        TOUCHED.add(section);
    }

    /** ティック終了時に今ティックの区間内訳を取り出す（計測値 0 の区間は除く）。 */
    static List<PerfSection.TickSample> drainTick() {
        var samples = new ArrayList<PerfSection.TickSample>();
        PerfSection section;
        while ((section = TOUCHED.poll()) != null) {
            var sample = section.drainTick();
            if (sample.calls() > 0L) samples.add(sample);
        }
        return samples;
    }

    /** 通常ティック終了時に割り当てなしで今ティックの区間内訳を破棄する。 */
    static void clearTick() {
        PerfSection section;
        while ((section = TOUCHED.poll()) != null) {
            section.clearTick();
        }
    }

    /** 今ティックの、入れ子を除いた最も外側の区間の合計時間を取り出して 0 に戻す。 */
    static long drainAttributedTickNanos() {
        return ATTRIBUTED_TICK_NANOS.sumThenReset();
    }

    static List<PerfSection> sections() {
        var all = new ArrayList<PerfSection>(SECTIONS.size() + 1);
        all.addAll(SECTIONS.values());
        all.add(OTHER);
        return all;
    }
}
