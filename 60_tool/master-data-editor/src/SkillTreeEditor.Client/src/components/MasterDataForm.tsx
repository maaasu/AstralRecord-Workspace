import { masterFieldLabel, masterFieldTitle } from '../data/masterDataPresentation'
import { masterStatusSuggestions, masterTagSuggestions, masterValueFieldKey, masterValueLabel, masterValueReferenceKind } from '../data/masterValuePresentation'
import { masterUnionMatches, mergeMasterUnion, resolveMasterSchema as resolveSchema } from '../data/masterFormSchema'
import { useContext, useEffect, useId, useMemo, useRef, useState } from 'react'
import type { KeyboardEvent, ReactNode } from 'react'
import type { JsonObject, JsonValue } from '../types/editor'
import type { MasterField, MasterReference } from '../types/masterData'
import { MaterialIconInput } from './MaterialIconInput'
import minecraftBlockMaterials from '../data/minecraft-block-materials.1.21.11.json'
import minecraftSolidBlockMaterials from '../data/minecraft-solid-block-materials.1.21.11.json'
import { summarizeMasterValue, valueAtPointer } from '../data/masterDataNavigation'
import { MinecraftText } from './MinecraftText'
import { stripMinecraftFormatting } from '../utils/minecraft'
import { createMasterCandidateSearch } from '../data/masterCandidateSearch'
import { canShowReferenceCollection, categorizedItemRow, currentReferenceFile, isVisualDropContainer, referenceId, referencedItemCategory, visualReferenceCollection } from '../data/masterReferenceCollection'
import { MasterVisualReferencesContext } from '../state/masterVisualReferences'
import { MasterReferenceButton } from './MasterReferenceButton'
import type { MasterVisualReferences } from '../state/masterVisualReferences'
import { useMasterArrayOrder } from '../state/useMasterArrayOrder'
import { fishingChanceTotal, MasterReferenceCollection, ReferenceIcon, referenceSymbol } from './MasterReferenceCollection'
import { MasterEntityPicker, type MasterEntityPickerChoice } from './MasterEntityPicker'
import { MasterRowActions } from './MasterRowActions'
import { dungeonFieldDefault, dungeonFieldDisplayValue, dungeonFieldKeys, dungeonFieldLabel, dungeonRoomChoices, dungeonSection, dungeonSectionPaths, isDungeonMaster, isDungeonMaterialList, isDungeonWeightedList, isDungeonWeightedRow } from '../data/dungeonForm'
import { DungeonReferenceField, dungeonReferenceKind } from './DungeonReferenceField'
import { DungeonMaterialField } from './DungeonMaterialField'
import { useConfirmationDialog } from './ConfirmationDialog'
import { ProgressionSkillTreePicker } from './ProgressionSkillTreePicker'
import './masterDataForm.css'

type ValueType = 'string' | 'number' | 'integer' | 'boolean' | 'object' | 'array' | 'null'
const typeLabels: Record<ValueType, string> = {
  string: '文字列', number: '数値', integer: '整数', boolean: '真偽値', object: 'オブジェクト / Map', array: '配列 / List', null: 'null',
}
const types = Object.keys(typeLabels) as ValueType[]
const emptyReferences: MasterReference[] = []
const isSigilReference = (entry: MasterReference) => entry.path.startsWith('10.features.item/70.sigil/')
const isNodeReference = (entry: MasterReference) => entry.kind === 'node'
const isCaughtItemReference = (entry: MasterReference) => !['20.equipment', '80.pet', '81.pet_egg'].some((category) => entry.path.startsWith(`10.features.item/${category}/`))
const textFieldName = (path: string) => path.split('/').at(-1)?.replaceAll('~1', '/').replaceAll('~0', '~')
const isNameField = (path: string) => ['name', 'displayName'].includes(textFieldName(path) ?? '')
const isDescriptionField = (path: string) => ['description', 'lore'].includes(textFieldName(path) ?? '')
// Same colors as ItemStackFactory.rarityToColor.
const itemRarityColors: Readonly<Record<string, string>> = {
  COMMON: '#ffffff', UNCOMMON: '#55ff55', RARE: '#55ffff',
  EPIC: '#ff55ff', LEGENDARY: '#ffaa00', MYTHIC: '#ff5555',
}
const rarityColor = (value: JsonValue | undefined) => {
  const key = typeof value === 'string' ? value.toUpperCase() : ''
  return Object.hasOwn(itemRarityColors, key) ? itemRarityColors[key] : undefined
}
const isTextLineArray = (path: string, value: JsonValue): value is string[] =>
  Array.isArray(value) && isDescriptionField(path) && value.every((entry) => typeof entry === 'string')

const spawnGroundMaterialSuggestions = minecraftSolidBlockMaterials.filter(material => !material.endsWith('_LEAVES'))

function materialFieldKind(path: string, documentPath: string | undefined): 'item' | 'block' | 'ground' | undefined {
  if (path === '/displayBlock' || path === '/itemMaterial') return 'block'
  if (/^\/spawnGroundMaterials\/\d+$/.test(path)) return 'ground'
  if (path === '/icon' || path === '/iconMaterial' || path === '/guiIconMaterial') return 'item'
  if (documentPath?.startsWith('40.features.mob/') && /^\/levels\/\d+\/icon$/.test(path)) return 'item'
}

