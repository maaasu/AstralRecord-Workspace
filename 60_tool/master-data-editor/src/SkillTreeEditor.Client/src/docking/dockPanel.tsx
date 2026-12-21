import { createContext, useContext, type ReactNode } from 'react'
import { createPortal } from 'react-dom'
import type { DockviewApi } from 'dockview-react'
import { toolIds, toolSpecs } from '../data/desktopTools'
import type { ToolPage } from '../api/toolJobApi'

export const editorPages = [
  { id: 'master', label: 'マスターデータ', icon: 'M4 3h10l4 4v14H4z M13 3v5h5 M8 12h6 M8 16h6' },
  { id: 'design', label: '装備・入手経路', icon: 'M3 3h6v6H3z M15 15h6v6h-6z M6 9v9h9 M15 3h6v6h-6z M9 6h6' },
  { id: 'skilltree', label: 'スキルツリー', icon: 'M12 6v5 M5 16v-5h14v5 M9 2h6v4H9z M2 16h6v5H2z M16 16h6v5h-6z' },
  { id: 'analytics', label: '比較・成長グラフ', icon: 'M3 3v18h18 M6 15l5-6 4 3 5-8' },
  { id: 'telemetry', label: 'プレイ統計・履歴', icon: 'M4 19h16 M7 16V9 M12 16V5 M17 16v-4' },
  { id: 'flow', label: 'ゲーム進行フロー', icon: 'M2 4h6v5H2z M16 4h6v5h-6z M9 15h6v5H9z M8 6.5h8 M19 9v3.5h-7V15' },
  { id: 'topology', label: 'プロジェクト構成', icon: 'M5 3h14v6H5z M5 15h14v6H5z M12 9v6 M8 6h.1 M8 18h.1 M15 6h1 M15 18h1' },
  { id: 'spawner', label: 'ワールド配置・編集', icon: 'M3 5l6-2 6 2 6-2v16l-6 2-6-2-6 2z M9 3v16 M15 5v16' },
  { id: 'live-web', label: 'Web の参照先設定', icon: 'M3 5h18v14H3z M3 10h18' },
  { id: 'releases', label: 'リリース管理', icon: 'M4 6l8-4 8 4v12l-8 4-8-4z M4 6l8 5 8-5 M12 11v11' },
  { id: 'release-notes', label: 'リリースノート', icon: 'M4 3h16v18H4z M8 8h8 M8 12h8 M8 16h5' },
  { id: 'git', label: 'Git 管理', icon: 'M6 8v8m12-8c0 4-3 4-6 4H6 M6 2a3 3 0 1 0 0 6 3 3 0 0 0 0-6z M6 16a3 3 0 1 0 0 6 3 3 0 0 0 0-6z M18 2a3 3 0 1 0 0 6 3 3 0 0 0 0-6z' },
] as const

export type EditorPage = (typeof editorPages)[number]['id']
export const editorPageGroups: { label: string; pages: readonly EditorPage[] }[] = [
  { label: 'データ・配置編集', pages: ['master', 'skilltree', 'spawner'] },
  { label: '設計・分析', pages: ['design', 'flow', 'topology', 'analytics', 'telemetry'] },
  { label: 'バージョン管理', pages: ['git', 'releases', 'release-notes'] },
]
export const editorPageDescriptions: Record<EditorPage, string> = {
  master: 'アイテム・モブ・ダンジョンなどのマスター定義を編集',
  skilltree: '職業のスキルノード・接続・習得条件を図で編集',
  spawner: 'ワールド上のスポナー・NPC・受付地点を地図で編集',
  design: 'ビルドの装備・スキルを設計し、アイテムの入手経路を確認',
  analytics: '保存済みマスターの性能比較・レベル成長を確認',
  telemetry: 'サーバーの実測プレイ統計・スキルDPS・未使用スキル・Discord風チャット検索・攻略履歴を確認',
  flow: 'ダンジョン・ショップ・アイテムなどの参照を矢印でつなぎ、職業別の進行をフロー図で設計',
  topology: 'Dev・Prod の接続図、フォルダ別の反映手順、実機の接続状況を確認',
  'live-web': '共通 Web のプレイデータの参照先を切り替える',
  releases: 'Dev の候補と動作確認を記録し、選択した版を本番の配布画面に引き渡す',
  'release-notes': 'リリース管理の版を紐付けて、お知らせの下書き・プレビュー・Web 公開を行う',
  git: 'ファイルの差分確認、コミット、ブランチ履歴の表示',
}
export type Page = EditorPage | ToolPage
export type DockPanelId = Page | 'navigation' | 'master-folders' | 'master-files' | 'master-validation'

