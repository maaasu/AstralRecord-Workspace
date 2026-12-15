import { useCallback, useEffect, useState } from 'react'
import { telemetryApi } from '../../api/telemetryApi'
import { TelemetryBalanceTab } from './TelemetryBalanceTab'
import { TelemetryActivityTab, TelemetryChallengesTab } from './TelemetryChallengesAndActivityTabs'
import { TelemetryChatTab } from './TelemetryChatTab'
import { TelemetryConfigModal } from './TelemetryConfigModal'
import { TelemetryPerfTab } from './TelemetryPerfTab'
import './telemetryWorkspace.css'
import type {
  TelemetryConfigResponse,
  TelemetryDailyTrendPoint,
  TelemetryGlobalFilter,
  TelemetryOverviewResponse,
} from '../../types/telemetry'

interface TelemetryWorkspaceProps {
  active: boolean
  onOpenMaster: (path: string) => void
}

type TelemetryTabId = 'overview' | 'balance' | 'chat' | 'challenges' | 'activity' | 'perf'
type DatePreset = 'today' | '7d' | '14d' | '30d' | 'all' | 'custom'

const EMPTY_CONFIG_FALLBACK: TelemetryConfigResponse = {
  settingsFilePath: '',
  cacheDatabasePath: '',
  cacheSizeBytes: 0,
  lastSyncedAtUtc: null,
  sources: [],
  detectedCandidates: [],
}

function jstDateOffset(daysAgo: number): string {
  const now = new Date(Date.now() + 9 * 60 * 60 * 1000 - daysAgo * 86400 * 1000)
  return now.toISOString().slice(0, 10)
}

function DailyTrendSvg({ points }: { points: TelemetryDailyTrendPoint[] }) {
  if (points.length === 0) return <div className="telemetry-empty">日別データがありません。</div>
  const w = 640
  const h = 190
  const padL = 38
  const padR = 16
  const padT = 16
  const padB = 28
  const maxEnc = Math.max(1, ...points.map((p) => p.encounters))
  const maxPlayers = Math.max(1, ...points.map((p) => p.activePlayers))
  const stepX = points.length === 1 ? 0 : (w - padL - padR) / (points.length - 1)
  const xAt = (i: number) => (points.length === 1 ? (w - padL - padR) / 2 + padL : padL + i * stepX)
  const yEnc = (v: number) => padT + (h - padT - padB) * (1 - v / maxEnc)
  const yPly = (v: number) => padT + (h - padT - padB) * (1 - v / maxPlayers)

  const encLine = points.map((p, i) => `${xAt(i)},${yEnc(p.encounters)}`).join(' ')
  const plyLine = points.map((p, i) => `${xAt(i)},${yPly(p.activePlayers)}`).join(' ')

  return (
    <svg viewBox={`0 0 ${w} ${h}`} className="telemetry-svg-chart" role="img" aria-label="日別推移グラフ">
      <line x1={padL} y1={h - padB} x2={w - padR} y2={h - padB} stroke="#3c4350" />
      <line x1={padL} y1={padT} x2={padL} y2={h - padB} stroke="#3c4350" />
      {points.map((p, i) => {
        const prevRev = i > 0 ? points[i - 1].masterRev : p.masterRev
        const revChanged = p.masterRev && prevRev && p.masterRev !== prevRev
        return revChanged ? (
          <g key={`rev-${p.dateJst}`}>
            <line x1={xAt(i)} y1={padT} x2={xAt(i)} y2={h - padB} stroke="#e5c07b" strokeDasharray="4 3" />
            <text x={xAt(i) + 3} y={padT + 10} fill="#e5c07b" fontSize={10}>patch</text>
          </g>
        ) : null
      })}
      <polyline fill="none" stroke="#4f94f0" strokeWidth={2} points={encLine} />
      <polyline fill="none" stroke="#98c379" strokeWidth={2} strokeDasharray="5 3" points={plyLine} />
      {points.map((p, i) => (
        <g key={p.dateJst}>
          <circle cx={xAt(i)} cy={yEnc(p.encounters)} r={3} fill="#4f94f0">
            <title>{`${p.dateJst}: 戦闘 ${p.encounters}件 / プレイヤー ${p.activePlayers}人 / チャット ${p.chatMessages}件`}</title>
          </circle>
          {(i === 0 || i === points.length - 1 || i % Math.max(1, Math.floor(points.length / 6)) === 0) && (
            <text x={xAt(i)} y={h - 8} textAnchor="middle" fill="#8e98a8" fontSize={10}>
              {p.dateJst.slice(5)}
            </text>
          )}
        </g>
      ))}
      <text x={padL + 6} y={padT + 10} fill="#4f94f0" fontSize={10.5}>― 戦闘数 (最大 {maxEnc})</text>
      <text x={padL + 150} y={padT + 10} fill="#98c379" fontSize={10.5}>-- アクティブ人数 (最大 {maxPlayers})</text>
    </svg>
  )
}

