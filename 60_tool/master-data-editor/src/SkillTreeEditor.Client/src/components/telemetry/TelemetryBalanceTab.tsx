import { useEffect, useMemo, useState } from 'react'
import { telemetryApi } from '../../api/telemetryApi'
import { downloadCsv } from '../../data/masterAnalytics'
import { ResizableTable } from '../ResizableTable'
import type {
  HistogramBucketDto,
  SkillDpsRowDto,
  TelemetryBuildMetaResponse,
  TelemetryGlobalFilter,
  TelemetrySkillBalanceResponse,
  TelemetrySkillDetailResponse,
} from '../../types/telemetry'

interface TelemetryBalanceTabProps {
  filter: TelemetryGlobalFilter
  syncToken: number
  initialSkillId?: string | null
  initialClassId?: string | null
  onOpenMaster: (path: string) => void
}

type InnerView = 'dps' | 'funnel' | 'matrix' | 'meta'
type MatrixMetric = 'dps' | 'ratio' | 'ttk' | 'win'
type FunnelFilter = 'ALL' | 'UNUSED_ZERO' | 'UNLEARNED' | 'LEARNED_NOT_EQUIPPED' | 'EQUIPPED_NOT_USED'

const DPS_COLUMNS = [
  { id: 'status', label: '判定', width: 96, minWidth: 78 },
  { id: 'class', label: '職業', width: 105, minWidth: 80 },
  { id: 'skill', label: 'スキル', width: 195, minWidth: 130 },
  { id: 'adopt', label: '習得/装備', width: 96, minWidth: 80 },
  { id: 'usage', label: '使用(人/戦)', width: 108, minWidth: 86 },
  { id: 'dps', label: '実効DPS(中央/p90)', width: 138, minWidth: 110 },
  { id: 'ratio', label: '同敵比 / 目標比', width: 122, minWidth: 96 },
  { id: 'share', label: '寄与%', width: 72, minWidth: 64 },
  { id: 'dpc', label: 'DPC / DPR', width: 114, minWidth: 90 },
  { id: 'crit', label: '命中/会心/超星', width: 124, minWidth: 96 },
  { id: 'diff', label: 'パッチ差', width: 92, minWidth: 74 },
  { id: 'action', label: 'マスタ', width: 74, minWidth: 64 },
] as const

const FUNNEL_COLUMNS = [
  { id: 'category', label: '分類', width: 130, minWidth: 100 },
  { id: 'class', label: '職業', width: 105, minWidth: 80 },
  { id: 'skill', label: 'スキル', width: 195, minWidth: 130 },
  { id: 'learn', label: '習得率', width: 140, minWidth: 110 },
  { id: 'equip', label: '装備(リング)率', width: 140, minWidth: 110 },
  { id: 'use', label: '実戦使用率', width: 140, minWidth: 110 },
  { id: 'casts', label: '総発動 / 不発', width: 108, minWidth: 84 },
  { id: 'action', label: 'マスタ', width: 74, minWidth: 64 },
] as const

function statusBadge(flag: string) {
  switch (flag) {
    case 'OP':
      return <span className="telemetry-badge is-op">🔴 強すぎ候補</span>
    case 'UNDERPERFORMING':
      return <span className="telemetry-badge is-under">🟡 火力不足</span>
    case 'UNUSED':
      return <span className="telemetry-badge is-unused">⚪ 未使用</span>
    case 'LOW_SAMPLE':
      return <span className="telemetry-badge is-low">⚠ 標本少</span>
    default:
      return <span className="telemetry-badge is-normal">🟢 適正</span>
  }
}

function funnelCategoryLabel(cat: string) {
  switch (cat) {
    case 'UNUSED_ZERO':
      return <span className="telemetry-badge is-unused">完全未使用(0回)</span>
    case 'UNLEARNED':
      return <span className="telemetry-badge is-under">未習得(&lt;5%)</span>
    case 'LEARNED_NOT_EQUIPPED':
      return <span className="telemetry-badge is-low">習得済・未装備</span>
    case 'EQUIPPED_NOT_USED':
      return <span className="telemetry-badge is-op">装備済・未使用</span>
    default:
      return <span className="telemetry-badge is-normal">稼働中</span>
  }
}

