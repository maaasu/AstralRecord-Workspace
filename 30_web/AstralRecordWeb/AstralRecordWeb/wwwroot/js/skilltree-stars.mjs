// A quiet, decorative starfield for skill trees. The host should be positioned
// and place its interactive content above this absolutely positioned canvas.
const pauseKey = 'astral-skilltree-motion-paused';
const frameInterval = 1000 / 30;
const pixelBudget = 2_250_000;

export function initializeStarfield(container, video, motionButton) {
    if (!container?.ownerDocument) throw new TypeError('A DOM container is required');
    const doc = container.ownerDocument;
    const win = doc.defaultView;
    const viewport = container.parentElement;
    const canvas = doc.createElement('canvas');
    canvas.setAttribute('aria-hidden', 'true');
    canvas.style.position = 'absolute';
    canvas.style.inset = '0';
    canvas.style.width = '100%';
    canvas.style.height = '100%';
    canvas.style.pointerEvents = 'none';
    canvas.style.zIndex = '0';
    container.appendChild(canvas);

    let context;
    try { context = canvas.getContext('2d'); } catch { /* Canvas is optional. */ }
    if (!context) canvas.remove();

    const motion = win.matchMedia?.('(prefers-reduced-motion: reduce)');
    const contrast = win.matchMedia?.('(forced-colors: active)');
    let motionReduced = motion?.matches;
    let colorsForced = contrast?.matches;
    let paused = false;
    try { paused = win.sessionStorage?.getItem(pauseKey) === 'true'; } catch { /* Storage is optional. */ }
    let disposed = false;
    let suspended = false;
    let visible = false;
    let width = 0;
    let height = 0;
    let stars = [];
    let frame = 0;
    let lastDraw = null;
    let elapsed = 0;
    let targetX = 0;
    let targetY = 0;
    let shiftX = 0;
    let shiftY = 0;
    let dirty = true;
    let videoRequested = false;
    let videoFailed = false;
    let videoRequest = 0;

    const motionRestriction = () => {
        const siteMotion = doc.body?.dataset.motionState;
        if (motionReduced || colorsForced || siteMotion === 'reduced') return 'reduced';
        return siteMotion === 'paused' ? 'paused' : null;
    };
    const canAnimate = () => !disposed && !suspended && !paused && !motionRestriction() && !doc.hidden && visible && width > 0 && height > 0;
    const cancelFrame = () => {
        if (frame) win.cancelAnimationFrame(frame);
        frame = 0;
        lastDraw = null;
    };
    const requestFrame = () => {
        if (context && canAnimate() && !frame) {
            frame = win.requestAnimationFrame(tick);
        }
    };

    function draw() {
        dirty = false;
        context.clearRect(0, 0, width, height);
        for (const star of stars) {
            const phase = star.x * Math.PI * 2 + elapsed * (.18 + .1 * star.depth);
            const x = star.x * width + shiftX * star.depth + Math.sin(phase) * (4 + 23 * star.depth);
            const y = star.y * height + shiftY * star.depth + Math.cos(phase) * (3 + 14 * star.depth);
            context.fillStyle = star.color;
            context.beginPath();
            context.arc(x, y, star.size, 0, Math.PI * 2);
            context.fill();
        }
    }

    function tick(now) {
        frame = 0;
        if (!canAnimate()) return;
        if (lastDraw === null || now - lastDraw >= frameInterval) {
            const delta = lastDraw === null ? 0 : Math.min(now - lastDraw, 80);
            const follow = 1 - Math.exp(-delta / 120);
            const dx = targetX - shiftX;
            const dy = targetY - shiftY;
            shiftX = Math.abs(dx) < .02 ? targetX : shiftX + dx * follow;
            shiftY = Math.abs(dy) < .02 ? targetY : shiftY + dy * follow;
            elapsed += delta / 1000;
            lastDraw = now;
            draw();
        }
        requestFrame();
    }

    function resetPointer() {
        targetX = 0;
        targetY = 0;
        requestFrame();
    }

    function onPointerMove(event) {
        if (event.pointerType !== 'mouse' || !canAnimate()) return;
        const rect = container.getBoundingClientRect();
        const x = event.clientX - rect.left;
        const y = event.clientY - rect.top;
        if (x < 0 || x >= rect.width || y < 0 || y >= rect.height) {
            resetPointer();
            return;
        }
        targetX = (x * 2 / rect.width - 1) * Math.min(20, Math.max(8, rect.width * .014));
        targetY = (y * 2 / rect.height - 1) * Math.min(16, Math.max(6, rect.height * .014));
        requestFrame();
    }

    function resize() {
        if (disposed) return;
        const rect = container.getBoundingClientRect();
        const nextWidth = Math.max(0, rect.width);
        const nextHeight = Math.max(0, rect.height);
        if (nextWidth === width && nextHeight === height) return;
        width = nextWidth;
        height = nextHeight;
        // Large displays need a bounded backing store as well as bounded stars.
        const ratio = Math.min(Math.max(win.devicePixelRatio || 1, 1), 1.5, Math.sqrt(pixelBudget / Math.max(1, width * height)));
        canvas.width = Math.floor(width * ratio);
        canvas.height = Math.floor(height * ratio);
        context?.setTransform(ratio, 0, 0, ratio, 0, 0);
        const count = Math.min(80, Math.max(16, Math.round(width * height / 9000)));
        let seed = 21851;
        const random = () => {
            seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
            return seed / 4294967296;
        };
        stars = Array.from({ length: count }, (_, index) => ({
            x: random(),
            y: random(),
            depth: index % 3 === 0 ? 1 : .4,
            size: index % 9 === 0 ? 1.7 : index % 3 === 0 ? 1.25 : .85,
            color: index % 3 === 0 ? 'rgba(134, 98, 52, .6)' : 'rgba(74, 109, 98, .36)',
        }));
        dirty = true;
        resetPointer();
        sync();
    }

    function syncVideo() {
        if (!video) return;
        if (!canAnimate()) {
            videoRequest++;
            videoRequested = false;
            video.pause();
            return;
        }
        if (videoRequested || videoFailed) return;
        if (!video.getAttribute('src') || video.error) {
            video.muted = true;
            video.src = win.innerWidth < 768 ? video.dataset.videoMobile : video.dataset.videoDesktop;
        }
        videoRequested = true;
        const request = ++videoRequest;
        video.play().then(() => {
            if (request === videoRequest) video.dataset.videoReady = 'true';
        }).catch(() => {
            if (request !== videoRequest) return;
            videoFailed = true;
            video.dataset.videoReady = 'false';
        });
    }

    function sync() {
        if (canAnimate()) requestFrame();
        else {
            cancelFrame();
            targetX = 0;
            targetY = 0;
            if (motionRestriction() === 'reduced') {
                dirty ||= shiftX !== 0 || shiftY !== 0;
                shiftX = 0;
                shiftY = 0;
            }
        }
        if (context && dirty && !disposed && !suspended && !colorsForced && !doc.hidden && visible && width && height) draw();
        syncVideo();
    }

    function renderMotionButton() {
        if (!motionButton) return;
        const restriction = motionRestriction();
        motionButton.disabled = restriction !== null;
        if (restriction === 'reduced') motionButton.textContent = '背景の動き：控えめ';
        else if (restriction === 'paused') motionButton.textContent = 'サイト全体の演出を一時停止中';
        else motionButton.textContent = paused ? '背景の動きを再生' : '背景の動きを停止';
        motionButton.setAttribute('aria-pressed', String(paused || motionButton.disabled));
    }

    function onMotionChange() {
        motionReduced = motion?.matches;
        colorsForced = contrast?.matches;
        sync();
        renderMotionButton();
    }

    function setPaused(value = true) {
        if (disposed) return;
        paused = Boolean(value);
        if (!paused) videoFailed = false;
        try { win.sessionStorage?.setItem(pauseKey, String(paused)); } catch { /* Storage is optional. */ }
        onMotionChange();
    }

    const onToggleClick = () => { if (!motionRestriction()) setPaused(!paused); };
    const onVisibility = () => sync();
    const onPageHide = () => { suspended = true; sync(); };
    const onPageShow = () => { suspended = false; sync(); };
    const onScroll = () => {
        const rect = container.getBoundingClientRect();
        visible = rect.bottom > 0 && rect.top < win.innerHeight && rect.right > 0 && rect.left < win.innerWidth;
        sync();
    };
    const pointerOptions = { capture: true, passive: true };
    viewport?.addEventListener('pointermove', onPointerMove, pointerOptions);
    viewport?.addEventListener('pointerleave', resetPointer, { passive: true });
    viewport?.addEventListener('pointercancel', resetPointer, { passive: true });
    win.addEventListener('blur', resetPointer);
    doc.addEventListener('fullscreenchange', resetPointer);
    doc.addEventListener('visibilitychange', onVisibility);
    win.addEventListener('pagehide', onPageHide);
    win.addEventListener('pageshow', onPageShow);
    motionButton?.addEventListener('click', onToggleClick);
    motion?.addEventListener?.('change', onMotionChange);
    if (!motion?.addEventListener) motion?.addListener?.(onMotionChange);
    contrast?.addEventListener?.('change', onMotionChange);
    if (!contrast?.addEventListener) contrast?.addListener?.(onMotionChange);

    let intersectionObserver;
    if (win.IntersectionObserver) {
        intersectionObserver = new win.IntersectionObserver(entries => {
            visible = entries.some(entry => entry.isIntersecting);
            sync();
        });
        intersectionObserver.observe(container);
    } else {
        win.addEventListener('scroll', onScroll, { passive: true });
    }
    let resizeObserver;
    if (win.ResizeObserver) {
        resizeObserver = new win.ResizeObserver(resize);
        resizeObserver.observe(container);
    } else {
        win.addEventListener('resize', resize);
    }
    const siteMotionObserver = doc.body && win.MutationObserver ? new win.MutationObserver(onMotionChange) : null;
    siteMotionObserver?.observe(doc.body, { attributes: true, attributeFilter: ['data-motion-state'] });
    onScroll();
    resize();
    renderMotionButton();

    return {
        pause: setPaused,
        resume() { setPaused(false); },
        dispose() {
            if (disposed) return;
            disposed = true;
            sync();
            video?.removeAttribute('src');
            video?.load();
            intersectionObserver?.disconnect();
            resizeObserver?.disconnect();
            siteMotionObserver?.disconnect();
            win.removeEventListener('scroll', onScroll);
            win.removeEventListener('resize', resize);
            viewport?.removeEventListener('pointermove', onPointerMove, true);
            viewport?.removeEventListener('pointerleave', resetPointer);
            viewport?.removeEventListener('pointercancel', resetPointer);
            win.removeEventListener('blur', resetPointer);
            doc.removeEventListener('fullscreenchange', resetPointer);
            win.removeEventListener('pagehide', onPageHide);
            win.removeEventListener('pageshow', onPageShow);
            doc.removeEventListener('visibilitychange', onVisibility);
            motionButton?.removeEventListener('click', onToggleClick);
            motion?.removeEventListener?.('change', onMotionChange);
            if (!motion?.removeEventListener) motion?.removeListener?.(onMotionChange);
            contrast?.removeEventListener?.('change', onMotionChange);
            if (!contrast?.removeEventListener) contrast?.removeListener?.(onMotionChange);
            canvas.remove();
        },
    };
}
