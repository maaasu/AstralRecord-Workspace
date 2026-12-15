using AstralRecordControl.Contracts;
using AstralRecordControl.Web.Data;
using System.Globalization;

namespace AstralRecordControl.Web.Pages.Shared;

public static class ControlDisplay
{
    public static readonly TimeSpan JapanOffset = TimeSpan.FromHours(9);

    public static string Timestamp(DateTimeOffset? value) => value.HasValue
        ? value.Value.ToOffset(JapanOffset).ToString("yyyy/MM/dd HH:mm:ss 'JST'", CultureInfo.InvariantCulture)
        : "—";

    public static string ScheduleState(ScheduleOccurrenceStatus state) => state switch
    {
        ScheduleOccurrenceStatus.Pending => "待機中", ScheduleOccurrenceStatus.Running => "実行中",
        ScheduleOccurrenceStatus.Succeeded => "完了", ScheduleOccurrenceStatus.Failed => "失敗",
        ScheduleOccurrenceStatus.Skipped => "スキップ", ScheduleOccurrenceStatus.NeedsAttention => "要確認", _ => "不明"
    };

    public static string ScheduleStateClass(ScheduleOccurrenceStatus state) => state switch
    {
        ScheduleOccurrenceStatus.Succeeded => "is-online", ScheduleOccurrenceStatus.Skipped => "is-offline",
        ScheduleOccurrenceStatus.Failed or ScheduleOccurrenceStatus.NeedsAttention => "is-warning", _ => "is-pending"
    };

    public static string ScheduleError(string? code) => code switch
    {
        null or "" => "—", "StateConflict" => "実行時のサーバー状態が条件と一致しません",
        "ReservationConflict" => "別の処理が実行中です", "UnsupportedCapability" => "この処理に対応していません",
        "StaleRevision" => "設定の反映を待ってから実行してください", "RecoveryRequired" => "状態の確認と復旧が必要です",
        "DevInteractiveUnavailable" or "Dev2InteractiveUnavailable" => "DEV-01 の操作受付に接続できませんでした",
        "DevInteractiveUpdateRequired" or "Dev2InteractiveUpdateRequired" => "DEV-01 の操作受付が定期再起動に対応していません。操作受付の版と操作ログを確認してください",
        "DevRestartFailed" or "Dev2RestartFailed" => "正常停止または起動を完了できませんでした。DEV-01 の操作ログを確認してください",
        "Expired" or "DeadlineExpired" or "DeadlineExceeded" => "実行開始の期限を過ぎました", _ => code
    };
    public sealed record RuntimeStatus(string Label, string CssClass, string Detail, ProcessState? State);

    public static string ProcessStateLabel(ProcessState? state) => state switch
    {
        ProcessState.Stopped => "停止中",
        ProcessState.Starting => "起動中",
        ProcessState.Running => "稼働中",
        ProcessState.Stopping => "停止処理中",
        ProcessState.Unmanaged => "管理外・要確認",
        _ => "確認不能"
    };

    public static string ProcessStateClass(ProcessState? state) => state switch
    {
        ProcessState.Running => "is-online",
        ProcessState.Stopped => "is-offline",
        ProcessState.Starting or ProcessState.Stopping => "is-pending",
        _ => "is-warning"
    };

    public static string StatusBarState(string cssClass) => cssClass switch
    {
        "is-online" => "online",
        "is-offline" => "offline",
        "is-pending" => "pending",
        _ => "warning"
    };

    public static RuntimeStatus ExternalJavaState(ExternalJavaStatusResponse? report) => report switch
    {
        { PlayerCount: int count } => new("稼働中", "is-online", $"ゲーム応答あり（{count}人）", null),
        not null => new("応答なし", "is-warning", "ゲームの状態を確認できません", null),
        _ => new("確認不能", "is-warning", "Agentからゲームの状態を取得できません", null)
    };

    public static RuntimeStatus DevInteractiveState(DevInteractiveResult state, ExternalJavaStatusResponse? report, bool hostOnline = true) => report switch
    {
        { PlayerCount: int count } => new("稼働中", "is-online", $"ゲーム応答あり（{count}人）", null),
        _ when !hostOnline => new("確認不能", "is-warning", "DEV-01 の Agent と通信できません", null),
        _ => state switch
        {
            DevInteractiveResult.ReadyToStart => new("停止中", "is-offline", "プロセスは停止しています", null),
            DevInteractiveResult.ReadyToStop => new("起動中", "is-pending", "ゲームの応答を待っています", null),
            DevInteractiveResult.Busy => new("処理中", "is-pending", "配布・運転処理を実行中です", null),
            DevInteractiveResult.Conflict or DevInteractiveResult.Failed => new("要確認", "is-warning", "DEV-01のプロセス・待受ポート・操作ログを確認してください", null),
            _ => new("確認不能", "is-warning", "DEV-01の操作受付から状態を取得できません", null)
        }
    };