function DpsHistogramChart({ buckets }: { buckets: HistogramBucketDto[] }) {
  if (buckets.length === 0) return <div className="telemetry-empty">分布データなし</div>
  const maxCount = Math.max(1, ...buckets.map((b) => b.count))
  const w = 360
  const h = 130
  const padB = 22
  const padT = 10
  const barW = (w - 16) / buckets.length
  return (
    <svg viewBox={`0 0 ${w} ${h}`} style={{ width: '100%', height: 130 }} role="img" aria-label="DPS 分布ヒストグラム">
      {buckets.map((b, i) => {
        const bh = ((h - padB - padT) * b.count) / maxCount
        const x = 8 + i * barW
        const y = h - padB - bh
        return (
          <g key={i}>
            <rect x={x + 1} y={y} width={Math.max(2, barW - 2)} height={bh} fill="#4f94f0" rx={2}>
              <title>{`${b.from}〜${b.to} DPS: ${b.count} 戦`}</title>
            </rect>
            {(i === 0 || i === buckets.length - 1 || i === Math.floor(buckets.length / 2)) && (
              <text x={x + barW / 2} y={h - 6} textAnchor="middle" fill="#8e98a8" fontSize={10}>
                {Math.round(b.from)}
              </text>
            )}
          </g>
        )
      })}
    </svg>
  )
}

