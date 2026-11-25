package io.github.maaasu.astralRecord.feature.hud.view;

import io.github.maaasu.astralRecord.feature.boss.model.BossChallengeSidebarInfo;
import io.github.maaasu.astralRecord.feature.buff.model.ActiveBuff;
import io.github.maaasu.astralRecord.feature.dungeon.model.DungeonSidebarInfo;
import io.github.maaasu.astralRecord.feature.hud.HudMsgId;
import io.github.maaasu.astralRecord.feature.hud.model.SidebarBuffPageState;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgResource;
import io.github.maaasu.astralRecord.feature.player.PlayerMsgId;
import io.github.maaasu.astralRecord.feature.skill.model.SkillCooldownHudEntry;
import io.github.maaasu.astralRecord.infrastructure.util.ColorCodeUtil;
import io.github.maaasu.astralRecord.shared.challenge.ChallengeWaitingStatus;
import io.github.maaasu.astralRecord.shared.challenge.ParticipantNameLineFormatter;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static io.github.maaasu.astralRecord.feature.hud.view.HudOverlayGlyphs.appendGlyph;
import static io.github.maaasu.astralRecord.feature.hud.view.HudOverlayGlyphs.appendPixel;
import static io.github.maaasu.astralRecord.feature.hud.view.HudOverlayGlyphs.hasInk;

/** Java版の右上へ、現在地・挑戦・効果を表示します。 */
final class LocationHudGlyphs {
    private static final HudOverlayGlyphs.Typeface LEGACY_TEXT = new HudOverlayGlyphs.Typeface(
            Key.key("astralrecord", "location_hud_text"), LocationHudGlyphs::textAdvance);
    private static final Key ICON_FONT = Key.key("astralrecord", "location_hud_icons");
    private static final int WORLD_ICON = 0xEB00;
    private static final int AREA_ICON = 0xEB01;
    private static final int SKILL_ICON = 0xEB02;
    private static final int ICON_WIDTH = BuffHudIcons.ICON_ADVANCE - 1;
    private static final int HEADING_ICON_SPACE = ICON_WIDTH + 2;
    private static final int LEFT = 10;
    private static final int RIGHT = 166;
    private static final int COLUMN_SPLIT = 94;
    private static final int MAX_ROWS = 16;
    private static final int EXPANDED_MAX_ROWS = 32;
    private static final int MAX_CHALLENGE_ROWS = 8;
    private static final int MAX_BUFF_ROWS = 5;
    private static final int SHADOW_ROW_OFFSET = 16;
    private static final int PERFORMANCE_PALETTE_OFFSET = 32;
    private static final int BACKGROUND_MARKER = 128;
    private static final int BACKGROUND_PADDING = 2;
    private static final String PARTICIPANT_SEPARATOR = "、";

    private LocationHudGlyphs() {
    }

    enum Format {
        COMPACT_V4, EXPANDED_V5, PIXEL_V6, PIXEL_ICONS_V7;

        static Format forPack(int version) {
            if ((version == 6 || version == 7) && QuestHudGlyphs.PIXEL_FONT_AVAILABLE) {
                return version == 7 ? PIXEL_ICONS_V7 : PIXEL_V6;
            }
            return version >= 5 ? EXPANDED_V5 : COMPACT_V4;
        }

        private HudOverlayGlyphs.Typeface text() {
            return usesPixelText() ? QuestHudGlyphs.PIXEL_TEXT : LEGACY_TEXT;
        }

        private boolean usesPixelText() {
            return this == PIXEL_V6 || this == PIXEL_ICONS_V7;
        }

        private boolean expanded() {
            return this != COMPACT_V4;
        }
    }

