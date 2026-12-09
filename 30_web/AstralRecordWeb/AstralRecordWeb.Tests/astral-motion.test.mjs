import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { setImmediate as nextTurn } from 'node:timers/promises';

const source = readFileSync(new URL('../AstralRecordWeb/wwwroot/js/astral-motion.js', import.meta.url), 'utf8');

function harness({ reduced = false, forcedColors = false, savedPause = false, canvasAvailable = true, storageAvailable = true, viewport = false, paper = false, width = 1200, height = 800, pixelRatio = 3, playResult = () => Promise.resolve() } = {}) {
    const events = () => {
        const listeners = new Map();
        return {
            addEventListener(name, callback) {
                if (!listeners.has(name)) listeners.set(name, []);
                listeners.get(name).push(callback);
            },
            emit(name, event) { for (const callback of listeners.get(name) ?? []) callback(event); },
        };
    };
    const frames = new Map();
    const arcs = [];
    const strokes = [];
    const marks = [];
    const propertyWrites = [];
    let nextFrame = 0, draws = 0;
    let onClassChange;
    const media = { ...events(), matches: reduced };
    const contrast = { ...events(), matches: forcedColors };
    const context = {
        setTransform() {},
        clearRect() { draws++; arcs.length = 0; strokes.length = 0; marks.length = 0; },
        beginPath() { this.points = []; },
        moveTo(x, y) { this.points.push([x, y]); },
        lineTo(x, y) { this.points.push([x, y]); },
        stroke() {
            const { points, stops } = this.strokeStyle;
            const color = stops ? { points, stops } : this.strokeStyle;
            strokes.push({ points: this.points, color, width: this.lineWidth });
        },
        createLinearGradient(...points) {
            const stops = [];
            return { points, stops, addColorStop: (...stop) => stops.push(stop) };
        },
        arc(x, y, radius) { arcs.push({ x, y, radius, color: this.fillStyle }); },
        fill() {},
        fillRect(...points) { marks.push({ points, color: this.fillStyle }); },
    };
    const canvas = { getContext() { if (!canvasAvailable) throw new Error('Canvas unavailable'); return context; } };
    const video = {
        ...events(), dataset: { videoDesktop: '/media/desktop.mp4', videoMobile: '/media/mobile.mp4' },
        _src: '', muted: false, paused: true, playCalls: 0, sourceWrites: 0, error: null,
        get src() { return this._src; },
        set src(value) { this._src = value; this.sourceWrites++; this.error = null; },
        getAttribute() { return this.src; },
        play() { this.playCalls++; this.paused = false; return playResult(); },
        pause() { this.paused = true; },
    };
    const rect = { top: 0, bottom: height, width, height };
    const properties = new Map();
    const scene = {
        dataset: viewport ? { astralScene: 'viewport' } : {},
        style: {
            setProperty(key, value) {
                properties.set(key, value);
                propertyWrites.push([key, value]);
            },
        },
        getBoundingClientRect: () => viewport && contrast.matches ? { top: 0, bottom: 0, width: 0, height: 0 } : rect,
        querySelector: selector => selector === '[data-astral-video]' ? (viewport ? null : video) : canvas,
    };
    const label = { textContent: '' };
    const button = { ...events(), hidden: true, disabled: false, querySelector: () => label };
    const bodyClasses = new Set(paper ? ['ar-admin'] : []);
    const body = { dataset: {}, classList: { add: name => bodyClasses.add(name), contains: name => bodyClasses.has(name) } };
    const document = {
        ...events(), body, hidden: false, focused: true,
        hasFocus() { return this.focused; },
        querySelectorAll: selector => selector === '[data-astral-scene]' ? [scene] : selector === '[data-motion-toggle]' ? [button] : [],
    };
    const window = {
        ...events(), innerHeight: height, innerWidth: width, devicePixelRatio: pixelRatio,
        matchMedia: query => query === '(forced-colors: active)' ? contrast : media,
        requestAnimationFrame(callback) { frames.set(++nextFrame, callback); return nextFrame; },
        cancelAnimationFrame: id => frames.delete(id),
        MutationObserver: class {
            constructor(callback) { this.callback = callback; }
            observe(target, options) {
                if (target === body && options.attributes && options.attributeFilter?.includes('class')) onClassChange = this.callback;
            }
        },
    };
    const storage = new Map([['astral-motion-paused', String(savedPause)]]);
    const sessionStorage = {
        getItem(key) { if (!storageAvailable) throw new Error('Storage blocked'); return storage.get(key); },
        setItem(key, value) { if (!storageAvailable) throw new Error('Storage blocked'); storage.set(key, value); },
    };
    runInNewContext(source, { document, window, sessionStorage });
    return {
        window, document, media, contrast, button, label, body, scene, rect, frames, storage, canvas, video, properties,
        arcs, strokes, marks, propertyWrites,
        move(clientX, clientY, extra = {}) {
            window.emit('pointermove', { pointerType: 'mouse', clientX, clientY, ...extra });
        },
        expandTree(expanded) {
            if (expanded) bodyClasses.add('ar-tree-expanded');
            else bodyClasses.delete('ar-tree-expanded');
            onClassChange?.();
        },
        get draws() { return draws; },
        step(now) { const callbacks = [...frames.values()]; frames.clear(); callbacks.forEach(callback => callback(now)); },
    };
}

