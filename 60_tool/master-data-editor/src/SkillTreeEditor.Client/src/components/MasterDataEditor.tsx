import { memo, startTransition, useCallback, useEffect, useId, useLayoutEffect, useMemo, useReducer, useRef, useState, type CSSProperties, type ReactNode } from 'react'
import { createPortal } from 'react-dom'
import { handleAndroidDialogBack } from '../androidEditor'
import { AndroidTextCopy } from './AndroidTextCopy'
import { ResizeHandle, usePanelSize } from './ResizeHandle'
import { DockPanelContent, useDocking, usePanelDocument } from '../docking/dockPanel'
import { DockIcon } from '../docking/DockIcon'
import { dispatchInnerTabShortcut, hasBlockingModal, innerTabShortcutEvent, resolveTabShortcut, type TabShortcutAction } from '../docking/tabShortcuts'
import { ResizableTable } from './ResizableTable'
import { ApiError } from '../api/editorApi'
import { masterDataApi } from '../api/masterDataApi'
import { useHistory } from '../state/history'
import { useMasterDataWorkspace, type MasterDataWorkspace } from '../state/masterDataWorkspace'
import { useMasterPredictions, type MasterPredictionSource } from '../state/useMasterPredictions'
import { useMasterReferences } from '../state/masterReferences'
import { filterMasterReferences, indexMasterReferences } from '../data/masterReferenceSearch'
import { currentReferenceFile, referenceId } from '../data/masterReferenceCollection'
import { emptyMasterTabs, masterTabsReducer, type MasterTabStatus, type MasterReferenceTarget } from '../state/masterDataTabs'
import { listMasterDrafts, readMasterDraft, removeMasterDraft, writeMasterDraft, type MasterDraftState, type RecoverableMasterDraft } from '../state/masterDataRecovery'
import type { JsonObject, JsonValue, ValidationIssue, ValidationReport } from '../types/editor'
import type { MasterCategory, MasterDocument, MasterDraft, MasterFileSummary } from '../types/masterData'
import { MasterDataDiff } from './MasterDataDiff'
import { masterDefault } from './MasterDataForm'
import { MasterDataDetails } from './MasterDataNavigation'
import { MasterTabContextMenu } from './MasterTabContextMenu'
import { MasterTabSearch } from './MasterTabSearch'
import { MasterValidationResults } from './MasterValidationResults'
import { Modal } from './Modal'
import { useConfirmationDialog } from './ConfirmationDialog'
import { masterDisplayName } from '../data/masterDataPresentation'
import { closestContainerPointer, parentPointer, valueAtPointer } from '../data/masterDataNavigation'
import { inCategory, isSkillDirectory } from '../data/masterDataFilters'
import { MasterFileBrowser } from './MasterFileBrowser'
import { MasterQuickSearch } from './MasterQuickSearch'
import { nodeSkillIconId } from '../data/nodeEffectPresentation'
import { MinecraftIcon } from './MinecraftIcon'
import { MinecraftText } from './MinecraftText'
import { stripMinecraftFormatting } from '../utils/minecraft'
import { MasterAiAssist } from './MasterAiAssist'
import { MasterAiCompletion } from './MasterAiCompletion'
import { replaceAtPointer } from '../data/masterDataNavigation'
import type { AiBatchGuard, AiEditorSnapshot, AiPaneActions, AiProposal } from '../types/aiAssist'
import './masterAiAssist.css'

type DraftState = MasterDraftState
const emptyDraft: DraftState = { raw: '', content: null, source: 'raw' }
const emptyFields: MasterCategory['fields'] = []
const MasterDocumentForm = memo(MasterDataDetails)
const baseName = (path: string) => path.split('/').at(-1) ?? path
const referenceKindLabel = (kind?: string) => ({ item: 'アイテム', class: 'クラス', skill: 'スキル', mob: 'モブ', gathering: '採集', world: 'ワールド', buff: 'バフ', quest: 'クエスト', loot: 'ドロップ報酬', node: 'ノード', structure: '構造', pet: 'ペット', fishing_fish: '釣り魚', fishing_area: '釣りエリア', fishing_rules: '釣りルール', loot_table: 'ドロップ報酬テーブル', loot_pool: 'ドロップ報酬プール', set_effect: 'セット効果', recipe: 'レシピ', dungeon: 'ダンジョン', guide: 'ガイド', spawner: 'スポナー', status: 'ステータス', tag: 'タグ', mail: 'メール', enchant: 'エンチャント', mob_spawner: 'モブスポナー', gathering_spawner: 'ギャザリング用スポナー', quest_board: 'クエスト掲示板', schema: '定義スキーマ', skilltree: 'スキルツリー' }[kind ?? ''] ?? kind ?? '参照')
const slugOf = (text: string) => text.normalize('NFKC').toLowerCase().replace(/[^a-z0-9_-]+/g, '-').replace(/^-+|-+$/g, '')
const asObject = (value: JsonValue | undefined): JsonObject | undefined => value !== null && typeof value === 'object' && !Array.isArray(value) ? value : undefined
const categoryOptionLabel = (entry: MasterCategory, count: number, categories: MasterCategory[]) => {
  const parts = entry.directory.split('/')
  const ancestor = categories.filter((candidate) => candidate.id !== entry.id && entry.directory.startsWith(`${candidate.directory}/`))
    .sort((a, b) => b.directory.length - a.directory.length)[0]
  const depth = ancestor?.directory.split('/').length ?? 0
  const segment = parts[depth] ?? parts.at(-1) ?? entry.directory
  const number = segment.match(/^(\d+)\./)?.[1]
  const name = entry.label.split(' / ').slice(depth).join(' / ') || entry.label
  return `${'　'.repeat(depth)}${depth ? '└ ' : ''}${number ? `${number} ` : ''}${name} (${count})`
}

interface MasterDataEditorProps {
  active?: boolean
  android?: boolean
  androidNavigation?: ReactNode
  headerAction?: ReactNode
  onAndroidBack?: () => boolean
  onDirtyChange?: (dirty: boolean) => void
  onOpenSkillTree?: () => void
  openRequest?: { path: string; pointer: string; requestId: number }
}

