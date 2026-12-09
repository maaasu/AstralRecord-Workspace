package dev.astralrecord.server.feature.challenge;

import dev.astralrecord.server.feature.challenge.ChallengeRuns.Run;
import dev.astralrecord.server.feature.challenge.ChallengeRuns.State;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import java.util.function.IntFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.TaskSchedule;

/**
 * 挑戦開始前の 10 秒間、リソースパックの挑戦パネルをタイトルとして 0.25 秒ごとに送る。
 *
 * <p>秒時計の通知 1 回につき 4 コマ（0・5・10・15 tick 後）を送り、0 秒では開始の瞬間と開始後の 2 コマを送る。
 * コマは挑戦と言語ごとに一度だけ作って参加者で共有する。
 */
public final class ChallengePanelPlayback {
    public static final int START_BRIGHT = 40;
    public static final int START_DIM = 41;
    private static final int QUARTERS = 4;
    private static final int QUARTER_TICKS = 5;
    private static final int START_DIM_DELAY_TICKS = 3;
    private static final Title.Times RUNNING_TIMES =
            Title.Times.times(Duration.ZERO, Duration.ofMillis(350), Duration.ofMillis(100));
    private static final Title.Times START_TIMES =
            Title.Times.times(Duration.ZERO, Duration.ofMillis(1150), Duration.ofMillis(150));
    private static final System.Logger LOG = System.getLogger(ChallengePanelPlayback.class.getName());

    private final Map<UUID, Map<String, Optional<Frames>>> models = new ConcurrentHashMap<>();
    private final Map<UUID, Long> generations = new ConcurrentHashMap<>();

    /**
     * 秒時計の 1 回分のコマを予約する。
     *
     * @param build 言語を受け取り、更新番号からコマを返す関数を作る。この挑戦で使えない場合は null
     * @return パネルを送った場合 true。作れない場合は false を返し、呼び出し側が従来の表示を使う
     */
    public boolean play(Run run, Player player, String language, int seconds,
                 Function<String, IntFunction<Component>> build) {
        if (seconds < 0 || seconds > 10) return false;
        var frames = models.computeIfAbsent(run.id(), id -> new ConcurrentHashMap<>())
                .computeIfAbsent(language, lang -> create(run, lang, build))
                .orElse(null);
        if (frames == null) return false;
        long generation = generations.merge(player.getUuid(), 1L, Long::sum);
        if (seconds == 0) {
            send(player, frames.frame(START_BRIGHT), RUNNING_TIMES);
            player.scheduler().buildTask(() -> {
                if (current(run, player, generation)) send(player, frames.frame(START_DIM), START_TIMES);
            }).delay(TaskSchedule.tick(START_DIM_DELAY_TICKS)).schedule();
            return true;
        }
        int first = (10 - seconds) * QUARTERS;
        send(player, frames.frame(first), RUNNING_TIMES);
        for (int quarter = 1; quarter < QUARTERS; quarter++) {
            int update = first + quarter;
            player.scheduler().buildTask(() -> {
                if (current(run, player, generation) && run.state() == State.COUNTDOWN)
                    send(player, frames.frame(update), RUNNING_TIMES);
            }).delay(TaskSchedule.tick(quarter * QUARTER_TICKS)).schedule();
        }
        return true;
    }

    /** 挑戦の終了時に、その挑戦用に作ったコマを捨てる。 */
    public void closed(Run run) {
        models.remove(run.id());
        for (Player member : run.members()) generations.remove(member.getUuid());
    }

    private boolean current(Run run, Player player, long generation) {
        return player.isOnline() && player.getInstance() == run.instance()
                && generations.getOrDefault(player.getUuid(), 0L) == generation;
    }

    private static void send(Player player, Component frame, Title.Times times) {
        player.showTitle(Title.title(frame, Component.empty(), times));
    }

    private static Optional<Frames> create(Run run, String language,
                                           Function<String, IntFunction<Component>> build) {
        try {
            var source = build.apply(language);
            if (source == null) return Optional.empty();
            var frames = new Frames(source);
            // 字形の不足などは最初と最後のコマで先に検出し、送信途中で表示が途切れないようにする。
            frames.frame(0);
            frames.frame(START_DIM);
            return Optional.of(frames);
        } catch (RuntimeException failed) {
            // パネルを作れない挑戦は、従来のカウントダウン表示で続ける。
            LOG.log(System.Logger.Level.WARNING, "挑戦開始パネルを作れません: " + run.id() + " (" + language + ")", failed);
            return Optional.empty();
        }
    }

    /** 更新番号ごとのコマを初回の要求時に作り、以後は同じ Component を返す。 */
    private static final class Frames {
        private final IntFunction<Component> source;
        private final AtomicReferenceArray<Component> cache = new AtomicReferenceArray<>(START_DIM + 1);

        public Frames(IntFunction<Component> source) {
            this.source = source;
        }

        public Component frame(int update) {
            var frame = cache.get(update);
            if (frame == null) {
                frame = source.apply(update);
                cache.compareAndSet(update, null, frame);
            }
            return frame;
        }
    }
}
