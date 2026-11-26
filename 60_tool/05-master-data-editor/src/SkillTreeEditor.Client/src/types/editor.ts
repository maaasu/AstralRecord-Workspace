export type JsonPrimitive = string | number | boolean | null
export type JsonValue = JsonPrimitive | JsonValue[] | JsonObject
export type JsonObject = { [key: string]: JsonValue | undefined }

export interface NodeMaster extends JsonObject {
  $schema: string
  schemaVersion: number
  nodeId: string
  name: string
  icon: JsonValue
  tags: string[]
  pointType: string
  pointCost: number
  unlockCondition?: JsonObject
  effects: JsonValue[]
  statusChoice?: JsonObject
}

export interface StructurePlacement extends JsonObject {
  nodeId: string
  x: number
  y: number
  z: number
}

export interface StructureEdge extends JsonObject {
  sourceNodeId: string
  targetNodeId: string
}

export interface StructureDocument extends JsonObject {
  $schema: string
  schemaVersion: number
  structureId: string
  name: string
  rootNodeId: string
  nodes: StructurePlacement[]
  edges: StructureEdge[]
}

export interface StoredDocument<T extends JsonObject> {
  fileName: string
  content: T
  revision: string
}

export interface VersionedDocument<T> {
  content: T
  revision: string
}

export interface SchemaSummary {
  fileName: string
  id?: string
  title?: string
  entityKind: 'node' | 'structure' | 'generic'
  version?: number | null
  isDefault: boolean
}

export interface LoadedSchema {
  summary: SchemaSummary
  content: JsonObject
}

export interface ValidationIssue {
  code: string
  message: string
  severity: 'error' | 'warning'
  file?: string
  path?: string
}

export interface ValidationReport {
  isValid: boolean
  issues: ValidationIssue[]
}

export interface PluginSkillTreeSettings {
  worldName: string
  structureId: string
  centerX: number
  centerY: number
  centerZ: number
}

export interface ClassMasterSummary {
  id: string
  name: string
  parentClassIds: string[]
}

export interface SkillMasterSummary {
  id: string
  name: string
  type: string
}

export interface FieldSuggestion {
  value: string
  label: string
  description?: string
}

export type FieldSuggestionValue = string | FieldSuggestion

export interface EditorMetadata {
  workspaceRoot: string
  nodesPath: string
  structuresPath: string
  schemasPath: string
  nodeIdSequencePath: string
  skillsPath: string
  statusCatalogPath: string
  tagCatalogPath: string
  pluginConfigPath: string
  backupPath: string
  minecraftIconCachePath: string
}
