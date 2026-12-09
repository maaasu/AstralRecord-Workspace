(() => {
    'use strict';

    const elements = [...document.querySelectorAll('[data-astral-scene]')];
    if (!elements.length) return;

    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
    const forcedColors = window.matchMedia('(forced-colors: active)');
    const controls = [...document.querySelectorAll('[data-motion-toggle]')];
    const frameInterval = 1000 / 30;
    const storageKey = 'astral-motion-paused';
    const pixelBudget = 2_250_000;
    let motionReduced = reducedMotion.matches;
    let colorsForced = forcedColors.matches;
    let paused = false;
    try { paused = sessionStorage.getItem(storageKey) === 'true'; } catch { /* Storage is optional. */ }
    let frame = 0;
    let lastTime = null;
    let elapsed = 0;
    let geometryDirty = true;
    let suspended = false;
    let backgroundCovered = document.body.classList.contains('ar-tree-expanded');
    let pointerX = 0;
    let pointerY = 0;
    let shiftX = 0;
    let shiftY = 0;

    const scenes = new Set();
    const starLayers = [
        { depth: .34, radius: [.55, .9], alpha: .44, driftX: 9, driftY: 6, rate: .21, phase: 1.3 },
        { depth: .62, radius: [.8, 1.22], alpha: .66, driftX: 20, driftY: 13, rate: .25, phase: 2.8 },
        { depth: 1, radius: [1.03, 1.68], alpha: .91, driftX: 34, driftY: 23, rate: .29, phase: .4 },
    ];
    const skyColors = ['180, 208, 235', '142, 219, 221', '255, 227, 175'];
    const paperColors = ['80, 98, 106', '53, 108, 100', '135, 95, 52'];
    // The right-hand patterns keep their bright stars close to the page gutter.
    const constellations = [
        { x: .16, y: .27, phase: -.6, points: [[-.09, .032], [-.047, -.047], [.024, -.068], [.068, -.033], [.054, .031], [.096, .063]], branches: [[0, 1, 2, 3, 4, 1], [4, 5]] },
        { edge: true, y: .25, phase: 1.45, points: [[-.066, .018], [-.037, -.05], [.021, -.037], [.071, -.066], [.105, -.01], [.042, .043]], branches: [[0, 1, 2, 3, 4], [2, 5]] },
        { edge: true, y: .61, phase: 3.05, points: [[-.09, -.032], [-.046, .018], [.011, .004], [.037, -.042], [.074, -.08], [.11, -.071]], branches: [[0, 1, 2, 3, 4, 5], [2, 4]] },
        { x: .14, y: .73, phase: 4.6, points: [[-.095, -.018], [-.052, .042], [.006, .028], [.034, -.044], [.092, -.026], [.03, .077]], branches: [[0, 1, 2, 3, 4], [2, 5]] },
    ];
    const meteorDuration = 1.28;
    const meteorRoutes = [
        { time: 3.4, x: .81, y: .17, dx: -.87, dy: .5 },
        { time: 11.9, x: .12, y: .2, dx: .88, dy: .48 },
        { time: 21.7, x: .89, y: .45, dx: -.97, dy: .25 },
        { time: 29, x: .47, y: .08, dx: -.75, dy: .66 },
    ];

    function mountScene(element) {
        const canvas = element.querySelector('[data-astral-particles]');
        const video = element.querySelector('[data-astral-video]');
        let context = null;
        try { context = canvas?.getContext('2d') ?? null; } catch { /* CSS effects work without canvas. */ }
        const scene = {
            element, canvas, context, video, viewport: element.dataset.astralScene === 'viewport',
            videoRequested: false, videoFailed: false, videoRequest: 0, width: 0, height: 0, ratio: 0,
            visible: false, particles: [], orbitShift: '',
            palette: document.body.classList.contains('ar-admin') ? paperColors : skyColors,
        };
        scenes.add(scene);
        video?.addEventListener('playing', () => {
            if (canRender() && scene.visible && !scene.videoFailed) video.dataset.videoReady = 'true';
            else syncVideo(scene);
        });
        video?.addEventListener('error', () => {
            scene.videoFailed = true;
            scene.videoRequested = false;
            video.dataset.videoReady = 'false';
        });
    }

    const motionLimited = () => motionReduced || colorsForced;
    const canMove = () => !paused && !motionLimited() && !document.hidden && !suspended;
    const canRender = () => canMove() && !backgroundCovered;
    const stopFrame = () => {
        if (frame) window.cancelAnimationFrame(frame);
        frame = 0;
        lastTime = null;
    };

    const pointerMoving = () => shiftX !== pointerX || shiftY !== pointerY;

    function clearPointer() {
        pointerX = 0;
        pointerY = 0;
        if (pointerMoving()) requestFrame();
    }

    function movePointer(event) {
        if (event.pointerType !== 'mouse' || !canRender() || !document.hasFocus()) return;
        const { clientX, clientY } = event;
        if (clientX < 0 || clientX >= window.innerWidth || clientY < 0 || clientY >= window.innerHeight) {
            clearPointer();
            return;
        }
        pointerX = clientX * 2 / window.innerWidth - 1;
        pointerY = clientY * 2 / window.innerHeight - 1;
        if (pointerMoving()) requestFrame();
    }

    function followPointer(delta) {
        if (!delta || !pointerMoving()) return;
        const follow = 1 - Math.exp(-delta / 120);
        const dx = pointerX - shiftX;
        const dy = pointerY - shiftY;
        shiftX = Math.abs(dx) < .004 ? pointerX : shiftX + dx * follow;
        shiftY = Math.abs(dy) < .004 ? pointerY : shiftY + dy * follow;
    }

    function syncVideo(scene) {
        const video = scene.video;
        if (!video) return;
        if (!canRender() || !scene.visible) {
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
                && !colorsForced && (scene.viewport || (rect.bottom > 0 && rect.top < window.innerHeight));
            if (!scene.viewport) {
                scene.element.dataset.sceneVisible = String(scene.visible);
                const progress = Math.max(0, Math.min(1, -rect.top / Math.max(1, rect.height)));
                scene.element.style.setProperty('--ar-scene-shift', canRender() ? `${(progress * 65).toFixed(1)}px` : '0px');
            }
            syncVideo(scene);
            if (!scene.context) return;
            const ratio = Math.min(window.devicePixelRatio || 1, 1.5, Math.sqrt(pixelBudget / Math.max(1, rect.width * rect.height)));
            if (scene.width === rect.width && scene.height === rect.height && scene.ratio === ratio) return;

            scene.width = rect.width;
            scene.height = rect.height;
            scene.ratio = ratio;
            scene.canvas.width = Math.floor(rect.width * ratio);
            scene.canvas.height = Math.floor(rect.height * ratio);
            scene.context.setTransform(ratio, 0, 0, ratio, 0, 0);
            if (scene.viewport) {
                scene.particles = createSky(scene);
                return;
            }

            const count = rect.width < 768 ? 42 : 96;
            scene.particles = Array.from({ length: count }, (_, index) => ({
                x: ((index * 73 + 17) % 101) / 101,
                y: ((index * 47 + 31) % 103) / 103,
                speed: 16 + (index % 7) * 5,
                size: index % 6 === 0 ? 3 : 1.3,
                color: index % 3 === 0 ? '137, 246, 225' : '255, 231, 166',
                phase: index * 1.7,
            }));
        });
        geometryDirty = false;
    }

    function createSky(scene) {
        const count = Math.min(318, Math.max(82, Math.round(scene.width * scene.height / 4800)));
        let seed = 42751;
        const random = () => {
            seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
            return seed / 4294967296;
        };
        const layers = starLayers.map(layer => ({
            ...layer,
            colors: scene.palette.map(color => ({ color: `rgba(${color}, ${layer.alpha})`, stars: [] })),
        }));
        for (let index = 0; index < count; index++) {
            const x = random();
            // A loose, curved diagonal band collects some of the stars.
            const band = .79 - .62 * x + .06 * Math.sin(x * 6);
            const y = random() < .45 ? band + (random() + random() + random() - 1.5) * .28 : random();
            const distance = random();
            const tint = random();
            const layer = layers[distance < .64 ? 0 : distance < .91 ? 1 : 2];
            const group = layer.colors[tint < .59 ? 0 : tint < .81 ? 1 : 2];
            group.stars.push({
                x: x * scene.width,
                y: Math.max(0, Math.min(1, y)) * scene.height,
                radius: layer.radius[0] + random() * (layer.radius[1] - layer.radius[0]),
            });
        }
        return layers;
    }

    function drawConstellations(scene, ox, oy) {
        const { context, width, height, palette } = scene;
        const scale = Math.min(width * .65, height);
        const edgeInset = Math.min(width * .15, 18 + Math.max(0, width - 800) * .12);
        context.lineWidth = .8;
        context.strokeStyle = `rgba(${palette[2]}, .42)`;
        const starColor = `rgba(${palette[0]}, .85)`;
        const rayColor = `rgba(${palette[2]}, .63)`;
        for (const figure of constellations) {
            const [brightX, brightY] = figure.points[2];
            const phase = elapsed * .32 + figure.phase;
            const scaleX = figure.edge ? -scale : scale;
            const anchorX = figure.edge ? width - edgeInset - brightX * scaleX : figure.x * width;
            const centerX = anchorX + ox + Math.sin(phase) * (figure.edge ? 8 : 31);
            const centerY = figure.y * height + oy + Math.cos(phase) * (figure.edge ? 30 : 23);
            context.beginPath();
            for (const branch of figure.branches) {
                const [x, y] = figure.points[branch[0]];
                context.moveTo(centerX + x * scaleX, centerY + y * scale);
                for (let index = 1; index < branch.length; index++) {
                    const [endX, endY] = figure.points[branch[index]];
                    context.lineTo(centerX + endX * scaleX, centerY + endY * scale);
                }
            }
            context.stroke();

            const rayX = centerX + brightX * scaleX;
            const rayY = centerY + brightY * scale;
            context.fillStyle = rayColor;
            context.fillRect(rayX - 3.5, rayY - .35, 7, .7);
            context.fillRect(rayX - .35, rayY - 3.5, .7, 7);
            context.fillStyle = starColor;
            context.beginPath();
            figure.points.forEach(([x, y], index) => {
                const radius = index === 2 ? 1.8 : 1.22;
                const px = centerX + x * scaleX;
                const py = centerY + y * scale;
                context.moveTo(px + radius, py);
                context.arc(px, py, radius, 0, Math.PI * 2);
            });
            context.fill();
        }
    }

    function drawMeteor(scene, route) {
        const { context, width, height, palette } = scene;
        const progress = (elapsed % 37 - route.time) / meteorDuration;
        const intensity = Math.min(1, progress * 6) * (1 - progress ** 2);
        const size = Math.min(width, height);
        const distance = Math.min(520, size * .67) * progress;
        const tail = Math.min(distance, Math.min(205, size * .34)) * (1 - .38 * progress);
        const x = route.x * width + route.dx * distance;
        const y = route.y * height + route.dy * distance;
        if (tail < 1) return;
        const tailX = x - route.dx * tail;
        const tailY = y - route.dy * tail;
        const gradient = context.createLinearGradient(tailX, tailY, x, y);
        gradient.addColorStop(0, `rgba(${palette[1]}, 0)`);
        gradient.addColorStop(.68, `rgba(${palette[1]}, ${intensity * .36})`);
        gradient.addColorStop(1, `rgba(${palette[2]}, ${intensity * .91})`);
        context.strokeStyle = gradient;
        context.lineWidth = 1;
        context.beginPath();
        context.moveTo(tailX, tailY);
        context.lineTo(x, y);
        context.stroke();
        context.fillStyle = `rgba(${palette[2]}, ${intensity})`;
        context.beginPath();
        context.arc(x, y, 1.35, 0, Math.PI * 2);
        context.fill();
    }

    function shiftOrbit(scene) {
        const x = shiftX * Math.min(21, Math.max(7, window.innerWidth * .014));
        const y = x * .85 + shiftY * Math.min(16, Math.max(7, window.innerHeight * .016));
        const orbitShift = `${x.toFixed(2)}px ${y.toFixed(2)}px`;
        if (scene.orbitShift !== orbitShift) {
            scene.element.style.setProperty('--ar-sky-shift', orbitShift);
            scene.orbitShift = orbitShift;
        }
    }

    function drawViewport(scene, meteor) {
        const { context, width, height } = scene;
        const parallaxX = shiftX * Math.min(33, Math.max(10, width * .023));
        const parallaxY = shiftY * Math.min(22, Math.max(8, height * .02));
        context.clearRect(0, 0, width, height);
        drawConstellations(scene, parallaxX * .92, parallaxY * .92);
        for (const layer of scene.particles) {
            const phase = elapsed * layer.rate + layer.phase;
            const ox = parallaxX * layer.depth + Math.sin(phase) * layer.driftX;
            const oy = parallaxY * layer.depth + Math.cos(phase) * layer.driftY;
            for (const group of layer.colors) {
                context.fillStyle = group.color;
                context.beginPath();
                for (const star of group.stars) {
                    const x = star.x + ox;
                    const y = star.y + oy;
                    context.moveTo(x + star.radius, y);
                    context.arc(x, y, star.radius, 0, Math.PI * 2);
                }
                context.fill();
            }
        }
        if (meteor) drawMeteor(scene, meteor);
    }

    function drawParticles(scene) {
        const { context, width, height } = scene;
        context.clearRect(0, 0, width, height);
        const span = height + 40;
        scene.particles.forEach(particle => {
            const x = particle.x * width + Math.sin(elapsed * .25 + particle.phase) * 28;
            const y = ((particle.y * span - elapsed * particle.speed) % span + span) % span - 20;
            const alpha = .35 + (Math.sin(elapsed * .8 + particle.phase) + 1) * .25;
            context.fillStyle = `rgba(${particle.color}, ${alpha.toFixed(2)})`;
            context.beginPath();
            context.arc(x, y, particle.size, 0, Math.PI * 2);
            context.fill();
            if (particle.size > 2) {
                context.fillStyle = `rgba(255, 238, 193, ${(alpha * .5).toFixed(2)})`;
                context.fillRect(x - 7, y - .5, 14, 1);
                context.fillRect(x - .5, y - 7, 1, 14);
            }
        });
    }

    const hasCanvas = scene => scene.visible && scene.context && scene.canvas.width > 0 && scene.canvas.height > 0;

    function tick(now) {
        frame = 0;
        if (!canRender()) return;
        if (geometryDirty) updateGeometry();
        const activeScenes = [...scenes].filter(scene => scene.visible);
        const visible = activeScenes.filter(hasCanvas);
        const orbitScene = activeScenes.find(scene => scene.viewport);
        if (!visible.length && !(orbitScene && pointerMoving())) { lastTime = null; return; }
        // Cap rendering at 30 fps and prevent jumps after tab restoration.
        if (lastTime === null || now - lastTime >= frameInterval) {
            const delta = lastTime === null ? 0 : Math.min(now - lastTime, 80);
            elapsed += delta / 1000;
            lastTime = now;
            followPointer(delta);
            if (orbitScene) shiftOrbit(orbitScene);
            const time = elapsed % 37;
            const meteor = meteorRoutes.find(route => time >= route.time && time < route.time + meteorDuration);
            for (const scene of visible) {
                if (!scene.viewport) drawParticles(scene);
                else drawViewport(scene, meteor);
            }
        }
        if (visible.length || (orbitScene && pointerMoving())) requestFrame();
        else lastTime = null;
    }

    function requestFrame() {
        if (canRender() && !frame) frame = window.requestAnimationFrame(tick);
    }

    function refreshGeometry() {
        geometryDirty = true;
        requestFrame();
    }

    function drawStaticSky() {
        if (backgroundCovered) return;
        updateGeometry();
        for (const scene of scenes) {
            if (scene.viewport && hasCanvas(scene)) drawViewport(scene);
        }
    }

    function updateState() {
        // Read media queries during state changes so Chrome can deliver its change events.
        motionReduced = reducedMotion.matches;
        colorsForced = forcedColors.matches;
        const limited = motionLimited();
        const state = limited ? 'reduced' : canMove() ? 'running' : 'paused';
        document.body.dataset.motionState = state;
        controls.forEach(button => {
            button.hidden = false;
            button.disabled = limited;
            const label = button.querySelector('[data-motion-label]');
            if (label) {
                label.textContent = limited ? '動きを控えて表示中' : paused ? '演出を再生' : '演出を一時停止';
                button.title = label.textContent;
            }
        });
        if (!canMove()) {
            clearPointer();
            // Retain the last rendered position while paused, including without Canvas 2D.
            if (limited) {
                shiftX = 0;
                shiftY = 0;
            }
            scenes.forEach(scene => {
                if (scene.viewport) shiftOrbit(scene);
            });
            stopFrame();
            scenes.forEach(syncVideo);
            if (!document.hidden && !suspended) drawStaticSky();
            return;
        }
        refreshGeometry();
    }

    function syncBackgroundCoverage() {
        const covered = document.body.classList.contains('ar-tree-expanded');
        if (covered === backgroundCovered) return;
        backgroundCovered = covered;
        if (covered) {
            clearPointer();
            stopFrame();
            scenes.forEach(syncVideo);
        } else if (canMove()) {
            refreshGeometry();
        } else if (!document.hidden && !suspended) {
            drawStaticSky();
        }
    }

    controls.forEach(button => button.addEventListener('click', () => {
        if (motionLimited()) return;
        paused = !paused;
        if (!paused) scenes.forEach(scene => { scene.videoFailed = false; });
        try { sessionStorage.setItem(storageKey, String(paused)); } catch { /* Storage is optional. */ }
        updateState();
    }));

    const pointerOptions = { capture: true, passive: true };
    window.addEventListener('pointermove', movePointer, pointerOptions);
    window.addEventListener('pointerout', event => {
        if (event.pointerType === 'mouse' && !event.relatedTarget) clearPointer();
    }, pointerOptions);
    window.addEventListener('pointercancel', event => {
        if (event.pointerType === 'mouse') clearPointer();
    }, pointerOptions);
    window.addEventListener('blur', clearPointer);
    document.addEventListener('fullscreenchange', clearPointer);
    window.addEventListener('scroll', refreshGeometry, { capture: true, passive: true });
    window.addEventListener('resize', () => {
        if (canMove()) refreshGeometry();
        else if (!document.hidden && !suspended) drawStaticSky();
    }, { passive: true });
    forcedColors.addEventListener('change', updateState);
    document.addEventListener('visibilitychange', updateState);
    reducedMotion.addEventListener('change', updateState);
    window.addEventListener('pagehide', () => { suspended = true; updateState(); });
    window.addEventListener('pageshow', () => { suspended = false; updateState(); });
    // The viewport stays mounted while the hub replaces its page-specific scenes.
    document.addEventListener('playerhub:dispose', event => {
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
    // Both native and CSS skill tree fullscreen use the body's expanded class.
    if (window.MutationObserver) {
        new window.MutationObserver(syncBackgroundCoverage).observe(document.body, { attributes: true, attributeFilter: ['class'] });
    }
    elements.forEach(mountScene);
    updateGeometry();
    document.body.classList.add('ar-motion-ready');
    updateState();
})();
