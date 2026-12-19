import type { JsonObject, JsonValue } from '../types/editor'
import { isSkillDirectory } from './masterDataFilters'
import { masterFieldTitle } from './masterDataPresentation'
import { masterStatusLabel, masterValueLabel } from './masterValuePresentation'
import { stripMinecraftFormatting } from '../utils/minecraft'

export const isSkillMaster = (path: string | undefined) => Boolean(path && isSkillDirectory(path))

export type SkillParamUnit = 'ratio' | 'percent' | 'ticks' | 'meters' | 'count' | 'multiplier' | 'degrees' | 'number' | 'text'

export interface SkillParamInfo {
  label: string
  unit: SkillParamUnit
  isDamageMultiplier?: boolean
}

const knownParamInfo: Readonly<Record<string, SkillParamInfo>> = {
  damageRatio: { label: 'ダメージ倍率', unit: 'ratio', isDamageMultiplier: true },
  damageRatios: { label: 'ダメージ倍率', unit: 'ratio', isDamageMultiplier: true },
  chainDamageRatio: { label: '連鎖ダメージ倍率', unit: 'ratio', isDamageMultiplier: true },
  power: { label: '威力倍率', unit: 'ratio', isDamageMultiplier: true },
  followupRatio: { label: '追撃倍率', unit: 'ratio', isDamageMultiplier: true },
  markDamageRatio: { label: '印1層あたり倍率', unit: 'ratio', isDamageMultiplier: true },
  markBonusRatio: { label: '印加算倍率', unit: 'ratio', isDamageMultiplier: true },
  phantomDamageRatio: { label: '幻影倍率', unit: 'ratio', isDamageMultiplier: true },
  comboBonusRatio: { label: '連携加算倍率', unit: 'ratio', isDamageMultiplier: true },
  conditionBonusRatio: { label: '状態異常特効倍率', unit: 'ratio', isDamageMultiplier: true },
  burningMultiplier: { label: '燃焼特効倍率', unit: 'multiplier', isDamageMultiplier: true },
  incomingMultiplier: { label: '被ダメージ倍率', unit: 'ratio', isDamageMultiplier: true },
  outgoingMultiplier: { label: '与ダメージ倍率', unit: 'ratio', isDamageMultiplier: true },
  inheritedSkillDamageMultiplier: { label: '継承スキル倍率', unit: 'ratio', isDamageMultiplier: true },
  normalAttackDamageMultiplier: { label: '通常攻撃倍率', unit: 'ratio', isDamageMultiplier: true },
  healPercent: { label: '回復割合', unit: 'percent' },
  healHpRatio: { label: '最大HP回復割合', unit: 'ratio' },
  healAmount: { label: '固定回復量', unit: 'number' },
  energyRecoveryRatio: { label: 'ENG回復割合', unit: 'ratio' },
  energyRecoveryAmount: { label: 'ENG回復量', unit: 'number' },
  manaRegenBonus: { label: 'MP自然回復加算', unit: 'number' },
  levelFiveRequiredManaRatio: { label: 'Lv5必要MP割合', unit: 'ratio' },
  range: { label: '射程', unit: 'meters' },
  targetRange: { label: '対象射程', unit: 'meters' },
  placementRange: { label: '設置射程', unit: 'meters' },
  activationRange: { label: '発動距離', unit: 'meters' },
  hitRange: { label: '攻撃射程', unit: 'meters' },
  radius: { label: '効果半径', unit: 'meters' },
  hitRadius: { label: '当たり判定半径', unit: 'meters' },
  projectileHitRadius: { label: '弾の判定半径', unit: 'meters' },
  openingHitRadius: { label: '初弾判定半径', unit: 'meters' },
  rainHitRadius: { label: '雨矢判定半径', unit: 'meters' },
  impactRadius: { label: '着弾範囲半径', unit: 'meters' },
  height: { label: '高さ', unit: 'meters' },
  maxTargets: { label: '最大対象数', unit: 'count' },
  arrowCount: { label: '矢の本数', unit: 'count' },
  shotCount: { label: '射撃回数', unit: 'count' },
  projectileCount: { label: '弾数', unit: 'count' },
  hitCount: { label: 'ヒット数', unit: 'count' },
  maxHits: { label: '最大ヒット数', unit: 'count' },
  hitThreshold: { label: '必要命中数', unit: 'count' },
  durationTicks: { label: '持続時間', unit: 'ticks' },
  pulseTicks: { label: '発動間隔', unit: 'ticks' },
  intervalTicks: { label: '間隔', unit: 'ticks' },
  conditionTicks: { label: '状態異常時間', unit: 'ticks' },
  frozenTicks: { label: '凍結時間', unit: 'ticks' },
  inheritanceDurationTicks: { label: '継承バフ時間', unit: 'ticks' },
  inheritanceConsumptionTicks: { label: '継承消費時間', unit: 'ticks' },
  shotIntervalTicks: { label: '射撃間隔', unit: 'ticks' },
  visualIntervalTicks: { label: '演出間隔', unit: 'ticks' },
  chargeTicks: { label: 'チャージ時間', unit: 'ticks' },
  readyDurationTicks: { label: '準備有効時間', unit: 'ticks' },
  hitIntervalTicks: { label: '蓄積最短間隔', unit: 'ticks' },
  crestDurationTicks: { label: '紋章持続時間', unit: 'ticks' },
  flightTicks: { label: '飛翔時間', unit: 'ticks' },
  chainWindowTicks: { label: '連鎖受付時間', unit: 'ticks' },
  conditionChance: { label: '状態異常付与率', unit: 'percent' },
  burningChance: { label: '燃焼付与率', unit: 'percent' },
  freezeChance: { label: '凍結付与率', unit: 'percent' },
  angle: { label: '角度', unit: 'degrees' },
  spreadAngle: { label: '拡散角度', unit: 'degrees' },
  targetAngle: { label: '対象角度', unit: 'degrees' },
  projectileSpeed: { label: '弾速', unit: 'number' },
  openingSpeed: { label: '初弾速度', unit: 'number' },
  attackType: { label: '攻撃種別', unit: 'text' },
  damageComponents: { label: '属性別ダメージ倍率', unit: 'ratio', isDamageMultiplier: true },
  modifiers: { label: 'パッシブステータス補正', unit: 'number' },
  conditions: { label: '付与状態異常', unit: 'text' },
  inheritanceBuffs: { label: '継承バフ設定', unit: 'text' },
  inheritanceMasteryName: { label: '継承パッシブ名', unit: 'text' },
  inheritanceBuffName: { label: '継承バフ名', unit: 'text' },
  consumeAllCurrentMana: { label: '現在MPを全消費', unit: 'text' },
}