export function MasterDataEditor({ active = true, android = false, androidNavigation, headerAction, onAndroidBack, onDirtyChange, onOpenSkillTree, openRequest }: MasterDataEditorProps) {
  const workspace = useMasterDataWorkspace()
  const { confirm, dialog } = useConfirmationDialog()
  const docking = useDocking()
  const latestDocking = useRef(docking)
  latestDocking.current = docking
  const editorWindow = () => latestDocking.current?.documents.get('master')?.defaultView ?? window
  const browserSize = android ? { min: 300, initial: 400, max: 660, minRemaining: 300 } : { min: 400, initial: 520, max: 1000, minRemaining: 420 }
  const [browserWidth, setBrowserWidth] = usePanelSize(android ? 'tablet-master-browser' : 'master-browser', browserSize.initial, browserSize.min, browserSize.max)
  const [tabsState, dispatch] = useReducer(masterTabsReducer, emptyMasterTabs)
  const tabPrefix = useId()
  const tabButtons = useRef(new Map<string, HTMLButtonElement>())
  const editorHost = useRef<HTMLDivElement>(null)
  const focusAfterClose = useRef(false)
  const latestTabs = useRef(tabsState)
  useLayoutEffect(() => { latestTabs.current = tabsState }, [tabsState])
  const [welcomeDirty, setWelcomeDirty] = useState(false)
  const [welcomeBusy, setWelcomeBusy] = useState(false)
  const [browserDialogOpen, setBrowserDialogOpen] = useState(false)
  const browserActions = useRef(new Map<string, BrowserActions>())
  const aiPanes = useRef(new Map<string, AiPaneActions>())
  const [aiOpen, setAiOpen] = useState(false)
  const [predictWhileTyping, setPredictWhileTyping] = useState(!android)
  const [allowAiFallback, setAllowAiFallback] = useState(false)
  const predictionSource = useMasterPredictions(predictWhileTyping && workspace.catalog !== null, workspace.files, workspace.referenceVersion, workspace.refreshing)
  const [aiDraftRequests, setAiDraftRequests] = useState<Record<string, AiQueuedDraft>>({})
  const latestAiRequests = useRef(aiDraftRequests)
  latestAiRequests.current = aiDraftRequests
  const aiSequence = useRef(0)
  const registerAiPane = useCallback((id: string, actions: AiPaneActions | null) => {
    if (actions) aiPanes.current.set(id, actions); else aiPanes.current.delete(id)
  }, [])
  const aiDraftHandled = useCallback((path: string, requestId: number, reason?: unknown) => {
    const request = latestAiRequests.current[path]
    if (request?.requestId !== requestId) return
    const next = { ...latestAiRequests.current }; delete next[path]
    latestAiRequests.current = next; setAiDraftRequests(next)
    if (reason) request.reject(reason); else request.resolve()
  }, [])
  const registerBrowserActions = useCallback((id: string, actions: BrowserActions | null) => {
    if (actions) browserActions.current.set(id, actions); else browserActions.current.delete(id)
  }, [])
  const [recoverableDrafts, setRecoverableDrafts] = useState<RecoverableMasterDraft[]>([])
  const recoveryRoot = useRef('')
  const [tabMenu, setTabMenu] = useState<{ id: string; x: number; y: number } | null>(null)
  const [tabSearchOpen, setTabSearchOpen] = useState(false)
  const focusAfterSwitch = useRef(false)
  const fileNames = useMemo(() => new Map(workspace.files.map(file => [file.path, file.name])), [workspace.files])
  const displayTabs = useMemo(() => tabsState.tabs.map(tab => ({ ...tab, name: tab.name || fileNames.get(tab.path) || baseName(tab.path) })), [tabsState.tabs, fileNames])
  const latestWelcomeDirty = useRef(false)
  const referenceSequence = useRef(0)
  const referenceHandled = useCallback((id: string, requestId: number) => dispatch({ type: 'referenceHandled', id, requestId }), [])
  const dirty = welcomeDirty || tabsState.tabs.some((tab) => tab.dirty)
  const pendingPreview = useRef<AbortController | null>(null)
  const [previewMessage, setPreviewMessage] = useState<{ error: boolean; text: string } | null>(null)
  useLayoutEffect(() => {
    setPreviewMessage(null)
    return () => pendingPreview.current?.abort()
  }, [tabsState.activeId])
  const openFile = useCallback(async (path: string, document?: MasterDocument, reference?: Omit<MasterReferenceTarget, 'requestId'>, preview = !document) => {
    if (!document && latestWelcomeDirty.current && !(await confirm('未保存の新規原稿を破棄してファイルを開きますか？', { document: editorWindow().document }))) return false
    latestWelcomeDirty.current = false
    setWelcomeDirty(false)
    pendingPreview.current?.abort()
    setPreviewMessage(null)
    const existing = latestTabs.current.tabs.find((tab) => tab.path === path)
    // 読込に成功するまで前のプレビューを残す。待機中の編集・保持は reducer が最新の状態で判定する。
    if (preview && !existing && latestTabs.current.tabs.some(tab => tab.preview && tab.loadState === 'ready')) {
      const controller = new AbortController()
      pendingPreview.current = controller
      setPreviewMessage({ error: false, text: `${baseName(path)} を読み込んでいます…` })
      try {
        document = await masterDataApi.file(path, controller.signal)
        if (controller.signal.aborted) return false
      } catch (reason) {
        if (!controller.signal.aborted) setPreviewMessage({ error: true, text: `${path} を読み込めませんでした。 ${reason instanceof Error ? reason.message : String(reason)}` })
        return false
      } finally {
        if (pendingPreview.current === controller) pendingPreview.current = null
      }
    }
    dispatch({ type: 'open', path, document, preview, referenceTarget: reference ? { ...reference, requestId: ++referenceSequence.current } : undefined })
    latestDocking.current?.show('master')
    if (!android && !latestDocking.current && existing && (!preview || !existing.preview) && window.innerWidth <= 1100) {
      workspace.setSidebarCollapsed(true)
      if (!reference) requestAnimationFrame(() => tabButtons.current.get(existing.id)?.focus())
    }
    return true
  }, [workspace.setSidebarCollapsed, confirm, android])
  const aiPaneForPath = (path: string) => [...aiPanes.current.values()].find(pane => pane.snapshot()?.path === path)
  const captureAiBatch = (paths: string[]): AiBatchGuard => Object.fromEntries(paths.map(path => {
    const pane = aiPaneForPath(path)
    const snapshot = pane?.snapshot() ?? null
    const tab = latestTabs.current.tabs.find(tab => tab.path === path)
    if (latestWelcomeDirty.current || latestAiRequests.current[path] || tab && !snapshot || snapshot && (snapshot.dirty || snapshot.blocked)
      || workspace.catalog && readMasterDraft(workspace.catalog.root, path)) throw new Error(`${path}: 未保存の編集・読込・復元を完了してから再生成してください。`)
    return [path, snapshot]
  }))
  const applyAiBatch = async (proposal: AiProposal, guards: AiBatchGuard) => {
    const path = proposal.path
    if (!Object.hasOwn(guards, path) || !proposal.revision || proposal.beforeRaw === null) throw new Error('生成時の原稿情報がありません。再生成してください。')
    const assertCurrent = () => {
      const snapshot = aiPaneForPath(path)?.snapshot() ?? null
      const expected = guards[path]
      const tab = latestTabs.current.tabs.find(tab => tab.path === path)
      if (latestWelcomeDirty.current || latestAiRequests.current[path] || tab && !snapshot || snapshot && (snapshot.dirty || snapshot.blocked)
        || expected && snapshot?.token !== expected.token || !expected && snapshot
        || workspace.catalog && readMasterDraft(workspace.catalog.root, path)) throw new Error(`${path}: 生成後に編集状態が変更されました。再生成してください。`)
      return snapshot
    }
    assertCurrent()
    const saved = await masterDataApi.file(path)
    if (saved.revision !== proposal.revision || saved.raw !== proposal.beforeRaw) throw new Error(`${path}: 保存済み原稿が更新されました。再生成してください。`)
    const snapshot = assertCurrent()
    if (snapshot) await aiPaneForPath(path)!.apply(proposal.raw, snapshot)
    else {
      // Keep the saved document as the baseline. The pane records the proposal only after loading.
      if (!(await openFile(path, saved))) throw new Error('ファイルを開けませんでした。')
      await new Promise<void>((resolve, reject) => {
        const request = { requestId: ++aiSequence.current, revision: saved.revision, beforeRaw: saved.raw, raw: proposal.raw, resolve, reject }
        const next = { ...latestAiRequests.current, [path]: request }
        latestAiRequests.current = next; setAiDraftRequests(next)
      })
    }
  }
  const openBrowserFile = useCallback((path: string, preview: boolean) => openFile(path, undefined, undefined, preview), [openFile])
  const handledOpenRequest = useRef<number | null>(null)
  useEffect(() => {
    if (!active || !openRequest || handledOpenRequest.current === openRequest.requestId) return
    handledOpenRequest.current = openRequest.requestId
    openFile(openRequest.path, undefined, openRequest.pointer ? { pointer: openRequest.pointer, value: '', locationOnly: true } : undefined)
  }, [active, openRequest, openFile])
  const updateStatus = useCallback((id: string, status: MasterTabStatus) => {
    if (id === 'welcome') { latestWelcomeDirty.current = status.dirty; setWelcomeDirty(status.dirty); setWelcomeBusy(status.busy) }
    else dispatch({ type: 'status', id, status })
  }, [])
  const recoveryHandled = useCallback((path: string) => setRecoverableDrafts((current) => current.filter((entry) => entry.document.path !== path)), [])
  const closeTab = async (id: string, deleted = false) => {
    const tab = latestTabs.current.tabs.find((entry) => entry.id === id)
    if (!tab || !deleted && (tab.busy || tab.dirty && !(await confirm(`${tab.path}\n未保存の編集内容を破棄してタブを閉じますか？`, { document: editorWindow().document })))) return
    const current = latestTabs.current.tabs.find((entry) => entry.id === id)
    if (!current || !deleted && current.busy) return
    if (latestTabs.current.tabs.length === 1) workspace.setSidebarCollapsed(false)
    if (deleted || current.dirty) discardTabDrafts([current.path])
    if (!deleted || latestTabs.current.activeId === id) focusAfterClose.current = true
    dispatch({ type: 'close', id })
  }
  const closeTabs = async (ids: string[]) => {
    const targets = latestTabs.current.tabs.filter((tab) => ids.includes(tab.id))
    if (!targets.length || targets.some((tab) => tab.busy)) return
    const unsaved = targets.filter((tab) => tab.dirty)
    if (unsaved.length && !(await confirm(`未保存の編集内容を破棄してタブを閉じますか？\n${unsaved.map((tab) => `${stripMinecraftFormatting(tab.name) || baseName(tab.path)} · ${tab.path}`).join('\n')}`, { document: editorWindow().document }))) return
    const closing = latestTabs.current.tabs.filter((tab) => ids.includes(tab.id))
    if (closing.some((tab) => tab.busy || tab.dirty && !unsaved.some((entry) => entry.id === tab.id))) return
    if (targets.length === latestTabs.current.tabs.length) workspace.setSidebarCollapsed(false)
    discardTabDrafts(unsaved.map((tab) => tab.path))
    focusAfterClose.current = true
    dispatch({ type: 'closeMany', ids: targets.map((tab) => tab.id) })
  }
  const discardTabDrafts = (paths: string[]) => {
    if (!paths.length) return
    const root = workspace.catalog?.root
    if (root) paths.forEach((path) => removeMasterDraft(root, path))
    setRecoverableDrafts((current) => current.filter((entry) => !paths.includes(entry.document.path)))
  }
  const dismissTabMenu = useCallback((restoreFocus = false) => {
    if (restoreFocus && tabMenu) tabButtons.current.get(tabMenu.id)?.focus()
    setTabMenu(null)
  }, [tabMenu])
  useEffect(() => { if (!active) { setTabMenu(null); setTabSearchOpen(false) } }, [active])
  useEffect(() => {
    if (!focusAfterSwitch.current || tabSearchOpen) return
    tabButtons.current.get(tabsState.activeId)?.focus()
    focusAfterSwitch.current = false
  }, [tabsState.activeId, tabSearchOpen])
  const menuIndex = tabsState.tabs.findIndex((tab) => tab.id === tabMenu?.id)
  const tabCommands = menuIndex < 0 ? [] : [
    { label: 'タブを保持', disabled: !tabsState.tabs[menuIndex].preview, run: () => dispatch({ type: 'pin', id: tabsState.tabs[menuIndex].id }) },
    ...[
      { label: '閉じる', targets: [tabsState.tabs[menuIndex]] },
      { label: 'すべてのタブを閉じる', targets: tabsState.tabs },
      { label: 'このタブ以外を閉じる', targets: tabsState.tabs.filter((tab) => tab.id !== tabMenu?.id) },
      { label: '右側のタブを閉じる', targets: tabsState.tabs.slice(menuIndex + 1) },
      { label: '左側のタブを閉じる', targets: tabsState.tabs.slice(0, menuIndex) },
      { label: '保存済みのタブを閉じる', targets: tabsState.tabs.filter((tab) => !tab.dirty) },
    ].map(({ label, targets }) => ({ label, disabled: !targets.length || targets.some((tab) => tab.busy), run: () => closeTabs(targets.map((tab) => tab.id)) })),
  ]
  useEffect(() => { onDirtyChange?.(dirty) }, [dirty, onDirtyChange])
  const selectedTab = tabsState.tabs.find(tab => tab.id === tabsState.activeId)
  const selectedBusy = selectedTab?.busy || welcomeBusy
  useLayoutEffect(() => {
    if (!android) return
    window.astralEditorBack = () => {
      if (handleAndroidDialogBack()) return true
      if (!active) return onAndroidBack?.() ?? false
      if (tabMenu) { setTabMenu(null); return true }
      if (selectedBusy) return true
      if (workspace.sidebarCollapsed) {
        workspace.setSidebarCollapsed(false)
        return true
      }
      return false
    }
    return () => { delete window.astralEditorBack }
  }, [active, android, onAndroidBack, selectedBusy, tabMenu, workspace.sidebarCollapsed, workspace.setSidebarCollapsed])
  useEffect(() => {
    if (!workspace.catalog || recoveryRoot.current === workspace.catalog.root) return
    recoveryRoot.current = workspace.catalog.root
    setRecoverableDrafts(listMasterDrafts(workspace.catalog.root))
  }, [workspace.catalog])
  useEffect(() => {
    const unload = (event: BeforeUnloadEvent) => { if (dirty) { event.preventDefault(); event.returnValue = '' } }
    window.addEventListener('beforeunload', unload)
    return () => window.removeEventListener('beforeunload', unload)
  }, [dirty])
  const closeTabRef = useRef(closeTab)
  closeTabRef.current = closeTab
  const isDocked = Boolean(docking)
  const masterWindow = docking?.documents.get('master')?.defaultView ?? window
  useEffect(() => {
    const onInnerShortcut = (rawEvent: Event) => {
      const event = rawEvent as CustomEvent<TabShortcutAction>
      const action = event.detail
      if (!active) return
      if (browserDialogOpen || aiOpen || tabSearchOpen || tabMenu || hasBlockingModal(masterWindow.document)) {
        event.preventDefault()
        return
      }
      const { tabs, activeId } = latestTabs.current
      if (action === 'close-tab') {
        if (!activeId) return
        event.preventDefault()
        void closeTabRef.current(activeId)
        return
      }
      if (tabs.length < 2) return
      const currentIndex = tabs.findIndex(tab => tab.id === activeId)
      if (currentIndex < 0) return
      event.preventDefault()
      const delta = action === 'next-tab' ? 1 : -1
      const nextId = tabs[(currentIndex + delta + tabs.length) % tabs.length].id
      focusAfterSwitch.current = true
      dispatch({ type: 'select', id: nextId })
    }
    masterWindow.addEventListener(innerTabShortcutEvent, onInnerShortcut)
    if (isDocked) return () => masterWindow.removeEventListener(innerTabShortcutEvent, onInnerShortcut)
    const onStandaloneKeyDown = (event: KeyboardEvent) => {
      const match = resolveTabShortcut(event)
      if (!match) return
      event.preventDefault()
      if (match.action === 'close-tab' && match.repeat) return
      dispatchInnerTabShortcut(masterWindow, match.action)
    }
    masterWindow.addEventListener('keydown', onStandaloneKeyDown)
    return () => {
      masterWindow.removeEventListener(innerTabShortcutEvent, onInnerShortcut)
      masterWindow.removeEventListener('keydown', onStandaloneKeyDown)
    }
  }, [active, aiOpen, browserDialogOpen, isDocked, masterWindow, tabMenu, tabSearchOpen])
  useEffect(() => { tabButtons.current.get(tabsState.activeId)?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' }) }, [tabsState.activeId])
  useEffect(() => {
    if (!focusAfterClose.current) return
    const target = tabButtons.current.get(tabsState.activeId) ?? editorHost.current?.querySelector<HTMLButtonElement>('.master-browser button:not(:disabled)')
    target?.focus(); focusAfterClose.current = false
  }, [tabsState.activeId, tabsState.tabs.length])
  if (workspace.loading) return <DockPanelContent id="master"><div className="loading-screen"><p>Filebaseのカテゴリとファイルを読み込んでいます…</p></div></DockPanelContent>
  const runBrowserAction = (kind: keyof BrowserActions) => {
    docking?.show('master')
    browserActions.current.get(tabsState.activeId || 'welcome')?.[kind]()
  }
  const browser = <MasterFileBrowser android={android} workspace={workspace} selectedPath={selectedTab?.path} busy={selectedTab ? selectedTab.busy || selectedTab.loadState === 'loading' : welcomeBusy} active={docking ? docking.visible.has('master-files') || docking.visible.has('master-folders') : active} onOpen={openBrowserFile} onNew={() => runBrowserAction('create')} onImport={() => runBrowserAction('import')} onDialogChange={setBrowserDialogOpen} />
  const documentArea = <section className="master-document-area" aria-label="マスターの編集領域">
    {!android && !tabsState.tabs.length && <button type="button" className="button master-ai-entry" disabled={welcomeBusy} onClick={() => setAiOpen(true)}>AIアシスト</button>}
    {active && aiOpen && <MasterAiAssist categories={workspace.catalog?.categories ?? []} files={workspace.files} categoryId={workspace.categoryId} current={() => aiPanes.current.get(latestTabs.current.activeId || 'welcome')} source={aiPaneForPath} captureBatch={captureAiBatch} applyBatch={applyAiBatch} predictWhileTyping={predictWhileTyping} onPredictionChange={setPredictWhileTyping} allowAiFallback={allowAiFallback} onAiFallbackChange={setAllowAiFallback} onClose={() => setAiOpen(false)} />}
    {tabsState.tabs.length > 0 && <div className="master-tab-bar"><div className="master-document-tabs" role="tablist" aria-label="開いているマスターファイル">{displayTabs.map((tab, index) => {
      const selected = tab.id === tabsState.activeId
      const name = tab.name
      const loadLabel = tab.loadState === 'loading' ? '読込中' : tab.loadState === 'error' ? '読込失敗' : ''
      return <div className={'master-document-tab ' + (selected ? 'selected' : '') + (tab.preview ? ' preview' : '')} key={tab.id} role="presentation" onContextMenu={(event) => { event.preventDefault(); setTabMenu({ id: tab.id, x: event.clientX, y: event.clientY }) }} onAuxClick={(event) => { if (event.button === 1) { event.preventDefault(); closeTab(tab.id) } }}>
        <button type="button" role="tab" id={`${tabPrefix}-${tab.id}`} aria-controls={`${tabPrefix}-${tab.id}-panel`} aria-selected={selected} aria-label={[stripMinecraftFormatting(name), loadLabel, tab.preview ? 'プレビュー' : '', tab.dirty ? '未保存' : ''].filter(Boolean).join(' · ')} tabIndex={selected ? 0 : -1}
          ref={(element) => { if (element) tabButtons.current.set(tab.id, element); else tabButtons.current.delete(tab.id) }}
          title={tab.path} onClick={() => dispatch({ type: 'select', id: tab.id })} onDoubleClick={() => dispatch({ type: 'pin', id: tab.id })} onKeyDown={(event) => {
            if (event.key === 'ContextMenu' || event.shiftKey && event.key === 'F10') {
              event.preventDefault()
              const rect = event.currentTarget.getBoundingClientRect()
              setTabMenu({ id: tab.id, x: rect.left, y: rect.bottom }); return
            }
            const nextIndex = event.key === 'ArrowRight' ? (index + 1) % tabsState.tabs.length : event.key === 'ArrowLeft' ? (index - 1 + tabsState.tabs.length) % tabsState.tabs.length : event.key === 'Home' ? 0 : event.key === 'End' ? tabsState.tabs.length - 1 : -1
            if (nextIndex < 0) return
            event.preventDefault()
            const nextId = tabsState.tabs[nextIndex].id
            dispatch({ type: 'select', id: nextId }); tabButtons.current.get(nextId)?.focus()
          }}><span><MinecraftText value={name} />{tab.preview && <span className="master-tab-preview-label" aria-hidden="true">プレビュー</span>}{tab.dirty && <b className="master-tab-dirty" aria-hidden="true">●</b>}</span><small>{loadLabel && <span className="master-tab-load-state" aria-hidden="true">{loadLabel} · </span>}{baseName(tab.path)}</small></button>
        {android && tab.preview && <button type="button" className="master-tab-pin" aria-label={`${baseName(tab.path)} のタブを保持`}
          onClick={() => dispatch({ type: 'pin', id: tab.id })}>保持</button>}
        <button type="button" className="master-tab-close" aria-label={`${baseName(tab.path)} のタブを閉じる`} disabled={tab.busy} onClick={() => closeTab(tab.id)}>×</button>
      </div>
    })}</div><button type="button" className="button master-tab-search-trigger" aria-label="開いているファイルを検索" aria-haspopup="dialog" aria-expanded={tabSearchOpen} onClick={() => { setTabMenu(null); setTabSearchOpen(true) }}>{android ? `タブ ${tabsState.tabs.length}` : `タブを検索 (${tabsState.tabs.length})`}</button></div>}
    {active && tabSearchOpen && <MasterTabSearch tabs={displayTabs} activeId={tabsState.activeId} onClose={() => setTabSearchOpen(false)} onSelect={id => {
      focusAfterSwitch.current = true
      setTabSearchOpen(false)
      dispatch({ type: 'select', id })
      if (!android && !docking && window.innerWidth <= 1100) workspace.setSidebarCollapsed(true)
    }} />}
    {active && tabMenu && tabCommands.length > 0 && <MasterTabContextMenu x={tabMenu.x} y={tabMenu.y} commands={tabCommands} onDismiss={dismissTabMenu} />}
    {tabsState.tabs.length ? tabsState.tabs.map((tab) => <div className="master-editor-panel" key={tab.id} id={`${tabPrefix}-${tab.id}-panel`} role="tabpanel" aria-labelledby={`${tabPrefix}-${tab.id}`} hidden={tab.id !== tabsState.activeId}>
      <MasterDataEditorPane android={android} workspace={workspace} tabId={tab.id} preview={tab.preview} initialPath={tab.path} initialDocument={tab.initialDocument} referenceTarget={tab.referenceTarget} onReferenceHandled={referenceHandled} selected={tab.id === tabsState.activeId} active={active && tab.id === tabsState.activeId} onOpenFile={openFile} onCloseTab={() => closeTab(tab.id, true)} onTabStatus={updateStatus} onRegisterBrowserActions={registerBrowserActions} browserDialogOpen={browserDialogOpen || tabSearchOpen || aiOpen} onRecoveryHandled={recoveryHandled} onOpenSkillTree={onOpenSkillTree} onAiOpen={() => setAiOpen(true)} onRegisterAiPane={registerAiPane} aiDraftRequest={aiDraftRequests[tab.path]} onAiDraftHandled={aiDraftHandled} predictWhileTyping={predictWhileTyping} onPredictionChange={setPredictWhileTyping} predictionSource={predictionSource} allowAiFallback={allowAiFallback} />
    </div>) : <div className="master-editor-panel"><MasterDataEditorPane android={android} workspace={workspace} tabId="welcome" active={active} onOpenFile={openFile} onCloseTab={() => {}} onTabStatus={updateStatus} onRegisterBrowserActions={registerBrowserActions} browserDialogOpen={browserDialogOpen || aiOpen} onRecoveryHandled={recoveryHandled} onOpenSkillTree={onOpenSkillTree} onAiOpen={() => setAiOpen(true)} onRegisterAiPane={registerAiPane} onAiDraftHandled={aiDraftHandled} /></div>}
  </section>
  const workspaceNotices = <>
    {previewMessage && <div className={`master-message master-global-message ${previewMessage.error ? 'error' : ''}`} role={previewMessage.error ? 'alert' : 'status'}><span>{previewMessage.text}</span>{previewMessage.error && <button type="button" className="button compact subtle" onClick={() => setPreviewMessage(null)}>閉じる</button>}</div>}
    {(workspace.error || workspace.notice) && <div className={`master-message master-global-message ${workspace.error ? 'error' : 'success'}`} role={workspace.error ? 'alert' : 'status'}><span>{workspace.error || workspace.notice}</span><button type="button" className="button compact subtle" onClick={() => { workspace.setError(''); workspace.setNotice('') }}>閉じる</button></div>}
    {workspace.error && !workspace.catalog && <div className="master-empty"><p>マスターを読み込めませんでした。接続を確認して再試行してください。</p><button type="button" className="button" disabled={workspace.refreshing} onClick={() => void workspace.refresh().catch((reason) => workspace.setError(reason instanceof Error ? reason.message : String(reason)))}>再試行</button></div>}
    {recoverableDrafts.length > 0 && <details className="master-recovery-list"><summary>復元できる未保存の下書き · {recoverableDrafts.length} 件</summary><p>{android ? 'この端末に保存された下書きです。' : '同じブラウザタブの再読込前の編集です。'}ファイルを開いて復元または破棄できます。</p>{recoverableDrafts.map((entry) => <button type="button" className="button compact" key={entry.document.path} onClick={() => openBrowserFile(entry.document.path, false)}>{masterDisplayName(entry.draft.content) || baseName(entry.document.path)}</button>)}</details>}
  </>
  if (docking) return <>{dialog}
    {browser}
    <DockPanelContent id="master"><div ref={editorHost} className="master-tabbed-editor dock-master-editor">
      {workspaceNotices}
      {documentArea}
    </div></DockPanelContent>
  </>
  const masterResize = <ResizeHandle label="ファイル一覧と編集領域の幅を変更" size={browserWidth}
    min={browserSize.min} max={browserSize.max} defaultSize={browserSize.initial} minRemaining={browserSize.minRemaining}
    onResize={setBrowserWidth} className="master-browser-resizer" />
  const browserStyle = { '--browser-width': `${browserWidth}px` } as CSSProperties
  const browserVisibilityClass = workspace.sidebarCollapsed ? ' browser-hidden' : ''
  if (android) return <div ref={editorHost} className="master-tabbed-editor android-master-editor">{dialog}
    <header className="android-master-heading">
      {androidNavigation}
      <h1>マスターデータ</h1>
      <button type="button" className="editor-command-button" aria-label="フォルダとファイル一覧"
        aria-expanded={!workspace.sidebarCollapsed} aria-controls="tablet-master-browser"
        onClick={() => workspace.setSidebarCollapsed(current => !current)}><DockIcon name="sidebar" /><span>一覧</span></button>
      <MasterQuickSearch onOpen={path => void openFile(path)} />
      <div className="android-master-header-actions">
        {dirty && <span className="save-state dirty" role="status">未保存の変更あり</span>}
        {headerAction}
      </div>
    </header>
    {workspaceNotices}
    <div className={'master-workbench android-master-workbench' + browserVisibilityClass} style={browserStyle}>
      {browser}
      {!workspace.sidebarCollapsed && masterResize}
      {documentArea}
    </div>
  </div>
  return <div ref={editorHost} className="master-tabbed-editor">{dialog}
    <header className="workspace-heading master-workspace-heading"><div><span className="eyebrow">編集ワークスペース</span><h1>マスターデータ</h1><p>フォルダから探し、フォームで編集して、検証・保存します。</p></div><span className="workspace-count">{workspace.files.length.toLocaleString()} <small>ファイル</small>{tabsState.tabs.length > 0 && <small> · {tabsState.tabs.length} 件を編集中</small>}</span></header>
    {workspaceNotices}
    <div className={'master-workbench' + browserVisibilityClass} style={browserStyle}>
      {browser}
      {!workspace.sidebarCollapsed && masterResize}
      {documentArea}
    </div>
  </div>
}

interface BrowserActions { create: () => void; import: () => void }
interface AiQueuedDraft { requestId: number; revision: string; beforeRaw: string; raw: string; resolve: () => void; reject: (reason: unknown) => void }

interface MasterDataEditorPaneProps {
  android: boolean
  preview?: boolean
  selected?: boolean
  workspace: MasterDataWorkspace
  tabId: string
  initialPath?: string
  initialDocument?: MasterDocument
  referenceTarget?: MasterReferenceTarget
  onReferenceHandled?: (id: string, requestId: number) => void
  active: boolean
  onOpenFile: (path: string, document?: MasterDocument, reference?: Omit<MasterReferenceTarget, 'requestId'>) => void
  onCloseTab: () => void
  onTabStatus: (id: string, status: MasterTabStatus) => void
  onRegisterBrowserActions: (id: string, actions: BrowserActions | null) => void
  browserDialogOpen: boolean
  onRecoveryHandled: (path: string) => void
  onOpenSkillTree?: () => void
  onAiOpen: () => void
  predictWhileTyping?: boolean
  allowAiFallback?: boolean
  predictionSource?: MasterPredictionSource
  onPredictionChange?: (enabled: boolean) => void
  onRegisterAiPane: (id: string, actions: AiPaneActions | null) => void
  aiDraftRequest?: AiQueuedDraft
  onAiDraftHandled: (path: string, requestId: number, reason?: unknown) => void
}

function MasterDataEditorPane({ android, selected = true, preview = false, workspace, tabId, initialPath, initialDocument, referenceTarget, onReferenceHandled, active, onOpenFile, onCloseTab, onTabStatus, onRegisterBrowserActions, browserDialogOpen, onRecoveryHandled, onOpenSkillTree, onAiOpen, onRegisterAiPane, aiDraftRequest, onAiDraftHandled, predictWhileTyping = false, onPredictionChange, predictionSource, allowAiFallback }: MasterDataEditorPaneProps) {
  const docking = useDocking()
  const panelDocument = usePanelDocument()
  const { confirm, dialog } = useConfirmationDialog()
  const panelWindow = panelDocument.defaultView ?? window
  const isDocked = Boolean(docking)
  const { catalog, files, filesByPath, candidates, refresh, rememberedPaths, categoryId, setCategoryId, sidebarCollapsed, setSidebarCollapsed, referenceVersion, setError: setWorkspaceError } = workspace
  const [document, setDocument] = useState<MasterDocument | null>(null)
  const [loadState, setLoadState] = useState<MasterTabStatus['loadState']>(initialPath ? 'loading' : 'ready')
  const [documentVersion, setDocumentVersion] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const noticeElement = useRef<HTMLDivElement>(null)
  const [focusNotice, setFocusNotice] = useState(false)
  const handledReference = useRef<number | null>(null)
  const [report, setReport] = useState<ValidationReport | null>(null)
  const [renderWarnings, setRenderWarnings] = useState<string[]>([])
  const [invalidInputs, setInvalidInputs] = useState<Record<string, string>>({})
  const [invalidValues, setInvalidValues] = useState<Record<string, string>>({})
  const [recovery, setRecovery] = useState<RecoverableMasterDraft | null>(null)
  const [requiresDiffReview, setRequiresDiffReview] = useState(false)
  const [conflictDocument, setConflictDocument] = useState<MasterDocument | null>(null)
  const [diffBefore, setDiffBefore] = useState<string | null>(null)
  const storageFailed = useRef(false)
  const [diffRaw, setDiffRaw] = useState<string | null>(null)
  const [exportedRaw, setExportedRaw] = useState<string | null>(null)
  const [createMode, setCreateMode] = useState<'new' | 'copy' | 'import' | null>(null)
  const [createDirty, setCreateDirty] = useState(false)
  const [importText, setImportText] = useState('')
  const [showReferences, setShowReferences] = useState(false)
  const [referenceQuery, setReferenceQuery] = useState('')
  const [referenceCategory, setReferenceCategory] = useState('')
  const [referencePage, setReferencePage] = useState(0)
  const [referenceRefresh, setReferenceRefresh] = useState<AbortController | null>(null)
  const referencePanelId = useId()
  const referenceSource = useMemo(() => document ? { path: document.path } : null, [document, documentVersion, referenceVersion])
  const referenceState = useMasterReferences(referenceSource, showReferences && active && loadState !== 'loading' && !referenceRefresh)
  const references = referenceState.entries
  const referenceIndex = useMemo(() => showReferences && active ? indexMasterReferences(references, files, catalog?.categories ?? []) : null,
    [references, files, catalog, showReferences, active])
  const [documentation, setDocumentation] = useState<{ path: string; raw: string } | null>(null)
  const [formPath, setFormPath] = useState('')
  const [focusPath, setFocusPath] = useState<{ path: string } | null>(null)
  const [focusValidation, setFocusValidation] = useState(false)
  const validationHeading = useRef<HTMLButtonElement>(null)
  const saveInFlight = useRef(false)
  const [savePhase, setSavePhase] = useState<'prepare' | 'validate' | 'save' | null>(null)
  const editorElement = useRef<HTMLElement>(null)
  const importInput = useRef<HTMLInputElement>(null)
  const fileRequest = useRef<AbortController | null>(null)
  const paneActive = useRef(active)
  useLayoutEffect(() => { paneActive.current = active }, [active])
  const initialLoadHandled = useRef(false)
  const initialPreview = useRef(preview)
  const latestRenderWarnings = useRef<string[]>([])
  const reviewedRaw = useRef('')
  const history = useHistory(emptyDraft)
  const paneBusy = useRef(false)
  paneBusy.current = busy || loadState === 'loading'
  useEffect(() => {
    onRegisterBrowserActions(tabId, { create: () => { if (!paneBusy.current) setCreateMode('new') }, import: () => { if (!paneBusy.current) importInput.current?.click() } })
    return () => onRegisterBrowserActions(tabId, null)
  }, [tabId, onRegisterBrowserActions])
  const draft = history.present
  const selectedFormPath = closestContainerPointer(draft.content, formPath)
  const category = catalog?.categories.find((entry) => entry.id === categoryId) ?? null
  const documentCategory = useMemo(() => catalog?.categories.filter((entry) => document?.path.startsWith(`${entry.directory}/`)).sort((a, b) => b.directory.length - a.directory.length)[0] ?? null,
    [catalog?.categories, document?.path])
  const displayedValue = draft.source === 'form' ? draft.content : document?.content
  const displayedContent = asObject(displayedValue)
  const displayedIcon = displayedContent?.icon ?? (document?.path.startsWith('42.features.gathering/') ? displayedContent?.displayBlock
    : /^(41\.features\.mob\.spawner|43\.features\.gathering\.spawner)\//.test(document?.path ?? '') ? displayedContent?.itemMaterial : undefined)
  const { customModelData, iconTexture, iconModel } = displayedContent ?? {}
  const documentPath = document?.path ?? ''
  const skillIconId = isSkillDirectory(documentPath) && typeof displayedContent?.id === 'string'
    ? displayedContent.id : documentPath.startsWith('35.features.skilltree/nodes/')
      ? nodeSkillIconId(displayedContent?.effects) : undefined
  const referencePrefixes = catalog?.referencePrefixes
  const visualReferences = useMemo(() => ({
    documentPath, files: filesByPath, openFile: onOpenFile, referencePrefixes, skillIconId, customModelData, iconTexture, iconModel,
  }), [documentPath, filesByPath, onOpenFile, referencePrefixes, skillIconId, customModelData, iconTexture, iconModel])
  const displayedName = masterDisplayName(displayedValue)
  const readOnly = Boolean(document && filesByPath.get(document.path)?.readOnly)
  const nodeDocument = Boolean(document?.path.includes('/nodes/'))
  const schema = useMemo(() => {
    const schemas = documentCategory?.jsonSchemas ?? []
    const reference = asObject(draft.content)?.$schema
    return schemas.find((entry) => typeof reference === 'string' && baseName(entry.path) === baseName(reference))?.schema
      ?? (schemas.length === 1 ? schemas[0].schema : {})
  }, [documentCategory, draft.content])
  // History and form updates replace content; retain only the current baseline and comparison.
  const savedContentJson = useMemo(() => JSON.stringify(document?.content), [document?.content])
  const formContentDirty = useMemo(() => draft.source === 'form' && JSON.stringify(draft.content) !== savedContentJson,
    [draft.content, draft.source, savedContentJson])
  const dirty = Boolean(document) && (formContentDirty || draft.raw !== document?.raw) || Object.keys(invalidInputs).length > 0
  const aiInstance = useId()
  const aiVersion = useRef({ inputs: [] as unknown[], version: 0 })
  const aiInputs = [document, draft, busy, loadState, invalidInputs, recovery, createMode, conflictDocument, readOnly, report?.isValid]
  if (aiInputs.some((value, index) => value !== aiVersion.current.inputs[index])) aiVersion.current = { inputs: aiInputs, version: aiVersion.current.version + 1 }
  const aiSnapshot: AiEditorSnapshot | null = document ? {
    path: document.path, revision: document.revision, token: `${aiInstance}:${aiVersion.current.version}`, dirty,
    blocked: busy || loadState !== 'ready' || Boolean(recovery || createMode || conflictDocument) || readOnly || Object.keys(invalidInputs).length > 0 || report?.isValid === false || draft.content === null,
  } : null
  const aiLatest = useRef<{ snapshot: AiEditorSnapshot | null; draft: DraftState; createMode: typeof createMode; busy: boolean }>({ snapshot: aiSnapshot, draft, createMode, busy })
  aiLatest.current = { snapshot: aiSnapshot, draft, createMode, busy: busy || loadState !== 'ready' }
  const aiActions = useRef<AiPaneActions | null>(null)
  useEffect(() => {
    const actions: AiPaneActions = {
      snapshot: () => editorElement.current?.isConnected ? aiLatest.current.snapshot : null,
      raw: () => aiActions.current!.raw(),
      apply: (raw, expected) => aiActions.current!.apply(raw, expected),
      create: (raw, category) => aiActions.current!.create(raw, category),
    }
    onRegisterAiPane(tabId, actions)
    return () => onRegisterAiPane(tabId, null)
  }, [tabId, onRegisterAiPane])
  const filteredReferences = useMemo(() => referenceIndex ? filterMasterReferences(referenceIndex, referenceQuery, referenceCategory) : [], [referenceIndex, referenceQuery, referenceCategory])
  const referencePages = Math.max(1, Math.ceil(filteredReferences.length / 50))
  const currentReferencePage = Math.min(referencePage, referencePages - 1)
  const handleInvalid = useCallback((path: string, message: string | null, text?: string) => {
    setInvalidValues((current) => {
      if (message && text !== undefined) return current[path] === text ? current : { ...current, [path]: text }
      if (!Object.hasOwn(current, path)) return current
      const next = { ...current }; delete next[path]; return next
    })
    setInvalidInputs((current) => {
    if (current[path] === message || !message && !Object.hasOwn(current, path)) return current
    const next = { ...current }
    if (message) next[path] = message
    else delete next[path]
    return next
    })
  }, [])
  const showError = useCallback((reason: unknown) => {
    const payload = reason instanceof ApiError && reason.payload && typeof reason.payload === 'object'
      ? reason.payload as { issues?: ValidationIssue[] } : undefined
    if (payload?.issues) setReport({ isValid: false, issues: payload.issues })
    setError(reason instanceof Error ? reason.message : String(reason))
  }, [])
  useLayoutEffect(() => { onTabStatus(tabId, { dirty: dirty || createDirty || Boolean(recovery), busy, name: typeof displayedName === 'string' ? displayedName : '', loadState }) }, [tabId, dirty, createDirty, recovery, busy, displayedName, loadState, onTabStatus])
  useEffect(() => {
    if (!document || !catalog || recovery || readOnly) return
    const success = dirty ? writeMasterDraft(catalog.root, { version: 1, document, draft, formPath: selectedFormPath, invalidValues, requiresDiffReview, updatedAt: new Date().toISOString() })
      : removeMasterDraft(catalog.root, document.path)
    if (!success && !storageFailed.current) setNotice(android ? '端末に下書きを保存できません。画面を閉じる前に編集内容を保存するか、「現在の原稿を表示」からコピーしてください。' : 'ブラウザへ一時下書きを保存できません。再読込する前に「現在の原稿を書出」で編集内容を保管してください。')
    storageFailed.current = !success
  }, [catalog, document, draft, dirty, recovery, readOnly, selectedFormPath, invalidValues, requiresDiffReview, android])
  const allowDiscard = () => confirm('未保存の編集内容を破棄して再読込しますか？')
  const acceptDocument = useCallback((loaded: MasterDocument, offerRecovery = true) => {
    setDocument(loaded); setInvalidInputs({}); setInvalidValues({}); history.reset({ raw: loaded.raw, content: loaded.content, source: loaded.content === null ? 'raw' : 'form' })
    setRecovery(offerRecovery && catalog ? readMasterDraft(catalog.root, loaded.path) : null)
    setRequiresDiffReview(false)
    setConflictDocument(null); setDiffBefore(null)
    setDocumentVersion((version) => version + 1)
    setFormPath(closestContainerPointer(loaded.content, rememberedPaths.current[loaded.path] ?? '')); setFocusPath(null)
    setReport({ isValid: !loaded.issues.some((entry) => entry.severity === 'error'), issues: loaded.issues }); setRenderWarnings([])
    latestRenderWarnings.current = []; reviewedRaw.current = ''; setReferencePage(0)
  }, [history.reset, rememberedPaths, catalog?.root])
  useLayoutEffect(() => {
    if (!document || preview || initialLoadHandled.current) return
    initialLoadHandled.current = true
    if (active && !android && !isDocked && window.innerWidth <= 1100) setSidebarCollapsed(true)
  }, [document, preview, active, android, isDocked, setSidebarCollapsed])
  const latestReferences = useRef({ filesByPath, candidates, referencePrefixes })
  latestReferences.current = { filesByPath, candidates, referencePrefixes }
  useEffect(() => {
    if (!initialPath) return
    const controller = new AbortController()
    fileRequest.current = controller
    setLoadState('loading')
    void (async () => {
      try {
        const loaded = await (initialDocument ?? masterDataApi.file(initialPath, controller.signal))
        if (controller.signal.aborted) return
        startTransition(() => {
          acceptDocument(loaded)
          setLoadState('ready')
        })
        if (!initialDocument || initialPreview.current) {
          const { filesByPath, candidates, referencePrefixes } = latestReferences.current
          const summary = filesByPath.get(loaded.path)
          const boss = loaded.path.startsWith('65.features.dungeon/')
            ? asObject(asObject(loaded.content)?.encounter)?.bossMobId : undefined
          const bossId = typeof boss === 'string' ? referenceId(boss.trim(), 'mob', referencePrefixes) : ''
          const missingBoss = bossId && !candidates.some(entry => entry.kind === 'mob'
            && entry.path.startsWith('40.features.mob/boss/')
            && referenceId(entry.value, 'mob', referencePrefixes) === bossId
            && currentReferenceFile(entry, filesByPath, referencePrefixes))
          if (summary && summary.revision !== loaded.revision || missingBoss) {
            void refresh().catch((reason) => setWorkspaceError(reason instanceof Error ? reason.message : String(reason)))
          }
        }
      } catch (reason) {
        if (controller.signal.aborted) return
        showError(reason)
        setLoadState('error')
      } finally {
        if (fileRequest.current === controller) fileRequest.current = null
      }
    })()
    return () => fileRequest.current?.abort()
  }, [initialPath, initialDocument, acceptDocument, showError, refresh, setWorkspaceError])
  const loadDocument = async (path: string) => {
    if (paneBusy.current || fileRequest.current || dirty && !(await allowDiscard())) return
    if (!editorElement.current?.isConnected || paneBusy.current || fileRequest.current) return
    const controller = new AbortController()
    fileRequest.current = controller
    setReferenceRefresh(controller)
    setBusy(Boolean(document)); setLoadState('loading'); setError(''); setNotice('')
    try {
      const loaded = await masterDataApi.file(path, controller.signal)
      if (controller.signal.aborted) return
      if (document && catalog) removeMasterDraft(catalog.root, path)
      startTransition(() => {
        acceptDocument(loaded, !document)
        setLoadState('ready'); setBusy(false)
      })
      void refresh(true)
        .catch((reason) => setWorkspaceError(reason instanceof Error ? reason.message : String(reason)))
        .finally(() => setReferenceRefresh((current) => current === controller ? null : current))
    } catch (reason) {
      if (controller.signal.aborted) return
      showError(reason)
      setLoadState('error'); setBusy(false)
      setReferenceRefresh((current) => current === controller ? null : current)
    } finally {
      if (fileRequest.current === controller) fileRequest.current = null
    }
  }
  const currentRaw = async () => {
    if (!document) return ''
    if (draft.source === 'raw') return draft.raw
    const rendered = await masterDataApi.render(document.path, draft.content, draft.raw)
    const warnings = [...(rendered.warnings ?? [])]
    if (!rendered.commentsPreserved && !warnings.length) warnings.push('構造の変更により、すべてのコメントを保持できない可能性があります。保存前に差分を確認してください。')
    setRenderWarnings(warnings)
    latestRenderWarnings.current = warnings
    return rendered.raw
  }
  aiActions.current = {
    snapshot: () => editorElement.current?.isConnected ? aiLatest.current.snapshot : null,
    raw: currentRaw,
    apply: async (raw, expected) => {
      const assertCurrent = () => {
        const current = aiLatest.current.snapshot
        if (!editorElement.current?.isConnected || !current || current.blocked || current.token !== expected.token || current.revision !== expected.revision) throw new Error('生成後に原稿が変更されました。再生成してください。')
      }
      assertCurrent()
      const parsed = await masterDataApi.parse(expected.path, raw)
      if (parsed.content === null || parsed.issues.some(issue => issue.severity === 'error')) throw new Error('AI候補に解析エラーがあります。指示を見直して再生成してください。')
      assertCurrent()
      const current = aiLatest.current.draft
      history.record({ raw, content: parsed.content, source: current.source })
      setReport({ isValid: true, issues: parsed.issues }); setNotice('AI候補を下書きへ適用しました。差分・検証を確認して保存してください。Undoで元に戻せます。')
    },
    create: (raw, category) => {
      if (aiLatest.current.busy || aiLatest.current.createMode) throw new Error('新規作成または読込を完了してから採用してください。')
      setCategoryId(category); setImportText(raw); setCreateMode('import')
    },
  }
  const aiRequestHandled = useRef<number | null>(null)
  useEffect(() => {
    if (!aiDraftRequest || !document || loadState !== 'ready' || aiRequestHandled.current === aiDraftRequest.requestId) return
    aiRequestHandled.current = aiDraftRequest.requestId
    const expected = aiLatest.current.snapshot
    void (async () => {
      let failure: unknown
      try {
        if (!expected || expected.dirty || expected.blocked || document.revision !== aiDraftRequest.revision || document.raw !== aiDraftRequest.beforeRaw) throw new Error(`${document.path}: 原稿の状態が変わったためAI候補を適用できません。再生成してください。`)
        await aiActions.current!.apply(aiDraftRequest.raw, expected)
      } catch (reason) { failure = reason; showError(reason) }
      finally { onAiDraftHandled(document.path, aiDraftRequest.requestId, failure) }
    })()
  }, [aiDraftRequest, document, loadState, onAiDraftHandled, showError])
  const changeMode = async (source: DraftState['source']) => {
    if (!document || source === draft.source || busy || Object.keys(invalidInputs).length) return
    setBusy(true); setError('')
    try {
      if (source === 'raw') history.replace({ ...draft, source, raw: await currentRaw() })
      else {
        const parsed = await masterDataApi.parse(document.path, draft.raw)
        setReport({ isValid: !parsed.issues.some((entry) => entry.severity === 'error'), issues: parsed.issues })
        if (parsed.issues.some((entry) => entry.severity === 'error')) { setError('原稿を解析できません。エラーを修正してからフォームへ切り替えてください。'); return }
        history.replace({ ...draft, content: parsed.content, source })
      }
    } catch (reason) { showError(reason) } finally { setBusy(false) }
  }
  const validate = async () => {
    if (!document || busy || Object.keys(invalidInputs).length) return
    setBusy(true); setError('')
    try { const validation = await masterDataApi.validate(document.path, await currentRaw()); presentValidation(validation); setNotice(validation.isValid ? '検証に成功しました。' : '検証で問題が見つかりました。') }
    catch (reason) { showError(reason) } finally { setBusy(false) }
  }
  const save = async () => {
    if (!document || readOnly || !dirty || busy || saveInFlight.current || recovery || Object.keys(invalidInputs).length) return
    saveInFlight.current = true
    setBusy(true); setSavePhase('prepare'); setError(''); setNotice('')
    try {
      const raw = await currentRaw()
      if ((requiresDiffReview || latestRenderWarnings.current.length > 0) && reviewedRaw.current !== raw) {
        setDiffRaw(raw); setNotice(requiresDiffReview ? '復元した下書きと最新の保存済み原稿の差分を確認してください。閉じた後、もう一度「保存」を押すと反映します。' : '原稿の変換に警告があります。差分を確認して閉じた後、もう一度「保存」を押してください。'); return
      }
      setSavePhase('validate')
      const validation = await masterDataApi.validate(document.path, raw)
      presentValidation(validation)
      if (!validation.isValid) { setError('検証エラーがあるため保存しませんでした。'); return }
      setSavePhase('save')
      const saved = await masterDataApi.save(document.path, raw, document.revision)
      if (catalog) removeMasterDraft(catalog.root, saved.path)
      setDocument(saved); history.reset({ raw: saved.raw, content: saved.content, source: draft.source }); setRenderWarnings([]); setRequiresDiffReview(false)
      setNotice(`${baseName(saved.path)} を保存しました。`)
      void refresh().catch(() => setNotice(`${baseName(saved.path)} は保存済みです。一覧を再読込できませんでした。`))
    } catch (reason) {
      showError(reason)
      if (reason instanceof ApiError && reason.status === 409) {
        try {
          const latest = await masterDataApi.file(document.path)
          if (latest.revision !== document.revision) setConflictDocument(latest)
        } catch { setNotice('最新の原稿を取得できません。編集内容は保持しています。接続を確認して再試行してください。') }
      }
    } finally { saveInFlight.current = false; setSavePhase(null); setBusy(false) }
  }
  const moveHistory = (direction: 'undo' | 'redo') => {
    if (Object.keys(invalidInputs).length) { setNotice('編集中の数値を修正してから履歴を移動してください。'); return }
    if (direction === 'undo' ? !history.canUndo : !history.canRedo) return
    // Array positions can refer to another element after a structural undo.
    let parent = selectedFormPath
    while (parent) {
      parent = parentPointer(parent)
      if (Array.isArray(valueAtPointer(draft.content, parent))) {
        setFormPath(parent)
        if (document) rememberedPaths.current[document.path] = parent
        break
      }
    }
    setFocusPath(null)
    if (direction === 'undo') history.undo(); else history.redo()
  }
  useEffect(() => {
    if (!active) return
    const keyboard = (event: KeyboardEvent) => {
      if (isDocked && !editorElement.current?.contains(panelDocument.activeElement)) return
      if (!(event.ctrlKey || event.metaKey)) return
      // Keep repeated saves and modal/busy states from opening the browser's Save Page dialog.
      const saveShortcut = event.key.toLowerCase() === 's'
      if (saveShortcut) event.preventDefault()
      if (event.isComposing || event.repeat || createMode || diffRaw !== null || documentation || recovery || browserDialogOpen || busy) return
      if (saveShortcut) { void save(); return }
      const target = event.target as { closest?: (selector: string) => Element | null } | null
      if (typeof target?.closest === 'function' && target.closest('input, textarea, select, [contenteditable]')) return
      if (event.key.toLowerCase() === 'z') { event.preventDefault(); moveHistory(event.shiftKey ? 'redo' : 'undo') }
      if (event.key.toLowerCase() === 'y') { event.preventDefault(); moveHistory('redo') }
    }
    panelWindow.addEventListener('keydown', keyboard)
    return () => panelWindow.removeEventListener('keydown', keyboard)
  })
  const showDiff = async () => {
    if (!document || busy || Object.keys(invalidInputs).length) return
    setBusy(true)
    try { setDiffRaw(await currentRaw()) } catch (reason) { showError(reason) } finally { setBusy(false) }
  }
  const deleteDocument = async () => {
    if (!document || readOnly || busy || !(await confirm(`${document.path}\nこのファイルを削除しますか？${dirty ? '\n未保存の編集内容も破棄されます。' : ''}`, { title: 'ファイルを削除', confirmLabel: '削除' }))) return
    setBusy(true); setError('')
    try {
      await masterDataApi.delete(document.path, document.revision)
      workspace.setNotice(`${baseName(document.path)} を削除しました。`)
      void refresh().catch((reason) => workspace.setError(reason instanceof Error ? reason.message : String(reason)))
      onCloseTab()
    } catch (reason) { showError(reason) } finally { setBusy(false) }
  }
  const exportDraft = async () => {
    if (!document || busy || Object.keys(invalidInputs).length) return
    setBusy(true)
    try {
      const raw = await currentRaw()
      if (android) { setExportedRaw(raw); return }
      const url = URL.createObjectURL(new Blob([raw], { type: document.format === 'json' ? 'application/json;charset=utf-8' : 'text/yaml;charset=utf-8' }))
      const anchor = panelDocument.createElement('a'); anchor.href = url; anchor.download = baseName(document.path); anchor.click(); URL.revokeObjectURL(url)
    } catch (reason) { showError(reason) } finally { setBusy(false) }
  }
  const create = async (newDraft: MasterDraft) => {
    setBusy(true); setError('')
    try {
      const created = await masterDataApi.create(newDraft)
      setCreateMode(null)
      workspace.setNotice(`${created.path} を作成しました。`)
      void refresh().catch(() => workspace.setNotice(`${created.path} は作成済みです。一覧を再読込できませんでした。`))
      onOpenFile(created.path, created)
    } catch (reason) { showError(reason); throw reason } finally { setBusy(false) }
  }
  const replaceRaw = async (file: File) => {
    try {
      const raw = await file.text()
      if (document && !readOnly) {
        if (!(await confirm(`読み込んだ原稿で ${baseName(document.path)} の編集内容を置き換えますか？`, { title: '原稿の置き換え', confirmLabel: '置き換え' }))) return
        history.record({ raw, content: null, source: 'raw' }); setInvalidInputs({}); setInvalidValues({}); setReport(null); setRenderWarnings([]); setNotice('原稿を読み込みました。検証してから保存してください。')
      } else { setImportText(raw); setCreateMode('import') }
    } catch (reason) { showError(reason) }
  }
  const selectFormPath = useCallback((path: string) => {
    if (busy || Object.keys(invalidInputs).length) return
    const next = closestContainerPointer(draft.content, path)
    setFormPath(next); setFocusPath(null)
    if (document) rememberedPaths.current[document.path] = next
  }, [busy, invalidInputs, draft.content, document, rememberedPaths])
  const focusFormField = useCallback((path: string) => setFocusPath({ path }), [])
  const updateFormContent = useCallback((content: JsonValue) => {
    history.record({ ...draft, content, source: 'form' })
    setReport(null)
  }, [draft, history.record])
  const focusIssue = (path?: string) => {
    if (busy) return
    if (path && (!path.startsWith('/') || /~(?![01])/.test(path))) { setNotice('この検証結果には移動できる項目パスがありません。原稿を確認してください。'); return }
    const next = { path: path ?? '' }
    if (draft.source === 'raw') void changeMode('form').then(() => setFocusPath(next))
    else setFocusPath(next)
  }
  useEffect(() => {
    if (!referenceTarget || handledReference.current === referenceTarget.requestId || !active || busy || !document || document.path !== initialPath
      || browserDialogOpen || createMode || diffRaw !== null || documentation) return
    handledReference.current = referenceTarget.requestId
    onReferenceHandled?.(tabId, referenceTarget.requestId)
    setError('')
    const explain = (message: string) => { setNotice(message); setFocusNotice(true) }
    if (recovery) { explain('参照元を開きました。下書きを復元または破棄してから、参照一覧の「項目へ移動」を押してください。'); return }
    if (Object.keys(invalidInputs).length) { explain('参照元を開きました。入力中の数値を修正してから、参照一覧の「項目へ移動」を押してください。'); return }
    if (draft.source !== 'form') { explain('参照元の原稿モードを保持しています。「日本語フォーム」に切り替えてから、参照一覧の「項目へ移動」を押してください。'); return }
    let value: JsonValue | undefined
    try { value = valueAtPointer(draft.content, referenceTarget.pointer) }
    catch { explain('参照元を開きました。項目パスが不正なため移動できません。参照元を更新して確認してください。'); return }
    if (referenceTarget.locationOnly ? value === undefined : value !== referenceTarget.value) { explain('参照元を開きました。現在の原稿では参照位置の値が異なるか、項目がありません。編集内容を確認し、必要に応じて参照元を更新してください。'); return }
    setNotice(`参照位置 ${referenceTarget.pointer || '/'} へ移動しました。現在の原稿で参照値を確認しています。`)
    setFocusPath({ path: referenceTarget.pointer })
  }, [referenceTarget, active, busy, document, initialPath, browserDialogOpen, createMode, diffRaw, documentation, recovery, invalidInputs, draft, onReferenceHandled, tabId])
  useEffect(() => {
    if (!active || busy || !focusNotice) return
    noticeElement.current?.focus()
    setFocusNotice(false)
  }, [active, busy, focusNotice, notice])
  const presentValidation = (validation: ValidationReport) => {
    setReport(validation)
    if (!paneActive.current) return
    docking?.show('master-validation', false)
    if (validation.isValid) return
    const paths = validation.issues.filter((entry) => entry.severity === 'error').map((entry) => entry.path)
      .filter((path): path is string => typeof path === 'string' && (!path || path.startsWith('/')) && !/~(?![01])/.test(path))
    // JSON Schema also reports ancestor summaries before the actionable field error.
    const path = paths.find((candidate) => {
      const value = valueAtPointer(draft.content, candidate)
      return value !== undefined && value !== null && typeof value !== 'object'
        && !paths.some((other) => other !== candidate && other.startsWith(`${candidate}/`))
    })
    if (draft.source === 'form' && path !== undefined) setFocusPath({ path })
    else {
      docking?.show('master-validation')
      setFocusValidation(true)
    }
  }
  useEffect(() => {
    if ((!active && !docking?.visible.has('master-validation')) || busy || !focusValidation) return
    if (!validationHeading.current?.isConnected) return
    validationHeading.current.focus()
    validationHeading.current?.scrollIntoView?.({ block: 'center' })
    setFocusValidation(false)
  }, [active, busy, focusValidation, docking?.visible])
  useEffect(() => {
    if (!active || !focusPath || draft.source !== 'form' || busy) return
    const targetValue = valueAtPointer(draft.content, focusPath.path)
    const container = closestContainerPointer(draft.content, targetValue !== null && typeof targetValue === 'object' ? focusPath.path : parentPointer(focusPath.path))
    const controls = Array.from(editorElement.current?.querySelectorAll<HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement>('.master-node-editor input, .master-node-editor textarea, .master-node-editor select') ?? [])
    const findControl = (label: string) => controls.find((entry) => !entry.matches(':disabled') && entry.getAttribute('aria-label') === label)
    const anchors = Array.from(editorElement.current?.querySelectorAll<HTMLElement>('.master-node-editor [data-master-field-path]') ?? [])
    const anchor = anchors.find(entry => !entry.matches(':disabled') && entry.dataset.masterFieldPath === focusPath.path)
    const inlineTarget = anchor ?? findControl(focusPath.path || '/')
    if (!inlineTarget && container !== selectedFormPath) {
      if (Object.keys(invalidInputs).length && !invalidInputs[focusPath.path]) { setNotice('編集中の数値を修正してから別の項目へ移動してください。'); setFocusPath(null); return }
      setFormPath(container)
      if (document) rememberedPaths.current[document.path] = container
      return
    }
    const parent = parentPointer(focusPath.path)
    const target = inlineTarget ?? (Array.isArray(valueAtPointer(draft.content, parent)) ? findControl(parent) : undefined)
    if (target) {
      for (let parent = target.parentElement; parent; parent = parent.parentElement) if (parent.tagName === 'DETAILS') (parent as HTMLDetailsElement).open = true
      target.focus(); target.scrollIntoView?.({ block: 'center' })
      const scrollArea = target.closest<HTMLElement>('.master-edit-area')
      const navigation = scrollArea?.querySelector<HTMLElement>('.master-form-navigation')
      if (scrollArea && navigation) {
        // Centering in a short pane can place the field behind its sticky navigation.
        const overlap = navigation.getBoundingClientRect().bottom + 8 - target.getBoundingClientRect().top
        if (overlap > 0) scrollArea.scrollTop = Math.max(0, scrollArea.scrollTop - overlap)
      }
    } else editorElement.current?.querySelector<HTMLElement>('[data-node-heading]')?.focus()
    setFocusPath(null)
  }, [active, focusPath, selectedFormPath, draft.content, draft.source, busy, invalidInputs, document])
  const validation = report || Object.keys(invalidInputs).length > 0
    ? <MasterValidationResults report={report} invalidInputs={invalidInputs} headingRef={validationHeading} active={active || Boolean(docking?.visible.has('master-validation'))} onSelect={path => { docking?.show('master'); focusIssue(path) }} />
    : null
  const invalid = Object.keys(invalidInputs).length > 0
  const predictionAction = document && draft.source === 'form' && !readOnly && onPredictionChange &&
    <button type="button" className={`button ${predictWhileTyping ? 'active' : ''}`} aria-pressed={predictWhileTyping} disabled={busy}
      title="クリックや入力で既存マスターと入力履歴から候補を表示します。" onClick={() => onPredictionChange(!predictWhileTyping)}>予測変換</button>
  const fileTools = document && <div className="master-secondary-toolbar">
    <span className="master-file-tools-label">ファイル操作</span>
    {!android && <button type="button" className="button subtle" disabled={busy || readOnly} onClick={onAiOpen}>AIアシスト</button>}
    <button className="button subtle" disabled={busy || readOnly || nodeDocument}
      onClick={() => { setCategoryId(documentCategory?.id ?? ''); setCreateMode('copy') }}>保存済みファイルを複製</button>
    <button className="button subtle" disabled={busy || invalid}
      onClick={() => void exportDraft()}>{android ? '現在の原稿を表示' : '現在の原稿を書出'}</button>
    {!android && <a className="button subtle" href={masterDataApi.exportUrl(document.path)} download>保存済みを書出</a>}
    <button className="button subtle" aria-expanded={showReferences} aria-controls={referencePanelId} onClick={() => setShowReferences(current => !current)}>
      参照一覧{referenceState.status === 'success' ? ` (${references.length})` : referenceState.status === 'loading' ? '（読込中）' : ''}
    </button>
    <button className="button subtle" disabled={busy} onClick={() => void loadDocument(document.path)}>ファイルを再読込</button>
    <span className="master-spacer" />
    <button className="button danger subtle" disabled={busy || readOnly} onClick={() => void deleteDocument()}>削除</button>
  </div>
  const saveActions = <div className="master-toolbar-group master-save-actions" role="group" aria-label="確認と保存">
    <button className="button" disabled={!document || busy || invalid} onClick={() => void showDiff()}>差分</button>
    <button className="button" disabled={!document || busy || invalid} onClick={() => void validate()}>検証</button>
    <button className="button primary" disabled={!document || readOnly || !dirty || busy || invalid} onClick={() => void save()}>
      {savePhase === 'prepare' ? '原稿を準備中…' : savePhase === 'validate' ? '検証中…' : savePhase === 'save' ? '保存中…' : busy ? '処理中…' : android ? '保存' : '保存 (Ctrl+S)'}
    </button>
  </div>
  return <main ref={editorElement} className="master-editor master-document-only">{dialog}
    <input hidden ref={importInput} type="file" accept=".yml,.yaml,.json,text/yaml,application/json" onChange={(event) => { const file = event.target.files?.[0]; if (file) void replaceRaw(file); event.target.value = '' }} />
    <section className="master-workspace">
      <header className="master-document-header">{!android && sidebarCollapsed && <button type="button" className="button compact subtle" aria-expanded={false} onClick={() => setSidebarCollapsed(false)}>ナビを表示</button>}{(skillIconId || typeof displayedIcon === 'string') && <span role="img" aria-label={`${draft.source === 'form' ? '編集中' : '保存済み'}のアイコン: ${displayedIcon ?? skillIconId}`}><MinecraftIcon icon={displayedIcon ?? null} skillId={skillIconId} customModelData={customModelData} iconTexture={iconTexture} iconModel={iconModel} className="master-header-icon" /></span>}<div><h2>{displayedName ? <MinecraftText value={displayedName} /> : initialPath ? baseName(initialPath) : 'ファイルを選択してください'}</h2><code>{initialPath ?? 'YAML / JSONをフォームまたは原稿で編集できます。'}</code></div>{document && <span className={`save-state ${dirty ? 'dirty' : ''}`}>{readOnly ? '閲覧のみ' : dirty ? '未保存' : '保存済み'}</span>}</header>
      {loadState === 'loading' && <div className={document ? 'master-message master-file-loading' : 'master-empty master-file-loading'} role="status"><span className="master-load-spinner" aria-hidden="true" />ファイルを読み込んでいます…</div>}
      {recovery && document && <section className="master-recovery-panel" aria-label="未保存の下書きの復元"><strong>再読込前の下書きがあります</strong><p>{recovery.document.revision === document.revision && !recovery.requiresDiffReview ? '下書きを復元して編集を続けられます。ファイルへは明示保存するまで反映しません。' : '保存済みファイルは下書き作成後に変更されています。復元後の保存には最新原稿との差分確認が必要です。'}</p><div className="button-row"><button type="button" className="button primary" disabled={readOnly} onClick={() => {
        const invalidPaths = Object.keys(recovery.invalidValues)
        history.reset(recovery.draft); setInvalidValues(recovery.invalidValues)
        setInvalidInputs(Object.fromEntries(invalidPaths.map((path) => [path, '編集中の数値を確認してください。'])))
        setFormPath(closestContainerPointer(recovery.draft.content, invalidPaths[0] ?? recovery.formPath))
        if (invalidPaths.length) setFocusPath({ path: invalidPaths[0] })
        setRequiresDiffReview(recovery.requiresDiffReview === true || recovery.document.revision !== document.revision)
        setDocumentVersion((version) => version + 1); setReport(null); setRecovery(null); onRecoveryHandled(document.path)
        setNotice('下書きを復元しました。内容を確認してから保存してください。')
      }}>下書きを復元</button><button type="button" className="button" onClick={async () => {
        if (!(await confirm('再読込前の未保存の下書きを破棄しますか？'))) return
        if (catalog) removeMasterDraft(catalog.root, document.path)
        setRecovery(null); onRecoveryHandled(document.path)
      }}>下書きを破棄</button></div></section>}
      <fieldset className="master-recovery-lock" disabled={Boolean(recovery)}>
      {(document || !android && !initialPath) && <div className="master-toolbar master-main-toolbar">
        <div className="master-toolbar-group" role="group" aria-label="編集モード"><button className={`button ${draft.source === 'form' ? 'active' : ''}`} aria-pressed={draft.source === 'form'} disabled={!document || busy || Object.keys(invalidInputs).length > 0} onClick={() => void changeMode('form')}>日本語フォーム</button><button className={`button ${draft.source === 'raw' ? 'active' : ''}`} aria-pressed={draft.source === 'raw'} disabled={!document || busy || Object.keys(invalidInputs).length > 0} onClick={() => void changeMode('raw')}>原稿 {document?.format.toUpperCase()}</button></div>
        <div className="master-toolbar-group" role="group" aria-label="編集履歴"><button className="icon-button" title={android ? '元に戻す' : '元に戻す Ctrl+Z'} aria-label={android ? '元に戻す' : '元に戻す Ctrl+Z'} disabled={!history.canUndo || busy || Object.keys(invalidInputs).length > 0} onClick={() => moveHistory('undo')}>↶</button><button className="icon-button" title={android ? 'やり直す' : 'やり直す Ctrl+Y'} aria-label={android ? 'やり直す' : 'やり直す Ctrl+Y'} disabled={!history.canRedo || busy || Object.keys(invalidInputs).length > 0} onClick={() => moveHistory('redo')}>↷</button></div>
        {predictionAction}
        {saveActions}
      </div>}
      {document && loadState === 'ready' && draft.source === 'form' && !readOnly && predictWhileTyping && predictionSource?.failed &&
        <p className="master-muted" role="status">既存マスターの候補を取得できませんでした。一覧と定義を再読込すると取得し直せます。</p>}
      {(error || notice) && <div ref={noticeElement} tabIndex={-1} className={`master-message ${error ? 'error' : 'success'}`} role={error ? 'alert' : 'status'}><span>{error || notice}</span><button className="button compact subtle" onClick={() => { setError(''); setNotice('') }}>閉じる</button></div>}
      {conflictDocument && <section className="master-recovery-panel" aria-label="保存競合の解決"><strong>別の編集で保存済み原稿が変更されています</strong><p>現在の編集は保持しています。最新原稿との差分を確認してから、編集を続ける基準を更新できます。</p><div className="button-row"><button type="button" className="button" disabled={busy || Object.keys(invalidInputs).length > 0} onClick={() => {
        setBusy(true)
        void currentRaw().then((raw) => { setDiffBefore(conflictDocument.raw); setDiffRaw(raw) }).catch(showError).finally(() => setBusy(false))
      }}>最新原稿と比較</button><button type="button" className="button" disabled={busy} onClick={() => {
        setDocument(conflictDocument); setConflictDocument(null); setRequiresDiffReview(true); reviewedRaw.current = ''
        setError(''); setNotice('現在の編集を保持し、最新原稿を保存の基準にしました。保存時に差分確認が必要です。')
      }}>この編集を維持して最新を基準にする</button></div></section>}
      {renderWarnings.length > 0 && <div className="master-message warning"><div><strong>原稿の変換を確認してください</strong>{renderWarnings.map((warning, index) => <p key={index}>{warning}</p>)}</div><button className="button" disabled={busy} onClick={() => void showDiff()}>差分を確認</button></div>}
      <div className="master-edit-area">{document ? <>
        {fileTools}
        {readOnly && <p className="master-muted">このファイルは閲覧専用です。Schemaや採番情報の変更は、実装・定義書と同期して管理します。</p>}
        {nodeDocument && <p className="master-muted">ノードの新規作成・複製は専用スキルツリーで自動採番します。{onOpenSkillTree && <button className="button subtle" onClick={onOpenSkillTree}>スキルツリーを開く</button>}</p>}
        {showReferences && <section className="master-references" id={referencePanelId} aria-label="保存済みデータの参照元">
          <h3>{displayedName || baseName(document.path)} の参照元{referenceState.status === 'success' && `（${references.length}件）`}</h3>
          <p className="master-muted">保存済みデータを対象にしています。未保存の編集内容は含みません。</p>
          {referenceState.status === 'idle' || referenceState.status === 'loading' ? <p role="status">参照元を読み込んでいます…</p>
            : referenceState.status === 'error' ? <><p role="alert">参照元を取得できませんでした。編集内容は保持されています。{referenceState.error}</p><button type="button" className="button" onClick={referenceState.reload}>参照元を再試行</button></>
              : <>
                <div className="master-reference-tools">
                  <button type="button" className="button compact" onClick={() => { setReferencePage(0); referenceState.reload() }}>参照元を更新</button>
                  <label>参照元カテゴリ<select value={referenceCategory} onChange={event => { setReferenceCategory(event.target.value); setReferencePage(0) }}><option value="">すべて</option>{referenceIndex?.categories.map(category => <option key={category.key} value={category.key}>{category.label}（{category.count}箇所）</option>)}{referenceCategory && !referenceIndex?.categories.some(category => category.key === referenceCategory) && <option value={referenceCategory}>{referenceCategory === 'outside' ? 'ファイル一覧外' : referenceCategory.replace(/^category:/, '')}（現在0箇所）</option>}</select></label>
                  <label>参照元を検索<input aria-label="参照元を検索" aria-describedby={`${referencePanelId}-search-help`} placeholder="名前・ID・パス・項目・カテゴリ" value={referenceQuery} onChange={(event) => { setReferenceQuery(event.target.value); setReferencePage(0) }} /></label>
                  <button type="button" className="button compact" disabled={!referenceQuery && !referenceCategory} onClick={() => { setReferenceQuery(''); setReferenceCategory(''); setReferencePage(0) }}>参照の条件を解除</button>
                </div>
                <p id={`${referencePanelId}-search-help`} className="master-muted">空白区切りですべての語を含む参照元を検索します。例: スポナー 森林狼。カテゴリは参照元ファイルの最も深い分類です。件数は参照箇所数です。</p>
                <p>{filteredReferences.length}件 / {references.length}件 · 50件ずつ表示</p>
                {references.length > 0 && filteredReferences.length === 0 && <p className="master-muted">条件に一致する参照元はありません。検索語やカテゴリを変更するか、条件を解除してください。</p>}
                {references.length > 0 ? <>
                  <ResizableTable label="保存済みデータの参照元一覧" storageKey="master-references" className="master-reference-table" columns={[
                    { id: 'kind', label: '参照先の種類', width: 135 },
                    { id: 'target', label: 'ID / 名前', width: 200 },
                    { id: 'source', label: '参照元', width: 430 },
                  ]}>
                    <tbody>{filteredReferences.slice(currentReferencePage * 50, (currentReferencePage + 1) * 50).map(({ entry, categoryLabel, canOpen }, index) => <tr key={index}><td>{referenceKindLabel(entry.kind)}</td><td><code>{entry.value}</code> <MinecraftText value={entry.label ?? ''} /></td><td><small className="master-muted master-reference-category">{categoryLabel}</small>{canOpen ? <><button className="text-button" disabled={busy} onClick={() => onOpenFile(entry.path)}>{entry.path}</button><button className="text-button master-reference-location" disabled={busy} aria-label={`${stripMinecraftFormatting(entry.label ?? '') || baseName(entry.path)} の参照位置 ${entry.pointer || '/'} へ移動`} onClick={() => onOpenFile(entry.path, undefined, { pointer: entry.pointer, value: entry.value })}>項目へ移動: {entry.pointer || '/'}</button></> : <><code>{entry.path}</code><small>{entry.pointer}</small><span className="master-muted">ファイル一覧外の参照元です。Filebase外の設定は対応するエディタで確認し、Filebase内なら一覧を再読込してください。</span></>}</td></tr>)}</tbody>
                  </ResizableTable>
                  <div className="master-pagination"><button className="button compact" disabled={currentReferencePage === 0} onClick={() => setReferencePage(currentReferencePage - 1)}>前の参照</button><span>{currentReferencePage + 1} / {referencePages}</span><button className="button compact" disabled={currentReferencePage + 1 >= referencePages} onClick={() => setReferencePage(currentReferencePage + 1)}>次の参照</button></div></>
                  : <p className="master-muted">検出された参照元はありません。</p>}
              </>}
        </section>}
        {Boolean(documentCategory?.documents.length) && <details className="master-doc-links"><summary>{documentCategory?.label} の定義書（{documentCategory?.documents.length}件）</summary>{documentCategory?.documents.map((entry) => <button className="button subtle" key={entry.path} disabled={busy} onClick={() => { void masterDataApi.documentation(entry.path).then(setDocumentation).catch(showError) }}>{entry.title}</button>)}</details>}
        {draft.source === 'raw' ? <><p className="master-muted">固有名詞・追加キーを含む全原稿を編集できます。YAMLのコメントは直接編集できます。</p><textarea className="master-raw" aria-label="マスター原稿" disabled={busy} readOnly={readOnly} spellCheck={false} value={draft.raw} onChange={(event) => { history.record({ raw: event.target.value, content: null, source: 'raw' }); setReport(null) }} onKeyDown={(event) => {
          if (readOnly) return
          if (event.key !== 'Tab' || event.ctrlKey || event.metaKey || event.altKey) return
          event.preventDefault(); const target = event.currentTarget; const start = target.selectionStart; const end = target.selectionEnd
          history.record({ raw: `${draft.raw.slice(0, start)}  ${draft.raw.slice(end)}`, content: null, source: 'raw' }); requestAnimationFrame(() => { target.selectionStart = target.selectionEnd = start + 2 })
        }} /></> : <MasterAiCompletion value={draft.content} snapshot={aiSnapshot} actions={() => aiActions.current ?? undefined} active={active && !browserDialogOpen && !createMode && diffRaw === null && !documentation && !recovery} predictWhileTyping={predictWhileTyping} predictionSource={predictionSource} allowAiFallback={allowAiFallback} onConfigure={onAiOpen} onUndoSuggestion={() => moveHistory('undo')} onApply={(pointer, value, expected) => {
          const current = aiLatest.current
          if (!current.snapshot || current.snapshot.blocked || current.snapshot.token !== expected.token) throw new Error('原稿が変更されました。再生成してください。')
          history.record({ ...current.draft, content: replaceAtPointer(current.draft.content, pointer, value), source: 'form' }); setReport(null)
        }}><MasterDocumentForm key={documentVersion} value={draft.content} path={selectedFormPath} fields={documentCategory?.fields ?? emptyFields} schema={schema} references={candidates} visualReferences={visualReferences} disabled={busy || readOnly} navigationDisabled={busy || Object.keys(invalidInputs).length > 0} onSelect={selectFormPath} onFocus={focusFormField} focusRequest={focusPath} onInvalid={handleInvalid} invalidValues={invalidValues} onChange={updateFormContent} /></MasterAiCompletion>}
      </> : initialPath ? loadState === 'error' && <div className="master-empty"><h2>ファイルを読み込めませんでした</h2><button type="button" className="button" onClick={() => void loadDocument(initialPath)}>ファイルを再読込</button></div>
        : android ? <div className="master-empty"><p>ファイル一覧から編集するファイルを選んでください。</p></div> : <div className="master-empty"><h2>マスターデータを編集</h2><p>左の一覧からファイルを選択するか、新規作成・原稿の読込で開始します。</p>{category && <p>{category.label} · {category.directory}</p>}<div className="master-empty-steps"><div><b>01 / 探す</b><strong>目的のファイルへ</strong><span>フォルダと名前・IDの検索、詳細フィルターを使って絞り込みます。</span></div><div><b>02 / 編集する</b><strong>自分に合った方法で</strong><span>日本語フォームと原稿を切り替え、複数のタブで作業できます。</span></div><div><b>03 / 確かめる</b><strong>差分・検証から保存へ</strong><span>変更点と入力エラーを確認し、保存ボタンまたは Ctrl+S で反映します。</span></div></div></div>}</div>
      {!isDocked && validation}
      {isDocked && selected && <DockPanelContent id="master-validation"><div className="dock-master-validation">{validation ?? <p className="dock-validation-empty master-muted">現在のファイルを検証すると、結果が表示されます。</p>}</div></DockPanelContent>}
      </fieldset>
    </section>
    {active && diffRaw !== null && document && <MasterDataDiff before={diffBefore ?? document.raw} after={diffRaw} onClose={() => { reviewedRaw.current = diffRaw; setDiffRaw(null); setDiffBefore(null) }} />}
    {active && exportedRaw !== null && <AndroidTextCopy title="現在の原稿" label="原稿" text={exportedRaw} onClose={() => setExportedRaw(null)} />}
    {active && documentation && <Modal className="master-doc-dialog" ariaLabel="マスター定義書" onClose={() => setDocumentation(null)}><header className="modal-header"><h2>{baseName(documentation.path)}</h2><button className="button" onClick={() => setDocumentation(null)}>閉じる</button></header><pre className="modal-body">{documentation.raw}</pre></Modal>}
    {createMode && createPortal(<MasterCreateDialog mode={createMode} category={category ?? documentCategory} categories={catalog?.categories ?? []} files={files} source={document} importedRaw={importText} busy={busy} onDirtyChange={setCreateDirty} onCancel={() => setCreateMode(null)} onCreate={create} />, panelDocument.body)}
  </main>
}

function MasterCreateDialog({ mode, category, categories, files, source, importedRaw, busy, onDirtyChange, onCancel, onCreate }: { mode: 'new' | 'copy' | 'import'; category: MasterCategory | null; categories: MasterCategory[]; files: MasterFileSummary[]; source: MasterDocument | null; importedRaw: string; busy: boolean; onDirtyChange: (dirty: boolean) => void; onCancel: () => void; onCreate: (draft: MasterDraft) => Promise<void> }) {
  const [categoryId, setCategoryId] = useState(category?.id ?? categories[0]?.id ?? '')
  const selected = categories.find((entry) => entry.id === categoryId)
  const [slug, setSlug] = useState('')
  const [filePath, setFilePath] = useState('')
  const [autoPath, setAutoPath] = useState(true)
  const [autoItemId, setAutoItemId] = useState(Boolean(category?.itemCategoryCode))
  const [autoName, setAutoName] = useState(category?.id === 'class' || Boolean(category?.directory.includes('features.class')))
  const [debug, setDebug] = useState(false)
  const [templateIndex, setTemplateIndex] = useState(0)
  const [raw, setRaw] = useState(mode === 'import' ? importedRaw : mode === 'copy' ? source?.raw ?? '' : selected?.templates[0]?.raw ?? '')
  const progressionCategory = '90.shared.progression_preset'
  const categoryFormat = (entry?: MasterCategory): 'json' | 'yaml' => entry?.templates.length
    ? entry.templates[0].path.toLowerCase().endsWith('.json') ? 'json' : 'yaml'
    : entry?.jsonSchemas.length && entry.directory !== progressionCategory ? 'json' : 'yaml'
  const [draftFormat, setDraftFormat] = useState<'json' | 'yaml'>(() => {
    if (mode === 'copy') return source?.format === 'json' ? 'json' : 'yaml'
    if (mode === 'import') {
      try { JSON.parse(importedRaw); return 'json' } catch { return 'yaml' }
    }
    return categoryFormat(selected)
  })
  const [error, setError] = useState('')
  const [generating, setGenerating] = useState(false)
  const generation = useRef(0)
  const generationPending = useRef(false)
  const submitting = useRef(false)
  const snapshot = JSON.stringify({ categoryId, slug, filePath, autoPath, autoItemId, autoName, debug, templateIndex, raw, draftFormat })
  const initialSnapshot = useRef(snapshot)
  const initialRaw = useRef(raw)
  const dirty = mode !== 'new' || snapshot !== initialSnapshot.current || generating || busy
  useEffect(() => { onDirtyChange(dirty) }, [dirty, onDirtyChange])
  useEffect(() => () => {
    generation.current += 1
    generationPending.current = false
    onDirtyChange(false)
  }, [onDirtyChange])
  const { confirm, dialog } = useConfirmationDialog()
  const allowReplace = () => confirm('編集中の原稿を置き換えますか？', { title: '原稿の置き換え', confirmLabel: '置き換え' })
  const cancel = async () => {
    if (busy || submitting.current || dirty && !(await confirm('未保存の新規原稿を破棄しますか？'))) return
    generation.current += 1
    generationPending.current = false
    onCancel()
  }
  const isItem = Boolean(selected?.itemCategoryCode)
  const jsonFormat = draftFormat === 'json'
  const directory = selected?.directory === '.' ? '' : (selected?.directory ?? '').replace(/\/+$/, '')
  let content: JsonObject | undefined
  try { content = asObject(JSON.parse(raw)) } catch { /* YAML preview uses only root scalars; the server validates the final document. */ }
  const yamlScalar = (key: string) => raw.match(new RegExp(`^${key}:\\s*["']?([^\\s"'#]+)`, 'm'))?.[1]
  const previewId = String(content?.id ?? content?.nodeId ?? content?.structureId ?? yamlScalar('id') ?? '')
  const previewVersion = String(content?.schemaVersion ?? yamlScalar('schemaVersion') ?? '')
  const isProgressionPreset = directory === progressionCategory
  const stem = (isProgressionPreset ? slugOf(previewId) : slugOf(slug) || slugOf(previewId)) || 'new-master'
  const generatedPath = `${directory ? `${directory}/` : ''}${!jsonFormat && previewVersion && /^\d+$/.test(previewVersion) ? `v${previewVersion}.` : ''}${stem}.${jsonFormat ? 'json' : 'yml'}`
  const path = autoItemId && isItem || autoName ? directory : autoPath ? generatedPath : filePath
  const selectCategory = async (id: string) => {
    if (generationPending.current || mode === 'new' && raw !== initialRaw.current && !(await allowReplace())) return
    setCategoryId(id); setTemplateIndex(0)
    const next = categories.find((entry) => entry.id === id)
    setAutoItemId(Boolean(next?.itemCategoryCode)); setAutoName(Boolean(next?.directory.includes('features.class')))
    if (mode === 'new') { setRaw(next?.templates[0]?.raw ?? ''); setDraftFormat(categoryFormat(next)) }
  }
  const createFromSchema = async () => {
    if (!selected?.jsonSchemas[0] || busy || generationPending.current || raw !== initialRaw.current && !(await allowReplace())) return
    const request = ++generation.current
    generationPending.current = true
    setGenerating(true); setError('')
    try {
      const rendered = await masterDataApi.render(generatedPath, masterDefault(selected.jsonSchemas[0].schema, 'object'))
      if (request === generation.current) setRaw(rendered.raw)
    } catch (reason) {
      if (request === generation.current) setError(reason instanceof Error ? reason.message : String(reason))
    } finally {
      if (request === generation.current) { generationPending.current = false; setGenerating(false) }
    }
  }
  return <>{dialog}<Modal className="master-create-dialog" ariaLabel="マスターファイル作成" onClose={cancel} closeDisabled={busy}><form className="master-create-form" onSubmit={(event) => {
    event.preventDefault(); setError('')
    if (busy || submitting.current || generationPending.current) return
    if (!path.trim() || !raw.trim()) { setError('保存先と原稿を入力してください。'); return }
    if (path.includes('/nodes/')) { setError('ノードの新規作成・複製は、スキルツリー画面から行ってください。IDは専用の採番で管理します。'); return }
    if (isItem && autoItemId && !slugOf(slug)) { setError('ファイル名に使う英数字のslugを入力してください。'); return }
    submitting.current = true
    void onCreate({ path, raw, autoItemId: isItem && autoItemId, slug: slugOf(slug), group: debug ? 'z' : undefined, autoName }).catch((reason) => setError(reason instanceof Error ? reason.message : String(reason))).finally(() => { submitting.current = false })
  }}><header className="modal-header"><div><h2>{mode === 'copy' ? '保存済みファイルの複製' : mode === 'import' ? '原稿から新規作成' : 'マスターファイル作成'}</h2><p className="master-muted">保存前に定義と重複を検証します。</p></div></header><fieldset disabled={busy || generating} className="modal-body master-create-fields master-form-lock">
    <label>カテゴリ<select aria-label="カテゴリ" value={categoryId} onChange={(event) => selectCategory(event.target.value)}>{categories.map((entry) => <option key={entry.id} value={entry.id}>{categoryOptionLabel(entry, files.filter((file) => inCategory(file.path, entry.directory)).length, categories)}</option>)}</select><small>親フォルダは配下を含みます。新規アイテムの自動採番には子フォルダを選んでください。</small></label>
    <label>原稿の形式<select aria-label="新規マスターの形式" value={draftFormat} onChange={(event) => setDraftFormat(event.target.value as 'json' | 'yaml')}><option value="yaml">YAML</option><option value="json">JSON</option></select><small>原稿と一致する形式を選びます。自動提案する保存先の拡張子にも反映します。</small></label>
    {!isProgressionPreset && <label>ファイル名用 slug（小文字英数字）<input value={slug} onChange={(event) => setSlug(event.target.value)} placeholder="iron-sword" /><small>提案: {slugOf(slug) || 'new-master'}</small></label>}
    {isItem && <><label className="master-checkbox"><input type="checkbox" checked={autoItemId} onChange={(event) => setAutoItemId(event.target.checked)} />カテゴリに沿ったアイテムID・ファイル名を自動採番</label>{autoItemId && <label className="master-checkbox"><input type="checkbox" checked={debug} onChange={(event) => setDebug(event.target.checked)} />デバッグ用 group z を使用</label>}</>}
    {selected?.directory.includes('features.class') && <label className="master-checkbox"><input type="checkbox" checked={autoName} onChange={(event) => setAutoName(event.target.checked)} />schemaVersion / order / id からファイル名を生成</label>}
    {!autoItemId && !autoName && <label className="master-checkbox"><input type="checkbox" checked={autoPath} onChange={(event) => { setAutoPath(event.target.checked); if (!filePath) setFilePath(generatedPath) }} />{isProgressionPreset ? 'プリセットIDから保存先を自動提案' : 'slugから保存先を自動提案'}</label>}
    <label>保存先（Filebase内の相対パス）<input value={path} disabled={autoPath || autoItemId && isItem || autoName} onChange={(event) => setFilePath(event.target.value)} /><small>{autoItemId && isItem ? 'ID・グループの採番後、確定したファイル名を表示します。' : autoName ? '原稿の定義から確定したファイル名を表示します。' : 'サブフォルダや既存の命名規則も直接指定できます。'}</small></label>
    {mode === 'new' && <div className="master-add-row">{selected?.templates.length ? <label>テンプレート<select value={templateIndex} onChange={async (event) => { const index = Number(event.target.value); if (generationPending.current || raw !== initialRaw.current && !(await allowReplace())) return; setTemplateIndex(index); setRaw(selected.templates[index].raw); setDraftFormat(selected.templates[index].path.toLowerCase().endsWith('.json') ? 'json' : 'yaml') }}>{selected.templates.map((entry, index) => <option key={entry.path} value={index}>{files.find((file) => file.path === entry.path)?.name ? `${stripMinecraftFormatting(files.find((file) => file.path === entry.path)!.name!)} · ` : ''}{baseName(entry.path)}</option>)}</select></label> : null}{Boolean(selected?.jsonSchemas.length) && <button type="button" className="button" onClick={() => void createFromSchema()}>Schemaから必須項目を生成</button>}</div>}
    <label>原稿<textarea className="master-raw" aria-label="新規マスター原稿" spellCheck={false} value={raw} onChange={(event) => setRaw(event.target.value)} /></label>
    {mode === 'copy' && <p className="master-muted">読み込んだ保存済み原稿から新しいファイルを作成します。アイテムの自動採番以外は、原稿のIDを新しい一意の値へ変更してください。</p>}
    {generating && <p role="status">Schemaから原稿を生成中です…</p>}
    {error && <p className="error-message" role="alert">{error}</p>}
  </fieldset><footer className="modal-footer"><button type="button" className="button" disabled={busy} onClick={cancel}>キャンセル</button><span className="master-spacer" /><button type="submit" className="button primary" disabled={busy || generating}>{busy ? '作成中…' : '検証して作成'}</button></footer></form></Modal></>
}
