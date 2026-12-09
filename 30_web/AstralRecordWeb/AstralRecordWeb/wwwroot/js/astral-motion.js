(() => {
    'use strict';

    const elements = [...document.querySelectorAll('[data-astral-scene]')];
    if (!elements.length) return;

    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
    const forcedColors = window.matchMedia('(forced-colors: active)');
    const controls = [...document.querySelectorAll('[data-motion-toggle]')];
    const cursorGlow = document.querySelector('[data-astral-cursor]');
    const cursorLayer = cursorGlow?.parentElement;
    const orbit = document.querySelector('.ar-cosmos__arc');
    const attractionRadius = 165;
    const frameInterval = 1000 / 30;
    const storageKey = 'astral-motion-paused';
    const pixelBudget = 2_250_000;
    let motionReduced = reducedMotion.matches;
    let colorsForced = forcedColors.matches;
    let paused = false;
    try { paused = sessionStorage.getItem(storageKey) === 'true'; } catch { /* Storage is optional. */ }
    let frame = 0;
    let lastTime = 0;
    let elapsed = 0;
    let geometryDirty = true;
    let suspended = false;
    let pointer = null;
    let cursorPosition = null;
    let cursorMap = null;
    let cursorMapMotion = null;
    let cursorTargetDirty = false;

    const scenes = new Set();

    function mountScene(element) {
        const canvas = element.querySelector('[data-astral-particles]');
        const video = element.querySelector('[data-astral-video]');
        let context = null;
        try { context = canvas?.getContext('2d') ?? null; } catch { /* CSS effects work without canvas. */ }
        const scene = {
            element, canvas, context, video, viewport: element.dataset.astralScene === 'viewport',
            videoRequested: false, videoFailed: false, videoRequest: 0, width: 0, height: 0, visible: false, particles: [],
        };
        scenes.add(scene);
        video?.addEventListener('playing', () => {
            if (canMove() && scene.visible && !scene.videoFailed) video.dataset.videoReady = 'true';
            else syncVideo(scene);
        });
        video?.addEventListener('error', () => {
            scene.videoFailed = true;
            scene.videoRequested = false;
            video.dataset.videoReady = 'false';
        });
    }

    const canMove = () => !paused && !motionReduced && !document.hidden && !suspended;
    const stopFrame = () => {
        if (frame) window.cancelAnimationFrame(frame);
        frame = 0;
        lastTime = 0;
    };

    function clearCursor() {
        if (!cursorPosition) return;
        cursorPosition = null;
        cursorGlow.hidden = true;
        cursorMap?.style.removeProperty('--ar-tree-star-shift');
        if (orbit) orbit.style.translate = '';
    }

    function clearPointer() {
        pointer = null;
        cursorTargetDirty = false;
        clearCursor();
    }

    function placeCursorLayer(host, map = null) {
        if (cursorLayer.parentElement === host) return;
        cursorMap?.style.removeProperty('--ar-tree-star-shift');
        cursorMap = map;
        cursorMapMotion = map?.closest('.ar-tree-sanctum')?.querySelector('[data-tree-motion]');
        host.append(cursorLayer);
    }

    function movePointer(event) {
        if (event.pointerType !== 'mouse' || !canMove() || colorsForced || !document.hasFocus()) return;
        const { clientX: x, clientY: y } = event;
        if (x < 0 || x >= window.innerWidth || y < 0 || y >= window.innerHeight) {
            clearPointer();
            return;
        }
        pointer = { x, y };
        cursorTargetDirty = true;
        requestFrame();
    }

    function cursorNeedsDraw() {
        return pointer && (cursorTargetDirty || (cursorPosition && (cursorPosition.x !== pointer.x || cursorPosition.y !== pointer.y)));
    }

    function updateCursor(delta) {
        if (!cursorNeedsDraw()) return;
        if (cursorTargetDirty) {
            const hit = document.elementFromPoint(pointer.x, pointer.y);
            const map = hit?.closest('.ar-tree-viewport')?.querySelector('[data-tree-stars]');
            const home = hit?.closest('.ar-home-stage')?.querySelector('.ar-home-stage__viewport');
            placeCursorLayer(map ?? home ?? document.body, map);
            cursorTargetDirty = false;
        }
        if (cursorMapMotion?.getAttribute('aria-pressed') === 'true') {
            clearCursor();
            return;
        }
        if (!cursorPosition) {
            cursorPosition = { ...pointer };
            cursorGlow.hidden = false;
        } else {
            const follow = 1 - Math.exp(-delta / 45);
            const dx = pointer.x - cursorPosition.x;
            const dy = pointer.y - cursorPosition.y;
            cursorPosition.x = Math.abs(dx) < .5 ? pointer.x : cursorPosition.x + dx * follow;
            cursorPosition.y = Math.abs(dy) < .5 ? pointer.y : cursorPosition.y + dy * follow;
        }
        const host = cursorLayer.parentElement;
        const bounds = host === document.body ? null : host.getBoundingClientRect();
        const x = cursorPosition.x - (bounds?.left ?? 0);
        const y = cursorPosition.y - (bounds?.top ?? 0);
        cursorGlow.style.transform = `translate3d(${x.toFixed(2)}px, ${y.toFixed(2)}px, 0)`;
        if (cursorMap) {
            const shiftX = pointerShift(x, bounds.width, 24);
            const shiftY = pointerShift(y, bounds.height, 18);
            cursorMap.style.setProperty('--ar-tree-star-shift', `${shiftX}px ${shiftY}px`);
        }
        if (orbit) {
            const shiftX = pointerShift(cursorPosition.x, window.innerWidth, 66);
            const shiftY = pointerShift(cursorPosition.y, window.innerHeight, 44);
            orbit.style.translate = `${shiftX}px ${shiftY}px`;
        }
    }

    function pointerShift(position, size, range) {
        const progress = Math.min(1, Math.max(0, position / Math.max(1, size)));
        return ((progress - .5) * range).toFixed(2);
    }

    function syncVideo(scene) {
        const video = scene.video;
        if (!video) return;
        if (!canMove() || !scene.visible) {
            if (scene.videoRequested) {
                scene.videoRequest++;
                scene.videoRequested = false;
            }
            if (!video.paused) video.pause();
            return;
        }
        if (scene.videoRequested || scene.videoFailed) return;
        // No source is attached until the scene is visible and motion is allowed.
        if (!video.getAttribute('src') || video.error) {
            video.muted = true;
            video.src = window.innerWidth < 768 ? video.dataset.videoMobile : video.dataset.videoDesktop;
        }
        scene.videoRequested = true;
        const request = ++scene.videoRequest;
        const failed = () => {
            if (request !== scene.videoRequest) return;
            scene.videoRequested = false;
            scene.videoFailed = true;
            video.dataset.videoReady = 'false';
        };
        try { Promise.resolve(video.play()).catch(failed); } catch { failed(); }
    }

    function updateGeometry() {
        scenes.forEach(scene => {
            const rect = scene.element.getBoundingClientRect();
            scene.visible = rect.width > 0 && rect.height > 0
                && (scene.viewport ? !colorsForced : rect.bottom > 0 && rect.top < window.innerHeight);
            if (!scene.viewport) {
                scene.element.dataset.sceneVisible = String(scene.visible);
                const progress = Math.max(0, Math.min(1, -rect.top / Math.max(1, rect.height)));
                scene.element.style.setProperty('--ar-scene-shift', `${(progress * 65).toFixed(1)}px`);
            }
            syncVideo(scene);
            if (!scene.context || (scene.width === rect.width && scene.height === rect.height)) return;

            scene.width = rect.width;
            scene.height = rect.height;
            const ratio = Math.min(window.devicePixelRatio || 1, 1.5, Math.sqrt(pixelBudget / Math.max(1, rect.width * rect.height)));
            scene.canvas.width = Math.floor(rect.width * ratio);
            scene.canvas.height = Math.floor(rect.height * ratio);
            scene.context.setTransform(ratio, 0, 0, ratio, 0, 0);
            const count = scene.viewport ? (rect.width < 768 ? 32 : 72) : (rect.width < 768 ? 42 : 96);
            const cool = scene.viewport ? '137, 218, 246' : '137, 246, 225';
            scene.particles = Array.from({ length: count }, (_, index) => ({
                x: ((index * 73 + 17) % 101) / 101,
                y: ((index * 47 + 31) % 103) / 103,
                speed: scene.viewport ? 2 + (index % 7) * .7 : 16 + (index % 7) * 5,
                size: scene.viewport ? (index % 7 === 0 ? 1.65 : .8) : (index % 6 === 0 ? 3 : 1.3),
                color: index % 3 === 0 ? cool : '255, 231, 166',
                phase: index * 1.7,
            }));
        });
        geometryDirty = false;
    }

    function draw(scene) {
        const context = scene.context;
        if (!context || !scene.width || !scene.height) return;
        context.clearRect(0, 0, scene.width, scene.height);
        const drift = scene.viewport ? 10 : 28;
        const pulse = scene.viewport ? .35 : .8;
        const cursor = scene.viewport ? cursorPosition : null;
        const span = scene.height + 40;
        scene.particles.forEach(particle => {
            let x = particle.x * scene.width + Math.sin(elapsed * .25 + particle.phase) * drift;
            let y = ((particle.y * span - elapsed * particle.speed) % span + span) % span - 20;
            let pull = 0;
            if (cursor) {
                const dx = cursor.x - x;
                const dy = cursor.y - y;
                const proximity = Math.max(0, 1 - Math.hypot(dx, dy) / attractionRadius);
                pull = proximity * proximity;
                x += dx * pull * .85;
                y += dy * pull * .85;
            }
            const alpha = Math.min(1, .35 + (Math.sin(elapsed * pulse + particle.phase) + 1) * .25 + pull * .5);
            context.fillStyle = `rgba(${particle.color}, ${alpha.toFixed(2)})`;
            context.beginPath();
            context.arc(x, y, particle.size + pull * 2, 0, Math.PI * 2);
            context.fill();
            if (particle.size > 2) {
                context.fillStyle = `rgba(255, 238, 193, ${(alpha * .5).toFixed(2)})`;
                context.fillRect(x - 7, y - .5, 14, 1);
                context.fillRect(x - .5, y - 7, 1, 14);
            }
        });
    }

    function tick(now) {
        frame = 0;
        if (!canMove()) return;
        if (cursorMap && !cursorMap.isConnected) {
            placeCursorLayer(document.body);
            cursorTargetDirty = true;
        }
        if (geometryDirty) updateGeometry();
        const visible = [...scenes].filter(scene => scene.visible && scene.context && scene.canvas.width > 0 && scene.canvas.height > 0);
        if (!visible.length && !cursorNeedsDraw()) { lastTime = 0; return; }
        // Cap rendering at 30 fps and prevent jumps after tab restoration.
        if (!lastTime || now - lastTime >= frameInterval) {
            const delta = lastTime ? Math.min(now - lastTime, 80) : 0;
            elapsed += delta / 1000;
            lastTime = now;
            updateCursor(delta || frameInterval);
            visible.forEach(draw);
        }
        if (visible.length || cursorNeedsDraw()) frame = window.requestAnimationFrame(tick);
        else lastTime = 0;
    }

    function requestFrame() {
        if (canMove() && !frame) frame = window.requestAnimationFrame(tick);
    }

    function refreshGeometry() {
        geometryDirty = true;
        cursorTargetDirty = !!pointer;
        requestFrame();
    }

    function updateState() {
        // Sample the live query on state changes so a frame cannot consume a pending change notification.
        motionReduced = reducedMotion.matches;
        const state = motionReduced ? 'reduced' : canMove() ? 'running' : 'paused';
        document.body.dataset.motionState = state;
        controls.forEach(button => {
            button.hidden = false;
            button.disabled = motionReduced;
            const label = button.querySelector('[data-motion-label]');
            if (label) {
                label.textContent = motionReduced ? '動きを控えて表示中' : paused ? '演出を再生' : '演出を一時停止';
                button.title = label.textContent;
            }
        });
        if (!canMove()) {
            clearPointer();
            stopFrame();
            scenes.forEach(syncVideo);
            if (motionReduced) scenes.forEach(scene => {
                scene.element.style.setProperty('--ar-scene-shift', '0px');
            });
            return;
        }
        refreshGeometry();
    }

    controls.forEach(button => button.addEventListener('click', () => {
        if (motionReduced) return;
        paused = !paused;
        if (!paused) scenes.forEach(scene => { scene.videoFailed = false; });
        try { sessionStorage.setItem(storageKey, String(paused)); } catch { /* Storage is optional. */ }
        updateState();
    }));

    if (cursorGlow) {
        const pointerOptions = { capture: true, passive: true };
        window.addEventListener('pointermove', movePointer, pointerOptions);
        window.addEventListener('pointerout', event => {
            if (event.pointerType === 'mouse' && !event.relatedTarget) clearPointer();
        }, pointerOptions);
        window.addEventListener('pointercancel', event => {
            if (event.pointerType === 'mouse') clearPointer();
        }, pointerOptions);
        window.addEventListener('pointerdown', event => {
            if (event.pointerType !== 'mouse') clearPointer();
        }, pointerOptions);
        window.addEventListener('blur', clearPointer);
        document.addEventListener('click', event => {
            if (!cursorMapMotion?.contains(event.target)) return;
            clearCursor();
            refreshGeometry();
        }, pointerOptions);
        document.addEventListener('fullscreenchange', () => {
            clearPointer();
            placeCursorLayer(document.body);
            refreshGeometry();
        });
    }
    window.addEventListener('scroll', refreshGeometry, { capture: true, passive: true });
    window.addEventListener('resize', () => {
        clearPointer();
        refreshGeometry();
    }, { passive: true });
    forcedColors.addEventListener('change', () => {
        colorsForced = forcedColors.matches;
        if (colorsForced) clearPointer();
        refreshGeometry();
    });
    document.addEventListener('visibilitychange', updateState);
    reducedMotion.addEventListener('change', updateState);
    window.addEventListener('pagehide', () => { suspended = true; updateState(); });
    window.addEventListener('pageshow', () => { suspended = false; updateState(); });
    // The viewport stays mounted while the hub replaces its page-specific scenes.
    document.addEventListener('playerhub:dispose', event => {
        if (cursorMap && event.target.contains(cursorMap)) {
            clearPointer();
            placeCursorLayer(document.body);
        }
        scenes.forEach(scene => {
            if (!event.target.contains(scene.element)) return;
            scene.visible = false;
            syncVideo(scene);
            scenes.delete(scene);
        });
    }, true);
    document.addEventListener('playerhub:ready', event => {
        event.target.querySelectorAll('[data-astral-scene]').forEach(mountScene);
        refreshGeometry();
    });
    elements.forEach(mountScene);
    updateGeometry();
    document.body.classList.add('ar-motion-ready');
    updateState();
})();
