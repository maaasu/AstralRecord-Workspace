import { usePanelDocument } from '../docking/dockPanel'
import { Fragment, useCallback, useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from 'react'
import type { CSSProperties, KeyboardEvent } from 'react'
import type { JsonObject, JsonValue } from '../types/editor'
import type { MasterField, MasterReference } from '../types/masterData'
import { closestContainerPointer, parentPointer, replaceAtPointer, schemaAtPointer, summarizeMasterValue, valueAtPointer } from '../data/masterDataNavigation'
import { fieldForPath, MasterDataForm, pointerKey } from './MasterDataForm'
import { MasterVisualReferencesContext } from '../state/masterVisualReferences'
import type { MasterVisualReferences } from '../state/masterVisualReferences'
import { MinecraftText } from './MinecraftText'
import { stripMinecraftFormatting } from '../utils/minecraft'
import { masterFieldTitle } from '../data/masterDataPresentation'
import { masterValueLabel } from '../data/masterValuePresentation'
import { categorizedItemRow, referenceId, referenceObject, setCollectionReference, visualReferenceCollection } from '../data/masterReferenceCollection'
import { dungeonFieldDisplayValue, dungeonFieldKeys, dungeonFieldLabel, dungeonSection, dungeonSectionPaths, isDungeonMaster } from '../data/dungeonForm'
import { isSkillMaster } from '../data/skillForm'
import { SkillMasterOverview } from './SkillMasterOverview'

const structured = (value: JsonValue | undefined): value is JsonObject | JsonValue[] => value !== null && typeof value === 'object'
const decode = (key: string) => key.replaceAll('~1', '/').replaceAll('~0', '~')
const searchPageSize = 100
const children = (value: JsonValue, path: string) => structured(value)
  ? Object.entries(value as JsonObject).flatMap(([key, child]) => child === undefined ? [] : [{ path: path + '/' + pointerKey(key), key, value: child }])
  : []

function nodeLabel(value: JsonValue, schema: JsonObject, fields: MasterField[], path: string) {
  if (!path) return '基本情報'
  const key = decode(path.split('/').at(-1) ?? '')
  if (Array.isArray(valueAtPointer(value, parentPointer(path)))) return '要素 ' + (Number(key) + 1)
  return masterFieldTitle(key, schemaAtPointer(schema, path, value).title ?? fieldForPath(fields, path)?.label) || '空のキー'
}

interface SearchProps {
  value: JsonValue
  fields: MasterField[]
  schema: JsonObject
  disabled?: boolean
  onSelect: (path: string) => void
  onFocus: (path: string) => void
  dungeon?: boolean
}

export function MasterDataSearch({ value, fields, schema, disabled, onSelect, onFocus, dungeon }: SearchProps) {
  const [query, setQuery] = useState('')
  const inputRef = useRef<HTMLInputElement>(null)
  const resultsRef = useRef<HTMLUListElement>(null)
  const focusAfterPageChange = useRef(false)
  const document = usePanelDocument()
  const window = document.defaultView!
  const resultsId = useId()
  const search = query.trim().toLocaleLowerCase()
  const searching = Boolean(search)
  const [resultsStyle, setResultsStyle] = useState<CSSProperties>({})
  const positionResults = useCallback(() => {
    if (!searching) return
    const input = inputRef.current
    if (!input) return
    const rect = input.getBoundingClientRect()
    if (!rect.width || !rect.height) return
    const below = window.innerHeight - rect.bottom - 12
    const above = rect.top - 12
    const openBelow = below >= Math.min(280, above)
    const width = Math.min(420, window.innerWidth - 24)
    const next = {
      width,
      left: Math.max(12, Math.min(rect.right - width, window.innerWidth - width - 12)),
      top: openBelow ? rect.bottom : undefined,
      bottom: openBelow ? undefined : window.innerHeight - rect.top,
      maxHeight: Math.max(0, Math.min(window.innerHeight * 0.45, openBelow ? below : above)),
    }
    setResultsStyle((current) => Object.entries(next).every(([key, value]) => current[key as keyof CSSProperties] === value) ? current : next)
  }, [searching, window])
  // Parent layout changes and restoring a hidden editor can move the anchor without scrolling.
  useLayoutEffect(positionResults)
  useEffect(() => {
    if (!searching) return
    const onScroll = (event: Event) => {
      // Scrolling the results themselves does not move their input anchor.
      if ((event.target as Node | null)?.nodeType === 1 && !(event.target as Element).contains(inputRef.current)) return
      positionResults()
    }
    window.addEventListener('resize', positionResults)
    document.addEventListener('scroll', onScroll, true)
    return () => {
      window.removeEventListener('resize', positionResults)
      document.removeEventListener('scroll', onScroll, true)
    }
  }, [searching, positionResults, document, window])
  const searchIndex = useMemo(() => {
    if (!searching) return []
    const found: { path: string; label: string; summary: string; container: boolean; terms: string[] }[] = []
    const roomSize = dungeon ? valueAtPointer(value, '/generation/roomSize') : undefined
    function visit(current: JsonValue, path: string) {
      if (path) {
        const key = decode(path.split('/').at(-1) ?? '')
        const label = (dungeon && dungeonFieldLabel(parentPointer(path), key)) || nodeLabel(value, schema, fields, path)
        const presentation = typeof current === 'string' ? masterValueLabel(path, current) : current
        const summary = summarizeMasterValue(presentation)
        const searchableValue = typeof current === 'string' ? `${current} ${presentation}` : summary
        found.push({ path, label, summary, container: structured(current), terms: [path, label, searchableValue, stripMinecraftFormatting(searchableValue)].map((text) => text.toLocaleLowerCase()) })
      }
      if (dungeon && structured(current) && !Array.isArray(current)) {
        for (const key of dungeonFieldKeys(path, current)) {
          const child = dungeonFieldDisplayValue(path, key, current, roomSize)
          if (child !== undefined) visit(child, path + '/' + pointerKey(key))
        }
      } else {
        children(current, path).forEach(child => visit(child.value, child.path))
      }
    }
    visit(value, '')
    return found
  }, [value, fields, schema, searching, dungeon])
  const matches = useMemo(() => searchIndex.filter((entry) => entry.terms.some((text) => text.includes(search))), [searchIndex, search])
  const [pagination, setPagination] = useState({ matches, page: 0 })
  // A changed query or document must not leave the user on an unrelated later page.
  if (pagination.matches !== matches) setPagination({ matches, page: 0 })
  const page = pagination.matches === matches ? pagination.page : 0
  const pages = Math.max(1, Math.ceil(matches.length / searchPageSize))
  const visibleMatches = matches.slice(page * searchPageSize, (page + 1) * searchPageSize)
  useEffect(() => {
    if (!focusAfterPageChange.current) return
    focusAfterPageChange.current = false
    if (disabled) return
    if (resultsRef.current) resultsRef.current.scrollTop = 0
    resultsRef.current?.querySelector<HTMLButtonElement>('button:not(:disabled)')?.focus()
  }, [page, matches, disabled])
  const changePage = (nextPage: number) => {
    focusAfterPageChange.current = true
    setPagination({ matches, page: nextPage })
  }
  const focusResult = (index: number) => resultsRef.current?.querySelectorAll<HTMLButtonElement>('button:not(:disabled)')[index]?.focus()
  const onInputKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (disabled || event.nativeEvent.isComposing || event.keyCode === 229 || !matches.length) return
    if (event.key === 'ArrowDown' || event.key === 'Enter') {
      event.preventDefault()
      focusResult(0)
    }
  }
  const onResultKeyDown = (event: KeyboardEvent<HTMLButtonElement>, index: number) => {
    if (event.nativeEvent.isComposing || event.keyCode === 229) return
    const count = visibleMatches.length
    if (event.key === 'Escape') {
      event.preventDefault()
      inputRef.current?.focus()
      return
    }
    const next = event.key === 'ArrowDown' ? (index + 1) % count
      : event.key === 'ArrowUp' ? (index - 1 + count) % count
        : event.key === 'Home' ? 0 : event.key === 'End' ? count - 1 : -1
    if (next < 0) return
    event.preventDefault()
    focusResult(next)
  }
  return <div className="master-form-search">
    <label>フォーム内検索<input ref={inputRef} aria-label="フォーム内検索" placeholder="日本語の項目名 / キー / 値" value={query} onChange={(event) => { setQuery(event.target.value); setPagination({ matches, page: 0 }) }} onKeyDown={onInputKeyDown} /></label>
    {search && <div className="master-form-search-results" style={resultsStyle}>
      <p className="master-muted" role="status">{matches.length}件{matches.length > searchPageSize ? ` · ${page * searchPageSize + 1}〜${Math.min((page + 1) * searchPageSize, matches.length)}件を表示` : ''}</p>
      {pages > 1 && <nav className="master-pagination" aria-label="フォーム内検索のページ">
        <button type="button" className="button compact" aria-controls={resultsId} disabled={disabled || page === 0} onClick={() => changePage(page - 1)}>前の検索結果</button>
        <span>{page + 1} / {pages}</span>
        <button type="button" className="button compact" aria-controls={resultsId} disabled={disabled || page + 1 >= pages} onClick={() => changePage(page + 1)}>次の検索結果</button>
      </nav>}
      <ul ref={resultsRef} id={resultsId}>{visibleMatches.map((match, index) => <li key={match.path}><button type="button" className="master-search-result" disabled={disabled} aria-label={match.path + ' に移動'} onKeyDown={(event) => onResultKeyDown(event, index)} onClick={() => { if (match.container) onSelect(match.path); onFocus(match.path); setQuery('') }}><span>{match.label}</span><small><MinecraftText value={match.summary} /></small><code>{match.path}</code></button></li>)}</ul>
    </div>}
  </div>
}

