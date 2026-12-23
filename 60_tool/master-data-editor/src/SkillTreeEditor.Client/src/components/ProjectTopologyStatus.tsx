import { useEffect, useState } from 'react'
import { DockIcon } from '../docking/DockIcon'
import type { DesktopBridge } from '../docking/DockWorkspace'
import { services, type Environment, type ServiceId } from './ProjectTopologyData'

type Check = { id: ServiceId | 'devPlacement' | 'prodPlacement'; state: 'ok' | 'unknown' | 'failed'; detail: string }
type Database = {
  id: Environment; key: string; server: string; name: string; user: string
  authentication: string; hasPassword: boolean; source: string
}
type Result = { checkedAt: string; services: Check[]; databases: Database[] }
const environments = { dev: 'Dev API', prod: 'Prod API' }
const machines = {
  'DEV-01': '開発・Minestom Dev',
  'MC-01': '共通入口・本番ゲーム',
  'APP-01': 'API・DB・Web・運転管理',
}
const checkState = { ok: '接続可', unknown: '未確認', failed: '接続失敗' }

const stateIcons = { ok: 'M5 10l3 3 7-7', unknown: 'M6 10h8', failed: 'M7 7l6 6m0-6-6 6' }

function State({ value }: { value: Check['state'] }) {
  return <strong className={'pt-state ' + value}>
    <svg viewBox="0 0 20 20" aria-hidden="true"><circle cx="10" cy="10" r="8.5" /><path d={stateIcons[value]} /></svg>
    {checkState[value]}
  </strong>
}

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

function MigrationChecks({ result }: { result?: Result }) {
  const find = (id: Environment, key: string) => result?.databases.find(db => db.id === id && db.key === key)
  const dev = find('dev', 'Management')
  const prod = find('prod', 'Management')
  const devPlacement = result?.services.find(item => item.id === 'devPlacement')
  const placement = result?.services.find(item => item.id === 'prodPlacement')
  const expected = [
    ['dev', 'Management', 'ManagementDB'], ['prod', 'Management', 'ManagementDB'],
    ['dev', 'SqlServer', 'AstralRecord_Dev'], ['prod', 'SqlServer', 'AstralRecord'],
    ['dev', 'History', 'HistoryDB_Dev'], ['prod', 'History', 'HistoryDB'],
    ['dev', 'MasterData', 'MasterDataDB_Dev'], ['prod', 'MasterData', 'MasterDataDB'],
  ] as const
  const databases = expected.map(([id, key]) => find(id, key))
  const mismatch = expected.some(([, , name], i) => databases[i] && databases[i]?.name.toLowerCase() !== name.toLowerCase())
    || new Set(databases.flatMap(db => db ? [db.server.toLowerCase()] : [])).size > 1
  const databaseState = mismatch ? 'failed' : databases.every(Boolean) ? 'ok' : 'unknown'
  const devDestination = find('dev', 'WorldPlacementDev')
  const devPlacementState = devPlacement?.state === 'failed' || devDestination && devDestination.name.toLowerCase() !== 'worldplacementdevdb'
    || !devDestination && result?.databases.some(db => db.id === 'dev') ? 'failed'
    : devPlacement?.state === 'ok' && devDestination ? 'ok' : 'unknown'
  const destination = find('prod', 'WorldPlacement')
  const placementState = placement?.state === 'failed' || destination && destination.name.toLowerCase() !== 'worldplacementdb'
    || !destination && result?.databases.some(db => db.id === 'prod') ? 'failed'
    : placement?.state === 'ok' && destination ? 'ok' : 'unknown'
  const label = { failed: '要移行', unknown: '未確認', ok: '設定一致' }
  return <section className="pt-migration" aria-label="移行先との照合">
    <h2>移行先との照合</h2>
    <p>配置ファイルをもとに移行後の設計と比較します。設定が一致しても、DB の中身や稼働中のプロセスへの反映までは確認できません。</p>
    <div><strong className={databaseState}>{label[databaseState]}</strong><b>運営 DB と各環境の DB</b>
      <span>Management 接続　Dev は {dev?.name || '未確認'} ／ Prod は {prod?.name || '未確認'}。両方とも同じ SQL Server の ManagementDB が必要です。</span>
    </div>
    <div><strong className={devPlacementState}>{label[devPlacementState]}</strong><b>Dev の配置先</b>
      <span>{devPlacement?.detail ?? 'DEV-01 の設定は未確認です。'} Dev API の WorldPlacementDev 接続は {devDestination?.name ?? '未確認'} です。移行先は WorldPlacementDevDB です。</span>
    </div>
    <div><strong className={placementState}>{label[placementState]}</strong><b>本番の配置先</b>
      <span>{placement?.detail ?? 'MC-01 の設定は未確認です。'} Prod API の WorldPlacement 接続は {destination?.name ?? '未確認'} です。移行先は WorldPlacementDB です。</span>
    </div>
  </section>
}

