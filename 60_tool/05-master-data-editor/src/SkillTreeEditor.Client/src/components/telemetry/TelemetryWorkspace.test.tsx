import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { telemetryApi } from '../../api/telemetryApi'
import { TelemetryWorkspace } from './TelemetryWorkspace'
import { buildFlameTree } from './PerfFlameGraph'

afterEach(() => {
  vi.restoreAllMocks()
})

it('shows onboarding and auto-detected folder candidates when no sources are configured', async () => {
  vi.spyOn(telemetryApi, 'getConfig').mockResolvedValue({
    settingsFilePath: 'C:/ws/appsettings.local.json',
    cacheDatabasePath: 'C:/ws/.cache/telemetry/index.sqlite',
    cacheSizeBytes: 0,
    lastSyncedAtUtc: null,
    sources: [],
    detectedCandidates: [
      {
        suggestedId: 'dev2',
        suggestedLabel: '開発 (DEV-01 99_Dev)',
        path: 'C:\\server\\AstralRecord-Dev\\99_Dev\\telemetry',
        hasManifest: true,
        fileCount: 5,
        alreadyConfigured: false,
      },
    ],
  })
  vi.spyOn(telemetryApi, 'getOverview').mockResolvedValue({
    kpis: {
      activePlayers: 0,
      avgDailyActivePlayers: 0,
      totalEncounters: 0,
      totalChallenges: 0,
      challengeClearRatePct: 0,
      medianTtkSeconds: 0,
      totalChatMessages: 0,
      opSkillCount: 0,
      unusedSkillCount: 0,
      highFailureChallengeCount: 0,
    },
    dailyTrend: [],
    opSkillAlerts: [],
    unusedSkillAlerts: [],
    contentAlerts: [],
    revisions: [],
  })

  render(<TelemetryWorkspace active onOpenMaster={vi.fn()} />)
  expect(await screen.findByText('サーバーのテレメトリフォルダを設定してください')).toBeVisible()
  expect(screen.getByText('開発 (DEV-01 99_Dev)')).toBeVisible()
})

