export interface TelemetrySourceConfigItem {
  id: string
  label: string
  path: string
  enabled: boolean
}

export interface TelemetrySourceStatusDto {
  id: string
  label: string
  path: string
  resolvedPath: string
  enabled: boolean
  reachable: boolean
  error: string | null
  serverId: string | null
  channelName: string | null
  fileCount: number
  earliestDate: string | null
  latestDate: string | null
  lastWriteAtUtc: string | null
  cachedEncounters: number
  cachedChatMessages: number
  cachedChallenges: number
  cachedActivities: number
  cachedSnapshots: number
}

export interface TelemetryDetectedCandidateDto {
  suggestedId: string
  suggestedLabel: string
  path: string
  hasManifest: boolean
  fileCount: number
  alreadyConfigured: boolean
}

export interface TelemetryConfigResponse {
  settingsFilePath: string
  cacheDatabasePath: string
  cacheSizeBytes: number
  lastSyncedAtUtc: string | null
  sources: TelemetrySourceStatusDto[]
  detectedCandidates: TelemetryDetectedCandidateDto[]
}

export interface TelemetrySourceSyncResultDto {
  sourceId: string
  label: string
  reachable: boolean
  error: string | null
  filesScanned: number
  filesUpdated: number
  rowsInserted: number
  elapsedMs: number
}

export interface TelemetrySyncResponse {
  syncedAtUtc: string
  rebuilt: boolean
  results: TelemetrySourceSyncResultDto[]
}

export interface TelemetryGlobalFilter {
  sourceId: string
  from: string
  to: string
  masterRev: string
  excludeAdmin: boolean
  excludeDummy: boolean
}

export interface TelemetryOverviewKpis {
  activePlayers: number
  avgDailyActivePlayers: number
  totalEncounters: number
  totalChallenges: number
  challengeClearRatePct: number
  medianTtkSeconds: number
  totalChatMessages: number
  opSkillCount: number
  unusedSkillCount: number
  highFailureChallengeCount: number
}

export interface TelemetryDailyTrendPoint {
  dateJst: string
  activePlayers: number
  encounters: number
  challenges: number
  challengeClearRatePct: number
  chatMessages: number
  masterRev: string | null
}

export interface TelemetryAlertItem {
  kind: string
  severity: string
  title: string
  subtitle: string
  metricText: string
  classId: string | null
  skillId: string | null
  mobId: string | null
  challengeId: string | null
  masterPath: string | null
}

export interface TelemetryRevisionInfo {
  masterRev: string
  firstSeenDate: string
  lastSeenDate: string
  encounters: number
}

export interface TelemetryOverviewResponse {
  kpis: TelemetryOverviewKpis
  dailyTrend: TelemetryDailyTrendPoint[]
  opSkillAlerts: TelemetryAlertItem[]
  unusedSkillAlerts: TelemetryAlertItem[]
  contentAlerts: TelemetryAlertItem[]
  revisions: TelemetryRevisionInfo[]
}

export interface TelemetryMobOption {
  mobId: string
  mobName: string
  masterPath: string | null
  mobLevel: number
  isBoss: boolean
  encounters: number
}

export interface TelemetryClassOption {
  classId: string
  className: string
  masterPath: string | null
  role: string | null
  activePlayers: number
}

export interface SkillDpsRowDto {
  classId: string
  className: string
  skillId: string
  skillName: string
  skillPath: string | null
  sourceType: string
  skillKind: string
  statusFlag: 'OP' | 'UNDERPERFORMING' | 'UNUSED' | 'NORMAL' | 'LOW_SAMPLE' | string
  statusReason: string
  activeClassPlayers: number
  learnRatePct: number
  equipRatePct: number
  castCount: number
  castDeniedCount: number
  uniqueUsers: number
  encounterCount: number
  medianDps: number
  p90Dps: number
  meanDps: number
  targetDpsBaseline: number | null
  targetDpsRatioPct: number | null
  peerMedianRatioPct: number | null
  damageSharePct: number
  dpc: number
  dpct: number
  dpr: number
  hitRatePct: number
  critRatePct: number
  superCritRatePct: number
  diffMedianDpsPct: number | null
  diffCastCountPct: number | null
}

