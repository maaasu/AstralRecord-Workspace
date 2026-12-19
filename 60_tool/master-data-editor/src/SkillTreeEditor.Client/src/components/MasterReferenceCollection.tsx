import { useId, useMemo, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { currentReferenceFile, formatScalarCollectionReference, newCollectionEntry, referenceId, referencedItemCategory, referenceObject, referenceText, setCollectionReference, visualReferenceCollection } from '../data/masterReferenceCollection'
import { masterValueLabel } from '../data/masterValuePresentation'
import { useMasterArrayOrder } from '../state/useMasterArrayOrder'
import type { MasterVisualReferences } from '../state/masterVisualReferences'
import type { JsonObject, JsonValue } from '../types/editor'
import type { MasterFileSummary, MasterReference } from '../types/masterData'
import { stripMinecraftFormatting } from '../utils/minecraft'
import { MinecraftIcon } from './MinecraftIcon'
import { MinecraftText } from './MinecraftText'
import { MasterRowActions } from './MasterRowActions'
import { isPlacementEntryUnplaced, MasterGridPlacement } from './MasterGridPlacement'
import { MasterEntityPicker, type MasterEntityPickerChoice } from './MasterEntityPicker'
import { MasterReferenceButton } from './MasterReferenceButton'
import './masterReferenceCollection.css'

type Definition = NonNullable<ReturnType<typeof visualReferenceCollection>>
type PickerTarget = 'add' | { index: number; entry: JsonValue }

interface Props {
  path: string
  definition: Definition
  context: MasterVisualReferences
  values: JsonValue[]
  references: MasterReference[]
  disabled?: boolean
  readOnly?: boolean
  onChange: (values: JsonValue[]) => void
  onNavigate?: (path: string) => void
  renderNumber: (path: string, value: number | null, kind: 'number' | 'integer', change: (value: JsonValue) => void, optional?: boolean) => ReactNode
}

function itemCategoryLabel(file: MasterFileSummary | undefined): string | undefined {
  const category = referencedItemCategory(file)
  if (!category) return undefined
  const label = masterValueLabel('category', category)
  return label.replace(/（[^）]*）$/, '')
}

export function MasterReferenceCollection({ path, definition, context, values, references, disabled, readOnly, onChange, onNavigate, renderNumber }: Props) {
  const [target, setTarget] = useState<PickerTarget | null>(null)
  const [page, setPage] = useState(0)
  const [placing, setPlacing] = useState(false)
  const [gridQuery, setGridQuery] = useState('')
  const [gridExpanded, setGridExpanded] = useState(false)
  const opener = useRef<HTMLElement>(null)
  const addButton = useRef<HTMLButtonElement>(null)
  const titleId = useId()
  const { byId, choices } = useMemo(() => {
    const byId = new Map<string, MasterReference | null>()
    for (const entry of references) {
      if (entry.kind !== definition.kind) continue
      const file = currentReferenceFile(entry, context.files, context.referencePrefixes)
      if (!file || definition.itemCategory && !referencedItemCategory(file)) continue
      const id = referenceId(entry.value, definition.kind, context.referencePrefixes)
      if (!id) continue
      byId.set(id, byId.has(id) ? null : { ...entry, value: id })
    }
    const choices = [...byId.values()].filter((entry): entry is MasterReference =>
      entry !== null && (!definition.candidatePath || definition.candidatePath.test(entry.path)))
    return { byId, choices }
  }, [references, definition, context.files, context.referencePrefixes])
  const rawFor = (entry: JsonValue) => definition.scalar
    ? (typeof entry === 'string' ? entry.trim() : '')
    : referenceText(referenceObject(entry)?.[definition.key])
  const currentPickerValue = target === null || target === 'add'
    ? null
    : referenceId(rawFor(target.entry), definition.kind, context.referencePrefixes)
  const existingScalarIds = useMemo(() => {
    if (!definition.scalar) return null
    return new Set(values.filter((v): v is string => typeof v === 'string')
      .map(v => referenceId(v.trim(), definition.kind, context.referencePrefixes))
      .filter(Boolean))
  }, [definition.scalar, definition.kind, values, context.referencePrefixes])
  const dialogChoices = useMemo<MasterEntityPickerChoice[]>(() => choices.map(entry => {
    const file = context.files.get(entry.path)
    const name = entry.label || file?.name || entry.value
    const alreadyAdded = Boolean(definition.scalar && existingScalarIds?.has(entry.value) && entry.value !== currentPickerValue)
    return {
      id: entry.value, name, icon: file?.icon,
      category: definition.kind === 'item' ? itemCategoryLabel(file) : undefined,
      customModelData: file?.customModelData, iconTexture: file?.iconTexture, iconModel: file?.iconModel,
      symbol: referenceSymbol(definition.kind),
      disabledReason: alreadyAdded ? 'すでに追加済み' : undefined,
      preview: { file, kind: definition.kind, label: name, reference: entry.value },
    }
  }), [choices, context.files, definition.kind, definition.scalar, existingScalarIds, currentPickerValue])
  const openPicker = (next: number | 'add', element: HTMLElement) => {
    opener.current = element
    setTarget(next === 'add' ? next : { index: next, entry: values[next] })
  }
  const closePicker = () => {
    setTarget(null)
    requestAnimationFrame(() => opener.current?.focus())
  }
  const replace = (index: number, value: JsonValue) => onChange(values.map((entry, i) => i === index ? value : entry))
  const targetChanged = target !== null && target !== 'add' && values[target.index] !== target.entry
  const pageSize = 20
  const pageCount = Math.max(1, Math.ceil(values.length / pageSize))
  const currentPage = Math.min(page, pageCount - 1)
  const offset = currentPage * pageSize
  const select = (id: string) => {
    const candidate = byId.get(id)
    const file = candidate ? context.files.get(candidate.path) : undefined
    if (disabled || target === null || addButton.current?.closest('fieldset:disabled') ||
      targetChanged || (id && (!file || definition.candidatePath && !definition.candidatePath.test(file.path)))) return
    if (target === 'add') {
      if (definition.scalar && existingScalarIds?.has(id)) { closePicker(); return }
      onChange([...values, newCollectionEntry(definition, values, id, file)])
      setPage(Math.floor(values.length / pageSize))
    }
    else if (target !== null && id) {
      if (definition.scalar) {
        if (id !== currentPickerValue && existingScalarIds?.has(id)) { closePicker(); return }
        const previous = typeof target.entry === 'string' ? target.entry : ''
        const next = formatScalarCollectionReference(previous, definition, id, context.referencePrefixes)
        if (next !== previous) replace(target.index, next)
      } else {
        const entry = referenceObject(target.entry)
        if (entry) {
          const next = setCollectionReference(entry, definition, id, file, context.referencePrefixes)
          if (next !== entry) replace(target.index, next)
        }
      }
    }
    closePicker()
  }
  const arranging = target !== null || disabled || readOnly
  const placement = definition.placement
  const order = useMasterArrayOrder(values, Boolean(arranging || placement || definition.scalar), onChange, index => setPage(Math.floor(index / pageSize)))
  const candidateForRaw = (raw: string) => byId.get(referenceId(raw, definition.kind, context.referencePrefixes))
  const fileForRaw = (raw: string) => {
    const candidate = candidateForRaw(raw)
    return candidate ? context.files.get(candidate.path) : undefined
  }
  const fileForEntry = (entry: JsonObject) => fileForRaw(referenceText(entry[definition.key]))
  const chanceTotal = definition.kind === 'fishing_fish' ? fishingChanceTotal(values) : null

  const scalarEntries = useMemo(() => {
    if (!definition.scalar) return []
    const tokens = gridQuery.trim().toLocaleLowerCase().split(/\s+/u).filter(Boolean)
    return values.map((entry, index) => {
      const raw = rawFor(entry)
      const candidate = candidateForRaw(raw)
      const file = fileForRaw(raw)
      const label = candidate?.label || file?.name || raw || '未設定'
      const plain = stripMinecraftFormatting(label) || raw || '未設定'
      return { index, raw, file, label, plain }
    }).filter(({ plain, raw }) => !tokens.length || tokens.every(token => plain.toLocaleLowerCase().includes(token) || raw.toLocaleLowerCase().includes(token)))
  }, [definition.scalar, values, gridQuery, byId, context.files, context.referencePrefixes])
  const scalarCollapsedLimit = 18
  const expandAllScalar = Boolean(disabled || readOnly)
  const visibleScalarEntries = definition.scalar && !gridExpanded && !gridQuery.trim() && !expandAllScalar
    ? scalarEntries.slice(0, scalarCollapsedLimit)
    : scalarEntries

  return <section className="master-reference-collection" aria-labelledby={titleId}>
    <header className="master-collection-header">
      <h4 id={titleId} tabIndex={-1} data-master-field-path={path}>{definition.title} <small>{values.length} 件</small></h4>
      <div className="master-collection-actions">
        {definition.scalar && values.length > 8 && (
          <input type="search" className="master-collection-filter" aria-label={`${definition.title}を絞り込み`}
            placeholder={`${definition.noun}を絞り込み`} value={gridQuery} onChange={event => setGridQuery(event.target.value)} />
        )}
        {placement && <button type="button" className="button compact" disabled={arranging} onClick={() => setPlacing(!placing)}>
          {placing ? definition.noun + '一覧へ' : placement === 'shop' ? '売り場の配置' : '掲示板の配置'}
        </button>}
        {!placing && <button ref={addButton} type="button" className="button primary compact" aria-haspopup="dialog"
          disabled={arranging} onClick={(event) => openPicker('add', event.currentTarget)}>＋ {definition.noun}を追加</button>}
      </div>
    </header>
    {placing && placement ? <MasterGridPlacement kind={placement} values={values} fileForEntry={fileForEntry} onChange={onChange} disabled={disabled} /> : <>
    {chanceTotal !== null && <p className={Math.abs(chanceTotal - 100) <= 0.000001 ? 'master-muted' : 'error-message'} role="status">
      出現確率の合計: {chanceTotal.toLocaleString('ja-JP', { maximumFractionDigits: 6 })}% / 100%
    </p>}
    {target !== null && (targetChanged
      ? <div className="master-collection-picker master-collection-picker-header"><span role="status">行の内容が変わりました。変更する行を選び直してください。</span>
        <button type="button" className="button compact subtle" onClick={closePicker}>閉じる</button></div>
      : <MasterEntityPicker title={definition.noun + (target === 'add' ? 'を追加' : 'を変更')} choices={dialogChoices}
        value={currentPickerValue}
        onSelect={select} onClose={closePicker} />)}
    {values.length === 0 && <p className="master-collection-empty">まだ{definition.noun}が設定されていません。</p>}
    {definition.scalar ? <>
      {values.length > 0 && visibleScalarEntries.length === 0 && <p className="master-collection-empty">条件に一致する{definition.noun}がありません。</p>}
      <ul className="master-collection-grid" aria-label={definition.title}>
        {visibleScalarEntries.map(({ index, raw, file, label, plain }) => {
          const rowPath = `${path}/${index}`
          return <li key={index} className={'master-collection-card' + (!file && raw ? ' unresolved' : '')}>
            <MasterReferenceButton type="button" className="master-collection-card-slot"
              preview={file ? { file, kind: definition.kind, label, reference: raw } : undefined}
              aria-haspopup="dialog" aria-label={`${plain} の${definition.noun}を変更`}
              title={`クリックして${definition.noun}を変更`}
              disabled={arranging} onClick={event => openPicker(index, event.currentTarget)}>
              <ReferenceIcon file={file} kind={definition.kind} />
              <span className="master-collection-card-text">
                <strong><MinecraftText value={label} /></strong>
                <code>{raw || '未設定'}</code>
              </span>
            </MasterReferenceButton>
            <div className="master-collection-card-corner">
              {file && <button type="button" className="master-slot-open-ref" aria-label={`${plain} の定義を開く`}
                title="参照先の定義を開く" disabled={arranging} onClick={() => context.openFile(file.path)}>↗</button>}
              <button type="button" className="master-slot-remove" aria-label={`${rowPath} を削除`}
                title="一覧から削除" disabled={arranging} onClick={() => onChange(values.filter((_, i) => i !== index))}>×</button>
            </div>
          </li>
        })}
      </ul>
      {!gridQuery.trim() && !expandAllScalar && scalarEntries.length > scalarCollapsedLimit && (
        <div className="master-collection-grid-toggle">
          <button type="button" className="button compact subtle" onClick={() => setGridExpanded(current => !current)}>
            {gridExpanded ? `折りたたむ（先頭 ${scalarCollapsedLimit} 件のみ表示）` : `すべて表示（残り ${scalarEntries.length - scalarCollapsedLimit} 件 / 全 ${scalarEntries.length} 件）`}
          </button>
        </div>
      )}
    </> : <>
    <ol className="master-collection-rows">
      {values.slice(offset, offset + pageSize).map((entry, rowIndex) => {
        const index = offset + rowIndex
        const data = referenceObject(entry)
        const raw = referenceText(data?.[definition.key])
        const candidate = candidateForRaw(raw)
        const file = fileForRaw(raw)
        const label = candidate?.label || file?.name || raw || '未設定'
        const plain = stripMinecraftFormatting(label) || raw || '未設定'
        const rowPath = `${path}/${index}`
        const update = (key: string, value: JsonValue) => {
          if (!data) return
          const next = { ...data, [key]: value }
          if (value === null && definition.fields.some(field => field.key === key && field.optional)) delete next[key]
          replace(index, next)
        }
        const identity = <><ReferenceIcon file={file} kind={definition.kind} /><span><strong><MinecraftText value={label} /></strong>
          {raw && raw !== plain && <code>{raw}</code>}
          {!file && raw && <small className="master-collection-unresolved-note">参照先が見つかりません</small>}
          {definition.dropFlags && data?.hidden === true && <small className="master-collection-status">非表示</small>}
          {definition.dropFlags && data?.luckAffected === false && <small className="master-collection-status">幸運補正なし</small>}
          {placement && isPlacementEntryUnplaced(entry, placement) && <small className="master-collection-status">未配置</small>}</span></>
        return <li key={index} className="master-collection-row" {...order.destination(index)}>
          {!placement && values.length > 1 && <button type="button" className="master-order-handle" aria-label={rowPath + ' を並べ替え'}
            title="ドラッグまたは上下キーで移動" {...order.handle(index)}>⠿</button>}
          <div className={'master-collection-slot' + (!file && raw ? ' unresolved' : '')}>
            <MasterReferenceButton type="button" className="master-collection-identity"
              preview={file ? { file, kind: definition.kind, label, reference: raw } : undefined}
              aria-haspopup="dialog" aria-label={`${plain} の${definition.noun}を変更`}
              title={`クリックして${definition.noun}を変更`}
              disabled={arranging || !data} onClick={event => openPicker(index, event.currentTarget)}>
              {identity}
            </MasterReferenceButton>
            {file && <button type="button" className="master-slot-open-ref" aria-label={`${plain} の定義を開く`}
              title="参照先の定義を開く" disabled={arranging} onClick={() => context.openFile(file.path)}>↗</button>}
          </div>
          {data && definition.fields.length > 0 && <div className="master-collection-values">
            {definition.fields.map(({ key, label: fieldLabel, defaultValue, input, optional }) => {
              const value = data[key] ?? defaultValue
              const fieldPath = `${rowPath}/${key}`
              return <div className="master-collection-value" key={key}><span>{fieldLabel}</span>
                {input === 'range' && (typeof value === 'string' || typeof value === 'number')
                  ? <input aria-label={fieldPath} value={value} placeholder="1 または 1~3" disabled={target !== null} onChange={(event) => update(key, event.target.value)} />
                  : typeof value === 'number' || (value === undefined && optional)
                    ? <fieldset disabled={target !== null}>{renderNumber(fieldPath, value ?? null, input === 'integer' ? 'integer' : 'number', (next) => update(key, next), optional)}</fieldset>
                    : <small>{value === undefined && key === 'level' ? '最小レベル' : '詳細で編集'}</small>}
              </div>
            })}
          </div>}
          <div className="master-collection-actions">
            {onNavigate && <button type="button" className="button compact subtle" aria-label={`${rowPath} を開く`} disabled={arranging} onClick={() => onNavigate(rowPath)}>編集</button>}
            <MasterRowActions path={rowPath} row={entry} disabled={arranging}
              onUp={!placement && index > 0 ? () => order.move(index, index - 1) : undefined}
              onDown={!placement && index < values.length - 1 ? () => order.move(index, index + 1) : undefined}
              onDuplicate={!placement ? () => onChange([...values.slice(0, index + 1), structuredClone(entry), ...values.slice(index + 1)]) : undefined}
              onReplace={data ? element => openPicker(index, element) : undefined} replaceLabel={rowPath + ' の' + definition.noun + 'を変更'}
              onDelete={() => onChange(values.filter((_, i) => i !== index))} />
          </div>
        </li>
      })}
    </ol>
    {pageCount > 1 && <div className="master-pagination">
      <button type="button" className="button compact" disabled={arranging || currentPage === 0} onClick={() => setPage(currentPage - 1)}>前の要素</button>
      <span>{offset + 1}–{Math.min(offset + pageSize, values.length)} / {values.length}件</span>
      <button type="button" className="button compact" disabled={arranging || currentPage === pageCount - 1} onClick={() => setPage(currentPage + 1)}>次の要素</button>
    </div>}
    </>}
    </>}
  </section>
}

export function fishingChanceTotal(values: JsonValue[]) {
  return values.reduce<number>((total, entry) => {
    const chance = referenceObject(entry)?.chancePercent
    return total + (typeof chance === 'number' && Number.isFinite(chance) ? chance : 0)
  }, 0)
}

const referenceSymbols: Record<string, string> = {
  class: '◇', skill: '✦', quest: '▤', loot_pool: '▦', loot_table: '▦', recipe: '⚒', tag: '#', status: '▥', fishing_fish: '🐟', world: '◎',
  game_flow: '↪', progression_preset: '▣', buff: '◈',
}

export const referenceSymbol = (kind: string | undefined) => kind && Object.hasOwn(referenceSymbols, kind) ? referenceSymbols[kind] : undefined

export function ReferenceIcon({ file, kind, revision }: { file?: MasterFileSummary; kind?: string; revision?: number }) {
  const symbol = referenceSymbol(kind)
  const fallback = !file?.icon && !file?.iconModel && symbol
    ? <span className="minecraft-icon master-reference-icon master-reference-symbol" aria-hidden="true">{symbol}</span> : undefined
  return <MinecraftIcon icon={file?.icon ?? null} skillId={kind === 'skill' ? file?.id : undefined}
    customModelData={file?.customModelData} iconTexture={file?.iconTexture} iconModel={file?.iconModel}
    revision={revision} className="master-reference-icon" fallback={fallback} />
}
