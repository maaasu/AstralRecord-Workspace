import { useEffect, useMemo, useRef, useState } from 'react'
import { telemetryApi } from '../../api/telemetryApi'
import { PerfFlameGraph } from './PerfFlameGraph'
import type {
  PerfHotspotDto,
  PerfProfileDetailResponse,
  PerfProfileListResponse,
  PerfSectionRankingResponse,
  PerfSectionRowDto,
  PerfSpikeDetailResponse,
  PerfSpikeListItemDto,
  PerfSpikeListResponse,
  PerfTimelinePointDto,
  PerfTimelineResponse,
  TelemetryGlobalFilter,
  TelemetryPerfRange,
  TelemetrySourceStatusDto,
} from '../../types/telemetry'

interface TelemetryPerfTabProps {
  filter: TelemetryGlobalFilter
  syncToken: number
  sources: TelemetrySourceStatusDto[]
}

type KindFilter = 'all' | 'tick' | 'async'
type SectionSortKey = 'name' | 'kind' | 'calls' | 'totalMs' | 'avgMs' | 'p95Ms' | 'maxMs' | 'sharePct' | 'peakMinuteMs'
type HotspotView = 'appSelf' | 'appTotal' | 'self' | 'total' | 'threads'

const TICK_BUDGET_MS = 50

function errorText(err: unknown): string {
  return err instanceof Error ? err.message : String(err)
}

/** UTC ISO 文字列を JST の `MM/DD HH:mm(:ss)` 表記にする。 */
function formatJst(iso: string | null | undefined, withSeconds = false): string {
  if (!iso) return '-'
  const ms = Date.parse(iso)
  if (Number.isNaN(ms)) return iso
  const jst = new Date(ms + 9 * 60 * 60 * 1000).toISOString()
  return `${jst.slice(5, 7)}/${jst.slice(8, 10)} ${jst.slice(11, withSeconds ? 19 : 16)}`
}

function fmt(v: number | null | undefined, digits = 1): string {
  if (v === null || v === undefined || !Number.isFinite(v)) return '-'
  return v.toLocaleString(undefined, { maximumFractionDigits: digits, minimumFractionDigits: 0 })
}

async function copyToClipboard(text: string): Promise<void> {
  if (navigator.clipboard?.writeText) {
    await navigator.clipboard.writeText(text)
    return
  }
  const area = document.createElement('textarea')
  area.value = text
  area.style.position = 'fixed'
  area.style.opacity = '0'
  document.body.appendChild(area)
  area.select()
  try {
    document.execCommand('copy')
  } finally {
    document.body.removeChild(area)
  }
}

