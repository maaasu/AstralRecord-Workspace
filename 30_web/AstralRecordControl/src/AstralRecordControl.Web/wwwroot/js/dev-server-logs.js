(() => {
    "use strict";
    const root = document.getElementById("dev-server-logs");
    const selector = document.getElementById("dev-log-run");
    const status = document.getElementById("dev-log-status");
    const stdout = document.getElementById("dev-stdout");
    const stderr = document.getElementById("dev-stderr");
    const stdoutTail = document.getElementById("dev-stdout-tail");
    const stderrTail = document.getElementById("dev-stderr-tail");
    const statusBar = document.getElementById("dev-server-status-bar");
    const serverState = document.getElementById("dev-server-state");
    const serverDetail = document.getElementById("dev-server-detail");
    if (!root?.dataset.snapshotUrl || !selector || !status || !stdout || !stderr || !stdoutTail || !stderrTail) return;

    const url = new URL(root.dataset.snapshotUrl, location.href);
    if (url.origin !== location.origin) return;
    const statusUrl = statusBar?.dataset.statusUrl ? new URL(statusBar.dataset.statusUrl, location.href) : null;
    const validStatusUrl = statusUrl && statusUrl.origin === location.origin ? statusUrl : null;
    const allowedBadgeClasses = new Set(["is-online", "is-offline", "is-pending", "is-warning"]);
    const allowedBarStates = new Set(["online", "offline", "pending", "warning"]);
    const requested = root.dataset.requestedRun || "";
    const formatRun = value => `${value.slice(0, 4)}/${value.slice(4, 6)}/${value.slice(6, 8)} ${value.slice(9, 11)}:${value.slice(11, 13)}:${value.slice(13, 15)}.${value.slice(16)}`;

    let currentRun = root.dataset.currentRun || "";
    let stopped = false, timer = null, request = null, statusRequest = null;
    const lastText = new Map();
    const updateLog = (log, tail, text, truncated, switched) => {
        tail.hidden = !truncated;
        const changed = lastText.get(log) !== text;
        if (!switched && !changed) return;
        const atEnd = log.scrollHeight - log.clientHeight - log.scrollTop < 48;
        const scrollTop = log.scrollTop;
        const scrollLeft = log.scrollLeft;
        if (changed) {
            if (window.ControlConsoleLog) window.ControlConsoleLog.render(log, text);
            else log.textContent = text;
            lastText.set(log, text);
        }
        log.scrollTop = switched || atEnd ? log.scrollHeight : scrollTop;
        log.scrollLeft = switched ? 0 : scrollLeft;
    };
    const updateOptions = runs => {
        const ids = requested && !runs.includes(requested) ? [requested, ...runs] : runs;
        const currentOptions = [...selector.options].slice(1).map(option => option.value);
        if (currentOptions.join(",") === ids.join(",")) return;
        const selected = selector.value;
        const latest = new Option("最新", "");
        const options = ids.map(id => new Option(formatRun(id), id));
        selector.replaceChildren(latest, ...options);
        selector.value = ids.includes(selected) ? selected : "";
    };
    const setStatus = value => { if (status.textContent !== value) status.textContent = value; };
    const applyServerStatus = (label, cssClass, barState, detail) => {
        if (!statusBar || !serverState || !serverDetail) return;
        const safeClass = allowedBadgeClasses.has(cssClass) ? cssClass : "is-warning";
        const safeBar = allowedBarStates.has(barState) ? barState : "warning";
        serverState.textContent = label || "確認不能";
        serverState.className = "state-badge state-badge--lg " + safeClass;
        statusBar.dataset.state = safeBar;
        const nextDetail = detail || "";
        if (serverDetail.textContent !== nextDetail) serverDetail.textContent = nextDetail;
    };
    const refreshServerStatus = async () => {
        if (stopped || statusRequest || !validStatusUrl) return;
        const pending = new AbortController();
        statusRequest = pending;
        const timeout = window.setTimeout(() => pending.abort(), 8000);
        try {
            const response = await fetch(validStatusUrl, { cache: "no-store", credentials: "same-origin", signal: pending.signal, headers: { Accept: "application/json" } });
            if (stopped || !root.isConnected) return;
            const final = new URL(response.url);
            if (final.origin !== validStatusUrl.origin) throw new Error("Unexpected origin");
            if (response.status === 401 || /^\/Login(?:\/|$)/i.test(final.pathname)) { location.assign("/Login"); return; }
            if (!response.ok || !response.headers.get("Content-Type")?.startsWith("application/json")) throw new Error("Invalid status");
            const value = await response.json();
            if (stopped || !root.isConnected || pending.signal.aborted) return;
            applyServerStatus(value.label, value.cssClass, value.barState, value.detail);
        } catch {
            if (!stopped && root.isConnected) {
                applyServerStatus("確認不能", "is-warning", "warning", "サーバーの状態を取得できません。再確認します。");
            }
        } finally {
            window.clearTimeout(timeout);
            if (statusRequest === pending) statusRequest = null;
        }
    };
    const refresh = async () => {
        if (stopped || request) return;
        void refreshServerStatus();
        const pending = new AbortController();
        request = pending;
        const timeout = window.setTimeout(() => pending.abort(), 8000);
        try {
            const response = await fetch(url, { cache: "no-store", credentials: "same-origin", signal: pending.signal, headers: { Accept: "application/json" } });
            if (stopped || !root.isConnected) return;
            const final = new URL(response.url);
            if (final.origin !== url.origin) throw new Error("Unexpected origin");
            if (response.status === 401 || /^\/Login(?:\/|$)/i.test(final.pathname)) { location.assign("/Login"); return; }
            if (!response.ok || !response.headers.get("Content-Type")?.startsWith("application/json")) throw new Error("Invalid log snapshot");
            const value = await response.json();
            if (stopped || !root.isConnected || pending.signal.aborted) return;
            const nextRun = value.runId || "";
            const switched = nextRun !== currentRun;
            updateOptions(value.runs);
            updateLog(stdout, stdoutTail, value.standardOutput, value.standardOutputTruncated, switched);
            updateLog(stderr, stderrTail, value.standardError, value.standardErrorTruncated, switched);
            currentRun = nextRun;
            setStatus(nextRun ? "表示中の起動記録 " + formatRun(nextRun)
                : requested ? "指定した起動記録が見つかりません。" : "保存されたサーバーログはありません。");
        } catch {
            if (!stopped && root.isConnected) {
                setStatus(currentRun ? "DEV-01から最新のログを取得できません。最後に取得したログを表示しています。"
                    : "DEV-01からログを取得できません。再取得します。");
            }
        } finally {
            window.clearTimeout(timeout);
            request = null;
            if (!stopped && root.isConnected) timer = window.setTimeout(refresh, 3000);
        }
    };
    const stop = () => {
        stopped = true;
        window.clearTimeout(timer);
        request?.abort();
        statusRequest?.abort();
        window.removeEventListener("control:before-page-change", stop);
        window.removeEventListener("pagehide", stop);
    };
    window.addEventListener("control:before-page-change", stop);
    window.addEventListener("pagehide", stop);
    updateLog(stdout, stdoutTail, stdout.textContent, !stdoutTail.hidden, true);
    updateLog(stderr, stderrTail, stderr.textContent, !stderrTail.hidden, true);
    timer = window.setTimeout(refresh, 3000);
})();
