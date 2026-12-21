import { useEffect, useState } from 'react'
import { request } from '../api/editorApi'
import type { ToolId } from '../api/toolJobApi'
import { toolSpecs } from '../data/desktopTools'
import { DockIcon } from '../docking/DockIcon'
import type { DesktopBridge } from '../docking/DockWorkspace'
import { services, filebaseGuide, releaseGuide, systems, updates, type Environment, type Route, type SystemId, type SystemInfo, type Update } from './ProjectTopologyData'
import { connectedSystems, ProjectTopologyGraph } from './ProjectTopologyGraph'
import { ProjectTopologyStatus, useProjectStatus } from './ProjectTopologyStatus'
import './ProjectTopology.css'

type Actions = { desktop?: DesktopBridge; onLiveWeb?: () => void; onTool?: (tool: ToolId) => void }
const tabs = { graph: '構成図', guide: '反映早見表', checks: '実機確認' }
const tabIcons = {
  graph: 'M9 3h6v5H9zM3 16h6v5H3zM15 16h6v5h-6zM12 8v4M6 16v-4h12v4',
  guide: 'M3 4h18v16H3zM3 9h18M3 14.5h18M9 9v11',
  checks: 'M3 4h18v13H3zM9 21h6M12 17v4M6 11h3l2-4 2 7 2-3h3',
}
const areas = { dev: 'Dev　開発', prod: 'Prod　本番', shared: '共通・個別' }

function WebReference() {
  const [target, setTarget] = useState('確認中…')
  const [revision, refresh] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    setTarget('確認中…')
    request<{ target: string }>('/api/live-web', { signal: controller.signal, cache: 'no-store' }).then(result => {
      if (!controller.signal.aborted) setTarget(result.target === 'dev' ? 'Dev' : result.target === 'prod' ? 'Prod' : '未確認')
    }).catch(() => { if (!controller.signal.aborted) setTarget('未確認') })
    return () => controller.abort()
  }, [revision])
  return <div className="pt-line"><strong role="status">本人のゲーム情報　{target}</strong>
    <button className="text-button" type="button" disabled={target === '確認中…'} onClick={() => refresh(value => value + 1)}>再確認</button></div>
}

function Folder({ path, desktop }: { path: string; desktop?: DesktopBridge }) {
  return desktop ? <button type="button" className="pt-link" title={path + ' を開く'}
    onClick={() => desktop.postMessage({ type: 'project-folder', path })}><DockIcon name="folder" />{path}</button>
    : <code className="pt-path">{path}</code>
}
function Source({ update, desktop }: { update: Update; desktop?: DesktopBridge }) {
  return <div className="pt-source"><strong>{update.label}</strong>
    {update.sources.map(path => <Folder key={path} path={path} desktop={desktop} />)}
  </div>
}
function Method({ route, actions, area }: { route?: Route; actions: Actions; area: 'dev' | 'prod' | 'shared' }) {
  const id = route?.tool
  return <div className={'pt-method pt-' + area}>
    <span className="pt-tag">{areas[area]}</span>
    {route ? <>
      {id ? actions.onTool
        ? <button type="button" className="button compact pt-tool" onClick={() => actions.onTool?.(id)}>
          {toolSpecs[id].label}<span aria-hidden="true"> ↗</span></button>
        : <strong>{toolSpecs[id].label}</strong>
        : <code className="pt-direct">{route.command}</code>}
      <p>{route.note}</p>
      <div className="pt-location">
        <Folder path={route.folder} desktop={actions.desktop} />
        {id && <code>{route.command}</code>}
      </div>
    </> : <span className="pt-unused">Dev 専用</span>}
  </div>
}
function Methods({ update, actions, area }: { update: Update; actions: Actions; area?: SystemInfo['area'] }) {
  if (update.shared) return <Method route={update.shared} actions={actions} area="shared" />
  return <>
    {area !== 'prod' && <Method route={update.dev} actions={actions} area="dev" />}
    {area !== 'dev' && <Method route={update.prod} actions={actions} area="prod" />}
  </>
}
function Guide({ actions }: { actions: Actions }) {
  const [query, setQuery] = useState('')
  const rows = Object.values<Update>(updates).filter(update => {
    const text = [update.label, ...update.sources, ...[update.dev, update.prod, update.shared].flatMap(route =>
      route ? [route.command, route.folder, route.note, route.tool && toolSpecs[route.tool].label] : [])].join(' ').toLowerCase()
    const normalized = query.trim().toLowerCase().replaceAll('\\', '/').replace(/^"|"$/g, '')
    return update.sources.some(source => ('/' + normalized + '/').includes('/' + source.toLowerCase() + '/'))
      || normalized.split(/\s+/).every(word => text.includes(word))
  })
  return <section aria-label="反映早見表" className="pt-scroll">
    <div className="pt-line pt-search"><h2>変更内容から反映方法を探す</h2>
      <input type="search" aria-label="フォルダ・ツールを検索" placeholder="変更したファイルのパスを貼り付け、またはツール名で検索" value={query} onChange={event => setQuery(event.target.value)} />
      <span role="status">{rows.length} 件</span>
    </div>
    <p>ツール名を押すと「ビルド・反映」を開きます。配布は自動実行されません。{!actions.desktop && 'フォルダはデスクトップ版で開けます。'}</p>
    <p className="pt-alert">{filebaseGuide}</p>
    <p>以下は移行後の運用です。適用前に「実機確認」で旧設定が残っていないか確認してください。{releaseGuide}</p>
    <div className="pt-guide-head"><b>変更元</b><b className="pt-dev">{areas.dev}</b><b className="pt-prod">{areas.prod}</b></div>
    {rows.map(update => <div key={update.label} className="pt-row">
      <Source update={update} desktop={actions.desktop} />
      <Methods update={update} actions={actions} />
    </div>)}
    {!rows.length && <p>該当する手順がありません。フォルダ名やツール名の一部で検索してください。</p>}
  </section>
}