export function inferSkillParamInfo(rawKey: string): SkillParamInfo {
  const baseKey = rawKey.replace(/\[\d+\]$/, '')
  if (Object.hasOwn(knownParamInfo, baseKey)) return knownParamInfo[baseKey]
  const lower = baseKey.toLowerCase()
  if (lower.endsWith('ticks')) return { label: masterFieldTitle(baseKey, undefined), unit: 'ticks' }
  if (lower.endsWith('ratio') || lower.endsWith('ratios')) {
    return { label: masterFieldTitle(baseKey, undefined), unit: 'ratio', isDamageMultiplier: lower.includes('damage') || lower.includes('power') }
  }
  if (lower.endsWith('multiplier')) {
    return { label: masterFieldTitle(baseKey, undefined), unit: 'ratio', isDamageMultiplier: lower.includes('damage') }
  }
  if (lower.endsWith('percent') || lower.endsWith('chance')) return { label: masterFieldTitle(baseKey, undefined), unit: 'percent' }
  if (lower.endsWith('range') || lower.endsWith('radius') || lower.endsWith('distance')) return { label: masterFieldTitle(baseKey, undefined), unit: 'meters' }
  if (lower.endsWith('count') || lower.endsWith('hits') || lower.endsWith('targets')) return { label: masterFieldTitle(baseKey, undefined), unit: 'count' }
  if (lower.endsWith('angle')) return { label: masterFieldTitle(baseKey, undefined), unit: 'degrees' }
  return { label: masterFieldTitle(baseKey, undefined), unit: 'number' }
}

export function skillParamDisplayLabel(rawKey: string): string {
  const match = /^(.+)\[(\d+)\]$/.exec(rawKey)
  if (!match) return inferSkillParamInfo(rawKey).label
  const info = inferSkillParamInfo(match[1])
  return `${info.label} [${Number(match[2]) + 1}]`
}