test('the desktop and mobile skies contain distinct star layers and fine constellation lines', () => {
    const desktop = harness({ viewport: true, width: 1440, height: 900 });
    desktop.step(100);
    assert.ok(desktop.arcs.length >= 200 && desktop.arcs.length <= 350);
    assert.ok(new Set(desktop.arcs.map(star => star.color)).size >= 6);
    assert.ok(Math.min(...desktop.arcs.map(star => star.radius)) < .7);
    assert.ok(Math.max(...desktop.arcs.map(star => star.radius)) > 1.5);
    assert.equal(desktop.strokes.length, 4);
    assert.equal(desktop.marks.length, 8, 'only the four representative stars have rays');
    for (const { points: [x, y, width, height] } of desktop.marks) {
        assert.ok(desktop.arcs.some(star => star.radius === 1.8
            && Math.abs(x + width / 2 - star.x) < .001 && Math.abs(y + height / 2 - star.y) < .001));
    }
    assert.ok(desktop.strokes.every(stroke => stroke.width < 1 && stroke.points.length >= 6));
    const band = desktop.arcs.filter(star => {
        const x = star.x / 1440;
        return Math.abs(star.y / 900 - (.79 - .62 * x + .06 * Math.sin(x * 6))) < .16;
    });
    assert.ok(band.length > desktop.arcs.length / 2);

    const mobile = harness({ viewport: true, width: 390, height: 844 });
    mobile.step(100);
    assert.ok(mobile.arcs.length > 70 && mobile.arcs.length < desktop.arcs.length);
    const mobileAnchors = mobile.arcs.filter(star => star.radius === 1.8);
    assert.equal(mobileAnchors.length, 4);
    assert.ok(mobileAnchors.every(({ x, y }) => x > 4 && x < 386 && y > 4 && y < 840));
    assert.ok(mobile.strokes.every(stroke => stroke.points.some(([x, y]) => x >= 0 && x <= 390 && y >= 0 && y <= 844)));

    const admin = harness({ viewport: true, paper: true });
    admin.step(100);
    assert.ok(admin.arcs.some(star => star.color.startsWith('rgba(80, 98, 106')));
    assert.ok(admin.strokes.every(stroke => stroke.color.startsWith('rgba(135, 95, 52')));
});

const separation = (star, previous) => Math.hypot(star.x - previous.x, star.y - previous.y);

