import { lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useDocking, usePanelDocument } from '../docking/dockPanel'
import { isAndroidEditor } from '../androidEditor'
import { ApiError, editorApi } from '../api/editorApi'
import { NodeSidebar } from './NodeSidebar'
import { useNodeListing } from './useNodeListing'
import { DEFAULT_NODE_SIZE } from '../state/skillTreeMapLayout'
import { SkillTreeLegend, type NodeKind } from './skillTreeMapPresentation'
import { NodePlacementDialog } from './NodePlacementDialog'
import { PlacementInspector } from './PlacementInspector'
import { defaultFromSchema } from './SchemaForm'
import { SkillTreeCanvas, type CanvasFocusRequest } from './SkillTreeCanvas'
import { ValidationPanel } from './ValidationPanel'
import { WorkspaceLayout, type LayoutPane } from './WorkspaceLayout'
import { buildNodeFieldSuggestions, minecraftMaterialSuggestions } from '../data/nodeFieldSuggestions'
import { duplicateNodeDraft } from '../data/nodeDuplication'
import { useHistory } from '../state/history'
import { applyAuxiliaryLayout } from '../state/autoLayout'
import { defaultSchema } from '../state/schemaSelection'
import { isNodeVisibleInSimulation } from '../state/nodeVisibility'
import { stripMinecraftFormatting } from '../utils/minecraft'
import type {
  ClassMasterSummary,
  EditorMetadata,
  JsonObject,
  LoadedSchema,
  NodeMaster,
  PluginSkillTreeSettings,
  SchemaSummary,
  SkillMasterSummary,
  StoredDocument,
  StructureDocument,
  ValidationReport,
} from '../types/editor'

const emptyStructure = (): StructureDocument => ({
  $schema: '../schemas/structure.v1.schema.json',
  schemaVersion: 1,
  structureId: '',
  name: '',
  rootNodeId: '',
  nodes: [],
  edges: [],
})

interface EditorTarget {
  node: JsonObject | NodeMaster
  isNew: boolean
  revision?: string
}

type WorkspacePane = 'nodes' | 'canvas' | 'details'

const NODE_SIZE_STORAGE_KEY = 'astralrecord.skilltree-editor.node-size'
const MIN_NODE_SIZE = 32
const MAX_NODE_SIZE = 140
const SettingsDialog = lazy(() => import('./SettingsDialog').then((module) => ({ default: module.SettingsDialog })))
const NodeEditor = lazy(() => import('./NodeEditor').then((module) => ({ default: module.NodeEditor })))

function initialNodeSize(): number {
  const saved = typeof window === 'undefined' ? null : window.localStorage.getItem(NODE_SIZE_STORAGE_KEY)
  const stored = saved === null ? Number.NaN : Number(saved)
  return Number.isFinite(stored)
    ? Math.min(MAX_NODE_SIZE, Math.max(MIN_NODE_SIZE, stored))
    : DEFAULT_NODE_SIZE
}