export function ProjectTopologyStatus({ desktop, status, environment, onEnvironment }: {
  desktop?: DesktopBridge; status: ReturnType<typeof useProjectStatus>
  environment: Environment; onEnvironment: (value: Environment) => void
}) {
  const databases = status.result?.databases.filter(item => item.id === environment) ?? []
  const sources = [...new Set(databases.map(db => db.source))]
  return <section className="pt-scroll pt-checks" aria-label="実機確認">
    <div className="pt-line pt-check-time">
      <span role="status">{status.summary}</span>
      {status.refresh && <button type="button" className="button compact" disabled={status.busy} onClick={status.refresh}>再確認</button>}
    </div>
    <MigrationChecks result={status.result} />
    <div className="pt-monitor">
      <section>
        <h2>サービスの疎通</h2>
        <p>Web と Control は HTTPS、ほかは TCP で確認します。接続できてもログインや動作、配布済みの版は未確認です。</p>
        {Object.entries(machines).map(([machine, role]) =>
          <section className="pt-machine" key={machine}>
            <h3>{machine}<span>{role}</span></h3>
            {Object.entries(services).filter(([, [host]]) => host === machine).map(([id, [, name, port]]) => {
              const check = status.result?.services.find(item => item.id === id)
              return <div key={id} className="pt-check">
                <div><b>{name}</b> <code>{port ? ':' + port : 'HTTPS'}</code></div>
                <State value={check?.state ?? 'unknown'} />
                {check?.detail && <small>{check.detail}</small>}
              </div>
            })}
            {machine === 'MC-01' && <p>Prod・Lobby は MC-01 内部からのみ接続できる場合があり、未応答でも停止とは限りません。</p>}
          </section>)}
      </section>
      <section className={'pt-settings pt-' + (environment === 'prod' ? 'prod' : 'dev')}>
        <div className="pt-line">
          <h2>DB 接続設定</h2>
          <select aria-label="接続元の API" value={environment} onChange={event => onEnvironment(event.target.value as Environment)}>
            {Object.entries(environments).map(([id, label]) => <option key={id} value={id}>{label}</option>)}
          </select>
        </div>
        <p>APP-01 の {environments[environment]} が使用する DB 接続ユーザーです。PC の管理者アカウントとは区別してください。</p>
        <div className="pt-config">
          <div className="pt-line"><h3>設定元</h3>
            {desktop &&
              <button className="button compact" type="button" onClick={() => desktop.postMessage({ type: 'project-settings', id: environment })}>
                <DockIcon name="folder" />接続設定の場所を開く
              </button>}
          </div>
          {sources.length ? sources.map(source => <code key={source}>{source}</code>) : <code>appsettings.json</code>}
        </div>
        {databases.length > 0 ? databases.map(db =>
          <section key={db.key} className="pt-database">
            <div>
              <h3>{db.name || 'DB 名未確認'}</h3>
              <code>{db.server}</code>
              <code>ConnectionStrings:{db.key}</code>
            </div>
            <div>接続ユーザー　<strong>{db.user || '指定なし'}</strong><br />{db.authentication || '認証方式未確認'}</div>
            {db.hasPassword && desktop
              ? <button type="button" className="button compact" onClick={() => desktop.postMessage({ type: 'project-credential', id: environment, key: db.key })}>パスワードを確認</button>
              : <span>パスワードの設定なし</span>}
          </section>) : <p className="pt-alert">{environments[environment]} の接続設定は{status.busy ? '確認中です。' : status.result ? '読み取れませんでした。' : '未確認です。'}</p>}
      </section>
    </div>
  </section>
}
