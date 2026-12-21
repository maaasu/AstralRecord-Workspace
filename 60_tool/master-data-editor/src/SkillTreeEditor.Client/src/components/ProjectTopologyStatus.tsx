import { useEffect, useState } from 'react'
import type { DesktopBridge } from '../docking/DockWorkspace'
import { services, type Environment, type ServiceId } from './ProjectTopologyData'

type Check = { id: ServiceId; state: 'ok' | 'unknown' | 'failed'; detail: string }
type Database = {
  id: Environment; key: string; server: string; name: string; user: string
  authentication: string; hasPassword: boolean; source: string
}
type Result = { checkedAt: string; services: Check[]; databases: Database[] }
const environments = { dev: 'Dev API', prod: 'Prod API', placement: '配置 API' }
const machines = {
  'DEV-01': '開発・配置の編集',
  'MC-01': '共通入口・本番ゲーム',
  'APP-01': 'API・DB・Web・運転管理',
}
const checkState = { ok: '接続可', unknown: '未確認', failed: '接続失敗' }

export function useProjectStatus(desktop: DesktopBridge | undefined, active: boolean) {
  const [started, setStarted] = useState(false)
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<Result>()
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)
  const available = Boolean(desktop?.addEventListener && desktop.removeEventListener)
  useEffect(() => { if (active) setStarted(true) }, [active])
  useEffect(() => {
    if (!started || !desktop?.addEventListener || !desktop.removeEventListener) return
    const requestId = 'topology-' + crypto.randomUUID()
    setBusy(true)
    setMessage('')
    setResult(undefined)
    const finish = () => {
      window.clearTimeout(timer)
      desktop.removeEventListener?.('message', receive)
    }
    const failed = () => {
      finish()
      setBusy(false)
      setMessage('応答を確認できませんでした。デスクトップ版の更新と接続を確認してください。')
    }
    const receive = (event: MessageEvent) => {
      let value = event.data
      if (typeof value === 'string') {
        try { value = JSON.parse(value) } catch { return }
      }
      if (value?.type !== 'project-status' || value.requestId !== requestId) return
      if (!Array.isArray(value.services) || !Array.isArray(value.databases) || !Number.isFinite(Date.parse(value.checkedAt))) {
        failed()
        return
      }
      finish()
      setBusy(false)
      setResult(value)
    }
    const timer = window.setTimeout(failed, 30000)
    desktop.addEventListener('message', receive)
    try { desktop.postMessage({ type: 'project-status', requestId }) } catch { failed() }
    return finish
  }, [desktop, started, revision])
  return {
    result, busy, refresh: available ? () => setRevision(r => r + 1) : undefined,
    summary: !available ? '未確認 ・ 実機確認はデスクトップ版で利用できます。' : message || (result
      ? '確認日時　' + new Date(result.checkedAt).toLocaleString('ja-JP') : '接続状況を確認中…'),
  }
}

export function ProjectTopologyStatus({ desktop, status, environment, onEnvironment }: {
  desktop?: DesktopBridge; status: ReturnType<typeof useProjectStatus>
  environment: Environment; onEnvironment: (value: Environment) => void
}) {
  const databases = status.result?.databases.filter(item => item.id === environment) ?? []
  return <section className="pt-scroll pt-checks" aria-label="実機確認">
    <div className="pt-line"><h2>サービスの疎通</h2><span role="status">{status.summary}</span>
      {status.refresh && <button type="button" className="button compact" disabled={status.busy} onClick={status.refresh}>再確認</button>}
    </div>
    <p>公開 Web と Control は HTTPS、その他は TCP の疎通を確認します。Prod・Lobby は MC-01 内部からのみ接続できる場合があり、未応答でも停止とは限りません。ログイン・稼働状態・配布済みの版は未確認です。</p>
    <div className="pt-machines">{Object.entries(machines).map(([machine, role]) =>
      <section key={machine}><h3>{machine}</h3><p>{role}</p>
        {Object.entries(services).filter(([, [host]]) => host === machine).map(([id, [, name, port]]) => {
          const check = status.result?.services.find(item => item.id === id)
          return <div key={id} className="pt-check"><span>{name} {port && <code>:{port}</code>}</span>
            <strong className={check?.state}>{checkState[check?.state ?? 'unknown']}</strong>
            {check?.detail && <small>{check.detail}</small>}
          </div>
        })}
      </section>)}</div>
    <div className="pt-line"><h2>DB 接続設定</h2>
      <select aria-label="接続元の API" value={environment} onChange={event => onEnvironment(event.target.value as Environment)}>
        {Object.entries(environments).map(([id, label]) => <option key={id} value={id}>{label}</option>)}
      </select>
      {desktop && (environment !== 'placement' || databases.length > 0) && <button className="button compact" type="button" onClick={() => desktop.postMessage({ type: 'project-settings', id: environment })}>接続設定の場所を開く</button>}
    </div>
    <p>{environment === 'placement' ? 'DEV-01' : 'APP-01'} の {environments[environment]} が使う接続ユーザーです。PC の管理者アカウントとは区別してください。設定は配置先の appsettings.json の ConnectionStrings にあります。</p>
    {environment === 'placement' && <p>配置 API の接続設定は DEV-01 上のデスクトップ版でのみ確認できます。</p>}
    {databases.length > 0 ? databases.map(db =>
      <section key={db.key} className="pt-database">
        <div><h3>{db.name || 'DB 名未確認'}</h3><code>{db.server}</code></div>
        <div>接続ユーザー　<strong>{db.user || '指定なし'}</strong><br />認証方式　{db.authentication || '未確認'}</div>
        <div><code>ConnectionStrings:{db.key}</code><br />{db.source}</div>
        <div>{db.hasPassword && desktop
          ? <button type="button" className="button compact" onClick={() => desktop.postMessage({ type: 'project-credential', id: environment, key: db.key })}>パスワードを確認</button>
          : 'パスワードの設定なし'}</div>
      </section>) : <p className="pt-alert">{environments[environment]} の接続設定は{status.busy ? '確認中です。' : status.result ? '読み取れませんでした。' : '未確認です。'}</p>}
  </section>
}