export function normalizeMasterType(type: unknown): ValueType | undefined {
  if (typeof type !== 'string') return undefined
  const value = type.trim().toLowerCase()
  if (/^(?:list|array|set)(?:\b|<|\[)/.test(value) || value.endsWith('[]')) return 'array'
  if (/^(?:map|object|dictionary)(?:\b|<)/.test(value)) return 'object'
  if (/^(?:integer|int|int32|int64|long|short)$/.test(value)) return 'integer'
  if (/^(?:number|double|float|decimal)$/.test(value)) return 'number'
  if (/^(?:boolean|bool)$/.test(value)) return 'boolean'
  if (/^(?:string|text|uuid|enum)$/.test(value)) return 'string'
  return types.includes(value as ValueType) ? value as ValueType : undefined
}
const objectOf = (value: JsonValue | undefined): JsonObject | null => value && typeof value === 'object' && !Array.isArray(value) ? value : null
export const pointerKey = (key: string) => key.replaceAll('~', '~0').replaceAll('/', '~1')

function progressionSlotLearnedSkills(path: string, visual: MasterVisualReferences | null) {
  const slot = /^(\/levels\/\d+)\/(skills|passives)\/\d+(?:\/skill)?$/.exec(path)
  if (!slot || !visual?.documentPath.startsWith('90.shared.progression_preset/') || visual.rootContent === undefined) return undefined
  const learned = valueAtPointer(visual.rootContent, `${slot[1]}/learnedSkills`)
  if (!Array.isArray(learned)) return undefined
  return new Set(learned.map(entry => objectOf(entry)?.skill).filter((skill): skill is string => typeof skill === 'string'))
}

export function fieldForPath(fields: MasterField[], path: string): MasterField | undefined {
  return fields.find((field) => {
    const expected = field.path.startsWith('/') ? field.path : `/${field.path.replaceAll('.', '/').replaceAll('[]', '/*')}`
    const actual = path.split('/')
    const pattern = expected.split('/')
    return pattern.length === actual.length && pattern.every((part, index) => part === '*' || part === actual[index])
  })
}

const referenceFields: Readonly<Record<string, string>> = {
  itemId: 'item', caughtItemId: 'item', recipeId: 'recipe', questId: 'quest', boardId: 'quest_board', buffId: 'buff',
  worldId: 'world', worldRef: 'world', lootTableId: 'loot_table', lootTable: 'loot_table', rulesId: 'fishing_rules',
  fishId: 'fishing_fish', gatheringId: 'gathering', mobId: 'mob',
  turnInNpcId: 'mob', requiredSkillId: 'skill', sourceSkillId: 'skill', skillId: 'skill',
}

function formReferenceKind(fields: MasterField[], path: string, value: string, visual: MasterVisualReferences | null) {
  const leaf = textFieldName(path)
  const parent = path.endsWith('/ref') || /\/\d+$/.test(path) ? path.slice(0, path.lastIndexOf('/')) : ''
  const field = fieldForPath(fields, path)
  const parentField = parent ? fieldForPath(fields, parent) : undefined
  const standard = field?.reference ?? parentField?.reference ?? masterValueReferenceKind(path)
  if (standard) return standard
  if (visual && categorizedItemRow(visual.documentPath, path)) return 'item'
  if (/^\/spawnMobs\/\d+\/mobId$/.test(path)) return 'mob'
  if (/^\/spawnGatherings\/\d+\/gatheringId$/.test(path)) return 'gathering'
  const key = leaf === 'ref' ? textFieldName(parent) : leaf
  if (key && Object.hasOwn(referenceFields, key) && (field || parentField || leaf === 'ref' && ['caughtItemId', 'lootTableId', 'worldId', 'rulesId', 'fishId'].includes(key))) {
    return referenceFields[key]
  }
  if (visual && leaf === 'ref' && value.includes(':')) {
    const prefix = value.slice(0, value.indexOf(':'))
    if (visual.referencePrefixes && Object.hasOwn(visual.referencePrefixes, prefix)) return visual.referencePrefixes[prefix]
  }
  return undefined
}

function valueType(value: JsonValue, schema: JsonObject = {}, field?: MasterField): ValueType {
  const declared = schema.type ?? field?.type
  const normalized = normalizeMasterType(declared)
  if (Array.isArray(value)) return 'array'
  if (value === null) return 'null'
  if (typeof value === 'object') return 'object'
  if (typeof value === 'number' && normalized === 'integer') return 'integer'
  return typeof value as ValueType
}

export function masterDefault(schema: JsonObject = {}, type: string = 'string', root = schema): JsonValue {
  const resolved = resolveSchema(schema, root)
  if (resolved.default !== undefined) return structuredClone(resolved.default)
  if (resolved.const !== undefined) return structuredClone(resolved.const)
  if (Array.isArray(resolved.enum) && resolved.enum.length) return structuredClone(resolved.enum[0])
  const union = resolved.oneOf ?? resolved.anyOf
  if (Array.isArray(union) && union.length) return masterDefault(objectOf(union[0]) ?? {}, type, root)
  const selected = normalizeMasterType(resolved.type) ?? normalizeMasterType(type) ?? type
  if (selected === 'object' || resolved.properties) {
    const properties = objectOf(resolved.properties) ?? {}
    const required = Array.isArray(resolved.required) ? resolved.required.map(String) : []
    return Object.fromEntries(required.map((key) => [key, masterDefault(objectOf(properties[key]) ?? {}, 'string', root)]))
  }
  if (selected === 'array') return []
  if (selected === 'number' || selected === 'integer') return 0
  if (selected === 'boolean') return false
  if (selected === 'null') return null
  return ''
}

function documentedFieldDefault(field: MasterField | undefined, schema: JsonObject, fallbackType: string, root: JsonObject): JsonValue {
  if (schema.default !== undefined || schema.const !== undefined || schema.enum !== undefined) return masterDefault(schema, field?.type ?? fallbackType, root)
  const documented = field?.default?.trim()
  const type = normalizeMasterType(field?.type ?? fallbackType)
  if (documented === 'true' && type === 'boolean') return true
  if (documented === 'false' && type === 'boolean') return false
  if (documented && type === 'string' && /^[A-Za-z][A-Za-z0-9_]*$/.test(documented)
      && documented !== 'Null') return documented
  return masterDefault(schema, field?.type ?? fallbackType, root)
}

interface MasterDataFormProps {
  value: JsonValue
  onChange: (value: JsonValue) => void
  fields: MasterField[]
  references?: MasterReference[]
  schema?: JsonObject
  rootSchema?: JsonObject
  path?: string
  onInvalid?: (path: string, message: string | null, text?: string) => void
  invalidValues?: Record<string, string>
  onNavigate?: (path: string) => void
  navigationDisabled?: boolean
  readOnly?: boolean
  focusRequest?: { path: string } | null
  dungeonRoomSize?: JsonValue
}

export function MasterDataForm({ value, onChange, fields, references = emptyReferences, schema = {}, rootSchema = schema, path = '', onInvalid, invalidValues, onNavigate, navigationDisabled, readOnly, focusRequest, dungeonRoomSize }: MasterDataFormProps) {
  const visualReferences = useContext(MasterVisualReferencesContext)
  const dungeon = isDungeonMaster(visualReferences?.documentPath)
  const resolved = resolveSchema(schema, rootSchema)
  const metadata = fieldForPath(fields, path)
  const parent = path.slice(0, path.lastIndexOf('/'))
  const key = textFieldName(path) ?? ''
  const dungeonFields = dungeon ? dungeonSection(parent) : undefined
  const numericType = dungeonFields && Object.hasOwn(dungeonFields, key) ? dungeonFields[key].type
    : dungeon && key === 'weight' && isDungeonWeightedList(parent.replace(/\/\d+$/, '')) ? 'integer' : undefined
  const kind = valueType(value, numericType ? { ...resolved, type: numericType } : resolved, metadata)
  const inherited = { fields, references, rootSchema, onInvalid, invalidValues, onNavigate, navigationDisabled, readOnly, focusRequest, dungeonRoomSize }
  const unions = Array.isArray(resolved.oneOf ?? resolved.anyOf) ? (resolved.oneOf ?? resolved.anyOf) as JsonValue[] : []
  const choices = unions.map((choice) => resolveSchema(objectOf(choice) ?? {}, rootSchema))
  const selectedUnion = Math.max(0, choices.findIndex((choice) => masterUnionMatches(choice, value, rootSchema)))
  if (unions.length) {
    return <div className="master-union"><label>定義の種類<select aria-label={`${path || '/'} 定義の種類`} value={selectedUnion} onChange={(event) => {
      const next = choices[Number(event.target.value)] ?? {}
      const defaults = masterDefault(next, 'object', rootSchema)
      onChange(mergeMasterUnion(value, defaults, choices[selectedUnion], next, rootSchema))
    }} disabled={navigationDisabled}>{choices.map((choice, index) => <option key={index} value={index}>{String(choice.title ?? (objectOf(objectOf(choice.properties)?.type)?.const === 'skill' ? 'スキル効果' : objectOf(objectOf(choice.properties)?.type)?.const === 'status' ? 'ステータス効果' : `種類 ${index + 1}`))}</option>)}</select></label>
      <MasterDataForm {...inherited} path={path} schema={choices[selectedUnion] ?? {}} value={value} onChange={onChange} />
    </div>
  }
  if (kind === 'object') {
    const object = objectOf(value) ?? {}
    const editor = <ObjectEditor {...inherited} path={path} schema={resolved} value={object} onChange={onChange} />
    if (visualReferences?.documentPath.startsWith('40.features.mob/') && /^\/levels\/\d+$/.test(path)) {
      const iconValue = (key: 'iconTexture' | 'iconModel') => Object.hasOwn(object, key) ? object[key] : visualReferences[key]
      return <MasterVisualReferencesContext.Provider value={{ ...visualReferences, iconTexture: iconValue('iconTexture'), iconModel: iconValue('iconModel') }}>{editor}</MasterVisualReferencesContext.Provider>
    }
    return editor
  }
  if (kind === 'array') {
    const values = Array.isArray(value) ? value : []
    if (isTextLineArray(path, values)) return <TextLineArrayEditor path={path} values={values} onChange={onChange} />
    const collection = visualReferences && visualReferenceCollection(visualReferences.documentPath, path)
    if (visualReferences && (onNavigate || dungeon) && collection && canShowReferenceCollection(collection, values)) {
      return <MasterReferenceCollection path={path} definition={collection} context={visualReferences} values={values} references={references}
        onChange={onChange} onNavigate={onNavigate} disabled={navigationDisabled} readOnly={readOnly}
        renderNumber={(fieldPath, value, kind, change, optional) => <NumberEditor path={fieldPath} value={value} kind={kind} optional={optional}
          onChange={change} onInvalid={onInvalid} restoredText={invalidValues?.[fieldPath]} />} />
    }
    const declaredItemType = metadata?.type.match(/^(?:List|Array|Set)\s*<\s*([^>]+)\s*>$/i)?.[1]
    const itemSchema = objectOf(resolved.items) ?? (normalizeMasterType(declaredItemType) ? { type: normalizeMasterType(declaredItemType) } : {})
    return <ArrayEditor {...inherited} path={path} values={values} itemSchema={itemSchema} onChange={onChange} />
  }
  if (dungeon && path === '/challenge/timeLimitSeconds' && (value === null || typeof value === 'number')) {
    return <div className="dungeon-time-limit">
      {typeof value === 'number' && <NumberEditor value={value} kind="integer" path={path} onChange={onChange} onInvalid={onInvalid} restoredText={invalidValues?.[path]} />}
      <label><input type="checkbox" data-master-field-path={value === null ? path : undefined} checked={value === null} onChange={event => {
        onInvalid?.(path, null)
        onChange(event.target.checked ? null : 600)
      }} />時間制限なし</label>
    </div>
  }
  if (dungeon && (path === '/encounter/bossMobLevel' || /^\/encounter\/normalMobPool\/\d+\/level$/.test(path)) && (value === null || typeof value === 'number')) {
    return <NumberEditor value={value} kind="integer" path={path} optional onChange={onChange} onInvalid={onInvalid} restoredText={invalidValues?.[path]} />
  }
  const roomOptionsPath = dungeon && /^\/generation\/room(?:Shapes|Types)\/\d+\/type$/.test(path) ? parent.replace(/\/\d+$/, '') : path
  const roomOptions = dungeon && Object.hasOwn(dungeonRoomChoices, roomOptionsPath) ? dungeonRoomChoices[roomOptionsPath] : undefined
  if (roomOptions && typeof value === 'string') {
    return <select aria-label={path} value={value} onChange={event => onChange(event.target.value)}>
      {!Object.hasOwn(roomOptions, value) && <option value={value}>未定義 {value}</option>}
      {Object.entries(roomOptions).map(([id, label]) => <option key={id} value={id}>{label}</option>)}
    </select>
  }
  if (dungeon && typeof value === 'string') {
    const referenceKind = dungeonReferenceKind(path)
    if (referenceKind && visualReferences) return <DungeonReferenceField path={path} kind={referenceKind}
      label={dungeonFields?.[key]?.label ?? masterFieldTitle(key, metadata?.label)} value={value} references={references}
      context={visualReferences} disabled={navigationDisabled} onChange={onChange} />
    if (path.startsWith('/theme/') && /[mM]aterial$/.test(key)) {
      return <DungeonMaterialField path={path} value={value} disabled={navigationDisabled} onChange={onChange} />
    }
  }
  const enumValues = Array.isArray(resolved.enum) ? resolved.enum : metadata?.enum
  if (enumValues?.length) {
    const rarity = masterValueFieldKey(path) === 'rarity'
    return <select aria-label={path || '/'} value={JSON.stringify(value)} style={rarity ? { color: rarityColor(value) } : undefined} onChange={(event) => onChange(JSON.parse(event.target.value))}>
      {!enumValues.some((entry) => JSON.stringify(entry) === JSON.stringify(value)) && <option value={JSON.stringify(value)}>未定義: {String(value)}</option>}
      {enumValues.map((entry, index) => <option key={index} value={JSON.stringify(entry)} style={rarity ? { color: rarityColor(entry) } : undefined}>
        {masterValueLabel(path, String(entry))}
      </option>)}
    </select>
  }
  if (kind === 'boolean') return <label className={visualReferences ? 'master-checkbox master-switch' : 'master-checkbox'}>
    <input aria-label={path || '/'} type="checkbox" checked={value === true} onChange={(event) => onChange(event.target.checked)} />
    {value === true ? '有効' : '無効'}
  </label>
  if (kind === 'number' || kind === 'integer') return <NumberEditor value={typeof value === 'number' ? value : 0} kind={kind} path={path} onChange={onChange} onInvalid={onInvalid} restoredText={invalidValues?.[path]}
    nodeReferences={/^\/levels\/\d+\/nodes\/\d+$/.test(path) ? references : undefined} />
  const materialKind = materialFieldKind(path, visualReferences?.documentPath)
  const mobIcon = visualReferences?.documentPath.startsWith('40.features.mob/') && /^\/levels\/\d+\/icon$/.test(path)
  if (materialKind) return <MaterialIconInput value={typeof value === 'string' ? value : ''} onChange={onChange} ariaLabel={path}
    suggestions={materialKind === 'ground' ? spawnGroundMaterialSuggestions : materialKind === 'block' ? minecraftBlockMaterials : undefined}
    skillId={path === '/icon' ? visualReferences?.skillIconId : undefined}
    customModelData={path === '/icon' ? visualReferences?.customModelData : undefined}
    iconTexture={path === '/icon' || mobIcon ? visualReferences?.iconTexture : undefined}
    iconModel={path === '/icon' || mobIcon ? visualReferences?.iconModel : undefined} />
  if (kind === 'null') return <span className="master-muted">null（値なし）</span>
  const text = typeof value === 'string' ? value : String(value ?? '')
  const progressionSigilReference = /^\/levels\/\d+\/(learnedSkills|skills|passives)\/\d+\/sigils\/\d+\/item$/.test(path)
    || (visualReferences?.documentPath.startsWith('30.features.skill/') && /^\/allowedSigilIds\/\d+$/.test(path))
  const slotLearnedSkills = progressionSlotLearnedSkills(path, visualReferences)
  const spawnerReference = /^\/spawnMobs\/\d+\/mobId$/.test(path) ? 'mob' : /^\/spawnGatherings\/\d+\/gatheringId$/.test(path) ? 'gathering' : undefined
  const referenceKind = formReferenceKind(fields, path, text, visualReferences)
  const wrappedReferencePrefix = path.endsWith('/ref') && referenceKind && ['item', 'loot_table', 'world', 'fishing_rules', 'fishing_fish'].includes(referenceKind)
    ? referenceKind + ':' : undefined
  const enchantReferencePrefix = path === '/orb/effect/enchantMasterId' && referenceKind === 'enchant' ? 'enchant:' : undefined
  const spawnerReferencePrefix = spawnerReference && referenceKind === spawnerReference ? spawnerReference + ':' : undefined
  const skillReferencePrefix = (path.endsWith('/requiredSkillId') || path.endsWith('/sourceSkillId')) && referenceKind === 'skill' ? 'skill:'
    : path.endsWith('/buffId') && referenceKind === 'buff' ? 'buff:' : undefined
  const colon = text.indexOf(':')
  const existingPrefix = visualReferences && referenceKind && colon > 0 && referenceId(text, referenceKind, visualReferences.referencePrefixes) !== text
    ? text.slice(0, colon + 1) : undefined
  return <StringEditor path={path} label={masterFieldTitle(masterValueFieldKey(path), metadata?.label)} value={text} onChange={onChange} references={references} referenceKind={referenceKind}
    referencePrefix={existingPrefix ?? skillReferencePrefix ?? enchantReferencePrefix ?? wrappedReferencePrefix ?? spawnerReferencePrefix ?? (typeof resolved.pattern === 'string' ? resolved.pattern.match(/^\^(item|skill):/)?.[0].slice(1) : undefined)}
    referenceFilter={progressionSigilReference ? isSigilReference : slotLearnedSkills
      ? entry => slotLearnedSkills.has(`skill:${referenceId(entry.value, 'skill', visualReferences?.referencePrefixes)}`)
      : path.endsWith('/caughtItemId/ref') ? isCaughtItemReference : undefined} />
}

function ObjectEditor({ value, onChange, fields, references, schema, rootSchema, path, onInvalid, invalidValues, onNavigate, navigationDisabled, readOnly, focusRequest, dungeonRoomSize }: Omit<MasterDataFormProps, 'value'> & { value: JsonObject; schema: JsonObject; rootSchema: JsonObject; path: string }) {
  const { confirm, dialog } = useConfirmationDialog()
  const visualReferences = useContext(MasterVisualReferencesContext)
  const dungeon = isDungeonMaster(visualReferences?.documentPath)
  const weightedRow = dungeon && isDungeonWeightedRow(path)
  const dungeonFields = dungeon ? dungeonSection(path) : undefined
  const sectionKey = textFieldName(path) ?? ''
  const sectionLabel = (dungeon && dungeonFieldLabel(path.slice(0, path.lastIndexOf('/')), sectionKey)) || masterFieldLabel(sectionKey) || '基本情報'
  const orderedKeys = dungeon ? dungeonFieldKeys(path, value) : Object.keys(value)
  const presentedDefault = (key: string) => dungeon ? dungeonFieldDefault(path, key, dungeonRoomSize) : undefined
  const [newKey, setNewKey] = useState('')
  const [newType, setNewType] = useState<ValueType>('string')
  const [addError, setAddError] = useState('')
  const properties = objectOf(schema.properties) ?? {}
  const required = new Set(Array.isArray(schema.required) ? schema.required.map(String) : [])
  const createDrops = visualReferences && path === '' && !Object.hasOwn(value, 'drops') && isVisualDropContainer(visualReferences.documentPath, '/drops')
  const emptyDrops = visualReferences && isVisualDropContainer(visualReferences.documentPath, path) && !Object.hasOwn(value, 'items')
  const childSchema = (key: string) => objectOf(properties[key]) ?? objectOf(schema.additionalProperties) ?? {}
  const slotLearnedSkills = progressionSlotLearnedSkills(path, visualReferences)
  const skillConfigurationKey = (key: string) => slotLearnedSkills && (key === 'skillLevel' || key === 'sigils')
  const metadataChildren = fields.filter((field) => {
    const fieldPath = field.path.startsWith('/') ? field.path : `/${field.path.replaceAll('.', '/').replaceAll('[]', '/*')}`
    const pattern = fieldPath.split('/').slice(0, -1).join('/')
    return fieldPath.split('/').at(-1) !== '*' && (pattern === path || pattern.split('/').every((part, index) => part === '*' || part === path.split('/')[index]) && pattern.split('/').length === path.split('/').length)
  })
  const optionalKeys = [...new Set([...Object.keys(properties), ...metadataChildren.map((field) => field.path.split('/').at(-1)?.replaceAll('~1', '/').replaceAll('~0', '~') ?? field.key)])]
    .filter((key) => !Object.hasOwn(value, key) && presentedDefault(key) === undefined && !skillConfigurationKey(key))
  const add = (key: string, type = newType) => {
    if (!key.trim() || Object.hasOwn(value, key)) { setAddError('キーが空、または同名キーが存在します。'); return }
    if (skillConfigurationKey(key)) { setAddError('スキルレベルとシジルは習得済みスキルの項目で指定してください。'); return }
    const field = fieldForPath(fields, `${path}/${pointerKey(key)}`)
    onChange({ ...value, [key]: documentedFieldDefault(field, childSchema(key), type, rootSchema) })
    setNewKey(''); setAddError('')
  }
  return <div className={`master-object${dungeon ? ' dungeon-object' : ''}${weightedRow ? ' dungeon-weighted-row' : ''}`}>
    {dialog}
    {orderedKeys.map(key => {
      const existing = Object.hasOwn(value, key)
      const child = dungeon ? dungeonFieldDisplayValue(path, key, value, dungeonRoomSize) : value[key]
      if (child === undefined) return null
      const childPath = `${path}/${pointerKey(key)}`
      const field = fieldForPath(fields, childPath)
      const definition = childSchema(key)
      const isRequired = required.has(key) || field?.required === true
      const structured = Array.isArray(child) || objectOf(child)
      const textLines = isTextLineArray(childPath, child)
      const collection = visualReferences && Array.isArray(child) ? visualReferenceCollection(visualReferences.documentPath, childPath) : undefined
      const inlineCollection = Boolean((onNavigate || dungeon) && collection && Array.isArray(child) && canShowReferenceCollection(collection, child))
      const weightedList = dungeon && isDungeonWeightedList(childPath)
      const inlineDungeon = dungeon && structured && (dungeonSection(childPath) || weightedList)
      const mainSection = dungeon && path === '' && dungeonSectionPaths.includes(childPath)
      const refValue = objectOf(child)?.ref
      const refPath = childPath + '/ref'
      const inlineRef = visualReferences && typeof refValue === 'string' && Object.keys(objectOf(child) ?? {}).length === 1
      const dungeonLabel = dungeon ? dungeonFieldLabel(path, key) : undefined
      const label = collection?.title ?? dungeonLabel ?? masterFieldTitle(key, definition.title ?? field?.label)
      const description = String(definition.description ?? field?.description ?? '')
      const declaredType = dungeonFields && Object.hasOwn(dungeonFields, key) && dungeonFields[key].type || normalizeMasterType(definition.type ?? field?.type)
      const currentType = valueType(child, declaredType ? { ...definition, type: declaredType } : definition, field)
      const canChangeType = !declaredType || declaredType !== currentType
      const actions = <div className="master-field-inline-actions" role="group" aria-label={`${label}（${key}）の操作`}>
          {canChangeType && <select disabled={navigationDisabled} className="master-type-select" aria-label={`${childPath} の型`} value={valueType(child)} onChange={async (event) => {
            const nextType = event.target.value as ValueType
            if ((structured || typeof child === 'string' && child) && !(await confirm(`「${label}」の型を変更して現在の値を置き換えますか？`, { title: '項目の型を変更', confirmLabel: '置き換え' }))) return
            onChange({ ...value, [key]: masterDefault({}, nextType) })
          }}>{types.map((type) => <option value={type} key={type}>{typeLabels[type]}</option>)}</select>}
          {existing && <button disabled={navigationDisabled} type="button" className="button subtle danger compact" aria-label={`${childPath} を削除`} onClick={async () => {
            if (isRequired && !(await confirm(`「${label}」は必須項目です。削除しますか？（保存前の検証で確認されます）`, { title: '必須項目を削除', confirmLabel: '削除' }))) return
            onChange(Object.fromEntries(Object.entries(value).filter(([entry]) => entry !== key)))
          }}>項目を削除</button>}</div>
      const metadata = <><code>{key}</code><span className="master-type">{typeLabels[currentType]}</span></>
      const form = { fields, references, rootSchema, onInvalid, invalidValues, onNavigate, navigationDisabled, readOnly, focusRequest,
        dungeonRoomSize: path === '/generation' ? value.roomSize : dungeonRoomSize }
      const change = (next: JsonValue) => {
        const updated = { ...value, [key]: next }
        if (dungeon && (childPath === '/clearRewards/lootTable' && next === '' || childPath === '/encounter/bossMobLevel' && next === null)) delete updated[key]
        onChange(updated)
      }
      const content = <>
        <div className="master-field-heading">
          {mainSection ? <h4 tabIndex={-1} data-master-field-path={childPath}>{label}</h4>
            : (!inlineCollection || !dungeon) && <strong tabIndex={structured ? -1 : undefined} data-master-field-path={structured ? childPath : undefined}>{label}</strong>}
          {!visualReferences && metadata}
          {isRequired && (!inlineCollection || !dungeon) && <b className="master-required">必須</b>}
          <span className="master-spacer" />
          {structured && onNavigate && !textLines && !inlineCollection && !inlineDungeon && <button type="button" className="button subtle compact master-isolate-field" aria-label={childPath + ' を開く'} disabled={navigationDisabled} onClick={() => onNavigate(childPath)}>個別表示</button>}
          {visualReferences ? <details className="master-field-inspector">
            <summary aria-label={`${childPath} の項目情報`} title="説明と項目の設定">⋯</summary>
            <div className="master-field-inspector-body">
              <div className="master-field-meta">{metadata}</div>
              {description && <p className="master-field-description">{description}</p>}
              {actions}
            </div>
          </details> : actions}
        </div>
        {!visualReferences && description && (description.length > 120 || description.includes('\n')
          ? <details className="master-field-help"><summary>{label}の詳しい説明</summary><p className="master-field-description">{description}</p></details>
          : <p className="master-field-description">{description}</p>)}
        {declaredType && declaredType !== currentType && !inlineRef && !(dungeon && child === null && (childPath === '/challenge/timeLimitSeconds' || childPath === '/encounter/bossMobLevel')) && <p className="master-field-description">定義上の型: {typeLabels[declaredType]}。現在の値の型で表示しています。</p>}
        {inlineRef && typeof refValue === 'string'
          ? <MasterDataForm {...form} schema={objectOf(objectOf(resolveSchema(definition, rootSchema).properties)?.ref) ?? {}} value={refValue} path={refPath}
            onChange={next => onChange({ ...value, [key]: { ref: next } })} />
          : <MasterDataForm {...form} schema={definition} value={child} path={childPath} onChange={change} />}
      </>
      return <div key={key} className={'master-field ' + (structured || !structured && isDescriptionField(childPath) || typeof child === 'string' && child.includes('\n') || materialFieldKind(childPath, visualReferences?.documentPath) ? 'master-field-wide' : 'master-field-scalar') + (mainSection ? ' dungeon-section' : inlineDungeon ? ' dungeon-group' : structured && !textLines && !inlineRef ? ' master-inline-section' : '')}>{content}</div>
    })}
    {onNavigate && (createDrops || emptyDrops) &&
      <div className="master-field-wide"><MasterDataForm fields={fields} references={references} path={createDrops ? '/drops/items' : path + '/items'} value={[]} rootSchema={rootSchema}
        onNavigate={onNavigate} navigationDisabled={navigationDisabled} onInvalid={onInvalid} invalidValues={invalidValues}
        onChange={(items) => onChange(createDrops ? { ...value, drops: { exp: 0, items } } : { ...value, items })} /></div>}
    <details className="master-add-field"><summary>{weightedRow ? '項目を追加' : sectionLabel + 'に項目を追加'}</summary><div className="master-add-field-body">
      {optionalKeys.length > 0 && <label>定義済みの項目を追加<select aria-label={`${path || '/'} 定義済みの項目を追加`} value="" onChange={(event) => { if (event.target.value) add(event.target.value) }}><option value="">項目を選択…</option>{optionalKeys.map((key) => {
        const field = fieldForPath(fields, `${path}/${pointerKey(key)}`)
        return <option key={key} value={key}>{masterFieldTitle(key, childSchema(key).title ?? field?.label)} · {key}{required.has(key) || field?.required ? '（必須）' : ''}</option>
      })}</select></label>}
      <div className="master-add-row"><input aria-label={`${path || '/'} 新しいキー`} value={newKey} placeholder="任意のキーを追加" onChange={(event) => setNewKey(event.target.value)} /><select aria-label={`${path || '/'} 追加する型`} value={newType} onChange={(event) => setNewType(event.target.value as ValueType)}>{types.map((type) => <option value={type} key={type}>{typeLabels[type]}</option>)}</select><button type="button" className="button" onClick={() => add(newKey)}>＋ キー</button></div>
      {addError && <p role="alert" className="error-message">{addError}</p>}
    </div></details>
  </div>
}

function FormattedField({ path, editor, display, multiline = false, preview = true }: {
  path: string; editor: ReactNode; display: ReactNode; multiline?: boolean; preview?: boolean
}) {
  return <div className="master-formatted-field">
    {editor}
    {preview && <div className={`master-formatted-value${multiline ? ' multiline' : ''}`} aria-label={`${path || '/'} 表示プレビュー`}>{display}</div>}
  </div>
}

function TextLineArrayEditor({ values, path, onChange }: { values: string[]; path: string; onChange: (value: JsonValue) => void }) {
  return <FormattedField path={path} multiline
    display={values.length ? values.map((line, index) => <span className="master-formatted-line" key={index}><MinecraftText value={line || ' '} /></span>) : '空のリスト'}
    editor={<div className="master-line-editor">
      <textarea className="master-multiline-input" aria-label={path || '/'} rows={Math.min(12, Math.max(5, values.length + 2))}
        value={values.join('\n')} onChange={(event) => {
          const text = event.target.value.replace(/\r\n?/g, '\n')
          onChange(text === '' ? [] : text.split('\n'))
        }} />
      <small className="master-line-guide">1 行が YAML の配列 1 要素になります。空行は空文字の要素、すべて消すと空配列になります。</small>
      {values.some((line) => line.includes('\n')) && <small className="master-line-guide">既存の要素内に改行があります。編集するとその改行も別の要素に分かれます。</small>}
    </div>} />
}

function ArrayEditor({ values, itemSchema, path, onChange, ...inherited }: Omit<MasterDataFormProps, 'value' | 'schema'> & { values: JsonValue[]; itemSchema: JsonObject; path: string }) {
  const visual = useContext(MasterVisualReferencesContext)
  const compact = Boolean(visual && inherited.onNavigate)
  const weighted = isDungeonMaster(visual?.documentPath) && isDungeonWeightedList(path)
  const progression = compact && visual?.documentPath.startsWith('90.shared.progression_preset/')
  const checkpointList = progression && path === '/levels'
  const nodeList = progression && /^\/levels\/\d+\/nodes$/.test(path)
  const [treeOpen, setTreeOpen] = useState(false)
  const [rawNodesOpen, setRawNodesOpen] = useState(false)
  const root = objectOf(visual?.rootContent)
  const checkpoint = Array.isArray(root?.levels) ? objectOf(root.levels[Number(path.split('/')[2])]) : null
  const classId = typeof root?.classId === 'string' ? root.classId.trim() : ''
  const treeContext = {
    classId,
    playerLevel: typeof checkpoint?.level === 'number' ? checkpoint.level : 1,
    classLevel: typeof checkpoint?.classLevel === 'number' ? checkpoint.classLevel : 1,
  }
  const nodeNames = useMemo(() => nodeList ? new Map((inherited.references ?? []).filter(isNodeReference).map(entry => [entry.value, entry.label || entry.value])) : null,
    [nodeList, inherited.references])
  const [newType, setNewType] = useState<ValueType>(() => normalizeMasterType(itemSchema.type)
    ?? (compact && values.length > 0 && values.every(objectOf) ? 'object' : 'string'))
  const [page, setPage] = useState(0)
  const pageSize = 25
  const paged = !weighted && Boolean(inherited.onNavigate) && (checkpointList || nodeList || values.every((entry) => entry !== null && typeof entry === 'object'))
  const [handledFocus, setHandledFocus] = useState<MasterDataFormProps['focusRequest']>(null)
  const focusRequest = inherited.focusRequest
  if (nodeList && focusRequest && focusRequest !== handledFocus && focusRequest.path.startsWith(path + '/')
    && (!inherited.navigationDisabled || inherited.invalidValues?.[focusRequest.path] !== undefined)) {
    const index = focusRequest.path.slice(path.length + 1)
    if (/^(0|[1-9]\d*)$/.test(index) && Number(index) < values.length) {
      // Render the requested row before the editor attempts to focus its input.
      setHandledFocus(focusRequest)
      setPage(Math.floor(Number(index) / pageSize))
    }
  }
  const pageCount = Math.max(1, Math.ceil(values.length / pageSize))
  const currentPage = Math.min(page, pageCount - 1)
  const offset = paged ? currentPage * pageSize : 0
  const visible = paged ? values.slice(offset, offset + pageSize) : values
  const isFishDistribution = /\/levelRanges\/\d+\/fish$/.test(path)
  const chanceTotal = isFishDistribution ? fishingChanceTotal(values) : 0
  const order = useMasterArrayOrder(values, Boolean(inherited.navigationDisabled), onChange, index => {
    if (paged) setPage(Math.floor(index / pageSize))
  })
  const editor = <div className={`master-array${weighted ? ' dungeon-weighted-list' : ''}`}>{isFishDistribution && <p className={Math.abs(chanceTotal - 100) <= 0.000001 ? 'master-muted' : 'error-message'} role="status">出現確率の合計: {chanceTotal.toLocaleString('ja-JP', { maximumFractionDigits: 6 })}% / 100%</p>}{visible.map((entry, visibleIndex) => {
    const index = offset + visibleIndex
    const structured = entry !== null && typeof entry === 'object'
    const rowPath = path + '/' + index
    const duplicate = () => onChange([...values.slice(0, index + 1), structuredClone(entry), ...values.slice(index + 1)])
    const remove = () => onChange(values.filter((_, item) => item !== index))
    const edit = !(checkpointList && structured) && <MasterDataForm {...inherited} path={rowPath} value={entry} schema={itemSchema}
      onChange={(next) => onChange(values.map((current, item) => item === index ? next : current))} />
    if (compact || weighted) return <div className="master-array-compact" key={index} {...order.destination(index)}>
      {values.length > 1 && <button type="button" className="master-order-handle" aria-label={rowPath + ' を並べ替え'}
        title="ドラッグまたは上下キーで移動" {...order.handle(index)}>⠿</button>}
      <div className="master-array-compact-content">
        {structured && !weighted && <button type="button" className="master-node-link" aria-label={rowPath + ' を開く'} disabled={inherited.navigationDisabled}
          onClick={() => inherited.onNavigate?.(rowPath)}>
          <span><MinecraftText value={summarizeMasterValue(entry)} /></span><b>個別表示</b>
        </button>}{edit}
      </div>
      <MasterRowActions path={rowPath} row={entry} disabled={inherited.navigationDisabled} onUp={index > 0 ? () => order.move(index, index - 1) : undefined}
        onDown={index + 1 < values.length ? () => order.move(index, index + 1) : undefined} onDuplicate={duplicate} onDelete={remove} />
    </div>
    return <div className={'master-array-entry ' + (paged && structured ? 'master-array-summary-row' : '')} key={index}>
    <div className="master-array-actions"><code>[{index}]</code><button type="button" className="button compact" aria-label={rowPath + ' 上へ'} disabled={index === 0 || inherited.navigationDisabled} onClick={() => order.move(index, index - 1)}>↑</button><button type="button" className="button compact" aria-label={rowPath + ' 下へ'} disabled={index === values.length - 1 || inherited.navigationDisabled} onClick={() => order.move(index, index + 1)}>↓</button><button type="button" className="button compact" disabled={inherited.navigationDisabled} onClick={duplicate}>複製</button><button type="button" disabled={inherited.navigationDisabled} className="button compact danger subtle" aria-label={rowPath + ' を削除'} onClick={remove}>削除</button></div>
    {structured && inherited.onNavigate && <div className="master-node-link"><span><MinecraftText value={summarizeMasterValue(entry)} /></span><button type="button" className="button compact" aria-label={rowPath + ' を開く'} disabled={inherited.navigationDisabled} onClick={() => inherited.onNavigate?.(rowPath)}>個別表示</button></div>}{edit}
  </div>})}
    {paged && pageCount > 1 && <div className="master-pagination"><button type="button" className="button compact" disabled={currentPage === 0 || inherited.navigationDisabled} onClick={() => setPage(currentPage - 1)}>前の要素</button><span>{offset + 1}–{Math.min(offset + pageSize, values.length)} / {values.length}件</span><button type="button" className="button compact" disabled={currentPage + 1 >= pageCount || inherited.navigationDisabled} onClick={() => setPage(currentPage + 1)}>次の要素</button></div>}
    {weighted && isDungeonMaterialList(path)
      ? <DungeonMaterialField add path={path} value="" disabled={inherited.navigationDisabled}
        onChange={material => onChange([...values, { material, weight: 1 }])} />
      : weighted
        ? <button type="button" className="button compact dungeon-add-weighted" disabled={inherited.navigationDisabled} onClick={() => {
          onChange([...values, { type: Object.keys(dungeonRoomChoices[path])[0], weight: 1 }])
        }}>＋ {path.endsWith('roomShapes') ? '形状' : '種類'}を追加</button>
        : <div className="master-add-row">{!itemSchema.type && <select aria-label={path + ' 配列に追加する型'} disabled={inherited.navigationDisabled} value={newType} onChange={(event) => setNewType(event.target.value as ValueType)}>{types.map((type) => <option key={type} value={type}>{typeLabels[type]}</option>)}</select>}<button type="button" className="button" disabled={inherited.navigationDisabled} onClick={() => {
      onChange([...values, masterDefault(itemSchema, newType, inherited.rootSchema)])
      if (paged) setPage(Math.floor(values.length / pageSize))
    }}>＋ 要素を追加</button><span className="master-muted">{values.length} 件</span></div>}</div>
  if (!nodeList || !root) return editor
  const showRaw = rawNodesOpen || Boolean(inherited.focusRequest?.path.startsWith(path + '/'))
    || Object.keys(inherited.invalidValues ?? {}).some(pointer => pointer.startsWith(path + '/'))
  return <div className="progression-node-field">
    <div className="progression-node-controls"><button type="button" className="button primary" disabled={inherited.navigationDisabled || !classId} data-master-field-path={path} onClick={() => setTreeOpen(true)}>スキルツリーで選択</button><span className="master-muted">習得 {values.length}件</span>{!classId && <small>先にプリセットの職業を設定してください。</small>}</div>
    <div className="progression-node-summary">{values.map((value, index) => <span key={index}><MinecraftText value={nodeNames?.get(String(value)) ?? `ノード #${String(value)}`} /></span>)}</div>
    <details className="progression-node-values" open={showRaw} onToggle={event => setRawNodesOpen(event.currentTarget.open)}><summary>ノードIDの詳細</summary>{editor}</details>
    {treeOpen && <ProgressionSkillTreePicker key={`${classId}:${treeContext.playerLevel}:${treeContext.classLevel}`} context={treeContext} values={values} disabled={inherited.navigationDisabled}
      onClose={() => setTreeOpen(false)} onApply={next => { onChange(next); setTreeOpen(false) }} />}
  </div>
}

function numberInputError(text: string, kind: 'number' | 'integer', optional = false): string {
  if (optional && !text.trim()) return ''
  const number = Number(text)
  const invalid = !text.trim() || !Number.isFinite(number) || kind === 'integer' && !Number.isInteger(number)
  return invalid ? kind === 'integer' ? '有限の整数を入力してください。' : '有限の数値を入力してください。' : ''
}

function NumberEditor({ value, kind, path, onChange, onInvalid, restoredText, nodeReferences, optional }: { value: number | null; kind: 'number' | 'integer'; path: string; onChange: (value: JsonValue) => void; onInvalid?: MasterDataFormProps['onInvalid']; restoredText?: string; nodeReferences?: MasterReference[]; optional?: boolean }) {
  const listId = useId()
  const [focused, setFocused] = useState(false)
  const candidates = useMemo(() => focused ? nodeReferences?.filter(isNodeReference) : undefined, [focused, nodeReferences])
  const [text, setText] = useState(restoredText ?? String(value ?? ''))
  const [error, setError] = useState(() => numberInputError(restoredText ?? String(value ?? ''), kind, optional))
  useEffect(() => {
    const nextText = restoredText ?? String(value ?? '')
    const message = numberInputError(nextText, kind, optional)
    setText(nextText); setError(message)
    if (message) onInvalid?.(path, message, nextText)
    else onInvalid?.(path, null)
  }, [value, path, kind, onInvalid, restoredText, optional])
  return <div><input type="text" inputMode="decimal" list={candidates?.length ? listId : undefined} aria-label={path || '/'} aria-invalid={Boolean(error)}
    onFocus={nodeReferences ? () => setFocused(true) : undefined} onBlur={nodeReferences ? () => setFocused(false) : undefined}
    placeholder={optional ? '最小レベル' : undefined} value={text} onChange={(event) => {
    setText(event.target.value)
    const message = numberInputError(event.target.value, kind, optional)
    setError(message)
    if (message) onInvalid?.(path, message, event.target.value)
    else { onInvalid?.(path, null); onChange(optional && !event.target.value.trim() ? null : Number(event.target.value)) }
  }} />{Boolean(candidates?.length) && <datalist id={listId}>{candidates?.map((entry) =>
    <option key={entry.path} value={entry.value} label={stripMinecraftFormatting(entry.label ?? entry.value)} />
  )}</datalist>}{error && <small className="error-message">{error}</small>}</div>
}

function StringEditor({ value, path, label, onChange, references, referenceKind, referencePrefix, referenceFilter }: { value: string; path: string; label: string; onChange: (value: JsonValue) => void; references: MasterReference[]; referenceKind?: string; referencePrefix?: string; referenceFilter?: (entry: MasterReference) => boolean }) {
  const visualReferences = useContext(MasterVisualReferencesContext)
  const files = visualReferences?.files
  const prefixes = visualReferences?.referencePrefixes
  const compact = Boolean(visualReferences && (referenceKind || path.endsWith('/ref')))
  const categorizedItem = Boolean(visualReferences?.selectCategorizedItem && categorizedItemRow(visualReferences.documentPath, path))
  const listId = useId()
  const [candidatesOpen, setCandidatesOpen] = useState(false)
  const [candidateSearch, setCandidateSearch] = useState('')
  const [candidatePage, setCandidatePage] = useState(0)
  const candidateSummary = useRef<HTMLElement>(null)
  const candidateInput = useRef<HTMLInputElement>(null)
  const candidateList = useRef<HTMLDivElement>(null)
  const focusAfterCandidatePage = useRef(false)
  const candidates = useMemo(() => {
    if (!referenceKind) return []
    const catalog = referenceKind === 'status' ? masterStatusSuggestions : referenceKind === 'tag' ? masterTagSuggestions : []
    const catalogReferences: MasterReference[] = catalog.map((entry) => ({ ...entry, kind: referenceKind, path: '', pointer: '' }))
    return [...new Map([...references, ...catalogReferences].filter((entry) => {
      if (entry.kind !== referenceKind || referenceFilter && !referenceFilter(entry)) return false
      if (!files || !entry.path) return !categorizedItem
      const file = currentReferenceFile(entry, files, prefixes)
      return file && (!categorizedItem || referencedItemCategory(file))
    }).map((entry) => {
      const candidate = referencePrefix ? { ...entry, value: referencePrefix + referenceId(entry.value, referenceKind, prefixes) } : entry
      const knownLabel = masterValueLabel(referenceKind, candidate.value)
      return [candidate.value, knownLabel !== candidate.value ? { ...candidate, label: knownLabel } : candidate] as const
    })).values()]
  }, [categorizedItem, files, prefixes, referenceFilter, referenceKind, referencePrefix, references])
  const candidateIndex = useMemo(() => createMasterCandidateSearch(candidates), [candidates])
  const search = stripMinecraftFormatting(value).toLocaleLowerCase()
  const visibleCandidates = useMemo(() => compact ? [] : candidateIndex.find(search, 100), [candidateIndex, compact, search])
  const candidateQuery = candidateSearch.trim().toLocaleLowerCase()
  const matchingCandidates = useMemo(() => candidatesOpen ? candidateIndex.find(candidateQuery) : [], [candidateIndex, candidateQuery, candidatesOpen])
  const lastCandidatePage = Math.max(0, Math.ceil(matchingCandidates.length / 50) - 1)
  const currentCandidatePage = Math.min(candidatePage, lastCandidatePage)
  useEffect(() => {
    if (candidatesOpen) setCandidatePage((page) => Math.min(page, lastCandidatePage))
  }, [lastCandidatePage, candidatesOpen])
  useEffect(() => {
    if (candidatesOpen && !candidateInput.current?.matches(':disabled')) candidateInput.current?.focus()
  }, [candidatesOpen])
  useEffect(() => {
    if (!focusAfterCandidatePage.current) return
    focusAfterCandidatePage.current = false
    if (!candidatesOpen || candidateInput.current?.matches(':disabled')) return
    if (candidateList.current) candidateList.current.scrollTop = 0
    candidateList.current?.querySelector<HTMLButtonElement>('button:not(:disabled)')?.focus()
  }, [currentCandidatePage, matchingCandidates, candidatesOpen])
  const skipCandidateKey = (event: KeyboardEvent<HTMLElement>) => event.nativeEvent.isComposing || event.keyCode === 229
    || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || event.currentTarget.matches(':disabled')
  const focusCandidate = (index: number) => candidateList.current?.querySelectorAll<HTMLButtonElement>('button:not(:disabled)')[index]?.focus()
  const onCandidateSearchKey = (event: KeyboardEvent<HTMLInputElement>) => {
    if (skipCandidateKey(event)) return
    if (event.key === 'Escape') {
      event.preventDefault(); event.stopPropagation()
      focusAfterCandidatePage.current = false
      setCandidatesOpen(false)
      candidateSummary.current?.focus()
    } else if ((event.key === 'ArrowDown' || event.key === 'Enter') && matchingCandidates.length > 0) {
      event.preventDefault()
      focusCandidate(0)
    }
  }
  const onCandidateKey = (event: KeyboardEvent<HTMLButtonElement>, index: number, count: number) => {
    if (skipCandidateKey(event)) return
    if (event.key === 'Escape') {
      event.preventDefault(); event.stopPropagation()
      candidateInput.current?.focus()
      return
    }
    const next = event.key === 'ArrowDown' ? (index + 1) % count
      : event.key === 'ArrowUp' ? (index - 1 + count) % count
        : event.key === 'Home' ? 0 : event.key === 'End' ? count - 1 : -1
    if (next >= 0) { event.preventDefault(); focusCandidate(next) }
  }
  const changeCandidatePage = (page: number) => {
    focusAfterCandidatePage.current = true
    setCandidatePage(page)
  }
  const candidatePageEntries = candidatesOpen ? matchingCandidates.slice(currentCandidatePage * 50, (currentCandidatePage + 1) * 50) : []
  const bareId = referenceKind ? referenceId(value, referenceKind, visualReferences?.referencePrefixes) : value
  const selected = candidateIndex.get(value) ?? candidateIndex.get(bareId) ?? (referencePrefix ? candidateIndex.get(referencePrefix + bareId) : undefined)
  const selectedFile = selected && visualReferences && currentReferenceFile(selected, visualReferences.files, visualReferences.referencePrefixes)
  const preview = selected?.label ?? masterValueLabel(path, value)
  const formatted = preview !== stripMinecraftFormatting(preview)
  const description = isDescriptionField(path)
  const colorField = textFieldName(path)?.toLowerCase() === 'color'
  const hexColor = colorField && /^#[0-9a-f]{6}$/i.test(value)
  const styledText = !referenceKind && !colorField && (formatted || description || isNameField(path))
  const rarity = masterValueFieldKey(path) === 'rarity'
  const multiline = description || value.includes('\n')
  const input = multiline
    ? <textarea className="master-multiline-input" aria-label={path || '/'} rows={Math.min(12, Math.max(4, value.split('\n').length + 1))} value={value} onChange={(event) => onChange(event.target.value)} />
    : <input aria-label={path || '/'} style={rarity ? { color: rarityColor(value) } : undefined} list={!compact && candidates.length ? listId : undefined} value={value} onChange={(event) => onChange(event.target.value)} />
  const [pickerOpen, setPickerOpen] = useState(false)
  const pickerOpener = useRef<HTMLButtonElement>(null)
  const dialogChoices = useMemo<MasterEntityPickerChoice[]>(() => {
    if (!compact || !candidates.length) return []
    return candidates.map((entry) => {
      const file = visualReferences ? currentReferenceFile(entry, visualReferences.files, visualReferences.referencePrefixes) : undefined
      const category = referenceKind === 'item' ? referencedItemCategory(file) : undefined
      const categoryLabel = category ? masterValueLabel('category', category).replace(/（[^）]*）$/, '') : undefined
      return {
        id: entry.value,
        name: entry.label ?? entry.value,
        category: categoryLabel,
        icon: file?.icon,
        skillId: referenceKind === 'skill' ? file?.id : undefined,
        customModelData: file?.customModelData,
        iconTexture: file?.iconTexture,
        iconModel: file?.iconModel,
        symbol: referenceSymbol(referenceKind),
        preview: file ? { file, kind: referenceKind, label: entry.label ?? entry.value, reference: entry.value } : undefined,
      }
    })
  }, [compact, candidates, referenceKind, visualReferences])
  const selectFromPicker = (nextValue: string) => {
    if (pickerOpener.current?.closest('fieldset:disabled')) return
    const entry = candidates.find(candidate => candidate.value === nextValue)
    const file = entry && visualReferences ? currentReferenceFile(entry, visualReferences.files, visualReferences.referencePrefixes) : undefined
    if (categorizedItem && file) visualReferences?.selectCategorizedItem?.(path, nextValue, file)
    else onChange(nextValue)
    setPickerOpen(false)
    requestAnimationFrame(() => pickerOpener.current?.focus())
  }
  const selection = <><ReferenceIcon file={selectedFile || undefined} kind={referenceKind} /><span className="master-reference-selection-text"><span><MinecraftText value={preview || '未設定'} /></span>{value && value !== preview && <code>{value}</code>}{referenceKind && !selected && !selectedFile && value && <small className="master-collection-unresolved-note">参照先が見つかりません</small>}</span></>
  return <div className={compact ? 'master-reference-field' : undefined}>
    {compact && (
      <div className={'master-reference-slot' + (referenceKind && !selected && !selectedFile && value ? ' unresolved' : '')}>
        {candidates.length > 0 ? (
          <MasterReferenceButton ref={pickerOpener} type="button" className="master-reference-selection"
            preview={selectedFile ? { file: selectedFile, kind: referenceKind, label: preview, reference: value } : undefined}
            aria-haspopup="dialog" aria-label={`${label}（${path}）を選択`} title={`クリックして${label}を選択`}
            onClick={(event) => { if (!event.currentTarget.closest('fieldset:disabled')) setPickerOpen(true) }}>
            {selection}
          </MasterReferenceButton>
        ) : (
          <div className="master-reference-selection" title={value}>{selection}</div>
        )}
        {selectedFile && visualReferences && (
          <button type="button" className="master-slot-open-ref" aria-label={`${path || '/'} の定義を開く`}
            title="参照先の定義を開く" onClick={() => visualReferences.openFile(selectedFile.path)}>↗</button>
        )}
      </div>
    )}
    {compact && pickerOpen && (
      <MasterEntityPicker title={`${label}を選択`} value={selected?.value ?? value} choices={dialogChoices}
        onSelect={selectFromPicker} onClose={() => { setPickerOpen(false); requestAnimationFrame(() => pickerOpener.current?.focus()) }} />
    )}
    {!compact && (colorField
      ? <div className="master-color-input">{hexColor && <span aria-hidden="true" className="master-color-swatch" style={{ backgroundColor: value }} />}{input}</div>
      : !referenceKind
        ? <FormattedField path={path} multiline={multiline} preview={formatted} display={<MinecraftText value={preview || ' '} />}
          editor={<>{input}{description && !visualReferences && <small className="master-line-guide">この欄は 1 つの文字列として保存します。詳細を行ごとに分ける場合は lore を使います。</small>}</>} />
        : input)}
    {!compact && !styledText && !colorField && preview !== value && <div className="master-value-label" aria-label={`${path || '/'} 選択中の名前`}>{preview}</div>}
    {!compact && candidates.length > 0 && <>
      <datalist id={listId}>{visibleCandidates.map((entry, index) => <option key={`${entry.value}-${index}`} value={entry.value}>{candidateIndex.label(entry)}</option>)}</datalist><small className="master-muted">参照候補 {candidates.length} 件。入力欄の補完は最大100件です。自由入力も可能です。</small>
      <details className="master-colored-candidates" open={candidatesOpen}><summary ref={candidateSummary} aria-label={`${label}（${path}）の候補を選択`} onClick={(event) => { event.preventDefault(); if (event.currentTarget.closest('fieldset:disabled')) return; focusAfterCandidatePage.current = false; setCandidatesOpen((open) => !open) }}>{label + 'の候補を選択'}</summary>{candidatesOpen && <div className="master-candidate-browser">
        <div className="master-candidate-current">選択中: {value ? <><MinecraftText value={selected?.label ?? value} /> <code>{value}</code></> : 'なし'}</div>
        <label className="master-candidate-search">候補を検索 <small>{path || '/'}</small><input ref={candidateInput} type="search" aria-label={`${path || '/'} 候補を検索`} value={candidateSearch} placeholder="ID または日本語名" onChange={(event) => { setCandidateSearch(event.target.value); setCandidatePage(0) }} onKeyDown={onCandidateSearchKey} /></label>
        <small className="master-muted">↓ / Enterで候補へ、↑↓で移動、Enterで選択。Escapeで検索欄へ戻り、もう一度押すと閉じます。</small>
        <p className="master-candidate-count" role="status">{matchingCandidates.length} 件 / 全 {candidates.length} 件{matchingCandidates.length > 0 && ` · ${currentCandidatePage + 1} / ${lastCandidatePage + 1} ページ`}</p>
        <div ref={candidateList} className="master-candidate-list">{candidatePageEntries.map((entry, index) => {
          const file = visualReferences && currentReferenceFile(entry, visualReferences.files, visualReferences.referencePrefixes)
          return <MasterReferenceButton type="button" className="master-candidate" key={entry.value} aria-current={entry.value === value ? 'true' : undefined}
            preview={{ file: file || undefined, kind: referenceKind, label: entry.label ?? entry.value, reference: entry.value }}
            onKeyDown={(event) => onCandidateKey(event, index, candidatePageEntries.length)} onClick={(event) => {
            if (event.currentTarget.matches(':disabled')) return
            if (categorizedItem && file) visualReferences?.selectCategorizedItem?.(path, entry.value, file)
            else onChange(entry.value)
          }}>
            <span className="master-candidate-identity"><MinecraftText value={entry.label ?? entry.value} /></span><code>{entry.value}</code>
          </MasterReferenceButton>
        })}{!matchingCandidates.length && <p className="master-muted">一致する候補がありません。</p>}</div>
        {lastCandidatePage > 0 && <div className="master-candidate-pages"><button type="button" className="button" disabled={currentCandidatePage === 0} onClick={(event) => { if (!event.currentTarget.matches(':disabled')) changeCandidatePage(currentCandidatePage - 1) }}>前へ</button><span>{currentCandidatePage + 1} / {lastCandidatePage + 1} ページ</span><button type="button" className="button" disabled={currentCandidatePage === lastCandidatePage} onClick={(event) => { if (!event.currentTarget.matches(':disabled')) changeCandidatePage(currentCandidatePage + 1) }}>次へ</button></div>}
      </div>}</details>
    </>}
    {compact && <details className="master-reference-id"><summary>IDを入力</summary>{input}</details>}
  </div>
}