export function formatSkillNumber(value: number, maxDecimals = 1): string {
  if (!Number.isFinite(value)) return '?'
  const factor = 10 ** maxDecimals
  const rounded = Math.round(value * factor) / factor
  return Object.is(rounded, -0) ? '0' : String(rounded)
}

export function formatSkillTicks(ticks: number): string {
  if (!Number.isFinite(ticks)) return '?'
  if (ticks === 0) return '0秒'
  return `${formatSkillNumber(ticks / 20, 2)}秒`
}

export function formatSkillParamValue(rawKey: string, value: number): string {
  const info = inferSkillParamInfo(rawKey)
  switch (info.unit) {
    case 'ratio': return `${formatSkillNumber(value * 100, 1)}%`
    case 'multiplier': return `×${formatSkillNumber(value, 2)} (${formatSkillNumber(value * 100, 1)}%)`
    case 'percent': return `${formatSkillNumber(value, 1)}%`
    case 'ticks': return `${formatSkillTicks(value)} (${formatSkillNumber(value, 0)}t)`
    case 'meters': return `${formatSkillNumber(value, 2)}m`
    case 'degrees': return `${formatSkillNumber(value, 1)}°`
    default: return formatSkillNumber(value, 2)
  }
}

export function formatSkillDelta(rawKey: string, delta: number): string {
  const sign = delta > 0 ? '+' : ''
  const info = inferSkillParamInfo(rawKey)
  switch (info.unit) {
    case 'ratio': return `${sign}${formatSkillNumber(delta * 100, 1)}%`
    case 'percent': return `${sign}${formatSkillNumber(delta, 1)}%`
    case 'ticks': return `${sign}${formatSkillNumber(delta / 20, 2)}秒`
    case 'meters': return `${sign}${formatSkillNumber(delta, 2)}m`
    case 'degrees': return `${sign}${formatSkillNumber(delta, 1)}°`
    default: return `${sign}${formatSkillNumber(delta, 2)}`
  }
}

export function skillParamUnitHint(rawKey: string, value: JsonValue): string | null {
  if (typeof value !== 'number' || !Number.isFinite(value)) return null
  const info = inferSkillParamInfo(rawKey)
  if (info.unit === 'ratio') return `= ${formatSkillNumber(value * 100, 1)}%`
  if (info.unit === 'ticks') return `= ${formatSkillNumber(value / 20, 2)}秒`
  if (info.unit === 'meters') return `${formatSkillNumber(value, 2)}m`
  if (info.unit === 'percent') return `${formatSkillNumber(value, 1)}%`
  if (info.unit === 'degrees') return `${formatSkillNumber(value, 1)}°`
  return null
}

export interface SkillStatusModifierEntry {
  status: string
  label: string
  type?: string
  value: number
}

export interface SkillLevelSnapshot {
  level: number
  cooldownTicks: number
  resourceCost: number
  manaCost: number
  castTimeTicks: number
  sigilSlots: number | null
  skillDamageIncrease: number
  params: JsonObject
  statusModifiers: Record<string, number>
  deltas: {
    cooldownTicks: number
    resourceCost: number
    castTimeTicks: number
    paramDeltas: Record<string, number>
    statusModifiers: SkillStatusModifierEntry[]
  }
}

export interface SkillHighlightItem {
  key: string
  label: string
  summary: string
  detail?: string
}

export interface SkillAnalysis {
  isPassive: boolean
  passiveBindRequired: boolean
  resourceType: string
  resourceLabel: string
  baseCooldownTicks: number
  baseResourceCost: number
  baseManaCost: number
  baseCastTimeTicks: number
  requiredLevel: number
  maxLevel: number
  sigilSlotsSummary: string
  allowedSigilCount: number
  passiveModifiers: SkillStatusModifierEntry[]
  requiredStatuses: SkillStatusModifierEntry[]
  levels: SkillLevelSnapshot[]
  multiplierHighlights: SkillHighlightItem[]
  statusHighlights: SkillHighlightItem[]
  growthHighlights: SkillHighlightItem[]
  staticHighlights: SkillHighlightItem[]
  hasCooldownGrowth: boolean
  hasCostGrowth: boolean
  hasCastGrowth: boolean
  hasSigilSlots: boolean
  changedParamKeys: string[]
  statusModifierKeys: string[]
}