it('displays skill DPS rows, unused master skills, YAML jump, and Discord chat search with context', async () => {
  const onOpenMaster = vi.fn()
  vi.spyOn(telemetryApi, 'getConfig').mockResolvedValue({
    settingsFilePath: 'C:/ws/appsettings.local.json',
    cacheDatabasePath: 'C:/ws/.cache/telemetry/index.sqlite',
    cacheSizeBytes: 4096,
    lastSyncedAtUtc: '2026-12-14T10:00:00Z',
    sources: [
      {
        id: 'prod',
        label: '本番 (MC-01)',
        path: '\\\\MC-01\\mc-01\\10_Prod\\telemetry',
        resolvedPath: '\\\\MC-01\\mc-01\\10_Prod\\telemetry',
        enabled: true,
        reachable: true,
        error: null,
        serverId: 'Prod',
        channelName: 'Prod',
        fileCount: 12,
        earliestDate: '2026-12-01',
        latestDate: '2026-12-14',
        lastWriteAtUtc: '2026-12-14T10:00:00Z',
        cachedEncounters: 240,
        cachedChatMessages: 500,
        cachedChallenges: 30,
        cachedActivities: 120,
        cachedSnapshots: 40,
      },
    ],
    detectedCandidates: [],
  })
  vi.spyOn(telemetryApi, 'sync').mockResolvedValue({
    syncedAtUtc: '2026-12-14T10:00:00Z',
    rebuilt: false,
    results: [{ sourceId: 'prod', label: '本番 (MC-01)', reachable: true, error: null, filesScanned: 12, filesUpdated: 1, rowsInserted: 10, elapsedMs: 25 }],
  })
  vi.spyOn(telemetryApi, 'getOverview').mockResolvedValue({
    kpis: {
      activePlayers: 24,
      avgDailyActivePlayers: 14.2,
      totalEncounters: 240,
      totalChallenges: 30,
      challengeClearRatePct: 73.3,
      medianTtkSeconds: 7.4,
      totalChatMessages: 500,
      opSkillCount: 1,
      unusedSkillCount: 1,
      highFailureChallengeCount: 0,
    },
    dailyTrend: [
      { dateJst: '2026-12-13', activePlayers: 12, encounters: 110, challenges: 14, challengeClearRatePct: 71.4, chatMessages: 220, masterRev: 'rev-1' },
      { dateJst: '2026-12-14', activePlayers: 16, encounters: 130, challenges: 16, challengeClearRatePct: 75.0, chatMessages: 280, masterRev: 'rev-2' },
    ],
    opSkillAlerts: [],
    unusedSkillAlerts: [],
    contentAlerts: [],
    revisions: [{ masterRev: 'rev-2', firstSeenDate: '2026-12-14', lastSeenDate: '2026-12-14', encounters: 130 }],
  })
  vi.spyOn(telemetryApi, 'getSkillBalance').mockResolvedValue({
    rows: [
      {
        classId: 'swordsman',
        className: '剣士',
        skillId: 'flame_slash',
        skillName: 'フレイムスラッシュ',
        skillPath: '30.features.skill/v1.flame_slash.yml',
        sourceType: 'SKILL',
        skillKind: 'ACTIVE',
        statusFlag: 'OP',
        statusReason: '設計基準 DPS の 155%',
        activeClassPlayers: 10,
        learnRatePct: 90,
        equipRatePct: 80,
        castCount: 120,
        castDeniedCount: 2,
        uniqueUsers: 9,
        encounterCount: 40,
        medianDps: 1320,
        p90Dps: 1850,
        meanDps: 1350,
        targetDpsBaseline: 850,
        targetDpsRatioPct: 155.3,
        peerMedianRatioPct: 165,
        damageSharePct: 52,
        dpc: 4800,
        dpct: 9600,
        dpr: 160,
        hitRatePct: 96,
        critRatePct: 28,
        superCritRatePct: 5,
        diffMedianDpsPct: null,
        diffCastCountPct: null,
      },
      {
        classId: 'swordsman',
        className: '剣士',
        skillId: 'guard_counter',
        skillName: 'ガードカウンター',
        skillPath: '30.features.skill/v1.guard_counter.yml',
        sourceType: 'SKILL',
        skillKind: 'ACTIVE',
        statusFlag: 'UNUSED',
        statusReason: '誰も習得していない',
        activeClassPlayers: 10,
        learnRatePct: 0,
        equipRatePct: 0,
        castCount: 0,
        castDeniedCount: 0,
        uniqueUsers: 0,
        encounterCount: 0,
        medianDps: 0,
        p90Dps: 0,
        meanDps: 0,
        targetDpsBaseline: 850,
        targetDpsRatioPct: null,
        peerMedianRatioPct: null,
        damageSharePct: 0,
        dpc: 0,
        dpct: 0,
        dpr: 0,
        hitRatePct: 0,
        critRatePct: 0,
        superCritRatePct: 0,
        diffMedianDpsPct: null,
        diffCastCountPct: null,
      },
    ],
    funnel: [],
    matrix: [],
    mobs: [{ mobId: 'morgras_lord', mobName: 'モーグラス', masterPath: '40.features.mob/boss/v1.morgras.yml', mobLevel: 50, isBoss: true, encounters: 40 }],
    classes: [{ classId: 'swordsman', className: '剣士', masterPath: '20.features.class/v1.swordsman.yml', role: 'DEALER', activePlayers: 10 }],
    revisions: [],
    peerMedianDps: 800,
    targetDpsAtSelectedLevel: 850,
  })
  vi.spyOn(telemetryApi, 'searchChat').mockResolvedValue({
    totalCount: 1,
    page: 1,
    pageSize: 60,
    highlightTerms: ['氷耐性'],
    messages: [
      {
        rowId: 42,
        msgId: 'm42',
        sourceId: 'prod',
        timestampUtc: '2026-12-14T11:30:00Z',
        dateJst: '2026-12-14',
        channel: 'PARTY',
        roomId: 'party:p1',
        worldId: 'eriva',
        senderUuid: 'u1',
        senderAccountId: 'a1',
        senderMcid: 'Alice',
        senderAccountName: 'アリス',
        senderClassId: 'swordsman',
        senderClassName: '剣士',
        senderLevel: 50,
        senderIsAdmin: false,
        recipients: [],
        text: 'モーグラスには氷耐性アクセが効く',
        metaJson: null,
      },
    ],
    channels: [{ channel: 'PARTY', count: 1 }],
    rooms: [{ roomId: 'party:p1', channel: 'PARTY', label: 'PT: アリス', messageCount: 1, lastTimestampUtc: '2026-12-14T11:30:00Z' }],
  })
  vi.spyOn(telemetryApi, 'getChatContext').mockResolvedValue({
    anchorRowId: 42,
    channel: 'PARTY',
    roomId: 'party:p1',
    messages: [
      {
        rowId: 41,
        msgId: 'm41',
        sourceId: 'prod',
        timestampUtc: '2026-12-14T11:29:00Z',
        dateJst: '2026-12-14',
        channel: 'PARTY',
        roomId: 'party:p1',
        worldId: 'eriva',
        senderUuid: 'u2',
        senderAccountId: 'a2',
        senderMcid: 'Bob',
        senderAccountName: 'ボブ',
        senderClassId: 'swordsman',
        senderClassName: '剣士',
        senderLevel: 49,
        senderIsAdmin: false,
        recipients: [],
        text: '次モーグラス行こう',
        metaJson: null,
      },
    ],
  })

  render(<TelemetryWorkspace active onOpenMaster={onOpenMaster} />)
  expect(await screen.findByText('アクティブプレイヤー')).toBeVisible()

  // Switch to Balance tab
  fireEvent.click(screen.getByRole('tab', { name: 'バランス・スキルDPS' }))
  expect(await screen.findByText('フレイムスラッシュ')).toBeVisible()
  expect(screen.getByText('ガードカウンター')).toBeVisible()
  expect(screen.getByText('🔴 強すぎ候補')).toBeVisible()
  expect(screen.getByText('⚪ 未使用')).toBeVisible()

  // Jump directly to YAML editor
  fireEvent.click(screen.getAllByRole('button', { name: 'YAML ↗' })[0])
  expect(onOpenMaster).toHaveBeenCalledWith('30.features.skill/v1.flame_slash.yml')

  // Switch to Discord-style Chat tab and test Jump to Context
  fireEvent.click(screen.getByRole('tab', { name: 'チャット検索' }))
  expect(await screen.findByText(/アクセが効く/)).toBeVisible()
  fireEvent.click(screen.getByRole('button', { name: '前後へ移動' }))
  await waitFor(() => expect(screen.getByText('次モーグラス行こう')).toBeVisible())
})

