import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import App from './App'
import { ApiError, editorApi } from './api/editorApi'
import type { NodeMaster, StructureDocument } from './types/editor'

vi.mock('./api/editorApi', async (original) => ({
  ...await original<typeof import('./api/editorApi')>(),
  editorApi: Object.fromEntries(['metadata', 'listClasses', 'listSkills', 'listNodes', 'listStructures', 'listSchemas', 'getSchema', 'getSettings', 'saveNode', 'saveStructure', 'validateStructure'].map((name) => [name, vi.fn()])),
}))
vi.mock('./components/MasterDataEditor', () => ({ MasterDataEditor: () => null }))
vi.mock('./components/NodeSidebar', () => ({ NodeSidebar: ({ nodes, placedIds, onEdit, onPlace, placementDisabled, paginationContext }: { nodes: NodeMaster[]; placedIds: Set<string>; onEdit: (node: NodeMaster) => void; onPlace: (node: NodeMaster) => void; placementDisabled: boolean; paginationContext: string }) => <><output aria-label="一覧の表示条件">{paginationContext}</output><button onClick={() => onEdit(nodes[0])}>ノードを編集</button>{nodes.filter((entry) => !placedIds.has(entry.nodeId)).map((entry) => <button key={entry.nodeId} disabled={placementDisabled} onClick={() => onPlace(entry)}>ノード #{entry.nodeId} を座標配置</button>)}</> }))
vi.mock('./components/NodeEditor', () => ({ NodeEditor: ({ node, onSave, errorMessage }: { node: NodeMaster; onSave: (node: NodeMaster) => void; errorMessage?: string }) => <div role="dialog"><button onClick={() => onSave({ ...node, name: '下書き' })}>編集中ノードを保存</button>{errorMessage && <p role="alert">{errorMessage}</p>}</div> }))
vi.mock('./components/SkillTreeCanvas', () => ({ SkillTreeCanvas: ({ structure, onRecord, onSelectedNode }: { structure: StructureDocument; onRecord: (structure: StructureDocument) => void; onSelectedNode: (nodeId: string) => void }) => <><output aria-label="構造名">{structure.name}</output><output aria-label="構造の配置">{JSON.stringify(structure.nodes)}</output><button onClick={() => onRecord({ ...structure, name: structure.name + '変更' })}>構造を編集</button><button onClick={() => onSelectedNode(structure.nodes[0].nodeId)}>最初のノードを選択</button>{structure.nodes[1] && <button onClick={() => onSelectedNode(structure.nodes[1].nodeId)}>別のノードを選択</button>}</> }))

const node: NodeMaster = { $schema: 'node.schema.json', schemaVersion: 1, nodeId: '1000', name: 'original', icon: 'STONE', tags: [], pointType: 'CP', pointCost: 1, effects: [] }
const structure: StructureDocument = { $schema: 'structure.schema.json', schemaVersion: 1, structureId: 'main', name: 'main', rootNodeId: '1000', nodes: [{ nodeId: '1000', x: 0, y: 0, z: 0 }], edges: [] }

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(editorApi.listNodes).mockResolvedValue([{ fileName: '1000.json', content: node, revision: 'node-before' }])
  vi.mocked(editorApi.listStructures).mockResolvedValue([{ fileName: 'main.json', content: structure, revision: 'structure-before' }])
  vi.mocked(editorApi.listSchemas).mockResolvedValue([])
  vi.mocked(editorApi.listClasses).mockResolvedValue([])
  vi.mocked(editorApi.listSkills).mockResolvedValue([])
  vi.mocked(editorApi.metadata).mockResolvedValue({} as Awaited<ReturnType<typeof editorApi.metadata>>)
  vi.mocked(editorApi.getSettings).mockResolvedValue({ content: { worldName: 'world', structureId: 'main', centerX: 0, centerY: 0, centerZ: 0 }, revision: 'settings-before' })
  vi.mocked(editorApi.validateStructure).mockResolvedValue({ isValid: true, issues: [] })
})

async function openTree() {
  render(<App />)
  fireEvent.click(await screen.findByRole('button', { name: 'スキルツリー' }))
  await screen.findByRole('button', { name: 'ノードを編集' }, { timeout: 5_000 })
}

describe('画面の保存元の版', () => {
  it('passes structure and simulation changes to list paging while ordinary structure edits keep its context', async () => {
    vi.mocked(editorApi.listStructures).mockResolvedValue([{ fileName: 'main.json', content: structure, revision: 'main' },
      { fileName: 'other.json', content: { ...structure, structureId: 'other' }, revision: 'other' }])
    vi.mocked(editorApi.listClasses).mockResolvedValue([{ id: 'adventurer', name: '冒険者', parentClassIds: [] }, { id: 'mage', name: '魔導士', parentClassIds: [] }])
    await openTree()
    const context = () => screen.getByLabelText('一覧の表示条件').textContent
    const beforeSwitch = context()
    fireEvent.change(screen.getByRole('combobox', { name: '構造' }), { target: { value: 'other' } })
    expect(context()).not.toBe(beforeSwitch)
    const afterSwitch = context()
    fireEvent.click(screen.getByRole('button', { name: '構造を編集' }))
    expect(context()).toBe(afterSwitch)
    fireEvent.click(screen.getByLabelText('ゲーム内表示シミュレーション'))
    expect(context()).not.toBe(afterSwitch)
    const afterToggle = context()
    fireEvent.change(screen.getByLabelText('現在の職業'), { target: { value: 'mage' } })
    expect(context()).not.toBe(afterToggle)
    const afterClass = context()
    fireEvent.change(screen.getByLabelText('プレイヤーLv.'), { target: { value: '20' } })
    expect(context()).not.toBe(afterClass)
    expect(editorApi.saveNode).not.toHaveBeenCalled()
    expect(editorApi.saveStructure).not.toHaveBeenCalled()
  })

  it('一覧から同じ座標へ配置し、幅変更でもInspector入力を保持して構造の履歴へ記録する', async () => {
    const next = { ...node, nodeId: '1001', name: '追加ノード' }
    vi.mocked(editorApi.listNodes).mockResolvedValue([{ fileName: '1000.json', content: node, revision: 'first' }, { fileName: '1001.json', content: next, revision: 'second' }])
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true)
    vi.stubGlobal('innerWidth', 900)
    try {
      await openTree()
      fireEvent.click(screen.getByRole('button', { name: '最初のノードを選択' }))
      fireEvent.change(screen.getByLabelText('名前'), { target: { value: '保持する下書き' } })
      fireEvent.click(screen.getByRole('button', { name: 'ノード #1001 を座標配置' }))
      fireEvent.change(screen.getByLabelText('配置先 X'), { target: { value: '0' } })
      vi.stubGlobal('innerWidth', 1400)
      fireEvent(window, new Event('resize'))
      expect(screen.getByLabelText('配置先 X')).toHaveValue('0')
      fireEvent.click(screen.getByRole('button', { name: '構造へ配置' }))
      expect(screen.getByLabelText('構造の配置')).toHaveTextContent('"nodeId":"1001","x":0,"y":0,"z":0')
      expect(screen.getByLabelText('名前')).toHaveValue('保持する下書き')
      expect(confirm).not.toHaveBeenCalled()
      expect(editorApi.saveStructure).not.toHaveBeenCalled()
      fireEvent.click(screen.getByTitle('Undo (Ctrl+Z)'))
      expect(confirm).toHaveBeenCalledOnce()
      expect(screen.getByLabelText('構造の配置')).not.toHaveTextContent('1001')
      fireEvent.click(screen.getByTitle('Redo (Ctrl+Y)'))
      expect(screen.getByLabelText('構造の配置')).toHaveTextContent('1001')
    } finally { confirm.mockRestore(); vi.unstubAllGlobals() }
  })

  it('実インスペクターの未保存入力は別ノード・構造・再読込の確認キャンセルで保持する', async () => {
    const secondNode = { ...node, nodeId: '1001', name: 'second' }
    vi.mocked(editorApi.listNodes).mockResolvedValue([{ fileName: '1000.json', content: node, revision: 'first' }, { fileName: '1001.json', content: secondNode, revision: 'second' }])
    vi.mocked(editorApi.listStructures).mockResolvedValue([{ fileName: 'main.json', content: { ...structure, nodes: [...structure.nodes, { nodeId: '1001', x: 1, y: 0, z: 0 }] }, revision: 'main' }, { fileName: 'other.json', content: { ...structure, structureId: 'other' }, revision: 'other' }])
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false)
    try {
      await openTree()
      fireEvent.click(screen.getByRole('button', { name: '最初のノードを選択' }))
      fireEvent.change(screen.getByLabelText('名前'), { target: { value: 'インスペクターの下書き' } })
      fireEvent.click(screen.getByRole('button', { name: '別のノードを選択' }))
      expect(screen.getByLabelText('名前')).toHaveValue('インスペクターの下書き')
      fireEvent.change(screen.getByRole('combobox', { name: '構造' }), { target: { value: 'other' } })
      expect(screen.getByRole('combobox', { name: '構造' })).toHaveValue('main')
      fireEvent.click(screen.getByRole('button', { name: '再読み込み' }))
      expect(editorApi.listNodes).toHaveBeenCalledOnce()
      expect(screen.getByLabelText('名前')).toHaveValue('インスペクターの下書き')
      fireEvent.click(screen.getByRole('button', { name: '詳細' }))
      expect(screen.getByLabelText('名前')).toHaveValue('インスペクターの下書き')
      fireEvent.click(screen.getByRole('button', { name: 'ノードを編集' }))
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      const event = new Event('beforeunload', { cancelable: true })
      window.dispatchEvent(event)
      expect(event.defaultPrevented).toBe(true)
      expect(confirm).toHaveBeenCalledTimes(5)
      confirm.mockReturnValue(true)
      fireEvent.click(screen.getByRole('button', { name: '別のノードを選択' }))
      expect(screen.getByLabelText('名前')).toHaveValue('second')
    } finally { confirm.mockRestore() }
  })

  it('実インスペクターの未確定数値がある場合は構造保存とページ終了を保護する', async () => {
    await openTree()
    fireEvent.click(screen.getByRole('button', { name: '構造を編集' }))
    fireEvent.click(screen.getByRole('button', { name: '最初のノードを選択' }))
    fireEvent.change(screen.getByLabelText('コスト'), { target: { value: '-' } })
    expect(screen.getByRole('button', { name: '構造を保存' })).toBeDisabled()
    const event = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(event)
    expect(event.defaultPrevented).toBe(true)
    expect(screen.getByLabelText('コスト')).toHaveValue('-')
  })
  it('検証と保存の待機中は構造の変更・切替・Undoを止める', async () => {
    let finishValidation!: (value: Awaited<ReturnType<typeof editorApi.validateStructure>>) => void
    let finishSave!: (value: Awaited<ReturnType<typeof editorApi.saveStructure>>) => void
    vi.mocked(editorApi.validateStructure).mockReturnValue(new Promise((resolve) => { finishValidation = resolve }))
    vi.mocked(editorApi.saveStructure).mockReturnValue(new Promise((resolve) => { finishSave = resolve }))
    await openTree()
    fireEvent.click(screen.getByRole('button', { name: '構造を編集' }))
    fireEvent.click(screen.getByRole('button', { name: '最初のノードを選択' }))
    fireEvent.click(screen.getByRole('button', { name: '構造を保存' }))
    const assertLocked = () => {
      expect(screen.getByRole('combobox', { name: '構造' })).toBeDisabled()
      expect(screen.getByTitle('Undo (Ctrl+Z)')).toBeDisabled()
      expect(screen.getByRole('button', { name: '補助自動配置' })).toBeDisabled()
      for (const label of ['名前', 'X', 'Y', 'Z', 'コスト']) expect((screen.getByLabelText(label) as HTMLInputElement).disabled).toBe(true)
      fireEvent.change(screen.getByLabelText('名前'), { target: { value: '保存待機中の変更' } })
      expect(screen.getByLabelText('名前')).toHaveValue('original')
      fireEvent.click(screen.getByRole('button', { name: '構造を編集' }))
      fireEvent.keyDown(window, { key: 'z', ctrlKey: true })
      expect(screen.getByLabelText('構造名')).toHaveTextContent('main変更')
    }
    assertLocked()
    await act(async () => finishValidation({ isValid: true, issues: [] }))
    await waitFor(() => expect(editorApi.saveStructure).toHaveBeenCalledOnce())
    assertLocked()
    await act(async () => finishSave({ content: { ...structure, name: 'main変更' }, revision: 'after' }))
    expect(screen.getByRole('combobox', { name: '構造' })).toBeEnabled()
    expect(screen.getByLabelText('構造名')).toHaveTextContent('main変更')
  })
  it('ノードの読込時の版を送り、成功後の再編集は新しい版を送る', async () => {
    vi.mocked(editorApi.saveNode).mockResolvedValue({ content: { ...node, name: '下書き' }, revision: 'node-after' })
    await openTree()
    fireEvent.click(screen.getByRole('button', { name: 'ノードを編集' }))
    fireEvent.click(await screen.findByRole('button', { name: '編集中ノードを保存' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(editorApi.saveNode).toHaveBeenLastCalledWith(expect.objectContaining({ name: '下書き' }), 'node-before')
    fireEvent.click(screen.getByRole('button', { name: 'ノードを編集' }))
    fireEvent.click(await screen.findByRole('button', { name: '編集中ノードを保存' }))
    await waitFor(() => expect(editorApi.saveNode).toHaveBeenLastCalledWith(expect.objectContaining({ name: '下書き' }), 'node-after'))
  })

  it('構造の競合後も未保存の構造と元の版を保持して再試行する', async () => {
    vi.mocked(editorApi.saveStructure).mockRejectedValue(new ApiError('ファイルが変更されています。', 409))
    await openTree()
    fireEvent.click(screen.getByRole('button', { name: '構造を編集' }))
    fireEvent.click(screen.getByRole('button', { name: '構造を保存' }))
    await screen.findByText('ファイルが変更されています。')
    expect(editorApi.saveStructure).toHaveBeenLastCalledWith(expect.objectContaining({ name: 'main変更' }), 'structure-before')
    expect(screen.getByRole('button', { name: '構造を保存' })).toBeEnabled()
    fireEvent.click(screen.getByRole('button', { name: '構造を保存' }))
    await waitFor(() => expect(editorApi.saveStructure).toHaveBeenCalledTimes(2))
    expect(editorApi.saveStructure).toHaveBeenLastCalledWith(expect.objectContaining({ name: 'main変更' }), 'structure-before')
  })
})
