import { useLayoutEffect, useRef, useState } from 'react'
import {
  Background, Handle, MarkerType, Position, ReactFlow, ReactFlowProvider, useReactFlow,
  type BuiltInEdge, type Node, type NodeProps,
} from '@xyflow/react'
import '@xyflow/react/dist/style.css'
import { usePanelDocument } from '../docking/dockPanel'
import { services, systems, type SystemId, type SystemInfo } from './ProjectTopologyData'
import './ProjectTopologyGraph.css'

const { Left, Right, Top, Bottom } = Position
type Layout = Record<SystemId, [number, number, number, number]>
// 環境ごとの Filebase を API の外側、切り替え可能な共通 Web を両 API の間に配置する。
const wide: Layout = {
  entrance: [0, 211, 172, 214],
  placement: [247, 0, 216, 68], dev: [245, 112, 220, 126], prod: [245, 398, 220, 126],
  devApi: [549, 105, 196, 140], prodApi: [549, 391, 196, 140],
  devFiles: [533, 0, 228, 68], prodFiles: [533, 575, 228, 68], web: [533, 284, 228, 68],
  management: [809, 278, 251, 80],
  devDb: [809, 91, 251, 168], prodDb: [809, 377, 251, 168],
  control: [243, 575, 224, 68],
}
const compact: Layout = {
  entrance: [0, 174, 99, 164],
  placement: [130, 0, 130, 60], dev: [137, 82, 116, 121], prod: [137, 309, 116, 121],
  devApi: [291, 85, 102, 115], prodApi: [291, 312, 102, 115],
  devFiles: [270, 0, 144, 60], prodFiles: [270, 453, 144, 60], web: [277, 224, 130, 64],
  management: [435, 211, 104, 90],
  devDb: [432, 85, 102, 115], prodDb: [432, 312, 102, 115],
  control: [130, 453, 130, 60],
}

const colors = { dev: '#5cd9cb', prod: '#c2a4ff', shared: '#9bbada' }
function link(source: SystemId, target: SystemId, label: string, sourceHandle = Right, targetHandle = Left) {
  const area = systems[source].area === 'shared' ? systems[target].area : systems[source].area
  return { id: source + '-' + target, source, target, label, sourceHandle, targetHandle, area }
}
const links = [
  link('entrance', 'dev', '開発へ'), link('entrance', 'prod', '本番へ'),
  link('dev', 'placement', '配置', Top, Bottom),
  link('web', 'devApi', 'ゲーム切替', Top, Bottom), link('web', 'prodApi', '共通機能・ゲーム', Bottom, Top),
  link('dev', 'devApi', 'REST'), link('prod', 'prodApi', 'REST'),
  link('devApi', 'management', ''), link('prodApi', 'management', ''),
  link('devApi', 'devDb', 'SQL'), link('prodApi', 'prodDb', 'SQL'),
  link('devFiles', 'devApi', '読込', Bottom, Top), link('prodFiles', 'prodApi', '読込', Top, Bottom),
]

export function connectedSystems(id: SystemId) {
  return links.filter(edge => edge.source === id || edge.target === id).map(edge =>
    edge.source === id ? edge.target : edge.source)
}

