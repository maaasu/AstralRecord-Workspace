import type { JsonValue } from '../types/editor'
import type { DesignCheckpoint, DesignPreset, ProgressionDesignCatalog } from '../types/progressionDesign'
import { valueAtPointer } from './masterDataNavigation'
import { equipmentRestriction, objectValue, setDesignValue } from './progressionDesign'

export interface AccountCheckpointLocation { pointer: string; level: number }
export type AccountSkillList = 'skills' | 'passives'
export type AccountSkillTarget = { list: AccountSkillList; slot: number } | { list: 'learnedSkills'; skillId: string }

const skillLists = ['skills', 'passives'] as const

export function accountPermittedSkillIds(catalog: ProgressionDesignCatalog, preset: DesignPreset, checkpoint: DesignCheckpoint) {
  const selectedClass = catalog.classes.find(entry => entry.id === preset.classId)
  if (!selectedClass?.usableSkillIds) return undefined
  const learned = new Set(checkpoint.nodes ?? [])
  const bookId = checkpoint.equipment.find(entry => entry.slot === 'SKILLBOOK')?.itemId
  const book = catalog.items.find(item => item.id === bookId && item.compatibleSlots.includes('SKILLBOOK'))
  const bookSkills = book && !equipmentRestriction(book, 'SKILLBOOK', preset, checkpoint, catalog) ? book.usableSkillIds ?? [] : []
  return new Set([...selectedClass.usableSkillIds, ...(catalog.nodes ?? []).filter(node => learned.has(node.id)).flatMap(node => node.skillIds ?? []), ...bookSkills])
}

/** Invalid large slot numbers must remain removable without allocating their preceding slots. */
export function accountSigilSlots(unlocked: number, assigned: readonly number[]) {
  const limit = 24
  return { limited: unlocked > limit, slots: [...new Set([
    ...Array.from({ length: Math.max(0, Math.min(limit, unlocked)) }, (_, index) => index + 1), ...assigned,
  ])].sort((a, b) => a - b) }
}

function checkpointPath(content: JsonValue, checkpoint: AccountCheckpointLocation, field: string) {
  if (objectValue(valueAtPointer(content, checkpoint.pointer)).level !== checkpoint.level) throw new Error('レベル段階が変わっています。図の更新を待って選び直してください。')
  return `${checkpoint.pointer}/${field}`
}

function list(content: JsonValue, path: string) {
  const value = valueAtPointer(content, path)
  if (value !== undefined && !Array.isArray(value)) throw new Error('一覧の構造が変わっています。詳細編集で確認してください。')
  return (value ?? []) as JsonValue[]
}

export function setAccountClassLevel(content: JsonValue, checkpoint: AccountCheckpointLocation, level: number) {
  if (!Number.isSafeInteger(level) || level < 1 || level > 2147483647) throw new Error('職業レベルは1以上の整数を指定してください。')
  return setDesignValue(content, checkpointPath(content, checkpoint, 'classLevel'), level)
}

export function setAccountCompletedGuide(content: JsonValue, checkpoint: AccountCheckpointLocation, guideId: string, present: boolean) {
  const path = checkpointPath(content, checkpoint, 'completedGuideIds')
  const current = list(content, path)
  if (current.includes(guideId) === present) return content
  return setDesignValue(content, path, present ? [...current, guideId] : current.filter(id => id !== guideId))
}

export function setAccountNode(content: JsonValue, checkpoint: AccountCheckpointLocation, nodeId: number, present: boolean) {
  const path = checkpointPath(content, checkpoint, 'nodes')
  const current = list(content, path)
  if (!Number.isSafeInteger(nodeId) || (present && (nodeId < 1 || nodeId > 2147483647))) throw new Error('有効なノードを選択してください。')
  return setDesignValue(content, path, present ? current.includes(nodeId) ? current : [...current, nodeId] : current.filter(id => id !== nodeId))
}

export function setAccountNodes(content: JsonValue, checkpoint: AccountCheckpointLocation, values: JsonValue[]) {
  const path = checkpointPath(content, checkpoint, 'nodes')
  const current = list(content, path)
  if (values.some(value => !current.includes(value) && (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 1 || value > 2147483647))) {
    throw new Error('有効なノードを選択してください。')
  }
  return setDesignValue(content, path, values)
}

