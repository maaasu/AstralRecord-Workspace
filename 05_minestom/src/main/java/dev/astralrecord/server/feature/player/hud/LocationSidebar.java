package dev.astralrecord.server.feature.player.hud;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.function.Predicate;
import dev.astralrecord.server.shared.gui.BedrockInventoryBridge;
import dev.astralrecord.server.feature.challenge.hud.ChallengeHud;
import dev.astralrecord.server.feature.skill.hud.EquippedSkillHud;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.entity.Player;
import net.minestom.server.scoreboard.Sidebar;

/** 現在地パック表示が使えない接続の、プレイヤー別サイドバー。 */
public final class LocationSidebar {
    private static final int MAX_LINES = 15;
    private Sidebar sidebar;
    private Map<String, Component> shown = Map.of();

    public static boolean clockAvailable(Player player, Predicate<Player> bedrockClockReady) {
        return !BedrockInventoryBridge.isBedrock(player) || bedrockClockReady.test(player);
    }

    public static Map<String, Component> rows(EquippedSkillHud.Location location, EquippedSkillHud.Performance performance) {
        return rows(location, performance, false);
    }

    public static Map<String, Component> rows(EquippedSkillHud.Location location, EquippedSkillHud.Performance performance,
                                       boolean clockReady) {
        return rows(location, performance, clockReady, null);
    }

    public static Map<String, Component> rows(EquippedSkillHud.Location location, EquippedSkillHud.Performance performance,
                                       boolean clockReady, StatusHud.Profile profile) {
        var rows = new LinkedHashMap<String, Component>();
        if (location != null) {
            if (location.world() != null && !location.world().isBlank()) {
                var world = row("ワールド", NamedTextColor.BLUE, location.world(), NamedTextColor.WHITE);
                if (clockReady && location.time() != null)
                    world = world.append(Component.text(" " + location.time(), NamedTextColor.GRAY));
                rows.put("world", world);
            }
            if (location.area() != null && !location.area().isBlank()) {
                rows.put("area", row("エリア", NamedTextColor.GREEN, location.area(), NamedTextColor.WHITE));
                rows.put("area_level", row("エリアレベル", NamedTextColor.GOLD,
                        "Lv." + (location.areaLevel() == null ? 0 : location.areaLevel()), NamedTextColor.GOLD));
            }
        }
        if (performance.showMspt() && Double.isFinite(performance.mspt()) && performance.mspt() >= 0)
            rows.put("mspt", row("MSPT", NamedTextColor.GRAY,
                    String.format(Locale.ROOT, "%.1f", performance.mspt()), msptColor(performance.mspt())));
        if (performance.showPing() && performance.ping() >= 0)
            rows.put("ping", row("PING", NamedTextColor.GRAY, performance.ping() + "ms", pingColor(performance.ping())));
        if (profile != null) addProfile(rows, profile);
        return rows;
    }

    public static Map<String, Component> withChallenge(Map<String, Component> base, List<ChallengeHud.Row> challenge) {
        if (challenge.isEmpty()) return base;
        var rows = new LinkedHashMap<>(base);
        for (String optional : List.of("ping", "mspt", "gold", "class_exp")) {
            if (rows.size() + challenge.size() <= MAX_LINES) break;
            rows.remove(optional);
        }
        for (int index = 0; index < challenge.size(); index++) {
            var source = challenge.get(index);
            var line = challengeCell(source.left());
            if (source.right() != null) line = line.append(Component.text("  ")).append(challengeCell(source.right()));
            rows.put("challenge_" + index, line);
        }
        return rows;
    }

    public static Map<String, Component> withQuest(Map<String, Component> base, Component questTracking) {
        if (questTracking == null || questTracking.equals(Component.empty())) return base;
        var rows = new LinkedHashMap<>(base);
        for (String optional : List.of("ping", "mspt")) {
            if (rows.size() + 1 <= MAX_LINES) break;
            rows.remove(optional);
        }
        if (rows.size() < MAX_LINES) {
            rows.put("quest", questTracking);
        }
        return rows;
    }

    /** サイドバーへ一時バフ・デバフ一覧を追加する。 */
    public static Map<String, Component> withBuffs(Map<String, Component> base, List<EquippedSkillHud.BuffEntry> buffs) {
        if (buffs == null || buffs.isEmpty()) return base;
        var rows = new LinkedHashMap<>(base);
        int desired = Math.min(5, buffs.size());
        for (String optional : List.of("ping", "mspt")) {
            if (rows.size() + desired <= MAX_LINES) break;
            rows.remove(optional);
        }
        int limit = Math.min(desired, Math.max(0, MAX_LINES - rows.size()));
        for (int index = 0; index < limit; index++) {
            var buff = buffs.get(index);
            var tone = buff.negative() ? NamedTextColor.RED : NamedTextColor.GREEN;
            rows.put("buff_" + index, Component.text("◆ ", tone)
                    .append(Component.text(buff.name(), NamedTextColor.WHITE))
                    .append(Component.text(" [" + EquippedSkillHud.formatRemaining(buff.remainingTicks()) + "]",
                            NamedTextColor.YELLOW)));
        }
        return rows;
    }

