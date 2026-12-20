package dev.astralrecord.server.feature.challenge.hud;

import dev.astralrecord.server.feature.challenge.ChallengeCatalog.Definition;
import dev.astralrecord.server.feature.challenge.ChallengeType;
import dev.astralrecord.server.shared.hud.HudGlyphs;
import dev.astralrecord.server.shared.text.MessageCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/** 挑戦の状態をJavaの固定表示と標準サイドバーの共通行へ整形する。 */
public final class ChallengeHud {
    private static final int MAX_ROWS = 8;
    private static final int ROW_WIDTH = 156;
    private static final int LABEL_GAP = 5;
    private static final String SEPARATOR = "、";

    public enum Phase { CONFIRMING, PREPARING, COUNTDOWN, RUNNING, RETURNING }

    public enum Tone { GRAY, WHITE, GOLD, RED }

    public record Participant(String name, boolean waiting) {}

    public record Snapshot(Definition definition, Phase phase, int phaseSeconds, long elapsedSeconds,
                           int deaths, int clearedRooms, int totalRooms, List<Participant> participants,
                           int treasureKeys, int treasureKeysMax, int treasureUnlocked,
                           int eliteKeys, int eliteKeysMax, int eliteUnlocked,
                           int blessingCount, int pendingBlessings) {
        public Snapshot(Definition definition, Phase phase, int phaseSeconds, long elapsedSeconds,
                        int deaths, int clearedRooms, int totalRooms, List<Participant> participants) {
            this(definition, phase, phaseSeconds, elapsedSeconds, deaths, clearedRooms, totalRooms, participants,
                    0, 0, 0, 0, 0, 0, 0, 0);
        }

        public Snapshot(Definition definition, Phase phase, int phaseSeconds, long elapsedSeconds,
                        int deaths, int clearedRooms, int totalRooms, List<Participant> participants,
                        int treasureKeys, int treasureKeysMax, int eliteKeys, int eliteKeysMax, int blessingCount) {
            this(definition, phase, phaseSeconds, elapsedSeconds, deaths, clearedRooms, totalRooms, participants,
                    treasureKeys, treasureKeysMax, 0, eliteKeys, eliteKeysMax, 0, blessingCount, 0);
        }

        public Snapshot(Definition definition, Phase phase, int phaseSeconds, long elapsedSeconds,
                        int deaths, int clearedRooms, int totalRooms, List<Participant> participants,
                        int treasureKeys, int treasureKeysMax, int treasureUnlocked,
                        int eliteKeys, int eliteKeysMax, int eliteUnlocked, int blessingCount) {
            this(definition, phase, phaseSeconds, elapsedSeconds, deaths, clearedRooms, totalRooms, participants,
                    treasureKeys, treasureKeysMax, treasureUnlocked, eliteKeys, eliteKeysMax, eliteUnlocked,
                    blessingCount, 0);
        }

        public Snapshot {
            participants = List.copyOf(participants);
        }
    }

    public record Cell(String label, String value, Tone tone) {}

    public record Row(Cell left, Cell right) {
        public Row(Cell left) {
            this(left, null);
        }
    }

    private ChallengeHud() {}

    public static List<Row> rows(Snapshot view, MessageCatalog messages, String language) {
        if (view == null) return List.of();
        var definition = view.definition();
        boolean boss = definition.type() == ChallengeType.BOSS;
        var rows = new ArrayList<Row>(MAX_ROWS);
        rows.add(text(messages.text(language, boss ? "P_5665" : "P_5666"), Tone.GOLD));
        rows.add(text(plain(definition.name()), Tone.WHITE));
        switch (view.phase()) {
            case CONFIRMING -> {
                long confirmed = view.participants().stream().filter(participant -> !participant.waiting()).count();
                rows.add(new Row(new Cell(messages.text(language, "challenge_hud_confirming"),
                        confirmed + "/" + view.participants().size(), Tone.GOLD)));
            }
            case PREPARING -> rows.add(text(messages.text(language, "challenge_hud_preparing"), Tone.GOLD));
            case COUNTDOWN -> rows.add(new Row(new Cell(messages.text(language, "challenge_hud_countdown"),
                    remaining(view.phaseSeconds()), Tone.GOLD)));
            case RUNNING, RETURNING -> { }
        }

        var deaths = new Cell(messages.text(language, "P_5668"), view.deaths() + "/" + definition.deathLimit(),
                view.deaths() == 0 ? Tone.WHITE : Tone.RED);
        var time = definition.timeLimitSeconds() <= 0 ? null : new Cell(messages.text(language, "P_5667"),
                clock(view.elapsedSeconds()) + "/" + clock(definition.timeLimitSeconds()), Tone.WHITE);
        if (boss) {
            rows.add(time == null ? new Row(deaths) : new Row(time, deaths));
        } else {
            if (view.totalRooms() > 0) {
                rows.add(new Row(new Cell(messages.text(language, "P_5670"),
                        view.clearedRooms() + "/" + view.totalRooms(), Tone.WHITE), deaths));
            } else {
                rows.add(new Row(deaths));
            }
            if (time != null) rows.add(new Row(time));
            if (view.treasureKeysMax() > 0 || view.eliteKeysMax() > 0) {
                Cell treasureCell = treasureStatusCell(view, messages, language);
                Cell eliteCell = eliteStatusCell(view, messages, language);
                if (treasureCell != null && eliteCell != null) {
                    rows.add(new Row(treasureCell, eliteCell));
                } else if (treasureCell != null) {
                    rows.add(new Row(treasureCell));
                } else if (eliteCell != null) {
                    rows.add(new Row(eliteCell));
                }
            }
            if (view.phase() == Phase.RUNNING) {
                if (view.pendingBlessings() > 0) {
                    rows.add(new Row(
                            new Cell("★ " + messages.text(language, "challenge_hud_blessing_pending"),
                                    Integer.toString(view.pendingBlessings()), Tone.RED),
                            view.blessingCount() > 0
                                    ? new Cell("★ " + messages.text(language, "challenge_hud_blessing"),
                                            Integer.toString(view.blessingCount()), Tone.GOLD)
                                    : null));
                } else if (view.blessingCount() > 0) {
                    rows.add(new Row(
                            new Cell(messages.text(language, "P_5672"), null, Tone.GRAY),
                            new Cell("★ " + messages.text(language, "challenge_hud_blessing"),
                                    Integer.toString(view.blessingCount()), Tone.GOLD)));
                } else {
                    rows.add(text(messages.text(language, "P_5672"), Tone.GRAY));
                }
            }
            if (view.phase() == Phase.RETURNING) rows.add(new Row(new Cell(messages.text(language, "P_5671"),
                    remaining(view.phaseSeconds()), Tone.GOLD)));
        }
        addParticipants(rows, view.participants(), messages, language);
        return List.copyOf(rows);
    }

