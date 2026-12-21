import { usePanelDocument } from '../docking/dockPanel'
import { flagAndroidSessionExpiry } from '../androidEditor'
import { useCallback, useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from 'react'
import { cellAtWorld, levelColor, reasonColor, terrainColor, planningRoad } from '../data/spawnerPlanning'
import type { PlanningPlan, PlanningSnapshot } from '../data/spawnerPlanning'
import type { WorldPlacement } from '../api/worldPlacementApi'
import type { ChallengeEntry } from '../api/challengeEntryApi'
import type { GatheringSpawnerMarker } from '../api/gatheringSpawnerApi'
import { spawnerPlanningUrl } from '../api/spawnerPlanningApi'
import type { PlacementCatalog } from './WorldPlacementEditor'
import { spawnerLevelBands, spawnerLevels, spawnerMasterColor, spawnerMasterNumbers } from '../data/spawnerMapStyle'
import { stripMinecraftFormatting as plainName } from '../utils/minecraft'
import { circleIntersectsViewport, drawSpawnerRanges, type MapCircle } from '../data/spawnerRangeDrawing'
import { createCoverageCalculator, coverageColors, coverageTerrain, type CoverageSource } from '../data/spawnerCoverage'
import { SpawnerCoverageInspector } from './SpawnerCoverageInspector'
import { createMapLabelIndex } from '../data/mapLabelIndex'
import { createMapPointIndex } from '../data/mapPointIndex'
import { SpawnerMasterLegend } from './SpawnerMasterLegend'
import { clusterSpawnerRegions, regionLabelAnchors, type RegionLabelPoint } from './spawnerRegionLabels'

export type PlanningLayer = 'terrain' | 'levels' | 'reasons'
const hasRadius = (radius: number | null | undefined): radius is number => typeof radius === 'number' && Number.isFinite(radius) && radius > 0
const unknownLevels = spawnerLevels([])
const gatheringMarkerColor = '#66f0c4'
const gatheringMarkerSize = (scale: number) => scale > .3 ? 5 : 3
const gatheringDetails = (marker: GatheringSpawnerMarker) => `${marker.id} · X ${marker.x} / Y ${marker.y} / Z ${marker.z}`
const gatheringColumnKey = ({ x, z }: { x: number; z: number }) => `${x},${z}`
type GatheringPoint = { x: number; z: number; markers: GatheringSpawnerMarker[] }
type MapView = { scale: number; x: number; z: number }
type PointerSample = { x: number; z: number; hover: boolean }
type MarkerPosition = { left: number; top: number }
const challengeMarkerGap = 27
const challengeMarkerInset = 13

function challengeMarkerPosition(anchor: MarkerPosition, occupied: MarkerPosition[], size: { width: number; height: number },
  overlapsGathering: (left: number, top: number) => boolean): MarkerPosition {
  const left = Math.max(challengeMarkerInset, Math.min(size.width - challengeMarkerInset, anchor.left))
  const top = Math.max(challengeMarkerInset, Math.min(size.height - challengeMarkerInset, anchor.top))
  const clear = (candidateTop: number) => candidateTop >= challengeMarkerInset && candidateTop <= size.height - challengeMarkerInset
    && occupied.every(marker => Math.abs(left - marker.left) >= challengeMarkerGap || Math.abs(candidateTop - marker.top) >= challengeMarkerGap)
    && !overlapsGathering(left, candidateTop)
  if (clear(top)) return { left, top }
  // Keep close entries individually selectable, with each offset marker linked to its true position.
  for (let offset = challengeMarkerGap; offset < size.height; offset += challengeMarkerGap) {
    if (clear(top + offset)) return { left, top: top + offset }
    if (clear(top - offset)) return { left, top: top - offset }
  }
  return { left, top }
}

interface Props {
  snapshot: PlanningSnapshot; plan: PlanningPlan | null; layer: PlanningLayer; region: string; reason: string
  radii: boolean; onRadiiChange?: (value: boolean) => void; active: boolean; selectedCell: number | null; selectedProposal: string | null
  focus: { key: number; x: number; z: number } | null
  onCell: (index: number) => void; onProposal: (id: string) => void
  placements?: WorldPlacement[]; placementCatalog?: PlacementCatalog; selectedPlacement?: string | null
  gatheringSpawners?: GatheringSpawnerMarker[]
  onPlacement?: (id: string) => void; onPlacePoint?: (x: number, y: number | null, z: number) => void; placing?: boolean
  showProposals?: boolean
  placementsReady?: boolean
  compactControls?: boolean
  planningWorldId?: string
  challengePosition?: { x: number; y: number | null; z: number } | null
  challengeEntries?: ChallengeEntry[]
  selectedChallenge?: string | null
  challengeDirty?: boolean
  onChallengeEntry?: (entry: ChallengeEntry) => void
  pickingChallenge?: boolean
  challengeOnly?: boolean
}
export function SpawnerPlanningMap(props: Props) {
  const { snapshot, plan, layer, region, reason, radii, active, selectedCell, selectedProposal, focus, onCell, onProposal } = props
  const canvas = useRef<HTMLCanvasElement>(null)
  const drag = useRef<{ pointerId: number; x: number; y: number; moved: number } | null>(null)
  const pending = useRef<{ point: PointerSample; dx: number; dz: number } | null>(null)
  const frame = useRef<number | null>(null)
  const frameGeneration = useRef(0)
  const [size, setSize] = useState({ width: 800, height: 620 })
  const [pixelRatio, setPixelRatio] = useState(window.devicePixelRatio || 1)
  const sizeRef = useRef(size)
  const measured = useRef(false)
  const [view, setView] = useState({ scale: .1, x: 0, z: 0 })
  // Event boundaries (up, zoom, keyboard) must see a flushed pan before React renders.
  const viewRef = useRef(view)
  const updateView = useCallback((next: MapView) => { viewRef.current = next; setView(next) }, [])
  const [coordinates, setCoordinates] = useState('X — / Z —')
  const coordinateHelpId = useId()
  const [coordinateInput, setCoordinateInput] = useState({ x: '', z: '', error: '' })
  const [coordinateTarget, setCoordinateTarget] = useState<{ x: number; z: number } | null>(null)
  const [detailResource, setDetailResource] = useState<{ identity: object; image: HTMLImageElement } | null>(null)
  const [markerMode, setMarkerMode] = useState<'masters' | 'levels'>('masters')
  const [coverageEnabled, setCoverageEnabled] = useState(!props.compactControls)
  const showCoverage = coverageEnabled && !props.challengeOnly
  const [showRegionLabels, setShowRegionLabels] = useState(true)
  const regionLabelsAvailable = props.showProposals === false && !props.challengeOnly
  const [pointer, setPointer] = useState<{ x: number; z: number } | null>(null)
  const [gatheringSelection, setGatheringSelection] = useState<GatheringPoint | null>(null)
  const tooltip = useRef<HTMLDivElement>(null)
  const tooltipContent = useRef<HTMLDivElement>(null)
  const [tooltipSize, setTooltipSize] = useState({ width: 0, height: 0 })
  const [tooltipClipped, setTooltipClipped] = useState(false)
  const bounds = snapshot.manifest.bounds
  useEffect(() => {
    if (active && props.pickingChallenge && props.placing) canvas.current?.scrollIntoView?.({ block: 'nearest' })
  }, [active, props.pickingChallenge, props.placing])
  useLayoutEffect(() => {
    setCoordinateInput({ x: '', z: '', error: '' })
    setCoordinateTarget(null)
  }, [snapshot.manifest.worldId, bounds.minX, bounds.minZ, bounds.width, bounds.height])
  const discardPointerFrame = useCallback(() => {
    frameGeneration.current++
    if (frame.current !== null) cancelAnimationFrame(frame.current)
    frame.current = null
    pending.current = null
  }, [])
  const flushPointerFrame = useCallback(() => {
    const next = pending.current
    discardPointerFrame()
    if (!next) return viewRef.current
    let current = viewRef.current
    if (next.dx || next.dz) {
      current = { ...current, x: current.x + next.dx, z: current.z + next.dz }
      updateView(current)
    }
    const x = (next.point.x - current.x) / current.scale + bounds.minX
    const z = (next.point.z - current.z) / current.scale + bounds.minZ
    setCoordinates(`X ${Math.floor(x)} / Z ${Math.floor(z)}`)
    setPointer(next.point.hover ? { x: next.point.x, z: next.point.z } : null)
    return current
  }, [bounds.minX, bounds.minZ, discardPointerFrame, updateView])
  const endPointer = useCallback(() => {
    flushPointerFrame()
    drag.current = null
    setPointer(null)
  }, [flushPointerFrame])
  useLayoutEffect(() => {
    discardPointerFrame()
    drag.current = null
    setPointer(null)
    return discardPointerFrame
  }, [active, snapshot, props.placing, props.showProposals, discardPointerFrame])
  const detailIdentity = useMemo(() => ({ revision: snapshot.manifest.exportRevision, worldId: props.planningWorldId,
    fingerprint: snapshot.manifest.terrainFingerprint, minX: bounds.minX, minZ: bounds.minZ, width: bounds.width, height: bounds.height }),
   [snapshot.manifest.exportRevision, props.planningWorldId, snapshot.manifest.terrainFingerprint, bounds.minX, bounds.minZ, bounds.width, bounds.height])
  const detail = detailResource?.identity === detailIdentity ? detailResource.image : null
  const detailNeeded = active && layer === 'terrain' && view.scale >= .4
  const grid = useMemo(() => new Map(snapshot.cells.map((cell, index) => [`${cell.x},${cell.z}`, index])), [snapshot.cells])
  const visibleProposals = useMemo(() => plan?.proposals.filter(item => !region || item.regionId === region) ?? [], [plan, region])
  const masters = useMemo(() => new Map(props.placementCatalog?.spawners.map(item => [item.id, item]) ?? []), [props.placementCatalog])
  const masterStyles = useMemo(() => new Map([...masters].map(([id, master]) => {
    const levels = spawnerLevels(master.levels ?? [])
    return [id, { levels, color: markerMode === 'masters' ? spawnerMasterColor(id) : levels.color }]
  })), [masters, markerMode])
  const masterNumbers = useMemo(() => spawnerMasterNumbers([...masters.keys()]), [masters])
  const placements = useMemo(() => (props.placements ?? []).filter(item => item.worldId === snapshot.manifest.worldId), [props.placements, snapshot.manifest.worldId])
  const regionClusters = useMemo(() => {
    const points: RegionLabelPoint[] = []
    for (const placement of placements) {
      if (placement.kind !== 'spawner' || !placement.enabled) continue
      const region = masters.get(placement.templateId ?? '')?.region?.trim()
      if (region) points.push({ x: placement.x + .5, z: placement.z + .5, region })
    }
    return clusterSpawnerRegions(points)
  }, [placements, masters])
  const regionAnchors = useMemo(() => regionLabelAnchors(regionClusters, view.scale), [regionClusters, view.scale])
  const terrain = useMemo(() => coverageTerrain(bounds, snapshot.cells), [bounds, snapshot.cells])
  const coverageReady = props.showProposals === false
    ? props.placementsReady ?? (props.placements !== undefined && props.placementCatalog !== undefined) : plan !== null
  const coverageSources = useMemo(() => {
    const circles: CoverageSource[] = []
    let unknown = 0
    const add = (id: string, label: string, x: number, z: number, radius: number | null | undefined) => {
      if (!hasRadius(radius) || !Number.isFinite(x) || !Number.isFinite(z)) { unknown++; return }
      circles.push({ id, label, x: x + .5, z: z + .5, radius })
    }
    if (props.showProposals === false) {
      for (const item of placements) if (item.kind === 'spawner' && item.enabled) {
        const master = masters.get(item.templateId ?? '')
        add(item.placementId, `${plainName(master?.name ?? item.templateId ?? 'マスター不明')} · ${spawnerLevels(master?.levels ?? []).label}`, item.x, item.z, master?.radiusMeters)
      }
    } else {
      for (const item of visibleProposals) add(item.proposalId, item.spawnMobs.map(mob => `${plainName(mob.name)} · 出現 Lv.${mob.level}`).join(' / '), item.x, item.z, item.radiusMeters)
    }
    return { circles, unknown }
  }, [props.showProposals, placements, masters, visibleProposals])
  const coverageCalculator = useMemo(createCoverageCalculator, [])
  const coverage = useMemo(() => {
    if (!showCoverage || !coverageReady) { coverageCalculator.clear(); return null }
    return coverageCalculator.calculate(terrain, coverageSources.circles)
  }, [showCoverage, coverageReady, terrain, coverageSources, coverageCalculator])
  const coverageReasonCodes = reason ? plan?.reasonCodes : undefined
  const coverageSummary = useMemo(() => {
    const totals = [0, 0, 0]
    const indices: number[][] = [[], [], []]
    coverage?.counts.forEach((count, index) => {
      const cell = snapshot.cells[index]
      if (count >= 0 && (!region || cell.regionId === region) && (!reason || (coverageReasonCodes?.[index] ?? cell.reasonCode) === reason)) {
        totals[count]++
        indices[count].push(index)
      }
    })
    return { totals, indices }
  }, [coverage, snapshot.cells, region, reason, coverageReasonCodes])
  const coverageRaster = useMemo(() => {
    if (!coverage) return null
    const image = document.createElement('canvas')
    image.width = terrain.width; image.height = terrain.height
    const ctx = image.getContext('2d')
    if (!ctx) return image
    for (let index = 0; index < snapshot.cells.length; index++) {
      const cell = snapshot.cells[index], count = coverage.counts[index]
      if (count < 0 || (region && cell.regionId !== region) || (reason && (coverageReasonCodes?.[index] ?? cell.reasonCode) !== reason)) continue
      ctx.fillStyle = coverageColors[count]
      ctx.fillRect((cell.x - bounds.minX) / bounds.cellSize, (cell.z - bounds.minZ) / bounds.cellSize, 1, 1)
    }
    return image
  }, [coverage, terrain, snapshot.cells, bounds, region, reason, coverageReasonCodes])
  const orderedPlacements = useMemo(() => [...placements].sort((a, b) => Number(a.placementId === props.selectedPlacement) - Number(b.placementId === props.selectedPlacement)), [placements, props.selectedPlacement])
  const placementIndex = useMemo(() => createMapPointIndex(orderedPlacements), [orderedPlacements])
  const gatheringPoints = useMemo(() => {
    const points = new Map<string, GatheringPoint>()
    for (const marker of props.gatheringSpawners ?? []) {
      const key = gatheringColumnKey(marker)
      const point = points.get(key)
      if (point) point.markers.push(marker)
      else points.set(key, { x: marker.x, z: marker.z, markers: [marker] })
    }
    return points
  }, [props.gatheringSpawners])
  const gatheringIndex = useMemo(() => gatheringPoints.size ? createMapPointIndex([...gatheringPoints.values()]) : null, [gatheringPoints])
  const selectedGathering = gatheringSelection && gatheringPoints.get(gatheringColumnKey(gatheringSelection)) === gatheringSelection ? gatheringSelection : null
  const proposalIndex = useMemo(() => createMapPointIndex(visibleProposals), [visibleProposals])
  const placementAt = useCallback((px: number, pz: number, current = view) => {
    let distance = 8, nearestOrder = -1
    let nearest: WorldPlacement | undefined
    // Equal-distance overlaps use the point drawn last, including a selected point.
    placementIndex.forEachNear((px - current.x) / current.scale + bounds.minX - .5, (pz - current.z) / current.scale + bounds.minZ - .5, 8 / current.scale, (item, order) => {
      const next = Math.hypot((item.x + .5 - bounds.minX) * current.scale + current.x - px, (item.z + .5 - bounds.minZ) * current.scale + current.z - pz)
      if (next < distance || (nearest && next === distance && order > nearestOrder)) { distance = next; nearest = item; nearestOrder = order }
    })
    return nearest
  }, [placementIndex, bounds.minX, bounds.minZ, view])
  const gatheringAt = useCallback((px: number, pz: number, current = view): GatheringPoint | null => {
    if (!gatheringIndex) return null
    const worldX = (px - current.x) / current.scale + bounds.minX - .5
    const worldZ = (pz - current.z) / current.scale + bounds.minZ - .5
    const radius = gatheringMarkerSize(current.scale) + 2
    let distance = radius, nearestOrder = -1
    let nearest: GatheringPoint | null = null
    gatheringIndex.forEachNear(worldX, worldZ, radius / current.scale, (point, order) => {
      const next = Math.hypot(point.x - worldX, point.z - worldZ) * current.scale
      if (next < distance || (nearest && next === distance && order > nearestOrder)) {
        nearest = point; distance = next; nearestOrder = order
      }
    })
    return nearest
  }, [gatheringIndex, view, bounds.minX, bounds.minZ])
  const hoverPoint = pointer && active && !props.placing && pointer.x >= 0 && pointer.z >= 0 && pointer.x < size.width && pointer.z < size.height ? pointer : null
  const hoveredGathering = useMemo(() => hoverPoint ? gatheringAt(hoverPoint.x, hoverPoint.z) : null, [hoverPoint, gatheringAt])
  const hovered = useMemo(() => {
    if (!hoverPoint) return null
    const placement = placementAt(hoverPoint.x, hoverPoint.z)
    if (placement) {
      if (placement.kind !== 'spawner') return null
      const master = masters.get(placement.templateId ?? '')
      const levels = [...new Set(master?.levels?.filter(level => Number.isFinite(level) && level > 0) ?? [])].sort((a, b) => a - b)
      return { title: `Dev スポナー · ${placement.enabled ? '有効' : '無効'}`, id: placement.templateId ?? 'マスター未選択',
        placementId: placement.placementId, proposalId: null, radiusMeters: hasRadius(master?.radiusMeters) ? master.radiusMeters : null,
        region: master?.region?.trim(),
        // Catalog names already pair every mob's Japanese name with its spawn level.
        names: [plainName(master?.name ?? '').trim() || `出現モブ不明 (${placement.templateId ?? 'マスター未選択'})`],
        levels: levels.length ? levels.map(level => `Lv.${level}`).join(' / ') : 'Lv.不明' }
    }
    if (props.showProposals === false) return null
    const worldX = (hoverPoint.x - view.x) / view.scale + bounds.minX - .5
    const worldZ = (hoverPoint.z - view.z) / view.scale + bounds.minZ - .5
    let distance = 6, nearestOrder = -1
    let nearest: (typeof visibleProposals)[number] | undefined
    proposalIndex.forEachNear(worldX, worldZ, 6 / view.scale, (item, order) => {
      const next = Math.hypot((item.x + .5 - bounds.minX) * view.scale + view.x - hoverPoint.x, (item.z + .5 - bounds.minZ) * view.scale + view.z - hoverPoint.z)
      if (next < distance || (nearest && next === distance && order > nearestOrder)) { distance = next; nearest = item; nearestOrder = order }
    })
    return nearest ? { title: 'AI 配置案', id: nearest.spawnerId, placementId: null, proposalId: nearest.proposalId,
      region: null,
      radiusMeters: hasRadius(nearest.radiusMeters) ? nearest.radiusMeters : null, levels: '', names: nearest.spawnMobs.map(mob => {
      const name = plainName(mob.name).trim() || `モブ名不明 (${mob.mobId})`
      const suffix = name.match(/\s+Lv\.\s*(\d+)\s*$/i)
      const sameLevel = suffix && Number(suffix[1]) === mob.level
      return `${sameLevel ? name.slice(0, suffix.index).trim() : name} · ${suffix && !sameLevel ? '出現 ' : ''}${Number.isFinite(mob.level) && mob.level > 0 ? `Lv.${mob.level}` : 'Lv.不明'}`
    }) } : null
  }, [hoverPoint, props.showProposals, placementAt, masters, proposalIndex, bounds.minX, bounds.minZ, view])
  const hoveredPlacementId = hovered?.placementId ?? null, hoveredProposalId = hovered?.proposalId ?? null
  const tooltipText = [
    ...(hovered ? [hovered.title, hovered.region, hovered.id, hovered.levels, hovered.radiusMeters, ...hovered.names] : []),
    ...(hoveredGathering?.markers.map(gatheringDetails) ?? []),
  ].join('\n')
  useLayoutEffect(() => {
    if (!tooltip.current) return
    const rect = tooltip.current.getBoundingClientRect()
    setTooltipSize(current => current.width === rect.width && current.height === rect.height ? current : { width: rect.width, height: rect.height })
    const content = tooltipContent.current
    setTooltipClipped(!!content && content.scrollHeight > content.clientHeight)
  }, [tooltipText, size])
  const panelWindow = usePanelDocument().defaultView!
  useEffect(() => {
    panelWindow.addEventListener('blur', endPointer)
    return () => panelWindow.removeEventListener('blur', endPointer)
  }, [endPointer, panelWindow])
  const visibleMasters = useMemo(() => [...new Set(placements.filter(item => item.kind === 'spawner').map(item => item.templateId))]
    .sort((a, b) => (masterNumbers.get(a ?? '') ?? Infinity) - (masterNumbers.get(b ?? '') ?? Infinity)), [placements, masterNumbers])
  const selected = placements.find(item => item.placementId === props.selectedPlacement)
  const fit = useCallback(() => {
    discardPointerFrame()
    drag.current = null
    const { width, height } = sizeRef.current
    const scale = Math.min((width - 32) / bounds.width, (height - 32) / bounds.height)
    updateView({ scale, x: (width - bounds.width * scale) / 2, z: (height - bounds.height * scale) / 2 })
  }, [bounds, discardPointerFrame, updateView])
  useEffect(() => { fit() }, [fit])
  useEffect(() => {
    const element = canvas.current?.parentElement
    if (!element || !active) return
    const resize = () => {
      setPixelRatio(panelWindow.devicePixelRatio || 1)
      const rect = element.getBoundingClientRect()
      if (rect.width && rect.height && (!measured.current || rect.width !== sizeRef.current.width || rect.height !== sizeRef.current.height)) {
        const previous = sizeRef.current
        sizeRef.current = { width: rect.width, height: rect.height }
        if (!measured.current) {
          measured.current = true
          const scale = Math.min((rect.width - 32) / bounds.width, (rect.height - 32) / bounds.height)
          discardPointerFrame()
          updateView({ scale, x: (rect.width - bounds.width * scale) / 2, z: (rect.height - bounds.height * scale) / 2 })
        } else {
          const current = flushPointerFrame()
          updateView({ ...current, x: current.x + (rect.width - previous.width) / 2, z: current.z + (rect.height - previous.height) / 2 })
        }
        setSize(sizeRef.current)
      }
    }
    resize()
    const observer = new ResizeObserver(resize)
    observer.observe(element)
    panelWindow.addEventListener('resize', resize)
    return () => { observer.disconnect(); panelWindow.removeEventListener('resize', resize) }
  }, [active, bounds, discardPointerFrame, flushPointerFrame, updateView, panelWindow])
  useEffect(() => {
    if (!focus) return
    discardPointerFrame()
    drag.current = null
    const { width, height } = sizeRef.current
    const scale = Math.max(.7, Math.min(width, height) / 700)
    updateView({ scale, x: width / 2 - (focus.x - bounds.minX) * scale, z: height / 2 - (focus.z - bounds.minZ) * scale })
  }, [focus, bounds, discardPointerFrame, updateView])
  useEffect(() => {
    if (!detailNeeded || detail) return
    let cancelled = false
    let image: HTMLImageElement | null = null
    let loaded = false
    if (typeof fetch !== 'function') return
    const controller = new AbortController()
    fetch(spawnerPlanningUrl('terrain-detail', detailIdentity.revision, detailIdentity.worldId), { signal: controller.signal })
      .then(response => {
        flagAndroidSessionExpiry(response)
        return response.ok ? response.json() : null
      })
      .then(metadata => {
        if (cancelled || !metadata || metadata.schemaVersion !== 1 || metadata.blocksPerPixel !== 1 ||
            metadata.terrainFingerprint !== detailIdentity.fingerprint || metadata.minX !== detailIdentity.minX ||
            metadata.minZ !== detailIdentity.minZ || metadata.width !== detailIdentity.width || metadata.height !== detailIdentity.height) return
        image = new Image()
        const candidate = image
        image.onload = () => {
          if (!cancelled && candidate.naturalWidth === detailIdentity.width && candidate.naturalHeight === detailIdentity.height) {
            loaded = true
            setDetailResource({ identity: detailIdentity, image: candidate })
          }
        }
        image.src = spawnerPlanningUrl('terrain-detail/image', detailIdentity.revision, detailIdentity.worldId)
      }).catch(() => { /* The 16m raster remains available. */ })
    return () => {
      cancelled = true; controller.abort()
      if (image) {
        image.onload = null
        if (!loaded) image.src = ''
      }
    }
  }, [detailIdentity, detailNeeded, detail])
  const rasterReasonCodes = layer === 'reasons' || reason ? plan?.reasonCodes : undefined
  const raster = useMemo(() => {
    const image = document.createElement('canvas')
    image.width = bounds.width / bounds.cellSize
    image.height = bounds.height / bounds.cellSize
    const ctx = image.getContext('2d')
    if (!ctx) return image
    for (let index = 0; index < snapshot.cells.length; index++) {
      const cell = snapshot.cells[index]
      const code = rasterReasonCodes?.[index] ?? cell.reasonCode
      let color = layer === 'levels' ? levelColor(cell.targetLevel) : layer === 'reasons' ? reasonColor(code) : terrainColor(cell)
      if (layer === 'levels' && cell.status !== 'ok') color = terrainColor(cell)
      if (layer === 'terrain' && cell.status === 'ok' && cell.candidateY != null && !/water|lava/.test(cell.surface ?? '')) {
        const east = snapshot.cells[grid.get(`${cell.x + bounds.cellSize},${cell.z}`) ?? -1]
        const south = snapshot.cells[grid.get(`${cell.x},${cell.z + bounds.cellSize}`) ?? -1]
        const slope = ((east?.candidateY ?? cell.candidateY) + (south?.candidateY ?? cell.candidateY) - cell.candidateY * 2) / bounds.cellSize
        const shade = Math.max(.68, Math.min(1.16, 1 - slope * .18))
        color = `rgb(${[1, 3, 5].map(offset => Math.min(255, Math.round(parseInt(color.slice(offset, offset + 2), 16) * shade))).join(',')})`
      }
      ctx.fillStyle = color
      const x = (cell.x - bounds.minX) / bounds.cellSize, z = (cell.z - bounds.minZ) / bounds.cellSize
      ctx.fillRect(x, z, 1, 1)
      if ((region && cell.regionId !== region) || (reason && code !== reason)) {
        ctx.fillStyle = '#0b1423dc'
        ctx.fillRect(x, z, 1, 1)
      }
    }
    return image
  }, [snapshot.cells, bounds, grid, layer, rasterReasonCodes, region, reason])
  const detailMask = useMemo(() => {
    if (!region && !reason) return null
    const mask = document.createElement('canvas')
    mask.width = bounds.width / bounds.cellSize
    mask.height = bounds.height / bounds.cellSize
    const ctx = mask.getContext('2d')
    if (!ctx) return mask
    ctx.fillStyle = '#0b1423dc'
    snapshot.cells.forEach((cell, index) => {
      const code = coverageReasonCodes?.[index] ?? cell.reasonCode
      if ((!region || cell.regionId === region) && (!reason || code === reason)) return
      ctx.fillRect((cell.x - bounds.minX) / bounds.cellSize, (cell.z - bounds.minZ) / bounds.cellSize, 1, 1)
    })
    return mask
  }, [snapshot.cells, bounds, coverageReasonCodes, region, reason])
  // Cache the complete scene at the current view. Pointer and tooltip movement do not
  // invalidate terrain, roads, markers or the batched range layer.
  const scene = useMemo(() => {
    const element = document.createElement('canvas'), ctx = element.getContext('2d')
    if (!ctx || !active) return null
    const ratio = pixelRatio
    element.width = Math.round(size.width * ratio)
    element.height = Math.round(size.height * ratio)
    ctx.setTransform(ratio, 0, 0, ratio, 0, 0)
    ctx.clearRect(0, 0, size.width, size.height)
    ctx.imageSmoothingEnabled = false
    ctx.drawImage(raster, view.x, view.z, bounds.width * view.scale, bounds.height * view.scale)
    if (layer === 'terrain' && detail && view.scale >= .4)
      ctx.drawImage(detail, view.x, view.z, bounds.width * view.scale, bounds.height * view.scale)
    if (layer === 'terrain' && detail && view.scale >= .4 && detailMask)
      ctx.drawImage(detailMask, view.x, view.z, bounds.width * view.scale, bounds.height * view.scale)
    if (coverageRaster) ctx.drawImage(coverageRaster, view.x, view.z, bounds.width * view.scale, bounds.height * view.scale)
    const screen = (x: number, z: number) => [(x - bounds.minX) * view.scale + view.x, (z - bounds.minZ) * view.scale + view.z]
    const road = props.showProposals === false ? null : planningRoad(snapshot.manifest)
    if (road) {
      for (const terrain of [false, true]) {
        ctx.beginPath()
        for (const [start, end] of road.edges) {
          const a = road.nodes[start], b = road.nodes[end]
          if (!a || !b || (a.kind === 'terrain' || b.kind === 'terrain') !== terrain) continue
          const [ax, az] = screen(a.x, a.z), [bx, bz] = screen(b.x, b.z)
          ctx.moveTo(ax, az); ctx.lineTo(bx, bz)
        }
        ctx.setLineDash(terrain ? [4, 3] : [])
        ctx.strokeStyle = '#142736'; ctx.lineWidth = 5; ctx.stroke()
        ctx.strokeStyle = terrain ? '#8de0e6' : '#f5cd80'; ctx.lineWidth = 2; ctx.stroke()
      }
      ctx.setLineDash([])
    }
    const ranges: MapCircle[] = []
    if (radii) {
      for (const proposal of props.showProposals === false ? [] : visibleProposals) {
        if (!hasRadius(proposal.radiusMeters) || selectedProposal === proposal.proposalId) continue
        const [x, z] = screen(proposal.x + .5, proposal.z + .5), radius = proposal.radiusMeters * view.scale
        if (circleIntersectsViewport(x, z, radius, size.width, size.height)) ranges.push({ x, z, radius, color: '#d3dfb83d' })
      }
      for (const placement of placements) {
        const template = masters.get(placement.templateId ?? '')
        if (placement.kind !== 'spawner' || !hasRadius(template?.radiusMeters) || props.selectedPlacement === placement.placementId) continue
        const [x, z] = screen(placement.x + .5, placement.z + .5), radius = template.radiusMeters * view.scale
        const color = masterStyles.get(placement.templateId ?? '')?.color ?? (markerMode === 'masters' ? spawnerMasterColor(placement.templateId) : unknownLevels.color)
        if (circleIntersectsViewport(x, z, radius, size.width, size.height)) ranges.push({ x, z, radius, color: `${color}80` })
      }
      drawSpawnerRanges(ctx, ranges)
    }
    // Lay out region names before marker labels so those labels avoid them; the names are drawn on top later.
    const regionFont = `bold ${Math.round(Math.min(22, Math.max(13, 12 + view.scale * 2)))}px sans-serif`
    const drawn: { region: string; x: number; z: number; left: number; right: number; top: number; bottom: number }[] = []
    if (regionLabelsAvailable && showRegionLabels && regionAnchors.length) {
      const px = Math.round(Math.min(22, Math.max(13, 12 + view.scale * 2)))
      const halfHeight = (px + 6) / 2
      ctx.save()
      ctx.font = regionFont
      for (const { region, x: worldX, z: worldZ } of regionAnchors) {
        const [x, z] = screen(worldX, worldZ)
        const halfWidth = ctx.measureText(region).width / 2 + 6
        const box = { region, x, z, left: x - halfWidth, right: x + halfWidth, top: z - halfHeight, bottom: z + halfHeight }
        if (box.right <= 0 || box.bottom <= 0 || box.left >= size.width || box.top >= size.height) continue
        if (drawn.some(other =>
          (region === other.region && Math.hypot(x - other.x, z - other.z) <= 260)
          || (box.left < other.right && box.right > other.left && box.top < other.bottom && box.bottom > other.top))) continue
        drawn.push(box)
      }
      ctx.restore()
    }
    for (const proposal of props.showProposals === false ? [] : visibleProposals) {
      const [x, z] = screen(proposal.x + .5, proposal.z + .5)
      const selected = selectedProposal === proposal.proposalId
      const radius = hasRadius(proposal.radiusMeters) ? proposal.radiusMeters * view.scale : 0
      if (radius > 0 && selected && circleIntersectsViewport(x, z, radius, size.width, size.height)) {
        ctx.beginPath(); ctx.arc(x, z, radius, 0, Math.PI * 2)
        ctx.strokeStyle = '#fff1a2'; ctx.lineWidth = 2; ctx.stroke()
      }
      if (x < -6 || z < -6 || x > size.width + 6 || z > size.height + 6) continue
      const r = selected ? 6 : view.scale > .3 ? 4 : 2
      ctx.beginPath(); ctx.moveTo(x, z - r); ctx.lineTo(x + r, z + r); ctx.lineTo(x - r, z + r); ctx.closePath()
      ctx.fillStyle = selected ? '#fff0ac' : '#e3f2c8'; ctx.fill()
      ctx.strokeStyle = '#101b29'; ctx.lineWidth = 1; ctx.stroke()
    }
    const labels = createMapLabelIndex()
    // Label index rows are 20px tall, so reserve region names that are taller with a second row.
    for (const box of drawn) {
      labels.add({ x: box.left, z: box.top, width: box.right - box.left })
      if (box.bottom - box.top > 20) labels.add({ x: box.left, z: box.bottom - 20, width: box.right - box.left })
    }
    // Draw the selection last so dense neighboring points cannot cover it.
    for (const placement of orderedPlacements) {
      const [x, z] = screen(placement.x + .5, placement.z + .5)
      const selected = props.selectedPlacement === placement.placementId
      const template = masters.get(placement.templateId ?? '')
      const style = masterStyles.get(placement.templateId ?? ''), levels = style?.levels ?? unknownLevels
      const color = placement.kind === 'spawner' ? style?.color ?? (markerMode === 'masters' ? spawnerMasterColor(placement.templateId) : levels.color) : placement.kind === 'npc' ? '#ec99fa' : placement.kind === 'gathering_spawner' ? '#7adb96' : placement.display ? '#8bd6ff' : '#f7cf6d'
      const number = masterNumbers.get(placement.templateId ?? '')
      const radius = hasRadius(template?.radiusMeters) ? template.radiusMeters * view.scale : 0
      if (placement.kind === 'spawner' && radius > 0 && selected && circleIntersectsViewport(x, z, radius, size.width, size.height)) {
        ctx.beginPath(); ctx.arc(x, z, radius, 0, Math.PI * 2)
        ctx.strokeStyle = '#ffffff'; ctx.lineWidth = 2; ctx.stroke()
      }
      if (x < -60 || z < -60 || x > size.width + 60 || z > size.height + 60) continue
      const r = selected ? 8 : view.scale > .3 ? 5 : 2.8
      ctx.beginPath()
      if (placement.kind === 'npc') { ctx.moveTo(x, z - r); ctx.lineTo(x + r, z); ctx.lineTo(x, z + r); ctx.lineTo(x - r, z); ctx.closePath() }
      else if (placement.kind === 'waystone') ctx.rect(x - r, z - r, r * 2, r * 2)
      else ctx.arc(x, z, r, 0, Math.PI * 2)
      ctx.fillStyle = placement.enabled ? color : '#152131'; ctx.fill()
      ctx.strokeStyle = '#0b1320'; ctx.lineWidth = selected ? 4 : 2; ctx.stroke()
      ctx.strokeStyle = placement.enabled ? selected ? '#fff' : '#edf4f7' : color
      ctx.lineWidth = selected ? 2 : 1; ctx.stroke()
      if (!placement.enabled) { ctx.beginPath(); ctx.moveTo(x - r, z + r); ctx.lineTo(x + r, z - r); ctx.stroke() }
      if (selected || (placement.kind === 'spawner' && view.scale >= 2)) {
        const text = placement.kind === 'spawner' ? `#${number ?? '?'} ${selected ? plainName(template?.name ?? placement.templateId ?? 'マスター不明') + ' · ' : ''}${levels.label}${placement.enabled ? '' : ' · 無効'}`
          : `${placement.kind === 'npc' ? plainName(props.placementCatalog?.npcs.find(item => item.id === placement.templateId)?.name ?? placement.templateId ?? 'NPC') : plainName(placement.display?.id ?? placement.dummy?.id ?? placement.templateId ?? placement.waystone?.name ?? '道標')}${placement.enabled ? '' : ' · 無効'}`
        ctx.font = 'bold 11px sans-serif'
        const width = Math.min(size.width - 16, ctx.measureText(text).width + 12)
        const lx = Math.max(4, Math.min(size.width - width - 4, x + r + 5)), lz = Math.max(4, Math.min(size.height - 20, z - 10))
        if (selected || !labels.overlaps({ x: lx, z: lz, width })) {
          ctx.fillStyle = '#101b29ee'; ctx.fillRect(lx, lz, width, 20)
          ctx.strokeStyle = selected ? '#fff' : color; ctx.lineWidth = 1; ctx.strokeRect(lx, lz, width, 20)
          ctx.fillStyle = '#fff'; ctx.fillText(text, lx + 6, lz + 14, width - 12)
          labels.add({ x: lx, z: lz, width })
        }
      }
    }
    if (gatheringPoints.size) {
      const r = gatheringMarkerSize(view.scale)
      ctx.save()
      ctx.beginPath()
      for (const point of gatheringPoints.values()) {
        const [x, z] = screen(point.x + .5, point.z + .5)
        if (x < -r || z < -r || x > size.width + r || z > size.height + r) continue
        ctx.moveTo(x - r, z); ctx.lineTo(x + r, z)
        ctx.moveTo(x, z - r); ctx.lineTo(x, z + r)
      }
      ctx.strokeStyle = '#101b29'; ctx.lineWidth = 4; ctx.stroke()
      ctx.strokeStyle = gatheringMarkerColor; ctx.lineWidth = 2; ctx.stroke()
      ctx.restore()
    }
    if (drawn.length) {
      ctx.save()
      ctx.font = regionFont
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.strokeStyle = '#101b29d9'
      ctx.lineWidth = 4
      ctx.lineJoin = 'round'
      ctx.fillStyle = '#fff3cf'
      for (const { region, x, z } of drawn) { ctx.strokeText(region, x, z); ctx.fillText(region, x, z) }
      ctx.restore()
    }
    const spawn = snapshot.manifest.spawn
    const [sx, sz] = screen(spawn.x, spawn.z)
    ctx.beginPath(); ctx.arc(sx, sz, 48 * view.scale, 0, Math.PI * 2)
    ctx.strokeStyle = '#f3d690'; ctx.stroke()
    ctx.beginPath(); ctx.arc(sx, sz, 5, 0, Math.PI * 2); ctx.fillStyle = '#ffdb85'; ctx.fill()
    ctx.font = '12px sans-serif'; ctx.fillText('開始地点', sx + 9, sz + 4)
    if (selectedCell !== null && snapshot.cells[selectedCell]) {
      const cell = snapshot.cells[selectedCell]
      const [x, z] = screen(cell.x, cell.z)
      ctx.strokeStyle = '#fff'; ctx.lineWidth = 2; ctx.strokeRect(x, z, bounds.cellSize * view.scale, bounds.cellSize * view.scale)
    }
    const metres = view.scale > 8 ? 5 : view.scale > 2 ? 20 : view.scale > 1 ? 50 : view.scale > .3 ? 100 : 500
    ctx.fillStyle = '#d7e1eb'; ctx.fillRect(size.width - metres * view.scale - 18, size.height - 22, metres * view.scale, 2)
    ctx.fillText(`${metres} m`, size.width - metres * view.scale - 18, size.height - 29)
    return element
  }, [active, raster, detail, detailMask, coverageRaster, layer, view, size, pixelRatio, bounds, radii, visibleProposals, snapshot, selectedCell, selectedProposal, orderedPlacements, placements, masters, masterStyles, masterNumbers, markerMode, props.placementCatalog, props.selectedPlacement, props.showProposals, gatheringPoints, regionLabelsAvailable, showRegionLabels, regionAnchors])
  useEffect(() => {
    const element = canvas.current, ctx = element?.getContext('2d')
    if (!element || !ctx || !active || !scene) return
    // Resizing resets the context and backing store; only do it when dimensions change.
    if (element.width !== scene.width) element.width = scene.width
    if (element.height !== scene.height) element.height = scene.height
    const ratio = pixelRatio
    ctx.setTransform(ratio, 0, 0, ratio, 0, 0)
    ctx.imageSmoothingEnabled = false
    ctx.clearRect(0, 0, size.width, size.height)
    ctx.drawImage(scene, 0, 0, size.width, size.height)
    const placement = hoveredPlacementId ? placements.find(item => item.placementId === hoveredPlacementId && item.placementId !== props.selectedPlacement) : null
    const proposal = hoveredProposalId ? visibleProposals.find(item => item.proposalId === hoveredProposalId && item.proposalId !== selectedProposal) : null
    const point = placement ?? proposal
    const radius = placement ? masters.get(placement.templateId ?? '')?.radiusMeters : proposal?.radiusMeters
    if (point && hasRadius(radius)) {
      const x = (point.x + .5 - bounds.minX) * view.scale + view.x, z = (point.z + .5 - bounds.minZ) * view.scale + view.z
      ctx.beginPath(); ctx.arc(x, z, radius * view.scale, 0, Math.PI * 2)
      // An opaque wider stroke replaces the normal ring visually, without rebuilding it.
      ctx.strokeStyle = '#9ee9ef'; ctx.lineWidth = 2; ctx.stroke()
    }
  }, [active, scene, size, pixelRatio, view, bounds, hoveredPlacementId, hoveredProposalId, placements, visibleProposals, masters, props.selectedPlacement, selectedProposal])
  const zoom = useCallback((factor: number, x = size.width / 2, z = size.height / 2) => {
    const current = flushPointerFrame()
    const minimum = Math.min((size.width - 32) / bounds.width, (size.height - 32) / bounds.height)
    const scale = Math.max(minimum, Math.min(16, current.scale * factor)), ratio = scale / current.scale
    updateView({ scale, x: x - (x - current.x) * ratio, z: z - (z - current.z) * ratio })
  }, [size, bounds, flushPointerFrame, updateView])
  useEffect(() => {
    const element = canvas.current
    const map = element?.parentElement
    if (!element || !map || !active) return
    const wheel = (event: WheelEvent) => {
      if (event.target !== element && !(event.target instanceof Element && event.target.closest('.sp-challenge-entry'))) return
      event.preventDefault()
      const rect = element.getBoundingClientRect()
      zoom(event.deltaY < 0 ? 1.18 : 1 / 1.18, event.clientX - rect.left, event.clientY - rect.top)
    }
    map.addEventListener('wheel', wheel, { passive: false })
    return () => map.removeEventListener('wheel', wheel)
  }, [active, zoom])
  function jumpToCoordinates() {
    if (!active) return
    const x = Number(coordinateInput.x), z = Number(coordinateInput.z)
    const error = !coordinateInput.x.trim() || !coordinateInput.z.trim() || !Number.isFinite(x) || !Number.isFinite(z)
      ? 'XとZに数値を入力してください。'
      : x < bounds.minX || x >= bounds.minX + bounds.width || z < bounds.minZ || z >= bounds.minZ + bounds.height
        ? '解析範囲内の座標を入力してください。' : ''
    setCoordinateInput(current => ({ ...current, error }))
    if (error) return
    discardPointerFrame()
    drag.current = null
    setPointer(null)
    const scale = Math.min(16, Math.max(.7, viewRef.current.scale))
    const { width, height } = sizeRef.current
    updateView({ scale, x: width / 2 - (x - bounds.minX) * scale, z: height / 2 - (z - bounds.minZ) * scale })
    setCoordinateTarget({ x, z })
    setCoordinates(`X ${x} / Z ${z}`)
    canvas.current?.focus()
  }
  const coordinateDescription = `${coordinateHelpId}${coordinateInput.error ? ` ${coordinateHelpId}-error` : ''}`
  const markerLegend = <div className="sp-marker-key" aria-label="スポナーの凡例">
    {markerMode === 'levels' && <div className="sp-marker-bands">{spawnerLevelBands.map(band => <span key={band.label}><i style={{ background: band.color }} />{band.label}</span>)}<span><i style={{ background: '#b0bbc8' }} />複数レベル・不明</span></div>}
    <SpawnerMasterLegend ids={visibleMasters} masters={masters} numbers={masterNumbers} mode={markerMode} />
    <p>2px/m以上に拡大すると番号と実レベルを表示します。通常は選択した点だけにラベルを表示し、密集時は重なるラベルを省略します。</p>
    {layer === 'terrain' && <p><span className="sp-spawn-dot">●</span> 開始地点　<i className="sp-unknown-key" />青灰: 未解析・解析失敗　<i className="sp-absent-key" />濃灰: 未保存。地形や水域とは区別しています。{props.showProposals !== false && '詳細は区画の選択、または「配置・未配置の理由」で確認できます。'}</p>}
  </div>
  const selectedEntry = props.challengeEntries?.find(entry => entry.path === props.selectedChallenge)
  const draft = props.challengePosition
  const draftMoved = draft && selectedEntry && (draft.x !== selectedEntry.x || draft.z !== selectedEntry.z)
  const draftHeightChanged = props.challengeDirty && draft && selectedEntry && !draftMoved && draft.y !== selectedEntry.y
  const candidate = draft && (!selectedEntry || (props.challengeDirty && draftMoved)) ? draft : null
  const markerPosition = ({ x, z }: { x: number; z: number }) => ({
    left: (x - bounds.minX) * view.scale + view.x,
    top: (z - bounds.minZ) * view.scale + view.z,
  })
  const challengeMarkers = useMemo(() => {
    const occupied: MarkerPosition[] = []
    const overlapsGathering = (left: number, top: number) => {
      if (!gatheringIndex) return false
      const reach = (challengeMarkerInset + gatheringMarkerSize(view.scale) + 2) / view.scale
      const x = (left - view.x) / view.scale + bounds.minX - .5
      const z = (top - view.z) / view.scale + bounds.minZ - .5
      let overlaps = false
      gatheringIndex.forEachNear(x, z, reach, point => {
        if (Math.abs(point.x - x) < reach && Math.abs(point.z - z) < reach) overlaps = true
      })
      return overlaps
    }
    return (props.challengeEntries ?? []).flatMap(entry => {
      const anchor = { left: (entry.x - bounds.minX) * view.scale + view.x, top: (entry.z - bounds.minZ) * view.scale + view.z }
      if (anchor.left < 0 || anchor.left > size.width || anchor.top < 0 || anchor.top > size.height) return []
      const position = challengeMarkerPosition(anchor, occupied, size, overlapsGathering)
      occupied.push(position)
      return [{ entry, anchor, position }]
    })
  }, [props.challengeEntries, bounds.minX, bounds.minZ, size, view, gatheringIndex])
  return <div className="sp-map-panel">
    <details className="sp-map-options" open={props.compactControls ? undefined : true}><summary>{props.challengeOnly ? '地図を座標で移動' : '地図の表示・座標移動'}</summary>
    {props.onRadiiChange && <label className="sp-map-range-switch"><input type="checkbox" checked={radii}
      onChange={event => props.onRadiiChange?.(event.target.checked)} />すべての出現範囲を表示</label>}
    {!props.challengeOnly && <div className="sp-coverage-controls" aria-label="出現範囲の重複と未カバー">
      <label><input type="checkbox" checked={showCoverage} onChange={event => setCoverageEnabled(event.target.checked)} />重複・未カバーを色で確認</label>
      {regionLabelsAvailable && <label><input type="checkbox" checked={showRegionLabels} onChange={event => setShowRegionLabels(event.target.checked)} />スポナーの地域名を表示</label>}
      {(!props.compactControls || showCoverage) && <>
      <strong>判定: {props.showProposals === false ? '表示中の有効な Dev スポナー' : '選択地域の AI 配置案のみ'}</strong>
      <div className="sp-coverage-key">{[coverageSources.unknown ? '既知範囲0件' : '未カバー（0件）', coverageSources.unknown ? '既知範囲1件' : '1件の範囲内', '重複（2件以上）'].map((label, index) => <span key={index}><i style={{ background: coverageColors[index] }} />{label}{coverage ? ` · ${coverageSummary.totals[index].toLocaleString('ja-JP')}区画` : ''}</span>)}</div>
      {showCoverage && !coverageReady && <p role="status">{props.showProposals === false ? 'Dev 配置とマスターの取得が完了していないため' : 'AI 配置案を取得できていないため'}、重複・未カバーの判定を表示していません。</p>}
      {showCoverage && coverageReady && coverageSources.unknown > 0 && <p className="sp-coverage-warning" role="status">半径・座標不明の有効な対象が{coverageSources.unknown}件あります。色は既知範囲の件数の下限です。0件の場所も未カバーとは断定できません。</p>}
      <p>{bounds.cellSize}m区画の中心点と水平円の概算です。橙は既知の円に含まれない地点、紫は重複の目安。区画全体や実際のスポーン可否は保証しません。地形画像が1m表示でも判定は{bounds.cellSize}mです。</p>
      <details><summary>判定の対象と除外条件</summary><p>安全な足場を一部含み、候補座標が測定済みの陸地区画だけを着色します。区画中心そのものの足場は保証しません。水域・溶岩・未解析・解析失敗・未保存・地表や生息環境が不明・安全な足場や候補座標が不明の区画は着色しません。保護範囲や将来地域も含む地形の確認であり、AI 計画の配置対象・カバー率とは判定条件が異なります。高度差・地形の接続・区画四隅・モブ条件は判定しません。</p><p>{props.showProposals === false ? '編集の表示フィルターと、条件外でも地図に残る選択中の配置が対象です。未保存の編集も反映します。無効な配置・NPC・道標は数えません。Dev の半径はマスター API の値を使います。' : '地域で絞り込んだ全 AI 案だけを数えます。併記される Dev 配置は数えません。配置状況は着色する区画を絞り込み、一覧の検索・件数制限は計数対象を減らしません。'} 円の表示スイッチとは独立しています。色をOFFにすると元の地形・レイヤーを確認できます。凡例の件数は地図の地域・配置状況に合う区画数です（画面外を含みます）。</p></details>
      {coverage && <SpawnerCoverageInspector cells={snapshot.cells} cellSize={bounds.cellSize} indices={coverageSummary.indices}
        sources={coverageSources.circles} unknown={coverageSources.unknown} selectedCell={selectedCell} disabled={!active || !!props.placing}
        onSource={id => props.showProposals === false ? props.onPlacement?.(id) : onProposal(id)}
        onFocus={index => {
          const cell = snapshot.cells[index], { width, height } = sizeRef.current
          discardPointerFrame()
          drag.current = null
          setPointer(null)
          const scale = Math.max(.7, viewRef.current.scale)
          updateView({ scale,
            x: width / 2 - (cell.x + bounds.cellSize / 2 - bounds.minX) * scale,
            z: height / 2 - (cell.z + bounds.cellSize / 2 - bounds.minZ) * scale })
          onCell(index)
        }} />}
      </>}
    </div>}
    {!props.challengeOnly && <div className="sp-marker-controls"><label>スポナーの色<select aria-label="スポナーの色分け" value={markerMode} onChange={event => setMarkerMode(event.target.value as 'masters' | 'levels')}><option value="masters">マスター別</option><option value="levels">出現する実レベル別</option></select></label><span>● Dev スポナー　◆ NPC　■ 道標{props.showProposals !== false && '　▲ AI 配置案'}　◉ 選択中　⊘ 無効</span></div>}
    <form className="sp-coordinate-navigation" aria-label="地図の座標移動" onSubmit={event => { event.preventDefault(); jumpToCoordinates() }}>
      <p id={coordinateHelpId}>地図の表示位置を移動します。Xは{bounds.minX}以上{bounds.minX + bounds.width}未満、Zは{bounds.minZ}以上{bounds.minZ + bounds.height}未満。</p>
      <div className="sp-coordinate-fields">
        <label>移動先X<input inputMode="decimal" value={coordinateInput.x} disabled={!active} aria-describedby={coordinateDescription} aria-invalid={Boolean(coordinateInput.error)} onChange={event => { const x = event.target.value; setCoordinateInput(current => ({ ...current, x, error: '' })) }} /></label>
        <label>移動先Z<input inputMode="decimal" value={coordinateInput.z} disabled={!active} aria-describedby={coordinateDescription} aria-invalid={Boolean(coordinateInput.error)} onChange={event => { const z = event.target.value; setCoordinateInput(current => ({ ...current, z, error: '' })) }} /></label>
        <button type="submit" className="button" disabled={!active}>座標へ移動</button>
        <button type="button" className="button" disabled={!active || !coordinateTarget} onClick={() => { setCoordinateTarget(null); canvas.current?.focus() }}>目印を消す</button>
      </div>
      {coordinateInput.error && <p id={`${coordinateHelpId}-error`} role="alert">{coordinateInput.error}</p>}
      {coordinateTarget && <p role="status">移動先 X {coordinateTarget.x} / Z {coordinateTarget.z}（十字の目印）</p>}
    </form>
    {props.compactControls && !props.challengeOnly && markerLegend}
    </details>
    <div className="sp-map-wrap">
    <canvas ref={canvas} aria-label={props.pickingChallenge ? 'チャレンジの受付地点を選ぶ地図。区画をクリックして座標を取得' : props.challengeOnly ? 'ボス・ダンジョン受付の地図。ドラッグで移動、ホイールで拡大' : props.showProposals === false ? '保存済み Dev 配置の地図。ドラッグで移動、ホイールで拡大、点をクリックして配置を選択' : `${props.planningWorldId ? snapshot.manifest.worldName : 'エリヴァ全大陸'}の地図。ドラッグで移動、ホイールで拡大、クリックで地域と未配置理由を確認`} tabIndex={0}
      onPointerDown={event => {
        if (!active || drag.current) return
        discardPointerFrame(); setPointer(null)
        drag.current = { pointerId: event.pointerId, x: event.clientX, y: event.clientY, moved: 0 }
        event.currentTarget.setPointerCapture(event.pointerId)
      }}
      onPointerMove={event => {
        const previous = drag.current
        if (!active || (previous && previous.pointerId !== event.pointerId)) return
        const rect = event.currentTarget.getBoundingClientRect()
        const point = { x: event.clientX - rect.left, z: event.clientY - rect.top,
          hover: !previous && event.pointerType !== 'touch' && event.buttons === 0 }
        const next = pending.current ?? { point, dx: 0, dz: 0 }
        next.point = point
        if (previous) {
          const dx = event.clientX - previous.x, dz = event.clientY - previous.y
          // Keep the whole path for click suppression, even when a frame's net pan is zero.
          drag.current = { pointerId: previous.pointerId, x: event.clientX, y: event.clientY, moved: previous.moved + Math.abs(dx) + Math.abs(dz) }
          next.dx += dx; next.dz += dz
        }
        pending.current = next
        if (frame.current === null) {
          const generation = frameGeneration.current
          frame.current = requestAnimationFrame(() => {
            if (generation === frameGeneration.current) flushPointerFrame()
          })
        }
      }}
      onPointerUp={event => {
        const previous = drag.current
        if (!active || !previous || previous.pointerId !== event.pointerId) return
        const rect = event.currentTarget.getBoundingClientRect(), px = event.clientX - rect.left, pz = event.clientY - rect.top
        const dx = event.clientX - previous.x, dz = event.clientY - previous.y
        const next = pending.current ?? { point: { x: px, z: pz, hover: false }, dx: 0, dz: 0 }
        next.point = { x: px, z: pz, hover: false }; next.dx += dx; next.dz += dz
        pending.current = next
        const current = flushPointerFrame()
        const moved = previous.moved + Math.abs(dx) + Math.abs(dz); drag.current = null
        if (moved > 5) return
        const x = (px - current.x) / current.scale + bounds.minX, z = (pz - current.z) / current.scale + bounds.minZ
        if (props.placing && props.onPlacePoint) {
          const index = cellAtWorld(bounds, grid, x, z)
          if (index !== undefined) {
            const cell = snapshot.cells[index]
            if (props.pickingChallenge && cell.status !== 'ok') props.onPlacePoint(Math.floor(x), null, Math.floor(z))
            else props.onPlacePoint(cell.candidateX ?? Math.floor(x), cell.candidateX == null || cell.candidateY == null || cell.candidateZ == null ? null : cell.candidateY, cell.candidateZ ?? Math.floor(z))
          }
          return
        }
        setGatheringSelection(gatheringAt(px, pz, current))
        const closest = placementAt(px, pz, current)
        if (closest && props.onPlacement) { props.onPlacement(closest.placementId); return }
        // At overview scale dots are dense; prioritize the terrain cell until zoomed in.
        let distance = 6, nearestOrder = Infinity
        let nearest: (typeof visibleProposals)[number] | undefined
        if (props.showProposals !== false && current.scale > .25) proposalIndex.forEachNear(x - .5, z - .5, 6 / current.scale, (value, order) => {
          const next = Math.hypot((value.x + .5 - x) * current.scale, (value.z + .5 - z) * current.scale)
          if (next < distance || (nearest && next === distance && order < nearestOrder)) { distance = next; nearest = value; nearestOrder = order }
        })
        if (nearest) onProposal(nearest.proposalId)
        else { const index = cellAtWorld(bounds, grid, x, z); if (index !== undefined) onCell(index) }
      }}
      onPointerCancel={event => { if (!drag.current || drag.current.pointerId === event.pointerId) endPointer() }}
      onLostPointerCapture={event => { if (!drag.current || drag.current.pointerId === event.pointerId) endPointer() }}
      onPointerLeave={() => { if (pending.current) pending.current.point.hover = false; if (!drag.current) discardPointerFrame(); setPointer(null) }}
      onBlur={endPointer}
      onKeyDown={event => {
        if (['+', '-', 'Home', 'ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(event.key)) {
          event.preventDefault()
          if (event.key === '+') zoom(1.4)
          else if (event.key === '-') zoom(1 / 1.4)
          else if (event.key === 'Home') fit()
          else {
            const current = flushPointerFrame()
            updateView({ ...current, x: current.x + (event.key === 'ArrowLeft' ? 60 : event.key === 'ArrowRight' ? -60 : 0), z: current.z + (event.key === 'ArrowUp' ? 60 : event.key === 'ArrowDown' ? -60 : 0) })
          }
        }
      }} />
    {coordinateTarget && <svg className="sp-coordinate-marker" viewBox="-12 -12 24 24" role="img" aria-label={`座標の移動先 X ${coordinateTarget.x} / Z ${coordinateTarget.z}`} style={{ left: `${((coordinateTarget.x - bounds.minX) * view.scale + view.x) / size.width * 100}%`, top: `${((coordinateTarget.z - bounds.minZ) * view.scale + view.z) / size.height * 100}%` }}><circle r="5" /><path d="M-12 0H-7 M7 0H12 M0-12V-7 M0 7V12" /></svg>}
    {!!challengeMarkers.length && <svg className="sp-challenge-leaders" aria-hidden="true">
      {challengeMarkers.map(({ entry, anchor, position }) => (anchor.left !== position.left || anchor.top !== position.top)
        && <line key={entry.path} x1={anchor.left} y1={anchor.top} x2={position.left} y2={position.top} />)}
    </svg>}
    {challengeMarkers.map(({ entry, position }) => {
      const label = `${entry.kind === 'boss' ? 'ボス' : 'ダンジョン'}受付 ${plainName(entry.name) || entry.path}`
      const selected = entry.path === props.selectedChallenge
      return <button key={entry.path} type="button" className={`sp-challenge-entry ${entry.kind}`}
        title={`${label} · X ${entry.x} / Y ${entry.y} / Z ${entry.z}`}
        aria-label={label} aria-pressed={selected}
        data-draft={selected && draftHeightChanged ? true : undefined}
        style={position} disabled={!active || props.placing || !props.onChallengeEntry}
        onPointerEnter={() => setPointer(null)} onClick={() => props.onChallengeEntry?.(entry)}>
        <span aria-hidden="true">{entry.kind === 'boss' ? '✦' : '▣'}</span>
      </button>
    })}
    {candidate && <svg className="sp-coordinate-marker sp-challenge-marker" viewBox="-12 -12 24 24" role="img"
      aria-label={`${props.challengeDirty ? '未保存の' : ''}チャレンジ受付地点 X ${candidate.x} / Y ${candidate.y ?? '未入力'} / Z ${candidate.z}`}
      style={markerPosition(candidate)}>
      <path d="M0-9 9 0 0 9-9 0Z" /><circle r="2" />
    </svg>}
    {(hovered || hoveredGathering) && hoverPoint && <div ref={tooltip} role="tooltip" className="sp-map-tooltip" style={{
      width: Math.min(360, size.width - 16),
      left: Math.max(8, Math.min(size.width - tooltipSize.width - 8, hoverPoint.x + 14 + tooltipSize.width <= size.width - 8 ? hoverPoint.x + 14 : hoverPoint.x - tooltipSize.width - 14)),
      top: Math.max(8, Math.min(size.height - tooltipSize.height - 8, hoverPoint.z + 14 + tooltipSize.height <= size.height - 8 ? hoverPoint.z + 14 : hoverPoint.z - tooltipSize.height - 14)),
    }}>
      <strong>{hovered?.title ?? '採集スポナー'}</strong>
      <div ref={tooltipContent} className="sp-map-tooltip-content">
        {hovered && <>
          {hovered.region && <div>地域: {hovered.region}</div>}
          {hovered.names.map((name, index) => <div key={index}>{name}</div>)}
          {hovered.levels && <small>出現する実レベル: {hovered.levels}</small>}
          <small>出現半径: {hovered.radiusMeters == null ? '不明' : `${hovered.radiusMeters} m`}</small>
          <small>{hovered.id}</small>
        </>}
        {hoveredGathering && <>
          {hovered && <small>採集スポナー</small>}
          {hoveredGathering.markers.map((marker, index) => <div key={index}>{gatheringDetails(marker)}</div>)}
        </>}
      </div>
      {tooltipClipped && <small className="sp-map-tooltip-more">{hoveredGathering ? 'クリックして採集スポナーの詳細を確認' : 'クリック・一覧の詳細で全文を確認'}</small>}
    </div>}
    <div className="sp-map-tools"><button className="button" onClick={() => zoom(1.5)} aria-label="地図を拡大">＋</button><button className="button" onClick={() => zoom(1 / 1.5)} aria-label="地図を縮小">−</button><button className="button" onClick={fit}>全大陸</button></div>
    <span className="sp-north">N ↑</span><output className="sp-coordinates">{coordinates} · {view.scale.toFixed(view.scale < 1 ? 2 : 1)} px/m · {layer === 'terrain' && detail && view.scale >= .4 ? '1m地形' : '16m区画'}</output>
    </div>
    {!!props.gatheringSpawners?.length && <p className="sp-map-caption" role="status">
      <span><b aria-hidden="true" style={{ color: gatheringMarkerColor }}>✚</b> 採集スポナー {props.gatheringSpawners.length.toLocaleString('ja-JP')} 件 · 保存済み</span>
    </p>}
    {selectedGathering && <div className="sp-map-selection" aria-live="polite">
      <strong>選択中の採集スポナー</strong>
      {selectedGathering.markers.map((marker, index) => <div key={index}>{gatheringDetails(marker)}</div>)}
    </div>}
    {(!!props.challengeEntries?.length || (candidate && props.challengeDirty)) && <p className="sp-challenge-legend">
      <span><b className="boss" aria-hidden="true">✦</b> ボス受付</span>
      <span><b className="dungeon" aria-hidden="true">▣</b> ダンジョン受付</span>
      {candidate && props.challengeDirty && <span>◇ 未保存の受付地点</span>}
      {draftHeightChanged && <span>破線の枠は高さが未保存</span>}
    </p>}
    {selected && <p className="sp-map-selection" aria-live="polite">選択中: {selected.kind === 'spawner' ? `#${masterNumbers.get(selected.templateId ?? '') ?? '?'} ${plainName(masters.get(selected.templateId ?? '')?.name ?? selected.templateId ?? 'マスター不明')} · ${spawnerLevels(masters.get(selected.templateId ?? '')?.levels ?? []).label}` : selected.kind === 'npc' ? plainName(props.placementCatalog?.npcs.find(item => item.id === selected.templateId)?.name ?? selected.templateId ?? 'NPC') : plainName(selected.waystone?.name ?? '道標')} · {selected.enabled ? '有効' : '無効'} · X {selected.x} / Z {selected.z}</p>}
    {!props.compactControls && !props.challengeOnly && markerLegend}
  </div>
}