test('the stars drift at different speeds and the narrow gutter keeps a moving constellation visible', () => {
    const width = 720;
    const h = harness({ viewport: true, width, height: 800 });
    h.step(100);
    let previousStars = h.arcs.slice();
    let previousLines = h.strokes.slice(0, 4);

    for (let start = 100; start < 6100; start += 2000) {
        for (let time = start + 50; time <= start + 2000; time += 50) {
            const lastStars = h.arcs.slice(0, previousStars.length);
            h.step(time);
            assert.ok(lastStars.every((star, index) => separation(h.arcs[index], star) < .6));
        }

        const foreground = previousStars.findIndex(star => star.color.endsWith(', 0.91)'));
        const background = previousStars.findIndex(star => star.color.endsWith(', 0.44)'));
        const nearTravel = separation(h.arcs[foreground], previousStars[foreground]);
        const farTravel = separation(h.arcs[background], previousStars[background]);
        assert.ok(nearTravel >= 12 && nearTravel <= 24, nearTravel);
        assert.ok(farTravel >= 2 && farTravel < 5, farTravel);

        const stars = h.arcs.filter(star => star.radius === 1.8);
        const priorAnchors = previousStars.filter(star => star.radius === 1.8);
        const gutterStars = [stars[1], stars[2]];
        assert.ok(gutterStars.every(star => width - star.x >= 9 && width - star.x <= 27));
        assert.ok(h.strokes.slice(1, 3).every(line =>
            line.points.some(([x]) => x <= width - 30) && line.points.some(([x]) => x > width - 27 && x < width)));
        assert.ok(gutterStars.some((star, index) => separation(star, priorAnchors[index + 1]) >= 12));
        for (const [index, star] of stars.entries()) {
            const dx = star.x - priorAnchors[index].x;
            const dy = star.y - priorAnchors[index].y;
            const line = h.strokes[index];
            assert.equal(line.color, previousLines[index].color);
            assert.ok(line.points.every(([x, y], point) => {
                const [oldX, oldY] = previousLines[index].points[point];
                return Math.abs(x - oldX - dx) < .001 && Math.abs(y - oldY - dy) < .001;
            }));
        }
        previousStars = h.arcs.slice(0, previousStars.length);
        previousLines = h.strokes.slice(0, 4);
    }
});

test('a 200px mouse move adds bounded parallax at the same elapsed time', () => {
    for (const width of [390, 720, 1440]) {
        const h = harness({ viewport: true, width });
        const reference = harness({ viewport: true, width });
        h.step(100);
        reference.step(100);
        h.move(width / 2 + 100, 400);
        reference.move(width / 2 - 100, 400);
        const buttonTitle = h.button.title;
        const lineDelta = () => h.strokes[0].points[0][0] - reference.strokes[0].points[0][0];

        h.step(116);
        reference.step(116);
        assert.equal(h.draws, 1);
        h.step(150);
        reference.step(150);
        assert.ok(lineDelta() > 1 && lineDelta() < 5, 'the first frame eases into the movement');
        for (let time = 200; time <= 450; time += 50) {
            h.step(time);
            reference.step(time);
        }

        assert.ok(lineDelta() >= 6 && lineDelta() <= 12, lineDelta());
        const [orbitX, orbitY] = h.properties.get('--ar-sky-shift').split(' ').map(parseFloat);
        const [restX, restY] = reference.properties.get('--ar-sky-shift').split(' ').map(parseFloat);
        assert.ok(orbitX - restX >= 5 && orbitX - restX <= 8);
        assert.ok(orbitY - restY >= 4 && orbitY - restY <= 7);
        assert.equal(h.arcs.length, reference.arcs.length);
        for (const [index, star] of h.arcs.entries()) {
            const baseline = reference.arcs[index];
            const dx = star.x - baseline.x;
            assert.equal(star.radius, baseline.radius);
            assert.equal(star.color, baseline.color);
            assert.equal(star.y, baseline.y);
            if (star.color.endsWith(', 0.44)')) assert.ok(dx >= 2 && dx <= 4, dx);
            else if (star.color.endsWith(', 0.66)')) assert.ok(dx >= 4 && dx <= 7, dx);
            else assert.ok(dx >= 6 && dx <= 12, dx);
        }
        assert.equal(h.button.title, buttonTitle);
        assert.ok(h.propertyWrites.every(([key]) => key === '--ar-sky-shift'));
        assert.equal(h.frames.size, 1);
    }
});