const asObject = (value: JsonValue | undefined): JsonObject | null =>
  value !== null && typeof value === 'object' && !Array.isArray(value) ? value : null

const asNumber = (value: JsonValue | undefined, fallback = 0): number =>
  typeof value === 'number' && Number.isFinite(value) ? value : fallback

const shortStatusLabel = (status: string): string => {
  const full = masterStatusLabel(status)
  return full.replace(/（[^）]*）$/, '')
}

export function formatStatusModifierValue(value: number, type?: string): string {
  const sign = value > 0 ? '+' : ''
  if (type === 'SCALAR') return `${sign}${formatSkillNumber(value * 100, 1)}%`
  if (type === 'FINAL_SCALAR') return `最終 ${sign}${formatSkillNumber(value * 100, 1)}%`
  return `${sign}${formatSkillNumber(value, 2)}`
}

function resourceShortLabel(resourceType: string): string {
  switch (resourceType.toUpperCase()) {
    case 'ENERGY': return 'ENG'
    case 'GUARD': return 'GUARD'
    default: return 'MP'
  }
}

function readFlatParamNumber(params: JsonObject, key: string): number | undefined {
  const indexed = /^(.+)\[(\d+)\]$/.exec(key)
  if (indexed) {
    const arr = params[indexed[1]]
    const idx = Number(indexed[2])
    if (Array.isArray(arr) && typeof arr[idx] === 'number' && Number.isFinite(arr[idx])) return arr[idx]
    return undefined
  }
  const value = params[key]
  return typeof value === 'number' && Number.isFinite(value) ? value : undefined
}

function applyParamDelta(params: JsonObject, key: string, delta: number) {
  const indexed = /^(.+)\[(\d+)\]$/.exec(key)
  if (indexed) {
    const base = indexed[1]
    const idx = Number(indexed[2])
    const current = params[base]
    if (Array.isArray(current) && typeof current[idx] === 'number') {
      const next = [...current]
      next[idx] = current[idx] + delta
      params[base] = next
    }
    return
  }
  const current = params[key]
  if (typeof current === 'number') params[key] = current + delta
}

const elementLabels: Readonly<Record<string, string>> = {
  NONE: '無属性', FIRE: '火', ICE: '氷', LIGHTNING: '雷',
}

