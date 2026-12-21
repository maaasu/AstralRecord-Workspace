import type { JsonValue } from '../types/editor'
import { masterStatusLabel } from './masterValuePresentation'
import { stripMinecraftFormatting } from '../utils/minecraft'

const fieldLabels: Record<string, string> = {
  displayName: '表示名', name: '表示名', title: '題名',
  entry: '入場地点', party: 'パーティー', challenge: '挑戦ルール', clearRewards: 'クリア報酬',
  generation: '生成設定', theme: '外観テーマ', encounter: 'モブの出現設定',
  $schema: 'スキーマ参照', schemaVersion: '定義バージョン', nodeId: 'ノードID',
  icon: 'アイコン', tags: 'タグ', pointType: '消費ポイントの種類', pointCost: '消費ポイント',
  iconMaterial: 'アイコン素材', guiIconMaterial: '転送画面のアイコン素材', itemMaterial: '設置アイテムの素材', displayBlock: '表示ブロック',
  customModelData: 'カスタムモデル番号', iconTexture: '頭部のテクスチャ', iconModel: 'モブの頭アイコン',
  drops: 'ドロップ', items: 'アイテム一覧', lootTable: '追加ドロップの報酬テーブル',
  spawnGroundMaterials: 'スポーンできる地面ブロック',
  spawnMobs: '出現するモブ', spawnGatherings: '出現するギャザリング対象',
  result: '作成結果', bundle: '開封時の設定', acceptRequirements: '受注条件', rewards: '報酬',
  requiredItems: '必要アイテム', itemId: 'アイテムID', priceGold: '価格 (Gold)',
  unlockCondition: '解放条件', classId: 'クラスID', playerLevel: 'プレイヤーレベル',
  effects: '効果', type: '種類', skillId: 'スキルID', status: 'ステータス', statusID: 'ステータスID', statusId: 'ステータスID', modifierType: '補正の種類', value: '値',
  stats: 'ステータス補正', baseStats: '初期ステータス補正', growthPerLevel: 'レベルごとの成長量',
  tag: 'タグID', role: '職業ロール', description: '説明', lore: '説明文',
  category: 'カテゴリ', rarity: 'レアリティ', slot: '装備スロット', handType: '持ち方', equipmentTag: '装備タグ',
  equipment: '装備設定', maxStack: '最大スタック数', saleValue: '売却額',
  requiredStatuses: '必要能力値', requiredLevel: '必要なプレイヤーレベル', requiredClasses: '装備に必要なクラス',
  enhance: '強化設定', enchant: 'エンチャント設定', durability: '耐久設定', transcendence: '超越設定',
  unTradeable: 'トレード禁止', unSellable: '売却禁止', setId: '装備セットID',
  structureId: '構造ID', rootNodeId: '起点ノードID', nodes: 'ノード配置', edges: '接続',
  x: 'X座標', y: 'Y座標', z: 'Z座標', from: '接続元', to: '接続先',
  implementationId: '実装ID', cooldownTicks: 'クールダウン (tick)', cooldownId: '共有クールダウンID',
  resourceType: '消費リソース種別', resourceCost: '消費量', manaCost: '副MP消費量',
  castTimeTicks: '詠唱時間 (tick)', conditionalLore: '条件付き説明文', requiredSkillId: '前提スキル',
  lines: '表示行', onCast: '発動時演出', sound: '効果音', passive: 'パッシブ設定',
  bindRequired: 'バインド必須', levels: 'レベル成長設定', cooldownTicksDelta: 'CD変化 (tick)',
  resourceCostDelta: '消費量変化', castTimeTicksDelta: '詠唱時間変化 (tick)',
  paramDeltas: 'パラメータ成長差分', statusModifiers: 'ステータス補正',
  sigilSlotsByLevel: 'レベル別シジル枠', slots: '枠数', allowedSigilIds: '装着可能シジル（旧互換）',
  sigil: 'シジル設定', equipGroupId: '装着グループID', tier: 'ティア',
  targetScope: '適用範囲', requiredTags: '必要スキルタグ', targetSkillIds: '対象スキルID',
  modifiers: 'ステータス補正', behaviors: '挙動フック',
  learnRequiredItems: '初回習得アイテム', levelUpRequiredItems: 'レベルアップ必要アイテム',
  sourceSkillId: '参照元スキル', buffId: 'バフID', params: '固有パラメータ',
}
export const masterFieldLabel = (key: string): string => Object.hasOwn(fieldLabels, key) ? fieldLabels[key] : masterStatusLabel(key)

/** Metadata may retain the raw key when no Japanese field label was declared. */
export function masterFieldTitle(key: string, title: unknown): string {
  return typeof title === 'string' && title !== key ? title : masterFieldLabel(key)
}

export function masterDisplayName(value: JsonValue | undefined): string {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return ''
  for (const key of ['displayName', 'name', 'title']) {
    const name = value[key]
    if (typeof name === 'string' && name.trim()) return name
  }
  return ''
}

export function fileNameIncludesId(path: string, id: string | null | undefined): boolean {
  if (!id) return false
  const fileName = path.split('/').at(-1) ?? path
  const stem = fileName.replace(/\.(ya?ml|json)$/i, '').replace(/^v\d+\./, '')
  return stem === id
}

export function namedMasterOption(name: string | null | undefined, id: string): string {
  return name && name !== id ? `${name} (${id})` : id
}

/** Plain text for filter choices and applied chips; preserve fallback IDs and paths verbatim. */
export function plainMasterFilterName(name: string | null | undefined, fallback: string): string {
  return stripMinecraftFormatting(name ?? '').trim() || fallback
}
