import { useLayoutEffect, useRef } from 'react'
import {
  Background, Handle, MarkerType, Position, ReactFlow, ReactFlowProvider, useReactFlow,
  type BuiltInEdge, type Node, type NodeProps,
} from '@xyflow/react'
import '@xyflow/react/dist/style.css'
import { usePanelDocument } from '../docking/dockPanel'
import { services, systems, type SystemId, type SystemInfo } from './ProjectTopologyData'

const { Left, Right, Top, Bottom } = Position
const layout: Record<SystemId, [number, number, number]> = {
  placement: [0, 0, 228], dev: [310, 0, 210], devApi: [602, 0, 260], devDb: [944, 0, 252],
  entrance: [0, 230, 286], filebase: [602, 230, 260], control: [944, 230, 252],
  web: [0, 460, 228], prod: [310, 460, 210], prodApi: [602, 460, 260], prodDb: [944, 460, 252],
}
const colors = { dev: '#5cd9cb', prod: '#c2a4ff', shared: '#8ab8eb' }
function link(source: SystemId, target: SystemId, label: string, sourceHandle = Right, targetHandle = Left): BuiltInEdge {
  const color = colors[systems[source].area === 'shared' ? systems[target].area : systems[source].area]
  return {
    id: source + '-' + target, source, target, sourceHandle, targetHandle, label,
    type: 'smoothstep', pathOptions: { borderRadius: 12, offset: source === 'web' ? 40 : 20 },
    style: { stroke: color, strokeWidth: 2 }, markerEnd: { type: MarkerType.ArrowClosed, color, width: 16, height: 16 },
    labelStyle: { fill: color, fontSize: 15, fontWeight: 600 }, labelBgStyle: { fill: '#21252b' }, labelBgPadding: [5, 4],
  }
}
const edges = [
  link('entrance', 'dev', '開発へ', Right, Bottom), link('entrance', 'prod', '本番へ', Right, Top),
  link('dev', 'placement', '座標', Left, Right), link('web', 'prodApi', '本番 API を参照', Bottom, Bottom),
  link('dev', 'devApi', 'REST'), link('prod', 'prodApi', 'REST'),
  link('devApi', 'devDb', 'SQL'), link('prodApi', 'prodDb', 'SQL'),
  link('filebase', 'devApi', '読込', Top, Bottom), link('filebase', 'prodApi', '読込', Bottom, Top),
]

export function connectedSystems(id: SystemId) {
  return edges.filter(edge => edge.source === id || edge.target === id).map(edge =>
    (edge.source === id ? edge.target : edge.source) as SystemId)
}

type GraphNode = Node<{ system: SystemId; open: (id: SystemId) => void }, 'system'>
function SystemCard({ data, selected }: NodeProps<GraphNode>) {
  const item: SystemInfo = systems[data.system]
  const port = item.service && services[item.service][2]
  return <>
    {[Left, Right, Top, Bottom].map(position => <Handle key={position} position={position} id={position}
      type={edges.some(edge => edge.source === data.system && edge.sourceHandle === position) ? 'source' : 'target'} />)}
    <button type="button" className={'pt-node pt-' + item.area} aria-pressed={selected} onClick={() => data.open(data.system)}>
      <span><b>{item.area === 'shared' ? '共通' : item.area === 'dev' ? 'Dev' : 'Prod'}</b>
        <code>{item.host}{port && ':' + port}</code></span>
      <strong>{item.title}</strong>
      <span className={item.text.length > 2 ? 'pt-db-list' : ''}>{item.text.map(line => <span key={line}>{line}</span>)}</span>
    </button>
  </>
}
const nodeTypes = { system: SystemCard }
type GraphProps = { active: boolean; selected?: SystemId; onSelect: (id?: SystemId) => void }
function Graph({ active, selected, onSelect }: GraphProps) {
  const root = useRef<HTMLDivElement>(null)
  const panel = usePanelDocument()
  const api = useReactFlow()
  const fit = () => api.fitBounds({ x: 0, y: 0, width: 1196, height: 666 }, { padding: .045 })
  useLayoutEffect(() => {
    const element = root.current
    if (!active || !element || !panel.defaultView) return
    const win = panel.defaultView
    let frame = 0
    const resize = () => {
      win.cancelAnimationFrame(frame)
      frame = win.requestAnimationFrame(() => {
        if (element.clientWidth && element.clientHeight) void fit()
      })
    }
    const observer = new win.ResizeObserver(resize)
    observer.observe(element)
    resize()
    return () => { observer.disconnect(); win.cancelAnimationFrame(frame) }
  }, [active, panel, api.viewportInitialized])
  const nodes = (Object.keys(layout) as SystemId[]).map<GraphNode>(id => {
    const [x, y, width] = layout[id]
    return { id, type: 'system', width, height: 150, position: { x, y }, selected: id === selected, data: { system: id, open: onSelect } }
  })
  return <div ref={root} className="pt-graph">
    <ReactFlow<GraphNode> id="project-topology" nodes={nodes} edges={edges} nodeTypes={nodeTypes} minZoom={.08} maxZoom={2}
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