test('touch, pen, and clicking leave the drift unchanged; mouse exit clears the parallax', () => {
    const dimensions = { viewport: true, width: 390, height: 844 };
    const h = harness(dimensions);
    const reference = harness(dimensions);
    const step = now => { h.step(now); reference.step(now); };
    step(100);
    h.move(380, 60, { pointerType: 'touch' });
    h.move(26, 130, { pointerType: 'pen' });
    h.document.emit('click');
    step(150);
    assert.deepEqual(h.arcs, reference.arcs);
    h.move(350, 75);
    step(200);
    assert.ok(separation(h.arcs[0], reference.arcs[0]) > 1);
    h.window.emit('pointerout', { pointerType: 'mouse', relatedTarget: {} });
    step(250);
    assert.ok(separation(h.arcs[0], reference.arcs[0]) > 1);
    h.window.emit('pointerout', { pointerType: 'mouse', relatedTarget: null });
    for (let time = 300; time <= 1200; time += 50) step(time);
    assert.deepEqual(h.arcs, reference.arcs);
});

test('shooting stars travel with a fading tail independently of pointer movement', () => {
    const h = harness({ viewport: true, width: 1440, height: 900 });
    const noPointer = harness({ viewport: true, width: 1440, height: 900 });
    h.step(100);
    noPointer.step(100);
    const starCount = h.arcs.length;
    h.move(1439, 899);
    for (let time = 150; time <= 4000; time += 50) {
        h.step(time);
        noPointer.step(time);
    }
    assert.equal(h.arcs.length, starCount + 1);
    const meteor = h.strokes.at(-1);
    assert.equal(meteor.width, 1);
    assert.deepEqual(meteor, noPointer.strokes.at(-1));
    assert.deepEqual(h.arcs.at(-1), noPointer.arcs.at(-1));
    assert.ok(Math.hypot(meteor.points[1][0] - meteor.points[0][0], meteor.points[1][1] - meteor.points[0][1]) > 100);
    assert.match(meteor.color.stops[0][1], /, 0\)$/);
    assert.equal(meteor.color.stops.at(-1)[0], 1);
    h.button.emit('click');
    assert.equal(h.frames.size, 0);
    assert.equal(h.arcs.length, starCount, 'pausing clears a shooting star mid-flight');
    assert.equal(h.strokes.length, 4);
    h.button.emit('click');
    h.step(4000);
    assert.deepEqual(h.strokes.at(-1), meteor, 'the sky resumes from its paused animation time');
    for (let time = 4050; time <= 4900; time += 50) h.step(time);
    assert.equal(h.arcs.length, starCount);
    assert.equal(h.strokes.length, 4);
});

test('paused and reduced-motion skies remain visible and ignore pointer changes', () => {
    const h = harness({ viewport: true, savedPause: true });
    assert.ok(h.arcs.length >= 200);
    const original = h.arcs.slice();
    const draws = h.draws;
    h.move(1100, 760);
    h.step(100);
    assert.equal(h.draws, draws);
    assert.equal(h.frames.size, 0);

    h.button.emit('click');
    h.step(150);
    h.move(1100, 760);
    h.step(200);
    const running = h.arcs.slice();
    const runningOrbit = h.properties.get('--ar-sky-shift');
    assert.ok(separation(running[0], original[0]) > 1);
    h.button.emit('click');
    h.move(100, 40);
    h.step(6000);
    assert.deepEqual(h.arcs, running);
    assert.equal(h.properties.get('--ar-sky-shift'), runningOrbit);
    h.button.emit('click');
    h.step(6100);
    assert.deepEqual(h.arcs, running, 'resume continues from the last drawn frame');
    assert.equal(h.properties.get('--ar-sky-shift'), runningOrbit);
    h.media.matches = true;
    h.media.emit('change');
    assert.equal(h.frames.size, 0);
    assert.equal(h.properties.get('--ar-sky-shift'), '0.00px 0.00px');
    const reducedFrame = h.arcs.slice();
    h.step(6500);
    assert.deepEqual(h.arcs, reducedFrame);

    const reduced = harness({ viewport: true, reduced: true });
    assert.deepEqual(reduced.arcs, original);
    assert.equal(reduced.frames.size, 0);
    reduced.rect.width = 390;
    reduced.window.emit('resize');
    assert.ok(reduced.arcs.length < original.length);
    assert.equal(reduced.frames.size, 0);
});