const symbols = {
  game: <>
    <path d="M6 19 32 5l26 14v28L32 61 6 47Z" fill="#955e3c" />
    <path d="M32 33 58 19v28L32 61Z" fill="#694335" />
    <path d="m9 34 6 3v5l-6-3zm12 10 5 3v6l-5-3zm-8-1 5 3v4l-5-3z" fill="#c18a5f" />
    <path d="m36 48 5-3v6l-5 3zm10-7 4-2v4l-4 2zm6-5 4-2v6l-4 2z" fill="#a16c49" />
    <path d="M6 19 32 5l26 14-26 14Z" fill="#9bd665" />
    <path d="m19 17 6-3 5 3-6 3zm16 5 7-4 6 3-7 4zm-7-11 5-3 6 3-5 3z" fill="#c6f18a" />
    <path d="m6 19 26 14v10l-6-3v-5l-6-3v4l-6-3v-4l-8-4Z" fill="#61a648" />
    <path d="M32 33 58 19v9l-6 3v-3l-5 3v4l-7 4v-3l-8 4Z" fill="#397e40" />
    <path d="M6 19 32 5l26 14v28L32 61 6 47Z" stroke="#d5f4bb" strokeOpacity=".45" />
  </>,
  api: <>
    <path d="M32 2 58 17v30L32 62 6 47V17Z" fill="#192634" strokeWidth="2.5" />
    <path d="M32 8 53 20v24L32 56 11 44V20Z" fill="currentColor" opacity=".17" />
    <path d="m23 24-8 8 8 8m18-16 8 8-8 8m-5-20-8 24" strokeWidth="3.6" />
    <path d="M6 17 32 2l26 15" stroke="#fff" strokeOpacity=".45" strokeWidth="2" />
  </>,
  database: <>
    <path d="M8 14v36a24 10 0 0 0 48 0V14Z" fill="#202638" strokeWidth="2.4" />
    <path d="M8 14v36a24 10 0 0 0 48 0V14Z" fill="currentColor" opacity=".25" />
    <path d="M13 18v34l8 4V23Z" fill="currentColor" opacity=".28" />
    <ellipse cx="32" cy="14" rx="24" ry="10" fill="currentColor" fillOpacity=".42" strokeWidth="2.4" />
    <path d="M8 26a24 10 0 0 0 48 0M8 38a24 10 0 0 0 48 0" strokeWidth="2.2" />
    <path d="M46 29h1m-1 12h1m-1 12h1" stroke="white" strokeWidth="3" />
  </>,
  entrance: <>
    <path d="M9 55V26a23 23 0 1 1 46 0v29Z" fill="#344860" strokeWidth="2" />
    <path d="M17 54V26a15 15 0 1 1 30 0v28Z" fill="#152b46" stroke="#d3edff" strokeWidth="2.4" />
    <path d="M20 52V27a12 12 0 1 1 24 0v25Z" fill="currentColor" opacity=".15" />
    <path d="M9 28h8m30 0h8M9 40h8m30 0h8M15 11l7 5m27-5-7 5M32 3v8M6 55h52M3 60h58" strokeWidth="2" />
    <path d="M14 34h25l-7-7m7 7-7 7" stroke="#ddf2ff" strokeWidth="3" />
  </>,
  management: <>
    <path d="M32 4 55 13v16c0 15-10 25-23 31C19 54 9 44 9 29V13Z" fill="#354760" strokeWidth="2.6" />
    <path d="M32 10 49 17v12c0 11-7 20-17 25Z" fill="currentColor" opacity=".16" />
    <circle cx="32" cy="27" r="8" fill="currentColor" />
    <path d="M29 31h6l2 12H27Z" fill="currentColor" />
  </>,
  filebase: <>
    <path d="M5 51V13q0-4 4-4h15l7 7h23q4 0 4 4v31Z" fill="#ad742f" stroke="#f5bc59" strokeWidth="2" />
    <path d="M12 22h39v20H12Z" fill="#fff2ca" />
    <path d="M5 53 9 31q.5-4 5-4h44q4 0 3 4l-5 21q-1 4-6 4H9q-4 0-4-3" fill="#e8a63d" stroke="#ffd889" strokeWidth="2" />
    <path d="M13 34h40L10 49Z" fill="#ffd277" />
  </>,
  placement: <>
    <path d="m5 29 17-8 20 7 17-8v31l-17 8-20-7-17 8Z" fill="#2f5356" strokeWidth="2" />
    <path d="M22 22v30m20-23v30M6 45l16-8 20 8 16-8" opacity=".55" strokeWidth="2" />
    <path d="M32 41S17 26 17 17a15 15 0 1 1 30 0c0 9-15 24-15 24Z" fill="currentColor" stroke="#1c3236" strokeWidth="2" />
    <circle cx="32" cy="17" r="6" fill="#1b3240" />
  </>,
  web: <>
    <rect x="3" y="8" width="58" height="48" rx="5" fill="#304660" strokeWidth="2.5" />
    <path d="M3 21h58M11 15h.5m6 0h.5m6 0h.5" strokeWidth="3" />
    <rect x="10" y="28" width="16" height="21" rx="2" fill="currentColor" opacity=".7" />
    <path d="M33 30h19m-19 8h19m-19 8h12" strokeWidth="3" />
  </>,
  control: <>
    <rect x="4" y="5" width="56" height="54" rx="9" fill="#343e4b" strokeWidth="2" />
    <path d="M12 19h40M12 32h40M12 45h40" strokeWidth="3" />
    {[21, 42, 29].map((x, index) => <circle key={x} cx={x} cy={19 + index * 13} r="5.5" fill="#dbe8fb" stroke="#33465d" strokeWidth="2" />)}
  </>,
}