export function TelemetryBalanceTab({
  filter,
  syncToken,
  initialSkillId,
  initialClassId,
  onOpenMaster,
}: TelemetryBalanceTabProps) {
  const [innerView, setInnerView] = useState<InnerView>('dps')
  const [mobId, setMobId] = useState('')
  const [classId, setClassId] = useState(initialClassId ?? '')
  const [contextType, setContextType] = useState('ALL')
  const [maxLevelDiff, setMaxLevelDiff] = useState<string>('')
  const [partyBucket, setPartyBucket] = useState('ALL')
  const [minSamples, setMinSamples] = useState(3)
  const [onlyUnused, setOnlyUnused] = useState(false)
  const [searchText, setSearchText] = useState('')
  const [sortBy, setSortBy] = useState<'dps' | 'peer' | 'casts' | 'share' | 'dpc' | 'status'>('dps')
  const [baseRev, setBaseRev] = useState('')
  const [compareRev, setCompareRev] = useState('')
  const [funnelFilter, setFunnelFilter] = useState<FunnelFilter>('ALL')
  const [matrixMetric, setMatrixMetric] = useState<MatrixMetric>('dps')

  const [data, setData] = useState<TelemetrySkillBalanceResponse>()
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')

  const [selectedSkill, setSelectedSkill] = useState<{ skillId: string; classId: string } | null>(
    initialSkillId ? { skillId: initialSkillId, classId: initialClassId ?? '' } : null,
  )
  const [skillDetail, setSkillDetail] = useState<TelemetrySkillDetailResponse>()
  const [detailLoading, setDetailLoading] = useState(false)
  const [detailError, setDetailError] = useState('')

  const [metaData, setMetaData] = useState<TelemetryBuildMetaResponse>()
  const [metaLoading, setMetaLoading] = useState(false)
  const [metaError, setMetaError] = useState('')

  useEffect(() => {
    if (initialClassId !== undefined && initialClassId !== null) setClassId(initialClassId)
    else if (initialSkillId === null) setClassId('')
    if (initialSkillId) setSelectedSkill({ skillId: initialSkillId, classId: initialClassId ?? '' })
    else if (initialSkillId === null) setSelectedSkill(null)
  }, [initialClassId, initialSkillId])

  useEffect(() => {
    let active = true
    setLoading(true)
    setError('')
    void telemetryApi
      .getSkillBalance(filter, {
        mobId: mobId || undefined,
        classId: classId || undefined,
        contextType: contextType === 'ALL' ? undefined : contextType,
        maxLevelDiff: maxLevelDiff !== '' ? Number(maxLevelDiff) : undefined,
        minSamples,
        partyBucket: partyBucket === 'ALL' ? undefined : partyBucket,
        baseRev: baseRev || undefined,
        compareRev: baseRev && compareRev ? compareRev : undefined,
      })
      .then((res) => {
        if (active) setData(res)
      })
      .catch((err) => {
        if (active) setError(err instanceof Error ? err.message : String(err))
      })
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => {
      active = false
    }
  }, [filter, syncToken, mobId, classId, contextType, maxLevelDiff, minSamples, partyBucket, baseRev, compareRev])

  useEffect(() => {
    if (!selectedSkill) {
      setSkillDetail(undefined)
      setDetailError('')
      return
    }
    let active = true
    setSkillDetail(undefined)
    setDetailError('')
    setDetailLoading(true)
    void telemetryApi
      .getSkillDetail(filter, selectedSkill.skillId, {
        classId: selectedSkill.classId || undefined,
        mobId: mobId || undefined,
      })
      .then((res) => {
        if (active) setSkillDetail(res)
      })
      .catch((err) => {
        if (active) setDetailError(err instanceof Error ? err.message : String(err))
      })
      .finally(() => {
        if (active) setDetailLoading(false)
      })
    return () => {
      active = false
    }
  }, [filter, syncToken, selectedSkill, mobId])

  useEffect(() => {
    if (innerView !== 'meta') return
    let active = true
    setMetaError('')
    setMetaLoading(true)
    void telemetryApi
      .getBuildMeta(filter, {
        mobId: mobId || undefined,
        classId: classId || undefined,
      })
      .then((res) => {
        if (active) setMetaData(res)
      })
      .catch((err) => {
        if (active) setMetaError(err instanceof Error ? err.message : String(err))
      })
      .finally(() => {
        if (active) setMetaLoading(false)
      })
    return () => {
      active = false
    }
  }, [filter, syncToken, innerView, mobId, classId])

  const visibleRows = useMemo(() => {
    const base = data?.rows ?? []
    const q = searchText.trim().toLowerCase()
    const filtered = base.filter((row) => {
      if (onlyUnused && row.statusFlag !== 'UNUSED') return false
      if (q && !row.skillName.toLowerCase().includes(q) && !row.skillId.toLowerCase().includes(q) && !row.className.toLowerCase().includes(q))
        return false
      return true
    })
    return [...filtered].sort((a, b) => {
      switch (sortBy) {
        case 'peer':
          return (b.peerMedianRatioPct ?? -1) - (a.peerMedianRatioPct ?? -1)
        case 'casts':
          return b.castCount - a.castCount
        case 'share':
          return b.damageSharePct - a.damageSharePct
        case 'dpc':
          return b.dpc - a.dpc
        case 'status': {
          const rank = (f: string) => (f === 'OP' ? 4 : f === 'UNDERPERFORMING' ? 3 : f === 'UNUSED' ? 2 : f === 'LOW_SAMPLE' ? 1 : 0)
          return rank(b.statusFlag) - rank(a.statusFlag) || b.medianDps - a.medianDps
        }
        default:
          return b.medianDps - a.medianDps
      }
    })
  }, [data, onlyUnused, searchText, sortBy])

  const visibleFunnel = useMemo(() => {
    const base = data?.funnel ?? []
    const q = searchText.trim().toLowerCase()
    return base.filter((row) => {
      if (funnelFilter !== 'ALL' && row.category !== funnelFilter) return false
      if (q && !row.skillName.toLowerCase().includes(q) && !row.skillId.toLowerCase().includes(q) && !row.className.toLowerCase().includes(q))
        return false
      return true
    })
  }, [data, funnelFilter, searchText])

  const matrixStructure = useMemo(() => {
    const cells = data?.matrix ?? []
    const classes = [...new Map(cells.map((c) => [c.classId, c.className])).entries()]
    const mobs = [...new Map(cells.map((c) => [c.mobId, { name: c.mobName, level: c.mobLevel, isBoss: c.isBoss }])).entries()].slice(0, 14)
    const map = new Map(cells.map((c) => [`${c.classId}::${c.mobId}`, c]))
    return { classes, mobs, map }
  }, [data])

  const exportCsv = () => {
    const header = ['判定', '職業', 'スキルID', 'スキル名', '種別', '習得率%', '装備率%', '発動数', '使用者数', '戦闘数', '中央値DPS', 'P90DPS', '平均DPS', '同敵比%', '設計目標比%', '寄与%', 'DPC', 'DPR', '命中%', '会心%', '超星会心%']
    const rows = visibleRows.map((r) => [
      r.statusFlag, r.className, r.skillId, r.skillName, r.sourceType, r.learnRatePct, r.equipRatePct,
      r.castCount, r.uniqueUsers, r.encounterCount, r.medianDps, r.p90Dps, r.meanDps,
      r.peerMedianRatioPct ?? '', r.targetDpsRatioPct ?? '', r.damageSharePct, r.dpc, r.dpr,
      r.hitRatePct, r.critRatePct, r.superCritRatePct,
    ])
    downloadCsv('telemetry-skill-dps.csv', [header, ...rows])
  }

  return (
    <>
      <div className="telemetry-subbar">
        <label>
          対象モブ
          <select aria-label="対象モブ" value={mobId} onChange={(e) => setMobId(e.target.value)}>
            <option value="">すべての敵（横断）</option>
            {(data?.mobs ?? []).map((m) => (
              <option key={m.mobId} value={m.mobId}>
                {m.isBoss ? '👑 ' : ''}{m.mobName} (Lv.{m.mobLevel} · {m.encounters}戦)
              </option>
            ))}
          </select>
        </label>
        <label>
          職業
          <select aria-label="職業フィルタ" value={classId} onChange={(e) => setClassId(e.target.value)}>
            <option value="">全職業比較</option>
            {(data?.classes ?? []).map((c) => (
              <option key={c.classId} value={c.classId}>
                {c.className} ({c.activePlayers}人)
              </option>
            ))}
          </select>
        </label>
        <label>
          敵とのLv差
          <select aria-label="敵とのレベル差" value={maxLevelDiff} onChange={(e) => setMaxLevelDiff(e.target.value)}>
            <option value="">制限なし</option>
            <option value="3">同格 (±3)</option>
            <option value="5">同格 (±5)</option>
            <option value="10">準同格 (±10)</option>
          </select>
        </label>
        <label>
          場所
          <select aria-label="コンテンツ種別" value={contextType} onChange={(e) => setContextType(e.target.value)}>
            <option value="ALL">すべて</option>
            <option value="FIELD">フィールド</option>
            <option value="DUNGEON">ダンジョン</option>
            <option value="BOSS">ボス</option>
            <option value="DUMMY">ダミー</option>
          </select>
        </label>
        <label>
          人数
          <select aria-label="パーティ人数" value={partyBucket} onChange={(e) => setPartyBucket(e.target.value)}>
            <option value="ALL">すべて</option>
            <option value="SOLO">ソロ</option>
            <option value="SMALL">2〜4人</option>
            <option value="LARGE">5人以上</option>
          </select>
        </label>
        <label>
          最小標本
          <select aria-label="最小標本数" value={minSamples} onChange={(e) => setMinSamples(Number(e.target.value))}>
            <option value={1}>1戦+</option>
            <option value={3}>3戦+</option>
            <option value={5}>5戦+</option>
            <option value={10}>10戦+</option>
          </select>
        </label>
        {(data?.revisions.length ?? 0) >= 2 && (
          <label>
            パッチ比較
            <select
              aria-label="基準パッチ"
              value={baseRev}
              onChange={(e) => {
                const next = e.target.value
                setBaseRev(next)
                if (!next) setCompareRev('')
              }}
            >
              <option value="">比較なし</option>
              {(data?.revisions ?? []).map((r) => (
                <option key={r.masterRev} value={r.masterRev}>前: {r.masterRev}</option>
              ))}
            </select>
            <span>→</span>
            <select aria-label="比較先パッチ" value={compareRev} onChange={(e) => setCompareRev(e.target.value)} disabled={!baseRev}>
              <option value="">現在フィルタ</option>
              {(data?.revisions ?? []).map((r) => (
                <option key={r.masterRev} value={r.masterRev}>後: {r.masterRev}</option>
              ))}
            </select>
          </label>
        )}
      </div>

      <div className="telemetry-subbar" style={{ justifyContent: 'space-between' }}>
        <div className="telemetry-preset-pills" role="group" aria-label="バランス分析ビュー切替">
          <button type="button" aria-pressed={innerView === 'dps'} onClick={() => setInnerView('dps')}>
            同敵スキルDPS一覧 ({visibleRows.length})
          </button>
          <button type="button" aria-pressed={innerView === 'funnel'} onClick={() => setInnerView('funnel')}>
            未使用・活用ファネル ({data?.funnel.filter((f) => f.category !== 'ACTIVE').length ?? 0}要確認)
          </button>
          <button type="button" aria-pressed={innerView === 'matrix'} onClick={() => setInnerView('matrix')}>
            職業×敵 ヒートマップ
          </button>
          <button type="button" aria-pressed={innerView === 'meta'} onClick={() => setInnerView('meta')}>
            ビルド・シジル勝率リフト
          </button>
        </div>

        <div className="telemetry-toolbar-group">
          {data?.targetDpsAtSelectedLevel != null && (
            <span style={{ fontSize: 12, color: '#9aa4b4' }}>
              設計基準DPS: <strong style={{ color: '#8ab8eb' }}>{data.targetDpsAtSelectedLevel}</strong>（上限130%: {Math.round(data.targetDpsAtSelectedLevel * 1.3)}）
            </span>
          )}
          <input
            type="text"
            aria-label="スキル名・職業で絞り込み"
            placeholder="スキル名・ID検索…"
            value={searchText}
            onChange={(e) => setSearchText(e.target.value)}
            style={{ width: 160 }}
          />
          {innerView === 'dps' && (
            <>
              <label>
                <input type="checkbox" checked={onlyUnused} onChange={(e) => setOnlyUnused(e.target.checked)} />
                未使用のみ
              </label>
              <select aria-label="並び順" value={sortBy} onChange={(e) => setSortBy(e.target.value as typeof sortBy)}>
                <option value="dps">実効DPS順</option>
                <option value="status">異常フラグ優先</option>
                <option value="peer">同敵中央値比順</option>
                <option value="share">ダメージ寄与順</option>
                <option value="dpc">1詠唱ダメージ順</option>
                <option value="casts">使用回数順</option>
              </select>
              <button type="button" className="button" onClick={exportCsv}>CSV出力</button>
            </>
          )}
        </div>
      </div>

      {error && <div className="telemetry-status-banner is-error">{error}</div>}
      {loading && <div className="telemetry-status-banner">バランス統計を集計しています…</div>}

      {innerView === 'dps' && (
        <>
          <div className="telemetry-card" style={{ padding: 0, overflow: 'hidden' }}>
            <ResizableTable
              label="職業・スキル別実効DPS一覧"
              storageKey="telemetry-balance-dps"
              columns={DPS_COLUMNS}
              fillWidth
              emptyState={visibleRows.length === 0 ? <div className="telemetry-empty">条件に一致する戦闘データがありません。</div> : undefined}
            >
              <tbody>
                {visibleRows.map((row: SkillDpsRowDto) => {
                  const isSel = selectedSkill?.skillId === row.skillId && selectedSkill?.classId === row.classId
                  return (
                    <tr
                      key={`${row.classId}::${row.skillId}::${row.sourceType}`}
                      tabIndex={0}
                      className={`telemetry-clickable-row ${isSel ? 'telemetry-row-selected' : ''}`}
                      onClick={() => setSelectedSkill(isSel ? null : { skillId: row.skillId, classId: row.classId })}
                      onKeyDown={(e) => {
                        if (e.target !== e.currentTarget) return
                        if (e.key === 'Enter' || e.key === ' ') {
                          e.preventDefault()
                          setSelectedSkill(isSel ? null : { skillId: row.skillId, classId: row.classId })
                        }
                      }}
                    >
                      <td title={row.statusReason}>{statusBadge(row.statusFlag)}</td>
                      <td>{row.className}</td>
                      <td>
                        <div style={{ display: 'flex', flexDirection: 'column' }}>
                          <strong>{row.skillName}</strong>
                          <span style={{ fontSize: 11, color: '#8c96a6' }}>{row.skillId} · {row.sourceType}</span>
                        </div>
                      </td>
                      <td className="telemetry-num">
                        {row.activeClassPlayers > 0 ? `${row.learnRatePct}% / ${row.equipRatePct}%` : '—'}
                      </td>
                      <td className="telemetry-num">
                        {row.castCount.toLocaleString()} ({row.uniqueUsers}人/{row.encounterCount}戦)
                      </td>
                      <td className="telemetry-num">
                        <strong>{row.medianDps.toLocaleString()}</strong>
                        <span style={{ color: '#8c96a6', marginLeft: 4 }}>/ {row.p90Dps.toLocaleString()}</span>
                      </td>
                      <td className="telemetry-num">
                        {row.peerMedianRatioPct != null ? `${row.peerMedianRatioPct}%` : '—'}
                        {' / '}
                        {row.targetDpsRatioPct != null ? `${row.targetDpsRatioPct}%` : '—'}
                      </td>
                      <td className="telemetry-num">{row.damageSharePct}%</td>
                      <td className="telemetry-num">
                        {row.dpc.toLocaleString()}
                        {row.dpr > 0 && <span style={{ color: '#8c96a6' }}> / {row.dpr}</span>}
                      </td>
                      <td className="telemetry-num">
                        {row.hitRatePct}% / {row.critRatePct}% / {row.superCritRatePct}%
                      </td>
                      <td className="telemetry-num">
                        {row.diffMedianDpsPct != null ? (
                          <span className={row.diffMedianDpsPct >= 0 ? 'telemetry-diff-up' : 'telemetry-diff-down'}>
                            {row.diffMedianDpsPct >= 0 ? '▲ +' : '▼ '}
                            {row.diffMedianDpsPct}%
                          </span>
                        ) : (
                          '—'
                        )}
                      </td>
                      <td>
                        {row.skillPath ? (
                          <button
                            type="button"
                            className="telemetry-link-btn"
                            onClick={(e) => {
                              e.stopPropagation()
                              onOpenMaster(row.skillPath!)
                            }}
                          >
                            YAML ↗
                          </button>
                        ) : (
                          '—'
                        )}
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </ResizableTable>
          </div>

          {selectedSkill && (
            <div className="telemetry-card">
              <div className="telemetry-card-head">
                <h3>
                  スキル詳細分析: {skillDetail?.skillName ?? selectedSkill.skillId}
                  {skillDetail && (
                    <span style={{ fontWeight: 400, fontSize: 12, color: '#9aa4b4', marginLeft: 8 }}>
                      ({skillDetail.totalEncounters} 戦 · 中央値 {skillDetail.medianDps} DPS / P90 {skillDetail.p90Dps} DPS)
                    </span>
                  )}
                </h3>
                <div className="telemetry-toolbar-group">
                  {skillDetail?.skillPath && (
                    <button type="button" className="telemetry-link-btn" onClick={() => onOpenMaster(skillDetail.skillPath!)}>
                      マスタ YAML を開く ↗
                    </button>
                  )}
                  <button type="button" className="button" onClick={() => setSelectedSkill(null)}>閉じる</button>
                </div>
              </div>
              {detailError && <div className="telemetry-status-banner is-error" role="alert">{detailError}</div>}
              {detailLoading ? (
                <div className="telemetry-empty">詳細データを読み込んでいます…</div>
              ) : skillDetail ? (
                <div className="telemetry-grid-3">
                  <div className="telemetry-card" style={{ background: 'rgba(0,0,0,0.15)' }}>
                    <h3 style={{ fontSize: 12.5, margin: 0 }}>DPS 分布ヒストグラム</h3>
                    <DpsHistogramChart buckets={skillDetail.dpsHistogram} />
                  </div>
                  <div className="telemetry-card" style={{ background: 'rgba(0,0,0,0.15)' }}>
                    <h3 style={{ fontSize: 12.5, margin: 0 }}>シジル組合せ別 DPS</h3>
                    {skillDetail.bySigil.length === 0 ? (
                      <div className="telemetry-empty">データなし</div>
                    ) : (
                      <table className="telemetry-matrix">
                        <thead>
                          <tr><th>シジル</th><th>戦闘</th><th>中央DPS</th><th>DPC</th></tr>
                        </thead>
                        <tbody>
                          {skillDetail.bySigil.slice(0, 6).map((s) => (
                            <tr key={s.key}>
                              <td className="is-label">{s.label}</td>
                              <td className="telemetry-num">{s.encounters}</td>
                              <td className="telemetry-num">{s.medianDps}</td>
                              <td className="telemetry-num">{s.dpc}</td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    )}
                  </div>
                  <div className="telemetry-card" style={{ background: 'rgba(0,0,0,0.15)' }}>
                    <h3 style={{ fontSize: 12.5, margin: 0 }}>武器別 / パッチ別 DPS</h3>
                    <table className="telemetry-matrix">
                      <thead>
                        <tr><th>武器</th><th>戦闘</th><th>中央DPS</th><th>P90</th></tr>
                      </thead>
                      <tbody>
                        {skillDetail.byWeapon.slice(0, 5).map((w) => (
                          <tr key={w.key}>
                            <td className="is-label">
                              {w.masterPath ? (
                                <button type="button" className="telemetry-chat-sender" onClick={() => onOpenMaster(w.masterPath!)}>
                                  {w.label}
                                </button>
                              ) : w.label}
                            </td>
                            <td className="telemetry-num">{w.encounters}</td>
                            <td className="telemetry-num">{w.medianDps}</td>
                            <td className="telemetry-num">{w.p90Dps}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                    {skillDetail.byRevision.length > 1 && (
                      <div style={{ marginTop: 6, fontSize: 11.5, color: '#9aa4b4' }}>
                        パッチ推移: {skillDetail.byRevision.map((r) => `${r.label}: ${r.medianDps}`).join(' → ')}
                      </div>
                    )}
                  </div>
                </div>
              ) : null}
            </div>
          )}
        </>
      )}

      {innerView === 'funnel' && (
        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>スキル活用 4 段階ファネル（定義 → 習得 → 装備 → 実戦使用）</h3>
            <div className="telemetry-preset-pills" role="group" aria-label="ファネル分類フィルタ">
              {([
                ['ALL', 'すべて'],
                ['UNUSED_ZERO', '完全未使用 (0回)'],
                ['UNLEARNED', '未習得'],
                ['LEARNED_NOT_EQUIPPED', '習得済・未装備'],
                ['EQUIPPED_NOT_USED', '装備済・未使用'],
              ] as const).map(([key, label]) => (
                <button key={key} type="button" aria-pressed={funnelFilter === key} onClick={() => setFunnelFilter(key)}>
                  {label}
                </button>
              ))}
            </div>
          </div>
          <ResizableTable
            label="スキル活用ファネル"
            storageKey="telemetry-balance-funnel"
            columns={FUNNEL_COLUMNS}
            fillWidth
            emptyState={visibleFunnel.length === 0 ? <div className="telemetry-empty">該当するスキルがありません。</div> : undefined}
          >
            <tbody>
              {visibleFunnel.map((row) => (
                <tr key={`${row.classId}::${row.skillId}`}>
                  <td>{funnelCategoryLabel(row.category)}</td>
                  <td>{row.className}</td>
                  <td>
                    <strong>{row.skillName}</strong>
                    <div style={{ fontSize: 11, color: '#8c96a6' }}>{row.skillId} · {row.skillKind}</div>
                  </td>
                  <td>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                      <div className="telemetry-bar-track" style={{ flex: 1 }}>
                        <div className="telemetry-bar-fill is-learn" style={{ width: `${Math.min(100, row.learnRatePct)}%` }} />
                      </div>
                      <span style={{ minWidth: 42, textAlign: 'right' }}>{row.learnRatePct}%</span>
                    </div>
                  </td>
                  <td>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                      <div className="telemetry-bar-track" style={{ flex: 1 }}>
                        <div className="telemetry-bar-fill is-equip" style={{ width: `${Math.min(100, row.equipRatePct)}%` }} />
                      </div>
                      <span style={{ minWidth: 42, textAlign: 'right' }}>{row.equipRatePct}%</span>
                    </div>
                  </td>
                  <td>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                      <div className="telemetry-bar-track" style={{ flex: 1 }}>
                        <div className="telemetry-bar-fill is-use" style={{ width: `${Math.min(100, row.useRatePct)}%` }} />
                      </div>
                      <span style={{ minWidth: 42, textAlign: 'right' }}>{row.useRatePct}%</span>
                    </div>
                  </td>
                  <td className="telemetry-num">
                    {row.totalCasts.toLocaleString()}
                    {row.castDeniedCount > 0 && <span style={{ color: '#e5c07b' }}> / 不発{row.castDeniedCount}</span>}
                  </td>
                  <td>
                    {row.skillPath ? (
                      <button type="button" className="telemetry-link-btn" onClick={() => onOpenMaster(row.skillPath!)}>
                        YAML ↗
                      </button>
                    ) : '—'}
                  </td>
                </tr>
              ))}
            </tbody>
          </ResizableTable>
        </div>
      )}

      {innerView === 'matrix' && (
        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>職業 × 敵 パフォーマンスマトリクス</h3>
            <div className="telemetry-preset-pills" role="group" aria-label="ヒートマップ指標切替">
              {([
                ['dps', '中央値DPS'],
                ['ratio', '設計目標比%'],
                ['ttk', '中央値TTK(秒)'],
                ['win', '勝率%'],
              ] as const).map(([key, label]) => (
                <button key={key} type="button" aria-pressed={matrixMetric === key} onClick={() => setMatrixMetric(key)}>
                  {label}
                </button>
              ))}
            </div>
          </div>
          {matrixStructure.classes.length === 0 ? (
            <div className="telemetry-empty">マトリクス表示に必要な戦闘データがありません。</div>
          ) : (
            <div className="telemetry-matrix-wrap">
              <table className="telemetry-matrix">
                <thead>
                  <tr>
                    <th>職業 ＼ 対象モブ</th>
                    {matrixStructure.mobs.map(([mId, m]) => (
                      <th key={mId}>
                        {m.isBoss ? '👑 ' : ''}{m.name}
                        <div style={{ fontSize: 10, color: '#8c96a6' }}>Lv.{m.level}</div>
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {matrixStructure.classes.map(([cId, cName]) => (
                    <tr key={cId}>
                      <td className="is-label">{cName}</td>
                      {matrixStructure.mobs.map(([mId]) => {
                        const cell = matrixStructure.map.get(`${cId}::${mId}`)
                        if (!cell) return <td key={mId} style={{ color: '#58606d' }}>—</td>
                        const bg =
                          matrixMetric === 'ratio'
                            ? cell.targetDpsRatioPct != null && cell.targetDpsRatioPct >= 130
                              ? 'rgba(224,108,117,0.32)'
                              : cell.targetDpsRatioPct != null && cell.targetDpsRatioPct <= 65
                                ? 'rgba(229,192,123,0.25)'
                                : 'rgba(152,195,121,0.2)'
                            : matrixMetric === 'win'
                              ? cell.winRatePct < 50
                                ? 'rgba(224,108,117,0.3)'
                                : 'rgba(152,195,121,0.22)'
                              : 'rgba(79,148,240,0.16)'
                        const text =
                          matrixMetric === 'dps'
                            ? `${cell.medianTotalDps}`
                            : matrixMetric === 'ratio'
                              ? cell.targetDpsRatioPct != null ? `${cell.targetDpsRatioPct}%` : '—'
                              : matrixMetric === 'ttk'
                                ? `${cell.medianTtkSeconds}s`
                                : `${cell.winRatePct}%`
                        return (
                          <td
                            key={mId}
                            tabIndex={0}
                            role="button"
                            style={{ background: bg, cursor: 'pointer' }}
                            title={`${cName} vs ${cell.mobName}: ${cell.encounters}戦 / 中央DPS ${cell.medianTotalDps} / TTK ${cell.medianTtkSeconds}s / 勝率 ${cell.winRatePct}% / 平均死亡 ${cell.avgDeaths}`}
                            onClick={() => {
                              setMobId(mId)
                              setClassId(cId)
                              setInnerView('dps')
                            }}
                            onKeyDown={(e) => {
                              if (e.key === 'Enter' || e.key === ' ') {
                                e.preventDefault()
                                setMobId(mId)
                                setClassId(cId)
                                setInnerView('dps')
                              }
                            }}
                          >
                            <strong>{text}</strong>
                            <div style={{ fontSize: 10, color: '#a5b0c0' }}>n={cell.encounters}</div>
                          </td>
                        )
                      })}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      )}

      {innerView === 'meta' && (
        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>
              ビルド・シジル勝率リフト分析（Slay the Spire 2 メタ指標）
              {metaData && (
                <span style={{ fontWeight: 400, fontSize: 12, color: '#9aa4b4', marginLeft: 8 }}>
                  対象: {metaData.challengeName} · 全 {metaData.totalRuns} 件（基準勝率 {metaData.winRatePct}%）
                </span>
              )}
            </h3>
          </div>
          {metaError && <div className="telemetry-status-banner is-error" role="alert">{metaError}</div>}
          {metaLoading ? (
            <div className="telemetry-empty">メタデータを集計しています…</div>
          ) : !metaData || metaData.totalRuns === 0 ? (
            <div className="telemetry-empty">条件に一致する戦闘データがありません。</div>
          ) : (
            <div className="telemetry-grid-3">
              {([
                ['スキル採用 × 勝率リフト', metaData.skills],
                ['武器採用 × 勝率リフト', metaData.weapons],
                ['シジル採用 × 勝率リフト', metaData.sigils],
              ] as const).map(([title, list]) => (
                <div key={title} className="telemetry-card" style={{ background: 'rgba(0,0,0,0.15)' }}>
                  <h3 style={{ fontSize: 13, margin: 0 }}>{title}</h3>
                  {list.length === 0 ? (
                    <div className="telemetry-empty">データなし</div>
                  ) : (
                    <table className="telemetry-matrix">
                      <thead>
                        <tr><th>項目</th><th>採用率</th><th>採用勝率</th><th>リフト</th><th>DPS</th></tr>
                      </thead>
                      <tbody>
                        {list.slice(0, 15).map((item) => (
                          <tr key={item.key}>
                            <td className="is-label">
                              {item.masterPath ? (
                                <button type="button" className="telemetry-chat-sender" onClick={() => onOpenMaster(item.masterPath!)}>
                                  {item.label}
                                </button>
                              ) : item.label}
                            </td>
                            <td className="telemetry-num">{item.adoptRatePct}%</td>
                            <td className="telemetry-num">{item.adoptedWinRatePct}%</td>
                            <td className="telemetry-num">
                              <span className={item.winRateLiftPct >= 0 ? 'telemetry-diff-lift-pos' : 'telemetry-diff-lift-neg'}>
                                {item.winRateLiftPct >= 0 ? '+' : ''}{item.winRateLiftPct}%
                              </span>
                            </td>
                            <td className="telemetry-num">{item.medianDps}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  )}
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </>
  )
}
