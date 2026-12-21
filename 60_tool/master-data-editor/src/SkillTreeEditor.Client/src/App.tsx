import { lazy, Suspense, useEffect, useLayoutEffect, useState, type ReactNode } from 'react'
import { editorApi, request } from './api/editorApi'
import { isAndroidEditor } from './androidEditor'
import { AndroidDisplayScale, useAndroidDisplayScale } from './androidDisplayScale'
import { LiveWebSettings } from './components/LiveWebSettings'
import { ReleaseManagement } from './components/ReleaseManagement'
import { toolJobApi, type ReleaseCandidate, type ToolCapabilities } from './api/toolJobApi'
import { DesktopToolRunHistoryProvider, DesktopToolWorkspace } from './components/DesktopToolWorkspace'
import { MasterQuickSearch } from './components/MasterQuickSearch'
import { Modal } from './components/Modal'
import { toolGroups, toolSpecs } from './data/desktopTools'
import { DockCommandMenu } from './docking/DockCommandMenu'
import { DockIcon } from './docking/DockIcon'
import { DockWindowButton, DockWorkspace, getDesktopBridge, workspaceLayoutKey, type DesktopBridge } from './docking/DockWorkspace'
import { DockPanelContent, dockPanels, editorPages, editorPageGroups, editorPageDescriptions, isPage, isToolPage, useDocking, type DockPanelId, type EditorPage, type Page } from './docking/dockPanel'
import './docking/editorCommandBar.css'
import './masterData.css'
import './androidEditor.css'

const MasterDataEditor = lazy(() => import('./components/MasterDataEditor').then((module) => ({ default: module.MasterDataEditor })))
const MasterAnalytics = lazy(() => import('./components/MasterAnalytics').then((module) => ({ default: module.MasterAnalytics })))
const TelemetryWorkspace = lazy(() => import('./components/telemetry/TelemetryWorkspace').then((module) => ({ default: module.TelemetryWorkspace })))
const SkillTreeWorkspace = lazy(() => import('./components/SkillTreeWorkspace').then((module) => ({ default: module.SkillTreeWorkspace })))
const SpawnerPlanningWorkspace = lazy(() => import('./components/SpawnerPlanningWorkspace').then((module) => ({ default: module.SpawnerPlanningWorkspace })))
const GameFlowWorkspace = lazy(() => import('./components/GameFlowWorkspace').then((module) => ({ default: module.GameFlowWorkspace })))
const ProjectTopology = lazy(() => import('./components/ProjectTopology'))
const ReleaseNotes = lazy(() => import('./components/ReleaseNotes').then(module => ({ default: module.ReleaseNotes })))
const ProgressionDesignWorkspace = lazy(() => import('./components/ProgressionDesignWorkspace').then((module) => ({ default: module.ProgressionDesignWorkspace })))
const GitWorkspace = lazy(() => import('./components/GitWorkspace').then(module => ({ default: module.GitWorkspace })))

function AppIcon({ path }: { path: string }) {
  return <svg viewBox="0 0 24 24" aria-hidden="true"><path d={path} /></svg>
}

const filePanelIds = ['master-folders', 'master-files', 'master-validation'] as const

