import type { GitCommitInfo } from '../api/gitApi'

interface Lane {
  hash: string
  color: number
}

export interface GitGraphStroke {
  from: number
  to: number
  color: number
  start: 'top' | 'center'
  end: 'center' | 'bottom'
  continues: boolean
}

export interface GitGraphRow {
  lane: number
  color: number
  strokes: GitGraphStroke[]
}

export function buildGitGraph(commits: ReadonlyArray<Pick<GitCommitInfo, 'hash' | 'parents'>>) {
  const lanes: Array<Lane | null> = []
  let laneCount = 1
  let nextColor = 0

  const allocateLane = (hash: string, color: number) => {
    const free = lanes.indexOf(null)
    const index = free === -1 ? lanes.length : free
    lanes[index] = { hash, color }
    laneCount = Math.max(laneCount, index + 1)
    return index
  }

  // Git supplies children before parents. A live lane ends only when its expected commit is drawn.
  const rows = commits.map<GitGraphRow>(({ hash, parents }, index) => {
    const incoming = lanes.findIndex(lane => lane?.hash === hash)
    const lane = incoming >= 0 ? incoming : allocateLane(hash, nextColor++)
    const color = lanes[lane]!.color
    const atBoundary = index === commits.length - 1
    const strokes = lanes.flatMap<GitGraphStroke>((entry, from) => {
      if (!entry || (from === lane && incoming === -1)) return []
      return [{ from, to: from, color: entry.color, start: 'top',
        end: from === lane ? 'center' : 'bottom', continues: atBoundary && from !== lane }]
    })
    lanes[lane] = null

    parents.forEach((parent, parentIndex) => {
      let to = lanes.findIndex(entry => entry?.hash === parent)
      if (to === -1) {
        if (parentIndex === 0) {
          lanes[lane] = { hash: parent, color }
          to = lane
        } else {
          to = allocateLane(parent, nextColor++)
        }
      }
      strokes.push({ from: lane, to, color: lanes[to]!.color, start: 'center', end: 'bottom', continues: atBoundary })
    })
    return { lane, color, strokes }
  })
  return { rows, laneCount, hasBoundary: lanes.some(Boolean) }
}
