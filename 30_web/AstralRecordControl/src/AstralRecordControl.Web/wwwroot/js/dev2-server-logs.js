(() => {
    "use strict";
    const root = document.getElementById("dev2-server-logs");
    const selector = document.getElementById("dev2-log-run");
    const status = document.getElementById("dev2-log-status");
    const log = document.getElementById("dev2-log");
    const stdout = document.getElementById("dev2-stdout");
    const stderr = document.getElementById("dev2-stderr");
    const stdoutTail = document.getElementById("dev2-stdout-tail");
    const stderrTail = document.getElementById("dev2-stderr-tail");
    if (!root?.dataset.snapshotUrl || !selector || !status || !log || !stdout || !stderr || !stdoutTail || !stderrTail) return;

    const url = new URL(root.dataset.snapshotUrl, location.href);
    if (url.origin !== location.origin) return;
    const requested = root.dataset.requestedRun || "";
    const formatRun = value => `${value.slice(0, 4)}/${value.slice(4, 6)}/${value.slice(6, 8)} ${value.slice(9, 11)}:${value.slice(11, 13)}:${value.slice(13, 15)}.${value.slice(16)}`;

    let currentRun = root.dataset.currentRun || "";
    let stopped = false, timer = null, request = null;
    const lastText = new Map();
    const updateText = (view, text) => {
        if (lastText.get(view) === text) return;
        if (window.ControlConsoleLog) window.ControlConsoleLog.render(view, text);
        else view.textContent = text;
        lastText.set(view, text);
    };
    const updateLogs = (output, error, outputTruncated, errorTruncated, switched) => {
        if (!switched && lastText.get(stdout) === output && lastText.get(stderr) === error
            && stdoutTail.hidden === !outputTruncated && stderrTail.hidden === !errorTruncated) return;
        const atEnd = log.scrollHeight - log.clientHeight - log.scrollTop < 48;
        const scrollTop = log.scrollTop;
        const scrollLeft = log.scrollLeft;
        updateText(stdout, output);
        updateText(stderr, error);
        stdoutTail.hidden = !outputTruncated;
        stderrTail.hidden = !errorTruncated;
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
    const refresh = async () => {
        if (stopped || request) return;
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
            updateLogs(value.standardOutput, value.standardError, value.standardOutputTruncated, value.standardErrorTruncated, switched);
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
        window.removeEventListener("control:before-page-change", stop);
        window.removeEventListener("pagehide", stop);
    };
    window.addEventListener("control:before-page-change", stop);
    window.addEventListener("pagehide", stop);
    updateLogs(stdout.textContent, stderr.textContent, !stdoutTail.hidden, !stderrTail.hidden, true);
    timer = window.setTimeout(refresh, 3000);
})();