export default function ProjectTopology({ active, ...actions }: Actions & { active: boolean }) {
  const [view, setView] = useState<keyof typeof tabs>('graph')
  const [selected, select] = useState<SystemId>()
  const [environment, setEnvironment] = useState<Environment>('dev')
  const status = useProjectStatus(actions.desktop, active)
  const item: SystemInfo | undefined = selected && systems[selected]
  const port = item?.service && services[item.service][2]
  const related = selected ? connectedSystems(selected) : []
  return <section className="pt-root" aria-label="プロジェクト構成">
    <header className="pt-toolbar">
      <h1>プロジェクト構成</h1>
      <div role="group" aria-label="表示の切替">{(Object.keys(tabs) as (keyof typeof tabs)[]).map(id =>
        <button type="button" key={id} aria-pressed={view === id} onClick={() => setView(id)}>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d={tabIcons[id]} /></svg>{tabs[id]}
        </button>)}</div>
      <span>参照専用</span>
    </header>
    {view === 'graph' && <>
      <div className="pt-caption"><strong className="pt-dev">{areas.dev}</strong><strong className="pt-prod">{areas.prod}</strong><strong className="pt-shared">共通</strong>
        <span>移行後の設計図です。点線は Web のゲーム情報を Dev に切り替えたときの経路です。</span>
        <button type="button" className="text-button" onClick={() => setView('checks')}>現在の設定を確認 ↗</button>
      </div>
      <div className="pt-body" onKeyDown={e => { if (e.key === 'Escape') select(undefined) }}>
        <ProjectTopologyGraph active={active} selected={selected} onSelect={select} />
        {selected && item && <aside key={selected} className={'pt-drawer pt-' + item.area} aria-label="選択項目の詳細">
          <header>
            <div>
              <span className="pt-tag">{item.area === 'shared' ? '共通' : areas[item.area]}</span>
              <code>{item.host}{port && ':' + port}</code>
              <h2>{item.title}</h2>
            </div>
            <button className="button compact" type="button" onClick={() => select(undefined)} aria-label="詳細を閉じる">×</button>
          </header>
          {item.service === 'sql'
            ? <div className="pt-db-names">{item.text.map(name => <code key={name}>{name}</code>)}</div>
            : <strong className="pt-subtitle">{item.text.join('　／　')}</strong>}
          <p>{item.role}</p>
          {selected === 'web' && active && actions.onLiveWeb && <WebReference />}
          {selected === 'web' && actions.onLiveWeb && <button type="button" className="button compact" onClick={actions.onLiveWeb}>Web の参照先設定を開く</button>}
          {selected === 'management' && <button className="button compact" type="button" onClick={() => { setEnvironment('dev'); setView('checks') }}>運営 DB の設定を照合</button>}
          {item.settings && <button className="button compact" type="button" onClick={() => { setEnvironment(item.settings!); setView('checks') }}>DB 接続設定を確認</button>}
          {related.length > 0 && <><h3>接続関係</h3>
            <div className="pt-related">{related.map(id =>
              <button type="button" className={'pt-link pt-' + systems[id].area} key={id} onClick={() => select(id)}>{systems[id].title} ↗</button>)}</div></>}
          <h3>変更元と反映方法</h3>
          <Source update={updates[item.update]} desktop={actions.desktop} />
          <Methods update={updates[item.update]} actions={actions} area={item.area} />
          <button type="button" className="button compact" onClick={() => setView('guide')}>反映早見表を開く</button>
        </aside>}
      </div>
    </>}
    {view === 'guide' && <Guide actions={actions} />}
    {view === 'checks' && <ProjectTopologyStatus desktop={actions.desktop} status={status} environment={environment} onEnvironment={setEnvironment} />}
  </section>
}
