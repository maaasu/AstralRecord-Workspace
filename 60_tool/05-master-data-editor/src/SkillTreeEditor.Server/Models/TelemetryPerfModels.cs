namespace SkillTreeEditor.Server.Models;

// =========================================================================
// パフォーマンス計測（perf ストリーム）DTO
// =========================================================================

public sealed record TelemetryPerfFilter(string? SourceId, string? FromDate, string? ToDate);

public sealed record PerfTimelinePointDto(
    string TimestampUtc,
    int Minutes,
    double MsptAvg,
    double MsptP95,
    double MsptMax,
    double Tps,
    int Players,
    int Entities,
    int Chunks,
    double HeapUsedMb,
    double HeapMaxMb,
    int GcCount,
    double GcMs,
    double? ProcessCpuPct,
    int TicksOver50Ms,
    int TicksOver100Ms);

public sealed record PerfSummaryDto(
    int Minutes,
    string? FirstTimestampUtc,
    string? LastTimestampUtc,
    double MsptAvg,
    double MsptP95Max,
    double MsptMax,
    double TpsAvg,
    double TpsMin,
    long TicksOver50Ms,
    long TicksOver100Ms,
    int PeakPlayers,
    int PeakEntities,
    double PeakHeapUsedMb,
    double HeapMaxMb,
    long GcCount,
    double GcMs,
    int SpikeCount,
    int ProfileCount);

public sealed record PerfTimelineResponse(
    string? SourceId,
    int BucketMinutes,
    PerfSummaryDto Summary,
    IReadOnlyList<PerfTimelinePointDto> Points);

public sealed record PerfSectionRowDto(
    string Name,
    string Kind,
    long Calls,
    double TotalMs,
    double AvgMs,
    double P95Ms,
    double MaxMs,
    double? SharePct,
    double PeakMinuteMs,
    int Minutes);

public sealed record PerfSectionRankingResponse(
    string? SourceId,
    double TickTotalMs,
    int TotalSections,
    IReadOnlyList<PerfSectionRowDto> Rows);

public sealed record PerfSpikeSectionDto(string Name, string Kind, double Ms, long Calls);

public sealed record PerfSpikeListItemDto(
    long Id,
    string SourceId,
    string TimestampUtc,
    double TickMs,
    double ThresholdMs,
    int Players,
    int Entities,
    double? GcMs,
    double UnattributedMs,
    string? ProfileId,
    string? TopSectionName,
    double? TopSectionMs);

public sealed record PerfSpikeListResponse(
    string? SourceId,
    int TotalCount,
    IReadOnlyList<PerfSpikeListItemDto> Spikes);

public sealed record PerfSpikeDetailResponse(
    PerfSpikeListItemDto Spike,
    IReadOnlyList<PerfSpikeSectionDto> Sections,
    string? NearestProfileId,
    string? NearestProfileRelation);

public sealed record PerfHotspotDto(string Frame, long Samples, double Pct);

public sealed record PerfTopHotspotDto(string Frame, double SelfPct);

public sealed record PerfProfileListItemDto(
    string SourceId,
    string ProfileId,
    string? ServerId,
    string Trigger,
    string? Reason,
    string? RequestedBy,
    string? StartedAt,
    string EndedAt,
    double DurationSec,
    long Samples,
    string? File,
    string? JfrFile,
    IReadOnlyList<PerfTopHotspotDto> TopAppHotspots);

public sealed record PerfProfileListResponse(
    string? SourceId,
    IReadOnlyList<PerfProfileListItemDto> Profiles);

public sealed record PerfProfileMsptDto(double Avg, double Max);

public sealed record PerfProfileGcDto(int Count, double TotalMs, double MaxPauseMs);

public sealed record PerfProfileThreadDto(string Name, string Group, long Samples);

public sealed record PerfHotspotSetDto(
    IReadOnlyList<PerfHotspotDto> Self,
    IReadOnlyList<PerfHotspotDto> Total);

public sealed record PerfProfileDetailResponse(
    string SourceId,
    string ProfileId,
    string? ServerId,
    string Trigger,
    string? Reason,
    string? RequestedBy,
    string? StartedAt,
    string? EndedAt,
    double DurationSec,
    double SamplePeriodMs,
    long Samples,
    PerfProfileMsptDto? Mspt,
    PerfProfileGcDto? Gc,
    IReadOnlyList<PerfProfileThreadDto> Threads,
    PerfHotspotSetDto Hotspots,
    PerfHotspotSetDto AppHotspots,
    IReadOnlyList<string> Folded,
    bool FoldedTruncated,
    string File,
    string? JfrFile);

public sealed record PerfAiSummaryResponse(string Markdown, int Bytes);
