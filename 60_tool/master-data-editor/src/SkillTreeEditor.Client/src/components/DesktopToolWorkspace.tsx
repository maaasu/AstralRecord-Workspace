import { createContext, useCallback, useContext, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react'
import {
  isRunning,
  stalePlanReason,
  toolJobApi,
  type DirectToolSettings,
  type MaintenanceDistributionOptions,
  type MaintenanceDistributionSelection,
  type ToolCapabilities,
  type ReleaseCandidate, type ReleaseKind,
  type ToolId,
  type ToolPage,
  type ToolPlan,
  type ToolPlanSettings,
  type ToolRun,
  type ToolSettings,
} from '../api/toolJobApi'
import { ReleasePickers, useReleaseCatalog } from './ReleaseManagement'
import { toolGroups, toolIds, toolJobLabel, toolSpecs } from '../data/desktopTools'
import type { MaintenanceSavedOptions } from './MaintenanceDistributionFields'
import { displayToolDate, RunStatus, ToolPlanDetails, ToolRunDetails, toolError } from './ToolRunDetails'
import { defaultToolSettings, ToolSettingsFields } from './ToolSettingsFields'
import './desktopTools.css'

function useRunHistory(enabled: boolean, visible: boolean, externalRevision = 0) {
  const [runs, setRuns] = useState<ToolRun[]>()
  const [error, setError] = useState('')
  const [selectedRunId, selectRun] = useState('')
  const [refreshKey, setRefreshKey] = useState(0)
  const generation = useRef(0)
  const refresh = () => setRefreshKey(++generation.current)

  useEffect(() => {
    if (!enabled) return
    const controller = new AbortController()
    const isCurrent = () => !controller.signal.aborted && generation.current === refreshKey
    let retry: ReturnType<typeof setTimeout> | undefined
    const update = async () => {
      if (!isCurrent()) return
      try {
        const result = await toolJobApi.runs(controller.signal)
        if (!isCurrent()) return
        setRuns(result)
        setError('')
        if (result.some(isRunning)) retry = setTimeout(() => void update(), 1100)
      } catch (reason) {
        if (!isCurrent()) return
        setError(toolError(reason))
        retry = setTimeout(() => void update(), 2500)
      }
    }
    void update()
    return () => { controller.abort(); clearTimeout(retry) }
  }, [enabled, refreshKey, visible, externalRevision])

  return { runs, error, selectedRunId, selectRun, refresh, onStarted: (run: ToolRun) => {
    setRuns(current => [run, ...(current ?? []).filter(entry => entry.id !== run.id)])
    refresh()
  } }
}

const RunHistoryContext = createContext<ReturnType<typeof useRunHistory> | undefined>(undefined)

export function DesktopToolRunHistoryProvider({ enabled, externalRevision, children }: { enabled: boolean; externalRevision?: number; children: ReactNode }) {
  const history = useRunHistory(enabled, true, externalRevision)
  return <RunHistoryContext.Provider value={history}>{children}</RunHistoryContext.Provider>
}

interface DesktopToolWorkspaceProps {
  page: ToolPage
  visible: boolean
  capabilities?: ToolCapabilities
  capabilitiesError?: string
  onRetryCapabilities: () => void
  hasUnsavedSource: boolean
  onOpenHistory: (id: string) => void
  historyRunId?: string
  release?: ReleaseCandidate
  onManage?: () => void
}

export function DesktopToolWorkspace({ page, visible, capabilities, capabilitiesError, onRetryCapabilities, hasUnsavedSource, onOpenHistory, historyRunId, release, onManage }: DesktopToolWorkspaceProps) {
  const sharedHistory = useContext(RunHistoryContext)
  const localHistory = useRunHistory(!sharedHistory && capabilities?.enabled === true, visible)
  const history = sharedHistory ?? localHistory
  const workspace = useRef<HTMLElement>(null)
  const historyDetails = useRef<HTMLDivElement>(null)
  const runs = history.runs
  const selectHistory = history.selectRun
  const selected = runs?.find(run => run.id === history.selectedRunId)
  const selectedId = selected?.id
  const [visitedPages, setVisitedPages] = useState<ToolId[]>(page === 'history' ? [] : [page])
  useEffect(() => {
    if (page !== 'history') setVisitedPages(current => current.includes(page) ? current : [...current, page])
  }, [page])
  useLayoutEffect(() => {
    if (workspace.current) workspace.current.scrollTop = 0
  }, [page])
  useLayoutEffect(() => {
    if (!visible || page !== 'history' || !selectedId || !workspace.current || !historyDetails.current) return
    const pane = workspace.current
    const paneBounds = pane.getBoundingClientRect()
    const detailsBounds = historyDetails.current.getBoundingClientRect()
    if (detailsBounds.top < paneBounds.top || detailsBounds.top + 100 > paneBounds.bottom)
      pane.scrollTop += detailsBounds.top - paneBounds.top
  }, [page, selectedId, visible])
  useEffect(() => {
    if (page === 'history' && historyRunId) selectHistory(historyRunId)
  }, [historyRunId, page, selectHistory])

  const showHistory = (id: string) => { selectHistory(id); onOpenHistory(id) }

  if (!capabilities?.enabled) return <main ref={workspace} className="tool-workspace">
    <h1>{page === 'history' ? '実行履歴' : toolSpecs[page].label}</h1>
    {capabilitiesError ? <div className="tool-note error" role="alert"><p>{capabilitiesError}</p><button type="button" className="button" onClick={onRetryCapabilities}>再取得</button></div>
      : <p className="tool-note">{capabilities ? capabilities.reason || '実行ツールはデスクトップアプリで利用できます。' : '実行ツールの利用可否を確認しています…'}</p>}
  </main>

  const activeRuns = runs?.filter(isRunning) ?? []
  return <main ref={workspace} className="tool-workspace">
    {history.error && <div className="tool-note error" role="alert"><p>実行状況を取得できませんでした。{history.error}</p><button type="button" className="button" onClick={history.refresh}>再取得</button></div>}
    {toolIds.filter(id => id === page || visitedPages.includes(id)).map(id => <div key={id} hidden={page !== id}>
      <ToolOperation id={id} release={release} onManage={onManage} ready={Boolean(history.runs) && !history.error} hasUnsavedSource={hasUnsavedSource}
        latestRun={runs?.find(run => run.toolId === id)} activeRuns={activeRuns} visible={visible && page === id}
        onStarted={history.onStarted} onRefresh={history.refresh} onOpenHistory={showHistory} />
    </div>)}
    {page === 'history' && <>
      <div className="tool-heading"><div><h1>実行履歴</h1><p className="tool-muted">このワークスペースで実行した処理とログを確認します。</p></div><button type="button" className="button" onClick={history.refresh}>更新</button></div>
      <section className="tool-panel">
        {runs?.length ? <div className="tool-table-wrap tool-history-list"><table className="tool-table">
          <thead><tr><th scope="col">開始日時</th><th scope="col">処理</th><th scope="col">結果</th><th scope="col">詳細</th></tr></thead>
          <tbody>{runs.map(run => <tr key={run.id}>
            <td><time dateTime={run.startedAtUtc}>{displayToolDate(run.startedAtUtc)}</time></td>
            <td>{toolJobLabel(run.toolId)}</td>
            <td><RunStatus status={run.status} /></td>
            <td><button type="button" className="text-button" aria-expanded={selected?.id === run.id}
              onClick={() => selectHistory(current => current === run.id ? '' : run.id)}>{selected?.id === run.id ? '詳細を閉じる' : '詳細を表示'}</button></td>
          </tr>)}</tbody>
        </table></div> : <p className="tool-empty">{history.runs ? 'まだ実行履歴がありません。' : '実行履歴を読み込んでいます…'}</p>}
      </section>
      {selected && visible && <div ref={historyDetails} className="tool-history-details">
        <ToolRunDetails key={selected.id} run={selected} onRefresh={history.refresh} />
        <ToolPlanDetails heading="実行時の計画" plan={selected.plan} />
      </div>}
    </>}
  </main>
}

function ToolOperation({ id, release, onManage, ready, hasUnsavedSource, latestRun, activeRuns, visible, onStarted, onRefresh, onOpenHistory }: {
  id: ToolId; release?: ReleaseCandidate; onManage?: () => void; ready: boolean; hasUnsavedSource: boolean; latestRun?: ToolRun; activeRuns: ToolRun[]; visible: boolean
  onStarted: (run: ToolRun) => void; onRefresh: () => void; onOpenHistory: (id: string) => void
}) {
  const [settings, setSettings] = useState<ToolSettings>(defaultToolSettings[id])
  const [maintenanceCatalog, setMaintenanceCatalog] = useState<MaintenanceDistributionOptions>()
  const [maintenanceSelection, setMaintenanceSelection] = useState<MaintenanceDistributionSelection | null>(null)
  const [plan, setPlan] = useState<ToolPlan>()
  const [planNotice, setPlanNotice] = useState('')
  const previewRequest = useRef(0)
  const [checked, setChecked] = useState<string[]>([])
  const [reviewed, setReviewed] = useState(false)
  const [pending, setPending] = useState<'plan' | 'start'>()
  const [error, setError] = useState('')
  const [expiredId, setExpiredId] = useState('')
  const inFlight = useRef(false)
  const directRequestId = useRef<string>(undefined)
  const maintenance = id === '16'
  const networkDeploy = id === '12' && settings.toolId === '12' && settings.networkMode === 'Deploy'
  const requiresReview = id === 'api-resourcepack-dev' || id === '05' || id === '06' || id === '09' || maintenance || networkDeploy
  const spec = toolSpecs[id]
  const expired = requiresReview && plan && (plan.id === expiredId || Date.parse(plan.expiresAtUtc) <= Date.now())
  const activeRun = activeRuns.find(run => run.toolId === id)
  const otherRuns = activeRuns.filter(run => run.toolId !== id)
  const displayedRun = activeRun ?? latestRun
  const disabled = !ready || Boolean(activeRun) || Boolean(pending)
  const missingDistribution = maintenance && !maintenanceSelection?.distributionSelection.length

  useEffect(() => {
    if (!requiresReview || !plan) return
    const timeout = setTimeout(() => setExpiredId(plan.id), Math.max(0, Date.parse(plan.expiresAtUtc) - Date.now()))
    return () => clearTimeout(timeout)
  }, [plan, requiresReview])

  useLayoutEffect(() => {
    // タブが非表示になった後に届く計画は、元のタブを再表示しても採用しない。
    return () => { previewRequest.current++ }
  }, [visible])
  const clearPlan = useCallback(() => {
    previewRequest.current++
    setPlan(undefined)
    setPlanNotice('')
    setError('')
    setChecked([])
    setReviewed(false)
  }, [])
  const updateSettings = (next: ToolSettings) => {
    directRequestId.current = undefined
    setSettings(next)
    clearPlan()
  }
  const updateMaintenanceSelection = useCallback((next: MaintenanceDistributionSelection | null) => {
    setMaintenanceSelection(next)
    clearPlan()
  }, [clearPlan])
  const applyMaintenanceSavedOptions = useCallback((saved: MaintenanceSavedOptions) => {
    setSettings(current => {
      if (current.toolId !== '16') return current
      const nextWorkflowMode = saved.workflowMode ?? current.workflowMode
      return {
        ...current,
        workflowMode: nextWorkflowMode,
        seedMasterData: nextWorkflowMode === 'DeployOnly' ? 'Config' : (saved.seedMasterData ?? current.seedMasterData),
      }
    })
    clearPlan()
  }, [clearPlan])
  const catalog = useReleaseCatalog(visible && (maintenance || id === '05'))
  const [choices, setChoices] = useState<Partial<Record<ReleaseKind, string>>>({})
  useLayoutEffect(() => {
    if (!release || (release.kind === 'Api' ? id !== '05' : !maintenance)) return
    setChoices(previous => ({ ...previous, [release.kind]: release.releaseId }))
    clearPlan()
  }, [release, id, maintenance, clearPlan])
  const required: ReleaseKind[] = []
  if (id === '05') required.push('Api')
  if (settings.toolId === '16') {
    if (maintenanceCatalog?.options.some(option => (option.kind === 'Runtime' || option.kind === 'Scripts')
      && maintenanceSelection?.distributionSelection.includes(option.id))) required.push('Minestom')
    if (maintenanceCatalog?.options.some(option => (option.kind === 'World' || option.kind === 'PlacementSync')
      && maintenanceSelection?.distributionSelection.includes(option.id))) required.push('World')
    if (settings.workflowMode === 'Full' && (settings.seedMasterData === 'Enable'
      || settings.seedMasterData === 'Config' && maintenanceCatalog?.defaultSeedMasterData)) required.push('Filebase')
  }
  const request: ToolPlanSettings | null = (() => {
    if (required.some(kind => catalog.busy || !catalog.items.some(item => item.kind === kind && !item.legacy && item.confirmedAtUtc
      && item.releaseId === choices[kind]))) return null
    if (settings.toolId === '05') return { ...settings, apiReleaseId: choices.Api! }
    if (settings.toolId === '16') {
      if (!maintenanceSelection) return null
      return {
        toolId: settings.toolId,
        seedMasterData: settings.seedMasterData,
        workflowMode: settings.workflowMode,
        recovery: settings.recovery,
        ...maintenanceSelection,
        ...(required.includes('World') && { worldReleaseId: choices.World }),
        ...(required.includes('Minestom') && { minestomReleaseId: choices.Minestom }),
        ...(required.includes('Filebase') && { filebaseReleaseId: choices.Filebase }),
      }
    }
    return settings
  })()
  const fetchPlan = async (settings: ToolPlanSettings, generation: number, reason?: string) => {
    setPending('plan')
    try {
      const current = await toolJobApi.plan(settings)
      if (generation !== previewRequest.current) return
      setPlan(current)
      if (reason !== undefined) setPlanNotice(reason + ' 最新の計画を取得しました。内容を再確認してください。')
    } catch (failure) {
      if (generation !== previewRequest.current) return
      setError(reason === undefined ? toolError(failure)
        : reason + ' 最新の計画を取得できませんでした。' + toolError(failure))
    }
  }
  const requestPlan = async () => {
    if (disabled || missingDistribution || !request || inFlight.current) return
    inFlight.current = true
    clearPlan()
    try {
      await fetchPlan(request, previewRequest.current)
    } finally {
      inFlight.current = false
      setPending(undefined)
    }
  }

  const confirmed = plan?.canRun && (plan.confirmations.length ? plan.confirmations.every(item => checked.includes(item.id)) : reviewed)
  const canStart = !disabled && !missingDistribution && Boolean(request) && (!requiresReview || (confirmed && !expired))
  const start = async () => {
    if (!canStart || !request || inFlight.current) return
    inFlight.current = true
    setPending('start')
    clearPlan()
    const generation = previewRequest.current
    try {
      if (requiresReview) {
        if (plan) onStarted(await toolJobApi.start(plan.id, checked))
      } else {
        // Reuse the request ID when the result of a previous start is unknown.
        directRequestId.current ??= crypto.randomUUID()
        const run = await toolJobApi.startDirect(directRequestId.current, request as DirectToolSettings)
        directRequestId.current = undefined
        onStarted(run)
      }
    } catch (reason) {
      const stale = requiresReview && plan ? stalePlanReason(reason) : undefined
      if (stale !== undefined) {
        if (generation === previewRequest.current) await fetchPlan(request, generation, stale)
        return
      }
      if (generation === previewRequest.current) setError(toolError(reason))
      onRefresh()
    } finally {
      inFlight.current = false
      setPending(undefined)
    }
  }

  const steps = <ol className="tool-steps">{spec.steps.map(step => <li key={step}>{step}</li>)}</ol>

  return <>
    <div className="tool-heading">
      <div><h1 className={`release-${toolGroups.find(group => group.ids.includes(id))?.area}`}>{spec.label}</h1><p className="tool-muted">{spec.description}</p></div>
      {activeRun ? <RunStatus status={activeRun.status} /> : (id === '09' || networkDeploy) && plan && !expired && <span className="tool-badge">{plan.canRun === false ? '実行条件を確認' : '計画を確認'}</span>}
    </div>
    <div className={maintenance ? 'tool-maintenance-settings' : 'tool-settings-grid'}>
      <section className="tool-panel">
        <h2>実行設定</h2>
        <fieldset className="tool-settings" disabled={disabled} aria-label="実行設定">
          <ToolSettingsFields
            value={settings}
            onChange={updateSettings}
            maintenanceSelection={maintenanceSelection}
            onMaintenanceSelectionChange={updateMaintenanceSelection}
            maintenanceCatalog={maintenanceCatalog}
            onMaintenanceCatalogLoaded={setMaintenanceCatalog}
            onApplyMaintenanceSavedOptions={applyMaintenanceSavedOptions}
          />
          {required.length > 0 && <ReleasePickers kinds={required} choices={choices} catalog={catalog}
            onManage={onManage} onChange={(kind, releaseId) => { setChoices(previous => ({ ...previous, [kind]: releaseId })); clearPlan() }} />}
        </fieldset>
      </section>
      {!maintenance && <section className="tool-panel">
        <h2>処理の流れ</h2>
        {steps}
      </section>}
    </div>
    {planNotice && <p className="tool-note warning" role="status">{planNotice}</p>}
    {plan && <ToolPlanDetails plan={plan} />}
    {hasUnsavedSource && id === '03' && <p className="tool-note warning">未保存のマスタ編集があります。実行には保存済みのファイルを使用します。</p>}
    {otherRuns.length > 0 && <ul className="tool-note tool-active-runs" aria-label="ほかの実行中の処理">
      {otherRuns.map(run => <li key={run.id}>
        <button type="button" className="text-button" onClick={() => onOpenHistory(run.id)}>{toolJobLabel(run.toolId)}の実行履歴を表示</button>
        <RunStatus status={run.status} />
      </li>)}
    </ul>}
    {requiresReview && plan?.canRun && !expired && <fieldset className="tool-confirmations" disabled={disabled}>
      <legend>実行前の確認</legend>
      {plan.confirmations.length ? plan.confirmations.map(confirmation => <label key={confirmation.id}>
        <input type="checkbox" checked={checked.includes(confirmation.id)} onChange={event => {
          const selected = event.target.checked
          setChecked(current => selected ? [...current, confirmation.id] : current.filter(item => item !== confirmation.id))
        }} /><span>{confirmation.label}</span>
      </label>) : <label><input type="checkbox" checked={reviewed} onChange={event => setReviewed(event.target.checked)} /><span>実行計画を確認しました</span></label>}
    </fieldset>}
    {requiresReview && plan?.canRun === false && <p className="tool-note warning" role="status">この計画は実行条件を満たしていません。</p>}
    {expired && <p className="tool-note warning" role="status">計画の有効期限が切れました。設定を確認して計画を更新してください。</p>}
    {error && <p className="tool-note error" role="alert">{error}</p>}
    <div className={maintenance ? 'tool-actions tool-maintenance-actions' : 'tool-actions'}>
      {(!maintenance || plan && !expired) && <span className="tool-muted">{requiresReview && plan && !expired && `有効期限 ${displayToolDate(plan.expiresAtUtc)}`}</span>}
      <div className="tool-button-row">
        <button type="button" className={maintenance && !plan ? 'button primary' : 'button'} disabled={disabled || missingDistribution || !request} onClick={() => void requestPlan()}>
          {pending === 'plan' ? '計画を取得中…' : plan ? '計画を更新' : requiresReview ? '実行計画を確認' : '実行計画を表示'}
        </button>
        <button type="button" className="button primary" disabled={!canStart} onClick={() => void start()}>
          {pending === 'start' ? '実行を開始中…' : spec.action}
        </button>
      </div>
    </div>
    {maintenance && <details className="tool-panel tool-disclosure"><summary>処理の流れ</summary>{steps}</details>}
    {visible && displayedRun && (!activeRun && (pending || plan || error)
      ? <div className="tool-panel tool-actions">
          <span>前回の実行結果　{displayToolDate(displayedRun.startedAtUtc)}　<RunStatus status={displayedRun.status} /></span>
          <button type="button" className="text-button" onClick={() => onOpenHistory(displayedRun.id)}>実行履歴を見る</button>
        </div>
      : <ToolRunDetails key={displayedRun.id} run={displayedRun} onRefresh={onRefresh} onOpenHistory={() => onOpenHistory(displayedRun.id)} />)}
  </>
}
