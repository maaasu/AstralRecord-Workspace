package io.github.maaasu.astralRecord.feature.skill.service;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class ActionRingAimTest {
    private final ActionRingAim aim = ActionRingAim.from(new Vector(0, 0, 1));

    /** 確定直前の視線で、中央から選び、選んだ枠を変え、中央に戻れます。 */
    @Test
    void currentAimReplacesPreviousFocusForDifferentSlotCounts() {
        for (int count : new int[] {2, 3, 8}) {
            Vector top = direction(7, 0);
            double lastSlotAngle = Math.toDegrees(ActionRingLayout.angle(count - 1, count));
            assertEquals(0, aim.focus(top, count, -1));
            assertEquals(count - 1, aim.focus(direction(7, lastSlotAngle), count, 0));
            assertEquals(-1, aim.focus(aim.normal(), count, count - 1));
        }
    }

    /** 中央付近と枠境界でわずかに視線を振っても強調枠が切り替わりません。 */
    @Test
    void smallMovementsKeepFocusStable() {
        for (int count : new int[] {2, 3, 8}) {
            assertEquals(-1, aim.focus(direction(3.5, 0), count, -1));
            assertEquals(0, aim.focus(direction(4.1, 0), count, -1));
            assertEquals(0, aim.focus(direction(3.5, 0), count, 0));
            assertEquals(-1, aim.focus(direction(2.9, 0), count, 0));
            double boundary = 180.0 / count;
            assertEquals(0, aim.focus(direction(7, boundary + 2), count, 0));
            assertEquals(1, aim.focus(direction(7, boundary + 4), count, 0));
            assertEquals(1, aim.focus(direction(7, boundary - 2), count, 1));
            assertEquals(0, aim.focus(direction(7, boundary - 4), count, 1));
        }
    }

    /** 大きな振り向きでも通常の追従と同じ計算で枠が決まり、試算は元の基準を変更しません。 */
    @Test
    void previewForAnOppositeViewKeepsTheOriginalBasis() {
        Vector opposite = new Vector(0, 0, -1);
        ActionRingAim preview = aim.follow(opposite, 0.50D);
        assertEquals(new Vector(0, 0, 1), aim.normal());
        assertNotEquals(aim, preview);
        assertNotEquals(-1, preview.focus(opposite, 8, -1));
        assertEquals(preview, aim.follow(opposite, 0.50D));
        assertSame(aim, aim.follow(direction(7, 0), 0.50D));
    }

    /** 空振りの実行直前にさらに視点が動いても、クリックと同じ tick の枠で確定します。 */
    @Test
    void deferredConfirmationUsesFocusFromTheClickTick() {
        for (int count : new int[] {2, 3, 8}) {
            var click = new SkillActionRingService.SelectionClick();
            int focusAtTickEnd = aim.focus(direction(7, 0), count, -1);
            int focusAtExecution = aim.focus(direction(7, 360.0 / count), count, -1);
            assertEquals(1, focusAtExecution);
            click.captureFocus(focusAtTickEnd);
            assertEquals(0, click.focusOr(() -> focusAtExecution));
        }
    }

    /** 終端で中央を向いた入力は、後で視点を動かしても確定しません。 */
    @Test
    void onlyMissingTickEndFallsBackToTheCurrentView() {
        var click = new SkillActionRingService.SelectionClick();
        assertEquals(1, click.focusOr(() -> 1));
        click.captureFocus(-1);
        assertEquals(-1, click.focusOr(() -> 1));
    }

    /** 開いた方向から指定角度だけ傾けた、画面内角度に対応する視線を返します。 */
    private Vector direction(double tiltDegrees, double clockDegrees) {
        double tilt = Math.toRadians(tiltDegrees);
        double clock = Math.toRadians(clockDegrees);
        return aim.normal().clone().multiply(Math.cos(tilt))
            .add(aim.right().clone().multiply(Math.sin(tilt) * Math.sin(clock)))
            .add(aim.up().clone().multiply(Math.sin(tilt) * Math.cos(clock)));
    }
}