it('renders the performance tab with MSPT chart, section ranking, spike breakdown, flame graph and AI copy', async () => {
  vi.spyOn(telemetryApi, 'getConfig').mockResolvedValue({
    settingsFilePath: 'C:/ws/appsettings.local.json',
    cacheDatabasePath: 'C:/ws/.cache/telemetry/index.sqlite',
    cacheSizeBytes: 4096,
    lastSyncedAtUtc: '2026-12-14T15:00:00Z',
    sources: [
      {
        id: 'prod',
        label: '本番 (MC-01)',
        path: '\\\\MC-01\\mc-01\\10_Prod\\telemetry',
        resolvedPath: '\\\\MC-01\\mc-01\\10_Prod\\telemetry',
        enabled: true,
        reachable: true,
        error: null,
        serverId: 'prod',
        channelName: 'prod',
        fileCount: 3,
        earliestDate: '2026-12-14',
        latestDate: '2026-12-14',
        lastWriteAtUtc: '2026-12-14T15:00:00Z',
        cachedEncounters: 0,
        cachedChatMessages: 0,
        cachedChallenges: 0,
        cachedActivities: 0,
        cachedSnapshots: 0,
      },
    ],
    detectedCandidates: [],
  })
  vi.spyOn(telemetryApi, 'sync').mockResolvedValue({ syncedAtUtc: '2026-12-14T15:00:00Z', rebuilt: false, results: [] })
  vi.spyOn(telemetryApi, 'getOverview').mockResolvedValue({
    kpis: {
      activePlayers: 0, avgDailyActivePlayers: 0, totalEncounters: 0, totalChallenges: 0, challengeClearRatePct: 0,
      medianTtkSeconds: 0, totalChatMessages: 0, opSkillCount: 0, unusedSkillCount: 0, highFailureChallengeCount: 0,
    },
    dailyTrend: [], opSkillAlerts: [], unusedSkillAlerts: [], contentAlerts: [], revisions: [],
  })
  const point = (ts: string, avg: number, p95: number, max: number) => ({
    timestampUtc: ts, minutes: 1, msptAvg: avg, msptP95: p95, msptMax: max, tps: 20, players: 24, entities: 930, chunks: 1840,
    heapUsedMb: 2310, heapMaxMb: 6144, gcCount: 3, gcMs: 41, processCpuPct: 38, ticksOver50Ms: 7, ticksOver100Ms: 1,
  })
  const timelineSpy = vi.spyOn(telemetryApi, 'getPerfTimeline').mockResolvedValue({
    sourceId: 'prod',
    bucketMinutes: 1,
    summary: {
      minutes: 2, firstTimestampUtc: '2026-12-14T14:50:00Z', lastTimestampUtc: '2026-12-14T14:51:00Z',
      msptAvg: 11.2, msptP95Max: 28.3, msptMax: 183.4, tpsAvg: 20, tpsMin: 20, ticksOver50Ms: 8, ticksOver100Ms: 1,
      peakPlayers: 24, peakEntities: 930, peakHeapUsedMb: 2310.5, heapMaxMb: 6144, gcCount: 5, gcMs: 61, spikeCount: 1, profileCount: 1,
    },
    points: [point('2026-12-14T14:50:00Z', 10, 20, 45), point('2026-12-14T14:51:00Z', 12.4, 28.3, 183.4)],
  })
  vi.spyOn(telemetryApi, 'getPerfSections').mockResolvedValue({
    sourceId: 'prod',
    tickTotalMs: 29760,
    totalSections: 2,
    rows: [
      { name: 'mob.ai', kind: 'tick', calls: 48000, totalMs: 6241, avgMs: 0.13, p95Ms: 0.41, maxMs: 9.8, sharePct: 20.97, peakMinuteMs: 3120.5, minutes: 2 },
      { name: 'api.save_character', kind: 'async', calls: 12, totalMs: 980, avgMs: 81.7, p95Ms: 140, maxMs: 160.2, sharePct: null, peakMinuteMs: 980, minutes: 1 },
    ],
  })
  vi.spyOn(telemetryApi, 'getPerfSpikes').mockResolvedValue({
    sourceId: 'prod',
    totalCount: 1,
    spikes: [{
      id: 7, sourceId: 'prod', timestampUtc: '2026-12-14T14:50:12.345Z', tickMs: 183.4, thresholdMs: 100, players: 24, entities: 930,
      gcMs: 41, unattributedMs: 63.8, profileId: '20261214-235012-prod', topSectionName: 'mob.ai', topSectionMs: 88.1,
    }],
  })
  vi.spyOn(telemetryApi, 'getPerfSpikeDetail').mockResolvedValue({
    spike: {
      id: 7, sourceId: 'prod', timestampUtc: '2026-12-14T14:50:12.345Z', tickMs: 183.4, thresholdMs: 100, players: 24, entities: 930,
      gcMs: 41, unattributedMs: 63.8, profileId: '20261214-235012-prod', topSectionName: 'mob.ai', topSectionMs: 88.1,
    },
    sections: [
      { name: 'mob.ai', kind: 'tick', ms: 88.1, calls: 400 },
      { name: 'script.skill.archmage_phoenix', kind: 'tick', ms: 31.5, calls: 12 },
    ],
    nearestProfileId: '20261214-235012-prod',
    nearestProfileRelation: 'スパイク記録時に紐付け',
  })
  vi.spyOn(telemetryApi, 'getPerfProfiles').mockResolvedValue({
    sourceId: 'prod',
    profiles: [{
      sourceId: 'prod', profileId: '20261214-235012-prod', serverId: 'prod', trigger: 'auto', reason: 'msptAvg10s>40ms', requestedBy: null,
      startedAt: '2026-12-14T14:50:12Z', endedAt: '2026-12-14T14:51:12Z', durationSec: 60, samples: 5800,
      file: 'profiles/2026/12/20261214-235012-prod.json', jfrFile: null,
      topAppHotspots: [{ frame: 'dev.astralrecord.server.feature.mob.MobAi.tick', selfPct: 18.2 }],
    }],
  })
  const profileSpy = vi.spyOn(telemetryApi, 'getPerfProfile').mockResolvedValue({
    sourceId: 'prod', profileId: '20261214-235012-prod', serverId: 'prod', trigger: 'auto', reason: 'msptAvg10s>40ms', requestedBy: null,
    startedAt: '2026-12-14T14:50:12Z', endedAt: '2026-12-14T14:51:12Z', durationSec: 60, samplePeriodMs: 20, samples: 5800,
    mspt: { avg: 42.1, max: 183.4 }, gc: { count: 4, totalMs: 66, maxPauseMs: 41 },
    threads: [{ name: 'Ms-Tick-0', group: 'tick', samples: 2900 }],
    hotspots: { self: [{ frame: 'java.util.HashMap.getNode', samples: 300, pct: 5.17 }], total: [] },
    appHotspots: { self: [{ frame: 'dev.astralrecord.server.feature.mob.MobAi.tick', samples: 1056, pct: 18.2 }], total: [] },
    folded: [
      'tick;net.minestom.server.thread.TickThread.run;dev.astralrecord.server.feature.mob.MobAi.tick;java.util.HashMap.getNode 300',
      'tick;net.minestom.server.thread.TickThread.run;dev.astralrecord.server.feature.hud.Hud.render 100',
    ],
    foldedTruncated: false,
    file: 'profiles/2026/12/20261214-235012-prod.json',
    jfrFile: null,
  })
  vi.spyOn(telemetryApi, 'getPerfAiSummary').mockResolvedValue({ markdown: '# AstralRecord サーバーパフォーマンス要約', bytes: 2048 })
  const writeText = vi.fn().mockResolvedValue(undefined)
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })

  render(<TelemetryWorkspace active onOpenMaster={vi.fn()} />)
  fireEvent.click(await screen.findByRole('tab', { name: 'パフォーマンス' }))

  expect(await screen.findByRole('img', { name: 'MSPT推移グラフ' })).toBeVisible()
  expect(timelineSpy).toHaveBeenCalledWith(expect.objectContaining({ sourceId: 'prod' }))
  expect(screen.getByText('平均 MSPT')).toBeVisible()
  expect(screen.getByText('api.save_character')).toBeVisible()

  // tick/async フィルタ
  fireEvent.click(screen.getByRole('button', { name: 'async' }))
  expect(screen.queryByRole('cell', { name: 'mob.ai' })).toBeNull()
  fireEvent.click(screen.getByRole('button', { name: 'すべて' }))

  // スパイク → 内訳 → 近いプロファイル → フレームグラフ
  fireEvent.click(await screen.findByText('183.4'))
  expect(await screen.findByText('script.skill.archmage_phoenix')).toBeVisible()
  fireEvent.click(screen.getByRole('button', { name: /近いプロファイルを開く/ }))
  await waitFor(() => expect(profileSpy).toHaveBeenCalledWith('prod', '20261214-235012-prod'))
  expect(await screen.findByRole('tree', { name: 'フレームグラフ' })).toBeVisible()
  expect(screen.getByRole('treeitem', { name: 'dev.astralrecord.server.feature.hud.Hud.render' })).toBeInTheDocument()

  // アプリフレームのみ: net.minestom / java フレームが消える
  fireEvent.click(screen.getByLabelText('アプリのフレームのみ（dev.astralrecord.*）'))
  expect(screen.queryByRole('treeitem', { name: 'net.minestom.server.thread.TickThread.run' })).toBeNull()
  expect(screen.getByRole('treeitem', { name: 'dev.astralrecord.server.feature.mob.MobAi.tick' })).toBeInTheDocument()

  // クリックでズーム
  fireEvent.click(screen.getByRole('treeitem', { name: 'dev.astralrecord.server.feature.mob.MobAi.tick' }))
  expect(screen.getByRole('button', { name: 'ズーム解除' })).toBeEnabled()

  // AI 用コピー
  fireEvent.click(screen.getByRole('button', { name: 'AI用にコピー' }))
  await waitFor(() => expect(writeText).toHaveBeenCalledWith('# AstralRecord サーバーパフォーマンス要約'))
  expect(await screen.findByText(/AI用の要約をコピーしました/)).toBeVisible()
})

it('builds an icicle tree from folded stacks and supports app-only filtering', () => {
  const tree = buildFlameTree([
    'tick;a.b.Root.run;dev.astralrecord.X.tick;java.util.HashMap.get 30',
    'tick;a.b.Root.run;dev.astralrecord.Y.tick 10',
    'async;c.d.Worker.run 5',
    'broken-line',
  ])
  expect(tree.value).toBe(45)
  expect(tree.children.map((c) => c.name)).toEqual(['tick', 'async'])
  const root = tree.children[0].children[0]
  expect(root.name).toBe('a.b.Root.run')
  expect(root.children.map((c) => [c.name, c.value])).toEqual([['dev.astralrecord.X.tick', 30], ['dev.astralrecord.Y.tick', 10]])

  const appOnly = buildFlameTree(['tick;a.b.Root.run;dev.astralrecord.X.tick;java.util.HashMap.get 30', 'async;c.d.Worker.run 5'], true)
  expect(appOnly.children[0].children.map((c) => c.name)).toEqual(['dev.astralrecord.X.tick'])
  expect(appOnly.children[1].self).toBe(5)
})