    /**
     * 現在地と該当する挑戦を整形し、空き行数に合わせて効果を一度だけ選びます。
     * @param worldTime ワールド名と並べる時刻。表示しない場合はnull
     */
    static List<Row> layout(@Nullable String world, @Nullable String worldTime, @Nullable String area, int level,
                             @Nullable Performance performance,
                             @Nullable BossChallengeSidebarInfo boss, @Nullable DungeonSidebarInfo dungeon,
                             SidebarBuffPageState pageState, List<ActiveBuff> activeBuffs, boolean showBuffs,
                             BuffHudIcons icons, LocalDateTime now,
                             List<SkillCooldownHudEntry> equippedSkills, Format format) {
        var text = format.text();
        boolean headingIcons = format == Format.PIXEL_ICONS_V7;
        List<Row> rows = locationRows(world, worldTime, area, level, performance, text, headingIcons);
        if (format.expanded() && !equippedSkills.isEmpty()) {
            if (!rows.isEmpty()) rows.add(new Row(List.of(), 0));
            int headingLeft = LEFT + (headingIcons ? HEADING_ICON_SPACE : 0);
            rows.add(new Row(headingIcons ? SKILL_ICON : 0, left(message(HudMsgId.P_5676), headingLeft, RIGHT, Palette.GOLD),
                    right(message(HudMsgId.P_5678), RIGHT - 20, RIGHT, Palette.GRAY)));
            for (SkillCooldownHudEntry skill : equippedSkills.stream().limit(SkillCooldownHudEntry.MAX_ENTRIES).toList()) {
                rows.add(skillRow(skill, text));
            }
        }
        if (boss != null || dungeon != null) {
            rows.addAll(challengeRows(boss, dungeon, text));
        }
        // 複数件の効果には件数・ページ番号を1行確保します。
        int pageSize = Math.max(0, Math.min(MAX_BUFF_ROWS,
                (format.expanded() ? EXPANDED_MAX_ROWS : MAX_ROWS) - rows.size() - 1));
        SidebarBuffPageState.Page page = pageState.select(activeBuffs, showBuffs, pageSize);
        if (!page.buffs().isEmpty()) {
            rows.addAll(effectRows(page, icons, now, text));
        }
        return List.copyOf(rows);
    }

    /** 装備枠を左、CTまたは一般的な使用条件を右へ揃え、長い名前だけを省略します。 */
    private static Row skillRow(SkillCooldownHudEntry skill, HudOverlayGlyphs.Typeface text) {
        String value;
        Palette color;
        if (skill.remainingTicks() > 0) {
            value = cooldownSeconds(skill.remainingTicks());
            color = Palette.YELLOW;
        } else {
            value = switch (skill.state()) {
                case READY -> message(HudMsgId.P_5677);
                case MANA -> PlayerMsgResource.getMessage(PlayerMsgId.P_5895.getId());
                case ENERGY -> PlayerMsgResource.getMessage(PlayerMsgId.P_5896.getId());
                default -> PlayerMsgResource.getMessage(PlayerMsgId.P_5897.getId());
            };
            color = skill.state() == SkillCooldownHudEntry.State.READY ? Palette.PERFORMANCE_GREEN : Palette.RED;
        }
        int valueLeft = RIGHT - text.width(value);
        String slot = skill.slot() == 0 ? message(HudMsgId.P_5679) : skill.slot() + ".";
        return new Row(left(slot, LEFT, LEFT + 20, Palette.GRAY),
                left(skill.name(), LEFT + 20, valueLeft - 5, Palette.WHITE),
                right(value, valueLeft, RIGHT, color));
    }

    /** 端数を切り上げ、CTが残っている間に0.0sを表示しません。 */
    static String cooldownSeconds(long ticks) {
        long tenths = Math.max(0L, ticks) / 2 + Math.max(0L, ticks) % 2;
        return tenths / 10 + "." + tenths % 10 + "s";
    }

