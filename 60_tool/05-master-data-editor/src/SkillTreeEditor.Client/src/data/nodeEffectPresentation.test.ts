import { describe, expect, it } from 'vitest'
import { describeNodeCost, describeNodeEffects, nodeSkillIconId, nodeTooltip } from './nodeEffectPresentation'
import type { ClassMasterSummary, NodeMaster, SkillMasterSummary } from '../types/editor'

const node: NodeMaster = {
  $schema: '../schemas/node.v1.schema.json',
  schemaVersion: 1,
  nodeId: '1000',
  name: '&d旅立ちの記録',
  icon: 'NETHER_STAR',
  tags: [],
  pointType: 'PP',
  pointCost: 1,
  effects: [
    { type: 'status', status: 'CRITICAL_RATE', modifierType: 'FLAT', value: 5 },
    { type: 'status', status: 'MAX_HEALTH', modifierType: 'SCALAR', value: 0.1 },
    { type: 'skill', skillId: 'adventurer_astral_edge' },
  ],
}

const skills: SkillMasterSummary[] = [{
  id: 'adventurer_astral_edge',
  name: '&bアストラルエッジ',
  type: 'SKILL',
}]

const classes: ClassMasterSummary[] = [{
  id: 'adventurer',
  name: '&6冒険者',
  parentClassIds: [],
}]

describe('nodeEffectPresentation', () => {
  it('uses an icon only when the node grants a single distinct skill', () => {
    const skill = { type: 'skill', skillId: 'adventurer_astral_edge' }
    expect(nodeSkillIconId(node.effects)).toBe(skill.skillId)
    expect(nodeSkillIconId([...node.effects, skill])).toBe(skill.skillId)
    expect(nodeSkillIconId([...node.effects, { ...skill, skillId: 'adventurer_smash' }])).toBeUndefined()
    expect(nodeSkillIconId([{ type: 'status', status: 'MAX_HEALTH' }])).toBeUndefined()
  })

  it('formats Japanese status values and skill information without changing ids', () => {
    const effects = describeNodeEffects(node, skills)

    expect(effects[0].title).toBe('会心率 +5.0%')
    expect(effects[0].detail).toContain('CRITICAL_RATE')
    expect(effects[1].title).toBe('最大HP +10%')
    expect(effects[2].title).toBe('アストラルエッジ')
    expect(effects[2].detail).toBe('adventurer_astral_edge · SKILL')
    expect(describeNodeCost(node)).toEqual({
      kind: 'pp',
      title: 'PP 1',
      detail: 'PPを1消費',
      searchText: 'PP 1 PP消費 ポイント消費',
    })
    expect(nodeTooltip(node, effects)).toContain('消費: PP 1')
    expect(nodeTooltip(node, effects)).toContain('会心率 +5.0%')
  })

  it('shows status choices together as alternatives', () => {
    const [choice] = describeNodeEffects({
      ...node, effects: [],
      statusChoice: { modifierType: 'FLAT', value: 1, options: [
        { status: 'STRENGTH', icon: 'BLAZE_POWDER' }, { status: 'VITALITY', icon: 'OAK_SAPLING' },
      ] },
    }, [])
    expect(choice.kind).toBe('statusChoice')
    expect(choice.title).toBe('解放時に1つ選ぶ: 筋力 +1 / 体力 +1')
    expect(choice.searchText).toContain('VITALITY')
  })

  it('includes the unlock class in class point cost presentations', () => {
    const classNode: NodeMaster = {
      ...node,
      nodeId: '1001',
      pointType: 'CP',
      pointCost: 1,
      unlockCondition: { classId: 'adventurer' },
    }

    expect(describeNodeCost(classNode, classes)).toEqual({
      kind: 'cp',
      title: 'CP[冒険者] 1',
      detail: 'CP[冒険者]を1消費',
      searchText: 'CP[冒険者] 1 CP[冒険者]消費 ポイント消費 adventurer 冒険者 クラス条件 unlockCondition',
    })
    expect(nodeTooltip(classNode, [], classes)).toContain('消費: CP[冒険者] 1')
  })
})