function EditorCommandBar({ desktop, workspaceRoot, branch, page, selectPage, onOpenMaster }: {
  desktop?: DesktopBridge
  workspaceRoot?: string
  branch?: string
  page: Page
  selectPage: (page: Page) => void
  onOpenMaster: (path: string) => void
}) {
  const { api, activeId, visible, open, show, close, reset } = useDocking()!
  const navigationVisible = visible.has('navigation')
  const panelCommand = (id: DockPanelId) => ({ label: dockPanels[id], run: () => isPage(id) ? selectPage(id) : show(id) })
  const workspaceName = workspaceRoot?.split(/[\\/]/).filter(Boolean).at(-1) ?? workspaceRoot
  const viewLabel = dockPanels[activeId ?? page]
  return <header className="editor-command-bar">
    {!desktop && <div className="editor-command-brand">
      <img src="/app-icon.svg" alt="" /><strong>AstralRecord マスターデータエディタ</strong>
    </div>}
    <div className="editor-command-row">
      <div className="editor-command-actions" role="group" aria-label="パネル表示">
        <button type="button" className="editor-command-button" title="編集ナビゲーション" aria-label="編集ナビゲーション" aria-pressed={navigationVisible}
          onClick={() => navigationVisible ? close('navigation') : show('navigation', open.has('navigation'))}>
          <DockIcon name="sidebar" /><span>編集ナビ</span>
        </button>
        <DockCommandMenu label="パネル" className="editor-command-button editor-command-panel" align="start" groups={[
          ...editorPageGroups.map(group => ({ label: group.label, commands: group.pages
            .filter(id => id !== 'release-notes' || desktop).map(panelCommand) })),
          { label: 'マスターの一覧・検証', commands: filePanelIds.map(panelCommand) },
          ...toolGroups.map(group => ({ label: group.label, commands: [
            ...group.ids.map(panelCommand), ...(desktop && group.area === 'shared' ? [panelCommand('live-web')] : []),
          ] })),
          { commands: [panelCommand('history')] },
          { commands: [{ label: 'レイアウトを初期化', run: reset }] },
        ]}><span>パネル</span><DockIcon name="chevron" /></DockCommandMenu>
        <DockWindowButton api={api} panel={activeId ? api?.getPanel(activeId) : undefined} />
      </div>
      <div className="editor-command-context">
        <span className="editor-command-view" title={viewLabel}>{viewLabel}</span>
        <MasterQuickSearch onOpen={onOpenMaster} />
        {desktop && <button type="button" className="editor-command-button" aria-label="Android接続"
          onClick={() => desktop.postMessage('android-connections')}>Android接続</button>}
        <div className="editor-command-workspace">
          {desktop ? <button type="button" className="editor-command-button editor-command-workspace-button" title={workspaceRoot || 'ワークスペースを変更'}
            aria-label="ワークスペースを変更" onClick={() => desktop.postMessage('select-workspace')}>
            <DockIcon name="folder" /><span>ワークスペース</span>
            {workspaceName && <span className="editor-command-path">{workspaceName}</span>}
            <DockIcon name="chevron" />
          </button> : workspaceRoot && <span className="editor-command-path" title={workspaceRoot}>{workspaceRoot}</span>}
          {branch && <span className="editor-command-branch" title={branch}>{branch}</span>}
        </div>
      </div>
    </div>
  </header>
}

export default function App() {
  return isAndroidEditor() ? <AndroidWorkspace /> : <DockedEditor />
}

function AndroidWorkspace() {
  const displayScale = useAndroidDisplayScale()
  useLayoutEffect(() => {
    document.documentElement.dataset.editorPlatform = 'android'
    return () => { delete document.documentElement.dataset.editorPlatform }
  }, [])
  return <div className="android-editor-shell">
    <WorkspaceViews androidDisplayScale={displayScale} />
  </div>
}

function DockedEditor() {
  const [workspaceRoot, setWorkspaceRoot] = useState('')
  const desktop = getDesktopBridge()
  useEffect(() => {
    let live = true
    void editorApi.metadata().then(metadata => { if (live) setWorkspaceRoot(metadata.workspaceRoot) }).catch(() => {})
    return () => { live = false }
  }, [])
  return <div className="master-app-shell">
    <DockWorkspace desktop={desktop} layoutKey={workspaceLayoutKey(workspaceRoot)}>
      <WorkspaceViews workspaceRoot={workspaceRoot} desktop={desktop} />
    </DockWorkspace>
  </div>
}

function WorkspaceNavigation({ page, dirtyByPage, selectPage, operationsAllowed, android = false }: {
  page: Page
  dirtyByPage: Record<EditorPage, boolean>
  selectPage: (page: Page) => void
  operationsAllowed: boolean
  android?: boolean
}) {
  return <div id="workspace-navigation" className="master-app-sidebar">
    <nav aria-label="開発ツール">
      {editorPageGroups.filter(group => operationsAllowed || !group.pages.includes('git')).map(group => <div key={group.label} role="group" aria-label={group.label}>
        <span className="workspace-nav-label">{group.label}</span>
        {group.pages.filter(id => id === 'release-notes' ? !android && getDesktopBridge() : !android || id !== 'telemetry').map(id => {
          const item = editorPages.find(item => item.id === id)!
          return <button key={id} type="button" className="workspace-nav-item" title={editorPageDescriptions[id]} aria-label={`${item.label}${dirtyByPage[id] ? ' ●' : ''}`} aria-pressed={page === id} aria-current={page === id ? 'page' : undefined} onClick={() => selectPage(id)}>
            <AppIcon path={item.icon} /><span>{item.label}</span>{dirtyByPage[id] && <b className="workspace-nav-dirty" aria-hidden="true">●</b>}
          </button>
        })}
      </div>)}
    </nav>
    {operationsAllowed && <>
      <nav aria-label="ビルド・反映">
        {toolGroups.map(group => <div key={group.area} role="group" aria-label={group.label}>
          <span className={'workspace-nav-label release-' + group.area}>{group.label}</span>
          {group.ids.map(id => <button key={id} type="button" className="workspace-nav-item" aria-current={page === id ? 'page' : undefined} onClick={() => selectPage(id)}>
            <span>{toolSpecs[id].label}</span>
          </button>)}
          {!android && group.area === 'shared' && getDesktopBridge() && <button type="button" className="workspace-nav-item"
            aria-current={page === 'live-web' ? 'page' : undefined} onClick={() => selectPage('live-web')}>Web の参照先設定</button>}
        </div>)}
      </nav>
      <button type="button" className="workspace-nav-item workspace-history-link" aria-current={page === 'history' ? 'page' : undefined} onClick={() => selectPage('history')}>
        <AppIcon path="M3 12a9 9 0 1 1 3 6.7 M3 5v7h7 M12 7v5l3 2" /><span>実行履歴</span>
      </button>
    </>}
  </div>
}