    public static RuntimeStatus ServerState(InventoryHost? host, ServerRuntimeSnapshot? runtime, DateTimeOffset now)
    {
        if (host == null || !host.Enabled || host.ConnectionState != HostConnectionState.Online ||
            !host.LastSeenAtUtc.HasValue || now - host.LastSeenAtUtc.Value > TimeSpan.FromSeconds(30))
            return new("確認不能", "is-warning", "PCと通信できないため現在の状態は不明です", null);
        if (host.RecoveryRequired) return new("要確認", "is-warning", "PCの状態の照合が必要です", null);
        return runtime?.ProcessState switch
        {
            ProcessState.Running => new("稼働中", runtime.Readiness == GameReadiness.Failed ? "is-warning" : "is-online", runtime.Readiness switch
            {
                GameReadiness.Ready => "ゲーム受付可能", GameReadiness.Preparing => "ゲーム受付準備中",
                GameReadiness.Failed => "ゲーム受付に失敗・要確認", _ => "ゲーム受付状況は未確認"
            }, ProcessState.Running),
            ProcessState.Stopped => new("停止中", "is-offline", "プロセスは停止しています", ProcessState.Stopped),
            ProcessState.Starting => new("起動中", "is-pending", "起動処理を進めています", ProcessState.Starting),
            ProcessState.Stopping => new("停止処理中", "is-pending", "終了を待っています", ProcessState.Stopping),
            ProcessState.Unmanaged => new("要確認", "is-warning", "Runnerが管理できないプロセスがあります", ProcessState.Unmanaged),
            _ => new("確認不能", "is-warning", "プロセスの報告を待っています", null)
        };
    }

    public static string WorkflowState(WorkflowStatus state) => state switch
    {
        WorkflowStatus.Succeeded => "完了", WorkflowStatus.Failed => "失敗", WorkflowStatus.Cancelled => "中断済み",
        WorkflowStatus.RecoveryRequired => "要復旧", WorkflowStatus.WaitingForStartup => "起動待ち",
        WorkflowStatus.Planned => "受付済み", WorkflowStatus.Reserving => "予約中", WorkflowStatus.Running => "実行中", _ => "不明"
    };

    public static string OperationName(OperationKind kind) => kind switch
    {
        OperationKind.Start => "起動", OperationKind.Stop => "正常停止", OperationKind.Restart => "再起動",
        OperationKind.Kill => "強制終了", OperationKind.ConsoleCommand => "コマンド送信",
        OperationKind.UpdateGeyser => "GeyserMC 更新",
        OperationKind.CreateBackup => "バックアップ取得", OperationKind.RestoreBackup => "バックアップ復元", OperationKind.PruneBackups => "バックアップ整理",
        _ => kind.ToString()
    };

    public static string OperationState(OperationStatus state) => state switch
    {
        OperationStatus.Queued => "待機中", OperationStatus.Accepted => "受付済み", OperationStatus.Running => "実行中",
        OperationStatus.Succeeded => "完了", OperationStatus.Failed => "失敗", OperationStatus.Rejected => "受付拒否",
        OperationStatus.Expired => "期限切れ", OperationStatus.Cancelled => "中断済み", OperationStatus.NeedsAttention => "要確認", _ => "不明"
    };

    public static string? OperationError(string? code) => code switch
    {
        null or "" => null,
        "HostOffline" or "AgentDisabled" => "実行PCに接続できません。接続PCの状態を確認してください。",
        "StaleRevision" => "新しい設定が未適用です。設定・詳細で希望版と適用版を確認してください。",
        "StateConflict" => "サーバーの状態が変わりました。最新の状態を確認してください。",
        "ReservationConflict" => "別の操作または保守が対象を予約しています。履歴・復旧を確認してください。",
        "OperationConflict" => "同じ要求IDで異なる操作を受け付けることはできません。履歴・復旧を確認してください。",
        "UnsupportedCapability" => "この操作に必要な設定または実行PCの対応機能が不足しています。",
        "Timeout" => "操作が制限時間内に完了しませんでした。ログと履歴・復旧を確認してください。",
        "DeadlineExpired" => "操作の受付期限を過ぎました。最新の状態を確認してください。",
        "RecoveryRequired" => "実行結果の確認が必要です。履歴・復旧で対象の状態を確認してください。",
        _ => code
    };

    public static string WorkflowStateClass(WorkflowStatus state) => state switch
    {
        WorkflowStatus.Succeeded => "is-online", WorkflowStatus.Failed or WorkflowStatus.RecoveryRequired => "is-warning",
        WorkflowStatus.Cancelled => "is-offline", _ => "is-pending"
    };

    public static string HostState(HostConnectionState state) => state switch
    {
        HostConnectionState.Online => "接続中",
        HostConnectionState.Reconciling => "設定を照合中",
        HostConnectionState.Offline => "未接続",
        HostConnectionState.Disabled => "無効",
        HostConnectionState.Incompatible => "互換性を確認",
        _ => "状態不明"
    };

    public static string HostStateClass(HostConnectionState state) => state switch
    {
        HostConnectionState.Online => "is-online",
        HostConnectionState.Reconciling => "is-pending",
        HostConnectionState.Offline or HostConnectionState.Disabled => "is-offline",
        _ => "is-warning"
    };

    public static string Kind(ServerKind kind) => kind switch
    {
        ServerKind.Java => "Java",
        ServerKind.Bedrock => "Bedrock",
        ServerKind.Velocity => "Velocity",
        _ => "不明"
    };

    public static string LastSeen(DateTimeOffset? utc) => utc.HasValue
        ? utc.Value.ToOffset(JapanOffset).ToString("yyyy/MM/dd HH:mm 'JST'", CultureInfo.InvariantCulture)
        : "まだ報告なし";
}
