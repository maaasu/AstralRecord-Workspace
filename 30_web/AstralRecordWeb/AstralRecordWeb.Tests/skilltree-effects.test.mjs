import test from 'node:test';
import assert from 'node:assert/strict';
import { nodeEffects, nodeKind } from '../AstralRecordWeb/wwwroot/js/skilltree-effects.mjs';

const status = (displayName, value, decimalPlaces, suffix) => ({ type: 'status', displayName, value, decimalPlaces, suffix });
const skill = { type: 'skill', displayName: 'スマッシュ' };

test('実行中のツリーは空の表示行を効果定義から補い、閲覧用APIと同じ順序・精度で表示する', () => {
    const node = { displayEffects: [], effects: [skill, status('攻撃力', 1500), status('氷属性耐性', 0.5, 1, '%'),
        status('MP回復', 1.005, 2), { ...status('最大HP', .1), modifierType: 'SCALAR' },
        { ...status('防御力', .0125), modifierType: 'SCALAR' }] };
    const lines = ['攻撃力 +1,500', '氷属性耐性 +0.5%', 'MP回復 +1.01', '最大HP +10%', '防御力 +1.25%', 'スキル習得　スマッシュ'];
    assert.deepEqual(nodeEffects(node), lines);
    assert.deepEqual(nodeEffects({ displayEffects: [...lines.slice(0, -1), '- スマッシュ'] }), lines);
    assert.equal(nodeKind(node), 'skill');
    assert.equal(nodeKind({ displayEffects: ['- スマッシュ'] }), 'skill');
    assert.equal(nodeKind({ displayEffects: lines }), 'skill');
    assert.equal(nodeKind({ nodeId: '1047', effects: [skill] }, '1047'), 'root');
});

test('選択前・選択後・変更案の表示を区別する', () => {
    const node = { statusChoice: { options: [{ status: 'STR', label: '筋力 +1' }, { status: 'VIT', label: '体力 +1' }] } };
    assert.deepEqual(nodeEffects(node), ['解放時に1つ選ぶ: 筋力 +1 / 体力 +1']);
    assert.deepEqual(nodeEffects({ ...node, selectedStatus: 'VIT' }), ['選択: 体力 +1']);
    assert.deepEqual(nodeEffects({ ...node, displayEffects: ['選択: 筋力 +1'] }), ['選択: 筋力 +1']);
    assert.equal(nodeKind(node), 'choice');
});

test('複数の増加と、増減を伴う特殊ノードを区別する', () => {
    const effects = [status('通常攻撃ダメージ増加', .6, 1, '%'), status('シールドブレイク', .35, 2)];
    assert.equal(nodeKind({ effects }), 'status');
    const node = { effects: [...effects, status('攻撃速度', -2, 0, '%')] };
    assert.deepEqual(nodeEffects(node), ['通常攻撃ダメージ増加 +0.6%', 'シールドブレイク +0.35', '攻撃速度 -2%']);
    assert.equal(nodeKind(node), 'keystone');
    assert.equal(nodeKind({ displayEffects: nodeEffects(node) }), 'keystone');
    assert.equal(nodeKind({ tags: ['keystone'] }), 'keystone');
    assert.equal(nodeKind({}), 'other');
});
