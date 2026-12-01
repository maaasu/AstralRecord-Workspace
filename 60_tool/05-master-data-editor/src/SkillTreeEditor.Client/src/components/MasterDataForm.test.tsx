import { fireEvent, render, screen, within } from '@testing-library/react'
import { useCallback, useState } from 'react'
import { describe, expect, it, vi } from 'vitest'
import { fieldForPath, masterDefault, MasterDataForm, normalizeMasterType } from './MasterDataForm'
import type { JsonValue } from '../types/editor'
import type { MasterField, MasterReference } from '../types/masterData'
import { MasterVisualReferencesContext } from '../state/masterVisualReferences'
import petSchema from '../../../../../../40_filebase/55.features.pet/schemas/pet-master.v1.schema.json'
import nodeSchema from '../../../../../../40_filebase/35.features.skilltree/schemas/node.v1.schema.json'
import presetSchema from '../../../../../../40_filebase/90.shared.progression_preset/schemas/progression-preset.v1.schema.json'

const fields: MasterField[] = [
  { path: '/name', key: 'name', label: '表示名', type: 'string', required: true, description: 'ゲーム内の名前' },
  { path: '/equipment/level', key: 'level', label: '装備レベル', type: 'integer', required: false, description: '' },
  { path: '/skills/*/params/damage', key: 'damage', label: 'ダメージ', type: 'number', required: false, description: '' },
]

function Editable({ initial, metadata = fields }: { initial: JsonValue; metadata?: MasterField[] }) {
  const [value, setValue] = useState(initial)
  return <><MasterDataForm value={value} onChange={setValue} fields={metadata} /><output data-testid="value">{JSON.stringify(value)}</output></>
}
function openAdd(path: string) {
  const input = screen.getByRole('textbox', { name: path + ' 新しいキー', hidden: true })
  fireEvent.click(input.closest('details')!.querySelector('summary')!)
}

