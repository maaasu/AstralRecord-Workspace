import { respondToConfirmation } from '../test/confirmation'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { masterDataApi } from '../api/masterDataApi'
import { MasterDataEditor } from './MasterDataEditor'
import type { MasterCatalog, MasterDocument } from '../types/masterData'

const original: MasterDocument = { path: '20.features.class/v1.sample.yml', format: 'yaml', revision: 'before', raw: 'id: sample\nname: 検証クラス\nsettings:\n  name: 詳細\n', content: { id: 'sample', name: '検証クラス', settings: { name: '詳細' } }, issues: [] }
const catalog: MasterCatalog = { root: '/save-flow-fixture', backups: '/backups', categories: [{ id: 'class', label: 'クラス', directory: '20.features.class', fileCount: 1, fields: [], documents: [], jsonSchemas: [], templates: [] }] }

beforeEach(() => {
  vi.restoreAllMocks()
  vi.spyOn(masterDataApi, 'catalog').mockResolvedValue(catalog)
  vi.spyOn(masterDataApi, 'files').mockResolvedValue([{ path: original.path, category: 'class', format: 'yaml', name: '検証クラス', id: 'sample', revision: 'before', size: 80, modifiedUtc: '' }])
  vi.spyOn(masterDataApi, 'filterIndex').mockResolvedValue({ sources: [], skillTags: [], tags: [] })
  vi.spyOn(masterDataApi, 'file').mockResolvedValue(original)
  vi.spyOn(masterDataApi, 'references').mockResolvedValue([])
  vi.spyOn(masterDataApi, 'candidates').mockResolvedValue([])
  vi.spyOn(masterDataApi, 'render').mockResolvedValue({ raw: original.raw.replace('検証クラス', '変更済み'), commentsPreserved: true, warnings: [] })
  vi.spyOn(masterDataApi, 'validate').mockResolvedValue({ isValid: true, issues: [] })
  vi.spyOn(masterDataApi, 'save').mockResolvedValue({ ...original, revision: 'after', raw: original.raw.replace('検証クラス', '変更済み'), content: { ...original.content as object, name: '変更済み' } })
})

async function openFile() {
  render(<MasterDataEditor />)
  fireEvent.click(await screen.findByRole('button', { name: /検証クラス/ }))
  await screen.findByRole('textbox', { name: '/name' })
  await waitFor(() => expect(screen.getByRole('button', { name: '原稿 YAML' })).toBeEnabled())
}

function saveKey(repeat = false) {
  const event = new KeyboardEvent('keydown', { key: 's', ctrlKey: true, bubbles: true, cancelable: true, repeat })
  window.dispatchEvent(event)
  return event
}

