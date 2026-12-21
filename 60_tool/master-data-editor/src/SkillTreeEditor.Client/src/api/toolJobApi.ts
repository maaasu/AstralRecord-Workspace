import { ApiError, request } from './editorApi'

export type ToolId = 'minestom' | '02' | '03' | 'api-resourcepack-dev' | '05' | '06' | '09' | '12' | '16'
export type ToolJobId = ToolId | 'world-map'
export type ToolPage = ToolId | 'history'
export type NetworkTarget = 'All' | 'Lobby' | 'Proxy' | 'Extension'
export type NetworkMode = 'BuildOnly' | 'Deploy'
export type MaintenanceSeedMode = 'Config' | 'Enable' | 'Disable'
export type MaintenanceWorkflowMode = 'Full' | 'DeployOnly'
export type RecoveryMode = 'Auto' | 'Restart' | 'Restore'
export type MinestomUpdateMode = 'Update' | 'KeepStopped' | 'BuildOnly' | 'RecoverOnly'
export type ReleaseKind = 'Api' | 'Minestom' | 'Filebase' | 'World' | 'Web'
export interface ReleaseCandidate {
  kind: ReleaseKind
  releaseId: string
  createdAtUtc: string
  commit: string
  confirmedAtUtc: string
  deployedAtUtc: string
  legacy?: boolean
}
export type ToolSettings =
  | { toolId: 'minestom'; minestomUpdateMode: MinestomUpdateMode; skipCompanionSync?: boolean }
  | { toolId: '02' }
  | { toolId: '03'; serverAlreadyRunning: boolean; recovery: Exclude<RecoveryMode, 'Restore'> }
  | { toolId: '05' }
  | { toolId: 'api-resourcepack-dev'; runMinestomAfter05: boolean }
  | { toolId: '06'; webMode: 'BuildOnly' | 'Deploy' }
  | { toolId: '09'; architectMode: 'BuildOnly' | 'Deploy' }
  | { toolId: '12'; networkTarget: NetworkTarget; networkMode: NetworkMode; skipTests: boolean }
  | { toolId: '16'; seedMasterData: MaintenanceSeedMode; workflowMode: MaintenanceWorkflowMode; recovery: RecoveryMode }

export type DirectToolSettings =
  | Exclude<ToolSettings, { toolId: 'api-resourcepack-dev' | '05' | '06' | '09' | '12' | '16' }>
  | { toolId: '12'; networkTarget: NetworkTarget; networkMode: 'BuildOnly'; skipTests: boolean }

export interface MaintenanceDistributionSelection {
  distributionSelection: string[]
  distributionConfigurationDigest: string
}

export type ToolPlanSettings =
  | Exclude<ToolSettings, { toolId: '05' | '16' }>
  | { toolId: '05'; apiReleaseId: string }
  | ({ toolId: '16'; seedMasterData: MaintenanceSeedMode; workflowMode: MaintenanceWorkflowMode; recovery: RecoveryMode } & MaintenanceDistributionSelection & { minestomReleaseId?: string; filebaseReleaseId?: string; worldReleaseId?: string })
  | { toolId: 'world-map'; worldId: string }

export interface MaintenanceDistributionOption {
  id: string
  kind: 'Runtime' | 'Scripts' | 'Data' | 'World' | 'PlacementSync'
  label: string
  source: string
  destination: string
}

export interface MaintenanceDistributionOptions {
  configurationDigest: string
  options: MaintenanceDistributionOption[]
  savedSelection?: string[] | null
  defaultSeedMasterData?: boolean
  savedSeedMasterData?: MaintenanceSeedMode | null
  savedWorkflowMode?: MaintenanceWorkflowMode | null
}

export interface ToolCapabilities {
  enabled: boolean
  reason: string | null
  workspaceRoot: string
  workspaceBranch?: string | null
  activeRunId: string | null
}

export interface ToolPlan {
  id: string
  toolId: ToolJobId
  worldId?: string
  workspaceRoot: string
  configurationPath: string | null
  filebaseSource: string | null
  workspaceMismatch: boolean
  canRun: boolean
  warnings: string[]
  summary: string[]
  paths: { label: string; source: string; destination: string }[]
  confirmations: { id: string; label: string }[]
  expiresAtUtc: string
}

export type ToolRunStatus = 'starting' | 'running' | 'waitingForInput' | 'succeeded' | 'failed' | 'interrupted'

export interface ToolRun {
  id: string
  toolId: ToolJobId
  plan: ToolPlan
  status: ToolRunStatus
  startedAtUtc: string
  finishedAtUtc: string | null
  exitCode: number | null
  logPath?: string | null
  prompt: { id: string; message: string; choices: { value: string; label: string }[] } | null
}

export interface ToolLogLine {
  sequence: number
  stream: 'output' | 'error'
  text: string
}

export const isRunning = (run: ToolRun) => run.status === 'starting' || run.status === 'running' || run.status === 'waitingForInput'

// 実行開始前にサーバーが計画だけを失効させた場合に限り、再取得できる。
export function stalePlanReason(error: unknown): string | undefined {
  if (!(error instanceof ApiError) || error.status !== 409) return
  const payload = error.payload
  if (!payload || typeof payload !== 'object' || !('code' in payload) || payload.code !== 'tool_plan_stale') return
  return 'detail' in payload && typeof payload.detail === 'string' && payload.detail.trim() ? payload.detail : error.message
}

const base = '/api/tool-jobs'
const runUrl = (id: string) => `${base}/runs/${encodeURIComponent(id)}`
const post = (body: unknown): RequestInit => ({
  method: 'POST',
  body: JSON.stringify(body),
})

export const toolJobApi = {
  releases: (signal?: AbortSignal) => request<ReleaseCandidate[]>(`${base}/releases`, { signal, cache: 'no-store' }),
  captureWorld: () => request<ReleaseCandidate[]>(`${base}/releases/world`, post({})),
  confirmRelease: (kind: ReleaseKind, releaseId: string) => request<ReleaseCandidate[]>(`${base}/releases/confirm`, post({ kind, releaseId })),
  capabilities: () => request<ToolCapabilities>(`${base}/capabilities`),
  maintenanceOptions: (signal: AbortSignal) => request<MaintenanceDistributionOptions>(`${base}/maintenance-options`, { signal, cache: 'no-store' }),
  plan: (settings: ToolPlanSettings) => request<ToolPlan>(`${base}/plans`, post(settings)),
  start: (planId: string, confirmations: string[]) => request<ToolRun>(`${base}/runs`, post({ planId, confirmations })),
  startDirect: (requestId: string, settings: DirectToolSettings) =>
    request<ToolRun>(`${base}/runs/direct`, post({ requestId, settings })),
  runs: (signal?: AbortSignal) => request<ToolRun[]>(`${base}/runs`, { signal }),
  run: (id: string, signal: AbortSignal) => request<ToolRun>(runUrl(id), { signal }),
  logs: (id: string, after: number, signal?: AbortSignal) =>
    request<{ lines: ToolLogLine[]; next: number }>(`${runUrl(id)}/logs?after=${after}`, { signal }),
  input: (id: string, promptId: string, value: string) => request<void>(`${runUrl(id)}/input`, post({ promptId, value })),
}
