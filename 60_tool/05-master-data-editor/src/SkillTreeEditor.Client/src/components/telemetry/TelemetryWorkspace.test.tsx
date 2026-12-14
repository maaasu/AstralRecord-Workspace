import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, expect, it, vi } from 'vitest'
import { telemetryApi } from '../../api/telemetryApi'
import { TelemetryWorkspace } from './TelemetryWorkspace'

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