test('the sky resumes from the last animation time after a hidden tab', () => {
    const h = harness({ viewport: true });
    h.step(100);
    h.step(150);
    const before = h.arcs.slice();
    h.document.hidden = true;
    h.document.emit('visibilitychange');
    h.step(5000);
    assert.deepEqual(h.arcs, before);
    assert.equal(h.frames.size, 0);

    h.document.hidden = false;
    h.document.emit('visibilitychange');
    h.step(18000);
    assert.deepEqual(h.arcs, before);
    h.step(18050);
    const travel = separation(h.arcs[0], before[0]);
    assert.ok(travel > 0 && travel < .6, travel);
});

test('pause cancels particle frames and survives navigation via session preference', () => {
    const h = harness();
    h.step(100);
    assert.equal(h.draws, 1);
    assert.equal(h.canvas.width, 1800, 'pixel density is capped');
    h.button.emit('click');
    assert.equal(h.body.dataset.motionState, 'paused');
    assert.equal(h.frames.size, 0);
    assert.equal(h.label.textContent, '演出を再生');
    assert.equal(h.storage.get('astral-motion-paused'), 'true');
    const nextPage = harness({ savedPause: true });
    assert.equal(nextPage.frames.size, 0);
    nextPage.button.emit('click');
    assert.equal(nextPage.body.dataset.motionState, 'running');
    assert.equal(nextPage.frames.size, 1);
});

test('reduced motion prevents animation and responds immediately to preference changes', () => {
    const h = harness({ reduced: true });
    assert.equal(h.body.dataset.motionState, 'reduced');
    assert.equal(h.frames.size, 0);
    assert.equal(h.button.disabled, true);
    assert.equal(h.properties.get('--ar-scene-shift'), '0px');
    h.button.emit('click');
    assert.equal(h.frames.size, 0);
    h.media.matches = false;
    h.media.emit('change');
    assert.equal(h.frames.size, 1);
    assert.equal(h.button.disabled, false);
    h.media.matches = true;
    h.media.emit('change');
    assert.equal(h.frames.size, 0);
});

test('hidden tabs and page cache suspension stop frames and restore only when visible', () => {
    const h = harness();
    h.document.hidden = true;
    h.document.emit('visibilitychange');
    assert.equal(h.frames.size, 0);
    h.window.emit('scroll');
    assert.equal(h.frames.size, 0);
    h.document.hidden = false;
    h.document.emit('visibilitychange');
    assert.equal(h.frames.size, 1);
    h.window.emit('pagehide');
    assert.equal(h.frames.size, 0);
    h.window.emit('pageshow');
    assert.equal(h.frames.size, 1);
});

test('offscreen scenes stop requesting frames and scrolling back resumes them', () => {
    const h = harness();
    h.rect.top = -900;
    h.rect.bottom = -100;
    h.window.emit('scroll');
    h.step(100);
    assert.equal(h.frames.size, 0);
    assert.equal(h.draws, 0);
    assert.equal(h.scene.dataset.sceneVisible, 'false');
    h.rect.top = 0;
    h.rect.bottom = 800;
    h.window.emit('scroll');
    h.step(200);
    assert.equal(h.draws, 1);
    assert.equal(h.frames.size, 1);
});

