import { request } from './editorApi'
import type {
  PerfAiSummaryResponse,
  PerfProfileDetailResponse,
  PerfProfileListResponse,
  PerfSectionRankingResponse,
  PerfSpikeDetailResponse,
  PerfSpikeListResponse,
  PerfTimelineResponse,
  TelemetryBuildMetaResponse,
  TelemetryChallengesResponse,
  TelemetryChatContextResponse,
  TelemetryChatSearchResponse,
  TelemetryConfigResponse,
  TelemetryGlobalFilter,
  TelemetryOverviewResponse,
  TelemetryPerfRange,
  TelemetryPlayerDossierResponse,
  TelemetryPlayersResponse,
  TelemetrySameIpResponse,
  TelemetrySkillBalanceResponse,
  TelemetrySkillDetailResponse,
  TelemetrySourceConfigItem,
  TelemetrySyncResponse,
  TelemetryTradesResponse,
} from '../types/telemetry'

function buildQuery(params: Record<string, string | number | boolean | undefined | null>): string {
  const sp = new URLSearchParams()
  for (const [k, v] of Object.entries(params)) {
    if (v === undefined || v === null || v === '') continue
    sp.set(k, String(v))
  }
  const qs = sp.toString()
  return qs ? `?${qs}` : ''
}

function baseParams(filter: TelemetryGlobalFilter) {
  return {
    sourceId: filter.sourceId && filter.sourceId !== 'ALL' ? filter.sourceId : undefined,
    from: filter.from || undefined,
    to: filter.to || undefined,
    masterRev: filter.masterRev && filter.masterRev !== 'ALL' ? filter.masterRev : undefined,
    excludeAdmin: filter.excludeAdmin,
    excludeDummy: filter.excludeDummy,
  }
}

function perfParams(range: TelemetryPerfRange) {
  return {
    sourceId: range.sourceId && range.sourceId !== 'ALL' ? range.sourceId : undefined,
    from: range.from || undefined,
    to: range.to || undefined,
  }
}

export const telemetryApi = {
  getConfig: () => request<TelemetryConfigResponse>('/api/telemetry/config', { cache: 'no-store' }),

  saveConfig: (sources: TelemetrySourceConfigItem[]) =>
    request<TelemetryConfigResponse>('/api/telemetry/config', {
      method: 'PUT',
      body: JSON.stringify({ sources }),
    }),

  sync: (rebuild = false) =>
    request<TelemetrySyncResponse>(`/api/telemetry/sync${buildQuery({ rebuild })}`, {
      method: 'POST',
    }),

  getOverview: (filter: TelemetryGlobalFilter) =>
    request<TelemetryOverviewResponse>(`/api/telemetry/overview${buildQuery(baseParams(filter))}`),

  getSkillBalance: (
    filter: TelemetryGlobalFilter,
    extra: {
      mobId?: string
      classId?: string
      contextType?: string
      maxLevelDiff?: number
      minSamples?: number
      partyBucket?: string
      baseRev?: string
      compareRev?: string
    } = {},
  ) =>
    request<TelemetrySkillBalanceResponse>(
      `/api/telemetry/balance/skills${buildQuery({ ...baseParams(filter), ...extra })}`,
    ),

  getSkillDetail: (
    filter: TelemetryGlobalFilter,
    skillId: string,
    extra: { classId?: string; mobId?: string } = {},
  ) =>
    request<TelemetrySkillDetailResponse>(
      `/api/telemetry/balance/skills/${encodeURIComponent(skillId)}${buildQuery({ ...baseParams(filter), ...extra })}`,
    ),

  getBuildMeta: (
    filter: TelemetryGlobalFilter,
    extra: { challengeId?: string; mobId?: string; classId?: string } = {},
  ) =>
    request<TelemetryBuildMetaResponse>(
      `/api/telemetry/balance/meta${buildQuery({ ...baseParams(filter), ...extra })}`,
    ),

  searchChat: (
    filter: TelemetryGlobalFilter,
    extra: { q?: string; channel?: string; roomId?: string; page?: number; pageSize?: number } = {},
  ) =>
    request<TelemetryChatSearchResponse>(
      `/api/telemetry/chat${buildQuery({
        sourceId: filter.sourceId && filter.sourceId !== 'ALL' ? filter.sourceId : undefined,
        from: filter.from || undefined,
        to: filter.to || undefined,
        ...extra,
      })}`,
    ),

  getChatContext: (rowId: number, radius = 30) =>
    request<TelemetryChatContextResponse>(`/api/telemetry/chat/${rowId}/context${buildQuery({ radius })}`),

  getChallenges: (
    filter: TelemetryGlobalFilter,
    extra: { challengeId?: string; challengeType?: string; outcome?: string; page?: number; pageSize?: number } = {},
  ) =>
    request<TelemetryChallengesResponse>(
      `/api/telemetry/challenges${buildQuery({ ...baseParams(filter), ...extra })}`,
    ),

  getPlayers: (filter: TelemetryGlobalFilter, extra: { q?: string; limit?: number } = {}) =>
    request<TelemetryPlayersResponse>(
      `/api/telemetry/players${buildQuery({
        sourceId: filter.sourceId && filter.sourceId !== 'ALL' ? filter.sourceId : undefined,
        from: filter.from || undefined,
        to: filter.to || undefined,
        excludeAdmin: filter.excludeAdmin,
        ...extra,
      })}`,
    ),

  getPlayerDossier: (filter: TelemetryGlobalFilter, accountId: string) =>
    request<TelemetryPlayerDossierResponse>(
      `/api/telemetry/players/${encodeURIComponent(accountId)}${buildQuery({
        sourceId: filter.sourceId && filter.sourceId !== 'ALL' ? filter.sourceId : undefined,
        from: filter.from || undefined,
        to: filter.to || undefined,
        excludeAdmin: filter.excludeAdmin,
      })}`,
    ),

  getTrades: (
    filter: TelemetryGlobalFilter,
    extra: { q?: string; minGold?: number; sort?: string; page?: number; pageSize?: number } = {},
  ) =>
    request<TelemetryTradesResponse>(
      `/api/telemetry/trades${buildQuery({
        sourceId: filter.sourceId && filter.sourceId !== 'ALL' ? filter.sourceId : undefined,
        from: filter.from || undefined,
        to: filter.to || undefined,
        ...extra,
      })}`,
    ),

  getSameIp: (filter: TelemetryGlobalFilter) =>
    request<TelemetrySameIpResponse>(
      `/api/telemetry/same-ip${buildQuery({
        sourceId: filter.sourceId && filter.sourceId !== 'ALL' ? filter.sourceId : undefined,
        from: filter.from || undefined,
        to: filter.to || undefined,
      })}`,
    ),

  getPerfTimeline: (range: TelemetryPerfRange) =>
    request<PerfTimelineResponse>(`/api/telemetry/perf/timeline${buildQuery(perfParams(range))}`),

  getPerfSections: (range: TelemetryPerfRange, extra: { kind?: string; q?: string; limit?: number } = {}) =>
    request<PerfSectionRankingResponse>(`/api/telemetry/perf/sections${buildQuery({ ...perfParams(range), ...extra })}`),

  getPerfSpikes: (range: TelemetryPerfRange, extra: { sort?: 'time' | 'tick'; limit?: number } = {}) =>
    request<PerfSpikeListResponse>(`/api/telemetry/perf/spikes${buildQuery({ ...perfParams(range), ...extra })}`),

  getPerfSpikeDetail: (id: number) =>
    request<PerfSpikeDetailResponse>(`/api/telemetry/perf/spikes/${id}`),

  getPerfProfiles: (range: TelemetryPerfRange, extra: { limit?: number } = {}) =>
    request<PerfProfileListResponse>(`/api/telemetry/perf/profiles${buildQuery({ ...perfParams(range), ...extra })}`),

  getPerfProfile: (sourceId: string, profileId: string) =>
    request<PerfProfileDetailResponse>(
      `/api/telemetry/perf/profiles/${encodeURIComponent(profileId)}${buildQuery({ sourceId: sourceId !== 'ALL' ? sourceId : undefined })}`,
    ),

  getPerfAiSummary: (range: TelemetryPerfRange) =>
    request<PerfAiSummaryResponse>(`/api/telemetry/perf/ai-summary${buildQuery(perfParams(range))}`),
}