export interface SkillFunnelRowDto {
  classId: string
  className: string
  skillId: string
  skillName: string
  skillPath: string | null
  skillKind: string
  activeClassPlayers: number
  learnedCount: number
  learnRatePct: number
  equippedCount: number
  equipRatePct: number
  usedCount: number
  useRatePct: number
  totalCasts: number
  castDeniedCount: number
  category: 'UNUSED_ZERO' | 'UNLEARNED' | 'LEARNED_NOT_EQUIPPED' | 'EQUIPPED_NOT_USED' | 'ACTIVE' | string
}

export interface ClassMobMatrixCellDto {
  classId: string
  className: string
  mobId: string
  mobName: string
  mobPath: string | null
  mobLevel: number
  isBoss: boolean
  encounters: number
  medianTotalDps: number
  medianTtkSeconds: number
  winRatePct: number
  avgDeaths: number
  targetDpsRatioPct: number | null
}

export interface TelemetrySkillBalanceResponse {
  rows: SkillDpsRowDto[]
  funnel: SkillFunnelRowDto[]
  matrix: ClassMobMatrixCellDto[]
  mobs: TelemetryMobOption[]
  classes: TelemetryClassOption[]
  revisions: TelemetryRevisionInfo[]
  peerMedianDps: number | null
  targetDpsAtSelectedLevel: number | null
}

export interface HistogramBucketDto {
  from: number
  to: number
  count: number
}

export interface BreakdownMetricDto {
  key: string
  label: string
  masterPath: string | null
  encounters: number
  casts: number
  medianDps: number
  p90Dps: number
  meanDps: number
  dpc: number
}

export interface TelemetrySkillDetailResponse {
  skillId: string
  skillName: string
  skillPath: string | null
  classId: string | null
  totalEncounters: number
  medianDps: number
  p90Dps: number
  dpsHistogram: HistogramBucketDto[]
  bySigil: BreakdownMetricDto[]
  byWeapon: BreakdownMetricDto[]
  byRevision: BreakdownMetricDto[]
  byMob: BreakdownMetricDto[]
}

export interface BuildMetaAdoptionRowDto {
  key: string
  label: string
  masterPath: string | null
  classId: string | null
  adoptedRuns: number
  adoptRatePct: number
  adoptedWinRatePct: number
  winRateLiftPct: number
  medianDps: number
}

export interface TelemetryBuildMetaResponse {
  challengeId: string | null
  challengeName: string | null
  totalRuns: number
  victories: number
  winRatePct: number
  skills: BuildMetaAdoptionRowDto[]
  weapons: BuildMetaAdoptionRowDto[]
  sigils: BuildMetaAdoptionRowDto[]
}

export interface ChatRecipientDto {
  userUuid: string | null
  accountId: string | null
  mcid: string
  accountName: string | null
}

export interface ChatMessageDto {
  rowId: number
  msgId: string | null
  sourceId: string
  timestampUtc: string
  dateJst: string
  channel: string
  roomId: string
  worldId: string | null
  senderUuid: string | null
  senderAccountId: string | null
  senderMcid: string | null
  senderAccountName: string | null
  senderClassId: string | null
  senderClassName: string | null
  senderLevel: number | null
  senderIsAdmin: boolean
  recipients: ChatRecipientDto[]
  text: string
  metaJson: string | null
}

export interface ChatChannelCountDto {
  channel: string
  count: number
}

export interface ChatRoomShortcutDto {
  roomId: string
  channel: string
  label: string
  messageCount: number
  lastTimestampUtc: string
}

export interface TelemetryChatSearchResponse {
  totalCount: number
  page: number
  pageSize: number
  highlightTerms: string[]
  messages: ChatMessageDto[]
  channels: ChatChannelCountDto[]
  rooms: ChatRoomShortcutDto[]
}

export interface TelemetryChatContextResponse {
  anchorRowId: number
  channel: string
  roomId: string
  messages: ChatMessageDto[]
}