const roles = {
  dev: 'game', prod: 'game', devApi: 'api', prodApi: 'api', devDb: 'database', prodDb: 'database',
  management: 'management', entrance: 'entrance', web: 'web', placement: 'placement', control: 'control', devFiles: 'filebase', prodFiles: 'filebase',
} as const
const titles = {
  game: 'ゲーム', api: 'API', database: 'DB', entrance: '共通入口', web: '共通 Web',
  management: '共通運営', placement: '配置 API', control: '運転管理', filebase: 'Filebase',
}

type GraphNode = Node<{ system: SystemId; compact: boolean; related: boolean; open: (id: SystemId) => void }, 'system'>
function SystemCard({ data, selected }: NodeProps<GraphNode>) {
  const id = data.system
  const item: SystemInfo = systems[id]
  const role = roles[id]
  const port = item.service && services[item.service][2]
  const area = item.area === 'dev' ? 'Dev' : 'Prod'
  const host = role === 'filebase' || role === 'management' ? item.text[0] : item.host + (!data.compact && port && role !== 'entrance' ? ':' + port : '')
  const title = role === 'game' || role === 'api' || role === 'database' || role === 'filebase' ? area + ' ' + titles[role] : titles[role]
  return <>
    {links.map(edge => edge.source === id
      ? <Handle key={edge.id} type="source" position={edge.sourceHandle} id={edge.id}
          style={id === 'entrance' ? { top: edge.target === 'dev' ? '27%' : '73%' }
            : edge.target === 'management' ? { top: id === 'devApi' ? '80%' : '20%' } : undefined} />
      : edge.target === id && <Handle key={edge.id} type="target" position={edge.targetHandle} id={edge.id}
          style={id === 'management' ? { top: edge.source === 'devApi' ? '27%' : '73%' } : undefined} />)}
    <button type="button" className={`pt-system pt-${item.area} pt-symbol-${role}${data.related ? ' related' : ''}`}
      aria-label={title + ' ' + host} title={[item.title, item.host, ...item.text].join('　')} aria-pressed={selected} onClick={() => data.open(id)}>
      <svg viewBox="0 0 64 64" fill="none" stroke={role === 'game' ? 'none' : 'currentColor'}
        strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">{symbols[role]}</svg>
      <span className="pt-system-label">
        {role === 'game' && !data.compact && <small>Minestom</small>}
        <strong>{title}</strong>
        <span className="pt-graph-host">{host}</span>
        {role === 'entrance' && !data.compact && <small>Velocity・Geyser<br />Lobby</small>}
      </span>
      {role === 'database' && !data.compact && <span className="pt-graph-db-list">{item.text.map(line => <span key={line}>{line}</span>)}</span>}
    </button>
  </>
}

