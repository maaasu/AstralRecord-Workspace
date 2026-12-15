import { useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { masterDataApi } from '../api/masterDataApi'
import type { PlanningWorld } from '../api/spawnerPlanningApi'
import { isRunning, toolJobApi, type ToolCapabilities, type ToolRun } from '../api/toolJobApi'
import { usePanelDocument } from '../docking/dockPanel'
import { stripMinecraftFormatting } from '../utils/minecraft'
import { Modal } from './Modal'
import { toolError } from './ToolRunDetails'
import './confirmationDialog.css'

interface Props {
  active: boolean
  capabilities?: ToolCapabilities
  capabilitiesError?: string
  worlds: PlanningWorld[]
  selectedWorld?: PlanningWorld
  onPublished: (worldId: string) => void
  onStarted?: () => void
  onOpenHistory?: (id: string) => void
}

interface TrackedRun {
  worldId: string
  result: ToolRun
}

export function DevWorldMapRefresh({
  active, capabilities, capabilitiesError, worlds, selectedWorld, onPublished, onStarted, onOpenHistory,
}: Props) {
  const document = usePanelDocument()
  const [open, setOpen] = useState(false)
  const [target, setTarget] = useState('')
  const [masterWorlds, setMasterWorlds] = useState<PlanningWorld[]>([])
  const [catalogError, setCatalogError] = useState('')
  const [loadingCatalog, setLoadingCatalog] = useState(false)
  const [starting, setStarting] = useState(false)
  const [startError, setStartError] = useState('')
  const [tracked, setTracked] = useState<TrackedRun>()
  const [statusError, setStatusError] = useState('')
  const submission = useRef(false)
  const reported = useRef('')
  const running = tracked !== undefined && isRunning(tracked.result)
  const runId = tracked?.result.id
  const worldId = tracked?.worldId
  const enabled = capabilities?.enabled === true
  const options = new Map([...worlds, ...(selectedWorld ? [selectedWorld] : []), ...masterWorlds].map(world => [world.id, world.name]))
  const disabledReason = capabilitiesError || capabilities?.reason || '実行ツールの利用可否を確認しています。'

  useEffect(() => {
    if (!open) return
    let live = true
    setLoadingCatalog(true)
    void masterDataApi.files('60.features.world').then(files => {
      if (!live) return
      setMasterWorlds(files.flatMap(file => file.id && !file.parseError
        ? [{ id: file.id, name: file.name ? stripMinecraftFormatting(file.name) : file.id }] : []))
    }).catch(reason => {
      if (live) setCatalogError(`ワールドマスターを取得できませんでした。 ${toolError(reason)}`)
    }).finally(() => { if (live) setLoadingCatalog(false) })
    return () => { live = false }
  }, [open])

  useEffect(() => {
    if (!active && !starting) setOpen(false)
  }, [active, starting])

  useEffect(() => {
    if (!enabled) return
    const controller = new AbortController()
    void toolJobApi.runs(controller.signal).then(runs => {
      if (controller.signal.aborted) return
      const run = runs.find(run => run.toolId === 'world-map' && run.plan.worldId && isRunning(run))
      if (run?.plan.worldId) {
        const restored = { worldId: run.plan.worldId, result: run }
        setTracked(current => current ?? restored)
      }
    }).catch(() => {})
    return () => controller.abort()
  }, [enabled])

  useEffect(() => {
    if (!runId || !worldId || !running) return
    const controller = new AbortController()
    let retry: ReturnType<typeof setTimeout> | undefined
    const update = async () => {
      try {
        const run = await toolJobApi.run(runId, controller.signal)
        if (controller.signal.aborted) return
        setTracked({ worldId, result: run })
        setStatusError('')
        if (isRunning(run)) retry = setTimeout(() => void update(), 1100)
      } catch (reason) {
        if (controller.signal.aborted) return
        setStatusError(`進捗を取得できませんでした。再取得します。 ${toolError(reason)}`)
        retry = setTimeout(() => void update(), 2500)
      }
    }
    void update()
    return () => { controller.abort(); clearTimeout(retry) }
  }, [runId, running, worldId])

  useEffect(() => {
    if (!tracked || tracked.result.status !== 'succeeded' || reported.current === tracked.result.id) return
    reported.current = tracked.result.id
    onPublished(tracked.worldId)
  }, [tracked, onPublished])

  function openConfirmation() {
    setCatalogError('')
    setMasterWorlds([])
    setStartError('')
    setTarget(selectedWorld?.id ?? '')
    setOpen(true)
  }

  async function start() {
    if (!enabled || !target || submission.current || running) return
    submission.current = true
    setStarting(true)
    setStartError('')
    let planId: string | undefined
    try {
      const plan = await toolJobApi.plan({ toolId: 'world-map', worldId: target })
      if (!plan.canRun) {
        setStartError(plan.warnings.join('\n') || plan.summary.join('\n') || '地図の更新に必要な設定を確認してください。')
        return
      }
      planId = plan.id
      const result = await toolJobApi.start(plan.id, ['restartDev'])
      setStatusError('')
      setTracked({ worldId: target, result })
      setOpen(false)
      onStarted?.()
    } catch (reason) {
      // A lost start response can still leave a job in progress.
      const results = planId ? await toolJobApi.runs().catch(() => []) : []
      const result = results.find(run => run.plan.id === planId)
      if (result) {
        setStatusError('')
        setTracked({ worldId: target, result })
        setOpen(false)
        onStarted?.()
      } else {
        setStartError(toolError(reason))
      }
    } finally {
      setStarting(false)
      submission.current = false
    }
  }

  return <div className="sp-dev-map-refresh">
    <button type="button" className="button" disabled={!enabled || starting || running}
      title={enabled ? undefined : disabledReason} onClick={openConfirmation}>Dev の地図を更新</button>
    {tracked && <div className="sp-dev-map-status">
      <span role={tracked.result.status === 'failed' || tracked.result.status === 'interrupted' ? 'alert' : 'status'}>
        {options.get(tracked.worldId) ?? tracked.worldId}の地図
        {running ? 'を更新中…' : tracked.result.status === 'succeeded' ? 'を更新しました。' : 'の更新が完了しませんでした。'}
      </span>
      {onOpenHistory && <button type="button" className="text-button"
        onClick={() => onOpenHistory(tracked.result.id)}>実行履歴を見る</button>}
    </div>}
    {statusError && <p className="sp-muted" role="status">{statusError}</p>}
    {active && open && createPortal(
      <Modal ariaLabel="Dev の地図を更新" className="confirmation-dialog sp-dev-map-dialog"
        ownerDocument={document} closeDisabled={starting} onClose={() => setOpen(false)}>
        <header className="modal-header"><h2>Dev の地図を更新</h2></header>
        <div className="modal-body">
          <p>地図を更新するには Dev サーバーの再起動が必要です。Dev を正常停止してワールドをコピーし、再起動します。その後、コピーから地図を生成します。停止中は Dev に接続できません。実行しますか？</p>
          <label>更新するワールド
            <select value={target} disabled={starting} onChange={event => { setTarget(event.target.value); setStartError('') }}>
              <option value="">{loadingCatalog ? 'ワールドを読み込み中…' : 'ワールドを選択'}</option>
              {[...options].map(([id, name]) => <option key={id} value={id}>{name === id ? id : `${name} (${id})`}</option>)}
            </select>
          </label>
          {catalogError && <p className="sp-muted" role="status">{catalogError}</p>}
          {startError && <p className="sp-dev-map-error" role="alert">{startError}</p>}
          {starting && <p role="status">更新の設定と実行条件を確認しています…</p>}
          {running && <p role="status">Dev の地図の更新が実行中です。</p>}
        </div>
        <footer className="modal-footer">
          <button type="button" className="button" disabled={starting} onClick={() => setOpen(false)}>キャンセル</button>
          <button type="button" className="button danger" disabled={!enabled || !target || starting || running} onClick={() => void start()}>実行する</button>
        </footer>
      </Modal>, document.body,
    )}
  </div>
}