interface DetailsProps {
  value: JsonValue
  path: string
  fields: MasterField[]
  references: MasterReference[]
  schema: JsonObject
  disabled: boolean
  navigationDisabled: boolean
  onSelect: (path: string) => void
  onFocus: (path: string) => void
  onInvalid: (path: string, message: string | null, text?: string) => void
  invalidValues?: Record<string, string>
  focusRequest?: { path: string } | null
  onChange: (value: JsonValue) => void
  visualReferences?: MasterVisualReferences
}

export function MasterDataDetails({ value, path, fields, references, schema, disabled, navigationDisabled, onSelect, onFocus, onInvalid, invalidValues, focusRequest, onChange, visualReferences }: DetailsProps) {
  const selectAndFocus = (nextPath: string) => {
    if (navigationDisabled) return
    onSelect(nextPath)
    onFocus(nextPath)
  }
  const currentPath = closestContainerPointer(value, path)
  const dungeon = isDungeonMaster(visualReferences?.documentPath)
  const skill = isSkillMaster(visualReferences?.documentPath)
  const overview = Boolean(visualReferences) && !currentPath && value !== null && typeof value === 'object' && !Array.isArray(value)
  const current = valueAtPointer(value, currentPath)
  const crumbs = currentPath ? currentPath.split('/').slice(1).map((_, index, segments) => '/' + segments.slice(0, index + 1).join('/')) : []
  const skillSections = overview && skill ? [
    { path: '/name', key: 'name', label: '基本・コスト', count: undefined as number | undefined },
    { path: '/lore', key: 'lore', label: '説明文', count: Array.isArray((value as JsonObject).lore) ? ((value as JsonObject).lore as JsonValue[]).length : undefined },
    { path: '/params', key: 'params', label: '倍率・パラメータ', count: (value as JsonObject).params && typeof (value as JsonObject).params === 'object' && !Array.isArray((value as JsonObject).params) ? Object.keys((value as JsonObject).params as JsonObject).length : undefined },
    { path: '/levels', key: 'levels', label: 'レベル成長', count: Array.isArray((value as JsonObject).levels) ? ((value as JsonObject).levels as JsonValue[]).length : undefined },
    { path: '/learnRequiredItems', key: 'learnRequiredItems', label: '必要アイテム', count: (Array.isArray((value as JsonObject).learnRequiredItems) ? ((value as JsonObject).learnRequiredItems as JsonValue[]).length : 0) + (Array.isArray((value as JsonObject).levelUpRequiredItems) ? ((value as JsonObject).levelUpRequiredItems as JsonValue[]).length : 0) },
    { path: '/allowedSigilIds', key: 'allowedSigilIds', label: 'シジル', count: Array.isArray((value as JsonObject).allowedSigilIds) ? ((value as JsonObject).allowedSigilIds as JsonValue[]).length : undefined },
  ] : null
  const sections = overview && dungeon
    ? dungeonSectionPaths.map(path => ({ path, key: path.slice(1), value: valueAtPointer(value, path) }))
    : children(value, '').filter((child) => structured(child.value))
  const sectionLabel = (pointer: string) => (visualReferences && visualReferenceCollection(visualReferences.documentPath, pointer)?.title)
    || (dungeon && overview && dungeonSectionPaths.includes(pointer) && dungeonSection('')?.[pointer.slice(1)]?.label)
    || nodeLabel(value, schema, fields, pointer)
  const formReferences: MasterVisualReferences | null = visualReferences ? {
    ...visualReferences,
    rootContent: value,
    selectCategorizedItem: (pointer, reference, file) => {
      const target = categorizedItemRow(visualReferences.documentPath, pointer)
      if (!target || navigationDisabled) return
      const row = referenceObject(valueAtPointer(value, target.rowPath))
      if (!row) return
      const prefixes = visualReferences.referencePrefixes
      const id = referenceId(reference, target.definition.kind, prefixes)
      const updated = setCollectionReference(row, target.definition, id, file, prefixes)
      if (updated !== row) onChange(replaceAtPointer(value, target.rowPath, updated))
    },
  } : null
  return <section className="master-node-editor" aria-label="マスター項目の編集">
    <div className="master-form-navigation">
      <nav className="master-section-links" aria-label="編集セクション">
        <button type="button" className={'button compact ' + (!currentPath && !overview ? 'active' : '')} aria-current={!currentPath && !overview ? 'page' : undefined} disabled={navigationDisabled} onClick={() => overview && skill ? onFocus('') : selectAndFocus('')}>{overview && skill ? '性能サマリー' : '基本情報'}</button>
        {skillSections
          ? skillSections.map((section) => <button type="button" key={section.path} className="button compact" disabled={navigationDisabled} title={section.key} onClick={() => onFocus(section.path)}>{section.label}{section.count !== undefined && <small>{section.count} 件</small>}</button>)
          : sections.map((section) => <button type="button" key={section.path} className={'button compact ' + (currentPath === section.path || currentPath.startsWith(section.path + '/') ? 'active' : '')} aria-current={currentPath === section.path || currentPath.startsWith(section.path + '/') ? 'page' : undefined} disabled={navigationDisabled} title={section.key} onClick={() => overview ? onFocus(section.path) : selectAndFocus(section.path)}>{sectionLabel(section.path)}{Array.isArray(section.value) && <small>{section.value.length} 件</small>}</button>)}
      </nav>
      <MasterDataSearch value={value} fields={fields} schema={schema} disabled={navigationDisabled} onSelect={overview ? () => {} : onSelect} onFocus={onFocus} dungeon={dungeon} />
    </div>
    {currentPath && <nav className="master-breadcrumbs" aria-label="現在の階層">
      <button type="button" className="text-button" disabled={navigationDisabled} onClick={() => selectAndFocus('')}>基本情報</button>
      {crumbs.map((crumb) => <Fragment key={crumb}><span aria-hidden="true">›</span><button type="button" className="text-button" disabled={navigationDisabled} aria-current={crumb === currentPath ? 'page' : undefined} onClick={() => selectAndFocus(crumb)}>{sectionLabel(crumb)}</button></Fragment>)}
    </nav>}
    {!(overview && skill) && <div className="master-node-heading"><h3 tabIndex={-1} data-node-heading data-master-field-path={overview ? '' : undefined} title={currentPath || undefined}>{sectionLabel(currentPath)}</h3>{!visualReferences && currentPath && <code>{currentPath}</code>}</div>}
    <fieldset className="master-form-lock" disabled={disabled}>
      <MasterVisualReferencesContext.Provider value={formReferences}>
        {overview && skill && formReferences ? (
          <SkillMasterOverview
            value={value as JsonObject}
            fields={fields}
            references={references}
            schema={schema}
            visualReferences={formReferences}
            onInvalid={onInvalid}
            invalidValues={invalidValues}
            focusRequest={focusRequest}
            onNavigate={selectAndFocus}
            navigationDisabled={navigationDisabled}
            readOnly={disabled}
            onChange={next => onChange(next)}
          />
        ) : (
          <MasterDataForm key={currentPath} value={current === undefined ? value : current} path={currentPath} fields={fields} references={references} schema={schemaAtPointer(schema, currentPath, value)} rootSchema={schema}
            dungeonRoomSize={dungeon ? valueAtPointer(value, '/generation/roomSize') : undefined}
            onInvalid={onInvalid} invalidValues={invalidValues} focusRequest={focusRequest} onNavigate={selectAndFocus} navigationDisabled={navigationDisabled} readOnly={disabled} onChange={(next) => onChange(replaceAtPointer(value, currentPath, next))} />
        )}
      </MasterVisualReferencesContext.Provider>
    </fieldset>
  </section>
}
