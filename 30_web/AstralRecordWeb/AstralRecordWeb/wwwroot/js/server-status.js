(() => {
    const panel = document.querySelector('[data-server-status]');
    if (!panel) return;
    let busy = false;
    const refresh = async () => {
        if (document.hidden || busy) return;
        busy = true;
        try {
            const response = await fetch(panel.dataset.statusUrl, { cache: 'no-store', signal: AbortSignal.timeout(7000) });
            if (!response.ok) throw new Error('Status request failed');
            const status = await response.json();
            if (!['online', 'offline', 'unknown'].includes(status.state) || typeof status.entranceLabel !== 'string')
                throw new Error('Entrance status response missing');
            const checkedAt = new Date(status.checkedAt);
            if (!Number.isFinite(checkedAt.getTime())) throw new Error('Entrance status time missing');
            panel.dataset.state = status.state;
            panel.querySelector('[data-server-state]').textContent = status.entranceLabel;
            panel.querySelector('[data-server-checked]').textContent = checkedAt.toLocaleTimeString('ja-JP', { timeZone: 'Asia/Tokyo' });
        } catch {
            panel.dataset.state = 'unknown';
            panel.querySelector('[data-server-state]').textContent = '入口の応答を確認できません';
        } finally { busy = false; }
    };
    setInterval(refresh, 30000);
    document.addEventListener('visibilitychange', () => { if (!document.hidden) refresh(); });
})();
