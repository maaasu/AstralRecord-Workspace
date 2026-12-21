import { useEffect, useState } from 'react'
import { toolJobApi, type ReleaseCandidate, type ReleaseKind, type ToolPage } from '../api/toolJobApi'
import { displayToolDate, toolError } from './ToolRunDetails'
import './releaseManagement.css'

const labels = { Api: 'API・両パック', Minestom: 'ゲーム', Filebase: 'マスタ', World: 'ワールド', Web: 'Web サイト' }
const kinds = Object.keys(labels) as ReleaseKind[]
const description = (item: ReleaseCandidate) =>
  `${displayToolDate(item.createdAtUtc)}　${item.commit?.slice(0, 9) || 'コミット不明'}　版 ${item.releaseId.slice(0, 12)}`

export function useReleaseCatalog(active: boolean) {
  const [items, setItems] = useState<ReleaseCandidate[]>([])
  const [error, setError] = useState('')
  const [revision, setRevision] = useState(0)
  const [busy, setBusy] = useState(false)
  useEffect(() => {
    if (!active) return
    const controller = new AbortController()
    setBusy(true)
    setError('')
    toolJobApi.releases(controller.signal).then(rows => {
      if (!controller.signal.aborted) setItems(rows)
    }).catch(reason => {
      if (!controller.signal.aborted) { setError(toolError(reason)); setItems([]) }
    }).finally(() => { if (!controller.signal.aborted) setBusy(false) })
    return () => controller.abort()
  }, [active, revision])
  return { items, setItems, error, busy, refresh: () => setRevision(n => n + 1) }
}

type Catalog = ReturnType<typeof useReleaseCatalog>
export function ReleasePickers({ kinds, choices, catalog, onChange, onManage }: {
  kinds: ReleaseKind[]; choices: Partial<Record<ReleaseKind, string>>; catalog: Catalog
  onChange: (kind: ReleaseKind, id: string) => void; onManage?: () => void
}) {
  return <section className="release-pickers">
    <div className="release-actions"><strong>Prod に配布する版</strong>
      <button className="text-button" type="button" disabled={catalog.busy} onClick={catalog.refresh}>候補を更新</button>
      {onManage && <button className="text-button" type="button" onClick={onManage}>リリース管理を開く ↗</button>}
    </div>
    {catalog.error && <p className="tool-note error" role="alert">{catalog.error}</p>}
    {kinds.map(kind => {
      const rows = catalog.items.filter(item => item.kind === kind && !item.legacy && item.confirmedAtUtc)
      return <label key={kind} className="tool-field"><span>{labels[kind]}の版</span>
        <select aria-label={labels[kind] + 'の版'} disabled={catalog.busy} value={choices[kind] ?? ''}
          onChange={event => onChange(kind, event.target.value)}>
          <option value="">{catalog.busy ? '取得中…' : rows.length ? '確認済みの版を選択' : '確認済みの版がありません'}</option>
          {rows.map(item => <option key={item.releaseId} value={item.releaseId}>{description(item)}{item.deployedAtUtc && '　配布歴あり'}</option>)}
        </select>
      </label>
    })}
  </section>
}