const nodeTypes = { system: SystemCard }
type GraphProps = { active: boolean; selected?: SystemId; onSelect: (id?: SystemId) => void }
function Graph({ active, selected, onSelect }: GraphProps) {
  const root = useRef<HTMLDivElement>(null)
  const panel = usePanelDocument()
  const api = useReactFlow()
  const [narrow, setNarrow] = useState(false)
  const layout = narrow ? compact : wide
  const fit = () => api.fitBounds(narrow ? { x: -10, y: -10, width: 554, height: 537 }
    : { x: -18, y: -16, width: 1096, height: 675 }, { padding: 0 })
  useLayoutEffect(() => {
    const element = root.current
    if (!active || !element || !panel.defaultView) return
    const win = panel.defaultView
    let frame = 0
    const resize = () => {
      win.cancelAnimationFrame(frame)
      frame = win.requestAnimationFrame(() => {
        if (!element.clientWidth || !element.clientHeight) return
        const next = element.clientWidth < 880 && element.clientWidth / element.clientHeight < 1.55
        if (next !== narrow) setNarrow(next)
        else void fit()
      })
    }
    const observer = new win.ResizeObserver(resize)
    observer.observe(element)
    resize()
    return () => { observer.disconnect(); win.cancelAnimationFrame(frame) }
  }, [active, panel, api.viewportInitialized, narrow])
  const related = selected ? connectedSystems(selected) : []
  const nodes = (Object.keys(layout) as SystemId[]).map<GraphNode>(id => {
    const [x, y, width, height] = layout[id]
    return { id, type: 'system', width, height, position: { x, y }, selected: id === selected,
      data: { system: id, compact: narrow, related: related.includes(id), open: onSelect } }
  })
  const edges = links.map<BuiltInEdge>(({ source, target, id, area, label, sourceHandle }) => {
    const emphasis = selected === source || selected === target
    const subdued = related.length > 0 && !emphasis
    const color = colors[area]
    const width = emphasis ? 4 : 2
    return {
      id, source, target, sourceHandle: id, targetHandle: id, type: 'smoothstep',
      pathOptions: { borderRadius: 10, offset: narrow ? 7 : 14 },
      style: { stroke: color, strokeDasharray: source === 'web' && target === 'devApi' ? '5 3' : undefined, strokeWidth: width, opacity: subdued ? .4 : 1 },
      markerEnd: { type: MarkerType.ArrowClosed, color, width: 18 / width, height: 18 / width },
      label: !narrow && sourceHandle === Right && label ? label : undefined,
      labelStyle: { fill: color, fontSize: 16, fontWeight: 600, opacity: subdued ? .6 : 1 },
      labelBgStyle: { fill: '#21252b' }, labelBgPadding: [4, 3],
    }
  })
  return <div ref={root} className={'pt-graph' + (narrow ? ' pt-graph-narrow' : '')}>
    <ReactFlow<GraphNode> id="project-topology" nodes={nodes} edges={edges} nodeTypes={nodeTypes} minZoom={.08} maxZoom={2.5}
      nodesDraggable={false} nodesConnectable={false} nodesFocusable={false} edgesFocusable={false} elementsSelectable={false}
      deleteKeyCode={null} onPaneClick={() => onSelect()} zoomOnDoubleClick={false} colorMode="dark" fitView>
      <Background color="#464e5c" gap={22} size={1.2} />
    </ReactFlow>
    <div className="pt-zoom">
      <button type="button" aria-label="縮小" onClick={() => void api.zoomOut()}>−</button>
      <button type="button" aria-label="拡大" onClick={() => void api.zoomIn()}>＋</button>
      <button type="button" onClick={() => void fit()}>全体表示</button>
    </div>
  </div>
}
export function ProjectTopologyGraph(props: GraphProps) {
  return <ReactFlowProvider><Graph {...props} /></ReactFlowProvider>
}