const isOperationsPage = (page: Page) => page === 'git' || page === 'live-web' || page === 'releases' || isToolPage(page)

function WorkspaceViews({ workspaceRoot = '', desktop, androidDisplayScale }: {
  workspaceRoot?: string
  desktop?: DesktopBridge
  androidDisplayScale?: ReturnType<typeof useAndroidDisplayScale>
}) {
  const docking = useDocking()
  const activeId = docking?.activeId
  const [androidPage, setAndroidPage] = useState<Page>('master')
  const [androidVisited, setAndroidVisited] = useState<ReadonlySet<Page>>(() => new Set(['master']))
  const [navigationOpen, setNavigationOpen] = useState(false)
  const [mobileOperations, setMobileOperations] = useState<boolean>()
  const [mobileOperationsError, setMobileOperationsError] = useState(false)
  const [mobileOperationsRequest, setMobileOperationsRequest] = useState(0)
  const android = androidDisplayScale !== undefined
  const operationsAllowed = !android || mobileOperations === true
  const [lastPage, setLastPage] = useState<Page>('master')
  const page = android ? androidPage : activeId && isPage(activeId) ? activeId : lastPage
  const visited = docking?.visited ?? androidVisited
  const isVisible = (id: Page) => android ? page === id : docking?.visible.has(id) === true
  useEffect(() => { if (activeId && isPage(activeId)) setLastPage(activeId) }, [activeId])

  const [masterRequest, setMasterRequest] = useState<{ path: string; pointer: string; requestId: number }>()
  const [masterDirty, setMasterDirty] = useState(false)
  const [treeDirty, setTreeDirty] = useState(false)
  const [designDirty, setDesignDirty] = useState(false)
  const [placementDirty, setPlacementDirty] = useState(false)
  const [flowDirty, setFlowDirty] = useState(false)
  const [analyticsDirty, setAnalyticsDirty] = useState(false)
  const [notesDirty, setNotesDirty] = useState(false)
  const [capabilities, setCapabilities] = useState<ToolCapabilities>()
  const [capabilitiesError, setCapabilitiesError] = useState('')
  const [capabilitiesRequest, setCapabilitiesRequest] = useState(0)
  const [release, setRelease] = useState<ReleaseCandidate>()
  const [historyRunId, setHistoryRunId] = useState<string>()
  const [toolHistoryRevision, setToolHistoryRevision] = useState(0)
  const dirtyByPage: Record<EditorPage, boolean> = {
    master: masterDirty,
    design: designDirty,
    skilltree: treeDirty,
    analytics: analyticsDirty,
    telemetry: false,
    flow: flowDirty,
    topology: false,
    spawner: placementDirty,
    git: false,
    releases: false,
    'live-web': false,
    'release-notes': notesDirty,
  }
  const dirty = masterDirty || treeDirty || designDirty || placementDirty || flowDirty || analyticsDirty || notesDirty
  useLayoutEffect(() => {
    window.astralEditorHasUnsavedChanges = () => dirty
    return () => { delete window.astralEditorHasUnsavedChanges }
  }, [dirty])
  useEffect(() => {
    if (!android) return
    const controller = new AbortController()
    void request<{ operationsAllowed: boolean }>('/api/mobile/capabilities', { signal: controller.signal, cache: 'no-store' }).then(result => {
      if (controller.signal.aborted) return
      if (typeof result?.operationsAllowed !== 'boolean') throw new Error()
      setMobileOperations(result.operationsAllowed)
      setMobileOperationsError(false)
      if (!result.operationsAllowed) setAndroidPage(current => isOperationsPage(current) ? 'master' : current)
    }).catch(() => {
      if (!controller.signal.aborted) setMobileOperationsError(true)
    })
    return () => controller.abort()
  }, [android, mobileOperationsRequest])
  useEffect(() => {
    if (!operationsAllowed) return
    let live = true
    void toolJobApi.capabilities().then(result => {
      if (!live) return
      setCapabilities(result)
      setCapabilitiesError('')
    }).catch((reason: unknown) => {
      if (live) setCapabilitiesError(reason instanceof Error ? reason.message : String(reason))
    })
    return () => { live = false }
  }, [operationsAllowed, capabilitiesRequest])

  const selectPage = (next: Page) => {
    if (next === 'release-notes' && !desktop) return
    if (!android) { docking?.show(next); return }
    if (next === 'telemetry') return
    if (!operationsAllowed && isOperationsPage(next)) return
    setAndroidVisited(current => current.has(next) ? current : new Set([...current, next]))
    setAndroidPage(next)
    setNavigationOpen(false)
  }
  const openMaster = (path: string, pointer = '') => {
    setMasterRequest(current => ({ path, pointer, requestId: (current?.requestId ?? 0) + 1 }))
    selectPage('master')
  }
  const retryCapabilities = () => { setCapabilitiesError(''); setCapabilitiesRequest(value => value + 1) }
  const openToolHistory = (id: string) => { setHistoryRunId(id); selectPage('history') }
  const displayRoot = workspaceRoot || capabilities?.workspaceRoot
  const navigation = <WorkspaceNavigation page={page} dirtyByPage={dirtyByPage} selectPage={selectPage} operationsAllowed={operationsAllowed} android={android} />
  const reloadMobileOperations = () => setMobileOperationsRequest(value => value + 1)
  const navigationButton = <button type="button" className="editor-command-button" aria-haspopup="dialog" aria-expanded={navigationOpen}
    aria-label="編集ナビゲーション" onClick={() => { reloadMobileOperations(); setNavigationOpen(true) }}>
    <DockIcon name="sidebar" /><span>編集ナビ</span>
  </button>
  const showPage = (id: Page, content: ReactNode) => {
    if (android) return <div className="master-app-content android-workspace-pane" key={id} hidden={!isVisible(id)}>{content}</div>
    return <DockPanelContent key={id} id={id}><div className="master-app-content">{content}</div></DockPanelContent>
  }
  const master = <MasterDataEditor active={isVisible('master')} onDirtyChange={setMasterDirty} onOpenSkillTree={() => selectPage('skilltree')} openRequest={masterRequest}
    android={android} androidNavigation={android ? navigationButton : undefined}
    headerAction={androidDisplayScale && <AndroidDisplayScale {...androidDisplayScale} />}
    onAndroidBack={() => { selectPage('master'); return true }} />
  const masterLoading = <div className="loading-screen" role="status">エディタを読み込んでいます…</div>
  const toolCapabilities = operationsAllowed ? capabilities : undefined
  const toolCapabilitiesError = operationsAllowed ? capabilitiesError : undefined
  return <>
    {android ? <>
      {page !== 'master' && <header className="android-workspace-heading">
        {navigationButton}
        <MasterQuickSearch onOpen={openMaster} />
        <AndroidDisplayScale {...androidDisplayScale} />
      </header>}
      {navigationOpen && <Modal ariaLabel="編集ナビ" className="android-edit-navigation" onClose={() => setNavigationOpen(false)}>
        <header className="modal-header"><h2>編集ナビ</h2><button type="button" className="button" onClick={() => setNavigationOpen(false)}>閉じる</button></header>
        {navigation}
        {(!operationsAllowed || mobileOperationsError) && <footer className="modal-footer">
          <p role="status">{mobileOperationsError ? '端末の運用権限を確認できませんでした。' : mobileOperations === undefined
            ? '端末の運用権限を確認しています…' : 'Git 管理・ビルド・配布は、PC の「Android接続」でこの端末に許可してください。'}</p>
          <button type="button" className="button" onClick={reloadMobileOperations}>運用権限を再確認</button>
        </footer>}
      </Modal>}
      {showPage('master', <Suspense fallback={masterLoading}>{master}</Suspense>)}
    </> : <>
      <EditorCommandBar desktop={desktop} workspaceRoot={displayRoot} branch={capabilities?.workspaceBranch ?? undefined} page={page} selectPage={selectPage} onOpenMaster={openMaster} />
      <DockPanelContent id="navigation">{navigation}</DockPanelContent>
      <Suspense fallback={<DockPanelContent id="master">{masterLoading}</DockPanelContent>}>{master}</Suspense>
    </>}
    {visited.has('design') && showPage('design', <Suspense fallback={<div className="loading-screen">装備設計を読み込んでいます…</div>}><ProgressionDesignWorkspace active={isVisible('design')} onDirtyChange={setDesignDirty} onOpenMaster={openMaster} /></Suspense>)}
    {visited.has('flow') && showPage('flow', <Suspense fallback={<div className="loading-screen">ゲーム進行フローを読み込んでいます…</div>}><GameFlowWorkspace active={isVisible('flow')} onDirtyChange={setFlowDirty} onOpenMaster={openMaster} /></Suspense>)}
    {visited.has('topology') && showPage('topology', <Suspense fallback={<div className="loading-screen">プロジェクト構成を読み込んでいます…</div>}>
      <ProjectTopology onLiveWeb={desktop ? () => selectPage('live-web') : undefined} active={isVisible('topology')} desktop={desktop} onTool={operationsAllowed ? selectPage : undefined} />
    </Suspense>)}
    {visited.has('skilltree') && showPage('skilltree', <Suspense fallback={<div className="loading-screen">スキルツリーを読み込んでいます…</div>}><SkillTreeWorkspace active={isVisible('skilltree')} onDirtyChange={setTreeDirty} /></Suspense>)}
    {visited.has('analytics') && showPage('analytics', <Suspense fallback={<div className="loading-screen">比較データを読み込んでいます…</div>}><MasterAnalytics onDirtyChange={android ? setAnalyticsDirty : undefined} /></Suspense>)}
    {!android && visited.has('telemetry') && showPage('telemetry', <Suspense fallback={<div className="loading-screen">プレイ統計を読み込んでいます…</div>}><TelemetryWorkspace active={isVisible('telemetry')} onOpenMaster={openMaster} /></Suspense>)}
    {visited.has('spawner') && showPage('spawner',
      <Suspense fallback={<div className="loading-screen">ワールド配置・編集を読み込んでいます…</div>}>
        <SpawnerPlanningWorkspace active={isVisible('spawner')} onDirtyChange={setPlacementDirty}
          toolCapabilities={toolCapabilities} toolCapabilitiesError={toolCapabilitiesError}
          canUpdateMap={operationsAllowed}
          onMapUpdateStarted={() => setToolHistoryRevision(value => value + 1)} onOpenToolHistory={openToolHistory} />
      </Suspense>)}
    {desktop && visited.has('live-web') && showPage('live-web', <LiveWebSettings active={isVisible('live-web')} />)}
    {operationsAllowed && visited.has('releases') && showPage('releases',
      <ReleaseManagement active={isVisible('releases')} onOpen={(id, item) => {
        if (item) setRelease({ ...item })
        if (id === 'history') setHistoryRunId(undefined)
        selectPage(id)
      }} />)}
    {desktop && visited.has('release-notes') && showPage('release-notes',
      <Suspense fallback={<div className="loading-screen" role="status">リリースノートを読み込んでいます…</div>}>
        <ReleaseNotes active={isVisible('release-notes')} onDirtyChange={setNotesDirty} onManage={() => selectPage('releases')} />
      </Suspense>)}
    {operationsAllowed && visited.has('git') && showPage('git',
      <Suspense fallback={<div className="loading-screen" role="status">Git 管理を読み込んでいます…</div>}>
        <GitWorkspace active={isVisible('git')} hasUnsavedChanges={dirty} />
      </Suspense>)}
    {operationsAllowed && <DesktopToolRunHistoryProvider enabled={capabilities?.enabled === true && [...visited].some(isToolPage)} externalRevision={toolHistoryRevision}>
      {[...visited].filter(isToolPage).map(tool => showPage(tool,
        <DesktopToolWorkspace page={tool} release={release} onManage={() => selectPage('releases')} visible={isVisible(tool)} capabilities={capabilities} capabilitiesError={capabilitiesError} onRetryCapabilities={retryCapabilities} hasUnsavedSource={masterDirty || treeDirty || designDirty || flowDirty} historyRunId={tool === 'history' ? historyRunId : undefined} onOpenHistory={openToolHistory} />))}
    </DesktopToolRunHistoryProvider>}
  </>
}