function MsptChart({ points, spikes, bucketMinutes }: { points: PerfTimelinePointDto[]; spikes: PerfSpikeListItemDto[]; bucketMinutes: number }) {
  if (points.length === 0) return <div className="telemetry-empty">tick_minute の記録がありません。</div>
  const w = 760
  const h = 220
  const padL = 40
  const padR = 14
  const padT = 18
  const padB = 26
  const times = points.map((p) => Date.parse(p.timestampUtc))
  const tMin = Math.min(...times)
  const tMax = Math.max(...times)
  const span = Math.max(1, tMax - tMin)
  const p95Max = Math.max(...points.map((p) => p.msptP95))
  const maxMax = Math.max(...points.map((p) => p.msptMax))
  const yMax = Math.max(60, Math.min(maxMax, Math.max(p95Max * 2, 60)) * 1.05)
  const clipped = maxMax > yMax
  const xAt = (t: number) => (points.length === 1 ? (w - padL - padR) / 2 + padL : padL + ((t - tMin) / span) * (w - padL - padR))
  const yAt = (v: number) => padT + (h - padT - padB) * (1 - Math.min(v, yMax) / yMax)
  const line = (sel: (p: PerfTimelinePointDto) => number) => points.map((p, i) => `${xAt(times[i])},${yAt(sel(p))}`).join(' ')
  const labelEvery = Math.max(1, Math.floor(points.length / 6))
  const singleLabel = points.length === 1 || tMin === tMax
  const labelIndices: number[] = []
  if (singleLabel) {
    labelIndices.push(0)
  } else {
    const labelW = 66
    const gap = 10
    const lastIdx = points.length - 1
    const lastLeft = xAt(times[lastIdx]) - labelW
    labelIndices.push(0)
    let prevRight = xAt(times[0]) + labelW
    for (let i = labelEvery; i < lastIdx; i += labelEvery) {
      const x = xAt(times[i])
      if (x - labelW / 2 >= prevRight + gap && x + labelW / 2 <= lastLeft - gap) {
        labelIndices.push(i)
        prevRight = x + labelW / 2
      }
    }
    labelIndices.push(lastIdx)
  }
  const gridValues = [0, TICK_BUDGET_MS / 2, TICK_BUDGET_MS, yMax > 100 ? 100 : null].filter((v): v is number => v !== null && v <= yMax)

  return (
    <svg viewBox={`0 0 ${w} ${h}`} className="telemetry-svg-chart perf-chart" role="img" aria-label="MSPT推移グラフ">
      {gridValues.map((v) => (
        <g key={v}>
          <line x1={padL} x2={w - padR} y1={yAt(v)} y2={yAt(v)} stroke={v === TICK_BUDGET_MS ? '#e06c75' : '#2c323b'} strokeDasharray={v === TICK_BUDGET_MS ? '6 4' : undefined} />
          <text x={padL - 4} y={yAt(v) + 3} textAnchor="end" fill={v === TICK_BUDGET_MS ? '#e06c75' : '#8e98a8'} fontSize={10}>{v}</text>
        </g>
      ))}
      <line x1={padL} y1={h - padB} x2={w - padR} y2={h - padB} stroke="#3c4350" />
      {spikes.map((s) => {
        const t = Date.parse(s.timestampUtc)
        if (Number.isNaN(t) || t < tMin - bucketMinutes * 60000 || t > tMax) return null
        return (
          <line key={s.id} x1={xAt(Math.max(t, tMin))} x2={xAt(Math.max(t, tMin))} y1={padT} y2={padT + 8} stroke="#e5c07b" strokeWidth={2}>
            <title>{`スパイク ${formatJst(s.timestampUtc, true)}: ${fmt(s.tickMs)}ms`}</title>
          </line>
        )
      })}
      <polyline fill="none" stroke="#e06c75" strokeOpacity={0.55} strokeWidth={1} points={line((p) => p.msptMax)} />
      <polyline fill="none" stroke="#e5c07b" strokeWidth={1.5} points={line((p) => p.msptP95)} />
      <polyline fill="none" stroke="#4f94f0" strokeWidth={2} points={line((p) => p.msptAvg)} />
      {points.map((p, i) => (
        <rect
          key={p.timestampUtc}
          x={xAt(times[i]) - 2}
          y={padT}
          width={4}
          height={h - padT - padB}
          fill="transparent"
        >
          <title>{`${formatJst(p.timestampUtc)}（${p.minutes}分）\n平均 ${fmt(p.msptAvg, 2)}ms / p95 ${fmt(p.msptP95, 2)}ms / 最大 ${fmt(p.msptMax, 2)}ms\nTPS ${fmt(p.tps, 2)} / プレイヤー ${p.players} / エンティティ ${p.entities} / ヒープ ${fmt(p.heapUsedMb, 0)}MB / GC ${fmt(p.gcMs, 0)}ms`}</title>
        </rect>
      ))}
      {labelIndices.map((i) => {
        const p = points[i]
        const anchor = singleLabel ? 'middle' : i === 0 ? 'start' : i === points.length - 1 ? 'end' : 'middle'
        return (
          <text key={`l-${p.timestampUtc}`} x={xAt(times[i])} y={h - 8} textAnchor={anchor} fill="#8e98a8" fontSize={10}>
            {formatJst(p.timestampUtc)}
          </text>
        )
      })}
      <text x={padL + 6} y={padT - 5} fill="#4f94f0" fontSize={10.5}>― 平均</text>
      <text x={padL + 52} y={padT - 5} fill="#e5c07b" fontSize={10.5}>― p95</text>
      <text x={padL + 96} y={padT - 5} fill="#e06c75" fontSize={10.5}>― 最大{clipped ? `（${fmt(maxMax)}ms まで・上端で切り詰め）` : ''}</text>
      <text x={w - padR} y={padT - 5} textAnchor="end" fill="#8e98a8" fontSize={10}>ms / {bucketMinutes}分単位・▮ スパイク</text>
    </svg>
  )
}

