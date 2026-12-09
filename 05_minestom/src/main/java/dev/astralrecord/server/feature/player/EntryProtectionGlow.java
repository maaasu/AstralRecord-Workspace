package dev.astralrecord.server.feature.player;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minestom.server.MinecraftServer;
import net.minestom.server.color.TeamColor;
import net.minestom.server.entity.Player;
import net.minestom.server.scoreboard.Team;
import net.minestom.server.timer.TaskSchedule;

/**
 * 挑戦中の入室・通常復帰にともなう無敵時間を、黄色の発光で知らせる。
 *
 * <p>発光色はエンティティの発光フラグだけでは指定できないため、Paper 版と同じ名前の黄色チームへ一時的に入れる。
 * 解除時は入る前のチームと発光状態に戻す。無敵時間中に別の部屋へ入った場合は、最後の入場から数え直す。
 */
public final class EntryProtectionGlow {
    private static final String TEAM_NAME = "ar_invulnerable";

    private record Active(long generation, Team previousTeam, boolean previousGlowing) {}

    private final Map<Player, Active> active = new ConcurrentHashMap<>();
    private long generations;

    public void show(Player player, int ticks) {
        if (ticks <= 0 || !player.isOnline()) return;
        long generation;
        synchronized (this) {
            generation = ++generations;
        }
        var team = team();
        var previous = active.get(player);
        active.put(player, previous == null
                ? new Active(generation, player.getTeam(), player.isGlowing())
                : new Active(generation, previous.previousTeam(), previous.previousGlowing()));
        if (player.getTeam() != team) player.setTeam(team);
        if (!player.isGlowing()) player.setGlowing(true);
        // 退出したプレイヤーの記録も消すため、プレイヤー単位ではなくサーバーの予定表で解除する。
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            var current = active.get(player);
            if (current != null && current.generation() == generation) clear(player);
        }).delay(TaskSchedule.tick(ticks)).schedule();
    }

    /** 無敵の発光を止め、入る前のチームと発光状態に戻す。 */
    public void clear(Player player) {
        var previous = active.remove(player);
        if (previous == null) return;
        var team = MinecraftServer.getTeamManager().getTeam(TEAM_NAME);
        if (!player.isOnline()) {
            // Minestom は切断時にチームの所属者を外さない。残すと全員の画面で名前が黄色のままになるため、
            // 同じ名前で再接続して発光中の接続がなければ、名前で所属を外す。
            String name = player.getUsername();
            boolean reconnected = active.keySet().stream()
                    .anyMatch(other -> other != player && other.isOnline() && name.equals(other.getUsername()));
            // 所属していない名前の解除は全員へ送られ、クライアント側で失敗しうるため、所属を確かめてから外す。
            if (team != null && !reconnected && team.getMembers().contains(name)) team.removeMember(name);
            return;
        }
        if (team != null && player.getTeam() == team) player.setTeam(previous.previousTeam());
        if (player.isGlowing() != previous.previousGlowing()) player.setGlowing(previous.previousGlowing());
    }

    private static synchronized Team team() {
        var manager = MinecraftServer.getTeamManager();
        var existing = manager.getTeam(TEAM_NAME);
        if (existing != null) return existing;
        return manager.createBuilder(TEAM_NAME).teamColor(TeamColor.YELLOW).allowFriendlyFire().build();
    }
}
