import { useState } from 'react'
import type { ToolId } from '../api/toolJobApi'
import { toolSpecs } from '../data/desktopTools'
import { DockIcon } from '../docking/DockIcon'
import type { DesktopBridge } from '../docking/DockWorkspace'
import { sharedWarning, systems, updates, type Environment, type Route, type SystemId, type SystemInfo, type Update } from './ProjectTopologyData'
import { connectedSystems, ProjectTopologyGraph } from './ProjectTopologyGraph'
import { ProjectTopologyStatus, useProjectStatus } from './ProjectTopologyStatus'
import './ProjectTopology.css'

type Actions = { desktop?: DesktopBridge; onTool?: (tool: ToolId) => void }
const tabs = { graph: '構成図', guide: '反映早見表', checks: '実機確認' }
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
    <span className="pt-tag">{area === 'shared' ? '共通・個別' : area === 'dev' ? 'Dev' : 'Prod'}</span>
    {route ? <>
      {id && (actions.onTool
        ? <button type="button" className="pt-link pt-tool" onClick={() => actions.onTool?.(id)}>{toolSpecs[id].label} ↗</button>
        : <strong>{toolSpecs[id].label}</strong>)}
      <p>{route.note}</p>
      <Folder path={route.folder} desktop={actions.desktop} />
      <code>{route.command}</code>
    </> : 'Dev 専用'}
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
    const normalized = query.trim().toLowerCase().replaceAll('\\', '/')
    return update.sources.some(source => ('/' + normalized).includes('/' + source.toLowerCase() + '/'))
      || normalized.split(/\s+/).every(word => text.includes(word))
  })
  return <section aria-label="反映早見表" className="pt-scroll">
    <div className="pt-line"><h2>変更フォルダから反映先を探す</h2>
      <input type="search" aria-label="フォルダ・ツールを検索" placeholder="例　40_filebase、API、エディタ" value={query} onChange={event => setQuery(event.target.value)} />
    </div>
    <p>ツール名を選ぶと「ビルド・反映」の該当画面を開きます。配布は自動実行されません。フォルダはデスクトップ版で開けます。</p>
    <p className="pt-alert">{sharedWarning}</p>
    <div className="pt-guide-head"><b>変更元</b><b className="pt-dev">開発環境　Dev</b><b className="pt-prod">本番環境　Prod</b></div>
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
  return <section className="pt-root" aria-label="プロジェクト構成">
    <header className="pt-toolbar">
      <h1>プロジェクト構成</h1>
      <div role="group" aria-label="表示の切替">{(Object.keys(tabs) as (keyof typeof tabs)[]).map(id =>
        <button type="button" key={id} aria-pressed={view === id} onClick={() => setView(id)}>{tabs[id]}</button>)}</div>
      <span>参照専用</span>
    </header>
    {view === 'graph' && <>
      <div className="pt-caption"><strong className="pt-dev">Dev　開発</strong><strong className="pt-prod">Prod　本番</strong>
        <span>項目を選ぶと接続先と更新手順を表示します。</span>
      </div>
      <div className="pt-body" onKeyDown={e => { if (e.key === 'Escape') select(undefined) }}>
        <ProjectTopologyGraph active={active} selected={selected} onSelect={select} />
        {selected && item && <aside key={selected} className={'pt-drawer pt-' + item.area} aria-label="選択項目の詳細">
          <header><h2>{item.title}</h2><button className="button compact" type="button" onClick={() => select(undefined)} aria-label="詳細を閉じる">×</button></header>
          <p>{item.role}</p>
          {connectedSystems(selected).length > 0 && <><h3>接続関係</h3>
            {connectedSystems(selected).map(id => <button type="button" className={'pt-link pt-' + systems[id].area} key={id} onClick={() => select(id)}>{systems[id].title} ↗</button>)}</>}
          {item.settings && <button className="button compact" type="button" onClick={() => { setEnvironment(item.settings!); setView('checks') }}>DB 接続設定を確認</button>}
          <h3>リポジトリと更新方法</h3>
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
