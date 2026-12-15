import { useMemo, useState } from 'react'

export interface FlameNode {
  name: string
  value: number
  self: number
  children: FlameNode[]
}

interface MutableNode {
  name: string
  value: number
  self: number
  children: Map<string, MutableNode>
}

const APP_FRAME_PREFIX = 'dev.astralrecord.'
const ROW_HEIGHT = 18
const MIN_WIDTH_PCT = 0.15
const MAX_DEPTH = 96

function toFlameNode(node: MutableNode): FlameNode {
  return {
    name: node.name,
    value: node.value,
    self: node.self,
    children: [...node.children.values()].map(toFlameNode).sort((a, b) => b.value - a.value),
  }
}

/** Brendan Gregg 形式の folded 行（`group;root;...;leaf count`）からアイシクル用の木を作る。 */
export function buildFlameTree(folded: string[], appOnly = false): FlameNode {
  const root: MutableNode = { name: 'all', value: 0, self: 0, children: new Map() }
  for (const raw of folded) {
    const line = raw.trim()
    const sep = line.lastIndexOf(' ')
    if (sep <= 0) continue
    const count = Number(line.slice(sep + 1))
    if (!Number.isFinite(count) || count <= 0) continue
    let frames = line.slice(0, sep).split(';').filter((f) => f.length > 0)
    if (frames.length === 0) continue
    if (appOnly) {
      frames = [frames[0], ...frames.slice(1).filter((f) => f.startsWith(APP_FRAME_PREFIX))]
    }
    root.value += count
    let cur = root
    for (const frame of frames) {
      let next = cur.children.get(frame)
      if (!next) {
        next = { name: frame, value: 0, self: 0, children: new Map() }
        cur.children.set(frame, next)
      }
      next.value += count
      cur = next
    }
    cur.self += count
  }
  return toFlameNode(root)
}

function frameColor(name: string, depth: number): string {
  if (depth <= 1) return '#6c5a9c'
  let hash = 0
  for (let i = 0; i < name.length; i++) hash = (hash * 31 + name.charCodeAt(i)) | 0
  const jitter = Math.abs(hash) % 18
  if (name.startsWith(APP_FRAME_PREFIX)) return `hsl(${22 + jitter}, 78%, ${48 + (jitter % 8)}%)`
  if (name.startsWith('net.minestom.')) return `hsl(${205 + jitter}, 55%, ${42 + (jitter % 8)}%)`
  if (name.startsWith('java.') || name.startsWith('jdk.') || name.startsWith('sun.')) return `hsl(${210 + jitter}, 8%, ${42 + (jitter % 10)}%)`
  return `hsl(${140 + jitter}, 40%, ${38 + (jitter % 8)}%)`
}

function shortFrame(name: string): string {
  const parts = name.split('.')
  return parts.length <= 2 ? name : `${parts[parts.length - 2]}.${parts[parts.length - 1]}`
}

interface Rect {
  key: string
  path: string[]
  node: FlameNode
  depth: number
  leftPct: number
  widthPct: number
  isAncestor: boolean
}

function findByPath(root: FlameNode, path: string[]): FlameNode[] | null {
  const chain: FlameNode[] = [root]
  let cur = root
  for (const name of path) {
    const next = cur.children.find((c) => c.name === name)
    if (!next) return null
    chain.push(next)
    cur = next
  }
  return chain
}

interface PerfFlameGraphProps {
  folded: string[]
  totalSamples?: number
}

