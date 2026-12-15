import { useEffect, useRef, useState } from 'react'
import {
  toolJobApi,
  type MaintenanceDistributionOption,
  type MaintenanceDistributionOptions,
  type MaintenanceDistributionSelection,
  type MaintenanceSeedMode,
  type MaintenanceWorkflowMode,
} from '../api/toolJobApi'
import { toolError } from './ToolRunDetails'

const kindLabels: Record<MaintenanceDistributionOption['kind'], string> = {
  Runtime: 'サーバー本体 (Minestom)',
  Scripts: 'スキルバンドル (TypeScript)',
  Data: '配置データ (YAML)',
  World: 'ワールド地形',
  PlacementSync: 'ワールド配置 DB 同期',
}

export interface MaintenanceSavedOptions {
  seedMasterData?: MaintenanceSeedMode | null
  workflowMode?: MaintenanceWorkflowMode | null
}

export function MaintenanceDistributionFields({
  selection,
  onChange,
  onCatalogLoaded,
  onApplySavedOptions,
}: {
  selection: MaintenanceDistributionSelection | null
  onChange: (selection: MaintenanceDistributionSelection | null) => void
  onCatalogLoaded?: (catalog: MaintenanceDistributionOptions) => void
  onApplySavedOptions?: (options: MaintenanceSavedOptions) => void
}) {
  const [catalog, setCatalog] = useState<MaintenanceDistributionOptions>()
  const [error, setError] = useState('')
  const [reload, setReload] = useState(0)
  const [configurationChanged, setConfigurationChanged] = useState(false)
  const previousSelection = useRef<MaintenanceDistributionSelection | null>(null)
  const onCatalogLoadedRef = useRef(onCatalogLoaded)
  onCatalogLoadedRef.current = onCatalogLoaded

  useEffect(() => {
    const controller = new AbortController()
    void toolJobApi.maintenanceOptions(controller.signal).then(result => {
      if (controller.signal.aborted) return
      const before = previousSelection.current
      const changed = before !== null && before.distributionConfigurationDigest !== result.configurationDigest
      const options = result.options
      const standardOptions = options.filter(option => option.kind !== 'World')
      const defaultOptions = standardOptions.length > 0 ? standardOptions : options
      const selectedOptions = before
        ? options.filter(option => !changed && before.distributionSelection.includes(option.id))
        : defaultOptions
      const next = {
        distributionConfigurationDigest: result.configurationDigest,
        distributionSelection: selectedOptions.map(option => option.id),
      }
      previousSelection.current = next
      setConfigurationChanged(changed)
      setCatalog(result)
      onCatalogLoadedRef.current?.(result)
      onChange(next)
    }).catch(reason => {
      if (!controller.signal.aborted) setError(toolError(reason))
    })
    return () => controller.abort()
  }, [onChange, reload])

  const refresh = () => {
    onChange(null)
    setCatalog(undefined)
    setError('')
    setReload(current => current + 1)
  }

  if (error) return <div className="tool-note error" role="alert">
    <p>配布候補を取得できませんでした。{error}</p>
    <button type="button" className="button" onClick={refresh}>再取得</button>
  </div>
  if (!catalog) return <p className="tool-muted" role="status">配布候補を読み込んでいます…</p>

  const options = catalog.options
  const optionIds = options.map(option => option.id)
  const standardIds = options.filter(option => option.kind !== 'World').map(option => option.id)
  const selected = new Set(optionIds.filter(id => selection?.distributionSelection.includes(id)))
  const saved = catalog.savedSelection
  const choose = (ids: Iterable<string>) => {
    const requested = new Set(ids)
    const next = {
      distributionConfigurationDigest: catalog.configurationDigest,
      distributionSelection: optionIds.filter(id => requested.has(id)),
    }
    previousSelection.current = next
    setConfigurationChanged(false)
    onChange(next)
  }
  const applySaved = () => {
    if (!saved?.length) return
    choose(saved)
    onApplySavedOptions?.({
      seedMasterData: catalog.savedSeedMasterData,
      workflowMode: catalog.savedWorkflowMode,
    })
  }
  const selectionMessage = configurationChanged
    ? '配布設定が変わりました。配布対象を選び直してください。'
    : '配布対象を1件以上選択してください。'

  return <div className="tool-distribution">
    <div className="tool-button-row">
      {standardIds.length > 0 && standardIds.length < optionIds.length && <button type="button" className="button"
        onClick={() => choose(standardIds)}>標準移行（ワールド除く）</button>}
      <button type="button" className="button" disabled={selected.size === options.length}
        onClick={() => choose(optionIds)}>全選択</button>
      <button type="button" className="button" disabled={!selected.size} onClick={() => choose([])}>全解除</button>
      <button type="button" className="button" onClick={refresh}>候補を再取得</button>
      {!!saved?.length && <button type="button" className="button" onClick={applySaved}>前回の選択を適用</button>}
    </div>
    {options.length ? <>
      <p className="tool-muted" role="status">
        {selected.size ? `${selected.size} / ${options.length} 件選択中` : selectionMessage}
      </p>
      <div className="tool-distribution-list" role="region" aria-label="配布候補" tabIndex={0}>
        {(Object.entries(kindLabels) as [MaintenanceDistributionOption['kind'], string][]).map(([kind, label]) => {
          const group = options.filter(option => option.kind === kind)
          if (!group.length) return null
          const groupIds = group.map(option => option.id)
          const allSelected = groupIds.every(id => selected.has(id))
          const toggleGroup = () => {
            const next = new Set(selected)
            if (allSelected) groupIds.forEach(id => next.delete(id))
            else groupIds.forEach(id => next.add(id))
            choose(next)
          }
          return <fieldset key={kind}>
            <legend>
              <span>{label}</span>
              {group.length > 1 && <button type="button" className="text-button tool-group-toggle" onClick={toggleGroup}>
                {allSelected ? 'カテゴリ解除' : 'カテゴリ全選択'}
              </button>}
            </legend>
            {group.map(option => <label className="tool-distribution-option" key={option.id}>
              <input type="checkbox" checked={selected.has(option.id)} onChange={event => {
                const next = new Set(selected)
                if (event.target.checked) next.add(option.id)
                else next.delete(option.id)
                choose(next)
              }} />
              <span><strong>{option.label}</strong><small>{option.source} → {option.destination}</small></span>
            </label>)}
          </fieldset>
        })}
      </div>
    </> : <p className="tool-muted" role="status">有効な配布候補がありません。maintenance.local.json を確認してください。</p>}
  </div>
}
