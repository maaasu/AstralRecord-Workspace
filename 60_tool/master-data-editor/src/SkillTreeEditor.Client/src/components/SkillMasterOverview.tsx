import { useEffect, useMemo, useRef, useState } from 'react'
import type { JsonObject, JsonValue } from '../types/editor'
import type { MasterField, MasterReference } from '../types/masterData'
import type { MasterVisualReferences } from '../state/masterVisualReferences'
import {
  analyzeSkill,
  formatSkillDelta,
  formatSkillNumber,
  formatSkillParamValue,
  formatSkillTicks,
  formatStatusModifierValue,
  inferSkillParamInfo,
  renderSkillTemplate,
  skillParamDisplayLabel,
  skillParamUnitHint,
} from '../data/skillForm'
import { masterFieldTitle } from '../data/masterDataPresentation'
import { masterStatusLabel, masterStatusSuggestions, masterTagSuggestions, masterValueLabel } from '../data/masterValuePresentation'
import { canShowReferenceCollection, visualReferenceCollection } from '../data/masterReferenceCollection'
import { MasterDataForm, fieldForPath, pointerKey } from './MasterDataForm'
import { MasterReferenceCollection } from './MasterReferenceCollection'
import { MaterialIconInput } from './MaterialIconInput'
import { MinecraftText } from './MinecraftText'
import './skillMasterOverview.css'

interface SkillMasterOverviewProps {
  value: JsonObject
  fields: MasterField[]
  references: MasterReference[]
  schema: JsonObject
  visualReferences: MasterVisualReferences
  onChange: (value: JsonObject) => void
  onInvalid?: (path: string, message: string | null, text?: string) => void
  invalidValues?: Record<string, string>
  onNavigate?: (path: string) => void
  navigationDisabled?: boolean
  readOnly?: boolean
  focusRequest?: { path: string } | null
}

const asObject = (value: JsonValue | undefined): JsonObject | null =>
  value !== null && typeof value === 'object' && !Array.isArray(value) ? value : null

const handledTopKeys = new Set([
  'schemaVersion', 'id', 'type', 'implementationId', 'name', 'icon', 'iconTexture',
  'description', 'lore', 'conditionalLore',
  'cooldownTicks', 'cooldownId', 'resourceType', 'resourceCost', 'manaCost', 'castTimeTicks',
  'requiredLevel', 'maxLevel', 'requiredStatuses', 'onCast', 'passive',
  'levels', 'sigilSlotsByLevel', 'allowedSigilIds',
  'learnRequiredItems', 'levelUpRequiredItems',
  'params', 'tags',
])

const resourceOptions = ['MANA', 'ENERGY', 'GUARD'] as const

function parseNumericInput(raw: string, integer: boolean): number | null {
  const trimmed = raw.trim()
  if (!trimmed) return null
  const num = Number(trimmed)
  if (!Number.isFinite(num)) return null
  if (integer && !Number.isInteger(num)) return null
  return num
}

function SkillNumberInput({
  path,
  value,
  integer = false,
  hint,
  onChange,
  onInvalid,
  restoredText,
  ariaLabel,
  placeholder,
}: {
  path: string
  value: number | null
  integer?: boolean
  hint?: string | null
  onChange: (next: number) => void
  onInvalid?: (path: string, message: string | null, text?: string) => void
  restoredText?: string
  ariaLabel?: string
  placeholder?: string
}) {
  const [text, setText] = useState(restoredText ?? (value === null ? '' : String(value)))
  const textRef = useRef(text)
  textRef.current = text
  const prevPath = useRef(path)
  const [error, setError] = useState(() => {
    const initial = restoredText ?? (value === null ? '' : String(value))
    return parseNumericInput(initial, integer) === null ? (integer ? '整数を入力' : '数値を入力') : ''
  })

  useEffect(() => {
    const pathChanged = prevPath.current !== path
    prevPath.current = path
    if (restoredText !== undefined) {
      setText(restoredText)
      const invalid = parseNumericInput(restoredText, integer) === null
      setError(invalid ? (integer ? '整数を入力' : '数値を入力') : '')
      if (invalid) onInvalid?.(path, integer ? '有限の整数を入力してください。' : '有限の数値を入力してください。', restoredText)
      else onInvalid?.(path, null)
      return
    }
    const currentParsed = parseNumericInput(textRef.current, integer)
    if (pathChanged || currentParsed !== value) {
      const nextText = value === null ? '' : String(value)
      setText(nextText)
      const invalid = parseNumericInput(nextText, integer) === null
      setError(invalid ? (integer ? '整数を入力' : '数値を入力') : '')
      if (invalid) onInvalid?.(path, integer ? '有限の整数を入力してください。' : '有限の数値を入力してください。', nextText)
      else onInvalid?.(path, null)
    }
  }, [value, path, integer, onInvalid, restoredText])

  useEffect(() => () => { onInvalid?.(path, null) }, [path, onInvalid])

  return (
    <div className="skill-num-input">
      <div className="skill-num-input-row">
        <input
          type="text"
          inputMode="decimal"
          aria-label={ariaLabel ?? path}
          aria-invalid={Boolean(error)}
          placeholder={placeholder}
          value={text}
          onChange={event => {
            const nextText = event.target.value
            setText(nextText)
            const parsed = parseNumericInput(nextText, integer)
            if (parsed === null) {
              setError(integer ? '整数を入力' : '数値を入力')
              onInvalid?.(path, integer ? '有限の整数を入力してください。' : '有限の数値を入力してください。', nextText)
            } else {
              setError('')
              onInvalid?.(path, null)
              onChange(parsed)
            }
          }}
        />
        {hint && <span className="skill-unit-hint">{hint}</span>}
      </div>
      {error && <small className="error-message">{error}</small>}
    </div>
  )
}