export function PerfFlameGraph({ folded, totalSamples }: PerfFlameGraphProps) {
  const [appOnly, setAppOnly] = useState(false)
  const [focusPath, setFocusPath] = useState<string[]>([])
  const [hover, setHover] = useState<FlameNode | null>(null)
  const [search, setSearch] = useState('')

  const tree = useMemo(() => buildFlameTree(folded, appOnly), [folded, appOnly])
  const chain = useMemo(() => findByPath(tree, focusPath) ?? [tree], [tree, focusPath])
  const focus = chain[chain.length - 1]
  const effectivePath = useMemo(() => chain.slice(1).map((n) => n.name), [chain])
  const total = Math.max(1, totalSamples && totalSamples >= tree.value ? totalSamples : tree.value)
  const needle = search.trim().toLowerCase()

  const rects = useMemo(() => {
    const out: Rect[] = []
    chain.forEach((node, depth) => {
      if (depth === chain.length - 1) return
      out.push({ key: `a-${depth}`, path: effectivePath.slice(0, depth), node, depth, leftPct: 0, widthPct: 100, isAncestor: true })
    })
    const base = chain.length - 1
    const walk = (node: FlameNode, path: string[], depth: number, leftPct: number, widthPct: number) => {
      if (widthPct < MIN_WIDTH_PCT || depth - base > MAX_DEPTH) return
      out.push({ key: path.join('\u0001') || 'root', path, node, depth, leftPct, widthPct, isAncestor: false })
      let offset = leftPct
      for (const child of node.children) {
        const w = node.value > 0 ? (child.value / node.value) * widthPct : 0
        walk(child, [...path, child.name], depth + 1, offset, w)
        offset += w
      }
    }
    walk(focus, effectivePath, base, 0, 100)
    return out
  }, [chain, effectivePath, focus])

  const maxDepth = rects.reduce((m, r) => Math.max(m, r.depth), 0)
  const info = hover ?? focus

  if (folded.length === 0 || tree.value === 0) {
    return <div className="telemetry-empty">folded スタックがありません。</div>
  }

  return (
    <div className="perf-flame">
      <div className="telemetry-subbar">
        <label>
          <input
            type="checkbox"
            checked={appOnly}
            onChange={(e) => { setAppOnly(e.target.checked); setFocusPath([]) }}
          />
          アプリのフレームのみ（dev.astralrecord.*）
        </label>
        <label>
          強調
          <input
            type="text"
            aria-label="フレーム検索"
            placeholder="フレーム名の一部"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
        </label>
        <button type="button" className="button" disabled={effectivePath.length === 0} onClick={() => setFocusPath([])}>
          ズーム解除
        </button>
      </div>
      <div className="perf-flame-info" aria-live="polite">
        <code>{info.name}</code>
        <span>
          {info.value.toLocaleString()} samples（全体 {((info.value / total) * 100).toFixed(2)}%
          {focus !== tree && info !== focus ? ` / ズーム内 ${((info.value / Math.max(1, focus.value)) * 100).toFixed(2)}%` : ''}
          ・self {info.self.toLocaleString()}）
        </span>
      </div>
      <div
        className="perf-flame-canvas"
        role="tree"
        aria-label="フレームグラフ"
        style={{ height: (maxDepth + 1) * ROW_HEIGHT + 2 }}
        onMouseLeave={() => setHover(null)}
      >
        {rects.map((r) => {
          const matched = needle.length > 0 && r.node.name.toLowerCase().includes(needle)
          return (
            <div
              key={r.key}
              role="treeitem"
              aria-label={r.node.name}
              className={`perf-flame-frame${r.isAncestor ? ' is-ancestor' : ''}${matched ? ' is-match' : ''}${needle && !matched ? ' is-dim' : ''}`}
              style={{
                left: `${r.leftPct}%`,
                width: `${r.widthPct}%`,
                top: r.depth * ROW_HEIGHT,
                height: ROW_HEIGHT - 1,
                background: frameColor(r.node.name, r.depth),
              }}
              title={`${r.node.name}\n${r.node.value.toLocaleString()} samples (${((r.node.value / total) * 100).toFixed(2)}%)`}
              onMouseEnter={() => setHover(r.node)}
              onClick={() => setFocusPath(r.path)}
            >
              {r.widthPct > 4 ? shortFrame(r.node.name) : ''}
            </div>
          )
        })}
      </div>
    </div>
  )
}