function LoadChart({ points }: { points: PerfTimelinePointDto[] }) {
  if (points.length === 0) return null
  const w = 760
  const h = 120
  const padL = 40
  const padR = 14
  const padT = 14
  const padB = 18
  const times = points.map((p) => Date.parse(p.timestampUtc))
  const tMin = Math.min(...times)
  const span = Math.max(1, Math.max(...times) - tMin)
  const maxPlayers = Math.max(1, ...points.map((p) => p.players))
  const maxEntities = Math.max(1, ...points.map((p) => p.entities))
  const xAt = (t: number) => (points.length === 1 ? (w - padL - padR) / 2 + padL : padL + ((t - tMin) / span) * (w - padL - padR))
  const yAt = (ratio: number) => padT + (h - padT - padB) * (1 - Math.min(1, Math.max(0, ratio)))
  const line = (sel: (p: PerfTimelinePointDto) => number) => points.map((p, i) => `${xAt(times[i])},${yAt(sel(p))}`).join(' ')
  return (
    <svg viewBox={`0 0 ${w} ${h}`} className="telemetry-svg-chart perf-chart-small" role="img" aria-label="負荷要因グラフ">
      <line x1={padL} y1={h - padB} x2={w - padR} y2={h - padB} stroke="#3c4350" />
      <polyline fill="none" stroke="#98c379" strokeWidth={1.5} points={line((p) => p.players / maxPlayers)} />
      <polyline fill="none" stroke="#56b6c2" strokeWidth={1.5} strokeDasharray="5 3" points={line((p) => p.entities / maxEntities)} />
      <polyline fill="none" stroke="#c678dd" strokeWidth={1.5} points={line((p) => (p.heapMaxMb > 0 ? p.heapUsedMb / p.heapMaxMb : 0))} />
      <text x={padL + 6} y={padT - 2} fill="#98c379" fontSize={10.5}>― プレイヤー (最大 {maxPlayers})</text>
      <text x={padL + 150} y={padT - 2} fill="#56b6c2" fontSize={10.5}>-- エンティティ (最大 {maxEntities.toLocaleString()})</text>
      <text x={padL + 320} y={padT - 2} fill="#c678dd" fontSize={10.5}>― ヒープ使用率</text>
    </svg>
  )
}

