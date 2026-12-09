package dev.astralrecord.server.shared.hud;

import net.kyori.adventure.title.Title;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;

/**
 * タイトルで画面全体を描くパネル（キー操作メニュー）と、他の機能のタイトル表示を調停する。
 * 他の機能はタイトルを出す直前に {@link #before(Player, Title.Times)} を呼ぶ。開いているパネルを先に閉じ、
 * その表示が終わるまではパネルを開かない（呼び出し側はチェスト画面で開く）。
 * パネルを閉じるときの消去が、後から出したタイトルを消さないようにするため、順序は必ず「閉じる → 出す」にする。
 */
public final class TitleYield {
    private static final Tag<Runnable> HOLDER = Tag.Transient("astralrecord.title_holder");
    private static final Tag<Long> BUSY_UNTIL = Tag.Transient("astralrecord.title_busy_until");
    /** Adventure が時間を省略したタイトルに使う既定の表示時間（0.5 + 3.5 + 1 秒）。 */
    private static final int DEFAULT_TICKS = 100;

    private TitleYield() {}

    /** タイトルでパネルを描く間、他の機能のタイトルが出るときに閉じる処理を登録する。 */
    public static void hold(Player player, Runnable close) {
        player.setTag(HOLDER, close);
    }

    /** {@link #hold(Player, Runnable)} で登録した処理を外す。別の登録に置き換わっていれば何もしない。 */
    public static void release(Player player, Runnable close) {
        if (player.getTag(HOLDER) == close) player.removeTag(HOLDER);
    }

    /** 他の機能がタイトルを出す直前に呼ぶ。 */
    public static void before(Player player, Title.Times times) {
        before(player, times == null ? DEFAULT_TICKS : ticks(times));
    }

    /** 他の機能がタイトルを出す直前に呼ぶ。続けて送るコマがある場合は、その表示が終わるまでの tick 数を渡す。 */
    public static void before(Player player, int ticks) {
        long until = player.getAliveTicks() + Math.max(0, ticks);
        Long current = player.getTag(BUSY_UNTIL);
        if (current == null || current < until) player.setTag(BUSY_UNTIL, until);
        var close = player.getTag(HOLDER);
        if (close != null) {
            player.removeTag(HOLDER);
            close.run();
        }
    }

    /** @return パネルがタイトルの表示を持っている間 true。他の機能は、この間はタイトルを消さない */
    public static boolean holding(Player player) {
        return player.hasTag(HOLDER);
    }

    /** @return 他の機能のタイトルが表示中で、パネルを開かない間 true */
    public static boolean busy(Player player) {
        Long until = player.getTag(BUSY_UNTIL);
        return until != null && player.getAliveTicks() < until;
    }

    private static int ticks(Title.Times times) {
        long millis = times.fadeIn().toMillis() + times.stay().toMillis() + times.fadeOut().toMillis();
        return (int) Math.min(Integer.MAX_VALUE, (millis + 49) / 50);
    }
}
