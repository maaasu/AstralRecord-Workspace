import { useState, type ReactNode } from 'react'
import { accountPermittedSkillIds, accountSigilSlots, convertAccountLearnedSkills, setAccountCompletedGuide, setAccountLearnedSkill, setAccountNode, setAccountNodes, setAccountSigil, setAccountSkill, type AccountSkillList, type AccountSkillTarget } from '../data/progressionAccount'
import type { JsonValue } from '../types/editor'
import type { DesignCheckpoint, DesignField, DesignLearnedSkill, DesignPreset, ProgressionDesignCatalog } from '../types/progressionDesign'
import { stripMinecraftFormatting } from '../utils/minecraft'
import { singleSkillIconId } from '../data/nodeEffectPresentation'
import { MinecraftIcon } from './MinecraftIcon'
import { MinecraftText } from './MinecraftText'
import { MasterEntityPicker, type MasterEntityPickerChoice } from './MasterEntityPicker'
import { ProgressionSkillTreePicker } from './ProgressionSkillTreePicker'

type PickTarget = { kind: 'skill'; list: AccountSkillList; slot: number }
  | { kind: 'sigil'; target: AccountSkillTarget; sigilSlot: number }
  | { kind: 'learned' } | { kind: 'guide' }

interface Props {
  catalog: ProgressionDesignCatalog
  preset: DesignPreset
  checkpoint: DesignCheckpoint
  disabled: boolean
  initiallyExpanded?: boolean
  renderNumber: (entry: DesignField, title: string, max?: number) => ReactNode
  edit: (path: string, transform: (content: JsonValue) => JsonValue) => Promise<boolean>
  onExploreItem: (id: string) => void
}

const skillLabel = (list: AccountSkillList) => list === 'skills' ? 'アクションリング' : 'パッシブ'

