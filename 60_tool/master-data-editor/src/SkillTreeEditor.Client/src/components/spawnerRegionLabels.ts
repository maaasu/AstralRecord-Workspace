export interface RegionLabelPoint {
  x: number
  z: number
  region: string
}

export interface RegionLabelAnchor extends RegionLabelPoint {
  count: number
}

export interface RegionLabelCluster extends RegionLabelAnchor {
  minX: number
  maxX: number
  minZ: number
  maxZ: number
  points: { x: number; z: number }[]
}

function compareRegionLabels(a: RegionLabelAnchor, b: RegionLabelAnchor): number {
  if (a.count !== b.count) return b.count - a.count
  if (a.region !== b.region) return a.region.localeCompare(b.region, 'ja') || (a.region < b.region ? -1 : 1)
  return a.x - b.x || a.z - b.z
}

export function clusterSpawnerRegions(points: RegionLabelPoint[], linkDistance = 96): RegionLabelCluster[] {
  const pointsByRegion = new Map<string, RegionLabelCluster['points']>()
  for (const point of points) {
    const region = point.region.trim()
    if (!region) continue
    const coordinates = { x: point.x, z: point.z }
    const group = pointsByRegion.get(region)
    if (group) group.push(coordinates)
    else pointsByRegion.set(region, [coordinates])
  }

  const clusters: RegionLabelCluster[] = []
  for (const [region, group] of pointsByRegion) {
    const visited = new Set<number>()
    for (let start = 0; start < group.length; start++) {
      if (visited.has(start)) continue
      visited.add(start)
      const component = [group[start]]
      let sumX = 0, sumZ = 0
      let minX = group[start].x, maxX = minX
      let minZ = group[start].z, maxZ = minZ

      for (let current = 0; current < component.length; current++) {
        const { x, z } = component[current]
        sumX += x
        sumZ += z
        minX = Math.min(minX, x)
        maxX = Math.max(maxX, x)
        minZ = Math.min(minZ, z)
        maxZ = Math.max(maxZ, z)

        for (let index = 0; index < group.length; index++) {
          if (visited.has(index)) continue
          const next = group[index]
          if (Math.hypot(x - next.x, z - next.z) <= linkDistance) {
            visited.add(index)
            component.push(next)
          }
        }
      }

      const count = component.length
      clusters.push({ region, x: sumX / count, z: sumZ / count, count, minX, maxX, minZ, maxZ, points: component })
    }
  }

  return clusters.sort(compareRegionLabels)
}

export function regionLabelAnchors(clusters: RegionLabelCluster[], scale: number, cellPx = 320): RegionLabelAnchor[] {
  const anchors: RegionLabelAnchor[] = []
  const cellSize = cellPx / scale

  for (const { region, x, z, count, minX, maxX, minZ, maxZ, points } of clusters) {
    const spreadPx = Math.max(maxX - minX, maxZ - minZ) * scale
    if (spreadPx <= cellPx) {
      anchors.push({ region, x, z, count })
      continue
    }

    const cells = new Map<string, { sumX: number; sumZ: number; count: number }>()
    for (const point of points) {
      const key = `${Math.floor(point.x / cellSize)},${Math.floor(point.z / cellSize)}`
      const cell = cells.get(key) ?? { sumX: 0, sumZ: 0, count: 0 }
      cell.sumX += point.x
      cell.sumZ += point.z
      cell.count++
      cells.set(key, cell)
    }

    for (const cell of cells.values()) {
      anchors.push({ region, x: cell.sumX / cell.count, z: cell.sumZ / cell.count, count: cell.count })
    }
  }

  return anchors.sort(compareRegionLabels)
}