    /** 時刻の幅を確保してワールド名を折り返し、エリア・金色のLv・性能情報も右端に揃えます。 */
    private static List<Row> locationRows(@Nullable String world, @Nullable String worldTime, @Nullable String area, int level,
            @Nullable Performance performance, HudOverlayGlyphs.Typeface text, boolean headingIcons) {
        String unknown = message(HudMsgId.P_5673);
        List<Row> rows = new ArrayList<>(5);
        int headingLeft = LEFT + (headingIcons ? HEADING_ICON_SPACE : 0);
        if (world != null) {
            String worldName = ColorCodeUtil.toPlainText(world, unknown).strip();
            int timeLeft = worldTime == null ? RIGHT : RIGHT - text.width(worldTime);
            int worldRight = worldTime == null ? RIGHT : timeLeft - 6;
            int split = text.prefixEnd(worldName, worldRight - headingLeft);
            int icon = headingIcons ? WORLD_ICON : 0;
            Label name = right(worldName.substring(0, split).stripTrailing(), headingLeft, worldRight, Palette.WHITE);
            rows.add(worldTime == null ? new Row(icon, name)
                    : new Row(icon, name, right(worldTime, timeLeft, RIGHT, Palette.SECONDARY)));
            if (split < worldName.length()) {
                String remaining = worldName.substring(split).stripLeading();
                if (headingIcons) {
                    int continuationEnd = text.prefixEnd(remaining, RIGHT - LEFT);
                    if (continuationEnd < remaining.length()) {
                        rows.add(new Row(right(remaining.substring(0, continuationEnd).stripTrailing(), LEFT, RIGHT, Palette.WHITE)));
                        remaining = remaining.substring(continuationEnd).stripLeading();
                    }
                }
                rows.add(new Row(right(remaining, LEFT, RIGHT, Palette.WHITE)));
            }
        }
        if (area != null) {
            String areaName = ColorCodeUtil.toPlainText(area, unknown).strip();
            String levelText = "Lv." + Math.max(0, level);
            int levelLeft = RIGHT - text.width(levelText);
            rows.add(new Row(headingIcons ? AREA_ICON : 0,
                    right(areaName, headingLeft, levelLeft - 6, Palette.SECONDARY),
                    right(levelText, levelLeft, RIGHT, Palette.GOLD)));
        }

        if (performance != null) {
            rows.add(performanceRow(performance, text));
        }
        return rows;
    }

    /** MSPTとPingを、使用するフォントの文字送りで右寄せします。 */
    private static Row performanceRow(Performance performance, HudOverlayGlyphs.Typeface text) {
        String msptLabel = message(HudMsgId.P_5674);
        String msptValue = String.format(Locale.ROOT, "%.1f", performance.mspt());
        String pingLabel = message(HudMsgId.P_5675);
        String pingValue = performance.ping() + "ms";
        if (!performance.showMspt() || !performance.showPing()) {
            boolean mspt = performance.showMspt();
            String label = mspt ? msptLabel : pingLabel;
            String value = mspt ? msptValue : pingValue;
            var status = mspt ? performance.msptStatus() : performance.pingStatus();
            int valueLeft = RIGHT - text.width(value);
            return new Row(right(label, LEFT, valueLeft - 3, Palette.GRAY),
                    right(value, valueLeft, RIGHT, Palette.performanceColor(status)));
        }
        int pingValueLeft = RIGHT - text.width(pingValue);
        int pingLeft = pingValueLeft - 3 - text.width(pingLabel);
        int msptRight = pingLeft - 9;
        int msptValueLeft = Math.max(LEFT + text.width(msptLabel) + 3, msptRight - text.width(msptValue));
        return new Row(right(msptLabel, LEFT, msptValueLeft - 3, Palette.GRAY),
                right(msptValue, msptValueLeft, msptRight, Palette.performanceColor(performance.msptStatus())),
                left(pingLabel, pingLeft, pingValueLeft - 3, Palette.GRAY),
                right(pingValue, pingValueLeft, RIGHT, Palette.performanceColor(performance.pingStatus())));
    }

