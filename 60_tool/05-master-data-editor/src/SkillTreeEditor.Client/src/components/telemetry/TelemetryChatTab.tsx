import { Fragment, useEffect, useRef, useState, type ReactNode } from 'react'
import { telemetryApi } from '../../api/telemetryApi'
import { downloadCsv } from '../../data/masterAnalytics'
import type {
  ChatMessageDto,
  TelemetryChatContextResponse,
  TelemetryChatSearchResponse,
  TelemetryGlobalFilter,
} from '../../types/telemetry'

interface TelemetryChatTabProps {
  filter: TelemetryGlobalFilter
  syncToken: number
  onInspectPlayer: (accountId: string) => void
}

const CHANNEL_LABELS: Record<string, string> = {
  ALL: '# すべて',
  GLOBAL: '# 全体チャット',
  PARTY: '# パーティ',
  WHISPER: '# ささやき (DM)',
  ITEM_SHARE: '# アイテム共有',
  ADMIN_ANNOUNCE: '# 運営アナウンス',
  SYSTEM: '# システム通知',
  COMMAND: '# コマンドログ',
}

const CHANNEL_ORDER = ['ALL', 'GLOBAL', 'PARTY', 'WHISPER', 'ITEM_SHARE', 'ADMIN_ANNOUNCE', 'SYSTEM', 'COMMAND'] as const