export interface ChallengeSummaryDto {
  challengeId: string
  challengeName: string
  challengeType: string
  masterPath: string | null
  attempts: number
  victories: number
  defeats: number
  timeouts: number
  abandons: number
  clearRatePct: number
  minDurationSec: number
  medianDurationSec: number
  p90DurationSec: number
  avgDeaths: number
  avgPartyDps: number
}

export interface ChallengeParticipantDto {
  userUuid: string | null
  accountId: string | null
  mcid: string | null
  accountName: string | null
  classId: string | null
  className: string | null
  playerLevel: number | null
  damageDealt: number
  dps: number
  damageSharePct: number
  damageTaken: number
  healingDone: number
  deaths: number
  distanceMeters: number | null
  movementSamples: number | null
  leftEarly: boolean
}

export interface ChallengeRunDto {
  rowId: number
  sourceId: string
  runId: string
  timestampUtc: string
  challengeType: string
  challengeId: string
  challengeName: string
  masterPath: string | null
  outcome: string
  durationSec: number
  reachedStage: number
  partySize: number
  masterRev: string | null
  participants: ChallengeParticipantDto[]
}

export interface MobLethalityDto {
  mobId: string
  mobName: string
  masterPath: string | null
  mobLevel: number
  playerDeaths: number
  totalDamageToPlayers: number
  encounters: number
  topVictimClass: string
}

export interface TelemetryChallengesResponse {
  summaries: ChallengeSummaryDto[]
  totalRuns: number
  page: number
  pageSize: number
  runs: ChallengeRunDto[]
  deadliestMobs: MobLethalityDto[]
}

export interface TelemetryPlayerListItemDto {
  accountId: string
  userUuid: string | null
  mcid: string
  accountName: string
  classId: string | null
  className: string | null
  playerLevel: number
  classLevel: number
  characterMode: number
  lastSeenUtc: string
  encounters: number
  challenges: number
  deaths: number
  chatMessages: number
  trades: number
}

export interface TelemetryPlayersResponse {
  totalCount: number
  players: TelemetryPlayerListItemDto[]
}

export interface PlayerTimelineEntryDto {
  timestampUtc: string
  category: string
  eventType: string
  title: string
  detail: string
  refId: string | null
  masterPath: string | null
}

export interface PlayerSkillComparisonDto {
  skillId: string
  skillName: string
  skillPath: string | null
  sourceType: string
  encounters: number
  casts: number
  playerMedianDps: number
  globalMedianDps: number
  ratioPct: number
}

export interface PlayerBuildSummaryDto {
  capturedAtUtc: string | null
  classId: string | null
  className: string | null
  playerLevel: number
  classLevel: number
  activeRingSkills: string[]
  leftClickSkill: string | null
  passiveSkills: string[]
  learnedSkills: string[]
  equipment: Record<string, string>
}

export interface TelemetryPlayerDossierResponse {
  summary: TelemetryPlayerListItemDto
  latestBuild: PlayerBuildSummaryDto | null
  timeline: PlayerTimelineEntryDto[]
  skillComparison: PlayerSkillComparisonDto[]
  sameIpPeerAccounts: string[]
}

export interface TelemetryTradeItemDto {
  itemId: string
  itemName: string
  masterPath: string | null
  quantity: number
}

export interface TelemetryTradeDto {
  rowId: number
  sourceId: string
  timestampUtc: string
  operationId: string | null
  fromAccountId: string | null
  fromMcid: string
  fromAccountName: string
  toAccountId: string | null
  toMcid: string
  toAccountName: string
  gold: number
  items: TelemetryTradeItemDto[]
}

export interface TelemetryTradesResponse {
  totalCount: number
  page: number
  pageSize: number
  totalGoldVolume: number
  trades: TelemetryTradeDto[]
}

export interface SameIpAccountDto {
  userUuid: string
  accountId: string | null
  mcid: string
  accountName: string
  loginCount: number
  lastSeenUtc: string
}

export interface SameIpClusterDto {
  ipHashShort: string
  accountCount: number
  firstSeenUtc: string
  lastSeenUtc: string
  internalTradeCount: number
  accounts: SameIpAccountDto[]
}