export const isToolPage = (id: DockPanelId): id is ToolPage => id === 'history' || toolIds.some(tool => tool === id)
export const isPage = (id: DockPanelId): id is Page => editorPages.some(page => page.id === id) || isToolPage(id)

export const dockPanels: Record<DockPanelId, string> = {
  navigation: '編集ナビ',
  'master-folders': 'フォルダ',
  'master-files': 'ファイル・検索結果',
  master: 'マスターデータ',
  'master-validation': '検証結果',
  design: '装備・入手経路',
  skilltree: 'スキルツリー',
  analytics: '比較・成長グラフ',
  telemetry: 'プレイ統計・履歴',
  flow: 'ゲーム進行フロー',
  topology: 'プロジェクト構成',
  spawner: 'ワールド配置・編集',
  git: 'Git 管理',
  releases: 'リリース管理',
  'live-web': 'Web の参照先設定',
  'release-notes': 'リリースノート',
  'api-resourcepack-dev': toolSpecs['api-resourcepack-dev'].label,
  minestom: toolSpecs.minestom.label,
  '02': toolSpecs['02'].label,
  '03': toolSpecs['03'].label,
  '05': toolSpecs['05'].label,
  '06': toolSpecs['06'].label,
  '09': toolSpecs['09'].label,
  '12': toolSpecs['12'].label,
  '16': toolSpecs['16'].label,
  history: '実行履歴',
}

export const dockPanelIds = Object.keys(dockPanels) as DockPanelId[]
export const isDockPanelId = (id: string): id is DockPanelId => Object.hasOwn(dockPanels, id)

export interface DockingState {
  api: DockviewApi | undefined
  editorGroupId: string
  targets: ReadonlyMap<DockPanelId, HTMLElement>
  visible: ReadonlySet<DockPanelId>
  open: ReadonlySet<DockPanelId>
  visited: ReadonlySet<DockPanelId>
  activeId: DockPanelId | undefined
  documents: ReadonlyMap<DockPanelId, Document>
  show: (id: DockPanelId, activate?: boolean) => void
  close: (id: DockPanelId) => void
  reset: () => void
}

export const DockingContext = createContext<DockingState | null>(null)
const PanelDocumentContext = createContext<Document | null>(null)
const PanelVisibilityContext = createContext(true)

export const useDocking = () => useContext(DockingContext)
export const usePanelDocument = () => useContext(PanelDocumentContext) ?? document
export const usePanelVisibility = () => useContext(PanelVisibilityContext)

export function DockPanelContent({ id, children }: { id: DockPanelId; children: ReactNode }) {
  const docking = useDocking()
  if (!docking) return children
  const target = docking.targets.get(id)!
  const ownerDocument = docking.documents.get(id) ?? document
  // The target is stable for the entire editor session. A slot can adopt it into
  // a different document without asking React to recreate its component tree.
  return createPortal(<PanelDocumentContext.Provider value={ownerDocument}>
    <PanelVisibilityContext.Provider value={docking.visible.has(id)}>{children}</PanelVisibilityContext.Provider>
  </PanelDocumentContext.Provider>, target)
}