export function analyzeSkill(content: JsonObject): SkillAnalysis {
  const passiveObj = asObject(content.passive)
  const isPassive = passiveObj !== null
  const passiveBindRequired = passiveObj ? passiveObj.bindRequired !== false : false
  const resourceType = typeof content.resourceType === 'string' && content.resourceType.trim() ? content.resourceType.trim().toUpperCase() : 'MANA'
  const resourceLabel = resourceShortLabel(resourceType)
  const baseCooldownTicks = asNumber(content.cooldownTicks, 0)
  const baseResourceCost = asNumber(content.resourceCost, 0)
  const baseManaCost = asNumber(content.manaCost, 0)
  const baseCastTimeTicks = asNumber(content.castTimeTicks, 0)
  const requiredLevel = Math.max(1, Math.round(asNumber(content.requiredLevel, 1)))
  const rawMaxLevel = Math.max(1, Math.round(asNumber(content.maxLevel, 1)))
  const rawLevels = Array.isArray(content.levels) ? content.levels.map(asObject).filter((entry): entry is JsonObject => entry !== null) : []
  const maxDefinedLevel = rawLevels.reduce((max, entry) => Math.max(max, Math.round(asNumber(entry.level, 1))), 1)
  const maxLevel = Math.max(rawMaxLevel, maxDefinedLevel)
  const rawParams = asObject(content.params) ?? {}

  const sigilSlotRows = (Array.isArray(content.sigilSlotsByLevel) ? content.sigilSlotsByLevel : [])
    .map(asObject)
    .filter((entry): entry is JsonObject => entry !== null && typeof entry.level === 'number' && typeof entry.slots === 'number')
    .map(entry => ({ level: Math.round(entry.level as number), slots: Math.round(entry.slots as number) }))
    .sort((a, b) => a.level - b.level)
  const sigilSlotsFor = (lv: number): number | null => {
    let matched: number | null = null
    for (const row of sigilSlotRows) {
      if (row.level <= lv) matched = row.slots
    }
    return matched
  }
  const sigilSlotsSummary = sigilSlotRows.length > 0
    ? sigilSlotRows.map(row => `Lv${row.level}: ${row.slots}枠`).join(' / ')
    : 'なし'
  const allowedSigilCount = Array.isArray(content.allowedSigilIds) ? content.allowedSigilIds.length : 0

  const passiveModifiers: SkillStatusModifierEntry[] = (Array.isArray(rawParams.modifiers) ? rawParams.modifiers : [])
    .map(asObject)
    .filter((entry): entry is JsonObject => entry !== null && typeof entry.status === 'string' && typeof entry.value === 'number')
    .map(entry => ({
      status: entry.status as string,
      label: shortStatusLabel(entry.status as string),
      type: typeof entry.type === 'string' ? entry.type : 'FLAT',
      value: entry.value as number,
    }))

  const requiredStatuses: SkillStatusModifierEntry[] = (Array.isArray(content.requiredStatuses) ? content.requiredStatuses : [])
    .map(asObject)
    .filter((entry): entry is JsonObject => entry !== null && typeof entry.status === 'string' && typeof entry.value === 'number')
    .map(entry => ({
      status: entry.status as string,
      label: shortStatusLabel(entry.status as string),
      value: entry.value as number,
    }))

  const levelEntriesByLevel = new Map<number, JsonObject[]>()
  for (const entry of rawLevels) {
    const lv = Math.round(asNumber(entry.level, 0))
    if (lv < 2) continue
    const list = levelEntriesByLevel.get(lv) ?? []
    list.push(entry)
    levelEntriesByLevel.set(lv, list)
  }

  let cooldownTicks = baseCooldownTicks
  let resourceCost = baseResourceCost
  let castTimeTicks = baseCastTimeTicks
  const runningParams: JsonObject = structuredClone(rawParams)
  const runningStatus: Record<string, number> = {}
  const changedParamKeySet = new Set<string>()
  const statusModifierKeySet = new Set<string>()
  const levels: SkillLevelSnapshot[] = []

  for (let lv = 1; lv <= maxLevel; lv++) {
    let cdDelta = 0
    let costDelta = 0
    let castDelta = 0
    const paramDeltas: Record<string, number> = {}
    const statusDeltas: SkillStatusModifierEntry[] = []

    if (lv >= 2) {
      for (const entry of levelEntriesByLevel.get(lv) ?? []) {
        const dCd = asNumber(entry.cooldownTicksDelta, 0)
        const dCost = asNumber(entry.resourceCostDelta, 0)
        const dCast = asNumber(entry.castTimeTicksDelta, 0)
        cdDelta += dCd
        costDelta += dCost
        castDelta += dCast
        cooldownTicks += dCd
        resourceCost += dCost
        castTimeTicks += dCast

        const pDeltas = asObject(entry.paramDeltas)
        if (pDeltas) {
          for (const [key, rawDelta] of Object.entries(pDeltas)) {
            if (typeof rawDelta !== 'number' || !Number.isFinite(rawDelta) || rawDelta === 0) continue
            paramDeltas[key] = (paramDeltas[key] ?? 0) + rawDelta
            applyParamDelta(runningParams, key, rawDelta)
            changedParamKeySet.add(key)
          }
        }
        if (Array.isArray(entry.statusModifiers)) {
          for (const rawMod of entry.statusModifiers) {
            const mod = asObject(rawMod)
            if (!mod || typeof mod.status !== 'string' || typeof mod.value !== 'number' || !Number.isFinite(mod.value)) continue
            runningStatus[mod.status] = (runningStatus[mod.status] ?? 0) + mod.value
            statusModifierKeySet.add(mod.status)
            statusDeltas.push({
              status: mod.status,
              label: shortStatusLabel(mod.status),
              value: mod.value,
            })
          }
        }
      }
    }

    levels.push({
      level: lv,
      cooldownTicks,
      resourceCost,
      manaCost: baseManaCost,
      castTimeTicks,
      sigilSlots: sigilSlotsFor(lv),
      skillDamageIncrease: runningStatus.SKILL_DAMAGE_INCREASE ?? 0,
      params: structuredClone(runningParams),
      statusModifiers: { ...runningStatus },
      deltas: {
        cooldownTicks: cdDelta,
        resourceCost: costDelta,
        castTimeTicks: castDelta,
        paramDeltas,
        statusModifiers: statusDeltas,
      },
    })
  }

  const first = levels[0]
  const last = levels[levels.length - 1]
  const changedParamKeys = [...changedParamKeySet]
  const statusModifierKeys = [...statusModifierKeySet]
  const hasCooldownGrowth = levels.some(row => row.deltas.cooldownTicks !== 0)
  const hasCostGrowth = levels.some(row => row.deltas.resourceCost !== 0)
  const hasCastGrowth = levels.some(row => row.deltas.castTimeTicks !== 0)

  // 1. 倍率ハイライト
  const multiplierHighlights: SkillHighlightItem[] = []
  const effectiveFactor = 1 + last.skillDamageIncrease / 100
  const handledParams = new Set<string>()

  const addRatioHighlight = (key: string, label: string, lv1Val: number, lvMaxVal: number, applySkillDamageBoost: boolean) => {
    const lvMaxEffective = applySkillDamageBoost ? lvMaxVal * effectiveFactor : lvMaxVal
    const baseText = `${formatSkillNumber(lv1Val * 100, 1)}%`
    if (maxLevel > 1 && Math.abs(lvMaxEffective - lv1Val) > 1e-6) {
      const detailParts: string[] = []
      if (Math.abs(lvMaxVal - lv1Val) > 1e-6) {
        const step = (lvMaxVal - lv1Val) / (maxLevel - 1)
        detailParts.push(`基礎 ${formatSkillDelta(key, lvMaxVal - lv1Val)}（平均 ${formatSkillDelta(key, step)}/Lv）`)
      }
      if (applySkillDamageBoost && last.skillDamageIncrease !== 0) {
        detailParts.push(`スキルダメージ増加 +${formatSkillNumber(last.skillDamageIncrease, 1)}% 反映`)
      }
      multiplierHighlights.push({
        key,
        label,
        summary: `${baseText} → Lv${maxLevel} ${applySkillDamageBoost && last.skillDamageIncrease !== 0 ? '実効 ' : ''}${formatSkillNumber(lvMaxEffective * 100, 1)}%`,
        detail: detailParts.join(' · ') || undefined,
      })
    } else {
      multiplierHighlights.push({ key, label, summary: baseText })
    }
  }

  for (const [key, val] of Object.entries(rawParams)) {
    if (key === 'damageRatios' && Array.isArray(val)) {
      handledParams.add(key)
      val.forEach((entry, index) => {
        if (typeof entry !== 'number' || !Number.isFinite(entry)) return
        const indexedKey = `damageRatios[${index}]`
        const lvMaxVal = readFlatParamNumber(last.params, indexedKey) ?? entry
        addRatioHighlight(indexedKey, `ダメージ倍率 [${index + 1}]`, entry, lvMaxVal, true)
      })
    } else if (key === 'damageComponents' && Array.isArray(val)) {
      handledParams.add(key)
      const parts = val.map(asObject).filter((entry): entry is JsonObject => entry !== null && typeof entry.ratio === 'number')
        .map(entry => {
          const elem = typeof entry.element === 'string' ? (elementLabels[entry.element.toUpperCase()] ?? entry.element) : '無属性'
          return `${elem} ${formatSkillNumber((entry.ratio as number) * 100, 1)}%`
        })
      if (parts.length > 0) {
        multiplierHighlights.push({ key, label: '属性別ダメージ倍率', summary: parts.join(' + ') })
      }
    } else if (typeof val === 'number' && Number.isFinite(val)) {
      const info = inferSkillParamInfo(key)
      if (info.isDamageMultiplier) {
        handledParams.add(key)
        const lvMaxVal = readFlatParamNumber(last.params, key) ?? val
        const appliesBoost = key === 'damageRatio' || key === 'chainDamageRatio' || key === 'power'
        if (info.unit === 'multiplier') {
          multiplierHighlights.push({
            key,
            label: info.label,
            summary: maxLevel > 1 && Math.abs(lvMaxVal - val) > 1e-6
              ? `×${formatSkillNumber(val, 2)} → Lv${maxLevel} ×${formatSkillNumber(lvMaxVal, 2)}`
              : `×${formatSkillNumber(val, 2)}`,
          })
        } else {
          addRatioHighlight(key, info.label, val, lvMaxVal, appliesBoost)
        }
      }
    }
  }

  // 2. ステータス強化ハイライト
  const statusHighlights: SkillHighlightItem[] = []
  for (const mod of passiveModifiers) {
    statusHighlights.push({
      key: `passive:${mod.status}`,
      label: mod.label,
      summary: formatStatusModifierValue(mod.value, mod.type),
      detail: `パッシブ常時補正（${masterValueLabel('modifierType', mod.type ?? 'FLAT').replace(/（[^）]*）$/, '')}）`,
    })
  }
  for (const statusId of statusModifierKeys) {
    const total = last.statusModifiers[statusId] ?? 0
    const perLevelDeltas = levels.slice(1).map(row => row.deltas.statusModifiers.filter(m => m.status === statusId).reduce((sum, m) => sum + m.value, 0))
    const nonZero = perLevelDeltas.filter(d => d !== 0)
    const uniform = nonZero.length === maxLevel - 1 && nonZero.every(d => Math.abs(d - nonZero[0]) < 1e-6)
    statusHighlights.push({
      key: `level:${statusId}`,
      label: shortStatusLabel(statusId),
      summary: `Lv${maxLevel} 合計 ${formatStatusModifierValue(total)}`,
      detail: uniform ? `Lvごとに ${formatStatusModifierValue(nonZero[0])}` : perLevelDeltas.map((d, i) => d !== 0 ? `Lv${i + 2}: ${formatStatusModifierValue(d)}` : '').filter(Boolean).join(' / '),
    })
  }

  // 3. レベル成長ハイライト（倍率以外の変化）
  const growthHighlights: SkillHighlightItem[] = []
  if (hasCooldownGrowth) {
    growthHighlights.push({
      key: 'cooldownTicks',
      label: 'クールダウン',
      summary: `${formatSkillTicks(first.cooldownTicks)} → Lv${maxLevel} ${formatSkillTicks(last.cooldownTicks)}`,
      detail: `${formatSkillDelta('cooldownTicks', last.cooldownTicks - first.cooldownTicks)}`,
    })
  }
  if (hasCostGrowth) {
    growthHighlights.push({
      key: 'resourceCost',
      label: `${resourceLabel}消費`,
      summary: `${formatSkillNumber(first.resourceCost, 1)} → Lv${maxLevel} ${formatSkillNumber(last.resourceCost, 1)}`,
      detail: `${formatSkillDelta('resourceCost', last.resourceCost - first.resourceCost)}`,
    })
  }
  if (hasCastGrowth) {
    growthHighlights.push({
      key: 'castTimeTicks',
      label: '詠唱時間',
      summary: `${formatSkillTicks(first.castTimeTicks)} → Lv${maxLevel} ${formatSkillTicks(last.castTimeTicks)}`,
      detail: `${formatSkillDelta('castTimeTicks', last.castTimeTicks - first.castTimeTicks)}`,
    })
  }
  for (const key of changedParamKeys) {
    const baseKey = key.replace(/\[\d+\]$/, '')
    if (handledParams.has(baseKey)) continue
    const lv1Val = readFlatParamNumber(first.params, key)
    const lvMaxVal = readFlatParamNumber(last.params, key)
    if (lv1Val === undefined || lvMaxVal === undefined) continue
    handledParams.add(baseKey)
    const step = maxLevel > 1 ? (lvMaxVal - lv1Val) / (maxLevel - 1) : 0
    growthHighlights.push({
      key,
      label: skillParamDisplayLabel(key),
      summary: `${formatSkillParamValue(key, lv1Val)} → Lv${maxLevel} ${formatSkillParamValue(key, lvMaxVal)}`,
      detail: maxLevel > 1 ? `合計 ${formatSkillDelta(key, lvMaxVal - lv1Val)}（平均 ${formatSkillDelta(key, step)}/Lv）` : undefined,
    })
  }

  // 4. その他の主要固定パラメータ
  const staticHighlights: SkillHighlightItem[] = []
  for (const [key, val] of Object.entries(rawParams)) {
    if (handledParams.has(key)) continue
    if (typeof val === 'number' && Number.isFinite(val)) {
      const info = inferSkillParamInfo(key)
      staticHighlights.push({
        key,
        label: info.label,
        summary: formatSkillParamValue(key, val),
      })
    }
  }

  return {
    isPassive,
    passiveBindRequired,
    resourceType,
    resourceLabel,
    baseCooldownTicks,
    baseResourceCost,
    baseManaCost,
    baseCastTimeTicks,
    requiredLevel,
    maxLevel,
    sigilSlotsSummary,
    allowedSigilCount,
    passiveModifiers,
    requiredStatuses,
    levels,
    multiplierHighlights,
    statusHighlights,
    growthHighlights,
    staticHighlights,
    hasCooldownGrowth,
    hasCostGrowth,
    hasCastGrowth,
    hasSigilSlots: sigilSlotRows.length > 0,
    changedParamKeys,
    statusModifierKeys,
  }
}