export interface TelemetrySameIpResponse {
  clusters: SameIpClusterDto[]
}

// =========================================================================
// パフォーマンス計測（perf ストリーム）
// =========================================================================

export interface PerfTimelinePointDto {
  timestampUtc: string
  minutes: number
  msptAvg: number
  msptP95: number
  msptMax: number
  tps: number
  players: number
  entities: number
  chunks: number
  heapUsedMb: number
  heapMaxMb: number
  gcCount: number
  gcMs: number
  processCpuPct: number | null
  ticksOver50Ms: number
  ticksOver100Ms: number
}

export interface PerfSummaryDto {
  minutes: number
  firstTimestampUtc: string | null
  lastTimestampUtc: string | null
  msptAvg: number
  msptP95Max: number
  msptMax: number
  tpsAvg: number
  tpsMin: number
  ticksOver50Ms: number
  ticksOver100Ms: number
  peakPlayers: number
  peakEntities: number
  peakHeapUsedMb: number
  heapMaxMb: number
  gcCount: number
  gcMs: number
  spikeCount: number
  profileCount: number
}

export interface PerfTimelineResponse {
  sourceId: string | null
  bucketMinutes: number
  summary: PerfSummaryDto
  points: PerfTimelinePointDto[]
}

export type PerfSectionKind = 'tick' | 'async'

export interface PerfSectionRowDto {
  name: string
  kind: PerfSectionKind
  calls: number
  totalMs: number
  avgMs: number
  p95Ms: number
  maxMs: number
  sharePct: number | null
  peakMinuteMs: number
  minutes: number
}

export interface PerfSectionRankingResponse {
  sourceId: string | null
  tickTotalMs: number
  totalSections: number
  rows: PerfSectionRowDto[]
}

export interface PerfSpikeSectionDto {
  name: string
  kind: PerfSectionKind
  ms: number
  calls: number
}

export interface PerfSpikeListItemDto {
  id: number
  sourceId: string
  timestampUtc: string
  tickMs: number
  thresholdMs: number
  players: number
  entities: number
  gcMs: number | null
  unattributedMs: number
  profileId: string | null
  topSectionName: string | null
  topSectionMs: number | null
}

export interface PerfSpikeListResponse {
  sourceId: string | null
  totalCount: number
  spikes: PerfSpikeListItemDto[]
}

export interface PerfSpikeDetailResponse {
  spike: PerfSpikeListItemDto
  sections: PerfSpikeSectionDto[]
  nearestProfileId: string | null
  nearestProfileRelation: string | null
}

export interface PerfHotspotDto {
  frame: string
  samples: number
  pct: number
}

export interface PerfProfileListItemDto {
  sourceId: string
  profileId: string
  serverId: string | null
  trigger: string
  reason: string | null
  requestedBy: string | null
  startedAt: string | null
  endedAt: string
  durationSec: number
  samples: number
  file: string | null
  jfrFile: string | null
  topAppHotspots: { frame: string; selfPct: number }[]
}

export interface PerfProfileListResponse {
  sourceId: string | null
  profiles: PerfProfileListItemDto[]
}

export interface PerfHotspotSetDto {
  self: PerfHotspotDto[]
  total: PerfHotspotDto[]
}

export interface PerfProfileDetailResponse {
  sourceId: string
  profileId: string
  serverId: string | null
  trigger: string
  reason: string | null
  requestedBy: string | null
  startedAt: string | null
  endedAt: string | null
  durationSec: number
  samplePeriodMs: number
  samples: number
  mspt: { avg: number; max: number } | null
  gc: { count: number; totalMs: number; maxPauseMs: number } | null
  threads: { name: string; group: string; samples: number }[]
  hotspots: PerfHotspotSetDto
  appHotspots: PerfHotspotSetDto
  folded: string[]
  foldedTruncated: boolean
  file: string
  jfrFile: string | null
}

export interface PerfAiSummaryResponse {
  markdown: string
  bytes: number
}

export interface TelemetryPerfRange {
  sourceId: string
  from: string
  to: string
}