describe('master form', () => {
  it('shows the required status label and edits a primary status and its threshold', () => {
    render(<Editable initial={{ requiredStatuses: [{ status: 'STRENGTH', value: 8 }] }} metadata={[
      { path: '/requiredStatuses', key: 'requiredStatuses', label: '必要能力値', type: 'List<Object>', required: false, description: '' },
      { path: '/requiredStatuses/*/status', key: 'requiredStatuses[].status', label: '基本能力値', type: 'String', required: true, description: '', enum: ['STRENGTH', 'VITALITY'] },
      { path: '/requiredStatuses/*/value', key: 'requiredStatuses[].value', label: '必要な下限値', type: 'Number', required: true, description: '' },
    ]} />)
    expect(screen.getByText('必要能力値', { exact: true })).toBeInTheDocument()
    const status = screen.getByRole('combobox', { name: '/requiredStatuses/0/status' })
    expect(screen.getByRole('option', { name: '筋力（STRENGTH）' })).toBeInTheDocument()
    expect(screen.queryByRole('option', { name: /攻撃力/ })).toBeNull()
    fireEvent.change(status, { target: { value: JSON.stringify('VITALITY') } })
    fireEvent.change(screen.getByRole('textbox', { name: '/requiredStatuses/0/value' }), { target: { value: '7.5' } })
    expect(screen.getByTestId('value')).toHaveTextContent('"requiredStatuses":[{"status":"VITALITY","value":7.5}]')
  })
  it('adds a spawner ground block list and edits its Bukkit material entries', () => {
    render(<Editable initial={{ id: 'spawner' }} metadata={[
      { path: '/spawnGroundMaterials', key: 'spawnGroundMaterials', label: 'スポーンできる地面ブロック',
        type: 'List<String>', required: false, description: '' },
    ]} />)
    openAdd('/')
    fireEvent.change(screen.getByLabelText('/ 定義済みの項目を追加'), { target: { value: 'spawnGroundMaterials' } })
    fireEvent.click(screen.getByRole('button', { name: '＋ 要素を追加' }))
    const grass = screen.getByRole('combobox', { name: '/spawnGroundMaterials/0' })
    expect(document.getElementById(grass.getAttribute('list')!)?.querySelector('option[value="GRASS_BLOCK"]')).not.toBeNull()
    fireEvent.change(grass, { target: { value: 'GRASS_BLOCK' } })
    fireEvent.click(screen.getByRole('button', { name: '＋ 要素を追加' }))
    fireEvent.change(screen.getByRole('combobox', { name: '/spawnGroundMaterials/1' }), { target: { value: 'MOSS_BLOCK' } })
    expect(screen.getByTestId('value')).toHaveTextContent('"spawnGroundMaterials":["GRASS_BLOCK","MOSS_BLOCK"]')
  })

  it('keeps the same editor and focus when adding or removing the first title color code', () => {
    render(<Editable initial={{ title: '案内' }} metadata={[]} />)
    const input = screen.getByRole('textbox', { name: '/title' })
    input.focus()
    fireEvent.change(input, { target: { value: '&a案内' } })
    expect(screen.getByRole('textbox', { name: '/title' })).toBe(input)
    expect(input).toHaveFocus()
    expect(input).toBeVisible()
    fireEvent.change(input, { target: { value: '案内' } })
    expect(screen.getByRole('textbox', { name: '/title' })).toBe(input)
    expect(input).toHaveFocus()
  })

  it('keeps focus in the text field when replacing a color code', () => {
    render(<MasterVisualReferencesContext.Provider value={{ documentPath: 'item.yml', files: new Map(), openFile: vi.fn() }}>
      <Editable initial={{ color: '#112233' }} metadata={[]} />
    </MasterVisualReferencesContext.Provider>)
    const input = screen.getByRole('textbox', { name: '/color' })
    input.focus()
    fireEvent.change(input, { target: { value: '#a' } })
    expect(input).toHaveFocus()
    fireEvent.change(input, { target: { value: '#aabbcc' } })
    expect(input).toHaveValue('#aabbcc')
    expect(input.parentElement?.querySelector('.master-color-swatch')).toHaveStyle({ backgroundColor: '#aabbcc' })
    expect(document.querySelector('input[type=color]')).toBeNull()
  })

  it('keeps a wrapped reference editable when its prefix is temporarily removed', () => {
    render(<MasterVisualReferencesContext.Provider value={{
      documentPath: '51.features.quest/quest.yml', files: new Map(), openFile: vi.fn(), referencePrefixes: { mob: 'mob' },
    }}>
      <Editable initial={{ targetId: { ref: 'mob:wolf' } }} metadata={[]} />
    </MasterVisualReferencesContext.Provider>)
    const input = screen.getByLabelText('/targetId/ref')
    fireEvent.click(input.closest('details')!.querySelector('summary')!)
    input.focus()
    fireEvent.change(input, { target: { value: '' } })
    expect(input).toHaveFocus()
    fireEvent.change(input, { target: { value: 'mob:boar' } })
    expect(screen.getByTestId('value')).toHaveTextContent('{"targetId":{"ref":"mob:boar"}}')
  })

  it('offers Japanese status ID candidates without reference metadata and preserves unknown IDs and sibling values', () => {
    render(<Editable initial={{ statusID: 'MAX_HEALTH', AlienRPC: { untouched: true } }} metadata={[]} />)
    const input = screen.getByRole('combobox', { name: '/statusID' })
    expect(document.querySelector('option[value="MAX_HEALTH"]')).toHaveTextContent('最大HP（MAX_HEALTH）')
    expect(screen.getByLabelText('/statusID 選択中の名前')).toHaveTextContent('最大HP（MAX_HEALTH）')
    fireEvent.change(input, { target: { value: 'UNKNOWN_STATUS' } })
    expect(JSON.parse(screen.getByTestId('value').textContent!)).toEqual({ statusID: 'UNKNOWN_STATUS', AlienRPC: { untouched: true } })
    expect(input).toHaveValue('UNKNOWN_STATUS')
  })

  it('labels status map keys and enum choices in Japanese while saving the original keys and IDs', () => {
    const onChange = vi.fn()
    render(<MasterDataForm value={{ MAX_HEALTH: 5, pointType: 'CP' }} fields={[]}
      schema={{ properties: { pointType: { enum: ['CP', 'PP'] } } }} onChange={onChange} />)
    expect(screen.getByText('最大HP（MAX_HEALTH）', { selector: 'strong' })).toBeInTheDocument()
    expect(screen.getByRole('option', { name: 'クラスポイント（CP）' })).toHaveValue('"CP"')
    fireEvent.change(screen.getByRole('combobox', { name: '/pointType' }), { target: { value: '"PP"' } })
    expect(onChange).toHaveBeenLastCalledWith({ MAX_HEALTH: 5, pointType: 'PP' })
  })

  it('shows short descriptions inline and gives long help and actions an identifiable target', () => {
    const { container } = render(<MasterDataForm value={{ name: '名前', description: '本文' }} fields={fields}
      schema={{ properties: { description: { title: '説明本文', description: '長い説明'.repeat(40) } } }} onChange={vi.fn()} />)
    expect(screen.getByText('ゲーム内の名前').closest('details')).toBeNull()
    expect(screen.getByText('説明本文の詳しい説明')).toBeInTheDocument()
    expect(screen.getByRole('group', { name: '表示名（name）の操作' })).toBeInTheDocument()
    expect(container.querySelectorAll('.master-field-actions')).toHaveLength(0)
    expect(screen.queryByText('項目の説明')).not.toBeInTheDocument()
  })

  it('renders committed pet experience coefficients and growth correction as editable numbers', () => {
    const onChange = vi.fn()
    const experience = { combatGain: { base: 50, perLevel: 25 }, gatheringGain: { base: 20, perLevel: 10 }, growthRateMin: .25 }
    render(<MasterDataForm value={experience} path="/experience" schema={petSchema.properties.experience}
      fields={[]} onChange={onChange} />)
    expect(screen.getByText('討伐経験値の基本値')).toBeInTheDocument()
    expect(screen.getByText('採集レベルごとの経験値係数')).toBeInTheDocument()
    expect(screen.getByText('個体の成長補正の下限')).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: '/experience/combatGain/base' })).toHaveValue('50')
    expect(screen.getByRole('textbox', { name: '/experience/gatheringGain/perLevel' })).toHaveValue('10')
    expect(screen.queryByRole('combobox', { name: '/experience/combatGain 定義の種類' })).not.toBeInTheDocument()
    fireEvent.change(screen.getByRole('textbox', { name: '/experience/growthRateMin' }), { target: { value: '.4' } })
    expect(onChange).toHaveBeenLastCalledWith({ ...experience, growthRateMin: .4 })
    expect(masterDefault(petSchema.properties.experience.properties.combatGain)).toEqual({ base: 50, perLevel: 25 })
  })
  it('shows names and multiline lore in color beside always-visible source editing', () => {
    render(<Editable initial={{ name: '&6&l利用券', lore: ['§a説明\n&r通常'] }} />)
    expect(screen.getByText('利用券')).toHaveStyle({ color: '#ffaa00', fontWeight: '700' })
    expect(screen.getByText('説明')).toHaveStyle({ color: '#55ff55' })
    expect(screen.getByText('説明')).toBeVisible()
    expect(screen.getByLabelText('/lore', { selector: 'textarea' })).toBeVisible()
    expect(screen.getByRole('textbox', { name: '/name' })).toHaveValue('&6&l利用券')
    expect(screen.getByRole('textbox', { name: '/lore' })).toHaveValue('§a説明\n&r通常')
    expect(JSON.parse(screen.getByTestId('value').textContent!).lore).toEqual(['§a説明\n&r通常'])
    fireEvent.change(screen.getByRole('textbox', { name: '/name' }), { target: { value: '&#12abef新名' } })
    expect(screen.getByText('新名')).toHaveStyle({ color: '#12abef' })
    expect(JSON.parse(screen.getByTestId('value').textContent!).name).toBe('&#12abef新名')
  })

  it('edits lore as one textarea and stores each line as a separate array element', () => {
    render(<Editable initial={{ lore: ['&7最初の行', '&a次の行'], description: '&6短い概要' }} />)
    expect(screen.getByText('最初の行')).toHaveStyle({ color: '#aaaaaa' })
    expect(screen.getByText('次の行')).toHaveStyle({ color: '#55ff55' })
    const lore = screen.getByRole('textbox', { name: '/lore' })
    expect(lore).toHaveValue('&7最初の行\n&a次の行')
    expect(screen.getByText('1 行が YAML の配列 1 要素になります。', { exact: false })).toBeVisible()
    fireEvent.change(lore, { target: { value: '&c変更\n\n&b最後' } })
    expect(JSON.parse(screen.getByTestId('value').textContent!)).toEqual({ lore: ['&c変更', '', '&b最後'], description: '&6短い概要' })
    fireEvent.change(lore, { target: { value: '' } })
    expect(JSON.parse(screen.getByTestId('value').textContent!).lore).toEqual([])
    expect(screen.getByText('短い概要')).toHaveStyle({ color: '#ffaa00' })
    expect(screen.getByRole('textbox', { name: '/description' })).toHaveValue('&6短い概要')
    expect(screen.getByRole('textbox', { name: '/description' }).closest('.master-field-wide')).toBeInTheDocument()
    fireEvent.change(screen.getByRole('textbox', { name: '/description' }), { target: { value: '&6短い概要\n追記' } })
    expect(JSON.parse(screen.getByTestId('value').textContent!).description).toBe('&6短い概要\n追記')
  })

  it('keeps lore and nested values editable without opening a section', () => {
    render(<MasterDataForm value={{ lore: ['&f表示行'], detail: { key: 'value' } }} fields={[]} onNavigate={vi.fn()} onChange={vi.fn()} />)
    expect(screen.getByText('表示行')).toBeVisible()
    expect(screen.getByRole('textbox', { name: '/lore' })).toHaveValue('&f表示行')
    expect(screen.getByRole('textbox', { name: '/detail/key' })).toHaveValue('value')
  })

  it('previews hex colors as they change', () => {
    render(<Editable initial={{ lore: ['&f表示行'], appearance: { color: '#243B5A' } }} metadata={[]} />)
    expect(screen.getByText('表示行')).toBeVisible()
    const color = screen.getByRole('textbox', { name: '/appearance/color' })
    const swatch = color.parentElement?.querySelector('.master-color-swatch')
    expect(swatch).toHaveStyle({ backgroundColor: '#243B5A' })
    fireEvent.change(color, { target: { value: '#E85B67' } })
    expect(swatch).toHaveStyle({ backgroundColor: '#E85B67' })
    expect(JSON.parse(screen.getByTestId('value').textContent!).appearance.color).toBe('#E85B67')
  })

  it('shows colored reference candidates and selects their original ID', () => {
    const onChange = vi.fn()
    render(<MasterDataForm value="犬の卵" path="/eggItemId" fields={[{ path: '/eggItemId', key: 'eggItemId', label: '卵', type: 'string', required: false, description: '', reference: 'item' }]}
      references={[{ path: 'egg.yml', pointer: '/id', value: '81a00001', kind: 'item', label: '&6犬の&a卵' }]} onChange={onChange} />)
    expect(document.querySelector('option[value="81a00001"]')).toHaveTextContent('犬の卵')
    expect(document.querySelectorAll('.master-candidate')).toHaveLength(0)
    fireEvent.click(screen.getByText('卵の候補を選択'))
    expect(screen.getByText('犬の')).toHaveStyle({ color: '#ffaa00' })
    expect(screen.getByText('卵', { selector: '.minecraft-text span' })).toHaveStyle({ color: '#55ff55' })
    fireEvent.click(screen.getByRole('button', { name: '犬の卵81a00001' }))
    expect(onChange).toHaveBeenCalledWith('81a00001')
  })

  it('searches colored candidates independently of the draft and only changes it on selection', () => {
    const onChange = vi.fn()
    const references: MasterReference[] = [
      { path: 'mobs/boar.yml', pointer: '/id', value: 'boar', kind: 'mob', label: '&6イノシシ' },
      { path: 'mobs/wolf.yml', pointer: '/id', value: 'wolf', kind: 'mob', label: 'オオカミ' },
    ]
    render(<MasterDataForm value="mob:unknown" path="/spawnMobs/0/mobId" fields={[]} references={references} onChange={onChange} />)
    expect(screen.getByRole('combobox', { name: '/spawnMobs/0/mobId' })).toHaveValue('mob:unknown')
    expect(document.querySelector('option[value="mob:boar"]')).not.toBeInTheDocument()
    fireEvent.click(screen.getByText('mobIdの候補を選択'))
    expect(screen.getByText('選択中:', { exact: false })).toHaveTextContent('mob:unknown')
    expect(document.querySelectorAll('.master-candidate')).toHaveLength(2)
    const search = screen.getByRole('searchbox', { name: '/spawnMobs/0/mobId 候補を検索' })
    fireEvent.change(search, { target: { value: 'オオ' } })
    expect(screen.getByRole('status')).toHaveTextContent('1 件 / 全 2 件')
    expect(screen.getByRole('button', { name: 'オオカミmob:wolf' })).toBeInTheDocument()
    fireEvent.change(search, { target: { value: 'BOAR' } })
    expect(screen.getByRole('button', { name: 'イノシシmob:boar' })).toBeInTheDocument()
    fireEvent.change(search, { target: { value: 'missing' } })
    expect(screen.getByText('一致する候補がありません。')).toBeInTheDocument()
    expect(onChange).not.toHaveBeenCalled()
    fireEvent.change(search, { target: { value: 'wolf' } })
    fireEvent.click(screen.getByRole('button', { name: 'オオカミmob:wolf' }))
    expect(onChange).toHaveBeenCalledExactlyOnceWith('mob:wolf')
    fireEvent.click(screen.getByText('mobIdの候補を選択'))
    expect(document.querySelectorAll('.master-candidate')).toHaveLength(0)
  })

  it('renders at most one page of candidates and clamps the page when references change', () => {
    const onChange = vi.fn()
    const references: MasterReference[] = Array.from({ length: 123 }, (_, index) => ({
      path: `mobs/${index}.yml`, pointer: '/id', value: `mob${String(index).padStart(3, '0')}`, kind: 'mob', label: `モブ ${index}`,
    }))
    const form = (items: MasterReference[]) => <MasterDataForm value="mob:mob122" path="/spawnMobs/0/mobId" fields={[]} references={items} onChange={onChange} />
    const { rerender } = render(form(references))
    expect(document.querySelectorAll('.master-candidate')).toHaveLength(0)
    fireEvent.click(screen.getByText('mobIdの候補を選択'))
    expect(document.querySelectorAll('.master-candidate')).toHaveLength(50)
    expect(screen.getByRole('status')).toHaveTextContent('123 件 / 全 123 件 · 1 / 3 ページ')
    fireEvent.click(screen.getByRole('button', { name: '次へ' }))
    fireEvent.click(screen.getByRole('button', { name: '次へ' }))
    expect(document.querySelectorAll('.master-candidate')).toHaveLength(23)
    expect(screen.getByRole('button', { name: 'モブ 122mob:mob122' })).toHaveAttribute('aria-current', 'true')
    rerender(form(references.slice(0, 60)))
    expect(screen.getByRole('status')).toHaveTextContent('60 件 / 全 60 件 · 2 / 2 ページ')
    expect(document.querySelectorAll('.master-candidate')).toHaveLength(10)
    expect(onChange).not.toHaveBeenCalled()
  })

  it('uses spawner mob fallback only at the documented path and honors explicit metadata', () => {
    const references: MasterReference[] = [
      { path: 'mobs/a.yml', pointer: '/id', value: 'eriva_boar', kind: 'mob', label: 'イノシシ' },
      { path: 'mobs/b.yml', pointer: '/id', value: 'mob:eriva_wolf', kind: 'mob', label: 'オオカミ' },
      { path: 'items/a.yml', pointer: '/id', value: 'item1', kind: 'item', label: '道具' },
    ]
    const { rerender } = render(<MasterDataForm value="" path="/spawnMobs/0/mobId" fields={[]} references={references} onChange={vi.fn()} />)
    expect(document.querySelector('option[value="mob:eriva_boar"]')).toBeInTheDocument()
    expect(document.querySelector('option[value="mob:eriva_wolf"]')).toBeInTheDocument()
    expect(document.querySelector('option[value="mob:mob:eriva_wolf"]')).toBeNull()
    rerender(<MasterDataForm value="" path="/other/0/mobId" fields={[]} references={references} onChange={vi.fn()} />)
    expect(document.querySelector('.master-colored-candidates')).toBeNull()
    rerender(<MasterDataForm value="" path="/spawnMobs/0/mobId" fields={[{ path: '/spawnMobs/*/mobId', key: 'mobId', label: '参照', type: 'string', required: false, description: '', reference: 'item' }]} references={references} onChange={vi.fn()} />)
    expect(document.querySelector('option[value="item1"]')).toBeInTheDocument()
    expect(document.querySelector('option[value="mob:eriva_boar"]')).toBeNull()
  })

  it('selects enchant master candidates with their required prefix in inputs and candidate buttons', () => {
    const onChange = vi.fn()
    render(<MasterDataForm value="" path="/orb/effect/enchantMasterId"
      fields={[{ path: '/orb/effect/enchantMasterId', key: 'enchantMasterId', label: 'エンチャント候補マスタ', type: 'String', required: false, description: '', reference: 'enchant' }]}
      references={[
        { path: '12.features.enchant/v1.enchant002.yml', pointer: '/id', value: 'enchant002', kind: 'enchant', label: '中級候補' },
        { path: '12.features.enchant/v1.enchant003.yml', pointer: '/id', value: 'enchant:enchant003', kind: 'enchant', label: '上級候補' },
      ]} onChange={onChange} />)
    expect(document.querySelector('option[value="enchant:enchant002"]')).toHaveTextContent('中級候補')
    expect(document.querySelector('option[value="enchant:enchant003"]')).toHaveTextContent('上級候補')
    expect(document.querySelector('option[value="enchant:enchant:enchant003"]')).toBeNull()
    fireEvent.change(screen.getByRole('combobox', { name: '/orb/effect/enchantMasterId' }), { target: { value: 'enchant:enchant003' } })
    expect(onChange).toHaveBeenLastCalledWith('enchant:enchant003')
    fireEvent.click(screen.getByText('エンチャント候補マスタの候補を選択'))
    fireEvent.click(screen.getByRole('button', { name: '中級候補enchant:enchant002' }))
    expect(onChange).toHaveBeenLastCalledWith('enchant:enchant002')
  })

  it('shows fishing reference candidates with their prefixes and displays the chance total', () => {
    const onChange = vi.fn()
    const references = [
      { path: '44.features.fishing.fish/v1.river_cod.yml', pointer: '/id', value: 'river_cod', kind: 'fishing_fish', label: '川のタラ' },
      { path: '10.features.item/10.material/v1.cod.yml', pointer: '/id', value: '10a00001', kind: 'item', label: 'タラ' },
      { path: '10.features.item/20.equipment/v1.rod.yml', pointer: '/id', value: '20a00001', kind: 'item', label: '釣り竿' },
    ]
    render(<><MasterDataForm value={{ ref: 'fishing_fish:river_cod' }} path="/levelRanges/0/fish/0/fishId" fields={[]} references={references} onChange={onChange} />
      <MasterDataForm value={{ ref: 'item:10a00001' }} path="/caughtItemId" fields={[]} references={references} onChange={onChange} />
      <MasterDataForm value={[{ fishId: { ref: 'fishing_fish:river_cod' }, chancePercent: 70 }, { fishId: { ref: 'fishing_fish:river_cod' }, chancePercent: 20 }]} path="/levelRanges/0/fish" fields={[]} onChange={onChange} /></>)
    expect(document.querySelector('option[value="fishing_fish:river_cod"]')).toHaveTextContent('川のタラ')
    expect(document.querySelector('option[value="item:10a00001"]')).toHaveTextContent('タラ')
    expect(document.querySelector('option[value="item:20a00001"]')).not.toBeInTheDocument()
    expect(screen.getByRole('status')).toHaveTextContent('90% / 100%')
  })

  it('previews a material icon without changing unknown fields during free text edits', () => {
    render(<Editable initial={{ icon: 'iron_ingot', params: { AlienRPC: 'keep' } }} metadata={[]} />)
    expect(screen.getByRole('img', { name: '素材アイコン: iron_ingot' })).toBeInTheDocument()
    fireEvent.change(screen.getByRole('combobox', { name: '/icon' }), { target: { value: 'BOOK' } })
    expect(JSON.parse(screen.getByTestId('value').textContent!)).toEqual({ icon: 'BOOK', params: { AlienRPC: 'keep' } })
  })

  it('renders both layers of an orb icon and retries the texture after a load error', () => {
    const iconTexture = 'eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZTY3OTliZmFhM2EyYzYzYWQ4NWRkMzc4ZTY2ZDU3ZDlhOTdhM2Y4NmQwZDlmNjgzYzQ5ODYzMmY0ZjVjIn19fQ=='
    const skinUrl = '/api/minecraft-npc-skins/e6799bfaa3a2c63ad85dd378e66d57d9a97a3f86d0d9f683c498632f4f5c'
    render(<MasterVisualReferencesContext.Provider value={{ documentPath: '10.features.item/40.orb/v1.40a00001.aegis_orb.yml', files: new Map(), openFile: vi.fn(), iconTexture }}>
      <Editable initial={{ icon: 'PLAYER_HEAD', iconTexture }} metadata={[]} />
    </MasterVisualReferencesContext.Provider>)

    const preview = screen.getByRole('img', { name: '素材アイコン: PLAYER_HEAD' })
    const layers = [...preview.querySelectorAll('.minecraft-head-face img')]
    expect(layers.map(layer => layer.getAttribute('src'))).toEqual([skinUrl, skinUrl])
    Object.defineProperties(layers[0], { naturalWidth: { value: 64 }, naturalHeight: { value: 64 } })
    fireEvent.load(layers[0])
    expect(layers[0]).toBeInTheDocument()

    fireEvent.error(layers[0])
    expect(preview.querySelector('img')).toHaveAttribute('src', '/api/minecraft-icons/PLAYER_HEAD?revision=0')
    fireEvent.click(screen.getByRole('button', { name: '画像を再読込' }))
    expect([...preview.querySelectorAll('.minecraft-head-face img')].map(layer => layer.getAttribute('src')))
      .toEqual([`${skinUrl}?revision=1`, `${skinUrl}?revision=1`])

    fireEvent.change(screen.getByRole('combobox', { name: '/icon' }), { target: { value: 'EMERALD' } })
    expect(preview.querySelector('img')).toHaveAttribute('src', '/api/minecraft-icons/EMERALD?revision=1')
    expect(preview.querySelector('.minecraft-head-face')).toBeNull()
  })

  it('offers the material picker for a mob level override while leaving texture fields as text', async () => {
    render(<MasterVisualReferencesContext.Provider value={{ documentPath: '40.features.mob/wolf.yml', files: new Map(), openFile: vi.fn() }}>
      <Editable initial={{ levels: [{ icon: 'WOLF_SPAWN_EGG' }], iconTexture: 'texture-id' }} metadata={[]} />
    </MasterVisualReferencesContext.Provider>)
    expect(screen.getByRole('textbox', { name: '/iconTexture' })).toHaveValue('texture-id')
    expect(screen.getByRole('img', { name: '素材アイコン: WOLF_SPAWN_EGG' }).querySelector('img')).toHaveAttribute('src', '/api/minecraft-icons/WOLF_SPAWN_EGG?revision=0')
    fireEvent.click(screen.getByRole('button', { name: '画像一覧から選択' }))
    fireEvent.change(await screen.findByRole('searchbox', { name: 'Materialを検索' }), { target: { value: 'fox spawn egg' } })
    fireEvent.click(screen.getByRole('button', { name: 'FOX_SPAWN_EGG' }))
    expect(screen.getByTestId('value')).toHaveTextContent('{"levels":[{"icon":"FOX_SPAWN_EGG"}],"iconTexture":"texture-id"}')
  })

  it('previews inherited, overridden and explicitly cleared mob level heads inline', () => {
    render(<MasterVisualReferencesContext.Provider value={{ documentPath: '40.features.mob/wolf.yml', files: new Map(), openFile: vi.fn(), iconModel: 'mob_head_wolf' }}>
      <Editable initial={{ levels: [{ icon: 'WOLF_SPAWN_EGG' }, { icon: 'FOX_SPAWN_EGG', iconModel: 'mob_head_fox' }, { icon: 'ZOMBIE_HEAD', iconModel: null }] }} metadata={[]} />
    </MasterVisualReferencesContext.Provider>)
    expect(screen.getByRole('img', { name: '素材アイコン: WOLF_SPAWN_EGG' }).querySelector('img')).toHaveAttribute('src', '/api/minecraft-mob-heads/mob_head_wolf?revision=0')
    expect(screen.getByRole('img', { name: '素材アイコン: FOX_SPAWN_EGG' }).querySelector('img')).toHaveAttribute('src', '/api/minecraft-mob-heads/mob_head_fox?revision=0')
    expect(screen.getByRole('img', { name: '素材アイコン: ZOMBIE_HEAD' }).querySelector('img')).toHaveAttribute('src', '/api/minecraft-icons/ZOMBIE_HEAD?revision=0')
  })

  it('offers only blocks in the display block picker', async () => {
    render(<Editable initial={{ displayBlock: 'STONE' }} metadata={[]} />)
    fireEvent.click(screen.getByRole('button', { name: '画像一覧から選択' }))
    const search = await screen.findByRole('searchbox', { name: 'Materialを検索' })
    fireEvent.change(search, { target: { value: 'iron sword' } })
    expect(screen.getByText(/該当するMaterialがありません/)).toBeInTheDocument()
    fireEvent.change(search, { target: { value: 'iron block' } })
    fireEvent.click(screen.getByRole('button', { name: 'IRON_BLOCK' }))
    expect(screen.getByTestId('value')).toHaveTextContent('{"displayBlock":"IRON_BLOCK"}')
  })

  it('uses pet schema Japanese labels and item reference prefixes without dropping unknown draft fields', () => {
    const onChange = vi.fn()
    const schema = { type: 'object', properties: { eggItemId: { type: 'string', title: '卵のアイテム参照', pattern: '^item:[0-9]{2}[a-z][0-9]{5}$' }, AlienKey: { type: 'object' } } }
    render(<MasterDataForm value={{ eggItemId: 'item:81a00001', AlienKey: { CustomFlag: 4 } }} schema={schema}
      fields={[{ path: '/eggItemId', key: 'eggItemId', label: '卵', type: 'string', required: true, description: '', reference: 'item' }]}
      references={[{ path: '81.pet_egg/wolf.yml', pointer: '/id', value: '81a00001', kind: 'item', label: '犬の卵' }]} onChange={onChange} />)
    expect(screen.getByText('卵のアイテム参照')).toBeInTheDocument()
    expect(document.querySelector('option[value="item:81a00001"]')).toHaveTextContent('犬の卵')
    expect(screen.getByRole('textbox', { name: '/AlienKey/CustomFlag' })).toHaveValue('4')
    fireEvent.change(screen.getByRole('combobox', { name: '/eggItemId' }), { target: { value: 'item:81a00002' } })
    expect(onChange).toHaveBeenLastCalledWith({ eggItemId: 'item:81a00002', AlienKey: { CustomFlag: 4 } })
  })

  it('resolves wildcard definitions without mixing unrelated nested keys', () => {
    expect(fieldForPath(fields, '/skills/2/params/damage')?.label).toBe('ダメージ')
    expect(fieldForPath(fields, '/other/name')).toBeUndefined()
  })

  it('creates only required schema properties and resolves local references', () => {
    const schema = { type: 'object', required: ['entry'], properties: { entry: { $ref: '#/$defs/entry' }, optional: { type: 'string' } }, $defs: { entry: { type: 'integer', default: 3 } } }
    expect(masterDefault(schema)).toEqual({ entry: 3 })
  })

  it('recognizes documented types and adds pointer leaf keys instead of source dotted keys', () => {
    expect(normalizeMasterType('Integer')).toBe('integer')
    expect(normalizeMasterType('List<Object>')).toBe('array')
    expect(normalizeMasterType('Map<String, Double>')).toBe('object')
    expect(normalizeMasterType('String|Integer')).toBeUndefined()
    render(<Editable initial={{ equipment: {} }} metadata={[{ path: '/equipment/level', key: 'equipment[].level', label: 'レベル', type: 'Integer', required: false, description: '' }]} />)
    openAdd('/equipment')
    fireEvent.change(screen.getByRole('combobox', { name: '/equipment 定義済みの項目を追加' }), { target: { value: 'level' } })
    expect(JSON.parse(screen.getByTestId('value').textContent!)).toEqual({ equipment: { level: 0 } })
  })

  it('adds orb options with documented defaults and Japanese labels', () => {
    const orbFields: MasterField[] = [
      { path: '/iconGlint', key: 'iconGlint', label: 'アイコンのエンチャントエフェクト', type: 'Boolean', required: false, default: 'false', description: 'アイコンだけを光らせる' },
      { path: '/orb/effect/chargeSaleValue', key: 'chargeSaleValue', label: '売却額分のGoldを消費', type: 'Boolean', required: false, default: 'false', description: '売却額分のGoldを消費する' },
      { path: '/orb/effect/rankBasis', key: 'rankBasis', label: '状態変化のランク判定基準', type: 'String', required: false, default: 'TARGET', description: 'CURRENT / TARGET', enum: ['CURRENT', 'TARGET'] },
    ]
    render(<Editable initial={{ orb: { effect: { type: 'TRANSCENDENCE' } } }} metadata={orbFields} />)
    fireEvent.change(screen.getByRole('combobox', { name: '/ 定義済みの項目を追加' }), { target: { value: 'iconGlint' } })
    fireEvent.change(screen.getByRole('combobox', { name: '/orb/effect 定義済みの項目を追加' }), { target: { value: 'chargeSaleValue' } })
    fireEvent.change(screen.getByRole('combobox', { name: '/orb/effect 定義済みの項目を追加' }), { target: { value: 'rankBasis' } })
    expect(JSON.parse(screen.getByTestId('value').textContent!)).toEqual({ iconGlint: false, orb: { effect: { type: 'TRANSCENDENCE', chargeSaleValue: false, rankBasis: 'TARGET' } } })
    expect(screen.getByText('状態変化のランク判定基準')).toBeInTheDocument()
    expect(screen.getByRole('combobox', { name: '/orb/effect/rankBasis' })).toHaveValue('"TARGET"')
    fireEvent.click(screen.getByRole('checkbox', { name: '/iconGlint' }))
    fireEvent.click(screen.getByRole('checkbox', { name: '/orb/effect/chargeSaleValue' }))
    expect(JSON.parse(screen.getByTestId('value').textContent!)).toEqual({ iconGlint: true, orb: { effect: { type: 'TRANSCENDENCE', chargeSaleValue: true, rankBasis: 'TARGET' } } })
  })

  it('keeps unknown RPC parameters while editing a Japanese field', () => {
    render(<Editable initial={{ name: '旧名', skills: [{ params: { AlienRPCParameter: 'kept', damage: 5 } }] }} />)
    fireEvent.change(screen.getByRole('textbox', { name: '/name' }), { target: { value: '新名' } })
    expect(JSON.parse(screen.getByTestId('value').textContent!)).toEqual({ name: '新名', skills: [{ params: { AlienRPCParameter: 'kept', damage: 5 } }] })
    expect(screen.getByText('表示名')).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: '/skills/0/params/AlienRPCParameter' })).toHaveValue('kept')
  })

  it('can add absent documented optional fields and arbitrary typed keys', () => {
    render(<Editable initial={{ equipment: {} }} />)
    openAdd('/equipment')
    fireEvent.change(screen.getByRole('combobox', { name: '/equipment 定義済みの項目を追加' }), { target: { value: 'level' } })
    expect(JSON.parse(screen.getByTestId('value').textContent!)).toEqual({ equipment: { level: 0 } })
    fireEvent.change(screen.getByRole('textbox', { name: '/equipment 新しいキー' }), { target: { value: 'custom' } })
    fireEvent.change(screen.getByRole('combobox', { name: '/equipment 追加する型' }), { target: { value: 'object' } })
    const customKey = screen.getByRole('textbox', { name: '/equipment 新しいキー' })
    fireEvent.click(customKey.parentElement!.querySelector('button')!)
    expect(JSON.parse(screen.getByTestId('value').textContent!)).toEqual({ equipment: { level: 0, custom: {} } })
  })

  it('reorders arrays without dropping custom parameters', () => {
    render(<Editable initial={{ skills: [{ params: { key: 'first' } }, { params: { key: 'second' } }] }} metadata={[]} />)
    fireEvent.click(screen.getByRole('button', { name: '/skills/1 上へ' }))
    expect(JSON.parse(screen.getByTestId('value').textContent!).skills).toEqual([{ params: { key: 'second' } }, { params: { key: 'first' } }])
  })

  it('reports invalid numbers without truncating fractions into integers', () => {
    const onInvalid = vi.fn(); const onChange = vi.fn()
    render(<MasterDataForm value={2} fields={fields} path="/equipment/level" onChange={onChange} onInvalid={onInvalid} />)
    fireEvent.change(screen.getByRole('textbox', { name: '/equipment/level' }), { target: { value: '1.5' } })
    expect(onChange).not.toHaveBeenCalled()
    expect(onInvalid).toHaveBeenLastCalledWith('/equipment/level', '有限の整数を入力してください。', '1.5')
  })

  it('selects referenced status effects and preserves values when selecting their existing branch', () => {
    const initial = { type: 'status', status: 'MAX_HEALTH', modifierType: 'FLAT', value: 25 }
    const onChange = vi.fn()
    render(<MasterDataForm value={initial} schema={nodeSchema.properties.effects.items} rootSchema={nodeSchema} path="/effects/0" fields={[]} onChange={onChange} />)
    const choice = screen.getByRole('combobox', { name: '/effects/0 定義の種類' })
    expect(choice).toHaveValue('1')
    expect(screen.getByRole('option', { name: 'ステータス効果' })).toHaveValue('1')
    expect(screen.getByRole('textbox', { name: '/effects/0/value' })).toHaveValue('25')
    fireEvent.change(choice, { target: { value: '1' } })
    expect(onChange).toHaveBeenLastCalledWith(initial)
    fireEvent.change(choice, { target: { value: '0' } })
    expect(onChange).toHaveBeenLastCalledWith({ type: 'skill', skillId: '' })
    expect(masterDefault(nodeSchema.properties.effects.items, 'object', nodeSchema)).toEqual({ type: 'skill', skillId: '' })
  })

  it('retains invalid number text and blocks array mutations until it is corrected', () => {
    function RestorableArray() {
      const [value, setValue] = useState<JsonValue>([0, 90])
      const [invalidValues, setInvalidValues] = useState<Record<string, string>>({})
      const onInvalid = useCallback((path: string, message: string | null, text?: string) => setInvalidValues(current => {
        if (message && current[path] === text || !message && !Object.hasOwn(current, path)) return current
        const next = { ...current }
        if (message) next[path] = text ?? ''
        else delete next[path]
        return next
      }), [])
      return <><MasterDataForm value={value} path="/experience/wave" fields={[]} schema={petSchema.properties.experience.properties.wave} onChange={setValue}
        onInvalid={onInvalid} invalidValues={invalidValues} navigationDisabled={Object.keys(invalidValues).length > 0} onNavigate={vi.fn()} /><output data-testid="array">{JSON.stringify(value)}</output></>
    }
    render(<RestorableArray />)
    const first = screen.getByRole('textbox', { name: '/experience/wave/0' })
    fireEvent.change(first, { target: { value: '-' } })
    expect(first).toHaveValue('-')
    expect(first).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByRole('button', { name: '/experience/wave/1 上へ' })).toBeDisabled()
    expect(screen.getByRole('button', { name: '/experience/wave/0 を削除' })).toBeDisabled()
    expect(screen.getAllByRole('button', { name: '複製' }).every(button => button.hasAttribute('disabled'))).toBe(true)
    fireEvent.click(screen.getByRole('button', { name: '/experience/wave/1 上へ' }))
    expect(first).toHaveValue('-')
    expect(screen.getByTestId('array')).toHaveTextContent('[0,90]')
    fireEvent.change(first, { target: { value: '15' } })
    expect(first).toHaveValue('15')
    expect(first).toHaveAttribute('aria-invalid', 'false')
    fireEvent.click(screen.getByRole('button', { name: '/experience/wave/1 上へ' }))
    expect(screen.getByTestId('array')).toHaveTextContent('[90,15]')
  })

  it('restores unfinished number text without overwriting the last valid value or clearing it on unmount', () => {
    const onInvalid = vi.fn(); const onChange = vi.fn()
    const { unmount } = render(<MasterDataForm value={2} fields={fields} path="/equipment/level" invalidValues={{ '/equipment/level': '-' }} onChange={onChange} onInvalid={onInvalid} />)
    expect(screen.getByRole('textbox', { name: '/equipment/level' })).toHaveValue('-')
    expect(onInvalid).toHaveBeenLastCalledWith('/equipment/level', '有限の整数を入力してください。', '-')
    expect(onChange).not.toHaveBeenCalled()
    onInvalid.mockClear()
    unmount()
    expect(onInvalid).not.toHaveBeenCalled()
  })

  it('offers named references without restricting free text', () => {
    render(<MasterDataForm value="" path="/skillId" fields={[{ path: '/skillId', key: 'skillId', label: 'スキルID', type: 'string', required: true, description: '', reference: 'skill' }]} references={[{ path: 'skills/test.yml', pointer: '/id', value: 'slash', kind: 'skill', label: '斬撃' }]} onChange={vi.fn()} />)
    expect(screen.getByRole('combobox', { name: '/skillId' })).toHaveAttribute('list')
    expect(document.querySelector('option[value="slash"]')).toHaveTextContent('斬撃')
  })

  it.each(['learnedSkills', 'skills', 'passives'])('lists only sigils for nested %s and writes the canonical item reference', (key) => {
    const path = `/levels/0/${key}/0/sigils/0/item`
    const onChange = vi.fn()
    render(<MasterDataForm value="" path={path} schema={{ type: 'string', pattern: '^item:[a-z0-9]+$' }}
      fields={[{ path: `/levels/*/${key}/*/sigils/*/item`, key: 'item', label: 'シジル', type: 'string', required: true, description: '', reference: 'item' }]}
      references={[
        { path: '10.features.item/70.sigil/v1.70a00001.sigil.yml', pointer: '/id', value: '70a00001', kind: 'item', label: '短縮シジル' },
        { path: '10.features.item/20.equipment/v1.20a00001.weapon.yml', pointer: '/id', value: '20a00001', kind: 'item', label: '簡素な武器' },
      ]} onChange={onChange} />)
    expect(document.querySelector('option[value="item:70a00001"]')).toHaveTextContent('短縮シジル')
    expect(document.querySelector('option[value="item:20a00001"]')).not.toBeInTheDocument()
    fireEvent.click(screen.getByText('シジルの候補を選択'))
    fireEvent.click(screen.getByRole('button', { name: /短縮シジル/ }))
    expect(onChange).toHaveBeenLastCalledWith('item:70a00001')
  })

  it('initializes explicit slots with a reference and keeps skill configuration in the learned entry', () => {
    const path = '/levels/0/skills'
    const schema = presetSchema.properties.levels.items.properties.skills
    const onChange = vi.fn()
    const binding = { slot: 2, skill: '' }
    const referenceFiles = new Map(['slash', 'burst'].map(id => {
      const path = `30.features.skill/v1.${id}.yml`
      return [path, { path, id, name: id, category: '30.features.skill', format: 'yaml', size: 0, modifiedUtc: '', revision: 'rev' }]
    }))
    const form = (value: JsonValue) => <MasterVisualReferencesContext.Provider value={{
      documentPath: '90.shared.progression_preset/v1.fighter.yml', files: referenceFiles, openFile: vi.fn(),
      rootContent: { levels: [{ learnedSkills: [{ skill: 'skill:slash', skillLevel: 3 }], skills: value }] },
    }}><MasterDataForm value={value} path={path} schema={schema} rootSchema={presetSchema} onChange={onChange}
      fields={[{ path: '/levels/*/skills/*/skill', key: 'skill', label: 'スキル', type: 'string', required: true, description: '', reference: 'skill' }]}
      references={[
        { path: '30.features.skill/v1.slash.yml', pointer: '/id', value: 'slash', kind: 'skill', label: '斬撃' },
        { path: '30.features.skill/v1.burst.yml', pointer: '/id', value: 'burst', kind: 'skill', label: '爆発' },
      ]} />
    </MasterVisualReferencesContext.Provider>
    const { rerender } = render(form([]))
    fireEvent.click(screen.getByRole('button', { name: '＋ 要素を追加' }))
    expect(onChange).toHaveBeenLastCalledWith([{ slot: 0, skill: '' }])
    rerender(form([binding]))
    fireEvent.click(screen.getByText('候補を選ぶ'))
    expect(screen.getByRole('button', { name: /斬撃/ })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /爆発/ })).not.toBeInTheDocument()
    openAdd(path + '/0')
    expect(screen.queryByRole('combobox', { name: `${path}/0 定義済みの項目を追加` })).not.toBeInTheDocument()
  })

  it('inherits only the reference kind for scalar entries of a documented list', () => {
    render(<MasterDataForm value={['']} path="/tags" fields={[{ path: '/tags', key: 'tags', label: 'タグ', type: 'List<String>', required: false, description: '', reference: 'tag' }]} references={[{ path: 'tags.yml', pointer: '/tags/0/id', value: 'weapon', kind: 'tag', label: '武器' }]} onChange={vi.fn()} />)
    expect(screen.getByRole('combobox', { name: '/tags/0' })).toHaveAttribute('list')
    expect(document.querySelector('option[value="weapon"]')).toHaveTextContent('武器')
  })

  it('shows an existing mismatched scalar without silently coercing its value', () => {
    render(<MasterDataForm value="bad" path="/equipment/level" fields={fields} onChange={vi.fn()} />)
    expect(screen.getByRole('textbox', { name: '/equipment/level' })).toHaveValue('bad')
  })

  it('adds a schema-defined random object with Japanese labels and numeric inputs', () => {
    const schema = { type: 'object', properties: {
      value: { type: 'number', title: '基準値' },
      random: { type: 'object', title: 'ランダム補正', required: ['offsetMin', 'offsetMax', 'step'], properties: {
        offsetMin: { type: 'number', title: '最小差分' }, offsetMax: { type: 'number', title: '最大差分' },
        step: { type: 'number', title: '刻み幅' }, zeroChance: { type: 'number', title: 'ゼロ確率' },
      } },
    } }
    function RandomStatForm() {
      const [value, setValue] = useState<JsonValue>({ value: 5, customNote: 'keep' })
      return <><MasterDataForm value={value} schema={schema} path="/equipment/stats/0" fields={[]} onChange={setValue} />
        <output data-testid="random-value">{JSON.stringify(value)}</output></>
    }
    render(<RandomStatForm />)
    fireEvent.change(screen.getByRole('combobox', { name: '/equipment/stats/0 定義済みの項目を追加', hidden: true }),
      { target: { value: 'random' } })
    expect(screen.getAllByText('ランダム補正').length).toBeGreaterThan(0)
    expect(screen.getByText('最小差分')).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: '/equipment/stats/0/random/step' })).toHaveValue('0')
    expect(screen.getByTestId('random-value')).toHaveTextContent('"customNote":"keep"')
  })

  it('adds and edits hotbar and bag entries from the progression preset schema', () => {
    function PresetCheckpointForm() {
      const [value, setValue] = useState<JsonValue>({ level: 1, classLevel: 1, nodes: [], equipment: [], skills: [] })
      return <><MasterDataForm value={value} schema={presetSchema.properties.levels.items} path="/levels/0" fields={[]} onChange={setValue} />
        <output data-testid="checkpoint-value">{JSON.stringify(value)}</output></>
    }
    render(<PresetCheckpointForm />)
    const addField = (path: string, key: string) => fireEvent.change(screen.getByRole('combobox', {
      name: `${path} 定義済みの項目を追加`, hidden: true,
    }), { target: { value: key } })

    for (const [key, title] of [['hotbar', 'ホットバー'], ['inventory', '所持品（バッグ）']]) {
      addField('/levels/0', key)
      const list = screen.getByText(title, { selector: 'strong' }).closest<HTMLElement>('.master-field')!
      fireEvent.click(within(list).getByRole('button', { name: '＋ 要素を追加' }))
    }

    const change = (path: string, value: string) => fireEvent.change(screen.getByRole('textbox', { name: path, hidden: true }), { target: { value } })
    change('/levels/0/hotbar/0/slot', '9')
    change('/levels/0/hotbar/0/item', 'item:guide')
    change('/levels/0/inventory/0/item', 'item:herb')
    addField('/levels/0/inventory/0', 'amount')
    change('/levels/0/inventory/0/amount', '5')

    expect(JSON.parse(screen.getByTestId('checkpoint-value').textContent!)).toMatchObject({
      hotbar: [{ slot: 9, item: 'item:guide' }],
      inventory: [{ item: 'item:herb', amount: 5 }],
    })
  })
})
