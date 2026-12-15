import { useEffect, useState } from 'react'
import { telemetryApi } from '../../api/telemetryApi'
import { ResizableTable } from '../ResizableTable'
import type {
  ChallengeRunDto,
  TelemetryChallengesResponse,
  TelemetryGlobalFilter,
  TelemetryPlayerDossierResponse,
  TelemetryPlayersResponse,
  TelemetrySameIpResponse,
  TelemetryTradesResponse,
} from '../../types/telemetry'

const CHALLENGE_SUMMARY_COLS = [
  { id: 'name', label: 'コンテンツ', width: 200, minWidth: 130 },
  { id: 'type', label: '種別', width: 90, minWidth: 70 },
  { id: 'attempts', label: '挑戦(勝/敗/時間切)', width: 140, minWidth: 110 },
  { id: 'rate', label: 'クリア率', width: 90, minWidth: 74 },
  { id: 'time', label: '時間(最短/中央/P90)', width: 150, minWidth: 115 },
  { id: 'deaths', label: '平均死亡', width: 82, minWidth: 68 },
  { id: 'dps', label: '平均PT DPS', width: 100, minWidth: 80 },
  { id: 'master', label: 'マスタ', width: 72, minWidth: 64 },
] as const

const RUN_COLS = [
  { id: 'time', label: '日時', width: 150, minWidth: 120 },
  { id: 'name', label: 'コンテンツ', width: 185, minWidth: 120 },
  { id: 'outcome', label: '結果', width: 96, minWidth: 80 },
  { id: 'dur', label: '所要時間', width: 90, minWidth: 72 },
  { id: 'party', label: '人数', width: 68, minWidth: 56 },
  { id: 'members', label: '参加者', width: 280, minWidth: 150 },
] as const

const TRADE_COLS = [
  { id: 'time', label: '日時', width: 150, minWidth: 120 },
  { id: 'from', label: '送信者', width: 140, minWidth: 100 },
  { id: 'to', label: '受信者', width: 140, minWidth: 100 },
  { id: 'gold', label: 'ゴールド', width: 110, minWidth: 86 },
  { id: 'items', label: 'アイテム明細', width: 320, minWidth: 180 },
] as const

function outcomeBadge(outcome: string) {
  if (outcome === 'VICTORY') return <span className="telemetry-badge is-normal">クリア</span>
  if (outcome === 'DEFEAT') return <span className="telemetry-badge is-op">全滅・失敗</span>
  if (outcome === 'TIMEOUT') return <span className="telemetry-badge is-under">時間切れ</span>
  return <span className="telemetry-badge is-unused">{outcome}</span>
}

function fmtDateTime(iso: string): string {
  const d = new Date(iso)
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleString('ja-JP')
}

// =========================================================================
// Challenges & Mob Lethality Tab
// =========================================================================