export function SkillTreeWorkspace({ active, onDirtyChange }: { active: boolean; onDirtyChange: (dirty: boolean) => void }) {
  const workspaceElement = useRef<HTMLElement>(null)
  const panelDocument = usePanelDocument()
  const panelWindow = panelDocument.defaultView!
  const isDocked = Boolean(useDocking())
  const [nodeDocuments, setNodeDocuments] = useState<StoredDocument<NodeMaster>[]>([])
  const [structureDocuments, setStructureDocuments] = useState<StoredDocument<StructureDocument>[]>([])
  const [schemas, setSchemas] = useState<SchemaSummary[]>([])
  const [nodeSchemas, setNodeSchemas] = useState<LoadedSchema[]>([])
  const [classMasters, setClassMasters] = useState<ClassMasterSummary[]>([])
  const [skillMasters, setSkillMasters] = useState<SkillMasterSummary[]>([])
  const [settings, setSettings] = useState<PluginSkillTreeSettings>({
    worldName: 'world', structureId: '', centerX: 0, centerY: 0, centerZ: 0,
  })
  const [settingsRevision, setSettingsRevision] = useState('')
  const [metadata, setMetadata] = useState<EditorMetadata | null>(null)
  const [selectedStructureId, setSelectedStructureId] = useState('')
  const [selectedNodeId, setSelectedNodeId] = useState<string | null>(null)
  const [query, setQuery] = useState('')
  const [selectedTag, setSelectedTag] = useState('')
  const [selectedKind, setSelectedKind] = useState<NodeKind | ''>('')
  const [simulationEnabled, setSimulationEnabled] = useState(false)
  const [simulationClassId, setSimulationClassId] = useState('adventurer')
  const [simulationPlayerLevel, setSimulationPlayerLevel] = useState(1)
  const [nodeEditor, setNodeEditor] = useState<EditorTarget | null>(null)
  const [settingsOpen, setSettingsOpen] = useState(false)
  const [nodeDirty, setNodeDirty] = useState(false)
  const [placementNode, setPlacementNode] = useState<NodeMaster | null>(null)
  const [placementDirty, setPlacementDirty] = useState(false)
  const [settingsDirty, setSettingsDirty] = useState(false)
  const [inspectorDirty, setInspectorDirty] = useState(false)
  const [inspectorInputValid, setInspectorInputValid] = useState(true)
  const [report, setReport] = useState<ValidationReport | null>(null)
  const [loading, setLoading] = useState(true)
  const [saving, setSaving] = useState(false)
  const [validating, setValidating] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [iconRevision, setIconRevision] = useState(0)
  const [nodeSize, setNodeSize] = useState(initialNodeSize)
  const [visiblePanes, setVisiblePanes] = useState<Record<WorkspacePane, boolean>>({
    nodes: true,
    canvas: true,
    details: true,
  })
  const [focusedPane, setFocusedPane] = useState<LayoutPane>('center')
  const [savedSnapshot, setSavedSnapshot] = useState(JSON.stringify(emptyStructure()))
  const [focusRequest, setFocusRequest] = useState<CanvasFocusRequest | null>(null)
  const clearFocusRequest = useCallback((handled: CanvasFocusRequest) => {
    setFocusRequest((current) => current === handled ? null : current)
  }, [])
  const history = useHistory(emptyStructure())

  const nodes = useMemo(
    () => nodeDocuments.map((document) => document.content).sort((a, b) => a.nodeId.localeCompare(b.nodeId, undefined, { numeric: true })),
    [nodeDocuments],
  )
  const structures = useMemo(() => structureDocuments.map((document) => document.content), [structureDocuments])
  const currentStructure = history.present
  // 構造が変わったときだけ比較する。選択などの再描画のたびに全体を文字列化しない。
  const structureChanged = useMemo(() => JSON.stringify(currentStructure) !== savedSnapshot, [currentStructure, savedSnapshot])
  const dirty = Boolean(selectedStructureId) && structureChanged
  const anyDirty = dirty || nodeDirty || settingsDirty || inspectorDirty || placementDirty
  useEffect(() => { onDirtyChange(anyDirty) }, [anyDirty, onDirtyChange])
  const placedIds = useMemo(() => new Set(currentStructure.nodes.map((node) => node.nodeId)), [currentStructure.nodes])
  const nodeMasters = useMemo(() => new Map(nodes.map(node => [node.nodeId, node])), [nodes])
  const selectedMaster = selectedNodeId ? nodeMasters.get(selectedNodeId) ?? null : null
  const tagSuggestions = useMemo(
    () => [...new Set(nodes.flatMap((node) => node.tags))].sort((a, b) => a.localeCompare(b, 'ja')),
    [nodes],
  )
  const nodeFieldSuggestions = useMemo(
    () => buildNodeFieldSuggestions(tagSuggestions, skillMasters),
    [skillMasters, tagSuggestions],
  )
  const simulatedNodes = useMemo(
    () => simulationEnabled
      ? nodes.filter((node) => isNodeVisibleInSimulation(node, classMasters, {
          currentClassId: simulationClassId,
          playerLevel: simulationPlayerLevel,
        }))
      : nodes,
    [classMasters, nodes, simulationClassId, simulationEnabled, simulationPlayerLevel],
  )
  const simulationVisibleNodeIds = useMemo(
    () => simulationEnabled ? new Set(simulatedNodes.map((node) => node.nodeId)) : null,
    [simulatedNodes, simulationEnabled],
  )
  const { entries: matchingEntries, matchingNodeIds } = useNodeListing({
    nodes: simulatedNodes, skillMasters, classMasters, rootNodeId: currentStructure.rootNodeId,
    query, selectedTag, selectedKind,
  })

  const visiblePlacementCount = useMemo(() => simulationVisibleNodeIds
    ? currentStructure.nodes.filter(node => simulationVisibleNodeIds.has(node.nodeId)).length
    : currentStructure.nodes.length, [currentStructure.nodes, simulationVisibleNodeIds])
  const simulationClass = classMasters.find(entry => entry.id === simulationClassId)
  const simulationClassName = simulationClass ? stripMinecraftFormatting(simulationClass.name) : simulationClassId

  const showError = useCallback((reason: unknown) => {
    if (reason instanceof ApiError) {
      const payload = reason.payload as Partial<ValidationReport> | undefined
      if (payload?.issues) setReport(payload as ValidationReport)
      setError(reason.message)
    } else {
      setError(reason instanceof Error ? reason.message : String(reason))
    }
  }, [])

  const load = useCallback(async (reload = false) => {
    setLoading(true)
    setError('')
    try {
      const [loadedNodes, loadedStructures, loadedSchemas, loadedSettings, loadedMetadata, loadedClasses, loadedSkills] = await Promise.all([
        editorApi.listNodes(reload),
        editorApi.listStructures(reload),
        editorApi.listSchemas(),
        editorApi.getSettings(),
        isAndroidEditor() ? null : editorApi.metadata(),
        editorApi.listClasses(),
        editorApi.listSkills(),
      ])
      setNodeDocuments(loadedNodes)
      setStructureDocuments(loadedStructures)
      setSchemas(loadedSchemas)
      setSettings(loadedSettings.content)
      setSettingsRevision(loadedSettings.revision)
      setMetadata(loadedMetadata)
      setClassMasters(loadedClasses)
      setSkillMasters(loadedSkills)
      setSimulationClassId((current) => loadedClasses.some((entry) => entry.id === current)
        ? current
        : loadedClasses.find((entry) => entry.id === 'adventurer')?.id ?? loadedClasses[0]?.id ?? '')
      const loadedNodeSchemas = await Promise.all(loadedSchemas
        .filter((schema) => schema.entityKind === 'node')
        .map(async (summary) => ({ summary, content: await editorApi.getSchema(summary.fileName) })))
      setNodeSchemas(loadedNodeSchemas)

      const preferredId = loadedStructures.some((document) => document.content.structureId === loadedSettings.content.structureId)
        ? loadedSettings.content.structureId
        : loadedStructures[0]?.content.structureId ?? ''
      const preferred = loadedStructures.find((document) => document.content.structureId === preferredId)?.content
      setSelectedStructureId(preferredId)
      if (preferred) {
        history.reset(preferred)
        setSavedSnapshot(JSON.stringify(preferred))
      }
    } catch (reason) {
      showError(reason)
    } finally {
      setLoading(false)
    }
  }, [history.reset, showError])

  useEffect(() => { void load() }, [load])
  useEffect(() => {
    window.localStorage.setItem(NODE_SIZE_STORAGE_KEY, String(nodeSize))
  }, [nodeSize])
  useEffect(() => {
    const beforeUnload = (event: BeforeUnloadEvent) => {
      if (!anyDirty) return
      event.preventDefault()
    }
    window.addEventListener('beforeunload', beforeUnload)
    return () => window.removeEventListener('beforeunload', beforeUnload)
  }, [anyDirty])
  useEffect(() => {
    const keyboard = (event: KeyboardEvent) => {
      if (!active || saving || !inspectorInputValid) return
      if (isDocked && !workspaceElement.current?.contains(panelDocument.activeElement)) return
      const target = event.target as HTMLElement | null
      if (target?.matches('input, textarea, select') || nodeEditor || settingsOpen || placementNode) return
      if ((event.ctrlKey || event.metaKey) && event.key.toLocaleLowerCase() === 'z') {
        event.preventDefault()
        if (inspectorDirty && !panelWindow.confirm('インスペクターの未保存の入力を破棄して履歴を操作しますか？')) return
        if (inspectorDirty) setSelectedNodeId(null)
        if (event.shiftKey) history.redo()
        else history.undo()
      }
      if ((event.ctrlKey || event.metaKey) && event.key.toLocaleLowerCase() === 'y') {
        event.preventDefault()
        if (inspectorDirty && !panelWindow.confirm('インスペクターの未保存の入力を破棄して履歴を操作しますか？')) return
        if (inspectorDirty) setSelectedNodeId(null)
        history.redo()
      }
    }
    panelWindow.addEventListener('keydown', keyboard)
    return () => panelWindow.removeEventListener('keydown', keyboard)
  }, [active, history, nodeEditor, settingsOpen, placementNode, saving, inspectorDirty, inspectorInputValid, isDocked, panelDocument, panelWindow])

  const selectNode = useCallback((nodeId: string | null) => {
    if (nodeId === selectedNodeId) return true
    if (saving || !inspectorInputValid) return false
    if (inspectorDirty && !window.confirm('インスペクターの未保存の入力を破棄して別のノードへ移動しますか？')) return false
    setSelectedNodeId(nodeId)
    return true
  }, [inspectorDirty, inspectorInputValid, saving, selectedNodeId])

  const showOnCanvas = (nodeId: string) => {
    if (saving || !inspectorInputValid || !selectNode(nodeId)) return
    if (simulationVisibleNodeIds && !simulationVisibleNodeIds.has(nodeId)) {
      setSimulationEnabled(false)
      setNotice('接続先が表示範囲外のため、ゲーム内表示シミュレーションを解除しました。')
    }
    setVisiblePanes((current) => current.canvas ? current : { ...current, canvas: true })
    setFocusedPane('center')
    setFocusRequest({ nodeId })
  }

  const editMaster = (node: NodeMaster) => {
    if (saving) return
    if (inspectorDirty && node === selectedMaster) {
      if (!window.confirm('インスペクターの未保存の入力を破棄してノード編集を開きますか？')) return
      setSelectedNodeId(null)
    }
    setNodeEditor({ node, isNew: false, revision: nodeDocuments.find((document) => document.content.nodeId === node.nodeId)?.revision })
  }

  const changeHistory = (redo: boolean) => {
    if (saving || !inspectorInputValid) return
    if (inspectorDirty && !window.confirm('インスペクターの未保存の入力を破棄して履歴を操作しますか？')) return
    if (inspectorDirty) setSelectedNodeId(null)
    if (redo) history.redo()
    else history.undo()
  }

  const recordCanvas = (value: StructureDocument) => {
    if (saving || !inspectorInputValid) return false
    if (selectedNodeId && !value.nodes.some((node) => node.nodeId === selectedNodeId)) {
      if (inspectorDirty && !window.confirm('インスペクターの未保存の入力を破棄して配置を削除しますか？')) return false
      setSelectedNodeId(null)
    }
    history.record(value)
    return true
  }

  const selectStructure = (structureId: string) => {
    if (saving) return
    if ((dirty || inspectorDirty) && !window.confirm('未保存の構造またはインスペクターの変更を破棄しますか？')) return
    const selected = structures.find((structure) => structure.structureId === structureId)
    if (!selected) return
    setSelectedStructureId(structureId)
    history.reset(selected)
    setSavedSnapshot(JSON.stringify(selected))
    setSelectedNodeId(null)
    setFocusRequest(null)
    setReport(null)
  }

  const createStructure = async () => {
    if (saving) return
    if ((dirty || inspectorDirty) && !window.confirm('未保存の構造またはインスペクターの変更を破棄して、新しい構造を作成しますか？')) return
    if (!nodes.length) {
      setError('構造を作る前にノードマスターを1件以上作成してください。')
      return
    }
    const structureId = window.prompt('構造ID（小文字英数字・_-）を入力してください。')?.trim()
    if (!structureId) return
    if (!/^[a-z0-9][a-z0-9_-]*$/.test(structureId)) {
      setError('構造IDは小文字英数字で始め、小文字英数字・_・-だけを使用してください。')
      return
    }
    const name = window.prompt('構造名を入力してください。', structureId)?.trim()
    if (!name) return
    const rootNodeId = window.prompt('開始ノードにするnodeIdを入力してください。', nodes[0].nodeId)?.trim()
    if (!rootNodeId || !nodes.some((node) => node.nodeId === rootNodeId)) {
      setError('存在するnodeIdを開始ノードに指定してください。')
      return
    }
    const structureSchema = schemas.find((schema) => schema.entityKind === 'structure' && schema.isDefault)
      ?? schemas.find((schema) => schema.entityKind === 'structure')
    const draft: StructureDocument = {
      $schema: `../schemas/${structureSchema?.fileName ?? 'structure.v1.schema.json'}`,
      schemaVersion: structureSchema?.version ?? 1,
      structureId,
      name,
      rootNodeId,
      nodes: [{ nodeId: rootNodeId, x: 0, y: 0, z: 0 }],
      edges: [],
    }
    setSaving(true)
    try {
      const response = await editorApi.createStructure(draft)
      const created = response.content
      setStructureDocuments((current) => [...current, { fileName: `${structureId}.json`, content: created, revision: response.revision }])
      setSelectedStructureId(structureId)
      history.reset(created)
      setSavedSnapshot(JSON.stringify(created))
      setNotice(`構造 '${structureId}' を作成しました。`)
    } catch (reason) {
      showError(reason)
    } finally {
      setSaving(false)
    }
  }

  const saveStructure = async () => {
    if (!selectedStructureId || saving) return
    if (!inspectorInputValid) { setError('インスペクターの数値を修正し、座標入力を確定してから保存してください。'); return }
    setSaving(true)
    setError('')
    try {
      const validation = await editorApi.validateStructure(currentStructure, selectedStructureId)
      setReport(validation)
      if (!validation.isValid) {
        setError('検証エラーがあるため保存しませんでした。')
        return
      }
      const response = await editorApi.saveStructure(currentStructure, structureDocuments.find((document) => document.content.structureId === selectedStructureId)?.revision ?? '')
      const saved = response.content
      setStructureDocuments((current) => current.map((document) => document.content.structureId === saved.structureId
        ? { ...document, content: saved, revision: response.revision }
        : document))
      history.reset(saved)
      setSavedSnapshot(JSON.stringify(saved))
      setNotice(`構造 '${saved.structureId}' を保存しました。`)
    } catch (reason) {
      showError(reason)
    } finally {
      setSaving(false)
    }
  }

  const autoLayout = () => {
    if (saving || !inspectorInputValid || !selectedStructureId || currentStructure.nodes.length === 0) return
    if (!window.confirm('現在のX/Z座標を補助自動配置で置き換えますか？（Undoで戻せます）')) return
    history.record(applyAuxiliaryLayout(currentStructure))
    setNotice('補助自動配置を適用しました。最終座標は構造JSONへ明示保存されます。')
  }

  const validateCurrent = async () => {
    setValidating(true)
    setError('')
    try {
      setReport(await editorApi.validateStructure(currentStructure, selectedStructureId ?? undefined))
    } catch (reason) {
      showError(reason)
    } finally {
      setValidating(false)
    }
  }

  const validateAll = async () => {
    setValidating(true)
    setError('')
    try {
      setReport(await editorApi.validateAll())
    } catch (reason) {
      showError(reason)
    } finally {
      setValidating(false)
    }
  }

  const openNewNode = () => {
    const selectedSchema = defaultSchema(nodeSchemas)
    const schemaDefault = selectedSchema ? defaultFromSchema(selectedSchema.content) : null
    if (schemaDefault && typeof schemaDefault === 'object' && !Array.isArray(schemaDefault)) delete schemaDefault.statusChoice
    const template: JsonObject = schemaDefault && typeof schemaDefault === 'object' && !Array.isArray(schemaDefault)
      ? schemaDefault
      : {
          $schema: '../schemas/node.v1.schema.json', schemaVersion: 1, nodeId: '', name: '', icon: '', tags: [],
          pointType: 'CP', pointCost: 1, effects: [],
        }
    if (selectedSchema) template.$schema = `../schemas/${selectedSchema.summary.fileName}`
    template.nodeId = ''
    setNodeEditor({ node: template, isNew: true })
  }

  const saveNode = async (draft: JsonObject) => {
    if (!nodeEditor) return
    setSaving(true)
    setError('')
    try {
      const response = nodeEditor.isNew
        ? await editorApi.createNode(draft)
        : await editorApi.saveNode(draft as NodeMaster, nodeEditor.revision ?? '')
      const saved = response.content
      setNodeDocuments((current) => nodeEditor.isNew
        ? [...current, { fileName: `${saved.nodeId}.json`, content: saved, revision: response.revision }]
        : current.map((document) => document.content.nodeId === saved.nodeId ? { ...document, content: saved, revision: response.revision } : document))
      setNodeEditor(null)
      setNotice(`ノード #${saved.nodeId} を保存しました。`)
    } catch (reason) {
      showError(reason)
    } finally {
      setSaving(false)
    }
  }

  const duplicateNode = (draft: JsonObject) => {
    const sourceNodeId = String(draft.nodeId)
    setNodeEditor({ node: duplicateNodeDraft(draft), isNew: true })
    setNotice(`ノード #${sourceNodeId} の複製を準備しました。保存時に新しいnodeIdを採番します。`)
  }

  const deleteNode = async () => {
    if (!nodeEditor || nodeEditor.isNew) return
    const node = nodeEditor.node as NodeMaster
    if (!window.confirm(`ノード #${node.nodeId} '${node.name}' を削除しますか？`)) return
    setSaving(true)
    try {
      await editorApi.deleteNode(node.nodeId, nodeEditor.revision ?? '')
      setNodeDocuments((current) => current.filter((document) => document.content.nodeId !== node.nodeId))
      setNodeEditor(null)
      setNotice(`ノード #${node.nodeId} を削除しました。`)
    } catch (reason) {
      showError(reason)
    } finally {
      setSaving(false)
    }
  }

  const saveSelectedMaster = async (draft: NodeMaster): Promise<NodeMaster | null> => {
    if (saving || !inspectorInputValid) return null
    setSaving(true)
    setError('')
    try {
      const response = await editorApi.saveNode(draft, nodeDocuments.find((document) => document.content.nodeId === draft.nodeId)?.revision ?? '')
      const saved = response.content
      setNodeDocuments((current) => current.map((document) => document.content.nodeId === saved.nodeId
        ? { ...document, content: saved, revision: response.revision }
        : document))
      setNotice(`ノード #${saved.nodeId} のマスター定義を保存しました。`)
      return saved
    } catch (reason) {
      showError(reason)
      return null
    } finally {
      setSaving(false)
    }
  }

  const retryIcons = () => {
    setIconRevision((current) => current + 1)
    setNotice('Minecraftアイコンを再読み込みします。取得できない場合は外部サービスへの接続を確認してください。')
  }

  const savePluginSettings = async (draft: PluginSkillTreeSettings) => {
    setSaving(true)
    try {
      const saved = await editorApi.saveSettings(draft, settingsRevision)
      setSettings(saved.content)
      setSettingsRevision(saved.revision)
      setSettingsOpen(false)
      setNotice('旧 Paper 版のスキルツリー表示設定を保存しました。')
    } catch (reason) {
      showError(reason)
    } finally {
      setSaving(false)
    }
  }

  if (loading) {
    return <main className="loading-screen"><div className="loader" /><h1>スキルツリーエディタ</h1><p>ワークスペースを読み込んでいます…</p></main>
  }

  return (
    <main ref={workspaceElement} className="app-shell skilltree-workspace">
      <header className="topbar skilltree-header">
        <div className="workspace-heading">
          <div><span className="eyebrow">設計ワークスペース</span><h1>スキルツリーエディタ</h1><p>一覧からノードを配置し、つながりとゲーム内の表示を確認します。</p></div>
          <span className={anyDirty ? 'save-state dirty' : 'save-state'}>{anyDirty ? '未保存の編集あり' : '保存済み'}</span>
        </div>
        <div className="skilltree-primary-toolbar">
        <div className="structure-control">
          <label>構造
            <select value={selectedStructureId} disabled={saving} onChange={(event) => selectStructure(event.target.value)}>
              {!selectedStructureId && <option value="">構造がありません</option>}
              {structures.map((structure) => <option key={structure.structureId} value={structure.structureId}>{structure.name} · {structure.structureId}</option>)}
            </select>
          </label>
          <button className="button subtle" onClick={() => void createStructure()} disabled={saving}>＋ 構造</button>
        </div>
        <div className="toolbar">
          <div className="history-actions" role="group" aria-label="構造の編集履歴"><button className="icon-button" onClick={() => changeHistory(false)} disabled={saving || !inspectorInputValid || !history.canUndo} title="Undo (Ctrl+Z)" aria-label="元に戻す Ctrl+Z">↶</button>
          <button className="icon-button" onClick={() => changeHistory(true)} disabled={saving || !inspectorInputValid || !history.canRedo} title="Redo (Ctrl+Y)" aria-label="やり直す Ctrl+Y">↷</button></div>
          <button className="button primary" onClick={() => void saveStructure()} disabled={!dirty || saving || !inspectorInputValid || !selectedStructureId}>
            {saving ? '保存中…' : '構造を保存'}
          </button>
        </div>
        </div>
        <div className="skilltree-secondary-toolbar">
          <div className="pane-toggles" role="group" aria-label="表示パネル">
            {([
              ['nodes', '一覧'],
              ['canvas', 'キャンバス'],
              ['details', '詳細'],
            ] as const).map(([pane, label]) => (
              <button
                className={`button compact pane-toggle ${visiblePanes[pane] ? 'active' : ''}`}
                key={pane}
                type="button"
                disabled={saving || visiblePanes[pane] && Object.values(visiblePanes).filter(Boolean).length === 1}
                aria-pressed={visiblePanes[pane]}
                onClick={() => {
                  if (pane === 'details' && visiblePanes.details && inspectorDirty
                      && !window.confirm('インスペクターの未保存の入力を破棄して詳細を閉じますか？')) return
                  setVisiblePanes((current) => ({ ...current, [pane]: !current[pane] }))
                }}
              >
                {label}
              </button>
            ))}
          </div>
          <span className="skilltree-structure-summary">{currentStructure.nodes.length} ノード · {currentStructure.edges.length} 接続</span>
          <div className="skilltree-utility-actions">
          <button className="button subtle" onClick={autoLayout} disabled={saving || !inspectorInputValid || !selectedStructureId || currentStructure.nodes.length === 0}>補助自動配置</button>
          <button className="button subtle" onClick={() => setSettingsOpen(true)}>旧 Paper 表示設定</button>
          <button className="button subtle" onClick={retryIcons} title="取得に失敗したMinecraftアイコンを再読み込み">アイコン再読込</button>
          <button className="button subtle" disabled={saving} onClick={() => {
            if (anyDirty && !window.confirm('未保存の編集を破棄して再読み込みしますか？')) return
            setNodeEditor(null)
            setSettingsOpen(false)
            setSelectedNodeId(null)
            setFocusRequest(null)
            void load(true)
          }}>再読み込み</button>
          </div>
        </div>
      </header>

      {(error || notice) && (
        <div className={`toast ${error ? 'error' : 'success'}`}>
          <span>{error || notice}</span>
          <button onClick={() => { setError(''); setNotice('') }}>×</button>
        </div>
      )}

      <WorkspaceLayout
        focusedPane={focusedPane}
        onActivatePane={(pane) => {
          setFocusedPane(pane)
          setVisiblePanes((current) => ({ ...current, [pane === 'left' ? 'nodes' : pane === 'center' ? 'canvas' : 'details']: true }))
        }}
        leftVisible={visiblePanes.nodes}
        centerVisible={visiblePanes.canvas}
        rightVisible={visiblePanes.details}
        left={(
          <NodeSidebar
            nodes={simulatedNodes}
            entries={matchingEntries}
            placedIds={placedIds}
            query={query}
            selectedTag={selectedTag}
            selectedKind={selectedKind}
            onKindChange={setSelectedKind}
            paginationContext={JSON.stringify([selectedStructureId, simulationEnabled, simulationClassId, simulationPlayerLevel])}
            onQueryChange={setQuery}
            onTagChange={setSelectedTag}
            onEdit={editMaster}
            onCreate={openNewNode}
            onPlace={(node) => { if (!saving && inspectorInputValid && selectedStructureId && !placedIds.has(node.nodeId)) setPlacementNode(node) }}
            onShow={selectedStructureId ? node => showOnCanvas(node.nodeId) : undefined}
            selectedNodeId={selectedNodeId}
            placementDisabled={saving || !inspectorInputValid || !selectedStructureId}
            iconRevision={iconRevision}
          />
        )}
        center={(
          <section className="canvas-column" inert={saving || !inspectorInputValid} aria-busy={saving}>
            <div>
              <div className={`simulation-toolbar ${simulationEnabled ? 'active' : ''}`}>
                <label className="simulation-toggle">
                  <input
                    type="checkbox"
                    checked={simulationEnabled}
                    onChange={(event) => setSimulationEnabled(event.target.checked)}
                  />
                  ゲーム内表示シミュレーション
                </label>
                <label>現在の職業
                  <select
                    value={simulationClassId}
                    disabled={!simulationEnabled}
                    onChange={(event) => setSimulationClassId(event.target.value)}
                  >
                    {classMasters.map((entry) => (
                      <option key={entry.id} value={entry.id}>
                        {stripMinecraftFormatting(entry.name)} · {entry.id}
                      </option>
                    ))}
                  </select>
                </label>
                <label>プレイヤーLv.
                  <input
                    type="number"
                    min={1}
                    step={1}
                    value={simulationPlayerLevel}
                    disabled={!simulationEnabled}
                    onChange={(event) => setSimulationPlayerLevel(Math.max(1, Math.floor(Number(event.target.value) || 1)))}
                  />
                </label>
                <span className="tree-map-scope">{simulationEnabled
                  ? `${simulationClassName}と祖先職・共通ノードを表示中 ${visiblePlacementCount} / ${currentStructure.nodes.length}`
                  : `全ノードを表示中 ${visiblePlacementCount}件`}</span>
                <label>最大ノードサイズ {nodeSize}px
                  <input
                    type="range"
                    min={MIN_NODE_SIZE}
                    max={MAX_NODE_SIZE}
                    step={4}
                    value={nodeSize}
                    aria-label="最大ノードサイズ"
                    onChange={(event) => setNodeSize(Number(event.target.value))}
                  />
                </label>
              </div>
              {selectedStructureId && <SkillTreeLegend />}
            </div>
            {selectedStructureId ? (
              <SkillTreeCanvas
                key={selectedStructureId}
                structure={currentStructure}
                masters={nodes}
                onRecord={recordCanvas}
                onReplace={(value) => { if (!saving && inspectorInputValid) history.replace(value) }}
                onBeginTransaction={() => { if (!saving && inspectorInputValid) history.beginTransaction() }}
                onCommitTransaction={() => { if (!saving && inspectorInputValid) history.commitTransaction() }}
                onSelectedNode={selectNode}
                onEditMaster={editMaster}
                onNotify={setNotice}
                iconRevision={iconRevision}
                visibleNodeIds={simulationVisibleNodeIds}
                matchingNodeIds={matchingNodeIds}
                skillMasters={skillMasters}
                classMasters={classMasters}
                nodeSize={nodeSize}
                selectedNodeId={selectedNodeId}
                androidGestures={isAndroidEditor()}
                focusRequest={focusRequest}
                onFocusHandled={clearFocusRequest}
              />
            ) : (
              <div className="canvas-placeholder"><h2>構造を作成してください</h2><p>ノードマスターを用意し、「＋ 構造」から始めます。</p></div>
            )}
          </section>
        )}
        right={(
          <aside className="right-panel">
            <PlacementInspector
              nodeId={selectedNodeId}
              structure={currentStructure}
              master={selectedMaster}
              masters={nodeMasters}
              onShowNode={showOnCanvas}
              saving={saving}
              onDirtyChange={setInspectorDirty}
              onInputValidityChange={setInspectorInputValid}
              iconRevision={iconRevision}
              materialSuggestions={minecraftMaterialSuggestions}
              tagSuggestions={tagSuggestions}
              skillMasters={skillMasters}
              classMasters={classMasters}
              onChange={(value) => {
                if (saving) return
                if (selectedNodeId && inspectorDirty && !value.nodes.some((node) => node.nodeId === selectedNodeId)
                    && !window.confirm('インスペクターの未保存の入力を破棄して配置を削除しますか？')) return
                history.record(value)
              }}
              onSaveMaster={saveSelectedMaster}
              onEditMaster={editMaster}
              onRetryIcons={retryIcons}
            />
            <ValidationPanel
              report={report}
              validating={validating}
              onValidate={() => void validateCurrent()}
              onValidateAll={() => void validateAll()}
            />
            {metadata && (
              <details className="paths panel-section">
                <summary>読込先</summary>
                <dl>
                  <dt>ワークスペース</dt><dd>{metadata.workspaceRoot}</dd>
                  <dt>ノード</dt><dd>{metadata.nodesPath}</dd>
                  <dt>構造</dt><dd>{metadata.structuresPath}</dd>
                  <dt>スキル</dt><dd>{metadata.skillsPath}</dd>
                  <dt>ステータス一覧</dt><dd>{metadata.statusCatalogPath}</dd>
                  <dt>タグ一覧</dt><dd>{metadata.tagCatalogPath}</dd>
                  <dt>ID採番管理</dt><dd>{metadata.nodeIdSequencePath}</dd>
                  <dt>バックアップ</dt><dd>{metadata.backupPath}</dd>
                  <dt>アイコンキャッシュ</dt><dd>{metadata.minecraftIconCachePath}</dd>
                </dl>
              </details>
            )}
          </aside>
        )}
      />

      {placementNode && <NodePlacementDialog key={`${selectedStructureId}-${placementNode.nodeId}`} node={placementNode} structure={currentStructure} disabled={saving || !inspectorInputValid} onDirtyChange={setPlacementDirty} onClose={() => setPlacementNode(null)} onPlace={(placement) => {
        if (saving || !inspectorInputValid || !selectedStructureId || !nodes.some((node) => node.nodeId === placement.nodeId) || placedIds.has(placement.nodeId)) return false
        history.record({ ...currentStructure, rootNodeId: currentStructure.rootNodeId || placement.nodeId, nodes: [...currentStructure.nodes, placement] })
        setNotice(`ノード #${placement.nodeId} を配置しました。キャンバスで接続や位置を調整できます。`)
        return true
      }} />}
      {nodeEditor && (
        <Suspense fallback={<div role="status">ノード編集画面を読み込んでいます…</div>}>
        <NodeEditor
          node={nodeEditor.node}
          schemas={nodeSchemas}
          isNew={nodeEditor.isNew}
          saving={saving}
          errorMessage={error}
          onDirtyChange={setNodeDirty}
          onSave={saveNode}
          onDuplicate={nodeEditor.isNew ? undefined : duplicateNode}
          onDelete={nodeEditor.isNew ? undefined : deleteNode}
          onCancel={() => setNodeEditor(null)}
          suggestionsByPath={nodeFieldSuggestions}
        />
        </Suspense>
      )}
      {settingsOpen && (
        <Suspense fallback={<div role="status">表示設定を読み込んでいます…</div>}>
        <SettingsDialog
          settings={settings}
          structures={structures}
          saving={saving}
          errorMessage={error}
          onDirtyChange={setSettingsDirty}
          onSave={savePluginSettings}
          onCancel={() => setSettingsOpen(false)}
        />
        </Suspense>
      )}
    </main>
  )
}