test('forced colors stop the hidden viewport canvas and normal colors resume it', () => {
    const h = harness({ viewport: true, forcedColors: true });
    h.step(100);
    assert.equal(h.draws, 0);
    assert.equal(h.frames.size, 0);
    assert.equal(h.body.dataset.motionState, 'reduced');
    assert.equal(h.button.disabled, true);
    assert.equal(harness({ forcedColors: true }).video.playCalls, 0);

    h.contrast.matches = false;
    h.contrast.emit('change');
    h.step(150);
    assert.equal(h.draws, 1);
    assert.equal(h.frames.size, 1);

    h.button.emit('click');
    assert.equal(h.draws, 2, 'manual pause draws the still sky');
    h.contrast.matches = true;
    h.contrast.emit('change');
    h.step(200);
    assert.equal(h.draws, 2);
    assert.equal(h.frames.size, 0);

    h.contrast.matches = false;
    h.contrast.emit('change');
    assert.equal(h.frames.size, 0, 'a contrast change respects manual pause');
    h.button.emit('click');
    h.step(250);
    assert.equal(h.draws, 4);
});

test('the 4K viewport canvas stays within the pixel budget at high device density', () => {
    const h = harness({ viewport: true, width: 3840, height: 2160, pixelRatio: 2 });
    h.step(100);
    assert.equal(h.draws, 1);
    assert.ok(h.canvas.width * h.canvas.height <= 2_250_000);
    assert.ok(Math.abs(h.canvas.width / h.canvas.height - 3840 / 2160) < .002);
});

test('the fixed background needs no video and stays active through a hub visit', () => {
    const h = harness({ viewport: true });
    h.step(100);
    assert.equal(h.draws, 1);
    assert.equal(h.video.src, '');

    const heading = {
        ...h.scene,
        dataset: {},
        querySelector: selector => selector === '[data-astral-video]' ? h.video : null,
    };
    const hub = { contains: element => element === heading, querySelectorAll: () => [heading] };
    h.document.emit('playerhub:ready', { target: hub });
    h.step(150);
    assert.equal(h.video.playCalls, 1);
    assert.equal(h.draws, 2, 'the fixed background continues to draw once per frame');
    assert.equal(h.frames.size, 1);

    h.document.emit('playerhub:dispose', { target: hub });
    assert.equal(h.video.paused, true);
    h.window.emit('scroll');
    h.step(200);
    assert.equal(h.video.playCalls, 1, 'the removed scene stays stopped');
    assert.equal(h.draws, 3, 'the same background remains mounted');
    assert.equal(h.frames.size, 1);

    h.button.emit('click');
    h.document.emit('playerhub:ready', { target: hub });
    assert.equal(h.frames.size, 0, 'arrival respects the current pause preference');
    assert.equal(h.video.playCalls, 1);
});

test('the covered background sleeps until fullscreen ends or the hub leaves the tree', () => {
    const h = harness({ viewport: true });
    h.step(100);
    h.step(150);
    const visible = h.arcs.slice();

    h.expandTree(true);
    assert.equal(h.frames.size, 0);
    h.move(1190, 790);
    h.window.emit('resize');
    h.window.emit('scroll');
    h.step(10000);
    assert.equal(h.draws, 2);
    assert.equal(h.body.dataset.motionState, 'running');
    assert.equal(h.storage.get('astral-motion-paused'), 'false');

    h.expandTree(false);
    assert.equal(h.frames.size, 1);
    h.step(10100);
    assert.deepEqual(h.arcs, visible);
    h.step(10150);
    assert.ok(separation(h.arcs[0], visible[0]) > 0);

    h.expandTree(true);
    h.document.emit('playerhub:dispose', { target: { contains: () => false } });
    h.expandTree(false);
    h.document.emit('playerhub:ready', { target: { querySelectorAll: () => [] } });
    assert.equal(h.frames.size, 1);
    h.step(20100);
    assert.equal(h.draws, 5);
    assert.equal(h.storage.get('astral-motion-paused'), 'false');
});

