import { useEffect, useState } from 'react'
import { request } from '../api/editorApi'
import type { ReleaseKind } from '../api/toolJobApi'
import { useConfirmationDialog } from './ConfirmationDialog'
import { useReleaseCatalog } from './ReleaseManagement'
import { displayToolDate, toolError } from './ToolRunDetails'
import './ReleaseNotes.css'

const kinds: Record<ReleaseKind, string> = { Api: 'API・両パック', Minestom: 'ゲーム', Filebase: 'マスタ', World: 'ワールド', Web: 'Web サイト' }
const base = '/api/release-notes'
type Text = {
  slug: string; version: string; title: string; summary: string; body: string; publishedAt: string
  releases: { kind: ReleaseKind; releaseId: string }[]
}
type Entry = {
  fileName: string; revision: string; published: boolean; draft: boolean; notifyDiscord: boolean; text: Text
}
type Preview = { html: string; releaseUrl: string }
type Props = { active: boolean; onDirtyChange?: (dirty: boolean) => void; onManage?: () => void }
const initial = (): Text => ({
  slug: '', version: '', title: '', summary: '', body: '', releases: [],
  publishedAt: new Date(Date.now() + 9 * 3600000).toISOString().slice(0, 19) + '+09:00',
})
function phase(item: Entry) {
  return item.draft ? item.published ? '修正中' : '下書き' : '公開済み'
}