export function ReleaseManagement({ active, onOpen }: { active: boolean; onOpen: (page: ToolPage, item?: ReleaseCandidate) => void }) {
  const catalog = useReleaseCatalog(active)
  const [kind, setKind] = useState<ReleaseKind>('Minestom')
  const [selection, select] = useState('')
  const [verified, setVerified] = useState(false)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const items = catalog.items.filter(item => item.kind === kind)
    .sort((a, b) => b.createdAtUtc.localeCompare(a.createdAtUtc))
  const selected = items.find(item => item.releaseId === selection)
  const change = (id = '') => { select(id); setVerified(false); setError('') }
  const confirm = async () => {
    if (!selected || !verified || pending || catalog.busy) return
    setPending(true)
    setError('')
    try {
      catalog.setItems(await toolJobApi.confirmRelease(selected.kind, selected.releaseId))
      setVerified(false)
    } catch (reason) { setError(toolError(reason)) }
    finally { setPending(false) }
  }
  const captureWorld = async () => {
    if (pending) return
    setPending(true)
    change()
    try { catalog.setItems(await toolJobApi.captureWorld()) }
    catch (reason) { setError(toolError(reason)) }
    finally { setPending(false) }
  }
  const dev = { Minestom: 'minestom', Api: 'api-resourcepack-dev', Filebase: '03' } as const
  return <main className="tool-workspace release-management">
    <div className="tool-heading"><div><h1>リリース管理</h1>
      <p className="tool-muted">ゲーム・API・マスタ・ワールドは Dev で確認してから本番配布します。Web は単独配布後に公開サイトで確認します。</p></div>
      <div className="release-actions">
        <button type="button" className="button compact" disabled={pending || catalog.busy} onClick={() => { change(); catalog.refresh() }}>一覧を更新</button>
        <button type="button" className="button compact" onClick={() => onOpen('history')}>実行履歴を開く</button>
      </div>
    </div>
    <div className="release-actions" role="group" aria-label="リリースの種類">{kinds.map(id =>
      <button type="button" className={kind === id ? 'button primary' : 'button'} key={id} aria-pressed={kind === id}
        disabled={pending} onClick={() => { setKind(id); change() }}>{labels[id]}</button>)}
      {kind === 'World' ? <button className="button" type="button" disabled={pending || catalog.busy} onClick={() => void captureWorld()}>Dev の地形・配置を記録</button>
        : kind === 'Web' ? <button className="text-button" type="button" onClick={() => onOpen('06')}>Web 配布を開く ↗</button>
        : <button className="text-button" type="button" onClick={() => onOpen(dev[kind])}>Dev 更新を開く ↗</button>}
    </div>
    {(catalog.error || error) && <p className="tool-note error" role="alert">{catalog.error || error}</p>}
    <section className="tool-panel">
      <h2>1　{kind === 'Web' ? '配布済みの Web 版を選択' : 'Dev の候補を選択'}</h2>
      {kind === 'World' && <p className="tool-muted">メンテナンスで有効な地形の内容と配置 DB の revision を記録します。記録中や確認後の編集は避けてください。変更した場合は再記録が必要です。</p>}
      {catalog.busy ? <p role="status">リリース候補を取得しています…</p> : items.length ?
        <div className="tool-table-wrap"><table className="tool-table">
          <thead><tr><th>作成日時</th><th>コミット</th><th>版 ID</th><th>動作確認</th><th>本番配布</th></tr></thead>
          <tbody>{items.map(item => <tr key={item.releaseId} aria-selected={selection === item.releaseId}>
            <td><label><input type="radio" name="release-id" disabled={pending || item.legacy} checked={selection === item.releaseId}
              aria-label={description(item)} onChange={() => change(item.releaseId)} /> {displayToolDate(item.createdAtUtc)}</label></td>
            <td><code title={item.commit}>{item.commit?.slice(0, 9) || '不明'}</code></td>
            <td><code title={item.releaseId}>{item.releaseId.slice(0, 12)}</code></td>
            <td>{item.legacy ? '定義なし・Dev 再更新が必要' : item.confirmedAtUtc ? displayToolDate(item.confirmedAtUtc) : '未確認'}</td>
            <td>{item.deployedAtUtc ? displayToolDate(item.deployedAtUtc) : '未配布'}</td>
          </tr>)}</tbody>
        </table></div> : !catalog.error && <p className="tool-empty">まだ候補がありません。{kind === 'World' ? 'Dev の地形・配置を記録してください。' : kind === 'Web' ? 'Web の配布後に一覧を更新してください。' : 'Dev に配布した後、一覧を更新してください。'}</p>}
    </section>
    {selected && <section className="tool-panel">
      <h2>2　{labels[kind]}の動作確認</h2>
      <p className="tool-muted">選択版　<code>{selected.releaseId}</code></p>
      {selected.confirmedAtUtc ? <p className="release-confirmed">確認済み　{displayToolDate(selected.confirmedAtUtc)}</p> :
        <div className="release-actions"><label className="tool-checkbox">
          <input type="checkbox" checked={verified} disabled={pending} onChange={event => setVerified(event.target.checked)} />
          <span>選択した版を {kind === 'Web' ? '公開サイト' : 'Dev'} で動作確認しました</span></label>
          <button className="button" type="button" disabled={pending || !verified || catalog.busy} onClick={() => void confirm()}>確認を記録</button>
        </div>}
      {kind === 'Web' ? <p className="tool-muted">確認後、この版をリリースノートに紐付けられます。</p> : <>
      <h2>3　Prod の配布計画</h2>
      <p className="tool-muted">{kind === 'Api' ? 'API と両パックを保存済みの版から配布します。' :
        'メンテナンス配布で反映対象を選択してください。本体・スクリプトはゲームの版、マスタ投入はマスタの版、地形と配置 DB はワールド版が必要です。'} 画面を開くだけでは配布は始まりません。</p>
      <button type="button" className="button primary" disabled={catalog.busy || !selected.confirmedAtUtc}
        onClick={() => onOpen(kind === 'Api' ? '05' : '16', selected)}>選択版で Prod 配布画面を開く</button></>}
    </section>}
  </main>
}
