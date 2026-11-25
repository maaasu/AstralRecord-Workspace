import { expect, it } from 'vitest'
import { buildGitGraph } from './gitGraph'

it('draws both merge parents and joins their shared ancestor', () => {
  const graph = buildGitGraph([
    { hash: 'merge', parents: ['main', 'feature'] },
    { hash: 'feature', parents: ['root'] },
    { hash: 'main', parents: ['root'] },
    { hash: 'root', parents: [] },
  ])

  expect(graph.laneCount).toBe(2)
  expect(graph.rows.map(row => row.lane)).toEqual([0, 1, 0, 1])
  expect(graph.rows[0].strokes).toEqual([
    expect.objectContaining({ from: 0, to: 0, start: 'center', end: 'bottom' }),
    expect.objectContaining({ from: 0, to: 1, start: 'center', end: 'bottom' }),
  ])
  expect(graph.rows[2].strokes).toContainEqual(expect.objectContaining({ from: 0, to: 1, start: 'center', end: 'bottom' }))
  expect(graph.hasBoundary).toBe(false)
})

it('marks parent lanes that continue beyond the last visible row', () => {
  const graph = buildGitGraph([
    { hash: 'merge', parents: ['main', 'outside'] },
    { hash: 'main', parents: [] },
  ])

  expect(graph.hasBoundary).toBe(true)
  expect(graph.rows[1].strokes).toContainEqual(expect.objectContaining({
    from: 1, to: 1, start: 'top', end: 'bottom', continues: true,
  }))
  expect(graph.rows[1].strokes).toContainEqual(expect.objectContaining({
    from: 0, to: 0, start: 'top', end: 'center', continues: false,
  }))
})