export function SkillMasterOverview({
  value,
  fields,
  references,
  schema,
  visualReferences,
  onChange,
  onInvalid,
  invalidValues,
  onNavigate,
  navigationDisabled,
  readOnly,
  focusRequest,
}: SkillMasterOverviewProps) {
  const analysis = useMemo(() => analyzeSkill(value), [value])
  const [previewLevel, setPreviewLevel] = useState(1)
  const [newParamKey, setNewParamKey] = useState('')
  const [newParamType, setNewParamType] = useState<'number' | 'string' | 'boolean'>('number')
  const [newTag, setNewTag] = useState('')
  const [newDeltaKeys, setNewDeltaKeys] = useState<Record<number, string>>({})

  const effectivePreviewLevel = Math.min(Math.max(1, previewLevel), analysis.maxLevel)
  const previewSnapshot = analysis.levels[effectivePreviewLevel - 1] ?? analysis.levels[0]

  const updateKey = (key: string, next: JsonValue | undefined) => {
    if (next === undefined) {
      const copy = { ...value }
      delete copy[key]
      onChange(copy)
      return
    }
    onChange({ ...value, [key]: next })
  }

  const params = asObject(value.params) ?? {}
  const updateParams = (next: JsonObject) => updateKey('params', next)
  const levels = Array.isArray(value.levels) ? value.levels : []
  const sigilSlots = Array.isArray(value.sigilSlotsByLevel) ? value.sigilSlotsByLevel : []
  const learnItems = Array.isArray(value.learnRequiredItems) ? value.learnRequiredItems : []
  const levelUpItems = Array.isArray(value.levelUpRequiredItems) ? value.levelUpRequiredItems : []
  const allowedSigils = Array.isArray(value.allowedSigilIds) ? value.allowedSigilIds : []
  const tags = Array.isArray(value.tags) ? value.tags.filter((tag): tag is string => typeof tag === 'string') : []
  const loreLines = Array.isArray(value.lore) ? value.lore.filter((line): line is string => typeof line === 'string') : []
  const descriptionText = typeof value.description === 'string' ? value.description : ''
  const passiveObj = asObject(value.passive)
  const onCastObj = asObject(value.onCast)
  const extraKeys = Object.keys(value).filter(key => !handledTopKeys.has(key))

  const learnCollection = visualReferenceCollection(visualReferences.documentPath, '/learnRequiredItems')!
  const levelUpCollection = visualReferenceCollection(visualReferences.documentPath, '/levelUpRequiredItems')!
  const sigilCollection = visualReferenceCollection(visualReferences.documentPath, '/allowedSigilIds')!

  const renderCollectionNumber = (
    fieldPath: string,
    num: number | null,
    kind: 'number' | 'integer',
    change: (next: JsonValue) => void,
  ) => (
    <SkillNumberInput
      path={fieldPath}
      value={num}
      integer={kind === 'integer'}
      onChange={next => change(next)}
      onInvalid={onInvalid}
      restoredText={invalidValues?.[fieldPath]}
    />
  )

  const scalarParamEntries = Object.entries(params).filter(([, v]) =>
    typeof v === 'number' || typeof v === 'string' || typeof v === 'boolean',
  )
  const numericArrayParamEntries = Object.entries(params).filter(([, v]) =>
    Array.isArray(v) && v.length > 0 && v.every(item => typeof item === 'number'),
  ) as [string, number[]][]
  const structuredParamEntries = Object.entries(params).filter(([k, v]) =>
    (v === null || typeof v === 'object') && !numericArrayParamEntries.some(([nk]) => nk === k),
  )

  const candidateDeltaKeys = useMemo(() => {
    const keys: string[] = []
    for (const [key, val] of Object.entries(params)) {
      if (typeof val === 'number') keys.push(key)
      else if (Array.isArray(val) && val.every(v => typeof v === 'number')) {
        val.forEach((_, index) => keys.push(`${key}[${index}]`))
      }
    }
    return keys
  }, [params])

  const costSummary = () => {
    const first = analysis.levels[0]
    const last = analysis.levels[analysis.levels.length - 1]
    const parts: string[] = []
    if (first.resourceCost > 0 || last.resourceCost > 0) {
      parts.push(
        analysis.hasCostGrowth
          ? `${analysis.resourceLabel} ${formatSkillNumber(first.resourceCost, 1)} → ${formatSkillNumber(last.resourceCost, 1)}`
          : `${analysis.resourceLabel} ${formatSkillNumber(first.resourceCost, 1)}`,
      )
    }
    if (analysis.resourceType === 'ENERGY' && analysis.baseManaCost > 0) {
      parts.push(`副MP ${formatSkillNumber(analysis.baseManaCost, 1)}`)
    }
    return parts.length > 0 ? parts.join(' + ') : '消費なし'
  }

  const cooldownSummary = () => {
    const first = analysis.levels[0]
    const last = analysis.levels[analysis.levels.length - 1]
    if (first.cooldownTicks === 0 && last.cooldownTicks === 0) return 'なし'
    return analysis.hasCooldownGrowth
      ? `${formatSkillTicks(first.cooldownTicks)} → ${formatSkillTicks(last.cooldownTicks)}`
      : `${formatSkillTicks(first.cooldownTicks)} (${formatSkillNumber(first.cooldownTicks, 0)}t)`
  }

  const castSummary = () => {
    const first = analysis.levels[0]
    const last = analysis.levels[analysis.levels.length - 1]
    if (first.castTimeTicks === 0 && last.castTimeTicks === 0) return '即時'
    return analysis.hasCastGrowth
      ? `${formatSkillTicks(first.castTimeTicks)} → ${formatSkillTicks(last.castTimeTicks)}`
      : `${formatSkillTicks(first.castTimeTicks)} (${formatSkillNumber(first.castTimeTicks, 0)}t)`
  }

  const addLevelEntry = () => {
    const existingLevels = levels.map(entry => {
      const obj = asObject(entry)
      return typeof obj?.level === 'number' ? Math.round(obj.level) : 0
    })
    const nextLv = Math.max(2, ...existingLevels.map(lv => lv + 1))
    const nextRow: JsonObject = { level: nextLv }
    if (nextLv > analysis.maxLevel) {
      onChange({ ...value, maxLevel: nextLv, levels: [...levels, nextRow] })
    } else {
      updateKey('levels', [...levels, nextRow])
    }
  }

  const updateLevelRow = (index: number, nextRow: JsonObject) => {
    updateKey('levels', levels.map((row, i) => i === index ? nextRow : row))
  }

  const removeLevelRow = (index: number) => {
    updateKey('levels', levels.filter((_, i) => i !== index))
  }

  const showMultiplierCol = analysis.multiplierHighlights.length > 0
  const showStatusCol = analysis.statusModifierKeys.length > 0
  const showChangedParamCol = analysis.changedParamKeys.some(key => !inferSkillParamInfo(key).isDamageMultiplier)

  return (
    <div className="skill-overview">
      {/* 1. 性能サマリーダッシュボード */}
      <section className="skill-card skill-summary-card" aria-label="スキル性能サマリー">
        <header className="skill-card-header">
          <div>
            <h4 tabIndex={-1} data-node-heading data-master-field-path="">性能サマリー</h4>
            <p className="skill-card-subtitle">倍率・ステータス強化・レベル成長の全体像をまとめて確認できます。</p>
          </div>
          <div className="skill-summary-badges">
            <span className={'skill-kind-badge ' + (analysis.isPassive ? 'passive' : 'active')}>
              {analysis.isPassive ? (analysis.passiveBindRequired ? 'パッシブ（バインド必須）' : 'パッシブ（常時有効）') : 'アクティブスキル'}
            </span>
            <span className="skill-meta-badge">必要Lv {analysis.requiredLevel} · 最大Lv {analysis.maxLevel}</span>
          </div>
        </header>

        <dl className="skill-kpi-strip">
          <div><dt>消費リソース</dt><dd>{costSummary()}</dd></div>
          <div><dt>クールダウン</dt><dd>{cooldownSummary()}</dd></div>
          <div><dt>詠唱時間</dt><dd>{castSummary()}</dd></div>
          <div><dt>シジル枠</dt><dd>{analysis.sigilSlotsSummary}{analysis.allowedSigilCount > 0 && <small>（装着可 {analysis.allowedSigilCount}種）</small>}</dd></div>
        </dl>

        <div className="skill-highlight-grid">
          <div className="skill-highlight-box">
            <h5>倍率・ダメージ設定</h5>
            {analysis.multiplierHighlights.length > 0 ? (
              <ul>
                {analysis.multiplierHighlights.map(item => (
                  <li key={item.key}>
                    <span className="skill-hl-label">{item.label}</span>
                    <strong className="skill-hl-value">{item.summary}</strong>
                    {item.detail && <small className="skill-hl-detail">{item.detail}</small>}
                  </li>
                ))}
              </ul>
            ) : <p className="skill-hl-empty">直接のダメージ倍率は未設定です。</p>}
          </div>

          <div className="skill-highlight-box">
            <h5>ステータス強化・補正</h5>
            {analysis.statusHighlights.length > 0 || analysis.requiredStatuses.length > 0 ? (
              <ul>
                {analysis.statusHighlights.map(item => (
                  <li key={item.key}>
                    <span className="skill-hl-label">{item.label}</span>
                    <strong className="skill-hl-value">{item.summary}</strong>
                    {item.detail && <small className="skill-hl-detail">{item.detail}</small>}
                  </li>
                ))}
                {analysis.requiredStatuses.map(req => (
                  <li key={`req:${req.status}`}>
                    <span className="skill-hl-label">発動条件: {req.label}</span>
                    <strong className="skill-hl-value">{formatSkillNumber(req.value, 1)} 以上</strong>
                  </li>
                ))}
              </ul>
            ) : <p className="skill-hl-empty">ステータス補正はありません。</p>}
          </div>

          <div className="skill-highlight-box">
            <h5>レベル成長・主要パラメータ</h5>
            {analysis.growthHighlights.length > 0 || analysis.staticHighlights.length > 0 ? (
              <ul>
                {analysis.growthHighlights.map(item => (
                  <li key={item.key}>
                    <span className="skill-hl-label">{item.label}</span>
                    <strong className="skill-hl-value">{item.summary}</strong>
                    {item.detail && <small className="skill-hl-detail">{item.detail}</small>}
                  </li>
                ))}
                {analysis.staticHighlights.slice(0, 6).map(item => (
                  <li key={item.key} className="skill-hl-static">
                    <span className="skill-hl-label">{item.label}</span>
                    <strong className="skill-hl-value">{item.summary}</strong>
                  </li>
                ))}
              </ul>
            ) : <p className="skill-hl-empty">固有パラメータは未設定です。</p>}
          </div>
        </div>

        {/* レベル別成長テーブル */}
        {analysis.levels.length > 1 && (
          <div className="skill-level-table-wrap">
            <div className="skill-subhead">
              <h5>レベル別スケーリング一覧（Lv.1 〜 Lv.{analysis.maxLevel}）</h5>
              <small>行をクリックすると下の説明文プレビューを該当レベルに切り替えます。</small>
            </div>
            <table className="skill-level-table">
              <thead>
                <tr>
                  <th>Lv</th>
                  {(analysis.baseCooldownTicks > 0 || analysis.hasCooldownGrowth) && <th>CD</th>}
                  {(analysis.baseResourceCost > 0 || analysis.hasCostGrowth || analysis.baseManaCost > 0) && <th>消費</th>}
                  {(analysis.baseCastTimeTicks > 0 || analysis.hasCastGrowth) && <th>詠唱</th>}
                  {analysis.hasSigilSlots && <th>シジル</th>}
                  {showMultiplierCol && <th>倍率（スキルダメ補正反映後）</th>}
                  {showChangedParamCol && <th>成長パラメータ</th>}
                  {showStatusCol && <th>ステータス強化（累計）</th>}
                </tr>
              </thead>
              <tbody>
                {analysis.levels.map(row => {
                  const boost = 1 + row.skillDamageIncrease / 100
                  const multCells: string[] = []
                  for (const [paramKey, paramVal] of Object.entries(row.params)) {
                    if (paramKey === 'damageRatios' && Array.isArray(paramVal)) {
                      paramVal.forEach((v, i) => {
                        if (typeof v === 'number') multCells.push(`[${i + 1}] ${formatSkillNumber(v * boost * 100, 1)}%`)
                      })
                    } else if (paramKey === 'damageComponents' && Array.isArray(paramVal)) {
                      const parts = paramVal.map(asObject).filter((c): c is JsonObject => c !== null && typeof c.ratio === 'number')
                        .map(c => `${formatSkillNumber((c.ratio as number) * boost * 100, 1)}%`)
                      if (parts.length > 0) multCells.push(parts.join(' + '))
                    } else if (typeof paramVal === 'number') {
                      const info = inferSkillParamInfo(paramKey)
                      if (!info.isDamageMultiplier) continue
                      const appliesBoost = paramKey === 'damageRatio' || paramKey === 'power' || paramKey === 'chainDamageRatio'
                      if (info.unit === 'multiplier') multCells.push(`${info.label} ×${formatSkillNumber(paramVal, 2)}`)
                      else multCells.push(`${info.label} ${formatSkillNumber(paramVal * (appliesBoost ? boost : 1) * 100, 1)}%`)
                    }
                  }
                  const paramCells = analysis.changedParamKeys
                    .filter(key => !inferSkillParamInfo(key).isDamageMultiplier)
                    .map(key => {
                      const indexed = /^(.+)\[(\d+)\]$/.exec(key)
                      const val = indexed
                        ? (Array.isArray(row.params[indexed[1]]) ? (row.params[indexed[1]] as JsonValue[])[Number(indexed[2])] : undefined)
                        : row.params[key]
                      if (typeof val !== 'number') return ''
                      const delta = row.deltas.paramDeltas[key]
                      return `${skillParamDisplayLabel(key)} ${formatSkillParamValue(key, val)}${delta ? ` (${formatSkillDelta(key, delta)})` : ''}`
                    })
                    .filter(Boolean)
                  const statusCells = analysis.statusModifierKeys
                    .map(statusId => {
                      const total = row.statusModifiers[statusId] ?? 0
                      if (total === 0) return ''
                      const delta = row.deltas.statusModifiers.filter(m => m.status === statusId).reduce((s, m) => s + m.value, 0)
                      return `${masterStatusLabel(statusId).replace(/（[^）]*）$/, '')} ${formatStatusModifierValue(total)}${delta ? ` (${formatStatusModifierValue(delta)})` : ''}`
                    })
                    .filter(Boolean)

                  return (
                    <tr
                      key={row.level}
                      className={row.level === effectivePreviewLevel ? 'selected' : undefined}
                      onClick={() => setPreviewLevel(row.level)}
                    >
                      <td><strong>Lv.{row.level}</strong></td>
                      {(analysis.baseCooldownTicks > 0 || analysis.hasCooldownGrowth) && (
                        <td>
                          {formatSkillTicks(row.cooldownTicks)}
                          {row.deltas.cooldownTicks !== 0 && <small className="skill-delta"> ({formatSkillDelta('cooldownTicks', row.deltas.cooldownTicks)})</small>}
                        </td>
                      )}
                      {(analysis.baseResourceCost > 0 || analysis.hasCostGrowth || analysis.baseManaCost > 0) && (
                        <td>
                          {row.resourceCost > 0 ? `${analysis.resourceLabel} ${formatSkillNumber(row.resourceCost, 1)}` : '0'}
                          {analysis.resourceType === 'ENERGY' && row.manaCost > 0 && ` + MP ${formatSkillNumber(row.manaCost, 1)}`}
                          {row.deltas.resourceCost !== 0 && <small className="skill-delta"> ({formatSkillDelta('resourceCost', row.deltas.resourceCost)})</small>}
                        </td>
                      )}
                      {(analysis.baseCastTimeTicks > 0 || analysis.hasCastGrowth) && (
                        <td>
                          {row.castTimeTicks === 0 ? '即時' : formatSkillTicks(row.castTimeTicks)}
                          {row.deltas.castTimeTicks !== 0 && <small className="skill-delta"> ({formatSkillDelta('castTimeTicks', row.deltas.castTimeTicks)})</small>}
                        </td>
                      )}
                      {analysis.hasSigilSlots && <td>{row.sigilSlots !== null ? `${row.sigilSlots}枠` : '—'}</td>}
                      {showMultiplierCol && <td>{multCells.join(' / ') || '—'}</td>}
                      {showChangedParamCol && <td>{paramCells.join(' · ') || '—'}</td>}
                      {showStatusCol && <td>{statusCells.join(' · ') || '—'}</td>}
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
        )}

        {/* ゲーム内説明プレビュー */}
        {(descriptionText || loreLines.length > 0) && previewSnapshot && (
          <div className="skill-ingame-preview">
            <div className="skill-subhead">
              <h5>ゲーム内説明プレビュー</h5>
              {analysis.maxLevel > 1 && (
                <div className="skill-preview-levels" role="group" aria-label="プレビューレベル">
                  {analysis.levels.map(row => (
                    <button
                      key={row.level}
                      type="button"
                      className={'button compact ' + (row.level === effectivePreviewLevel ? 'active' : 'subtle')}
                      onClick={() => setPreviewLevel(row.level)}
                    >
                      Lv.{row.level}
                    </button>
                  ))}
                </div>
              )}
            </div>
            <div className="skill-ingame-tooltip">
              {typeof value.name === 'string' && value.name && (
                <div className="skill-tooltip-title">
                  <MinecraftText value={value.name} />
                  <small> Lv.{effectivePreviewLevel}/{analysis.maxLevel}</small>
                </div>
              )}
              {descriptionText && (
                <div><MinecraftText value={renderSkillTemplate(descriptionText, value, previewSnapshot, analysis.maxLevel)} /></div>
              )}
              {loreLines.map((line, index) => (
                <div key={index}><MinecraftText value={renderSkillTemplate(line, value, previewSnapshot, analysis.maxLevel)} /></div>
              ))}
            </div>
          </div>
        )}
      </section>

      {/* 2. 基本情報・コスト・発動設定 */}
      <section className="skill-card" aria-label="基本情報とコスト設定">
        <header className="skill-card-header">
          <h4>基本情報・コスト・発動設定</h4>
        </header>
        <div className="skill-grid skill-grid-basic">
          <label className="skill-field skill-field-span2">
            <span>表示名 <b className="master-required">必須</b></span>
            <input
              aria-label="/name"
              value={typeof value.name === 'string' ? value.name : ''}
              onChange={event => updateKey('name', event.target.value)}
            />
            {typeof value.name === 'string' && value.name && (
              <div className="skill-inline-preview"><MinecraftText value={value.name} /></div>
            )}
          </label>

          <div className="skill-field skill-field-span2">
            <span className="skill-field-label">アイコン素材</span>
            <MaterialIconInput
              value={typeof value.icon === 'string' ? value.icon : ''}
              onChange={next => updateKey('icon', next)}
              ariaLabel="/icon"
              skillId={visualReferences.skillIconId}
              customModelData={visualReferences.customModelData}
              iconTexture={visualReferences.iconTexture}
              iconModel={visualReferences.iconModel}
            />
          </div>

          {(value.icon === 'PLAYER_HEAD' || Object.hasOwn(value, 'iconTexture')) && (
            <label className="skill-field skill-field-span2">
              <span>頭アイコンのテクスチャ（iconTexture · Base64）</span>
              <input
                aria-label="/iconTexture"
                value={typeof value.iconTexture === 'string' ? value.iconTexture : ''}
                placeholder="PLAYER_HEAD 用の Base64 テクスチャ値"
                onChange={event => updateKey('iconTexture', event.target.value || undefined)}
              />
            </label>
          )}

          <label className="skill-field">
            <span>スキルID <b className="master-required">必須</b></span>
            <input aria-label="/id" value={typeof value.id === 'string' ? value.id : ''} onChange={event => updateKey('id', event.target.value)} />
          </label>

          <label className="skill-field">
            <span>実装ID <b className="master-required">必須</b></span>
            <input aria-label="/implementationId" value={typeof value.implementationId === 'string' ? value.implementationId : ''} onChange={event => updateKey('implementationId', event.target.value)} />
          </label>

          <div className="skill-field">
            <span className="skill-field-label">必要レベル</span>
            <SkillNumberInput
              path="/requiredLevel"
              value={typeof value.requiredLevel === 'number' ? value.requiredLevel : 1}
              integer
              onChange={next => updateKey('requiredLevel', next)}
              onInvalid={onInvalid}
              restoredText={invalidValues?.['/requiredLevel']}
            />
          </div>

          <div className="skill-field">
            <span className="skill-field-label">最大レベル</span>
            <SkillNumberInput
              path="/maxLevel"
              value={typeof value.maxLevel === 'number' ? value.maxLevel : 1}
              integer
              onChange={next => updateKey('maxLevel', next)}
              onInvalid={onInvalid}
              restoredText={invalidValues?.['/maxLevel']}
            />
          </div>

          <label className="skill-field">
            <span>消費リソース種別</span>
            <select
              aria-label="/resourceType"
              value={typeof value.resourceType === 'string' ? value.resourceType : 'MANA'}
              onChange={event => updateKey('resourceType', event.target.value)}
            >
              {resourceOptions.map(opt => (
                <option key={opt} value={opt}>{masterValueLabel('resourceType', opt)}</option>
              ))}
            </select>
          </label>

          <div className="skill-field">
            <span className="skill-field-label">消費量</span>
            <SkillNumberInput
              path="/resourceCost"
              value={typeof value.resourceCost === 'number' ? value.resourceCost : 0}
              onChange={next => updateKey('resourceCost', next)}
              onInvalid={onInvalid}
              restoredText={invalidValues?.['/resourceCost']}
            />
          </div>

          {(Object.hasOwn(value, 'manaCost') || analysis.resourceType === 'ENERGY') && (
            <div className="skill-field">
              <span className="skill-field-label">副MP消費量</span>
              <SkillNumberInput
                path="/manaCost"
                value={typeof value.manaCost === 'number' ? value.manaCost : 0}
                onChange={next => updateKey('manaCost', next)}
                onInvalid={onInvalid}
                restoredText={invalidValues?.['/manaCost']}
              />
            </div>
          )}

          <div className="skill-field">
            <span className="skill-field-label">クールダウン (tick)</span>
            <SkillNumberInput
              path="/cooldownTicks"
              value={typeof value.cooldownTicks === 'number' ? value.cooldownTicks : 0}
              integer
              hint={formatSkillTicks(typeof value.cooldownTicks === 'number' ? value.cooldownTicks : 0)}
              onChange={next => updateKey('cooldownTicks', next)}
              onInvalid={onInvalid}
              restoredText={invalidValues?.['/cooldownTicks']}
            />
          </div>

          <div className="skill-field">
            <span className="skill-field-label">詠唱時間 (tick)</span>
            <SkillNumberInput
              path="/castTimeTicks"
              value={typeof value.castTimeTicks === 'number' ? value.castTimeTicks : 0}
              integer
              hint={formatSkillTicks(typeof value.castTimeTicks === 'number' ? value.castTimeTicks : 0)}
              onChange={next => updateKey('castTimeTicks', next)}
              onInvalid={onInvalid}
              restoredText={invalidValues?.['/castTimeTicks']}
            />
          </div>

          {Object.hasOwn(value, 'cooldownId') && (
            <label className="skill-field">
              <span>共有クールダウンID</span>
              <input aria-label="/cooldownId" value={typeof value.cooldownId === 'string' ? value.cooldownId : ''} onChange={event => updateKey('cooldownId', event.target.value)} />
            </label>
          )}

          <label className="skill-field">
            <span>発動時サウンド</span>
            <input
              aria-label="/onCast/sound"
              placeholder="例: entity.arrow.shoot"
              value={typeof onCastObj?.sound === 'string' ? onCastObj.sound : ''}
              onChange={event => {
                const sound = event.target.value
                if (!sound && !onCastObj) return
                if (!sound && onCastObj && Object.keys(onCastObj).every(k => k === 'sound')) {
                  updateKey('onCast', undefined)
                } else {
                  updateKey('onCast', { ...(onCastObj ?? {}), sound })
                }
              }}
            />
          </label>
        </div>

        {/* パッシブ設定 & タグ */}
        <div className="skill-inline-row-group">
          <div className="skill-passive-bar" tabIndex={-1} data-master-field-path="/passive">
            <label className="master-checkbox master-switch">
              <input
                type="checkbox"
                aria-label="パッシブスキル設定"
                checked={passiveObj !== null}
                onChange={event => updateKey('passive', event.target.checked ? { bindRequired: true } : undefined)}
              />
              パッシブスキル
            </label>
            {passiveObj !== null && (
              <label className="master-checkbox master-switch">
                <input
                  type="checkbox"
                  aria-label="/passive/bindRequired"
                  checked={passiveObj.bindRequired !== false}
                  onChange={event => updateKey('passive', { ...passiveObj, bindRequired: event.target.checked })}
                />
                {passiveObj.bindRequired !== false ? 'バインド必須' : '所持のみで常時有効'}
              </label>
            )}
          </div>

          <div className="skill-tags-editor" tabIndex={-1} data-master-field-path="/tags">
            <span className="skill-field-label">スキルタグ</span>
            <div className="skill-tag-chips">
              {tags.map((tag, index) => (
                <span key={`${tag}-${index}`} className="skill-tag-chip">
                  <span>{masterValueLabel('tags', tag)}</span>
                  <button
                    type="button"
                    disabled={navigationDisabled}
                    aria-label={`/tags/${index} を削除`}
                    onClick={() => updateKey('tags', tags.filter((_, i) => i !== index))}
                  >×</button>
                </span>
              ))}
              <select
                aria-label="タグを追加"
                className="skill-tag-add"
                disabled={navigationDisabled}
                value={newTag}
                onChange={event => {
                  const selected = event.target.value
                  if (selected && !tags.includes(selected)) updateKey('tags', [...tags, selected])
                  setNewTag('')
                }}
              >
                <option value="">＋ タグを追加…</option>
                {masterTagSuggestions
                  .filter(entry => !tags.includes(entry.value))
                  .map(entry => <option key={entry.value} value={entry.value}>{entry.label}</option>)}
              </select>
            </div>
          </div>
        </div>

        {Object.hasOwn(value, 'requiredStatuses') && (
          <div className="skill-subpanel">
            <h5 tabIndex={-1} data-master-field-path="/requiredStatuses">発動に必要な能力値</h5>
            <MasterDataForm
              value={value.requiredStatuses ?? []}
              path="/requiredStatuses"
              fields={fields}
              references={references}
              rootSchema={schema}
              onInvalid={onInvalid}
              invalidValues={invalidValues}
              onNavigate={onNavigate}
              navigationDisabled={navigationDisabled}
              focusRequest={focusRequest}
              onChange={next => updateKey('requiredStatuses', next)}
            />
          </div>
        )}
      </section>

      {/* 3. 説明文・条件付き説明文 */}
      <section className="skill-card" aria-label="説明文設定">
        <header className="skill-card-header">
          <h4>説明文（概要・詳細）</h4>
        </header>
        <div className="skill-lore-grid">
          <label className="skill-field">
            <span>概要（description）</span>
            <input
              aria-label="/description"
              value={descriptionText}
              placeholder="&8【概要】 &7..."
              onChange={event => updateKey('description', event.target.value)}
            />
          </label>
          <label className="skill-field">
            <span>詳細説明文（lore · 1行が1要素）</span>
            <textarea
              className="master-multiline-input"
              aria-label="/lore"
              rows={Math.min(10, Math.max(4, loreLines.length + 1))}
              value={loreLines.join('\n')}
              onChange={event => {
                const text = event.target.value.replace(/\r\n?/g, '\n')
                updateKey('lore', text === '' ? [] : text.split('\n'))
              }}
            />
          </label>
        </div>

        {Object.hasOwn(value, 'conditionalLore') && (
          <div className="skill-subpanel">
            <div className="skill-subhead">
              <h5 tabIndex={-1} data-master-field-path="/conditionalLore">条件付き説明文（conditionalLore）</h5>
            </div>
            <MasterDataForm
              value={value.conditionalLore ?? []}
              path="/conditionalLore"
              fields={fields}
              references={references}
              rootSchema={schema}
              onInvalid={onInvalid}
              invalidValues={invalidValues}
              onNavigate={onNavigate}
              navigationDisabled={navigationDisabled}
              focusRequest={focusRequest}
              onChange={next => updateKey('conditionalLore', next)}
            />
          </div>
        )}
      </section>

      {/* 4. 倍率・固有パラメータ */}
      <section className="skill-card" aria-label="倍率と固有パラメータ">
        <header className="skill-card-header">
          <h4 tabIndex={-1} data-master-field-path="/params">倍率・固有パラメータ（params）</h4>
          <small>{Object.keys(params).length} 項目</small>
        </header>

        {numericArrayParamEntries.length > 0 && (
          <div className="skill-array-params">
            {numericArrayParamEntries.map(([key, arr]) => {
              const info = inferSkillParamInfo(key)
              const fieldMeta = fieldForPath(fields, `/params/${pointerKey(key)}`)
              return (
                <div key={key} className="skill-array-param-group">
                  <div className="skill-subhead">
                    <h5 tabIndex={-1} data-master-field-path={`/params/${pointerKey(key)}`}>{masterFieldTitle(key, fieldMeta?.label !== key ? fieldMeta?.label : info.label)} <code>{key}</code></h5>
                    <button
                      type="button"
                      className="button compact subtle"
                      disabled={navigationDisabled}
                      onClick={() => updateParams({ ...params, [key]: [...arr, 0] })}
                    >＋ 要素を追加</button>
                  </div>
                  <div className="skill-array-param-items">
                    {arr.map((num, index) => (
                      <div key={index} className="skill-array-param-cell">
                        <span className="skill-field-label">[{index + 1}]</span>
                        <SkillNumberInput
                          path={`/params/${pointerKey(key)}/${index}`}
                          value={num}
                          hint={skillParamUnitHint(key, num)}
                          onChange={next => updateParams({ ...params, [key]: arr.map((v, i) => i === index ? next : v) })}
                          onInvalid={onInvalid}
                          restoredText={invalidValues?.[`/params/${pointerKey(key)}/${index}`]}
                        />
                        {arr.length > 1 && (
                          <button
                            type="button"
                            className="master-slot-remove"
                            disabled={navigationDisabled}
                            aria-label={`/params/${pointerKey(key)}/${index} を削除`}
                            onClick={() => updateParams({ ...params, [key]: arr.filter((_, i) => i !== index) })}
                          >×</button>
                        )}
                      </div>
                    ))}
                  </div>
                </div>
              )
            })}
          </div>
        )}

        {scalarParamEntries.length > 0 && (
          <div className="skill-grid skill-grid-params">
            {scalarParamEntries.map(([key, paramVal]) => {
              const paramPath = `/params/${pointerKey(key)}`
              const info = inferSkillParamInfo(key)
              const fieldMeta = fieldForPath(fields, paramPath)
              const label = fieldMeta && fieldMeta.label !== key ? fieldMeta.label : info.label
              return (
                <div key={key} className="skill-field skill-param-field">
                  <div className="skill-param-heading">
                    <span className="skill-field-label" title={fieldMeta?.description || undefined}>{label}</span>
                    <code>{key}</code>
                    <button
                      type="button"
                      className="master-slot-remove"
                      disabled={navigationDisabled}
                      aria-label={`${paramPath} を削除`}
                      title="このパラメータを削除"
                      onClick={() => {
                        const copy = { ...params }
                        delete copy[key]
                        updateParams(copy)
                      }}
                    >×</button>
                  </div>
                  {typeof paramVal === 'number' ? (
                    <SkillNumberInput
                      path={paramPath}
                      value={paramVal ?? null}
                      hint={skillParamUnitHint(key, paramVal)}
                      onChange={next => updateParams({ ...params, [key]: next })}
                      onInvalid={onInvalid}
                      restoredText={invalidValues?.[paramPath]}
                    />
                  ) : typeof paramVal === 'boolean' ? (
                    <label className="master-checkbox master-switch">
                      <input
                        type="checkbox"
                        aria-label={paramPath}
                        checked={paramVal}
                        onChange={event => updateParams({ ...params, [key]: event.target.checked })}
                      />
                      {paramVal ? '有効' : '無効'}
                    </label>
                  ) : (
                    <input
                      aria-label={paramPath}
                      value={String(paramVal)}
                      onChange={event => updateParams({ ...params, [key]: event.target.value })}
                    />
                  )}
                </div>
              )
            })}
          </div>
        )}

        {structuredParamEntries.map(([key, paramVal]) => {
          const paramPath = `/params/${pointerKey(key)}`
          const info = inferSkillParamInfo(key)
          return (
            <div key={key} className="skill-subpanel">
              <div className="skill-subhead">
                <h5 tabIndex={-1} data-master-field-path={paramPath}>{info.label} <code>{key}</code></h5>
                <div className="master-collection-actions">
                  {onNavigate && paramVal !== null && (
                    <button type="button" className="button compact subtle" disabled={navigationDisabled} onClick={() => onNavigate(paramPath)}>
                      個別表示
                    </button>
                  )}
                  <button
                    type="button"
                    className="master-slot-remove"
                    disabled={navigationDisabled}
                    aria-label={`${paramPath} を削除`}
                    title="このパラメータを削除"
                    onClick={() => {
                      const copy = { ...params }
                      delete copy[key]
                      updateParams(copy)
                    }}
                  >×</button>
                </div>
              </div>
              <MasterDataForm
                value={paramVal ?? null}
                path={paramPath}
                fields={fields}
                references={references}
                rootSchema={schema}
                onInvalid={onInvalid}
                invalidValues={invalidValues}
                onNavigate={onNavigate}
                navigationDisabled={navigationDisabled}
                focusRequest={focusRequest}
                onChange={next => updateParams({ ...params, [key]: next })}
              />
            </div>
          )
        })}

        <div className="skill-add-inline">
          <input
            aria-label="/params 新しいパラメータキー"
            placeholder="パラメータキーを追加（例: damageRatio, radius）"
            value={newParamKey}
            onChange={event => setNewParamKey(event.target.value)}
          />
          <select
            aria-label="/params 追加する型"
            value={newParamType}
            onChange={event => setNewParamType(event.target.value as 'number' | 'string' | 'boolean')}
          >
            <option value="number">数値</option>
            <option value="string">文字列</option>
            <option value="boolean">真偽値</option>
          </select>
          <button
            type="button"
            className="button compact"
            disabled={navigationDisabled || !newParamKey.trim() || Object.hasOwn(params, newParamKey.trim())}
            onClick={() => {
              const key = newParamKey.trim()
              if (!key || Object.hasOwn(params, key)) return
              updateParams({ ...params, [key]: newParamType === 'number' ? 0 : newParamType === 'boolean' ? false : '' })
              setNewParamKey('')
            }}
          >＋ パラメータ追加</button>
        </div>
      </section>

      {/* 5. レベル成長設定（levels） */}
      <section className="skill-card" aria-label="レベル成長設定">
        <header className="skill-card-header">
          <div>
            <h4 tabIndex={-1} data-master-field-path="/levels">レベル成長設定（levels）</h4>
            <p className="skill-card-subtitle">各レベル到達時に前レベルから加算されるステータス強化・パラメータ差分を設定します。</p>
          </div>
          <button type="button" className="button primary compact" disabled={navigationDisabled} onClick={addLevelEntry}>
            ＋ レベル差分を追加
          </button>
        </header>

        {levels.length === 0 ? (
          <p className="skill-hl-empty">レベルアップによる成長差分はありません（最大Lv {analysis.maxLevel}）。</p>
        ) : (
          <div className="skill-levels-list">
            {levels.map((entry, index) => {
              const row = asObject(entry)
              if (!row) return null
              const rowPath = `/levels/${index}`
              const lv = typeof row.level === 'number' ? row.level : index + 2
              const statusMods = Array.isArray(row.statusModifiers) ? row.statusModifiers : []
              const paramDeltas = asObject(row.paramDeltas) ?? {}
              const pendingDeltaKey = newDeltaKeys[index] ?? ''

              const setStatusMods = (nextMods: JsonValue[]) => {
                const copy = { ...row }
                if (nextMods.length === 0) delete copy.statusModifiers
                else copy.statusModifiers = nextMods
                updateLevelRow(index, copy)
              }

              const setParamDeltas = (nextDeltas: JsonObject) => {
                const copy = { ...row }
                if (Object.keys(nextDeltas).length === 0) delete copy.paramDeltas
                else copy.paramDeltas = nextDeltas
                updateLevelRow(index, copy)
              }

              return (
                <div key={index} className="skill-level-editor-card" tabIndex={-1} data-master-field-path={rowPath}>
                  <div className="skill-level-editor-head">
                    <div className="skill-level-badge-input">
                      <strong>Lv.</strong>
                      <SkillNumberInput
                        path={`${rowPath}/level`}
                        value={lv}
                        integer
                        onChange={next => updateLevelRow(index, { ...row, level: next })}
                        onInvalid={onInvalid}
                        restoredText={invalidValues?.[`${rowPath}/level`]}
                      />
                    </div>
                    <div className="skill-level-core-deltas">
                      <label>
                        <span>CD変化 (t)</span>
                        <SkillNumberInput
                          path={`${rowPath}/cooldownTicksDelta`}
                          value={typeof row.cooldownTicksDelta === 'number' ? row.cooldownTicksDelta : 0}
                          integer
                          hint={typeof row.cooldownTicksDelta === 'number' && row.cooldownTicksDelta !== 0 ? formatSkillDelta('cooldownTicks', row.cooldownTicksDelta) : null}
                          onChange={next => {
                            const copy = { ...row }
                            if (next === 0) delete copy.cooldownTicksDelta
                            else copy.cooldownTicksDelta = next
                            updateLevelRow(index, copy)
                          }}
                          onInvalid={onInvalid}
                          restoredText={invalidValues?.[`${rowPath}/cooldownTicksDelta`]}
                        />
                      </label>
                      <label>
                        <span>消費変化</span>
                        <SkillNumberInput
                          path={`${rowPath}/resourceCostDelta`}
                          value={typeof row.resourceCostDelta === 'number' ? row.resourceCostDelta : 0}
                          onChange={next => {
                            const copy = { ...row }
                            if (next === 0) delete copy.resourceCostDelta
                            else copy.resourceCostDelta = next
                            updateLevelRow(index, copy)
                          }}
                          onInvalid={onInvalid}
                          restoredText={invalidValues?.[`${rowPath}/resourceCostDelta`]}
                        />
                      </label>
                      <label>
                        <span>詠唱変化 (t)</span>
                        <SkillNumberInput
                          path={`${rowPath}/castTimeTicksDelta`}
                          value={typeof row.castTimeTicksDelta === 'number' ? row.castTimeTicksDelta : 0}
                          integer
                          hint={typeof row.castTimeTicksDelta === 'number' && row.castTimeTicksDelta !== 0 ? formatSkillDelta('castTimeTicks', row.castTimeTicksDelta) : null}
                          onChange={next => {
                            const copy = { ...row }
                            if (next === 0) delete copy.castTimeTicksDelta
                            else copy.castTimeTicksDelta = next
                            updateLevelRow(index, copy)
                          }}
                          onInvalid={onInvalid}
                          restoredText={invalidValues?.[`${rowPath}/castTimeTicksDelta`]}
                        />
                      </label>
                    </div>
                    <button
                      type="button"
                      className="button compact danger subtle"
                      disabled={navigationDisabled}
                      aria-label={`${rowPath} を削除`}
                      onClick={() => removeLevelRow(index)}
                    >削除</button>
                  </div>

                  <div className="skill-level-editor-body">
                    {/* ステータス補正 */}
                    <div className="skill-level-subcol">
                      <div className="skill-subhead">
                        <span>ステータス補正（statusModifiers）</span>
                        <button
                          type="button"
                          className="button compact subtle"
                          disabled={navigationDisabled}
                          onClick={() => setStatusMods([...statusMods, { status: 'SKILL_DAMAGE_INCREASE', value: 5 }])}
                        >＋ ステータス追加</button>
                      </div>
                      {statusMods.length === 0 ? (
                        <small className="master-muted">なし</small>
                      ) : (
                        <div className="skill-level-mod-rows">
                          {statusMods.map((rawMod, modIndex) => {
                            const mod = asObject(rawMod)
                            if (!mod) return null
                            const statusId = typeof mod.status === 'string' ? mod.status : ''
                            const modValue = typeof mod.value === 'number' ? mod.value : 0
                            return (
                              <div key={modIndex} className="skill-level-mod-row">
                                <select
                                  aria-label={`${rowPath}/statusModifiers/${modIndex}/status`}
                                  value={statusId}
                                  onChange={event => setStatusMods(statusMods.map((m, i) => i === modIndex ? { ...mod, status: event.target.value } : m))}
                                >
                                  {statusId && !masterStatusSuggestions.some(s => s.value === statusId) && (
                                    <option value={statusId}>{masterStatusLabel(statusId)}</option>
                                  )}
                                  {masterStatusSuggestions.map(s => (
                                    <option key={s.value} value={s.value}>{s.label}</option>
                                  ))}
                                </select>
                                <SkillNumberInput
                                  path={`${rowPath}/statusModifiers/${modIndex}/value`}
                                  value={modValue}
                                  onChange={next => setStatusMods(statusMods.map((m, i) => i === modIndex ? { ...mod, value: next } : m))}
                                  onInvalid={onInvalid}
                                  restoredText={invalidValues?.[`${rowPath}/statusModifiers/${modIndex}/value`]}
                                />
                                <button
                                  type="button"
                                  className="master-slot-remove"
                                  disabled={navigationDisabled}
                                  aria-label={`${rowPath}/statusModifiers/${modIndex} を削除`}
                                  onClick={() => setStatusMods(statusMods.filter((_, i) => i !== modIndex))}
                                >×</button>
                              </div>
                            )
                          })}
                        </div>
                      )}
                    </div>

                    {/* パラメータ差分 */}
                    <div className="skill-level-subcol">
                      <div className="skill-subhead">
                        <span>パラメータ加算（paramDeltas）</span>
                      </div>
                      <div className="skill-level-mod-rows">
                        {Object.entries(paramDeltas).map(([deltaKey, deltaVal]) => (
                          <div key={deltaKey} className="skill-level-mod-row">
                            <span className="skill-delta-key" title={deltaKey}>
                              <strong>{skillParamDisplayLabel(deltaKey)}</strong>
                              <code>{deltaKey}</code>
                            </span>
                            <SkillNumberInput
                              path={`${rowPath}/paramDeltas/${pointerKey(deltaKey)}`}
                              value={typeof deltaVal === 'number' ? deltaVal : 0}
                              hint={typeof deltaVal === 'number' ? formatSkillDelta(deltaKey, deltaVal) : null}
                              onChange={next => setParamDeltas({ ...paramDeltas, [deltaKey]: next })}
                              onInvalid={onInvalid}
                              restoredText={invalidValues?.[`${rowPath}/paramDeltas/${pointerKey(deltaKey)}`]}
                            />
                            <button
                              type="button"
                              className="master-slot-remove"
                              disabled={navigationDisabled}
                              aria-label={`${rowPath}/paramDeltas/${pointerKey(deltaKey)} を削除`}
                              onClick={() => {
                                const copy = { ...paramDeltas }
                                delete copy[deltaKey]
                                setParamDeltas(copy)
                              }}
                            >×</button>
                          </div>
                        ))}
                        <div className="skill-delta-add">
                          {candidateDeltaKeys.filter(k => !Object.hasOwn(paramDeltas, k)).length > 0 && (
                            <select
                              aria-label={`${rowPath} パラメータ差分を選択して追加`}
                              disabled={navigationDisabled}
                              value=""
                              onChange={event => {
                                const key = event.target.value
                                if (key) setParamDeltas({ ...paramDeltas, [key]: 0 })
                              }}
                            >
                              <option value="">＋ 既存パラメータから追加…</option>
                              {candidateDeltaKeys.filter(k => !Object.hasOwn(paramDeltas, k)).map(k => (
                                <option key={k} value={k}>{skillParamDisplayLabel(k)} ({k})</option>
                              ))}
                            </select>
                          )}
                          <input
                            aria-label={`${rowPath} パラメータ差分キー`}
                            placeholder="キー名"
                            value={pendingDeltaKey}
                            onChange={event => setNewDeltaKeys(cur => ({ ...cur, [index]: event.target.value }))}
                          />
                          <button
                            type="button"
                            className="button compact subtle"
                            disabled={navigationDisabled || !pendingDeltaKey.trim() || Object.hasOwn(paramDeltas, pendingDeltaKey.trim())}
                            onClick={() => {
                              const key = pendingDeltaKey.trim()
                              if (!key || Object.hasOwn(paramDeltas, key)) return
                              setParamDeltas({ ...paramDeltas, [key]: 0 })
                              setNewDeltaKeys(cur => ({ ...cur, [index]: '' }))
                            }}
                          >追加</button>
                        </div>
                      </div>
                    </div>
                  </div>
                </div>
              )
            })}
          </div>
        )}
      </section>

      {/* 6. 習得・レベルアップ必要アイテム */}
      <div className="skill-items-grid">
        {canShowReferenceCollection(learnCollection, learnItems) ? (
          <MasterReferenceCollection
            path="/learnRequiredItems"
            definition={learnCollection}
            context={visualReferences}
            values={learnItems}
            references={references}
            disabled={navigationDisabled}
            readOnly={readOnly}
            onChange={next => updateKey('learnRequiredItems', next)}
            onNavigate={onNavigate}
            renderNumber={renderCollectionNumber}
          />
        ) : (
          <section className="skill-card">
            <h4 tabIndex={-1} data-master-field-path="/learnRequiredItems">初回習得アイテム</h4>
            <MasterDataForm value={learnItems} path="/learnRequiredItems" fields={fields} references={references} rootSchema={schema}
              onInvalid={onInvalid} invalidValues={invalidValues} onNavigate={onNavigate} navigationDisabled={navigationDisabled} focusRequest={focusRequest}
              onChange={next => updateKey('learnRequiredItems', next)} />
          </section>
        )}
        {canShowReferenceCollection(levelUpCollection, levelUpItems) ? (
          <MasterReferenceCollection
            path="/levelUpRequiredItems"
            definition={levelUpCollection}
            context={visualReferences}
            values={levelUpItems}
            references={references}
            disabled={navigationDisabled}
            readOnly={readOnly}
            onChange={next => updateKey('levelUpRequiredItems', next)}
            onNavigate={onNavigate}
            renderNumber={renderCollectionNumber}
          />
        ) : (
          <section className="skill-card">
            <h4 tabIndex={-1} data-master-field-path="/levelUpRequiredItems">レベルアップ必要アイテム</h4>
            <MasterDataForm value={levelUpItems} path="/levelUpRequiredItems" fields={fields} references={references} rootSchema={schema}
              onInvalid={onInvalid} invalidValues={invalidValues} onNavigate={onNavigate} navigationDisabled={navigationDisabled} focusRequest={focusRequest}
              onChange={next => updateKey('levelUpRequiredItems', next)} />
          </section>
        )}
      </div>

      {/* 7. シジル設定 */}
      <section className="skill-card skill-sigil-section" aria-label="シジル設定">
        <header className="skill-card-header">
          <h4 tabIndex={-1} data-master-field-path="/sigilSlotsByLevel">レベル別シジル枠（sigilSlotsByLevel）</h4>
          <button
            type="button"
            className="button compact subtle"
            disabled={navigationDisabled}
            onClick={() => {
              const lastEntry = asObject(sigilSlots.at(-1))
              const nextLv = typeof lastEntry?.level === 'number' ? Math.round(lastEntry.level) + 2 : 1
              const nextSlots = typeof lastEntry?.slots === 'number' ? Math.round(lastEntry.slots) + 1 : 1
              updateKey('sigilSlotsByLevel', [...sigilSlots, { level: nextLv, slots: nextSlots }])
            }}
          >＋ 枠設定を追加</button>
        </header>
        {sigilSlots.length === 0 ? (
          <p className="skill-hl-empty">シジル枠は設定されていません。</p>
        ) : (
          <div className="skill-sigil-slots-row">
            {sigilSlots.map((entry, index) => {
              const row = asObject(entry)
              if (!row) return null
              const lv = typeof row.level === 'number' ? row.level : 1
              const slots = typeof row.slots === 'number' ? row.slots : 1
              return (
                <div key={index} className="skill-sigil-slot-chip">
                  <span>Lv.</span>
                  <SkillNumberInput
                    path={`/sigilSlotsByLevel/${index}/level`}
                    value={lv}
                    integer
                    onChange={next => updateKey('sigilSlotsByLevel', sigilSlots.map((r, i) => i === index ? { ...row, level: next } : r))}
                    onInvalid={onInvalid}
                    restoredText={invalidValues?.[`/sigilSlotsByLevel/${index}/level`]}
                  />
                  <span>→</span>
                  <SkillNumberInput
                    path={`/sigilSlotsByLevel/${index}/slots`}
                    value={slots}
                    integer
                    onChange={next => updateKey('sigilSlotsByLevel', sigilSlots.map((r, i) => i === index ? { ...row, slots: next } : r))}
                    onInvalid={onInvalid}
                    restoredText={invalidValues?.[`/sigilSlotsByLevel/${index}/slots`]}
                  />
                  <span>枠</span>
                  <button
                    type="button"
                    className="master-slot-remove"
                    disabled={navigationDisabled}
                    aria-label={`/sigilSlotsByLevel/${index} を削除`}
                    onClick={() => updateKey('sigilSlotsByLevel', sigilSlots.filter((_, i) => i !== index))}
                  >×</button>
                </div>
              )
            })}
          </div>
        )}

        <div className="skill-allowed-sigils">
          {canShowReferenceCollection(sigilCollection, allowedSigils) ? (
            <MasterReferenceCollection
              path="/allowedSigilIds"
              definition={sigilCollection}
              context={visualReferences}
              values={allowedSigils}
              references={references}
              disabled={navigationDisabled}
              readOnly={readOnly}
              onChange={next => updateKey('allowedSigilIds', next)}
              onNavigate={onNavigate}
              renderNumber={renderCollectionNumber}
            />
          ) : (
            <section className="skill-card">
              <h4 tabIndex={-1} data-master-field-path="/allowedSigilIds">装着可能シジル</h4>
              <MasterDataForm value={allowedSigils} path="/allowedSigilIds" fields={fields} references={references} rootSchema={schema}
                onInvalid={onInvalid} invalidValues={invalidValues} onNavigate={onNavigate} navigationDisabled={navigationDisabled} readOnly={readOnly} focusRequest={focusRequest}
                onChange={next => updateKey('allowedSigilIds', next)} />
            </section>
          )}
        </div>
      </section>

      {/* 8. その他の追加項目 */}
      {(extraKeys.length > 0 || !Object.hasOwn(value, 'conditionalLore') || !Object.hasOwn(value, 'requiredStatuses') || !Object.hasOwn(value, 'cooldownId')) && (
        <details className="skill-card skill-extra-card" open={extraKeys.length > 0}>
          <summary>その他のオプション項目{extraKeys.length > 0 && `（${extraKeys.length} 件）`}</summary>
          <div className="skill-extra-actions">
            {!Object.hasOwn(value, 'conditionalLore') && (
              <button type="button" className="button compact subtle" disabled={navigationDisabled} onClick={() => updateKey('conditionalLore', [{ requiredSkillId: '', lines: [''] }])}>
                ＋ 条件付き説明文を追加
              </button>
            )}
            {!Object.hasOwn(value, 'requiredStatuses') && !analysis.isPassive && (
              <button type="button" className="button compact subtle" disabled={navigationDisabled} onClick={() => updateKey('requiredStatuses', [{ status: 'STRENGTH', value: 1 }])}>
                ＋ 必要能力値を追加
              </button>
            )}
            {!Object.hasOwn(value, 'cooldownId') && (
              <button type="button" className="button compact subtle" disabled={navigationDisabled} onClick={() => updateKey('cooldownId', typeof value.id === 'string' ? value.id : '')}>
                ＋ 共有クールダウンIDを追加
              </button>
            )}
          </div>
          {extraKeys.length > 0 && (
            <MasterDataForm
              value={Object.fromEntries(extraKeys.map(k => [k, value[k]]))}
              path=""
              fields={fields}
              references={references}
              rootSchema={schema}
              onInvalid={onInvalid}
              invalidValues={invalidValues}
              onNavigate={onNavigate}
              navigationDisabled={navigationDisabled}
              focusRequest={focusRequest}
              onChange={next => {
                const updated = asObject(next)
                if (!updated) return
                const merged: JsonObject = { ...value }
                for (const key of extraKeys) {
                  if (!Object.hasOwn(updated, key)) delete merged[key]
                }
                Object.assign(merged, updated)
                onChange(merged)
              }}
            />
          )}
        </details>
      )}
    </div>
  )
}