    /** ボスを優先し、ダンジョンでは部屋進捗や帰還待ちも含めます。 */
    private static List<Row> challengeRows(@Nullable BossChallengeSidebarInfo boss, @Nullable DungeonSidebarInfo dungeon,
            HudOverlayGlyphs.Typeface text) {
        List<Row> rows = new ArrayList<>(MAX_CHALLENGE_ROWS);
        if (boss != null) {
            addChallengeTitle(rows, HudMsgId.P_5665, boss.bossDisplayName());
            addWaitingStatus(rows, boss.waitingStatus());
            rows.add(splitRow(message(HudMsgId.P_5667), clock(boss.elapsedSeconds()) + "/" + clock(boss.timeLimitSeconds()),
                    Palette.WHITE, message(HudMsgId.P_5668), boss.deathCount() + "/" + boss.deathLimit(),
                    boss.deathCount() > 0 ? Palette.RED : Palette.WHITE, text));
            addParticipants(rows, boss.participantNames(), boss.waitingParticipantNames(), text);
        } else if (dungeon != null) {
            addChallengeTitle(rows, HudMsgId.P_5666, dungeon.dungeonDisplayName());
            addWaitingStatus(rows, dungeon.waitingStatus());
            rows.add(splitRow(message(HudMsgId.P_5670), dungeon.clearedRooms() + "/" + dungeon.totalRooms(),
                    Palette.WHITE, message(HudMsgId.P_5668), dungeon.deathCount() + "/" + dungeon.deathLimit(),
                    dungeon.deathCount() > 0 ? Palette.RED : Palette.WHITE, text));
            if (dungeon.timeLimitSeconds() != null) {
                rows.add(pair(message(HudMsgId.P_5667), clock(dungeon.elapsedSeconds()) + "/" + clock(dungeon.timeLimitSeconds()),
                        Palette.WHITE, text));
            }
            if (dungeon.returnRemainingSeconds() >= 0) {
                rows.add(pair(message(HudMsgId.P_5671), PlayerHudView.formatRemaining(dungeon.returnRemainingSeconds()),
                        Palette.GOLD, text));
            } else if (!dungeon.waitingStatus().isVisible()) {
                rows.add(new Row(left(message(HudMsgId.P_5672), LEFT, RIGHT, Palette.GRAY)));
            }
            addParticipants(rows, dungeon.participantNames(), dungeon.waitingParticipantNames(), text);
        }
        return rows;
    }

    /** 挑戦種別と名称を2行に分けます。 */
    private static void addChallengeTitle(List<Row> rows, HudMsgId title, String name) {
        String caption = message(title);
        rows.add(new Row(left(caption, LEFT, RIGHT, Palette.GOLD)));
        rows.add(new Row(left(ColorCodeUtil.toPlainText(name, caption), LEFT, RIGHT, Palette.WHITE)));
    }

    /** 入場準備中にだけ既存の待機案内を追加します。 */
    private static void addWaitingStatus(List<Row> rows, ChallengeWaitingStatus status) {
        if (status.messageId() != null) {
            String text = PlayerMsgResource.getMessage(status.messageId().getId());
            rows.add(new Row(left(text, LEFT, RIGHT, Palette.GOLD)));
        }
    }

    /** 参加者名を字送りで折り返し、未到着者は灰色で表示します。 */
    private static void addParticipants(List<Row> rows, List<String> names, Set<String> waiting,
            HudOverlayGlyphs.Typeface text) {
        String caption = message(HudMsgId.P_5669);
        int labelEnd = LEFT + text.width(caption) + 5;
        List<List<String>> lines = ParticipantNameLineFormatter.wrap(names, MAX_CHALLENGE_ROWS - rows.size(),
                name -> text.width(ColorCodeUtil.toPlainText(name, "")), RIGHT - labelEnd, text.width(PARTICIPANT_SEPARATOR));
        for (int index = 0; index < lines.size(); index++) {
            List<String> namesInRow = lines.get(index);
            List<Label> labels = new ArrayList<>();
            if (index == 0) {
                labels.add(left(caption, LEFT, labelEnd, Palette.GRAY));
            }
            if (namesInRow.size() == 1) {
                String name = namesInRow.getFirst();
                labels.add(right(ColorCodeUtil.toPlainText(name, ""), labelEnd, RIGHT,
                        waiting.contains(name) ? Palette.GRAY : Palette.WHITE));
            } else if (!namesInRow.isEmpty()) {
                int totalWidth = namesInRow.stream().mapToInt(name -> text.width(ColorCodeUtil.toPlainText(name, ""))).sum()
                        + (namesInRow.size() - 1) * text.width(PARTICIPANT_SEPARATOR);
                int x = RIGHT - totalWidth;
                for (int n = 0; n < namesInRow.size(); n++) {
                    String name = namesInRow.get(n);
                    String display = ColorCodeUtil.toPlainText(name, "") + (n + 1 == namesInRow.size() ? "" : PARTICIPANT_SEPARATOR);
                    int next = x + text.width(display);
                    labels.add(left(display, x, next, waiting.contains(name) ? Palette.GRAY : Palette.WHITE));
                    x = next;
                }
            }
            rows.add(new Row(labels, 0));
        }
    }