test('page scenery videos also pause while the expanded tree covers them', () => {
    const h = harness();
    assert.equal(h.video.playCalls, 1);
    h.expandTree(true);
    assert.equal(h.video.paused, true);
    assert.equal(h.frames.size, 0);
    h.video.paused = false;
    h.video.emit('playing');
    assert.equal(h.video.paused, true);
    h.expandTree(false);
    h.step(100);
    assert.equal(h.video.paused, false);
    assert.equal(h.video.playCalls, 2);
});

test('fullscreen visibility does not override the site motion settings', () => {
    const h = harness({ viewport: true, savedPause: true, canvasAvailable: false });
    h.expandTree(true);
    h.expandTree(false);
    h.move(1190, 790);
    assert.equal(h.frames.size, 0);
    assert.equal(h.body.dataset.motionState, 'paused');
    h.media.matches = true;
    h.media.emit('change');
    h.expandTree(true);
    h.expandTree(false);
    assert.equal(h.frames.size, 0);
    assert.equal(h.body.dataset.motionState, 'reduced');
    assert.equal(h.storage.get('astral-motion-paused'), 'true');
});

test('canvas and storage failures preserve controls and CSS effects', () => {
    const h = harness({ canvasAvailable: false, storageAvailable: false });
    h.step(100);
    assert.equal(h.body.dataset.motionState, 'running');
    assert.equal(h.button.hidden, false);
    assert.equal(h.video.paused, false);
    assert.equal(h.frames.size, 0, 'video without particles needs no continuous canvas frame');
    h.button.emit('click');
    assert.equal(h.frames.size, 0);
    assert.equal(h.body.dataset.motionState, 'paused');
});

test('the CSS orbit follows a mouse without canvas and the frame stops once it settles', () => {
    const h = harness({ viewport: true, canvasAvailable: false });
    h.step(100);
    assert.equal(h.frames.size, 0);
    h.move(1199, 799);
    assert.equal(h.frames.size, 1);
    h.step(150);
    for (let time = 200; time <= 1700; time += 50) h.step(time);
    const [x, y] = h.properties.get('--ar-sky-shift').split(' ').map(parseFloat);
    assert.ok(x > 15 && x <= 21);
    assert.ok(y > 20 && y <= 34);
    assert.equal(h.frames.size, 0);
    assert.equal(h.draws, 0);

    h.window.emit('pointerout', { pointerType: 'mouse', relatedTarget: null });
    assert.equal(h.frames.size, 1);
    for (let time = 1750; time <= 3400; time += 50) h.step(time);
    assert.equal(h.properties.get('--ar-sky-shift'), '0.00px 0.00px');
    assert.equal(h.frames.size, 0);

    h.move(1199, 799);
    for (let time = 3450; time <= 4400; time += 50) h.step(time);
    const parked = h.properties.get('--ar-sky-shift');
    assert.notEqual(parked, '0.00px 0.00px');
    h.button.emit('click');
    h.move(1, 1);
    h.step(8000);
    assert.equal(h.properties.get('--ar-sky-shift'), parked);
    assert.equal(h.frames.size, 0);

    h.button.emit('click');
    h.step(8100);
    assert.equal(h.properties.get('--ar-sky-shift'), parked);
    h.step(8150);
    const resumed = parseFloat(h.properties.get('--ar-sky-shift'));
    assert.ok(resumed > 0 && resumed < parseFloat(parked));
    for (let time = 8200; time <= 9200; time += 50) h.step(time);
    assert.equal(h.properties.get('--ar-sky-shift'), '0.00px 0.00px');
    assert.equal(h.frames.size, 0);

    h.move(1199, 799);
    h.step(9250);
    h.step(9300);
    h.contrast.matches = true;
    h.contrast.emit('change');
    h.move(1199, 799);
    assert.equal(h.properties.get('--ar-sky-shift'), '0.00px 0.00px');
    assert.equal(h.frames.size, 0);
});