export function TelemetryChallengesTab({
  filter,
  syncToken,
  onOpenMaster,
  onInspectPlayer,
}: {
  filter: TelemetryGlobalFilter
  syncToken: number
  onOpenMaster: (path: string) => void
  onInspectPlayer: (accountId: string) => void
}) {
  const [challengeType, setChallengeType] = useState('')
  const [outcome, setOutcome] = useState('')
  const [challengeId, setChallengeId] = useState('')
  const [page, setPage] = useState(1)
  const [data, setData] = useState<TelemetryChallengesResponse>()
  const [selectedRun, setSelectedRun] = useState<ChallengeRunDto | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')

  useEffect(() => {
    setPage(1)
    setSelectedRun(null)
  }, [filter])

  useEffect(() => {
    let active = true
    setLoading(true)
    setError('')
    void telemetryApi
      .getChallenges(filter, {
        challengeType: challengeType || undefined,
        outcome: outcome || undefined,
        challengeId: challengeId || undefined,
        page,
        pageSize: 30,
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
  }, [filter, syncToken, challengeType, outcome, challengeId, page])

  const totalPages = Math.max(1, Math.ceil((data?.totalRuns ?? 0) / (data?.pageSize ?? 30)))

  return (
    <>
      <div className="telemetry-subbar">
        <label>
          種別
          <select value={challengeType} onChange={(e) => { setChallengeType(e.target.value); setPage(1) }}>
            <option value="">すべて</option>
            <option value="DUNGEON">ダンジョン</option>
            <option value="BOSS">ボス</option>
          </select>
        </label>
        <label>
          結果
          <select value={outcome} onChange={(e) => { setOutcome(e.target.value); setPage(1) }}>
            <option value="">すべて（失敗含む）</option>
            <option value="VICTORY">クリアのみ</option>
            <option value="DEFEAT">失敗・全滅</option>
            <option value="TIMEOUT">時間切れ</option>
            <option value="ABANDONED">途中離脱</option>
          </select>
        </label>
        {challengeId && (
          <button type="button" className="button" onClick={() => { setChallengeId(''); setPage(1) }}>
            コンテンツ絞込解除: {challengeId} ✕
          </button>
        )}
      </div>

      {error && <div className="telemetry-status-banner is-error">{error}</div>}
      {loading && <div className="telemetry-status-banner">攻略履歴を読み込んでいます…</div>}

      <div className="telemetry-card">
        <div className="telemetry-card-head">
          <h3>コンテンツ別サマリー（勝率・時間・死亡数）</h3>
        </div>
        <ResizableTable
          label="コンテンツ別攻略サマリー"
          storageKey="telemetry-challenge-summary"
          columns={CHALLENGE_SUMMARY_COLS}
          fillWidth
          emptyState={(data?.summaries.length ?? 0) === 0 ? <div className="telemetry-empty">攻略履歴データがありません。</div> : undefined}
        >
          <tbody>
            {(data?.summaries ?? []).map((s) => (
              <tr
                key={s.challengeId}
                tabIndex={0}
                className={`telemetry-clickable-row ${challengeId === s.challengeId ? 'telemetry-row-selected' : ''}`}
                onClick={() => { setChallengeId(challengeId === s.challengeId ? '' : s.challengeId); setPage(1) }}
                onKeyDown={(e) => {
                  if (e.target !== e.currentTarget) return
                  if (e.key === 'Enter' || e.key === ' ') {
                    e.preventDefault()
                    setChallengeId(challengeId === s.challengeId ? '' : s.challengeId)
                    setPage(1)
                  }
                }}
              >
                <td><strong>{s.challengeName}</strong></td>
                <td>{s.challengeType}</td>
                <td className="telemetry-num">{s.attempts} ({s.victories}/{s.defeats}/{s.timeouts})</td>
                <td className="telemetry-num">
                  <span className={`telemetry-badge ${s.clearRatePct < 45 ? 'is-op' : s.clearRatePct < 75 ? 'is-under' : 'is-normal'}`}>
                    {s.clearRatePct}%
                  </span>
                </td>
                <td className="telemetry-num">{s.minDurationSec}s / {s.medianDurationSec}s / {s.p90DurationSec}s</td>
                <td className="telemetry-num">{s.avgDeaths}</td>
                <td className="telemetry-num">{s.avgPartyDps.toLocaleString()}</td>
                <td>
                  {s.masterPath ? (
                    <button type="button" className="telemetry-link-btn" onClick={(e) => { e.stopPropagation(); onOpenMaster(s.masterPath!) }}>
                      YAML ↗
                    </button>
                  ) : '—'}
                </td>
              </tr>
            ))}
          </tbody>
        </ResizableTable>
      </div>

      <div className="telemetry-grid-2">
        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>挑戦ログ一覧（行クリックで参加者詳細を表示）</h3>
            <span style={{ fontSize: 12, color: '#9aa4b4' }}>全 {data?.totalRuns ?? 0} 件</span>
          </div>
          <ResizableTable
            label="挑戦ログ一覧"
            storageKey="telemetry-challenge-runs"
            columns={RUN_COLS}
            fillWidth
            emptyState={(data?.runs.length ?? 0) === 0 ? <div className="telemetry-empty">挑戦ログがありません。</div> : undefined}
          >
            <tbody>
              {(data?.runs ?? []).map((run) => (
                <tr
                  key={run.rowId}
                  tabIndex={0}
                  className={`telemetry-clickable-row ${selectedRun?.rowId === run.rowId ? 'telemetry-row-selected' : ''}`}
                  onClick={() => setSelectedRun(run)}
                  onKeyDown={(e) => {
                    if (e.target !== e.currentTarget) return
                    if (e.key === 'Enter' || e.key === ' ') {
                      e.preventDefault()
                      setSelectedRun(run)
                    }
                  }}
                >
                  <td>{fmtDateTime(run.timestampUtc)}</td>
                  <td><strong>{run.challengeName}</strong></td>
                  <td>{outcomeBadge(run.outcome)}</td>
                  <td className="telemetry-num">{run.durationSec}s</td>
                  <td className="telemetry-num">{run.partySize}人</td>
                  <td>{run.participants.map((p) => p.accountName || p.mcid || '?').join(', ')}</td>
                </tr>
              ))}
            </tbody>
          </ResizableTable>
          <div className="telemetry-pager">
            <span>ページ {page} / {totalPages}</span>
            <div className="telemetry-toolbar-group">
              <button type="button" className="button" disabled={page <= 1} onClick={() => setPage((p) => Math.max(1, p - 1))}>前へ</button>
              <button type="button" className="button" disabled={page >= totalPages} onClick={() => setPage((p) => Math.min(totalPages, p + 1))}>次へ</button>
            </div>
          </div>
        </div>

        <div className="telemetry-card">
          {selectedRun ? (
            <>
              <div className="telemetry-card-head">
                <h3>挑戦詳細: {selectedRun.challengeName} ({selectedRun.durationSec}秒)</h3>
                <button type="button" className="button" onClick={() => setSelectedRun(null)}>閉じる</button>
              </div>
              <table className="telemetry-matrix">
                <thead>
                  <tr><th>プレイヤー</th><th>職業/Lv</th><th>与ダメ(DPS/占有%)</th><th>被ダメ/回復</th><th>死亡</th><th>移動距離</th></tr>
                </thead>
                <tbody>
                  {selectedRun.participants.map((p, idx) => (
                    <tr key={p.accountId ?? p.userUuid ?? idx}>
                      <td className="is-label">
                        {p.accountId ? (
                          <button type="button" className="telemetry-chat-sender" onClick={() => onInspectPlayer(p.accountId!)}>
                            {p.accountName || p.mcid}
                          </button>
                        ) : (p.accountName || p.mcid || '?')}
                      </td>
                      <td>{p.className ?? '—'} {p.playerLevel ? `Lv.${p.playerLevel}` : ''}</td>
                      <td className="telemetry-num">
                        <strong>{p.damageDealt.toLocaleString()}</strong> ({p.dps}/s · {p.damageSharePct}%)
                        <div className="telemetry-bar-track" style={{ marginTop: 3 }}>
                          <div className="telemetry-bar-fill" style={{ width: `${Math.min(100, p.damageSharePct)}%` }} />
                        </div>
                      </td>
                      <td className="telemetry-num">{p.damageTaken.toLocaleString()} / {p.healingDone.toLocaleString()}</td>
                      <td className="telemetry-num">{p.deaths}</td>
                      <td className="telemetry-num">{p.distanceMeters != null ? `${p.distanceMeters}m` : '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </>
          ) : (
            <>
              <div className="telemetry-card-head">
                <h3>モブ脅威度・プレイヤー死因ランキング</h3>
              </div>
              {(data?.deadliestMobs.length ?? 0) === 0 ? (
                <div className="telemetry-empty">モブによる死亡・被ダメージデータがありません。</div>
              ) : (
                <table className="telemetry-matrix">
                  <thead>
                    <tr><th>モブ</th><th>Lv</th><th>キル数</th><th>与ダメ累計</th><th>最多犠牲職</th><th>マスタ</th></tr>
                  </thead>
                  <tbody>
                    {(data?.deadliestMobs ?? []).slice(0, 15).map((m) => (
                      <tr key={m.mobId}>
                        <td className="is-label">{m.mobName}</td>
                        <td className="telemetry-num">{m.mobLevel || '—'}</td>
                        <td className="telemetry-num"><strong>{m.playerDeaths}</strong></td>
                        <td className="telemetry-num">{m.totalDamageToPlayers.toLocaleString()}</td>
                        <td>{m.topVictimClass}</td>
                        <td>
                          {m.masterPath ? (
                            <button type="button" className="telemetry-link-btn" onClick={() => onOpenMaster(m.masterPath!)}>
                              YAML ↗
                            </button>
                          ) : '—'}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              )}
            </>
          )}
        </div>
      </div>
    </>
  )
}

// =========================================================================
// Activity, Unified Player Dossier, Trades & Same-IP Tab
// =========================================================================

export function TelemetryActivityTab({
  filter,
  syncToken,
  initialAccountId,
  onOpenMaster,
}: {
  filter: TelemetryGlobalFilter
  syncToken: number
  initialAccountId?: string | null
  onOpenMaster: (path: string) => void
}) {
  const [subView, setSubView] = useState<'dossier' | 'trades' | 'sameip'>('dossier')
  const [playerQuery, setPlayerQuery] = useState('')
  const [players, setPlayers] = useState<TelemetryPlayersResponse>()
  const [selectedAccountId, setSelectedAccountId] = useState<string>(initialAccountId ?? '')
  const [dossier, setDossier] = useState<TelemetryPlayerDossierResponse | null>(null)
  const [timelineFilter, setTimelineFilter] = useState<string>('ALL')

  const [tradeQuery, setTradeQuery] = useState('')
  const [minGold, setMinGold] = useState('')
  const [tradeSort, setTradeSort] = useState('recent')
  const [tradePage, setTradePage] = useState(1)
  const [trades, setTrades] = useState<TelemetryTradesResponse>()

  const [sameIp, setSameIp] = useState<TelemetrySameIpResponse>()
  const [activityError, setActivityError] = useState('')

  useEffect(() => {
    setTradePage(1)
  }, [filter])

  useEffect(() => {
    if (initialAccountId) {
      setSelectedAccountId(initialAccountId)
      setSubView('dossier')
    }
  }, [initialAccountId])

  useEffect(() => {
    if (subView !== 'dossier') return
    let active = true
    setActivityError('')
    void telemetryApi.getPlayers(filter, { q: playerQuery || undefined, limit: 150 }).then((res) => {
      if (!active) return
      setPlayers(res)
      if (res.players.length > 0) {
        setSelectedAccountId((cur) => cur || res.players[0].accountId)
      }
    }).catch((err) => {
      if (active) setActivityError(err instanceof Error ? err.message : String(err))
    })
    return () => { active = false }
  }, [filter, syncToken, subView, playerQuery])

  useEffect(() => {
    if (subView !== 'dossier' || !selectedAccountId) {
      setDossier(null)
      return
    }
    let active = true
    setActivityError('')
    void telemetryApi.getPlayerDossier(filter, selectedAccountId).then((res) => {
      if (active) setDossier(res)
    }).catch((err) => {
      if (active) {
        setDossier(null)
        setActivityError(err instanceof Error ? err.message : String(err))
      }
    })
    return () => { active = false }
  }, [filter, syncToken, subView, selectedAccountId])

  useEffect(() => {
    if (subView !== 'trades') return
    let active = true
    setActivityError('')
    void telemetryApi.getTrades(filter, {
      q: tradeQuery || undefined,
      minGold: minGold ? Number(minGold) : undefined,
      sort: tradeSort,
      page: tradePage,
      pageSize: 50,
    }).then((res) => {
      if (active) setTrades(res)
    }).catch((err) => {
      if (active) setActivityError(err instanceof Error ? err.message : String(err))
    })
    return () => { active = false }
  }, [filter, syncToken, subView, tradeQuery, minGold, tradeSort, tradePage])

  useEffect(() => {
    if (subView !== 'sameip') return
    let active = true
    setActivityError('')
    void telemetryApi.getSameIp(filter).then((res) => {
      if (active) setSameIp(res)
    }).catch((err) => {
      if (active) setActivityError(err instanceof Error ? err.message : String(err))
    })
    return () => { active = false }
  }, [filter, syncToken, subView])

  const filteredTimeline = (dossier?.timeline ?? []).filter(
    (entry) => timelineFilter === 'ALL' || entry.category === timelineFilter,
  )
  const tradeTotalPages = Math.max(1, Math.ceil((trades?.totalCount ?? 0) / (trades?.pageSize ?? 50)))

  return (
    <>
      <div className="telemetry-subbar" style={{ justifyContent: 'space-between' }}>
        <div className="telemetry-preset-pills" role="group" aria-label="活動・プレイヤー表示切替">
          <button type="button" aria-pressed={subView === 'dossier'} onClick={() => setSubView('dossier')}>
            プレイヤー統合タイムライン
          </button>
          <button type="button" aria-pressed={subView === 'trades'} onClick={() => setSubView('trades')}>
            トレード履歴
          </button>
          <button type="button" aria-pressed={subView === 'sameip'} onClick={() => setSubView('sameip')}>
            同 IP クラスタ（ハッシュ判定）
          </button>
        </div>
        {subView === 'trades' && (
          <div className="telemetry-toolbar-group">
            <input type="text" aria-label="トレード検索" placeholder="MCID / アイテム検索…" value={tradeQuery} onChange={(e) => { setTradeQuery(e.target.value); setTradePage(1) }} />
            <input type="number" aria-label="下限ゴールド" placeholder="下限G" style={{ width: 96 }} value={minGold} onChange={(e) => { setMinGold(e.target.value); setTradePage(1) }} />
            <select aria-label="トレード並び順" value={tradeSort} onChange={(e) => { setTradeSort(e.target.value); setTradePage(1) }}>
              <option value="recent">新しい順</option>
              <option value="gold">ゴールド高額順</option>
            </select>
          </div>
        )}
      </div>

      {activityError && <div className="telemetry-status-banner is-error" role="alert">{activityError}</div>}

      {subView === 'dossier' && (
        <div className="telemetry-player-layout">
          <div className="telemetry-card">
            <input
              type="text"
              aria-label="プレイヤー検索"
              placeholder="MCID / キャラ名 / 職業で検索…"
              value={playerQuery}
              onChange={(e) => setPlayerQuery(e.target.value)}
            />
            <div className="telemetry-player-list">
              {(players?.players ?? []).map((p) => (
                <button
                  key={p.accountId}
                  type="button"
                  className={`telemetry-player-item ${selectedAccountId === p.accountId ? 'is-active' : ''}`}
                  onClick={() => setSelectedAccountId(p.accountId)}
                >
                  <strong>{p.accountName} ({p.mcid})</strong>
                  <span style={{ fontSize: 11.5, color: '#9aa4b4' }}>
                    {p.className ?? '—'} Lv.{p.playerLevel} · 戦{p.encounters} / 発{p.chatMessages} / 死{p.deaths}
                  </span>
                </button>
              ))}
              {(players?.players.length ?? 0) === 0 && <div className="telemetry-empty">プレイヤーデータがありません。</div>}
            </div>
          </div>

          <div style={{ display: 'flex', flexDirection: 'column', gap: 12, minWidth: 0 }}>
            {!dossier ? (
              <div className="telemetry-card"><div className="telemetry-empty">左の一覧からプレイヤーを選択してください。</div></div>
            ) : (
              <>
                <div className="telemetry-card">
                  <div className="telemetry-card-head">
                    <h3>
                      {dossier.summary.accountName} ({dossier.summary.mcid}) — {dossier.summary.className ?? '不明'} Lv.{dossier.summary.playerLevel}
                    </h3>
                    {dossier.sameIpPeerAccounts.length > 0 && (
                      <span className="telemetry-badge is-under">
                        同IP関連: {dossier.sameIpPeerAccounts.join(', ')}
                      </span>
                    )}
                  </div>
                  {dossier.latestBuild && (
                    <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12, fontSize: 12, color: '#b4bfd0' }}>
                      <div><strong>アクションリング:</strong> {dossier.latestBuild.activeRingSkills.join(', ') || 'なし'}</div>
                      <div><strong>パッシブ:</strong> {dossier.latestBuild.passiveSkills.join(', ') || 'なし'}</div>
                      <div>
                        <strong>装備:</strong>{' '}
                        {Object.entries(dossier.latestBuild.equipment).map(([k, v]) => `${k}:${v}`).join(' / ') || 'なし'}
                      </div>
                    </div>
                  )}
                </div>

                {dossier.skillComparison.length > 0 && (
                  <div className="telemetry-card">
                    <div className="telemetry-card-head">
                      <h3>個人スキル DPS 傾向（全体中央値との比較）</h3>
                    </div>
                    <table className="telemetry-matrix">
                      <thead>
                        <tr><th>スキル</th><th>戦闘数</th><th>発動数</th><th>個人中央DPS</th><th>全体中央DPS</th><th>全体比</th></tr>
                      </thead>
                      <tbody>
                        {dossier.skillComparison.slice(0, 10).map((s) => (
                          <tr key={`${s.skillId}::${s.sourceType}`}>
                            <td className="is-label">
                              {s.skillPath ? (
                                <button type="button" className="telemetry-chat-sender" onClick={() => onOpenMaster(s.skillPath!)}>
                                  {s.skillName}
                                </button>
                              ) : s.skillName}
                            </td>
                            <td className="telemetry-num">{s.encounters}</td>
                            <td className="telemetry-num">{s.casts}</td>
                            <td className="telemetry-num"><strong>{s.playerMedianDps}</strong></td>
                            <td className="telemetry-num">{s.globalMedianDps}</td>
                            <td className="telemetry-num">
                              <span className={s.ratioPct >= 130 ? 'telemetry-diff-up' : s.ratioPct <= 70 ? 'telemetry-diff-down' : ''}>
                                {s.ratioPct}%
                              </span>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}

                <div className="telemetry-card">
                  <div className="telemetry-card-head">
                    <h3>統合タイムライン（{filteredTimeline.length} 件）</h3>
                    <div className="telemetry-preset-pills" role="group" aria-label="タイムライン種別フィルタ">
                      {([
                        ['ALL', 'すべて'],
                        ['COMBAT', '戦闘'],
                        ['CHALLENGE', '攻略'],
                        ['CHAT', 'チャット'],
                        ['ACTIVITY', '活動'],
                      ] as const).map(([key, label]) => (
                        <button key={key} type="button" aria-pressed={timelineFilter === key} onClick={() => setTimelineFilter(key)}>
                          {label}
                        </button>
                      ))}
                    </div>
                  </div>
                  <div className="telemetry-alert-list" style={{ maxHeight: 360, overflowY: 'auto' }}>
                    {filteredTimeline.map((entry, idx) => (
                      <div key={idx} className="telemetry-alert-row">
                        <div className="telemetry-alert-main">
                          <strong>
                            <span className="telemetry-badge is-low" style={{ marginRight: 6 }}>{entry.category}</span>
                            {entry.title}
                          </strong>
                          <span>{fmtDateTime(entry.timestampUtc)} — {entry.detail}</span>
                        </div>
                        {entry.masterPath && (
                          <button type="button" className="telemetry-link-btn" onClick={() => onOpenMaster(entry.masterPath!)}>
                            YAML ↗
                          </button>
                        )}
                      </div>
                    ))}
                  </div>
                </div>
              </>
            )}
          </div>
        </div>
      )}

      {subView === 'trades' && (
        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>トレード履歴（総流通ゴールド: {(trades?.totalGoldVolume ?? 0).toLocaleString()} G）</h3>
            <span style={{ fontSize: 12, color: '#9aa4b4' }}>全 {trades?.totalCount ?? 0} 件</span>
          </div>
          <ResizableTable
            label="トレード履歴"
            storageKey="telemetry-trades"
            columns={TRADE_COLS}
            fillWidth
            emptyState={(trades?.trades.length ?? 0) === 0 ? <div className="telemetry-empty">トレード記録がありません。</div> : undefined}
          >
            <tbody>
              {(trades?.trades ?? []).map((t) => (
                <tr key={t.rowId}>
                  <td>{fmtDateTime(t.timestampUtc)}</td>
                  <td>{t.fromAccountName} ({t.fromMcid})</td>
                  <td>{t.toAccountName} ({t.toMcid})</td>
                  <td className="telemetry-num"><strong>{t.gold.toLocaleString()} G</strong></td>
                  <td>
                    {t.items.length === 0 ? '—' : t.items.map((item, i) => (
                      <span key={i} style={{ marginRight: 8 }}>
                        {item.masterPath ? (
                          <button type="button" className="telemetry-chat-sender" onClick={() => onOpenMaster(item.masterPath!)}>
                            {item.itemName}
                          </button>
                        ) : item.itemName}
                        ×{item.quantity}
                      </span>
                    ))}
                  </td>
                </tr>
              ))}
            </tbody>
          </ResizableTable>
          <div className="telemetry-pager">
            <span>全 {(trades?.totalCount ?? 0).toLocaleString()} 件（ページ {tradePage} / {tradeTotalPages}）</span>
            <div className="telemetry-toolbar-group">
              <button type="button" className="button" disabled={tradePage <= 1} onClick={() => setTradePage((p) => Math.max(1, p - 1))}>前へ</button>
              <button type="button" className="button" disabled={tradePage >= tradeTotalPages} onClick={() => setTradePage((p) => Math.min(tradeTotalPages, p + 1))}>次へ</button>
            </div>
          </div>
        </div>
      )}

      {subView === 'sameip' && (
        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>同 IP クラスタ（生 IP 非保存・HMAC ハッシュ単位）</h3>
          </div>
          {(sameIp?.clusters.length ?? 0) === 0 ? (
            <div className="telemetry-empty">同一 IP ハッシュを共有する複数ユーザーは検出されていません。</div>
          ) : (
            <div className="telemetry-alert-list">
              {(sameIp?.clusters ?? []).map((c) => (
                <div key={c.ipHashShort} className="telemetry-card" style={{ background: 'rgba(255,255,255,0.025)' }}>
                  <div className="telemetry-card-head">
                    <strong>クラスタ #{c.ipHashShort}（{c.accountCount} アカウント）</strong>
                    <span className={`telemetry-badge ${c.internalTradeCount > 0 ? 'is-op' : 'is-normal'}`}>
                      クラスタ内トレード: {c.internalTradeCount} 件
                    </span>
                  </div>
                  <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, fontSize: 12 }}>
                    {c.accounts.map((a) => (
                      <button
                        key={a.userUuid}
                        type="button"
                        className="telemetry-chip"
                        onClick={() => { if (a.accountId) { setSelectedAccountId(a.accountId); setSubView('dossier') } }}
                      >
                        {a.accountName} ({a.mcid}) · ログイン {a.loginCount}回
                      </button>
                    ))}
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </>
  )
}