    /** 期限内の効果をアイコン、名称、残り時間で表示します。 */
    private static List<Row> effectRows(SidebarBuffPageState.Page page, BuffHudIcons icons, LocalDateTime now,
            HudOverlayGlyphs.Typeface text) {
        List<Row> rows = new ArrayList<>();
        if (page.totalCount() > 1) {
            String title = PlayerMsgResource.format(HudMsgId.P_5660.getId(), page.totalCount(), page.pageIndex() + 1, page.pageCount());
            rows.add(new Row(left(ColorCodeUtil.toPlainText(title, ""), LEFT, RIGHT, Palette.SECONDARY)));
        }
        for (ActiveBuff buff : page.buffs()) {
            String name = ColorCodeUtil.toPlainText(buff.getType().getDisplayName(), message(HudMsgId.P_5673));
            String remaining = PlayerHudView.formatRemaining(Math.max(0L, Duration.between(now, buff.getExpiresAt()).toSeconds()));
            int timeLeft = RIGHT - text.width(remaining);
            rows.add(new Row(List.of(left(name, LEFT + 15, timeLeft - 5, buff.getType().isDebuff() ? Palette.RED : Palette.PURPLE),
                    right(remaining, timeLeft, RIGHT, Palette.WHITE)), icons.glyph(buff.getType())));
        }
        return rows;
    }