    private static Component challengeCell(ChallengeHud.Cell cell) {
        var color = switch (cell.tone()) {
            case GRAY -> NamedTextColor.GRAY;
            case WHITE -> NamedTextColor.WHITE;
            case GOLD -> NamedTextColor.GOLD;
            case RED -> NamedTextColor.RED;
        };
        if (cell.value() == null) return Component.text(cell.label(), color);
        if (cell.label().isEmpty()) return Component.text(cell.value(), color);
        return row(cell.label(), NamedTextColor.GRAY, cell.value(), color);
    }

    private static void addProfile(Map<String, Component> rows, StatusHud.Profile profile) {
        rows.put("profile", Component.text("--- ステータス ---", NamedTextColor.DARK_AQUA));
        rows.put("player_level", row("レベル", NamedTextColor.GOLD, "Lv." + profile.level(), NamedTextColor.YELLOW));
        if (profile.className() != null && !profile.className().isBlank()) {
            var name = LegacyComponentSerializer.legacyAmpersand().deserialize(profile.className().replace('§', '&'));
            rows.put("class", Component.text("クラス", NamedTextColor.DARK_AQUA)
                    .append(Component.text(": ", NamedTextColor.GRAY)).append(name)
                    .append(Component.text(" Lv." + profile.classLevel(), NamedTextColor.GRAY)));
        }
        if (profile.classProgressPercent() != null) {
            int percent = Math.clamp(profile.classProgressPercent(), 0, 100);
            int filled = percent / 10;
            rows.put("class_exp", Component.text("EXP [", NamedTextColor.GRAY)
                    .append(Component.text("=".repeat(filled), NamedTextColor.AQUA))
                    .append(Component.text("-".repeat(10 - filled), NamedTextColor.DARK_GRAY))
                    .append(Component.text("] " + percent + "%", NamedTextColor.WHITE)));
        }
        if (profile.gold() != null)
            rows.put("gold", row("Gold", NamedTextColor.GOLD,
                    String.format(Locale.ROOT, "%,d", Math.max(0L, profile.gold())), NamedTextColor.WHITE)
                    .append(Component.text(" G", NamedTextColor.YELLOW, TextDecoration.BOLD)));
        if (profile.skillTreePoints() != null) {
            var points = profile.skillTreePoints();
            rows.put("skill_points", Component.text("CP[" + points.className() + "]", NamedTextColor.AQUA)
                    .append(Component.text(": ", NamedTextColor.GRAY))
                    .append(Component.text(Math.max(0L, points.classPoints()), NamedTextColor.WHITE))
                    .append(Component.text(" / ", NamedTextColor.GRAY))
                    .append(Component.text("PP", NamedTextColor.LIGHT_PURPLE))
                    .append(Component.text(": ", NamedTextColor.GRAY))
                    .append(Component.text(Math.max(0L, points.passivePoints()), NamedTextColor.WHITE)));
        }
    }

    private static NamedTextColor msptColor(double mspt) {
        return mspt <= 25.0 ? NamedTextColor.GREEN : mspt <= 40.0 ? NamedTextColor.YELLOW : NamedTextColor.RED;
    }

    private static NamedTextColor pingColor(int ping) {
        return ping < 50 ? NamedTextColor.GREEN : ping < 100 ? NamedTextColor.YELLOW : NamedTextColor.RED;
    }

    private static Component row(String name, NamedTextColor label, String value, NamedTextColor color) {
        return Component.text(name, label).append(Component.text(": ", NamedTextColor.GRAY))
                .append(Component.text(value, color));
    }

    public void show(Player player, Map<String, Component> lines) {
        if (lines.isEmpty()) { clear(player); return; }
        if (sidebar == null) {
            sidebar = new Sidebar(Component.text("ASTRAL RECORD", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
            render(lines);
            sidebar.addViewer(player);
        } else render(lines);
    }

    private void render(Map<String, Component> lines) {
        for (String id : shown.keySet()) if (!lines.containsKey(id)) sidebar.removeLine(id);
        int score = lines.size();
        for (var row : lines.entrySet()) {
            String id = row.getKey();
            Component content = row.getValue();
            var old = sidebar.getLine(id);
            if (old == null)
                sidebar.createLine(new Sidebar.ScoreboardLine(id, content, score, Sidebar.NumberFormat.blank()));
            else {
                if (!content.equals(shown.get(id))) sidebar.updateLineContent(id, content);
                if (old.getLine() != score) sidebar.updateLineScore(id, score);
            }
            score--;
        }
        shown = new LinkedHashMap<>(lines);
    }

    public void clear(Player player) {
        if (sidebar != null) sidebar.removeViewer(player);
        sidebar = null;
        shown = Map.of();
    }
}