describe('saving without losing the editing context', () => {
  it('reuses one preview for cross-panel links and keeps pinned and edited tabs', async () => {
    vi.mocked(masterDataApi.file).mockImplementation(async path => ({ ...original, path }))
    const view = render(<MasterDataEditor />)
    const follow = (path: string, requestId: number) => view.rerender(
      <MasterDataEditor openRequest={{ path, pointer: '/name', requestId }} />)
    fireEvent.click(await screen.findByRole('button', { name: /検証クラス/ }))
    await screen.findByRole('textbox', { name: '/name' })
    follow('20.features.class/second.yml', 1)
    await screen.findByRole('button', { name: 'second.yml のタブを閉じる' })
    expect(screen.getAllByRole('tab')).toHaveLength(1)
    fireEvent.doubleClick(await screen.findByRole('tab', { name: '検証クラス · プレビュー' }))
    follow(original.path, 2)
    await screen.findByRole('tab', { name: '検証クラス · プレビュー' })
    fireEvent.change(screen.getByRole('textbox', { name: '/name' }), { target: { value: '変更済み' } })
    fireEvent.click(screen.getByRole('button', { name: '保存 (Ctrl+S)' }))
    await screen.findByText('v1.sample.yml を保存しました。')
    follow('20.features.class/third.yml', 3)
    await screen.findByRole('tab', { name: '検証クラス · プレビュー' })
    expect(screen.getByRole('tab', { name: '変更済み' })).toBeVisible()
    follow('20.features.class/second.yml', 4)
    expect(screen.getByRole('tab', { name: '検証クラス', selected: true })).toBeVisible()
    expect(screen.getAllByRole('tab')).toHaveLength(3)
  })

  it('retains the current preview on read failure and ignores superseded reads', async () => {
    const view = render(<MasterDataEditor />)
    const follow = (requestId: number) => view.rerender(
      <MasterDataEditor openRequest={{ path: `20.features.class/${requestId}.yml`, pointer: '', requestId }} />)
    fireEvent.click(await screen.findByRole('button', { name: /検証クラス/ }))
    await screen.findByRole('textbox', { name: '/name' })
    vi.mocked(masterDataApi.file).mockRejectedValueOnce(new Error('読込失敗のテスト'))
    follow(1)
    await screen.findByText(/読込失敗のテスト/)
    expect(screen.getByRole('textbox', { name: '/name' })).toHaveValue('検証クラス')
    let finish!: (value: MasterDocument) => void
    vi.mocked(masterDataApi.file).mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    follow(2)
    follow(3)
    await screen.findByRole('button', { name: '3.yml のタブを閉じる' })
    await act(async () => finish(original))
    expect(screen.getByRole('button', { name: '3.yml のタブを閉じる' })).toBeVisible()
    expect(screen.getAllByRole('tab')).toHaveLength(1)
  })

  it('consumes Ctrl+S without writing an unchanged document', async () => {
    await openFile()
    act(() => expect(saveKey().defaultPrevented).toBe(true))
    expect(masterDataApi.render).not.toHaveBeenCalled()
    expect(masterDataApi.validate).not.toHaveBeenCalled()
    expect(masterDataApi.save).not.toHaveBeenCalled()
  })

  it('saves only once for repeated shortcuts and shows validation and write progress', async () => {
    let finishRender!: (value: Awaited<ReturnType<typeof masterDataApi.render>>) => void
    let finishValidation!: (value: Awaited<ReturnType<typeof masterDataApi.validate>>) => void
    let finishSave!: (value: MasterDocument) => void
    vi.mocked(masterDataApi.render).mockImplementationOnce(() => new Promise(resolve => { finishRender = resolve }))
    vi.mocked(masterDataApi.validate).mockImplementationOnce(() => new Promise(resolve => { finishValidation = resolve }))
    vi.mocked(masterDataApi.save).mockImplementationOnce(() => new Promise(resolve => { finishSave = resolve }))
    await openFile()
    fireEvent.change(screen.getByRole('textbox', { name: '/name' }), { target: { value: '変更済み' } })
    act(() => { expect(saveKey().defaultPrevented).toBe(true); expect(saveKey().defaultPrevented).toBe(true) })
    expect(masterDataApi.render).toHaveBeenCalledTimes(1)
    expect(screen.getByRole('button', { name: '原稿を準備中…' })).toBeDisabled()
    act(() => expect(saveKey(true).defaultPrevented).toBe(true))
    await act(async () => finishRender({ raw: 'changed', commentsPreserved: true, warnings: [] }))
    expect(screen.getByRole('button', { name: '検証中…' })).toBeDisabled()
    await act(async () => finishValidation({ isValid: true, issues: [] }))
    expect(screen.getByRole('button', { name: '保存中…' })).toBeDisabled()
    act(() => expect(saveKey().defaultPrevented).toBe(true))
    await act(async () => finishSave({ ...original, revision: 'after', raw: 'changed', content: { id: 'sample', name: '変更済み' } }))
    expect(masterDataApi.save).toHaveBeenCalledTimes(1)
    expect(screen.getByRole('button', { name: '保存 (Ctrl+S)' })).toBeDisabled()
    expect(screen.getByText('v1.sample.yml を保存しました。')).toBeVisible()
    act(() => saveKey())
    expect(masterDataApi.save).toHaveBeenCalledTimes(1)
  })

  it('takes a failed form save to the first invalid field while preserving the draft', async () => {
    vi.mocked(masterDataApi.validate).mockResolvedValue({ isValid: false, issues: [
      { severity: 'error', code: 'JSON_SCHEMA', path: '', message: 'Some properties did not match required schema' },
      { severity: 'error', code: 'JSON_SCHEMA', path: '/settings', message: 'Some properties did not match required schema' },
      { severity: 'error', code: 'VALUE', path: '/settings/name', message: '詳細名を修正してください' },
    ] })
    await openFile()
    fireEvent.change(screen.getByRole('textbox', { name: '/name' }), { target: { value: '未保存の名前' } })
    fireEvent.click(screen.getByRole('button', { name: '保存 (Ctrl+S)' }))
    await waitFor(() => expect(screen.getByRole('textbox', { name: '/settings/name' })).toHaveFocus())
    expect(masterDataApi.save).not.toHaveBeenCalled()
    expect(screen.getByRole('tab', { name: '未保存の名前 · 未保存' })).toBeVisible()
    expect(screen.getByText('検証エラーがあるため保存しませんでした。')).toBeVisible()
  })

  it('focuses validation feedback when the invalid field does not exist', async () => {
    vi.mocked(masterDataApi.validate).mockResolvedValue({ isValid: false, issues: [
      { severity: 'error', code: 'JSON_SCHEMA', path: '', message: 'Some properties did not match required schema' },
      { severity: 'error', code: 'REQUIRED', path: '/missing', message: '必須項目がありません' },
    ] })
    await openFile()
    fireEvent.change(screen.getByRole('textbox', { name: '/name' }), { target: { value: '未保存' } })
    fireEvent.click(screen.getByRole('button', { name: '保存 (Ctrl+S)' }))
    await waitFor(() => expect(screen.getByRole('button', { name: /検証結果/ })).toHaveFocus())
    expect(document.activeElement).toHaveTextContent('検証結果')
    expect(screen.getByRole('textbox', { name: '/name' })).toHaveValue('未保存')
    expect(masterDataApi.save).not.toHaveBeenCalled()
  })

  it('keeps raw mode and text intact after a validation error', async () => {
    vi.mocked(masterDataApi.validate).mockResolvedValue({ isValid: false, issues: [{ severity: 'error', code: 'SYNTAX', path: '/', message: '原稿を修正してください' }] })
    await openFile()
    fireEvent.click(screen.getByRole('button', { name: '原稿 YAML' }))
    const raw = await screen.findByRole('textbox', { name: 'マスター原稿' })
    fireEvent.change(raw, { target: { value: 'name: [' } })
    fireEvent.click(screen.getByRole('button', { name: '保存 (Ctrl+S)' }))
    await waitFor(() => expect(screen.getByRole('button', { name: /検証結果/ })).toHaveFocus())
    expect(raw).toHaveValue('name: [')
    expect(masterDataApi.save).not.toHaveBeenCalled()
  })

  it.each(['', '/settings'])('focuses feedback for missing required properties reported on parent %s', async (path) => {
    vi.mocked(masterDataApi.validate).mockResolvedValue({ isValid: false, issues: [
      { severity: 'error', code: 'JSON_SCHEMA', path, message: 'Required properties are missing' },
    ] })
    await openFile()
    fireEvent.change(screen.getByRole('textbox', { name: '/name' }), { target: { value: '未保存' } })
    fireEvent.click(screen.getByRole('button', { name: '保存 (Ctrl+S)' }))
    await waitFor(() => expect(screen.getByRole('button', { name: /検証結果/ })).toHaveFocus())
    expect(document.activeElement).toHaveTextContent('検証結果')
    expect(screen.getByRole('textbox', { name: '/name' })).toHaveValue('未保存')
    expect(masterDataApi.save).not.toHaveBeenCalled()
  })

  it('suppresses browser save in a dialog and keeps unsaved edits after Escape', async () => {
    await openFile()
    fireEvent.change(screen.getByRole('textbox', { name: '/name' }), { target: { value: '未保存' } })
    fireEvent.click(screen.getByRole('button', { name: '差分' }))
    const dialog = await screen.findByRole('dialog')
    act(() => expect(saveKey().defaultPrevented).toBe(true))
    expect(masterDataApi.save).not.toHaveBeenCalled()
    fireEvent.keyDown(dialog, { key: 'Escape' })
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: '/name' })).toHaveValue('未保存')
  })

  it('unlocks the save action after a failed request and allows retry', async () => {
    vi.mocked(masterDataApi.save).mockRejectedValueOnce(new Error('通信失敗'))
    await openFile()
    fireEvent.change(screen.getByRole('textbox', { name: '/name' }), { target: { value: '変更済み' } })
    fireEvent.click(screen.getByRole('button', { name: '保存 (Ctrl+S)' }))
    await screen.findByText('通信失敗')
    expect(screen.getByRole('textbox', { name: '/name' })).toHaveValue('変更済み')
    fireEvent.click(screen.getByRole('button', { name: '保存 (Ctrl+S)' }))
    await screen.findByText('v1.sample.yml を保存しました。')
    expect(masterDataApi.save).toHaveBeenCalledTimes(2)
  })

  it('protects and saves comment-only YAML edits after returning to the form', async () => {
    const commented = `${original.raw}# 編集したコメント\n`
    vi.mocked(masterDataApi.render).mockResolvedValueOnce({ raw: original.raw, commentsPreserved: true, warnings: [] })
      .mockResolvedValue({ raw: commented, commentsPreserved: true, warnings: [] })
    vi.spyOn(masterDataApi, 'parse').mockResolvedValue({ content: original.content, issues: [] })
    vi.mocked(masterDataApi.save).mockResolvedValue({ ...original, raw: commented, revision: 'after' })
    await openFile()
    fireEvent.click(screen.getByRole('button', { name: '原稿 YAML' }))
    fireEvent.change(await screen.findByRole('textbox', { name: 'マスター原稿' }), { target: { value: commented } })
    fireEvent.click(screen.getByRole('button', { name: '日本語フォーム' }))
    await screen.findByRole('textbox', { name: '/name' })
    await waitFor(() => expect(screen.getByRole('button', { name: '保存 (Ctrl+S)' })).toBeEnabled())
    expect(screen.getByRole('tab', { name: '検証クラス · 未保存' })).toBeVisible()
    fireEvent.click(screen.getByRole('button', { name: 'v1.sample.yml のタブを閉じる' }))
    await respondToConfirmation(false)
    expect(screen.getByRole('textbox', { name: '/name' })).toBeVisible()
    act(() => saveKey())
    await screen.findByText('v1.sample.yml を保存しました。')
    expect(masterDataApi.render).toHaveBeenLastCalledWith(original.path, original.content, commented)
    expect(masterDataApi.save).toHaveBeenCalledWith(original.path, commented, 'before')
    expect(screen.getByRole('button', { name: '保存 (Ctrl+S)' })).toBeDisabled()
  })

  it('closes the active master tab with Ctrl+W and confirms before discarding unsaved edits', async () => {
    await openFile()
    fireEvent.change(screen.getByRole('textbox', { name: '/name' }), { target: { value: '未保存の名前' } })
    const closeEvent = new KeyboardEvent('keydown', { key: 'w', ctrlKey: true, bubbles: true, cancelable: true })
    act(() => { window.dispatchEvent(closeEvent) })
    expect(closeEvent.defaultPrevented).toBe(true)
    await respondToConfirmation(false)
    expect(screen.getByRole('tab', { name: '未保存の名前 · 未保存' })).toBeVisible()

    const closeAgain = new KeyboardEvent('keydown', { key: 'w', ctrlKey: true, bubbles: true, cancelable: true })
    act(() => { window.dispatchEvent(closeAgain) })
    expect(closeAgain.defaultPrevented).toBe(true)
    await respondToConfirmation(true)
    await waitFor(() => expect(screen.queryByRole('tab', { name: '未保存の名前 · 未保存' })).not.toBeInTheDocument())
  })

  it('shows skill summary, opens item picker on slot click, opens reference on arrow button, and portals class filter dialog', async () => {
    const skillDoc: MasterDocument = {
      path: '30.features.skill/v1.hunter_arrow_rain.yml',
      format: 'yaml',
      revision: 's1',
      raw: 'id: hunter_arrow_rain\n',
      content: {
        schemaVersion: 1,
        id: 'hunter_arrow_rain',
        type: 'SKILL',
        implementationId: 'hunter_arrow_rain',
        name: '&aアローレイン',
        description: '&8【概要】 &7矢の雨を降らせる。',
        lore: ['&b【攻撃】 &f間接攻撃力{skill.effectiveDamageRatios[0]:percent}%、半径{skill.radius}m。'],
        cooldownTicks: 240,
        resourceType: 'ENERGY',
        resourceCost: 16,
        manaCost: 8,
        castTimeTicks: 30,
        requiredLevel: 1,
        maxLevel: 3,
        levels: [
          { level: 2, statusModifiers: [{ status: 'SKILL_DAMAGE_INCREASE', value: 5 }], paramDeltas: { radius: 0.5 } },
          { level: 3, statusModifiers: [{ status: 'SKILL_DAMAGE_INCREASE', value: 5 }], paramDeltas: { radius: 0.5 } },
        ],
        sigilSlotsByLevel: [{ level: 1, slots: 1 }, { level: 3, slots: 2 }],
        allowedSigilIds: ['70a00001'],
        learnRequiredItems: [{ itemId: '10a00019', amount: 2 }],
        levelUpRequiredItems: [],
        params: { radius: 3, damageRatios: [0.8, 0.4] },
        tags: ['active'],
      },
      issues: [],
    }
    const itemDoc: MasterDocument = {
      path: '10.features.item/10.material/v1.10a00019.core.yml',
      format: 'yaml',
      revision: 'i1',
      raw: 'id: 10a00019\nname: 魔石\n',
      content: { id: '10a00019', name: '魔石' },
      issues: [],
    }
    vi.spyOn(masterDataApi, 'catalog').mockResolvedValue({
      root: '/skill-fixture',
      backups: '/backups',
      referencePrefixes: { item: 'item', class: 'class', skill: 'skill' },
      categories: [
        { id: '30.features.skill', label: 'スキル', directory: '30.features.skill', fileCount: 2, fields: [], documents: [], jsonSchemas: [], templates: [] },
      ],
    })
    vi.spyOn(masterDataApi, 'files').mockResolvedValue([
      { path: skillDoc.path, category: '30.features.skill', format: 'yaml', name: '&aアローレイン', id: 'hunter_arrow_rain', revision: 's1', size: 120, modifiedUtc: '' },
      { path: '30.features.skill/v1.mage_fireball.yml', category: '30.features.skill', format: 'yaml', name: '&cファイアボール', id: 'mage_fireball', revision: 's2', size: 90, modifiedUtc: '' },
      { path: itemDoc.path, category: '10.features.item/10.material', format: 'yaml', name: '魔石', id: '10a00019', icon: 'EMERALD', revision: 'i1', size: 60, modifiedUtc: '' },
      { path: '10.features.item/10.material/v1.10a00020.gem.yml', category: '10.features.item/10.material', format: 'yaml', name: '星晶石', id: '10a00020', icon: 'DIAMOND', revision: 'i2', size: 60, modifiedUtc: '' },
      { path: '10.features.item/70.sigil/v1.70a00001.power.yml', category: '10.features.item/70.sigil', format: 'yaml', name: '威力のシジル', id: '70a00001', icon: 'NETHER_STAR', revision: 'g1', size: 60, modifiedUtc: '' },
      { path: '20.features.class/v1.12.hunter.yml', category: '20.features.class', format: 'yaml', name: '&aハンター', id: 'hunter', revision: 'c1', size: 60, modifiedUtc: '' },
      { path: '20.features.class/v1.13.mage.yml', category: '20.features.class', format: 'yaml', name: '&9メイジ', id: 'mage', revision: 'c2', size: 60, modifiedUtc: '' },
    ])
    vi.spyOn(masterDataApi, 'filterIndex').mockResolvedValue({
      sources: [],
      skillTags: [],
      tags: [],
      entries: [
        { path: skillDoc.path, facets: { learnableClasses: ['hunter'], passiveConfigured: ['false'] }, numbers: {} },
        { path: '30.features.skill/v1.mage_fireball.yml', facets: { learnableClasses: ['mage'], passiveConfigured: ['false'] }, numbers: {} },
      ],
    })
    vi.spyOn(masterDataApi, 'candidates').mockResolvedValue([
      { path: itemDoc.path, pointer: '/id', value: '10a00019', label: '魔石', kind: 'item' },
      { path: '10.features.item/10.material/v1.10a00020.gem.yml', pointer: '/id', value: '10a00020', label: '星晶石', kind: 'item' },
      { path: '10.features.item/70.sigil/v1.70a00001.power.yml', pointer: '/id', value: '70a00001', label: '威力のシジル', kind: 'item' },
      { path: '20.features.class/v1.12.hunter.yml', pointer: '/id', value: 'hunter', label: '&aハンター', kind: 'class' },
      { path: '20.features.class/v1.13.mage.yml', pointer: '/id', value: 'mage', label: '&9メイジ', kind: 'class' },
    ])
    vi.spyOn(masterDataApi, 'file').mockImplementation(async path => path === itemDoc.path ? itemDoc : skillDoc)

    render(<MasterDataEditor />)
    // 1. Filter skills by learnable class via portaled filter dialog
    fireEvent.click(await screen.findByRole('button', { name: /詳細フィルター/ }))
    const filterDialog = await screen.findByRole('dialog', { name: '詳細フィルター' })
    expect(filterDialog.parentElement?.parentElement).toBe(document.body)
    fireEvent.change(screen.getByLabelText('習得できる職業'), { target: { value: 'hunter' } })
    fireEvent.click(screen.getByRole('button', { name: '条件を適用' }))
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '詳細フィルター' })).not.toBeInTheDocument())
    expect(screen.getByRole('button', { name: /アローレイン/ })).toBeVisible()
    expect(screen.queryByRole('button', { name: /ファイアボール/ })).not.toBeInTheDocument()

    // 2. Open skill and inspect summary dashboard + sigil/item slots
    fireEvent.click(screen.getByRole('button', { name: /アローレイン/ }))
    await screen.findByRole('heading', { name: '性能サマリー' })
    expect(screen.getByText(/80% → Lv3 実効 88%/)).toBeVisible()
    expect(screen.getByText('威力のシジル')).toBeVisible()

    // 3. Clicking the item slot opens the picker dialog (does not navigate away)
    fireEvent.click(screen.getByRole('button', { name: '魔石 のアイテムを変更' }))
    expect(await screen.findByRole('dialog', { name: 'アイテムを変更' })).toBeVisible()
    fireEvent.click(screen.getByRole('button', { name: /星晶石/ }))
    await waitFor(() => expect(screen.queryByRole('dialog', { name: 'アイテムを変更' })).not.toBeInTheDocument())
    expect(screen.getByRole('button', { name: '星晶石 のアイテムを変更' })).toBeVisible()

    // 4. Clicking the arrow button navigates to the referenced definition
    fireEvent.click(screen.getByRole('button', { name: '星晶石 の定義を開く' }))
    await waitFor(() => expect(masterDataApi.file).toHaveBeenCalledWith('10.features.item/10.material/v1.10a00020.gem.yml', expect.anything()))
  })
})