    /** 画面固定シェーダー用のRGBマーカーを、幅ゼロのActionBar追加要素へ変換します。 */
    static Component render(List<Row> rows, Format format) {
        if (rows.isEmpty()) return Component.empty();
        boolean expanded = format.expanded();
        if (rows.size() > (expanded ? EXPANDED_MAX_ROWS : MAX_ROWS)) {
            throw new IllegalArgumentException("Location HUD row limit exceeded");
        }
        var text = format.text();
        TextComponent.Builder foreground = HudOverlayGlyphs.builder();
        TextComponent.Builder background = format.usesPixelText() ? HudOverlayGlyphs.builder() : null;
        int textMarker = (expanded ? (rows.size() - 1) / 2 : rows.size() - 1) * 8;
        int rowCountFlag = expanded ? ((rows.size() - 1) & 1) * 128 : 0;
        int paletteOffset = expanded ? 64 : PERFORMANCE_PALETTE_OFFSET;
        int shadowOffset = expanded ? 32 : SHADOW_ROW_OFFSET;
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            Row row = rows.get(rowIndex);
            int inkLeft = Integer.MAX_VALUE;
            int inkRight = Integer.MIN_VALUE;
            int encodedIconRow = rowCountFlag + rowIndex;
            if (row.icon() != 0 && !row.inlineIcon()) {
                appendIcon(foreground, row.icon(), LEFT, textMarker, encodedIconRow);
                inkLeft = LEFT;
                inkRight = LEFT + ICON_WIDTH;
            }
            for (Label label : row.labels()) {
                List<Integer> glyphs = text.fit(label.text(), label.right() - label.left());
                int x = label.rightAligned() ? label.right() - text.width(glyphs) : label.left();
                int palette = label.palette().ordinal();
                int encodedRow = rowCountFlag + rowIndex + (palette >= 8 ? paletteOffset : 0);
                text.appendLine(foreground, glyphs, x, encodedRow, textMarker + (palette & 7), shadowOffset);
                if (background != null) {
                    for (int glyph : glyphs) {
                        int advance = text.advances().applyAsInt(glyph);
                        if (hasInk(glyph)) {
                            inkLeft = Math.min(inkLeft, x);
                            // MinecraftのBitmapProviderは字形の右に1pxの字間を加えます。
                            inkRight = Math.max(inkRight, x + advance - 1);
                        }
                        x += advance;
                    }
                }
            }
            if (background != null && inkLeft < inkRight) {
                if (row.inlineIcon()) {
                    inkLeft -= HEADING_ICON_SPACE;
                    appendIcon(foreground, row.icon(), inkLeft, textMarker, encodedIconRow);
                }
                appendBackground(background, rows.size(), rowIndex, inkLeft - BACKGROUND_PADDING,
                        inkRight + BACKGROUND_PADDING);
            }
        }
        Component glyphs = foreground.build();
        return background == null ? glyphs : background.append(glyphs.children()).build();
    }

    private static void appendIcon(TextComponent.Builder result, int glyph, int x, int textMarker, int encodedRow) {
        appendGlyph(result, ICON_FONT, glyph, BuffHudIcons.ICON_ADVANCE,
                textMarker + Palette.ICON.ordinal(), x, encodedRow);
    }

    /** 行の左右端を、シェーダーで展開する2のべき乗幅のタイルに変換します。 */
    private static void appendBackground(TextComponent.Builder result, int rowCount, int rowIndex, int left, int right) {
        int red = BACKGROUND_MARKER + rowCount - 1;
        for (int x = left; x < right;) {
            int tileWidth = Integer.highestOneBit(right - x);
            int widthExponent = Integer.numberOfTrailingZeros(tileWidth);
            appendPixel(result, red, x, rowIndex + (widthExponent << 5));
            x += tileWidth;
        }
    }

    /** 左右の列へラベルと値を並べます。 */
    private static Row splitRow(String labelA, String valueA, Palette colorA, String labelB, String valueB, Palette colorB,
            HudOverlayGlyphs.Typeface text) {
        int leftValue = LEFT + text.width(labelA) + 4;
        int rightLabelWidth = text.width(labelB);
        int latestSplit = RIGHT - rightLabelWidth - 4 - text.width(valueB);
        int split = Math.max(COLUMN_SPLIT, Math.min(leftValue + text.width(valueA) + 5, latestSplit));
        int rightValue = split + rightLabelWidth + 4;
        return new Row(left(labelA, LEFT, leftValue, Palette.GRAY), left(valueA, leftValue, split - 5, colorA),
                left(labelB, split, rightValue, Palette.GRAY), left(valueB, rightValue, RIGHT, colorB));
    }

    /** 1項目を左ラベルと右値へ分けます。 */
    private static Row pair(String label, String value, Palette color, HudOverlayGlyphs.Typeface text) {
        int labelEnd = LEFT + text.width(label) + 5;
        return new Row(left(label, LEFT, labelEnd, Palette.GRAY), right(value, labelEnd, RIGHT, color));
    }

    /** @return 左揃えの文字列 */
    private static Label left(String text, int left, int right, Palette palette) {
        return new Label(text, left, right, palette, false);
    }

    /** @return 右揃えの文字列 */
    private static Label right(String text, int left, int right, Palette palette) {
        return new Label(text, left, right, palette, true);
    }

    /** @return アクションバー字形があればその送り幅、その他は現在地用の送り幅 */
    private static int textAdvance(int codePoint) {
        int gameplayAdvance = JavaProfileHud.gameplayTextAdvance(codePoint);
        return gameplayAdvance != 0 ? gameplayAdvance : ClassNameGlyphs.advance(codePoint, true);
    }

    /** @return 挑戦時間の分:秒表示 */
    private static String clock(long seconds) {
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    /** @return HUDに表示する固定ラベル */
    private static String message(HudMsgId id) {
        return PlayerMsgResource.getMessage(id.getId());
    }

    /** 列挙順は現在地HUDシェーダーのパレット番号と一致させます。 */
    private enum Palette {
        WHITE, GRAY, GOLD, SECONDARY, RED, PURPLE, YELLOW, ICON,
        PERFORMANCE_GREEN, PERFORMANCE_RED, PERFORMANCE_YELLOW;

        /**
         * @param status 性能値の状態色
         * @return 状態色に対応するHUD色
         */
        private static Palette performanceColor(NamedTextColor status) {
            if (status == NamedTextColor.RED) return PERFORMANCE_RED;
            if (status == NamedTextColor.YELLOW) return PERFORMANCE_YELLOW;
            return PERFORMANCE_GREEN;
        }
    }

    record Performance(double mspt, int ping, NamedTextColor msptStatus, NamedTextColor pingStatus,
            boolean showMspt, boolean showPing) {
        Performance(double mspt, int ping, NamedTextColor msptStatus, NamedTextColor pingStatus) {
            this(mspt, ping, msptStatus, pingStatus, true, true);
        }
    }

    record Row(List<Label> labels, int icon, boolean inlineIcon) {
        Row(List<Label> labels, int icon) {
            this(labels, icon, false);
        }

        private Row(int icon, Label... labels) {
            this(List.of(labels), icon, icon != 0);
        }

        private Row(Label... labels) {
            this(List.of(labels), 0);
        }

        Row {
            labels = List.copyOf(labels);
        }
    }

    private record Label(String text, int left, int right, Palette palette, boolean rightAligned) {
    }
}