function HotspotTable({ rows }: { rows: PerfHotspotDto[] }) {
  if (rows.length === 0) return <div className="telemetry-empty">該当なし</div>
  const max = Math.max(...rows.map((r) => r.pct), 1)
  return (
    <table className="telemetry-matrix perf-table">
      <thead>
        <tr><th>#</th><th>フレーム</th><th>samples</th><th>%</th></tr>
      </thead>
      <tbody>
        {rows.map((r, i) => (
          <tr key={`${r.frame}-${i}`}>
            <td className="telemetry-num">{i + 1}</td>
            <td className="perf-frame-cell"><code title={r.frame}>{r.frame}</code></td>
            <td className="telemetry-num">{r.samples.toLocaleString()}</td>
            <td className="perf-pct-cell">
              <div className="telemetry-bar-track"><div className="telemetry-bar-fill" style={{ width: `${(r.pct / max) * 100}%` }} /></div>
              <span>{fmt(r.pct, 2)}</span>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

export function TelemetryPerfTab({ filter, syncToken, sources }: TelemetryPerfTabProps) {
  const [localSource, setLocalSource] = useState<string | null>(null)
  const effectiveSource = filter.sourceId !== 'ALL'
    ? filter.sourceId
    : localSource && sources.some((s) => s.id === localSource) ? localSource : sources[0]?.id ?? ''
  const range: TelemetryPerfRange = useMemo(
    () => ({ sourceId: effectiveSource, from: filter.from, to: filter.to }),
    [effectiveSource, filter.from, filter.to],
  )

  const [timeline, setTimeline] = useState<PerfTimelineResponse>()
  const [sections, setSections] = useState<PerfSectionRankingResponse>()
  const [spikes, setSpikes] = useState<PerfSpikeListResponse>()
  const [profiles, setProfiles] = useState<PerfProfileListResponse>()
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')

  const [kindFilter, setKindFilter] = useState<KindFilter>('all')
  const [sectionQuery, setSectionQuery] = useState('')
  const [sortKey, setSortKey] = useState<SectionSortKey>('totalMs')
  const [sortDesc, setSortDesc] = useState(true)
  const [spikeSort, setSpikeSort] = useState<'time' | 'tick'>('time')

  const [selectedSpikeId, setSelectedSpikeId] = useState<number | null>(null)
  const [spikeDetail, setSpikeDetail] = useState<PerfSpikeDetailResponse>()
  const [selectedProfileId, setSelectedProfileId] = useState<string | null>(null)
  const [profile, setProfile] = useState<PerfProfileDetailResponse>()
  const [profileLoading, setProfileLoading] = useState(false)
  const [profileError, setProfileError] = useState('')
  const [hotspotView, setHotspotView] = useState<HotspotView>('appSelf')
  const [copyStatus, setCopyStatus] = useState('')
  const profileCardRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    setSelectedSpikeId(null)
    setSpikeDetail(undefined)
    setSelectedProfileId(null)
    setProfile(undefined)
    setProfileError('')
    setCopyStatus('')
  }, [range.sourceId, range.from, range.to])

  useEffect(() => {
    if (!range.sourceId) return
    let live = true
    setLoading(true)
    setError('')
    void Promise.all([
      telemetryApi.getPerfTimeline(range),
      telemetryApi.getPerfSections(range, { limit: 500 }),
      telemetryApi.getPerfProfiles(range, { limit: 200 }),
    ])
      .then(([tl, sec, prof]) => {
        if (!live) return
        setTimeline(tl)
        setSections(sec)
        setProfiles(prof)
      })
      .catch((err) => { if (live) setError(errorText(err)) })
      .finally(() => { if (live) setLoading(false) })
    return () => { live = false }
  }, [range, syncToken])

  useEffect(() => {
    if (!range.sourceId) return
    let live = true
    void telemetryApi
      .getPerfSpikes(range, { sort: spikeSort, limit: 300 })
      .then((res) => { if (live) setSpikes(res) })
      .catch((err) => { if (live) setError(errorText(err)) })
    return () => { live = false }
  }, [range, syncToken, spikeSort])

  useEffect(() => {
    if (selectedSpikeId === null) { setSpikeDetail(undefined); return }
    let live = true
    void telemetryApi
      .getPerfSpikeDetail(selectedSpikeId)
      .then((res) => { if (live) setSpikeDetail(res) })
      .catch((err) => { if (live) setError(errorText(err)) })
    return () => { live = false }
  }, [selectedSpikeId])

  useEffect(() => {
    if (!selectedProfileId || !range.sourceId) { setProfile(undefined); return }
    let live = true
    setProfileLoading(true)
    setProfileError('')
    setProfile(undefined)
    void telemetryApi
      .getPerfProfile(range.sourceId, selectedProfileId)
      .then((res) => { if (live) setProfile(res) })
      .catch((err) => { if (live) setProfileError(errorText(err)) })
      .finally(() => { if (live) setProfileLoading(false) })
    return () => { live = false }
  }, [selectedProfileId, range.sourceId])

  const sectionRows = useMemo(() => {
    const q = sectionQuery.trim().toLowerCase()
    const rows = (sections?.rows ?? []).filter((r) =>
      (kindFilter === 'all' || r.kind === kindFilter) && (!q || r.name.toLowerCase().includes(q)))
    const dir = sortDesc ? -1 : 1
    return [...rows].sort((a, b) => {
      const av = a[sortKey]
      const bv = b[sortKey]
      if (typeof av === 'string' || typeof bv === 'string') return String(av).localeCompare(String(bv)) * dir
      return ((av ?? -1) - (bv ?? -1)) * dir
    })
  }, [sections, kindFilter, sectionQuery, sortKey, sortDesc])

  const toggleSort = (key: SectionSortKey) => {
    if (sortKey === key) setSortDesc((d) => !d)
    else { setSortKey(key); setSortDesc(key !== 'name' && key !== 'kind') }
  }

  const openProfile = (profileId: string) => {
    setSelectedProfileId(profileId)
    profileCardRef.current?.scrollIntoView?.({ behavior: 'smooth', block: 'start' })
  }

  const copyAiSummary = async () => {
    setCopyStatus('要約を作成しています…')
    try {
      const res = await telemetryApi.getPerfAiSummary(range)
      await copyToClipboard(res.markdown)
      setCopyStatus(`AI用の要約をコピーしました（${(res.bytes / 1024).toFixed(1)} KB）`)
    } catch (err) {
      setCopyStatus(`コピーに失敗しました: ${errorText(err)}`)
    }
  }

  if (sources.length === 0) return <div className="telemetry-empty">参照元が設定されていません。</div>

  const summary = timeline?.summary
  const sortMark = (key: SectionSortKey) => (sortKey === key ? (sortDesc ? ' ▼' : ' ▲') : '')
  const sectionHeaders: [SectionSortKey, string][] = [
    ['name', '区間'],
    ['kind', '種別'],
    ['totalMs', '合計ms'],
    ['sharePct', 'tick占有%'],
    ['avgMs', '平均ms'],
    ['p95Ms', 'p95ms'],
    ['maxMs', '最大ms'],
    ['peakMinuteMs', '最大分ms'],
    ['calls', '呼出数'],
  ]
  const maxTotal = Math.max(1, ...sectionRows.map((r: PerfSectionRowDto) => r.totalMs))
  const hotspotRows = profile
    ? hotspotView === 'appSelf' ? profile.appHotspots.self
      : hotspotView === 'appTotal' ? profile.appHotspots.total
        : hotspotView === 'self' ? profile.hotspots.self
          : hotspotView === 'total' ? profile.hotspots.total : []
    : []

  return (
    <div className="perf-tab">
      <div className="telemetry-subbar">
        {filter.sourceId === 'ALL' ? (
          <label>
            対象サーバー
            <select aria-label="パフォーマンス対象サーバー" value={effectiveSource} onChange={(e) => setLocalSource(e.target.value)}>
              {sources.map((s) => <option key={s.id} value={s.id}>{s.label}</option>)}
            </select>
          </label>
        ) : (
          <span>対象サーバー: <strong>{sources.find((s) => s.id === effectiveSource)?.label ?? effectiveSource}</strong></span>
        )}
        <span className="telemetry-toolbar-spacer" />
        {copyStatus && <span className="perf-copy-status" role="status">{copyStatus}</span>}
        <button type="button" className="button button-primary" disabled={!range.sourceId} onClick={() => void copyAiSummary()}>
          AI用にコピー
        </button>
      </div>

      {error && <div className="telemetry-status-banner is-error" role="alert">{error}</div>}
      {loading && !timeline && <div className="telemetry-empty">パフォーマンス記録を集計しています…</div>}

      {summary && (
        <div className="telemetry-kpi-grid">
          <div className="telemetry-kpi-card">
            <span className="telemetry-kpi-label">平均 MSPT</span>
            <span className="telemetry-kpi-value" style={{ color: summary.msptAvg > TICK_BUDGET_MS ? '#f28b94' : undefined }}>{fmt(summary.msptAvg, 2)}<small> ms</small></span>
            <span className="telemetry-kpi-sub">{summary.minutes.toLocaleString()} 分の記録</span>
          </div>
          <div className="telemetry-kpi-card">
            <span className="telemetry-kpi-label">p95 MSPT（分単位の最大）</span>
            <span className="telemetry-kpi-value" style={{ color: summary.msptP95Max > TICK_BUDGET_MS ? '#f28b94' : undefined }}>{fmt(summary.msptP95Max, 1)}<small> ms</small></span>
            <span className="telemetry-kpi-sub">最大 {fmt(summary.msptMax, 1)} ms</span>
          </div>
          <div className="telemetry-kpi-card">
            <span className="telemetry-kpi-label">TPS</span>
            <span className="telemetry-kpi-value">{fmt(summary.tpsAvg, 2)}</span>
            <span className="telemetry-kpi-sub">最小 {fmt(summary.tpsMin, 2)}</span>
          </div>
          <div className="telemetry-kpi-card">
            <span className="telemetry-kpi-label">50ms 超 tick</span>
            <span className="telemetry-kpi-value">{summary.ticksOver50Ms.toLocaleString()}</span>
            <span className="telemetry-kpi-sub">100ms 超 {summary.ticksOver100Ms.toLocaleString()} 回</span>
          </div>
          <div className="telemetry-kpi-card">
            <span className="telemetry-kpi-label">スパイク / プロファイル</span>
            <span className="telemetry-kpi-value">{summary.spikeCount.toLocaleString()} / {summary.profileCount.toLocaleString()}</span>
            <span className="telemetry-kpi-sub">GC {summary.gcCount.toLocaleString()} 回 計 {fmt(summary.gcMs, 0)} ms</span>
          </div>
          <div className="telemetry-kpi-card">
            <span className="telemetry-kpi-label">ピーク負荷</span>
            <span className="telemetry-kpi-value">{summary.peakPlayers}<small> 人</small></span>
            <span className="telemetry-kpi-sub">エンティティ {summary.peakEntities.toLocaleString()} / ヒープ {fmt(summary.peakHeapUsedMb, 0)}/{fmt(summary.heapMaxMb, 0)} MB</span>
          </div>
        </div>
      )}

      {timeline && (
        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>MSPT 推移（平均・p95・最大、50ms ライン）</h3>
          </div>
          <MsptChart points={timeline.points} spikes={spikes?.spikes ?? []} bucketMinutes={timeline.bucketMinutes} />
          <LoadChart points={timeline.points} />
        </div>
      )}

      <div className="telemetry-card">
        <div className="telemetry-card-head">
          <h3>区間ランキング（期間合計 {sections ? `・tick 合計 ${fmt(sections.tickTotalMs / 1000, 1)} 秒` : ''}）</h3>
        </div>
        <div className="telemetry-subbar">
          <div className="telemetry-preset-pills" role="group" aria-label="区間種別">
            {([['all', 'すべて'], ['tick', 'tick'], ['async', 'async']] as const).map(([key, label]) => (
              <button key={key} type="button" aria-pressed={kindFilter === key} onClick={() => setKindFilter(key)}>{label}</button>
            ))}
          </div>
          <label>
            区間名
            <input type="text" aria-label="区間名フィルタ" placeholder="mob. / script.skill など" value={sectionQuery} onChange={(e) => setSectionQuery(e.target.value)} />
          </label>
          <span>
            {sectionRows.length.toLocaleString()} 件
            {sections && sections.totalSections > sections.rows.length
              ? `（上位 ${sections.rows.length.toLocaleString()} / 全 ${sections.totalSections.toLocaleString()} 件を対象）`
              : ''}
          </span>
        </div>
        {sectionRows.length === 0 ? (
          <div className="telemetry-empty">section_minute の記録がありません。</div>
        ) : (
          <div className="telemetry-matrix-wrap perf-scroll">
            <table className="telemetry-matrix perf-table">
              <thead>
                <tr>
                  {sectionHeaders.map(([key, label]) => (
                    <th key={key} aria-sort={sortKey === key ? (sortDesc ? 'descending' : 'ascending') : undefined}>
                      <button type="button" className="perf-sort-btn" onClick={() => toggleSort(key)}>{label}{sortMark(key)}</button>
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {sectionRows.map((r) => (
                  <tr key={`${r.kind}:${r.name}`}>
                    <td className="perf-frame-cell"><code>{r.name}</code></td>
                    <td><span className={`telemetry-badge ${r.kind === 'tick' ? 'is-op' : 'is-normal'}`}>{r.kind}</span></td>
                    <td className="perf-pct-cell">
                      <div className="telemetry-bar-track"><div className="telemetry-bar-fill" style={{ width: `${(r.totalMs / maxTotal) * 100}%` }} /></div>
                      <span>{fmt(r.totalMs, 1)}</span>
                    </td>
                    <td className="telemetry-num">{r.sharePct === null ? '-' : fmt(r.sharePct, 2)}</td>
                    <td className="telemetry-num">{fmt(r.avgMs, 3)}</td>
                    <td className="telemetry-num">{fmt(r.p95Ms, 3)}</td>
                    <td className="telemetry-num">{fmt(r.maxMs, 1)}</td>
                    <td className="telemetry-num">{fmt(r.peakMinuteMs, 1)}</td>
                    <td className="telemetry-num">{r.calls.toLocaleString()}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      <div className="telemetry-grid-2">
        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>tick スパイク（100ms 超）{spikes ? ` ${spikes.totalCount.toLocaleString()} 件` : ''}</h3>
            <div className="telemetry-preset-pills" role="group" aria-label="スパイク並び順">
              <button type="button" aria-pressed={spikeSort === 'time'} onClick={() => setSpikeSort('time')}>新しい順</button>
              <button type="button" aria-pressed={spikeSort === 'tick'} onClick={() => setSpikeSort('tick')}>重い順</button>
            </div>
          </div>
          {(spikes?.spikes.length ?? 0) === 0 ? (
            <div className="telemetry-empty">スパイクの記録はありません。</div>
          ) : (
            <div className="telemetry-matrix-wrap perf-scroll">
              <table className="telemetry-matrix perf-table">
                <thead>
                  <tr><th>時刻 (JST)</th><th>tick ms</th><th>最大区間</th><th>未計測ms</th><th>GC ms</th><th>人数</th></tr>
                </thead>
                <tbody>
                  {spikes!.spikes.map((s) => (
                    <tr
                      key={s.id}
                      className={`telemetry-clickable-row${selectedSpikeId === s.id ? ' telemetry-row-selected' : ''}`}
                      onClick={() => setSelectedSpikeId(s.id)}
                    >
                      <td>{formatJst(s.timestampUtc, true)}</td>
                      <td className="telemetry-num">{fmt(s.tickMs, 1)}</td>
                      <td className="perf-frame-cell"><code>{s.topSectionName ?? '-'}</code>{s.topSectionMs !== null ? ` ${fmt(s.topSectionMs, 1)}` : ''}</td>
                      <td className="telemetry-num">{fmt(s.unattributedMs, 1)}</td>
                      <td className="telemetry-num">{fmt(s.gcMs, 1)}</td>
                      <td className="telemetry-num">{s.players}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>スパイク内訳</h3>
          </div>
          {!spikeDetail ? (
            <div className="telemetry-empty">左の一覧からスパイクを選択してください。</div>
          ) : (
            <div className="perf-spike-detail">
              <div>
                <strong>{formatJst(spikeDetail.spike.timestampUtc, true)}</strong> tick {fmt(spikeDetail.spike.tickMs, 1)} ms
                （閾値 {fmt(spikeDetail.spike.thresholdMs, 0)} ms / プレイヤー {spikeDetail.spike.players} / エンティティ {spikeDetail.spike.entities.toLocaleString()} / GC {fmt(spikeDetail.spike.gcMs, 1)} ms）
              </div>
              {[...spikeDetail.sections, { name: '（未計測）', kind: 'tick' as const, ms: spikeDetail.spike.unattributedMs, calls: 0 }].map((sec) => (
                <div key={`${sec.kind}:${sec.name}`} className="perf-breakdown-row">
                  <code className="perf-breakdown-name" title={sec.name}>{sec.name}</code>
                  <div className="telemetry-bar-track"><div className={`telemetry-bar-fill${sec.kind === 'async' ? ' is-equip' : ''}`} style={{ width: `${Math.min(100, (sec.ms / Math.max(1, spikeDetail.spike.tickMs)) * 100)}%` }} /></div>
                  <span className="telemetry-num">{fmt(sec.ms, 1)} ms{sec.calls > 0 ? `（${sec.calls}回）` : ''}</span>
                </div>
              ))}
              <div className="telemetry-alert-actions">
                {spikeDetail.nearestProfileId ? (
                  <button type="button" className="telemetry-link-btn" onClick={() => openProfile(spikeDetail.nearestProfileId!)}>
                    近いプロファイルを開く（{spikeDetail.nearestProfileId}・{spikeDetail.nearestProfileRelation}）
                  </button>
                ) : (
                  <span className="telemetry-kpi-sub">前後 15 分以内のプロファイルはありません。</span>
                )}
              </div>
            </div>
          )}
        </div>
      </div>

      <div className="telemetry-card" ref={profileCardRef}>
        <div className="telemetry-card-head">
          <h3>プロファイル</h3>
          <select
            aria-label="プロファイル選択"
            value={selectedProfileId ?? ''}
            onChange={(e) => setSelectedProfileId(e.target.value || null)}
          >
            <option value="">プロファイルを選択…</option>
            {selectedProfileId && !(profiles?.profiles ?? []).some((p) => p.profileId === selectedProfileId) && (
              <option value={selectedProfileId}>{selectedProfileId}（期間外）</option>
            )}
            {(profiles?.profiles ?? []).map((p) => (
              <option key={p.profileId} value={p.profileId}>
                {formatJst(p.startedAt ?? p.endedAt)} {p.trigger === 'manual' ? '手動' : '自動'} {p.durationSec}s {p.reason ?? p.requestedBy ?? ''}
              </option>
            ))}
          </select>
        </div>
        {(profiles?.profiles.length ?? 0) === 0 && <div className="telemetry-empty">期間内のプロファイルはありません。</div>}
        {!selectedProfileId && (profiles?.profiles.length ?? 0) > 0 && (
          <div className="telemetry-alert-list">
            {profiles!.profiles.slice(0, 8).map((p) => (
              <div key={p.profileId} className="telemetry-alert-row">
                <div className="telemetry-alert-main">
                  <strong>{formatJst(p.startedAt ?? p.endedAt)} {p.trigger === 'manual' ? `手動（${p.requestedBy ?? '-'}）` : `自動（${p.reason ?? '-'}）`}</strong>
                  <span>{p.durationSec}s / {p.samples.toLocaleString()} samples / {p.topAppHotspots.slice(0, 3).map((h) => `${h.frame.split('.').slice(-2).join('.')} ${fmt(h.selfPct, 1)}%`).join(', ') || 'app ホットスポットなし'}</span>
                </div>
                <button type="button" className="telemetry-link-btn" onClick={() => openProfile(p.profileId)}>開く</button>
              </div>
            ))}
          </div>
        )}
        {profileLoading && <div className="telemetry-empty">プロファイルを読み込んでいます…</div>}
        {profileError && <div className="telemetry-status-banner is-error" role="alert">{profileError}</div>}
        {profile && (
          <div className="perf-profile">
            <div className="perf-profile-meta">
              <span><strong>{profile.profileId}</strong></span>
              <span>{profile.trigger === 'manual' ? `手動（${profile.requestedBy ?? '-'}）` : `自動（${profile.reason ?? '-'}）`}</span>
              <span>{formatJst(profile.startedAt, true)} 〜 {formatJst(profile.endedAt, true)}（{profile.durationSec}s）</span>
              <span>{profile.samples.toLocaleString()} samples / {profile.samplePeriodMs}ms 周期</span>
              {profile.mspt && <span>MSPT 平均 {fmt(profile.mspt.avg, 1)} / 最大 {fmt(profile.mspt.max, 1)} ms</span>}
              {profile.gc && <span>GC {profile.gc.count} 回 計 {fmt(profile.gc.totalMs, 0)} ms（最大 {fmt(profile.gc.maxPauseMs, 0)} ms）</span>}
              {profile.jfrFile && <span>JFR: <code>{profile.jfrFile}</code></span>}
              {profile.foldedTruncated && <span className="telemetry-diff-down">folded は上位のみ（切り捨てあり）</span>}
            </div>
            <PerfFlameGraph key={profile.profileId} folded={profile.folded} totalSamples={profile.samples} />
            <div className="telemetry-preset-pills" role="group" aria-label="ホットスポット表示">
              {([
                ['appSelf', 'アプリ self'],
                ['appTotal', 'アプリ total'],
                ['self', '全体 self'],
                ['total', '全体 total'],
                ['threads', 'スレッド'],
              ] as const).map(([key, label]) => (
                <button key={key} type="button" aria-pressed={hotspotView === key} onClick={() => setHotspotView(key)}>{label}</button>
              ))}
            </div>
            {hotspotView === 'threads' ? (
              profile.threads.length === 0 ? <div className="telemetry-empty">該当なし</div> : (
                <table className="telemetry-matrix perf-table">
                  <thead><tr><th>スレッド</th><th>グループ</th><th>samples</th></tr></thead>
                  <tbody>
                    {profile.threads.map((t, i) => (
                      <tr key={`${t.name}-${i}`}><td className="perf-frame-cell">{t.name}</td><td>{t.group}</td><td className="telemetry-num">{t.samples.toLocaleString()}</td></tr>
                    ))}
                  </tbody>
                </table>
              )
            ) : (
              <HotspotTable rows={hotspotRows} />
            )}
          </div>
        )}
      </div>
    </div>
  )
}