interface WebView2Bridge {
  postMessage: (message: unknown) => void
  addEventListener?: (type: 'message', listener: (event: { data: unknown }) => void) => void
  removeEventListener?: (type: 'message', listener: (event: { data: unknown }) => void) => void
}

export function canUseDesktopFolderPicker(): boolean {
  const webview = (window as Window & { chrome?: { webview?: WebView2Bridge } }).chrome?.webview
  return Boolean(webview?.postMessage && webview?.addEventListener)
}

export function pickDesktopFolder(
  title: string,
  initialDirectory?: string,
  options?: { signal?: AbortSignal; timeoutMs?: number },
): Promise<string | null> {
  const webview = (window as Window & { chrome?: { webview?: WebView2Bridge } }).chrome?.webview
  if (!webview?.postMessage || !webview.addEventListener || !webview.removeEventListener) {
    return Promise.resolve(null)
  }
  const signal = options?.signal
  if (signal?.aborted) {
    return Promise.resolve(null)
  }
  const timeoutMs = options?.timeoutMs ?? 120_000
  const requestId = `folder-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
  return new Promise<string | null>((resolve) => {
    let settled = false
    let timer: ReturnType<typeof setTimeout> | undefined

    const finish = (value: string | null) => {
      if (settled) return
      settled = true
      if (timer !== undefined) clearTimeout(timer)
      webview.removeEventListener?.('message', handler)
      signal?.removeEventListener('abort', onAbort)
      resolve(value)
    }

    const onAbort = () => finish(null)

    const handler = (event: { data: unknown }) => {
      let data = event.data
      if (typeof data === 'string') {
        try {
          data = JSON.parse(data)
        } catch {
          return
        }
      }
      if (
        typeof data === 'object' &&
        data !== null &&
        'type' in data &&
        (data as { type: unknown }).type === 'folder-selected' &&
        'requestId' in data &&
        (data as { requestId: unknown }).requestId === requestId
      ) {
        const path = (data as { path?: unknown }).path
        finish(typeof path === 'string' && path.trim() ? path : null)
      }
    }

    if (timeoutMs > 0) {
      timer = setTimeout(() => finish(null), timeoutMs)
    }
    signal?.addEventListener('abort', onAbort, { once: true })
    webview.addEventListener?.('message', handler)
    try {
      webview.postMessage({ type: 'select-folder', requestId, title, initialDirectory: initialDirectory || undefined })
    } catch {
      finish(null)
    }
  })
}
