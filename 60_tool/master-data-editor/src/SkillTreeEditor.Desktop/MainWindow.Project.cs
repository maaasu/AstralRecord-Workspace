using System.Diagnostics;
using System.IO;
using System.Text.Json;
using System.Windows;
using Microsoft.Web.WebView2.Core;
using SkillTreeEditor.Server.Services;

namespace SkillTreeEditor.Desktop;

public partial class MainWindow
{
    private Task<ProjectEnvironment.Snapshot>? projectStatus;

    private async Task HandleProjectMessageAsync(CoreWebView2 core, string type, JsonElement message)
    {
        var current = server;
        var root = workspace;
        bool IsCurrent() => !changingWorkspace && !checkingClose && !closeApproved && IsEnabled
            && current == server && root == workspace && Browser.CoreWebView2 == core && IsAppUri(core.Source);
        string Field(string key) => message.TryGetProperty(key, out var value) && value.ValueKind == JsonValueKind.String
            && !string.IsNullOrWhiteSpace(value.GetString()) ? value.GetString()! : throw new ArgumentException();

        if (current is null || root is null || !IsCurrent()) return;
        var stop = current.Lifetime.ApplicationStopping;
        try
        {
            // WebView2 のイベント内から直接モーダルダイアログを開かない。
            await Task.Yield();
            if (!IsCurrent()) return;
            if (type == "project-status")
            {
                var requestId = Field("requestId");
                if (projectStatus is null || projectStatus.IsCompleted)
                    projectStatus = ProjectEnvironment.CheckAsync(stop);
                var result = await projectStatus;
                if (IsCurrent())
                    core.PostWebMessageAsJson(JsonSerializer.Serialize(new
                    {
                        type, requestId, result.CheckedAt, result.Services, result.Databases
                    }, JsonSerializerOptions.Web));
                return;
            }

            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(stop);
            timeout.CancelAfter(TimeSpan.FromSeconds(4));
            if (type == "project-credential")
            {
                var connection = await ProjectEnvironment.ReadCredentialAsync(Field("id"), Field("key"), timeout.Token);
                if (IsCurrent()) new ProjectCredentialWindow(connection) { Owner = this }.ShowDialog();
                return;
            }

            var select = type == "project-settings";
            var target = Field(select ? "id" : "path");
            var path = await Task.Run(() => select
                ? ProjectEnvironment.ExistingSettings(target)
                : ResolveProjectFolder(root, target), timeout.Token).WaitAsync(timeout.Token);
            if (!IsCurrent()) return;
            using var process = Process.Start(new ProcessStartInfo(Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.Windows), "explorer.exe"))
            {
                UseShellExecute = false,
                Arguments = select ? $"/select,\"{path}\"" : $"\"{path}\""
            });
        }
        catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
        catch (Exception error)
        {
            ProjectEnvironment.Report(type, error);
            if (!IsCurrent()) return;
            var notice = type switch
            {
                "project-folder" => "このフォルダを開けません。現在のワークスペースとフォルダの場所をご確認ください。",
                "project-status" => "接続状況を取得できませんでした。時間をおいて再度お試しください。",
                _ => "接続設定を確認できません。配布先のファイルと読み取り権限をご確認ください。"
            };
            MessageBox.Show(this, notice, "プロジェクト構成", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
    }

    internal static string ResolveProjectFolder(string root, string relative)
    {
        // エディタが扱うリポジトリ相対パスだけを許可する。短縮名による .git の別名も除く。
        if (Path.IsPathRooted(relative) || relative.Split('/').Any(segment =>
                segment is "" or "." or ".." || segment.Equals(".git", StringComparison.OrdinalIgnoreCase)
                || segment.Contains('~') || segment.EndsWith('.') || segment.EndsWith(' ')
                || segment.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0))
            throw new ArgumentException();
        var path = SafePath.UnderRoot(root, relative);
        new MasterDataPaths(new WorkspacePaths(root)).RequireNoLinks(path);
        if (!Directory.Exists(path)) throw new DirectoryNotFoundException();
        return path;
    }
}