test('video starts muted with the appropriate asset and waits for playback before showing', () => {
    const h = harness();
    assert.equal(h.video.src, '/media/desktop.mp4');
    assert.equal(h.video.muted, true);
    assert.equal(h.video.playCalls, 1);
    assert.notEqual(h.video.dataset.videoReady, 'true');
    h.video.emit('playing');
    assert.equal(h.video.dataset.videoReady, 'true');
    h.step(100);
    h.step(200);
    assert.equal(h.video.playCalls, 1, 'animation frames do not repeatedly call play');
    assert.equal(harness({ width: 390 }).video.src, '/media/mobile.mp4');
});

test('reduced motion and saved pause never load a video until motion is allowed', () => {
    const h = harness({ reduced: true });
    assert.equal(h.video.src, '');
    assert.equal(h.video.playCalls, 0);
    h.media.matches = false;
    h.media.emit('change');
    h.step(100);
    assert.equal(h.video.playCalls, 1);
    const paused = harness({ savedPause: true });
    assert.equal(paused.video.src, '');
    paused.button.emit('click');
    paused.step(100);
    assert.equal(paused.video.playCalls, 1);
});

test('pause, reduced motion, hidden tabs and offscreen scenes also pause native video', () => {
    const h = harness();
    h.button.emit('click');
    assert.equal(h.video.paused, true);
    h.button.emit('click');
    h.step(100);
    assert.equal(h.video.paused, false);
    h.rect.top = -900;
    h.rect.bottom = -100;
    h.window.emit('scroll');
    h.step(200);
    assert.equal(h.video.paused, true);
    h.rect.top = 0;
    h.rect.bottom = 800;
    h.window.emit('scroll');
    h.step(300);
    assert.equal(h.video.paused, false);
    h.document.hidden = true;
    h.document.emit('visibilitychange');
    assert.equal(h.video.paused, true);
    h.document.hidden = false;
    h.document.emit('visibilitychange');
    h.step(400);
    h.media.matches = true;
    h.media.emit('change');
    assert.equal(h.video.paused, true);
    h.video.paused = false;
    h.video.emit('playing');
    assert.equal(h.video.paused, true, 'a late playing event cannot bypass reduced motion');
});

test('autoplay rejection falls back without retrying on every scroll; explicit resume retries', async () => {
    const h = harness({ playResult: () => Promise.reject(new Error('Autoplay blocked')) });
    await nextTurn();
    assert.equal(h.video.dataset.videoReady, 'false');
    h.window.emit('scroll');
    h.step(100);
    assert.equal(h.video.playCalls, 1);
    h.button.emit('click');
    h.button.emit('click');
    h.step(200);
    assert.equal(h.video.playCalls, 2);
    await nextTurn();
});

test('a stale rejected play request cannot invalidate a newer resume', async () => {
    let rejectFirst;
    let attempt = 0;
    const h = harness({ playResult: () => ++attempt === 1 ? new Promise((_, reject) => { rejectFirst = reject; }) : Promise.resolve() });
    h.button.emit('click');
    h.button.emit('click');
    h.step(100);
    h.video.emit('playing');
    rejectFirst(new Error('Aborted by pause'));
    await nextTurn();
    assert.equal(h.video.dataset.videoReady, 'true');
    assert.equal(h.video.playCalls, 2);
});

test('an explicit resume reloads a video that previously had a media error', () => {
    const h = harness();
    h.video.error = { code: 2 };
    h.video.emit('error');
    assert.equal(h.video.dataset.videoReady, 'false');
    h.window.emit('scroll');
    h.step(100);
    assert.equal(h.video.sourceWrites, 1);
    h.button.emit('click');
    h.button.emit('click');
    h.step(200);
    assert.equal(h.video.sourceWrites, 2);
    assert.equal(h.video.error, null);
    h.video.emit('playing');
    assert.equal(h.video.dataset.videoReady, 'true');
});