export function setAccountSkill(content: JsonValue, checkpoint: AccountCheckpointLocation, listName: AccountSkillList, slot: number, skillId: string | null) {
  const max = listName === 'skills' ? 8 : 12
  if (!Number.isInteger(slot) || (skillId !== null && (slot < 1 || slot > max))) throw new Error('有効なスキル枠を選択してください。')
  const path = checkpointPath(content, checkpoint, listName)
  const current = list(content, path)
  const index = current.findIndex(entry => objectValue(entry).slot === slot)
  if (!skillId) return setDesignValue(content, path, current.filter((_, i) => i !== index))
  const skill = `skill:${skillId}`
  if (index >= 0 && objectValue(current[index]).skill === skill) return content
  const learnedPath = checkpointPath(content, checkpoint, 'learnedSkills')
  const explicitSkills = valueAtPointer(content, learnedPath) !== undefined
  if (explicitSkills && !list(content, learnedPath).some(entry => objectValue(entry).skill === skill)) throw new Error('習得済みスキルから選択してください。')
  if (current.some(entry => objectValue(entry).skill === skill)) throw new Error('別の枠に同じスキルが設定済みです。')
  const replacement = { slot, skill }
  return setDesignValue(content, path, (index < 0 ? [...current, replacement] : current.map((entry, i) => i === index ? replacement : entry))
    .sort((a, b) => Number(objectValue(a).slot) - Number(objectValue(b).slot)))
}

export function convertAccountLearnedSkills(content: JsonValue, checkpoint: AccountCheckpointLocation, bindFreeSkillIds: readonly string[]) {
  const path = checkpointPath(content, checkpoint, 'learnedSkills')
  if (valueAtPointer(content, path) !== undefined) return content
  const bindFree = new Set(bindFreeSkillIds.map(id => `skill:${id}`))
  const learnedSkills = new Map<string, JsonValue>()
  let result = content
  for (const key of skillLists) {
    const slotPath = checkpointPath(content, checkpoint, key)
    if (valueAtPointer(content, slotPath) === undefined) continue
    const slots = list(content, slotPath).flatMap(entry => {
      const { skill, skillLevel, sigils, ...binding } = objectValue(entry)
      if (typeof skill !== 'string' || learnedSkills.has(skill)) throw new Error('重複または不明なスキルを詳細編集で修正してください。')
      learnedSkills.set(skill, { skill, ...(skillLevel !== undefined && { skillLevel }), ...(sigils !== undefined && { sigils }) })
      return bindFree.has(skill) ? [] : [{ ...binding, skill }]
    })
    result = setDesignValue(result, slotPath, slots)
  }
  for (const skill of bindFree) if (!learnedSkills.has(skill)) learnedSkills.set(skill, { skill })
  return setDesignValue(result, path, [...learnedSkills.values()])
}

export function setAccountLearnedSkill(content: JsonValue, checkpoint: AccountCheckpointLocation, skillId: string, present: boolean) {
  const path = checkpointPath(content, checkpoint, 'learnedSkills')
  if (valueAtPointer(content, path) === undefined) throw new Error('先に習得済みスキルを個別設定に切り替えてください。')
  const current = list(content, path)
  const skill = `skill:${skillId}`
  if (current.some(entry => objectValue(entry).skill === skill) === present) return content
  if (!present && skillLists.some(key => list(content, checkpointPath(content, checkpoint, key)).some(entry => objectValue(entry).skill === skill))) {
    throw new Error('先にスキルを設定している枠から外してください。')
  }
  return setDesignValue(content, path, present ? [...current, { skill }] : current.filter(entry => objectValue(entry).skill !== skill))
}

export function setAccountSigil(content: JsonValue, checkpoint: AccountCheckpointLocation, target: AccountSkillTarget, sigilSlot: number, itemId: string | null) {
  if (!Number.isInteger(sigilSlot) || (itemId !== null && (sigilSlot < 1 || sigilSlot > 2147483647))) throw new Error('有効なシジル枠を選択してください。')
  if (target.list !== 'learnedSkills' && valueAtPointer(content, checkpointPath(content, checkpoint, 'learnedSkills')) !== undefined) {
    throw new Error('シジルは習得済みスキルから設定してください。')
  }
  const path = checkpointPath(content, checkpoint, target.list)
  const current = list(content, path)
  const index = current.findIndex(entry => target.list === 'learnedSkills'
    ? objectValue(entry).skill === `skill:${target.skillId}` : objectValue(entry).slot === target.slot)
  if (index < 0) throw new Error('スキルが変わっています。図の更新を待って選び直してください。')
  const assigned = objectValue(current[index])
  const sigils = list(content, `${path}/${index}/sigils`)
  const sigilIndex = sigils.findIndex(entry => objectValue(entry).slot === sigilSlot)
  const next = itemId ? sigilIndex < 0 ? [...sigils, { slot: sigilSlot, item: `item:${itemId}` }] : sigils.map((entry, i) => i === sigilIndex ? { slot: sigilSlot, item: `item:${itemId}` } : entry)
    : sigils.filter((_, i) => i !== sigilIndex)
  return setDesignValue(content, path, current.map((entry, i) => i === index ? { ...assigned, sigils: next.sort((a, b) => Number(objectValue(a).slot) - Number(objectValue(b).slot)) } : entry))
}
