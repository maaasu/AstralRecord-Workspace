(function () {
    'use strict';

    function segments(points, field, granularity) {
        const step = granularity === 'hour' ? 3600000 : 60000;
        const result = [];
        let current = [];
        let last = null;
        for (const point of points) {
            const at = Date.parse(point.atUtc);
            const value = point[field];
            if (!Number.isFinite(at) || value === null || value === undefined || !Number.isFinite(value)) {
                if (current.length) result.push(current);
                current = []; last = null; continue;
            }
            if (last !== null && at - last > step * 1.5) {
                if (current.length) result.push(current);
                current = [];
            }
            current.push({ at, value }); last = at;
        }
        if (current.length) result.push(current);
        return result;
    }

    function latest(points, field) {
        for (let i = points.length - 1; i >= 0; i--) {
            const value = points[i][field];
            if (value !== null && value !== undefined && Number.isFinite(value)) return value;
        }
        return null;
    }

    function draw(canvas, points, field, granularity, label, fixedMax) {
        if (!canvas) return;
        const ctx = canvas.getContext('2d');
        const width = canvas.width, height = canvas.height;
        ctx.clearRect(0, 0, width, height);
        ctx.fillStyle = '#101319'; ctx.fillRect(0, 0, width, height);
        ctx.fillStyle = '#ede7da'; ctx.font = '15px sans-serif'; ctx.fillText(label, 16, 24);
        const lines = segments(points, field, granularity);
        if (!lines.length) { ctx.fillStyle = '#a8a195'; ctx.fillText('欠測', 16, 60); return; }
        const all = lines.flat();
        const minTime = all[0].at, maxTime = all[all.length - 1].at;
        const maximum = fixedMax || Math.max(1, ...all.map(p => p.value)) * 1.1;
        const x = time => 48 + (time - minTime) / Math.max(1, maxTime - minTime) * (width - 64);
        const y = value => height - 28 - Math.max(0, value) / maximum * (height - 68);
        ctx.strokeStyle = '#3c4454'; ctx.beginPath(); ctx.moveTo(48, 36); ctx.lineTo(48, height - 28); ctx.lineTo(width - 16, height - 28); ctx.stroke();
        ctx.fillStyle = '#a8a195'; ctx.font = '12px sans-serif'; ctx.fillText(maximum.toFixed(maximum < 100 ? 1 : 0), 3, 44); ctx.fillText('0', 24, height - 30);
        ctx.strokeStyle = '#d8b26a'; ctx.lineWidth = 2;
        for (const line of lines) {
            ctx.beginPath();
            line.forEach((p, index) => { if (index === 0) ctx.moveTo(x(p.at), y(p.value)); else ctx.lineTo(x(p.at), y(p.value)); });
            ctx.stroke();
            if (line.length === 1) { ctx.beginPath(); ctx.arc(x(line[0].at), y(line[0].value), 3, 0, Math.PI * 2); ctx.fillStyle = '#d8b26a'; ctx.fill(); }
        }
    }

    if (typeof module !== 'undefined' && module.exports) module.exports = { segments, latest };
    if (typeof document === 'undefined') return;
    const range = document.getElementById('metrics-range');
    if (!range) return;
    const id = range.dataset.serverId;
    const status = document.getElementById('metrics-status');
    let active = true, generation = 0, controller = null;
    const stop = () => {
        if (!active) return;
        active = false;
        generation++;
        controller?.abort();
        range.removeEventListener('change', refresh);
        window.removeEventListener('control:before-page-change', stop);
        window.removeEventListener('pagehide', stop);
    };
    window.addEventListener('control:before-page-change', stop);
    window.addEventListener('pagehide', stop);
    async function refresh() {
        if (!active) return;
        const current = ++generation;
        controller?.abort();
        const requestController = new AbortController();
        controller = requestController;
        try {
            const to = new Date();
            const from = new Date(to.getTime() - Number(range.value) * 3600000);
            const granularity = Number(range.value) <= 24 ? 'minute' : 'hour';
            const query = new URLSearchParams({ fromUtc: from.toISOString(), toUtc: to.toISOString(), granularity });
            const response = await fetch('/api/control/v1/servers/' + encodeURIComponent(id) + '/metrics?' + query, { credentials: 'same-origin', cache: 'no-store', signal: requestController.signal });
            if (!response.ok) throw new Error('取得に失敗しました (' + response.status + ')');
            const data = await response.json();
            if (!active || current !== generation || !range.isConnected) return;
            const hostLabels = { Online: ['接続中', 'is-online'], Reconciling: ['設定を照合中', 'is-pending'], Offline: ['未接続', 'is-offline'], Disabled: ['無効', 'is-offline'], Incompatible: ['互換性を確認', 'is-warning'] };
            const procLabels = { Running: ['稼働中', 'is-online'], Stopped: ['停止中', 'is-offline'], Starting: ['起動中', 'is-pending'], Stopping: ['停止処理中', 'is-pending'], Unmanaged: ['管理外・要確認', 'is-warning'] };
            const hostEl = document.getElementById('host-state');
            if (hostEl) {
                const [label, cls] = hostLabels[data.connectionState] || [data.connectionState || '状態不明', 'is-warning'];
                hostEl.textContent = label;
                if (typeof hostEl.className === 'string') hostEl.className = 'state-badge ' + cls;
            }
            const procEl = document.getElementById('process-state');
            if (procEl) {
                const [label, cls] = data.connectionState === 'Online' && data.processState ? (procLabels[data.processState] || ['確認不能', 'is-warning']) : ['確認不能', 'is-warning'];
                procEl.textContent = label;
                if (typeof procEl.className === 'string') procEl.className = 'state-badge ' + cls;
            }
            const specs = [
                ['host-cpu', data.host, 'cpuPercent', 'Host CPU (%)', 100],
                ['host-memory', data.host, 'memoryUsedBytes', 'Host メモリ (bytes)', null],
                ['host-disk', data.host, 'diskFreeBytes', 'Host 空き容量 (bytes)', null],
                ['server-cpu', data.server, 'cpuPercent', 'プロセス CPU (%)', 100],
                ['server-memory', data.server, 'memoryUsedBytes', 'プロセス メモリ (bytes)', null],
                ['server-players', data.server, 'playerCount', '人数', null],
                ['server-tps', data.server, 'tps', 'TPS', 20],
                ['server-mspt', data.server, 'mspt', 'MSPT', null]
            ];
            for (const [canvasId, points, field, label, maximum] of specs) draw(document.getElementById(canvasId), points, field, data.granularity, label, maximum);
            const online = data.connectionState === 'Online';
            const hostUptime = online ? latest(data.host, 'uptimeSeconds') : null;
            const serverUptime = online && data.processState === 'Running' ? latest(data.server, 'uptimeSeconds') : null;
            document.getElementById('host-uptime').textContent = hostUptime === null ? '欠測' : Math.round(hostUptime) + '秒';
            document.getElementById('server-uptime').textContent = serverUptime === null ? '欠測' : Math.round(serverUptime) + '秒';
            status.textContent = data.host.length || data.server.length ? '時系列を更新しました。' : 'この期間の計測値はありません。';
        } catch (error) {
            if (active && current === generation && status.isConnected && !requestController.signal.aborted) status.textContent = error.message;
        } finally {
            if (controller === requestController) controller = null;
        }
    }
    range.addEventListener('change', refresh);
    refresh();
})();
