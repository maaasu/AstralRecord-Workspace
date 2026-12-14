import { useEffect, useRef, useState } from 'react'
import { Modal } from '../Modal'
import { canUseDesktopFolderPicker, pickDesktopFolder, telemetryApi } from '../../api/telemetryApi'
import type { TelemetryConfigResponse, TelemetrySourceConfigItem } from '../../types/telemetry'

interface TelemetryConfigModalProps {
  config: TelemetryConfigResponse
  onClose: () => void
  onUpdated: (next: TelemetryConfigResponse, syncAfter: boolean) => void
  onRebuildCache: () => Promise<void>
}

export function TelemetryConfigModal({ config, onClose, onUpdated, onRebuildCache }: TelemetryConfigModalProps) {
  const [rows, setRows] = useState<TelemetrySourceConfigItem[]>(() =>
    config.sources.map((s) => ({ id: s.id, label: s.label, path: s.path, enabled: s.enabled })),
  )
  const [saving, setSaving] = useState(false)
  const [rebuilding, setRebuilding] = useState(false)
  const [browsing, setBrowsing] = useState(false)
  const [error, setError] = useState('')
  const desktopPicker = canUseDesktopFolderPicker()
  const pickerAbortRef = useRef<AbortController | null>(null)

  useEffect(() => {
    return () => {
      pickerAbortRef.current?.abort()
    }
  }, [])

  const addRow = (preset?: Partial<TelemetrySourceConfigItem>) => {
    const idx = rows.length + 1
    setRows((current) => [
      ...current,
      {
        id: preset?.id ?? `server${idx}`,
        label: preset?.label ?? `サーバー ${idx}`,
        path: preset?.path ?? '',
        enabled: preset?.enabled ?? true,
      },
    ])
  }

  const updateRow = (index: number, patch: Partial<TelemetrySourceConfigItem>) => {
    setRows((current) => current.map((row, i) => (i === index ? { ...row, ...patch } : row)))
  }

  const removeRow = (index: number) => {
    setRows((current) => current.filter((_, i) => i !== index))
  }

  const browseFolder = async (index: number) => {
    if (browsing) return
    const controller = new AbortController()
    pickerAbortRef.current?.abort()
    pickerAbortRef.current = controller
    setBrowsing(true)
    try {
      const selected = await pickDesktopFolder('テレメトリ出力フォルダを選択', rows[index]?.path, { signal: controller.signal })
      if (!controller.signal.aborted && selected) {
        updateRow(index, { path: selected })
      }
    } finally {
      if (pickerAbortRef.current === controller) {
        pickerAbortRef.current = null
        setBrowsing(false)
      }
    }
  }

  const handleSave = async (syncAfter: boolean) => {
    setSaving(true)
    setError('')
    try {
      const updated = await telemetryApi.saveConfig(rows)
      onUpdated(updated, syncAfter)
      onClose()
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err))
    } finally {
      setSaving(false)
    }
  }

  const handleRebuild = async () => {
    setRebuilding(true)
    setError('')
    try {
      await onRebuildCache()
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err))
    } finally {
      setRebuilding(false)
    }
  }

  const formatBytes = (bytes: number) => {
    if (bytes < 1024) return `${bytes} B`
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
    return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
  }

  return (
    <Modal ariaLabel="テレメトリ参照フォルダ設定" className="telemetry-config-modal" onClose={onClose} closeDisabled={saving || rebuilding}>
      <header className="modal-header">
        <h2>テレメトリ参照フォルダ設定</h2>
        <button type="button" className="button" disabled={saving || rebuilding} onClick={onClose}>閉じる</button>
      </header>
      <div className="telemetry-modal-body">
        {error && <div className="telemetry-status-banner is-error" role="alert">{error}</div>}

        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>サーバーのテレメトリフォルダ一覧</h3>
            <button type="button" className="button" onClick={() => addRow()}>＋ フォルダを追加</button>
          </div>
          <p style={{ margin: 0, color: 'var(--muted, #9aa4b4)', fontSize: 12 }}>
            サーバー実行フォルダ（例: <code>C:\server\AstralRecord-Dev\99_Dev</code>）またはその配下の <code>telemetry</code> フォルダを指定します。UNC パス（<code>\\MC-01\mc-01\10_Prod\telemetry</code>）にも対応しています。
          </p>

          {rows.length === 0 ? (
            <div className="telemetry-empty">参照元フォルダがまだ登録されていません。「＋ フォルダを追加」または下の自動検出候補から追加してください。</div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              {rows.map((row, index) => {
                const status = config.sources.find((s) => s.id === row.id)
                return (
                  <div key={index} style={{ display: 'flex', flexDirection: 'column', gap: 4, padding: 8, borderRadius: 6, background: 'rgba(255,255,255,0.03)', border: '1px solid var(--border, #353b45)' }}>
                    <div className="telemetry-source-row">
                      <input
                        type="text"
                        aria-label={`参照元ID ${index + 1}`}
                        placeholder="ID (例: prod)"
                        value={row.id}
                        onChange={(e) => updateRow(index, { id: e.target.value })}
                      />
                      <input
                        type="text"
                        aria-label={`表示名 ${index + 1}`}
                        placeholder="表示名 (例: 本番)"
                        value={row.label}
                        onChange={(e) => updateRow(index, { label: e.target.value })}
                      />
                      <input
                        type="text"
                        aria-label={`フォルダパス ${index + 1}`}
                        placeholder="C:\server\...\telemetry または \\MC-01\..."
                        value={row.path}
                        onChange={(e) => updateRow(index, { path: e.target.value })}
                      />
                      {desktopPicker && (
                        <button type="button" className="button" disabled={browsing} onClick={() => void browseFolder(index)}>
                          {browsing ? '選択中…' : '参照…'}
                        </button>
                      )}
                      <label style={{ display: 'inline-flex', alignItems: 'center', gap: 4, fontSize: 12 }}>
                        <input
                          type="checkbox"
                          checked={row.enabled}
                          onChange={(e) => updateRow(index, { enabled: e.target.checked })}
                        />
                        有効
                      </label>
                      <button type="button" className="button" onClick={() => removeRow(index)}>削除</button>
                    </div>
                    {status && (
                      <div style={{ display: 'flex', flexWrap: 'wrap', gap: 10, fontSize: 11.5, color: status.reachable ? '#98c379' : '#f28b94' }}>
                        <span>{status.reachable ? '● オンライン' : `● オフライン: ${status.error ?? '到達不可'}`}</span>
                        {status.reachable && (
                          <>
                            <span>ファイル: {status.fileCount} 件</span>
                            {status.earliestDate && status.latestDate && (
                              <span>期間: {status.earliestDate} 〜 {status.latestDate}</span>
                            )}
                            <span>
                              キャッシュ済: 戦闘 {status.cachedEncounters} / チャット {status.cachedChatMessages} / 攻略 {status.cachedChallenges}
                            </span>
                          </>
                        )}
                      </div>
                    )}
                  </div>
                )
              })}
            </div>
          )}
        </div>

        {config.detectedCandidates.length > 0 && (
          <div className="telemetry-card">
            <div className="telemetry-card-head">
              <h3>自動検出されたサーバーフォルダ</h3>
            </div>
            <div className="telemetry-alert-list">
              {config.detectedCandidates.map((cand) => {
                const exists = rows.some((r) => r.id === cand.suggestedId || r.path.toLowerCase() === cand.path.toLowerCase())
                return (
                  <div key={cand.path} className="telemetry-alert-row">
                    <div className="telemetry-alert-main">
                      <strong>{cand.suggestedLabel}</strong>
                      <span>
                        <code>{cand.path}</code>（ファイル {cand.fileCount} 件）
                      </span>
                    </div>
                    <button
                      type="button"
                      className="button"
                      disabled={exists}
                      onClick={() => addRow({ id: cand.suggestedId, label: cand.suggestedLabel, path: cand.path, enabled: true })}
                    >
                      {exists ? '登録済み' : '追加'}
                    </button>
                  </div>
                )
              })}
            </div>
          </div>
        )}

        <div className="telemetry-card">
          <div className="telemetry-card-head">
            <h3>設定・ローカルインデックスキャッシュ情報</h3>
            <button type="button" className="button" disabled={rebuilding} onClick={() => void handleRebuild()}>
              {rebuilding ? '再構築中…' : 'キャッシュを完全再構築'}
            </button>
          </div>
          <div style={{ fontSize: 12, color: 'var(--muted, #9aa4b4)', display: 'flex', flexDirection: 'column', gap: 4 }}>
            <div>設定保存先（Git 管理外）: <code>{config.settingsFilePath}</code></div>
            <div>SQLite キャッシュ: <code>{config.cacheDatabasePath}</code>（{formatBytes(config.cacheSizeBytes)}）</div>
            {config.lastSyncedAtUtc && <div>最終同期: {new Date(config.lastSyncedAtUtc).toLocaleString('ja-JP')}</div>}
          </div>
        </div>
      </div>
      <footer className="modal-footer" style={{ display: 'flex', justifyContent: 'flex-end', gap: 8 }}>
        <button type="button" className="button" disabled={saving || rebuilding} onClick={onClose}>キャンセル</button>
        <button type="button" className="button" disabled={saving || rebuilding} onClick={() => void handleSave(false)}>
          保存のみ
        </button>
        <button type="button" className="button button-primary" disabled={saving || rebuilding} onClick={() => void handleSave(true)}>
          {saving ? '保存中…' : '保存して今すぐ同期'}
        </button>
      </footer>
    </Modal>
  )
}
