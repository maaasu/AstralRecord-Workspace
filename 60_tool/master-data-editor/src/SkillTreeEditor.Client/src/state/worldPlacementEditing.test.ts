import { describe, expect, it } from 'vitest'
import type { WorldPlacement } from '../api/worldPlacementApi'
import { placementChangeEntries, setPlacementsEnabled } from './worldPlacementEditing'

describe('ワールド配置の保存内容', () => {
  it('採集の一括操作で固定表示と記録看板の内容を保持し、テキストの変更だけを識別する', () => {
    const common = { worldId: 'map', worldName: 'map', x: 1, y: 2, z: 3, yaw: 0, pitch: 0, enabled: true, waystone: null }
    const rows: WorldPlacement[] = [
      { ...common, placementId: 'farm', kind: 'gathering_spawner', templateId: 'flora' },
      { ...common, placementId: 'text', kind: 'text_display', templateId: null, display: { id: 't', value: '入口' } },
      { ...common, placementId: 'record', kind: 'server_record', templateId: null, display: { id: 'r', value: 'level' } },
    ]
    const changed = setPlacementsEnabled(rows, new Set(['farm']), 'map', false)
    expect(changed.slice(1)).toEqual(rows.slice(1))
    expect(placementChangeEntries(rows, changed).map(row => row.id)).toEqual(['farm'])
    const copy = structuredClone(rows)
    copy[1].display!.value = '出口'
    expect(placementChangeEntries(rows, copy).map(row => row.id)).toEqual(['text'])
  })
})