export function AccountProgressionPanel({ catalog, preset, checkpoint, disabled, initiallyExpanded = false, renderNumber, edit, onExploreItem }: Props) {
  const [picker, setPicker] = useState<PickTarget | null>(null)
  const [expanded, setExpanded] = useState(initiallyExpanded)
  const [treeOpen, setTreeOpen] = useState(false)
  const skillsById = new Map((catalog.skills ?? []).map(skill => [skill.id, skill]))
  const nodesById = new Map((catalog.nodes ?? []).map(node => [node.id, node]))
  const itemsById = new Map(catalog.items.map(item => [item.id, item]))
  const guides = catalog.guides ?? []
  const guidesById = new Map(guides.map(guide => [guide.id, guide]))
  const completedGuideIds = checkpoint.completedGuideIds ?? []
  const availableGuides = guides.filter(guide => !completedGuideIds.includes(guide.id))
  const nodes = checkpoint.nodes ?? []
  const classMax = catalog.classes.find(entry => entry.id === preset.classId)?.maxLevel
  const permittedSkills = accountPermittedSkillIds(catalog, preset, checkpoint)
  const learnedSkills = checkpoint.learnedSkills
  const learnedById = new Map((learnedSkills ?? []).map(entry => [entry.skillId, entry]))
  const skillsInSlots = new Set([...(checkpoint.skills ?? []), ...(checkpoint.passives ?? [])].map(entry => entry.skillId))
  const getSkill = (target: AccountSkillTarget) => target.list === 'learnedSkills'
    ? learnedById.get(target.skillId) : (checkpoint[target.list] ?? []).find(entry => entry.slot === target.slot)

  const choices: MasterEntityPickerChoice[] = picker?.kind === 'skill' || picker?.kind === 'learned' ? (catalog.skills ?? []).filter(skill =>
    picker.kind === 'learned' ? !learnedById.has(skill.id)
      : skill.passive === (picker.list === 'passives') && (!learnedSkills || (learnedById.has(skill.id) && (!skill.passive || skill.bindRequired))))
    .map(skill => ({
      ...skill, skillId: skill.id, category: skill.passive ? 'パッシブ' : 'アクティブ',
      description: `必要プレイヤーLv.${skill.requiredLevel} · 最大スキルLv.${skill.maxLevel}`,
      disabledReason: skill.requiredLevel > checkpoint.level ? `この段階のLv.${checkpoint.level}では習得できません`
        : picker.kind === 'skill' && permittedSkills && !permittedSkills.has(skill.id) ? 'この職業・習得ノード・スキルブックでは使用できません。対応するノードか本を先に設定してください'
        : picker.kind === 'skill' && (checkpoint[picker.list] ?? []).some(entry => entry.slot !== picker.slot && entry.skillId === skill.id) ? '別の枠に設定済みです' : undefined,
    })) : picker?.kind === 'sigil' ? (() => {
    const assignment = getSkill(picker.target)
    const skill = assignment && skillsById.get(assignment.skillId)
    const sigilMatchesSkill = (item: typeof catalog.items[number]) => {
      if (!skill || item.category !== 'sigil') return false
      const scope = item.sigilTargetScope?.trim().toUpperCase()
      if (!scope) return skill.allowedSigilIds.some(id => id.toLowerCase() === item.id.toLowerCase())
      if (scope === 'ALL') return true
      if (scope === 'TAG') {
        const required = item.sigilRequiredTags ?? []
        const tags = new Set((skill.tags ?? []).map(tag => tag.toLowerCase()))
        return required.length > 0 && required.every(tag => tags.has(tag.toLowerCase()))
      }
      if (scope === 'SKILL') {
        return (item.sigilTargetSkillIds ?? []).some(id => id.toLowerCase() === skill.id.toLowerCase())
      }
      return false
    }
    return catalog.items.filter(sigilMatchesSkill).map(item => ({
      ...item, category: 'シジル', disabledReason: assignment?.sigils.some(entry => {
        if (entry.slot === picker.sigilSlot) return false
        const other = itemsById.get(entry.itemId)
        return entry.itemId === item.id || !!(item.sigilEquipGroupId && item.sigilEquipGroupId === other?.sigilEquipGroupId)
      }) ? '別の枠に同じシジルまたは装着グループが設定済みです' : undefined,
    }))
  })() : picker?.kind === 'guide' ? availableGuides : []
  const pickerValue = picker?.kind === 'skill' ? (checkpoint[picker.list] ?? []).find(entry => entry.slot === picker.slot)?.skillId
    : picker?.kind === 'sigil' ? getSkill(picker.target)?.sigils.find(entry => entry.slot === picker.sigilSlot)?.itemId : undefined
  const pickerTitle = picker?.kind === 'skill' ? `${skillLabel(picker.list)} ${picker.slot}番枠のスキル`
    : picker?.kind === 'guide' ? '達成済みガイドを選択'
    : picker?.kind === 'learned' ? '習得済みスキルを追加' : `シジル ${picker?.sigilSlot}番枠を選択`
  const select = async (id: string) => {
    if (!picker || disabled) return
    const target = picker
    const success = await edit(preset.path, content => {
      switch (target.kind) {
        case 'skill': return setAccountSkill(content, checkpoint, target.list, target.slot, id)
        case 'learned': return setAccountLearnedSkill(content, checkpoint, id, true)
        case 'sigil': return setAccountSigil(content, checkpoint, target.target, target.sigilSlot, id)
        case 'guide': return setAccountCompletedGuide(content, checkpoint, id, true)
      }
    })
    if (success) setPicker(null)
  }
  const remove = (transform: (content: JsonValue) => JsonValue) => { void edit(preset.path, transform) }

  const skillConfiguration = (entry: DesignLearnedSkill, target: AccountSkillTarget, label: string) => {
    const skill = skillsById.get(entry.skillId)
    const bindFree = skill?.passive === true && !skill.bindRequired
    const unlocked = bindFree ? 0 : Math.max(0, ...(skill?.sigilSlotsByLevel ?? []).filter(row => row.level <= entry.skillLevel).map(row => row.slots))
    const visibleSigils = accountSigilSlots(unlocked, entry.sigils.map(sigil => sigil.slot))
    return <>
      {renderNumber({ path: preset.path, pointer: `${entry.pointer}/skillLevel`, value: entry.skillLevel }, `スキルLv.（${label}）`, bindFree ? 1 : skill?.maxLevel)}
      {bindFree && <p className="design-caption">バインド不要のパッシブはスキルLv.1固定で、シジルは装着できません。</p>}
      {visibleSigils.limited && <p className="design-caption">解放枠は先頭24枠まで表示します。設定済みの枠はすべて表示しています。</p>}
      {visibleSigils.slots.length > 0 && <div className="design-account-sigils" role="group" aria-label={`${label}のシジル`}>
        {visibleSigils.slots.map(sigilSlot => {
          const assigned = entry.sigils.find(sigil => sigil.slot === sigilSlot)
          const item = assigned && itemsById.get(assigned.itemId)
          return <div className="design-account-sigil" key={sigilSlot}>
            <span>シジル {sigilSlot}</span>
            <span className="design-account-identity">{item && <MinecraftIcon icon={item.icon} customModelData={item.customModelData} iconTexture={item.iconTexture} />}{item ? <MinecraftText value={item.name} /> : assigned?.itemId ?? '未設定'}</span>
            <button className="text-button" disabled={disabled || sigilSlot < 1 || sigilSlot > unlocked} onClick={() => setPicker({ kind: 'sigil', target, sigilSlot })}>{assigned ? '変更' : '設定'}</button>
            {assigned && <button className="text-button" disabled={disabled} onClick={() => onExploreItem(assigned.itemId)}>入手経路</button>}
            {assigned && <button className="text-button" disabled={disabled} onClick={() => remove(content => setAccountSigil(content, checkpoint, target, sigilSlot, null))}>外す</button>}
          </div>
        })}
      </div>}
    </>
  }

  const switchToLearnedSkills = () => {
    const bindFreeSkillIds = (catalog.skills ?? []).filter(skill => skill.passive && !skill.bindRequired
      && (permittedSkills?.has(skill.id) || skillsInSlots.has(skill.id)) && skill.requiredLevel <= checkpoint.level)
      .map(skill => skill.id)
    remove(content => convertAccountLearnedSkills(content, checkpoint, bindFreeSkillIds))
  }

  const skillGroup = (list: AccountSkillList) => {
    const assignments = [...(checkpoint[list] ?? [])].sort((a, b) => a.slot - b.slot)
    const max = list === 'skills' ? 8 : 12
    const vacantSlots = Array.from({ length: max }, (_, index) => index + 1).filter(slot => !assignments.some(entry => entry.slot === slot))
    return <section className="design-account-group" aria-label={skillLabel(list)}>
      <div className="design-account-heading"><h3>{skillLabel(list)}</h3><span>{assignments.length} / {max}枠</span></div>
      <div className="design-account-skills">{assignments.map(entry => {
        const skill = skillsById.get(entry.skillId)
        const validSlot = Number.isInteger(entry.slot) && entry.slot >= 1 && entry.slot <= max
        const configured = learnedSkills ? learnedById.get(entry.skillId) : entry
        return <article className="design-account-skill" key={entry.slot} aria-label={`${skillLabel(list)} ${entry.slot}番枠`}>
          <div className="design-account-skill-main"><span className="design-account-slot">{entry.slot}</span><MinecraftIcon icon={skill?.icon ?? null} skillId={entry.skillId} customModelData={skill?.customModelData} iconTexture={skill?.iconTexture} /><div><strong>{skill ? <MinecraftText value={skill.name} /> : entry.skillId}</strong>{configured && <small>スキルLv.{configured.skillLevel}{skill && ` / ${skill.maxLevel}`}</small>}</div></div>
          <div className="design-account-actions"><button className="button compact" disabled={disabled || !validSlot} onClick={() => setPicker({ kind: 'skill', list, slot: entry.slot })}>変更</button><button className="text-button" disabled={disabled} onClick={() => remove(content => setAccountSkill(content, checkpoint, list, entry.slot, null))}>外す</button></div>
          {!validSlot && <p role="alert" className="design-caption">この枠番号は無効です。外してから有効な枠に設定してください。</p>}
          {!learnedSkills && skillConfiguration(entry, { list, slot: entry.slot }, `${skillLabel(list)} ${entry.slot}番枠`)}
          {!configured && <p role="alert" className="design-caption">同じレベル段階の習得済みスキルに追加してください。</p>}
          {learnedSkills && skill?.passive && !skill.bindRequired && <p role="alert" className="design-caption">バインド不要のパッシブは、習得済みスキルに設定するだけで有効になります。この枠から外してください。</p>}
          {permittedSkills && !permittedSkills.has(entry.skillId) && <p role="alert" className="design-caption">このスキルは現在の職業・習得ノード・スキルブックでは使用できません。対応するノード・本かスキルを設定してください。</p>}
        </article>
      })}</div>
      {vacantSlots.length > 0 && <div className="design-account-add-slots">{vacantSlots.map(slot => <button className="button compact" key={slot} disabled={disabled} onClick={() => setPicker({ kind: 'skill', list, slot })}>＋ {skillLabel(list)} {slot}番枠</button>)}</div>}
    </section>
  }

  return <details className="design-account" open={expanded} onToggle={event => setExpanded(event.currentTarget.open)}>
    <summary><svg className="design-account-chevron" viewBox="0 0 16 16" fill="none" aria-hidden="true"><path d="M6 3.5 10.5 8 6 12.5" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" /></svg>アカウント進行設定 <span>Lv.{checkpoint.level}の構成 · 職業Lv.{checkpoint.classLevel} · ノード{nodes.length}件</span></summary>
    <div className="design-account-content">
      <p className="design-caption">このレベル段階で適用するアカウントの構成です。装備と同じ下書き・保存履歴で編集します。</p>
      <div className="design-account-level">{renderNumber({ path: preset.path, pointer: `${checkpoint.pointer}/classLevel`, value: checkpoint.classLevel }, '職業レベル', classMax)}</div>
      <section className="design-account-group" aria-label="達成済みガイド">
        <div className="design-account-heading"><h3>達成済みガイド</h3></div>
        {completedGuideIds.length > 0 && <div className="design-account-guides">{[...new Set(completedGuideIds)].map(id => {
          const name = guidesById.get(id)?.name ?? id
          return <div className="design-account-guide" key={id}>
            <span><MinecraftText value={name} /></span>
            <button className="text-button" aria-label={`${name}を外す`} disabled={disabled}
              onClick={() => remove(content => setAccountCompletedGuide(content, checkpoint, id, false))}>外す</button>
          </div>
        })}</div>}
        <button className="button compact" disabled={disabled || availableGuides.length === 0} onClick={() => setPicker({ kind: 'guide' })}>＋ ガイドを追加</button>
      </section>
      <section className="design-account-group" aria-label="習得ノード"><div className="design-account-heading"><h3>習得ノード</h3><span>{nodes.length}件</span></div>
        <div className="design-account-nodes">{nodes.map(id => { const node = nodesById.get(id); return <div className="design-account-node" key={id}><MinecraftIcon icon={node?.icon ?? null} skillId={singleSkillIconId(node?.skillIds)} customModelData={node?.customModelData} iconTexture={node?.iconTexture} /><span>{node ? <MinecraftText value={node.name} /> : `ノード ${id}`}</span><button className="text-button" aria-label={`${node?.name ?? `ノード ${id}`}を外す`} disabled={disabled} onClick={() => remove(content => setAccountNode(content, checkpoint, id, false))}>外す</button></div> })}</div>
        <button className="button compact" disabled={disabled} onClick={() => setTreeOpen(true)}>スキルツリーで選択</button>
        <p className="design-caption">ノードの接続・ポイント予算はゲーム適用時にも確認してください。</p>
      </section>
      <section className="design-account-group" aria-label="習得済みスキル">
        <div className="design-account-heading"><h3>習得済みスキル</h3>{learnedSkills && <span>{learnedSkills.length}件</span>}</div>
        {learnedSkills ? <>
          <p className="design-caption">スキルレベルとシジルを設定します。スロットにはこの進行段階と職業で使うスキルを選びます。</p>
          <div className="design-account-skills">{learnedSkills.map(entry => {
            const skill = skillsById.get(entry.skillId)
            const name = skill?.name ?? entry.skillId
            const assigned = skillsInSlots.has(entry.skillId)
            return <article className="design-account-skill" key={entry.pointer}>
              <div className="design-account-skill-main"><MinecraftIcon icon={skill?.icon ?? null} skillId={entry.skillId} customModelData={skill?.customModelData} iconTexture={skill?.iconTexture} /><strong><MinecraftText value={name} /></strong></div>
              <button className="text-button" disabled={disabled || assigned} onClick={() => remove(content => setAccountLearnedSkill(content, checkpoint, entry.skillId, false))}>習得から外す</button>
              {assigned && <p className="design-caption">先に設定中の枠から外してください。</p>}
              {skillConfiguration(entry, { list: 'learnedSkills', skillId: entry.skillId }, stripMinecraftFormatting(name))}
            </article>
          })}</div>
          <button className="button compact" disabled={disabled} onClick={() => setPicker({ kind: 'learned' })}>＋ スキルを追加</button>
        </> : <>
          <p className="design-caption">以前の形式ではスロット設定から習得済みスキルを読み取ります。切り替えると、習得済みスキルとスロットを個別に設定できます。</p>
          <button className="button compact" disabled={disabled} onClick={switchToLearnedSkills}>習得済みスキルを個別に設定</button>
        </>}
      </section>
      <div className="design-account-skill-groups">{skillGroup('skills')}{skillGroup('passives')}</div>
      {!learnedSkills && <p className="design-caption">スキルを変更すると、その枠のスキルレベルは1になり、装着シジルは解除されます。</p>}
    </div>
    {picker && <MasterEntityPicker title={pickerTitle} choices={choices} value={pickerValue} loading={disabled} onSelect={id => { void select(id) }} onClose={() => { if (!disabled) setPicker(null) }} />}
    {treeOpen && <ProgressionSkillTreePicker key={`${preset.path}:${preset.classId}:${checkpoint.pointer}:${checkpoint.level}:${checkpoint.classLevel}`} context={{ classId: preset.classId, playerLevel: checkpoint.level, classLevel: checkpoint.classLevel }} values={nodes} disabled={disabled}
      onClose={() => setTreeOpen(false)} onApply={selected => { void edit(preset.path, content => setAccountNodes(content, checkpoint, selected)).then(success => { if (success) setTreeOpen(false) }) }} />}
  </details>
}
