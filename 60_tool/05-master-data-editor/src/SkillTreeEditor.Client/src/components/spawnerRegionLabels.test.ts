import { expect, it } from 'vitest'
import { clusterSpawnerRegions, regionLabelAnchors } from './spawnerRegionLabels'

it('同じ地域の点を既定の96m以内で連結し、重心と座標範囲を求める', () => {
  expect(clusterSpawnerRegions([
    { x: 0, z: 0, region: ' アルネリア草原 ' },
    { x: 96, z: 0, region: 'アルネリア草原' },
    { x: 96, z: 60, region: 'アルネリア草原' },
  ])).toEqual([
    {
      region: 'アルネリア草原', x: 64, z: 20, count: 3, minX: 0, maxX: 96, minZ: 0, maxZ: 60,
      points: [{ x: 0, z: 0 }, { x: 96, z: 0 }, { x: 96, z: 60 }],
    },
  ])
})

it('80m間隔の点列を既定の距離で1つにつなぎ、構成点を保持する', () => {
  const region = 'エリヴァ南西街道'
  const points = Array.from({ length: 5 }, (_, index) => ({ x: index * 80, z: 12 }))
  const clusters = clusterSpawnerRegions(points.map(point => ({ ...point, region })))
  expect(clusters).toHaveLength(1)
  expect(clusters[0].points).toEqual(points)
})

it('同じ地域でも離れた2群を別のクラスタにする', () => {
  const region = 'アルネリア草原'
  expect(clusterSpawnerRegions([
    { x: 200, z: 10, region },
    { x: 0, z: 10, region },
    { x: 210, z: 10, region },
    { x: 10, z: 10, region },
  ])).toEqual([
    { region, x: 5, z: 10, count: 2, minX: 0, maxX: 10, minZ: 10, maxZ: 10, points: [{ x: 0, z: 10 }, { x: 10, z: 10 }] },
    { region, x: 205, z: 10, count: 2, minX: 200, maxX: 210, minZ: 10, maxZ: 10, points: [{ x: 200, z: 10 }, { x: 210, z: 10 }] },
  ])
})

it('近くにあっても地域名が異なる点は別のクラスタにする', () => {
  const clusters = clusterSpawnerRegions([
    { x: 0, z: 0, region: 'アルネリア草原' },
    { x: 1, z: 0, region: 'アルネリア森林' },
  ])
  expect(clusters).toHaveLength(2)
  expect(clusters.map(cluster => cluster.region)).toEqual(expect.arrayContaining(['アルネリア草原', 'アルネリア森林']))
})

it('空文字と空白だけの地域名を無視する', () => {
  expect(clusterSpawnerRegions([
    { x: 0, z: 0, region: '' },
    { x: 1, z: 0, region: ' \t　' },
  ])).toEqual([])
})

it('件数の降順に並べ、同数では地域名、X、Zの順に比較する', () => {
  const points = [
    { x: 0, z: 0, region: 'イ' },
    { x: 200, z: 0, region: 'ア' },
    { x: 0, z: 200, region: 'ア' },
    { x: 0, z: 0, region: 'ア' },
    { x: 0, z: 0, region: 'ウ' },
    { x: 1, z: 0, region: 'ウ' },
  ]
  const clusters = clusterSpawnerRegions(points)
  expect(clusters.map(({ count, region, x, z }) => [count, region, x, z])).toEqual([
    [2, 'ウ', .5, 0],
    [1, 'ア', 0, 0],
    [1, 'ア', 0, 200],
    [1, 'ア', 200, 0],
    [1, 'イ', 0, 0],
  ])
  expect(clusterSpawnerRegions([...points].reverse()).map(({ count, region, x, z }) => [count, region, x, z]))
    .toEqual(clusters.map(({ count, region, x, z }) => [count, region, x, z]))
})

it('指定した距離で斜め方向の連結を判定する', () => {
  const region = 'アルネリア草原'
  const clusters = clusterSpawnerRegions([
    { x: 0, z: 0, region },
    { x: 6, z: 8, region },
    { x: 14, z: 16, region },
  ], 10)
  expect(clusters.map(cluster => cluster.count)).toEqual([2, 1])
})

it('画面上で1マス以下のクラスタは重心に1つ表示位置を置く', () => {
  const region = 'アルネリア草原'
  const clusters = clusterSpawnerRegions([
    { x: -40, z: -40, region },
    { x: 40, z: 0, region },
  ])
  expect(regionLabelAnchors(clusters, 4)).toEqual([{ region, x: 0, z: -20, count: 2 }])
})

it('2000mの街道は拡大に応じて直線上に表示位置を増やす', () => {
  const region = 'エリヴァ南西街道'
  const clusters = clusterSpawnerRegions(Array.from({ length: 26 }, (_, index) => ({ x: index * 80, z: -40, region })))
  expect(regionLabelAnchors(clusters, .13)).toEqual([{ region, x: 1000, z: -40, count: 26 }])

  const anchors = regionLabelAnchors(clusters, 1)
  expect(anchors.length).toBeGreaterThanOrEqual(6)
  expect(anchors.every(anchor => anchor.z === -40 && anchor.x >= 0 && anchor.x <= 2000)).toBe(true)
  expect(anchors.reduce((count, anchor) => count + anchor.count, 0)).toBe(26)
})

it('ワールド原点を基準に負の座標を切り下げてマスごとの重心を求める', () => {
  const region = 'エリヴァ南西街道'
  const clusters = clusterSpawnerRegions([-40, -10, 10, 40, 80].map(x => ({ x, z: x, region })))
  expect(regionLabelAnchors(clusters, 1, 100)).toEqual([
    { region, x: 130 / 3, z: 130 / 3, count: 3 },
    { region, x: -25, z: -25, count: 2 },
  ])
})

it('表示位置を件数の降順で並べ、同数なら地域名、X、Zの順に比較する', () => {
  const clusters = clusterSpawnerRegions([
    { x: 0, z: 0, region: 'イ' },
    { x: 200, z: 0, region: 'ア' },
    { x: 0, z: 200, region: 'ア' },
    { x: 0, z: 0, region: 'ア' },
    { x: 0, z: 0, region: 'ウ' },
    { x: 1, z: 0, region: 'ウ' },
  ])
  const expected = [
    { region: 'ウ', x: .5, z: 0, count: 2 },
    { region: 'ア', x: 0, z: 0, count: 1 },
    { region: 'ア', x: 0, z: 200, count: 1 },
    { region: 'ア', x: 200, z: 0, count: 1 },
    { region: 'イ', x: 0, z: 0, count: 1 },
  ]
  expect(regionLabelAnchors(clusters, 1)).toEqual(expected)
  expect(regionLabelAnchors([...clusters].reverse(), 1)).toEqual(expected)
})