function highlightText(text: string, terms: readonly string[]): ReactNode {
  const valid = terms.filter((t) => t.length > 0)
  if (valid.length === 0) return text
  const escaped = valid.map((t) => t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
  const regex = new RegExp(`(${escaped.join('|')})`, 'gi')
  const parts = text.split(regex)
  return parts.map((part, i) =>
    valid.some((t) => part.toLowerCase() === t.toLowerCase()) ? <mark key={i}>{part}</mark> : <Fragment key={i}>{part}</Fragment>,
  )
}

function formatTime(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return d.toLocaleTimeString('ja-JP', { hour: '2-digit', minute: '2-digit', second: '2-digit' })
}

export function TelemetryChatTab({ filter, syncToken, onInspectPlayer }: TelemetryChatTabProps) {
  const [channel, setChannel] = useState<string>('ALL')
  const [roomId, setRoomId] = useState<string>('')
  const [draftQuery, setDraftQuery] = useState('')
  const [submittedQuery, setSubmittedQuery] = useState('')
  const [page, setPage] = useState(1)
  const [data, setData] = useState<TelemetryChatSearchResponse>()
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [contextView, setContextView] = useState<TelemetryChatContextResponse | null>(null)
  const [contextLoading, setContextLoading] = useState(false)
  const contextReqRef = useRef(0)

  useEffect(() => {
    contextReqRef.current += 1
    setPage(1)
    setContextView(null)
    setContextLoading(false)
  }, [filter])

  useEffect(() => {
    let active = true
    setLoading(true)
    setError('')
    void telemetryApi
      .searchChat(filter, {
        q: submittedQuery || undefined,
        channel: channel === 'ALL' ? undefined : channel,
        roomId: roomId || undefined,
        page,
        pageSize: 60,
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
  }, [filter, syncToken, submittedQuery, channel, roomId, page])

  const closeContext = () => {
    contextReqRef.current += 1
    setContextLoading(false)
    setContextView(null)
  }

  const submitSearch = () => {
    closeContext()
    setPage(1)
    setSubmittedQuery(draftQuery.trim())
  }

  const insertOperator = (op: string) => {
    setDraftQuery((cur) => (cur.trim() ? `${cur.trim()} ${op}` : op))
  }

  const openContext = async (rowId: number) => {
    const reqId = ++contextReqRef.current
    setContextLoading(true)
    setError('')
    try {
      const ctx = await telemetryApi.getChatContext(rowId, 30)
      if (contextReqRef.current === reqId) setContextView(ctx)
    } catch (err) {
      if (contextReqRef.current === reqId) setError(err instanceof Error ? err.message : String(err))
    } finally {
      if (contextReqRef.current === reqId) setContextLoading(false)
    }
  }

  const countMap = new Map((data?.channels ?? []).map((c) => [c.channel, c.count]))
  const totalChannelMessages = (data?.channels ?? []).reduce((sum, c) => sum + c.count, 0)

  const displayMessages: ChatMessageDto[] = contextView ? contextView.messages : (data?.messages ?? [])
  const totalPages = Math.max(1, Math.ceil((data?.totalCount ?? 0) / (data?.pageSize ?? 60)))

  const exportCsv = () => {
    const header = ['日時(UTC)', '日付(JST)', 'チャンネル', 'ルーム', '送信者MCID', 'キャラ名', '職業', '本文']
    const rows = displayMessages.map((m) => [
      m.timestampUtc, m.dateJst, m.channel, m.roomId, m.senderMcid ?? '', m.senderAccountName ?? '', m.senderClassName ?? '', m.text,
    ])
    downloadCsv('telemetry-chat-history.csv', [header, ...rows])
  }

  let lastDate = ''

  return (
    <div className="telemetry-chat-layout">
      <aside className="telemetry-chat-sidebar" aria-label="チャットチャンネル一覧">
        <div>
          <div className="telemetry-chat-section-title">チャンネル</div>
          {CHANNEL_ORDER.map((ch) => {
            const cnt = ch === 'ALL' ? totalChannelMessages : (countMap.get(ch) ?? 0)
            const active = channel === ch && !roomId
            return (
              <button
                key={ch}
                type="button"
                className={`telemetry-channel-btn ${active ? 'is-active' : ''}`}
                onClick={() => {
                  closeContext()
                  setRoomId('')
                  setChannel(ch)
                  setPage(1)
                }}
              >
                <span>{CHANNEL_LABELS[ch] ?? ch}</span>
                <span className="telemetry-channel-count">{cnt.toLocaleString()}</span>
              </button>
            )
          })}
        </div>

        {(data?.rooms.length ?? 0) > 0 && (
          <div>
            <div className="telemetry-chat-section-title">最近のパーティ / DM</div>
            {(data?.rooms ?? []).map((room) => (
              <button
                key={room.roomId}
                type="button"
                className={`telemetry-channel-btn ${roomId === room.roomId ? 'is-active' : ''}`}
                title={room.label}
                onClick={() => {
                  closeContext()
                  setChannel(room.channel)
                  setRoomId(room.roomId)
                  setPage(1)
                }}
              >
                <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{room.label}</span>
                <span className="telemetry-channel-count">{room.messageCount}</span>
              </button>
            ))}
          </div>
        )}
      </aside>

      <section className="telemetry-chat-main" aria-label="チャット検索と履歴">
        <div className="telemetry-chat-searchbar">
          <div className="telemetry-chat-search-row">
            <input
              type="text"
              className="telemetry-chat-search-input"
              aria-label="Discord風チャット検索"
              placeholder="検索… 例: from:Alice in:party 氷耐性 after:2026-12-01"
              value={draftQuery}
              onChange={(e) => setDraftQuery(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter') submitSearch()
              }}
            />
            <button type="button" className="button button-primary" onClick={submitSearch}>検索</button>
            {(submittedQuery || roomId || contextView) && (
              <button
                type="button"
                className="button"
                onClick={() => {
                  setDraftQuery('')
                  setSubmittedQuery('')
                  setRoomId('')
                  closeContext()
                  setPage(1)
                }}
              >
                クリア
              </button>
            )}
            <button type="button" className="button" onClick={exportCsv}>CSV</button>
          </div>
          <div className="telemetry-operator-chips">
            <span style={{ fontSize: 11, color: '#8c96a6', alignSelf: 'center' }}>演算子:</span>
            {['from:', 'to:', 'in:party', 'in:whisper', 'in:command', 'world:', 'after:', 'before:'].map((op) => (
              <button key={op} type="button" className="telemetry-chip" onClick={() => insertOperator(op)}>
                {op}
              </button>
            ))}
          </div>
        </div>

        {contextView && (
          <div className="telemetry-status-banner" style={{ borderRadius: 0, borderLeft: 0, borderRight: 0 }}>
            <span>
              前後コンテキスト表示中（{CHANNEL_LABELS[contextView.channel] ?? contextView.channel} · 前後 {contextView.messages.length} 件）
            </span>
            <button type="button" className="button" onClick={closeContext}>
              検索結果へ戻る
            </button>
          </div>
        )}

        {error && <div className="telemetry-status-banner is-error">{error}</div>}

        <div className="telemetry-chat-feed">
          {loading || contextLoading ? (
            <div className="telemetry-empty">チャット履歴を検索しています…</div>
          ) : displayMessages.length === 0 ? (
            <div className="telemetry-empty">該当するメッセージがありません。</div>
          ) : (
            displayMessages.map((msg) => {
              const showDate = msg.dateJst !== lastDate
              lastDate = msg.dateJst
              const isAnchor = contextView?.anchorRowId === msg.rowId
              const senderLabel = msg.senderAccountName || msg.senderMcid || 'システム'
              return (
                <Fragment key={msg.rowId}>
                  {showDate && <div className="telemetry-chat-date-divider">{msg.dateJst}</div>}
                  <article className={`telemetry-chat-msg ${isAnchor ? 'is-anchor' : ''}`}>
                    <div className="telemetry-chat-msg-head">
                      <span className="telemetry-badge is-low">{msg.channel}</span>
                      {msg.senderAccountId ? (
                        <button
                          type="button"
                          className="telemetry-chat-sender"
                          onClick={() => onInspectPlayer(msg.senderAccountId!)}
                          title="プレイヤー統合タイムラインを開く"
                        >
                          {senderLabel}
                          {msg.senderMcid && msg.senderAccountName && msg.senderMcid !== msg.senderAccountName ? ` (${msg.senderMcid})` : ''}
                        </button>
                      ) : (
                        <strong>{senderLabel}</strong>
                      )}
                      {msg.senderClassName && (
                        <span style={{ fontSize: 11, color: '#9aa4b4' }}>
                          {msg.senderClassName}{msg.senderLevel ? ` Lv.${msg.senderLevel}` : ''}
                        </span>
                      )}
                      {msg.senderIsAdmin && <span className="telemetry-badge is-op">ADMIN</span>}
                      {msg.recipients.length > 0 && msg.channel === 'WHISPER' && (
                        <span style={{ fontSize: 11, color: '#c9a5df' }}>
                          → {msg.recipients.map((r) => r.accountName || r.mcid).join(', ')}
                        </span>
                      )}
                      <span className="telemetry-chat-time">{formatTime(msg.timestampUtc)}</span>
                      {!contextView && (
                        <button
                          type="button"
                          className="telemetry-link-btn"
                          style={{ marginLeft: 'auto' }}
                          onClick={() => void openContext(msg.rowId)}
                        >
                          前後へ移動
                        </button>
                      )}
                      {msg.senderMcid && (
                        <button
                          type="button"
                          className="telemetry-chip"
                          onClick={() => {
                            const next = `from:${msg.senderMcid}`
                            setDraftQuery(next)
                            setSubmittedQuery(next)
                            closeContext()
                            setPage(1)
                          }}
                        >
                          from:絞込
                        </button>
                      )}
                    </div>
                    <div className="telemetry-chat-text">
                      {highlightText(msg.text, data?.highlightTerms ?? [])}
                    </div>
                  </article>
                </Fragment>
              )
            })
          )}
        </div>

        {!contextView && (
          <div className="telemetry-pager">
            <span>全 {(data?.totalCount ?? 0).toLocaleString()} 件（ページ {page} / {totalPages}）</span>
            <div className="telemetry-toolbar-group">
              <button type="button" className="button" disabled={page <= 1} onClick={() => setPage((p) => Math.max(1, p - 1))}>
                前へ
              </button>
              <button type="button" className="button" disabled={page >= totalPages} onClick={() => setPage((p) => Math.min(totalPages, p + 1))}>
                次へ
              </button>
            </div>
          </div>
        )}
      </section>
    </div>
  )
}
