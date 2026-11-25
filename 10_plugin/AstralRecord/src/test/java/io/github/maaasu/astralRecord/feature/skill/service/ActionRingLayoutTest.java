package io.github.maaasu.astralRecord.feature.skill.service;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ActionRingLayoutTest {
    /** 疎な設定でも保存順を保ち、上・右下・左下への入力が対応する発動先を選ぶ。 */
    @Test
    void sparseBindingsKeepTheirTargets() {
        var bindings = Arrays.asList(null, "first", null, null, "second", null, null, "third");
        var ring = ActionRingLayout.configuredBindings(bindings);
        assertEquals(List.of("first", "second", "third"), ring);
        assertEquals("first", ring.get(ActionRingLayout.focus(0, ring.size(), -1)));
        assertEquals("second", ring.get(ActionRingLayout.focus(Math.toRadians(120), ring.size(), -1)));
        assertEquals("third", ring.get(ActionRingLayout.focus(Math.toRadians(-120), ring.size(), -1)));
    }

    /** すべての設定数で真上から等角度に選択でき、境界を少し越えるまでは直前の選択を保つ。 */
    @Test
    void focusMatchesEvenAnglesAndKeepsBoundaryMargin() {
        for (int count = 2; count <= 8; count++) {
            for (int index = 0; index < count; index++) {
                double degrees = index * 360.0 / count;
                double boundary = degrees + 180.0 / count;
                assertEquals(Math.toRadians(degrees), ActionRingLayout.angle(index, count), 1e-12);
                assertEquals(index, ActionRingLayout.focus(Math.toRadians(degrees - 360), count, -1));
                assertEquals(index, ActionRingLayout.focus(Math.toRadians(boundary + 2), count, index));
                assertEquals((index + 1) % count, ActionRingLayout.focus(Math.toRadians(boundary + 4), count, index));
            }
        }
    }
}
