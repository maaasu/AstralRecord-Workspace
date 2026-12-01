import assert from 'node:assert/strict';
import test from 'node:test';
import { sheetGesture, visibleMapCenter } from '../AstralRecordWeb/wwwroot/js/skilltree-mobile.mjs';

test('the sheet grip distinguishes taps, expansion, collapse and dismissal', () => {
    assert.equal(sheetGesture('small', 0), 'small');
    assert.equal(sheetGesture('small', -35), 'small');
    assert.equal(sheetGesture('small', -36), 'large');
    assert.equal(sheetGesture('large', 36), 'small');
    assert.equal(sheetGesture('small', 36), 'closed');
    assert.equal(sheetGesture('large', 96), 'closed');
});

test('the camera centers in the visible part of the map above an overlay', () => {
    assert.equal(visibleMapCenter(208, 746, 60, 748), 269);
    assert.equal(visibleMapCenter(208, 746, 60, 572), 182);
    assert.equal(visibleMapCenter(-50, 488, 60, 400), 280);
    assert.equal(visibleMapCenter(208, 746, 60, 200), 269);
});