/** Expand {skill.*} placeholders for the given level following docs.skill.YAMLスキーマ定義.md. */
export function renderSkillTemplate(text: string, content: JsonObject, snapshot: SkillLevelSnapshot, maxLevel: number): string {
  const skillName = typeof content.name === 'string' ? stripMinecraftFormatting(content.name) : ''
  const boost = 1 + snapshot.skillDamageIncrease / 100
  const resolveExpr = (expr: string, format?: string): string => {
    const wrapNumber = (value: string) => `&e&l${value}&f`
    const formatNum = (num: number): string => {
      if (format === 'percent') return wrapNumber(formatSkillNumber(num * 100, 1))
      if (format === 'seconds') return wrapNumber(formatSkillNumber(num / 20, 1))
      return wrapNumber(formatSkillNumber(num, 1))
    }
    if (expr === 'name') return skillName
    if (expr === 'level') return wrapNumber(String(snapshot.level))
    if (expr === 'maxLevel') return wrapNumber(String(maxLevel))
    if (expr === 'cooldownTicks') return formatNum(snapshot.cooldownTicks)
    if (expr === 'castTimeTicks') return formatNum(snapshot.castTimeTicks)
    if (expr === 'resourceCost') return formatNum(snapshot.resourceCost)
    if (expr === 'manaCost') return formatNum(snapshot.manaCost)
    if (expr === 'skillDamageIncrease') return wrapNumber(formatSkillNumber(snapshot.skillDamageIncrease, 1))
    if (expr === 'effectiveDamageRatio') {
      const base = readFlatParamNumber(snapshot.params, 'damageRatio')
      return base !== undefined ? formatNum(base * boost) : '?'
    }
    if (expr === 'effectiveChainDamageRatio') {
      const base = readFlatParamNumber(snapshot.params, 'chainDamageRatio')
      return base !== undefined ? formatNum(base * boost) : '?'
    }
    const effArrMatch = /^effectiveDamageRatios(?:\[(\d+)\])?$/.exec(expr)
    if (effArrMatch) {
      const arr = snapshot.params.damageRatios
      if (!Array.isArray(arr)) return '?'
      if (effArrMatch[1] !== undefined) {
        const val = arr[Number(effArrMatch[1])]
        return typeof val === 'number' ? formatNum(val * boost) : '?'
      }
      return arr.filter((v): v is number => typeof v === 'number').map(v => formatNum(v * boost)).join(' / ')
    }
    const indexed = /^(.+)\[(\d+)\]$/.exec(expr)
    if (indexed) {
      const val = readFlatParamNumber(snapshot.params, expr)
      return val !== undefined ? formatNum(val) : '?'
    }
    const raw = snapshot.params[expr]
    if (typeof raw === 'number' && Number.isFinite(raw)) return formatNum(raw)
    if (typeof raw === 'string') return raw
    if (Array.isArray(raw) && raw.every(v => typeof v === 'number')) {
      return raw.map(v => formatNum(v as number)).join(' / ')
    }
    return '?'
  }
  return text.replace(/\{skill\.([a-zA-Z0-9_\[\]]+)(?::([a-zA-Z]+))?\}/g, (_, expr: string, format?: string) => resolveExpr(expr, format))
}
