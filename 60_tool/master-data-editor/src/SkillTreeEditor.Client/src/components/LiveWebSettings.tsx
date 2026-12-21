import { useCallback, useEffect, useState } from 'react'
import { request } from '../api/editorApi'
import { useConfirmationDialog } from './ConfirmationDialog'
import './LiveWebSettings.css'

const environments = { dev: 'Dev（開発）', prod: 'Prod（本番）' } as const
const statuses = {
  ready: 'Dev API に接続できました',
  missing: 'Dev の接続設定がありません',
  denied: 'Dev API が認証を拒否しました',
  unreachable: 'Dev API に接続できません',
  invalid: 'Dev の設定または応答を確認できません',
}
type Target = keyof typeof environments
type Snapshot = { target: Target; revision: string; devStatus: keyof typeof statuses }

export function LiveWebSettings({ active }: { active: boolean }) {
  const [current, setCurrent] = useState<Snapshot>()
  const [choice, setChoice] = useState<Target>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')
  const { confirm, dialog } = useConfirmationDialog()
  const load = useCallback(async (signal?: AbortSignal, change?: Pick<Snapshot, 'target' | 'revision'>) => {
    setBusy(true)
    setError('')
    setMessage('')
    try {
      const result = await request<Snapshot>('/api/live-web', change
        ? { method: 'PUT', body: JSON.stringify(change) }
        : { signal, cache: 'no-store' })
      if (signal?.aborted) return
      setCurrent(result)
      setChoice(result.target)
      if (change) setMessage('保存しました。次に開く画面から新しい参照先を使います。')
    } catch (reason) {
      if (signal?.aborted) return
      setCurrent(undefined)
      setError(reason instanceof Error ? reason.message : 'Web の設定を取得できませんでした。')
    } finally {
      if (!signal?.aborted) setBusy(false)
    }
  }, [])
  useEffect(() => {
    if (!active) return
    const controller = new AbortController()
    void load(controller.signal)
    return () => controller.abort()
  }, [active, load])

  async function apply() {
    if (!current || !choice || choice === current.target || busy) return
    const label = environments[choice]
    if (await confirm('全利用者のスキルツリーの保存先も ' + label + ' に変わります。開いたままの編集画面では再読み込みが必要です。', {
      title: 'Web の参照先を切り替えますか？', confirmLabel: label + ' に切り替える',
    })) await load(undefined, { target: choice, revision: current.revision })
  }

  return <section className="live-web" aria-label="Web の参照先設定">
    <article>
      <header>
        <h2>Web の参照先設定</h2>
        <button type="button" className="button compact" disabled={busy} onClick={() => void load()}>再確認</button>
      </header>
      <p>同じ URL を使うすべての利用者に反映されます。Web の再起動は不要です。</p>
      <div className="lw-current" role="status">
        <span>現在の参照先</span>
        <strong data-target={current?.target}>{busy ? '確認中…' : current ? environments[current.target] : '未確認'}</strong>
      </div>
      {error && <p role="alert">{error}</p>}
      {current && <>
        <fieldset disabled={busy}>
          <legend>切替先</legend>
          {(Object.keys(environments) as Target[]).map(id =>
            <label key={id} data-target={id}>
              <input type="radio" name="live-web-reference" checked={choice === id}
                disabled={id === 'dev' && current.devStatus !== 'ready'} onChange={() => setChoice(id)} />
              {environments[id]}
            </label>)}
        </fieldset>
        <p className={current.devStatus !== 'ready' ? 'lw-warning' : ''}>{statuses[current.devStatus]}。デスクトップからの確認結果です。</p>
        <button type="button" className="button primary" disabled={busy || current.target === choice} onClick={() => void apply()}>参照先を切り替える</button>
        {message && <p role="status">{message}</p>}
      </>}
      <dl>
        <dt>選択した環境を使う機能</dt>
        <dd>マイページのゲーム進行、スキルツリーの表示・習得・取消、討伐モブ図鑑</dd>
        <dt>引き続き Prod を使う機能</dt>
        <dd>ログイン・権限、公開プロフィールと公開設定、特典・決済、建築、管理、お知らせなど</dd>
      </dl>
      <p>データは移行されません。切替前に送信済みの操作は、送信した環境に残ります。</p>
      {dialog}
    </article>
  </section>
}