export function ReleaseNotes({ active, onDirtyChange, onManage }: Props) {
  const catalog = useReleaseCatalog(active)
  const { confirm, dialog } = useConfirmationDialog()
  const [entries, setEntries] = useState<Entry[]>([])
  const [current, setCurrent] = useState<Entry>()
  const [form, setForm] = useState<Text>(initial)
  const [preview, setPreview] = useState<Preview>()
  const [changed, setChanged] = useState(false)
  const [loaded, setLoaded] = useState(false)
  const [busy, setBusy] = useState(false)
  const [discord, setDiscord] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const ready = form.releases.length > 0 && form.releases.every(link =>
    catalog.items.some(row => row.kind === link.kind && row.releaseId === link.releaseId && row.confirmedAtUtc && row.deployedAtUtc))
  const canPublish = ready && !busy && !catalog.busy && !changed && current?.draft && preview

  useEffect(() => { onDirtyChange?.(changed) }, [changed, onDirtyChange])
  function show(note?: Entry) {
    setCurrent(note)
    setForm(note?.text ?? initial())
    setChanged(false)
    setDiscord(false)
    setPreview(undefined)
    setMessage('')
    setError('')
  }
  function edit(patch: Partial<Text>) {
    const next = { ...form, ...patch }
    setForm(next)
    setChanged(JSON.stringify(next) !== JSON.stringify(current?.text))
    setPreview(undefined)
    setDiscord(false)
    setMessage('')
    setError('')
  }
  async function switchTo(note?: Entry) {
    if (changed && !await confirm('このノートの未保存の変更を破棄して切り替えますか？')) return
    show(note)
  }
  async function load(signal?: AbortSignal) {
    if (changed && !await confirm('未保存の変更を破棄して一覧を読み直しますか？')) return
    setBusy(true)
    try {
      const items = await request<Entry[]>(base, { cache: 'no-store', signal })
      if (signal?.aborted) return
      setEntries(items)
      setLoaded(true)
      show(items.find(item => item.fileName === current?.fileName) ?? items[0])
    } catch (reason) {
      if (!signal?.aborted) setError(toolError(reason))
    } finally { if (!signal?.aborted) setBusy(false) }
  }
  useEffect(() => {
    if (!active || loaded) return
    const controller = new AbortController()
    void load(controller.signal)
    return () => controller.abort()
  }, [active, loaded])

  async function run(action: 'preview' | 'draft' | 'publish') {
    if (busy) return
    if (action === 'publish') {
      if (!canPublish || !await confirm(
        '「' + form.title + '」を公開サイトに反映します。' +
        (discord ? '次回の同期で Discord への通知も依頼します。' : 'Discord への通知は依頼しません。'),
        { title: 'v' + form.version + ' を公開しますか？', confirmLabel: discord ? '公開して通知を依頼' : 'Web に公開' })) return
    }
    setBusy(true)
    setError('')
    setMessage('')
    try {
      if (action === 'preview') {
        setPreview(await request<Preview>(base + '/preview', { method: 'POST', body: JSON.stringify(form) }))
        return
      }
      const revision = { fileName: current?.fileName, revision: current?.revision }
      const update = await request<Entry>(base + '/' + action, {
        method: action === 'draft' ? 'PUT' : 'POST',
        body: JSON.stringify(action === 'draft' ? { ...revision, text: form } : {
          ...revision, confirmed: true, notifyDiscord: discord, discordSlug: discord ? form.slug : null,
        }),
      })
      setEntries(items => [update, ...items.filter(item => item.fileName !== update.fileName)]
        .sort((a, b) => b.text.publishedAt.localeCompare(a.text.publishedAt)))
      show(update)
      setMessage(action === 'draft' ? '下書きを保存しました。内容をプレビューしてから公開してください。'
        : '原本と Web に反映しました。' + (discord ? 'Discord 通知は次回の同期後に処理されます。' : ''))
    } catch (reason) { setError(toolError(reason)) }
    finally { setBusy(false) }
  }

  return <section className="release-notes" aria-label="リリースノート">
    <header>
      <h2>リリースノート</h2>
      <button type="button" className="button compact" disabled={busy} onClick={() => void load()}>一覧を再読込</button>
      <button type="button" className="button compact primary" disabled={busy || !loaded} onClick={() => void switchTo()}>＋ 新規作成</button>
    </header>
    {error && <p role="alert">{error}</p>}
    {message && <p role="status">{message}</p>}
    <div className="rn-layout">
      <nav aria-label="記事一覧">
        {entries.map(item => <button type="button" key={item.fileName}
          disabled={busy} aria-current={current === item} onClick={() => void switchTo(item)}>
          <span>v{item.text.version}　{item.text.publishedAt.slice(0, 10)}</span>
          <b data-draft={item.draft}>{phase(item)}</b>
          <strong>{item.text.title}</strong>
        </button>)}
        {loaded && !entries.length && <p>最初のノートを作成できます。</p>}
      </nav>
      {loaded && <main>
        <div className="rn-actions">
          <strong>{current ? phase(current) : '新規作成'}{changed && ' ・ 未保存'}</strong>
          <button type="button" className="button compact" disabled={busy || !changed} onClick={() => void run('draft')}>下書き保存</button>
          <button type="button" className="button compact" disabled={busy}
            onClick={() => preview ? setPreview(undefined) : void run('preview')}>{preview ? '編集に戻る' : 'プレビュー'}</button>
        </div>
        {preview ? <article>
          <small>v{form.version}　{form.publishedAt.slice(0, 16).replace('T', ' ')} JST</small>
          <h2>{form.title}</h2><p>{form.summary}</p>
          {/* サーバーが Web と同じレンダラーで検証し、許可したタグの文字列だけを返す。属性・画像・リンク先は含まない。 */}
          <div dangerouslySetInnerHTML={{ __html: preview.html }} />
          <code>{preview.releaseUrl}</code>
        </article> : <fieldset disabled={busy}>
          <div className="rn-metadata">
            <label>公開バージョン<input value={form.version} disabled={!!current} placeholder="0.1.8" onChange={e => edit({ version: e.target.value })} /></label>
            <label>公開日時（日本時間）<input type="datetime-local" step="1" value={form.publishedAt.slice(0, 19)}
              onChange={e => edit({ publishedAt: e.target.value.padEnd(19, ':00') + '+09:00' })} /></label>
          </div>
          <label>公開 URL の末尾<input value={form.slug} disabled={current?.published} maxLength={80} placeholder="new-adventure" onChange={e => edit({ slug: e.target.value })} /></label>
          <label>タイトル<input value={form.title} maxLength={200} onChange={e => edit({ title: e.target.value })} /></label>
          <label>概要<input value={form.summary} maxLength={500} placeholder="お知らせ一覧に表示する説明" onChange={e => edit({ summary: e.target.value })} /></label>
          <label>本文（Markdown）<textarea rows={9} value={form.body} maxLength={50000} placeholder="## 今回の変更" onChange={e => edit({ body: e.target.value })} /></label>
          <small>プレイヤー向けの変更点をご記入ください。画像・HTML・内部情報は掲載できません。</small>
        </fieldset>}
        <div className="rn-actions"><h3>対象のリリース</h3>
          <button type="button" className="text-button" onClick={catalog.refresh} disabled={catalog.busy || busy}>候補を更新</button>
          {onManage && <button type="button" className="text-button" onClick={onManage}>リリース管理を開く ↗</button>}
        </div>
        {catalog.error && <p role="alert">{catalog.error}</p>}
        <fieldset disabled={busy || catalog.busy || !!preview}>
          {(Object.keys(kinds) as ReleaseKind[]).map(kind => {
            const rows = catalog.items.filter(row => row.kind === kind)
            const id = form.releases.find(row => row.kind === kind)?.releaseId
            return <label key={kind} className="rn-version">{kinds[kind]}
              <select value={id ?? ''} onChange={e => edit({ releases: [...form.releases.filter(row => row.kind !== kind),
                ...(e.target.value ? [{ kind, releaseId: e.target.value }] : [])] })}>
                <option value="">対象外</option>
                {id && !rows.some(row => row.releaseId === id) && <option value={id}>記録を確認できません　{id.slice(0, 12)}</option>}
                {rows.map(row => <option value={row.releaseId} key={row.releaseId}>
                  {row.deployedAtUtc ? '本番配布済み' : row.confirmedAtUtc ? '確認済み' : '未確認'}　{displayToolDate(row.createdAtUtc)}　{row.commit?.slice(0, 9)}　{row.releaseId.slice(0, 12)}
                </option>)}
              </select>
            </label>
          })}
        </fieldset>
        <section className="rn-publish">
          {!ready && <p>公開には確認・本番配布済みの版を1種類以上選択してください。下書きは未配布でも保存できます。</p>}
          {ready && !canPublish && <p>公開する変更を下書き保存し、プレビューで内容を確認してください。</p>}
          <label><input type="checkbox" checked={discord} disabled={!canPublish} onChange={e => setDiscord(e.target.checked)} />Discord にも通知を依頼する</label>
          <small>Web は公開後すぐに反映されます。通知は Web の次回同期時に処理されます（既定15分間隔）。同じ URL の通知は再送されません。</small>
          <button className="button primary" type="button" disabled={!canPublish} onClick={() => void run('publish')}>公開を確認</button>
        </section>
      </main>}
    </div>
    {dialog}
  </section>
}