export function TelemetryWorkspace({ active, onOpenMaster }: TelemetryWorkspaceProps) {
  const [tab, setTab] = useState<TelemetryTabId>('overview')
  const [config, setConfig] = useState<TelemetryConfigResponse>()
  const [configOpen, setConfigOpen] = useState(false)
  const [syncing, setSyncing] = useState(false)
  const [syncMessage, setSyncMessage] = useState('')
  const [error, setError] = useState('')
  const [syncToken, setSyncToken] = useState(0)

  const [datePreset, setDatePreset] = useState<DatePreset>('14d')
  const [filter, setFilter] = useState<TelemetryGlobalFilter>(() => ({
    sourceId: 'ALL',
    from: jstDateOffset(13),
    to: jstDateOffset(0),
    masterRev: 'ALL',
    excludeAdmin: true,
    excludeDummy: true,
  }))

  const [overview, setOverview] = useState<TelemetryOverviewResponse>()
  const [overviewLoading, setOverviewLoading] = useState(false)
  const [focusSkill, setFocusSkill] = useState<{ skillId: string; classId: string | null } | null>(null)
  const [focusAccountId, setFocusAccountId] = useState<string | null>(null)

  const loadConfig = useCallback(async () => {
    try {
      const res = await telemetryApi.getConfig()
      setConfig(res)
      return res
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err))
      return undefined
    }
  }, [])

  const runSync = useCallback(async (rebuild = false, rethrow = false) => {
    setSyncing(true)
    setError('')
    try {
      const res = await telemetryApi.sync(rebuild)
      const inserted = res.results.reduce((s, r) => s + r.rowsInserted, 0)
      const offline = res.results.filter((r) => !r.reachable)
      setSyncMessage(
        offline.length > 0
          ? `同期完了（新規 ${inserted.toLocaleString()} 件 / 未到達: ${offline.map((o) => o.label).join(', ')}）`
          : `同期完了（新規 ${inserted.toLocaleString()} 件）`,
      )
      setSyncToken((n) => n + 1)
      await loadConfig()
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err))
      if (rethrow) throw err
    } finally {
      setSyncing(false)
    }
  }, [loadConfig])

  useEffect(() => {
    if (!active) return
    let mounted = true
    void loadConfig().then((cfg) => {
      if (mounted && cfg && cfg.sources.some((s) => s.enabled)) {
        void runSync(false)
      }
    })
    return () => { mounted = false }
  }, [active, loadConfig, runSync])

  useEffect(() => {
    if (!active || tab !== 'overview') return
    let live = true
    setOverviewLoading(true)
    setError('')
    void telemetryApi
      .getOverview(filter)
      .then((res) => { if (live) setOverview(res) })
      .catch((err) => { if (live) setError(err instanceof Error ? err.message : String(err)) })
      .finally(() => { if (live) setOverviewLoading(false) })
    return () => { live = false }
  }, [active, tab, filter, syncToken])

  const applyDatePreset = (preset: Exclude<DatePreset, 'custom'>) => {
    setDatePreset(preset)
    const today = jstDateOffset(0)
    const nextFrom =
      preset === 'today' ? today :
      preset === '7d' ? jstDateOffset(6) :
      preset === '14d' ? jstDateOffset(13) :
      preset === '30d' ? jstDateOffset(29) : ''
    setFilter((cur) => ({ ...cur, from: nextFrom, to: preset === 'all' ? '' : today }))
  }

  const quickAddCandidate = async (candidate: { suggestedId: string; suggestedLabel: string; path: string }) => {
    setError('')
    try {
      const existing = config?.sources.map((s) => ({ id: s.id, label: s.label, path: s.path, enabled: s.enabled })) ?? []
      const updated = await telemetryApi.saveConfig([
        ...existing,
        { id: candidate.suggestedId, label: candidate.suggestedLabel, path: candidate.path, enabled: true },
      ])
      setConfig(updated)
      await runSync(false)
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err))
    }
  }

  const hasSources = (config?.sources.length ?? 0) > 0

  return (
    <div className="telemetry-workspace">
      <header className="telemetry-toolbar">
        <div className="telemetry-toolbar-group">
          <label>
            参照元
            <select
              aria-label="参照元サーバー"
              value={filter.sourceId}
              onChange={(e) => setFilter((c) => ({ ...c, sourceId: e.target.value }))}
            >
              <option value="ALL">すべての参照元</option>
              {(config?.sources ?? []).map((s) => (
                <option key={s.id} value={s.id}>
                  {s.reachable ? '● ' : '○ '}{s.label}
                </option>
              ))}
            </select>
          </label>
        </div>

        <div className="telemetry-preset-pills" role="group" aria-label="期間プリセット">
          {([
            ['today', '今日'],
            ['7d', '7日'],
            ['14d', '14日'],
            ['30d', '30日'],
            ['all', '全期間'],
          ] as const).map(([key, label]) => (
            <button key={key} type="button" aria-pressed={datePreset === key} onClick={() => applyDatePreset(key)}>
              {label}
            </button>
          ))}
        </div>

        <div className="telemetry-toolbar-group">
          <input
            type="date"
            aria-label="開始日"
            value={filter.from}
            onChange={(e) => { setDatePreset('custom'); setFilter((c) => ({ ...c, from: e.target.value })) }}
          />
          <span>〜</span>
          <input
            type="date"
            aria-label="終了日"
            value={filter.to}
            onChange={(e) => { setDatePreset('custom'); setFilter((c) => ({ ...c, to: e.target.value })) }}
          />
        </div>

        {(overview?.revisions.length ?? 0) > 0 && (
          <label>
            パッチ
            <select
              aria-label="パッチ世代フィルタ"
              value={filter.masterRev}
              onChange={(e) => setFilter((c) => ({ ...c, masterRev: e.target.value }))}
            >
              <option value="ALL">すべて</option>
              {(overview?.revisions ?? []).map((r) => (
                <option key={r.masterRev} value={r.masterRev}>
                  {r.masterRev} ({r.firstSeenDate}〜)
                </option>
              ))}
            </select>
          </label>
        )}

        <label>
          <input
            type="checkbox"
            checked={filter.excludeAdmin}
            onChange={(e) => setFilter((c) => ({ ...c, excludeAdmin: e.target.checked }))}
          />
          管理者除外
        </label>
        <label>
          <input
            type="checkbox"
            checked={filter.excludeDummy}
            onChange={(e) => setFilter((c) => ({ ...c, excludeDummy: e.target.checked }))}
          />
          ダミー除外
        </label>

        <div className="telemetry-toolbar-spacer" />

        <div className="telemetry-toolbar-group">
          <button type="button" className="button" disabled={syncing || !hasSources} onClick={() => void runSync(false)}>
            {syncing ? '同期中…' : '↻ 同期'}
          </button>
          <button type="button" className="button button-primary" onClick={() => setConfigOpen(true)}>
            ⚙ フォルダ設定
          </button>
        </div>
      </header>

      <nav className="telemetry-tabs" role="tablist" aria-label="プレイ統計メニュー">
        {([
          ['overview', '概要'],
          ['balance', 'バランス・スキルDPS'],
          ['chat', 'チャット検索'],
          ['challenges', '攻略・ダンジョン/ボス'],
          ['activity', '活動・プレイヤー'],
          ['perf', 'パフォーマンス'],
        ] as const).map(([id, label]) => (
          <button
            key={id}
            type="button"
            role="tab"
            className="telemetry-tab"
            aria-selected={tab === id}
            onClick={() => setTab(id)}
          >
            {label}
          </button>
        ))}
      </nav>

      <main className="telemetry-body">
        {error && <div className="telemetry-status-banner is-error" role="alert">{error}</div>}
        {syncMessage && !error && <div className="telemetry-status-banner">{syncMessage}</div>}

        {config && !hasSources && (
          <section className="telemetry-onboarding">
            <h2>サーバーのテレメトリフォルダを設定してください</h2>
            <p>
              Minestom サーバーはローカルの <code>&lt;serverRoot&gt;/telemetry/</code> フォルダに戦闘・チャット・攻略・ビルド構成を記録します。
              参照するフォルダを登録すると、エディタ側の高速インデックスへ同期して統計と過去チャット検索が利用できるようになります。
            </p>
            {config.detectedCandidates.length > 0 && (
              <div className="telemetry-alert-list">
                {config.detectedCandidates.map((cand) => (
                  <div key={cand.path} className="telemetry-alert-row">
                    <div className="telemetry-alert-main">
                      <strong>{cand.suggestedLabel}</strong>
                      <span><code>{cand.path}</code>（ファイル {cand.fileCount} 件）</span>
                    </div>
                    <button type="button" className="button button-primary" onClick={() => void quickAddCandidate(cand)}>
                      このフォルダを登録して同期
                    </button>
                  </div>
                ))}
              </div>
            )}
            <div>
              <button type="button" className="button button-primary" onClick={() => setConfigOpen(true)}>
                ⚙ フォルダ設定を開く
              </button>
            </div>
          </section>
        )}

        {hasSources && tab === 'overview' && (
          <>
            {overviewLoading && !overview ? (
              <div className="telemetry-empty">概要統計を集計しています…</div>
            ) : overview ? (
              <>
                <div className="telemetry-kpi-grid">
                  <div className="telemetry-kpi-card">
                    <span className="telemetry-kpi-label">アクティブプレイヤー</span>
                    <span className="telemetry-kpi-value">{overview.kpis.activePlayers.toLocaleString()}</span>
                    <span className="telemetry-kpi-sub">日平均 {overview.kpis.avgDailyActivePlayers} 人</span>
                  </div>
                  <div className="telemetry-kpi-card">
                    <span className="telemetry-kpi-label">戦闘エンカウンター</span>
                    <span className="telemetry-kpi-value">{overview.kpis.totalEncounters.toLocaleString()}</span>
                    <span className="telemetry-kpi-sub">中央値TTK {overview.kpis.medianTtkSeconds} 秒</span>
                  </div>
                  <div className="telemetry-kpi-card">
                    <span className="telemetry-kpi-label">攻略クリア率</span>
                    <span className="telemetry-kpi-value">{overview.kpis.challengeClearRatePct}%</span>
                    <span className="telemetry-kpi-sub">挑戦 {overview.kpis.totalChallenges.toLocaleString()} 回</span>
                  </div>
                  <div className="telemetry-kpi-card">
                    <span className="telemetry-kpi-label">チャット・メッセージ</span>
                    <span className="telemetry-kpi-value">{overview.kpis.totalChatMessages.toLocaleString()}</span>
                    <span className="telemetry-kpi-sub">Discord風全文検索対応</span>
                  </div>
                  <div className="telemetry-kpi-card">
                    <span className="telemetry-kpi-label">🔴 強すぎ候補スキル</span>
                    <span className="telemetry-kpi-value" style={{ color: overview.kpis.opSkillCount > 0 ? '#f28b94' : undefined }}>
                      {overview.kpis.opSkillCount}
                    </span>
                    <span className="telemetry-kpi-sub">基準比超過スキル</span>
                  </div>
                  <div className="telemetry-kpi-card">
                    <span className="telemetry-kpi-label">⚪ 未使用スキル</span>
                    <span className="telemetry-kpi-value">{overview.kpis.unusedSkillCount}</span>
                    <span className="telemetry-kpi-sub">マスタ定義済・使用 0 回</span>
                  </div>
                </div>

                <div className="telemetry-card">
                  <div className="telemetry-card-head">
                    <h3>日別推移（戦闘数・アクティブ人数・パッチ境界）</h3>
                  </div>
                  <DailyTrendSvg points={overview.dailyTrend} />
                </div>

                <div className="telemetry-grid-3">
                  <div className="telemetry-card">
                    <div className="telemetry-card-head">
                      <h3>🔴 強すぎ候補スキル</h3>
                      <button type="button" className="telemetry-link-btn" onClick={() => { setFocusSkill(null); setTab('balance') }}>一覧へ</button>
                    </div>
                    {overview.opSkillAlerts.length === 0 ? (
                      <div className="telemetry-empty">該当なし</div>
                    ) : (
                      <div className="telemetry-alert-list">
                        {overview.opSkillAlerts.map((a, idx) => (
                          <div key={idx} className="telemetry-alert-row">
                            <div className="telemetry-alert-main">
                              <strong>{a.title}</strong>
                              <span>{a.metricText} — {a.subtitle}</span>
                            </div>
                            <div className="telemetry-alert-actions">
                              {a.skillId && (
                                <button type="button" className="telemetry-link-btn" onClick={() => {
                                  setFocusSkill({ skillId: a.skillId!, classId: a.classId })
                                  setTab('balance')
                                }}>分析</button>
                              )}
                              {a.masterPath && (
                                <button type="button" className="telemetry-link-btn" onClick={() => onOpenMaster(a.masterPath!)}>YAML ↗</button>
                              )}
                            </div>
                          </div>
                        ))}
                      </div>
                    )}
                  </div>

                  <div className="telemetry-card">
                    <div className="telemetry-card-head">
                      <h3>⚪ 未使用・低採用スキル</h3>
                      <button type="button" className="telemetry-link-btn" onClick={() => { setFocusSkill(null); setTab('balance') }}>ファネルへ</button>
                    </div>
                    {overview.unusedSkillAlerts.length === 0 ? (
                      <div className="telemetry-empty">該当なし</div>
                    ) : (
                      <div className="telemetry-alert-list">
                        {overview.unusedSkillAlerts.map((a, idx) => (
                          <div key={idx} className="telemetry-alert-row">
                            <div className="telemetry-alert-main">
                              <strong>{a.title}</strong>
                              <span>{a.metricText}</span>
                            </div>
                            {a.masterPath && (
                              <button type="button" className="telemetry-link-btn" onClick={() => onOpenMaster(a.masterPath!)}>YAML ↗</button>
                            )}
                          </div>
                        ))}
                      </div>
                    )}
                  </div>

                  <div className="telemetry-card">
                    <div className="telemetry-card-head">
                      <h3>⚠ 高失敗率コンテンツ</h3>
                      <button type="button" className="telemetry-link-btn" onClick={() => setTab('challenges')}>攻略へ</button>
                    </div>
                    {overview.contentAlerts.length === 0 ? (
                      <div className="telemetry-empty">異常な低クリア率コンテンツなし</div>
                    ) : (
                      <div className="telemetry-alert-list">
                        {overview.contentAlerts.map((a, idx) => (
                          <div key={idx} className="telemetry-alert-row">
                            <div className="telemetry-alert-main">
                              <strong>{a.title}</strong>
                              <span>{a.subtitle}</span>
                            </div>
                            {a.masterPath && (
                              <button type="button" className="telemetry-link-btn" onClick={() => onOpenMaster(a.masterPath!)}>YAML ↗</button>
                            )}
                          </div>
                        ))}
                      </div>
                    )}
                  </div>
                </div>
              </>
            ) : null}
          </>
        )}

        {hasSources && tab === 'balance' && (
          <TelemetryBalanceTab
            filter={filter}
            syncToken={syncToken}
            initialSkillId={focusSkill?.skillId}
            initialClassId={focusSkill?.classId}
            onOpenMaster={onOpenMaster}
          />
        )}

        {hasSources && tab === 'chat' && (
          <TelemetryChatTab
            filter={filter}
            syncToken={syncToken}
            onInspectPlayer={(accountId) => {
              setFocusAccountId(accountId)
              setTab('activity')
            }}
          />
        )}

        {hasSources && tab === 'challenges' && (
          <TelemetryChallengesTab
            filter={filter}
            syncToken={syncToken}
            onOpenMaster={onOpenMaster}
            onInspectPlayer={(accountId) => {
              setFocusAccountId(accountId)
              setTab('activity')
            }}
          />
        )}

        {hasSources && tab === 'activity' && (
          <TelemetryActivityTab
            filter={filter}
            syncToken={syncToken}
            initialAccountId={focusAccountId}
            onOpenMaster={onOpenMaster}
          />
        )}

        {hasSources && tab === 'perf' && (
          <TelemetryPerfTab filter={filter} syncToken={syncToken} sources={config?.sources ?? []} />
        )}
      </main>

      {configOpen && (
        <TelemetryConfigModal
          config={config ?? EMPTY_CONFIG_FALLBACK}
          onClose={() => setConfigOpen(false)}
          onUpdated={(next, syncAfter) => {
            setConfig(next)
            if (syncAfter) void runSync(false)
          }}
          onRebuildCache={() => runSync(true, true)}
        />
      )}
    </div>
  )
}