    private static Cell treasureStatusCell(Snapshot view, MessageCatalog messages, String language) {
        return keyRoomStatusCell(view.treasureKeys(), view.treasureKeysMax(), view.treasureUnlocked(),
                "challenge_hud_treasure_room", "★", "☆", Tone.GOLD, messages, language);
    }

    private static Cell eliteStatusCell(Snapshot view, MessageCatalog messages, String language) {
        return keyRoomStatusCell(view.eliteKeys(), view.eliteKeysMax(), view.eliteUnlocked(),
                "challenge_hud_elite_room", "●", "○", Tone.RED, messages, language);
    }

    private static Cell keyRoomStatusCell(int keys, int max, int unlocked, String roomLabelKey,
                                          String activeGlyph, String emptyGlyph, Tone activeTone,
                                          MessageCatalog messages, String language) {
        if (max <= 0) return null;
        String label = messages.text(language, roomLabelKey);
        if (unlocked >= max) {
            return new Cell("★ " + label, messages.text(language, "challenge_hud_unlocked"), Tone.WHITE);
        }
        if (keys > 0) {
            String value = max == 1
                    ? messages.text(language, "challenge_hud_key_held")
                    : messages.format(language, "challenge_hud_key_count", "count", keys)
                            + " (" + unlocked + "/" + max + ")";
            return new Cell(activeGlyph + " " + label, value, activeTone);
        }
        String value = max == 1
                ? messages.text(language, "challenge_hud_key_missing")
                : unlocked + "/" + max;
        return new Cell(emptyGlyph + " " + label, value, Tone.GRAY);
    }

    private record Names(String text, Tone tone, int count) {}

    private static void addParticipants(List<Row> rows, List<Participant> participants,
                                        MessageCatalog messages, String language) {
        if (participants.isEmpty()) return;
        String heading = messages.text(language, "P_5669");
        int firstWidth = ROW_WIDTH - width(heading) - LABEL_GAP;
        int capacity = MAX_ROWS - rows.size();
        var groups = new ArrayList<Names>();
        var current = new StringBuilder();
        Tone currentTone = Tone.WHITE;
        int separatorWidth = width(SEPARATOR);
        int currentWidth = 0;
        int count = 0;
        for (var participant : participants) {
            Tone tone = participant.waiting() ? Tone.GRAY : Tone.WHITE;
            String name = plain(participant.name());
            int nameWidth = width(name);
            if (count > 0 && (tone != currentTone || currentWidth + separatorWidth + nameWidth
                    > (groups.isEmpty() ? firstWidth : ROW_WIDTH))) {
                groups.add(new Names(current.toString(), currentTone, count));
                current.setLength(0);
                currentWidth = 0;
                count = 0;
            }
            if (count > 0) {
                current.append(SEPARATOR);
                currentWidth += separatorWidth;
            }
            current.append(name);
            currentWidth += nameWidth;
            currentTone = tone;
            count++;
        }
        groups.add(new Names(current.toString(), currentTone, count));
        if (groups.size() > capacity) {
            int visible = groups.subList(0, capacity - 1).stream().mapToInt(Names::count).sum();
            groups.subList(capacity - 1, groups.size()).clear();
            groups.add(new Names(messages.format(language, "challenge_hud_more", "count",
                    participants.size() - visible), Tone.GRAY, 0));
        }
        for (int index = 0; index < groups.size(); index++) {
            var names = groups.get(index);
            // 続きの行も同じ欄へ右揃えするため、値だけを渡す。
            rows.add(new Row(new Cell(index == 0 ? heading : "", names.text(), names.tone())));
        }
    }

    private static int width(String text) {
        return HudGlyphs.available() ? HudGlyphs.pixelWidth(text) : text.codePointCount(0, text.length()) * 7;
    }

    private static Row text(String message, Tone tone) {
        return new Row(new Cell(message, null, tone));
    }

    private static String clock(long seconds) {
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private static String remaining(long seconds) {
        return seconds < 60 ? seconds + "s" : clock(seconds);
    }

    private static String plain(String text) {
        return PlainTextComponentSerializer.plainText().serialize(
                LegacyComponentSerializer.legacyAmpersand().deserialize(text.replace('§', '&')));
    }
}
