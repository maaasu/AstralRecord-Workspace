import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { setImmediate as nextTurn } from 'node:timers/promises';

const source = readFileSync(new URL('../AstralRecordWeb/wwwroot/js/astral-motion.js', import.meta.url), 'utf8');

function harness({ reduced = false, forcedColors = false, savedPause = false, canvasAvailable = true, storageAvailable = true, viewport = false, width = 1200, height = 800, pixelRatio = 3, playResult = () => Promise.resolve() } = {}) {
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
    let nextFrame = 0, draws = 0;
    const media = { ...events(), matches: reduced };
    const contrast = { ...events(), matches: forcedColors };
    const context = {
        setTransform() {},
        clearRect() { draws++; arcs.length = 0; },
        beginPath() {},
        arc(x, y, radius) { arcs.push({ x, y, radius, color: this.fillStyle }); },
        fill() {},
        fillRect() {},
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
        dataset: viewport ? { astralScene: 'viewport' } : {}, style: { setProperty: (key, value) => properties.set(key, value) },
        getBoundingClientRect: () => viewport && contrast.matches ? { top: 0, bottom: 0, width: 0, height: 0 } : rect,
        querySelector: selector => selector === '[data-astral-video]' ? (viewport ? null : video) : canvas,
    };
    const label = { textContent: '' };
    const button = { ...events(), hidden: true, disabled: false, querySelector: () => label };
    const body = { dataset: {}, classList: { add() {} }, append(child) { child.parentElement = this; } };
    const layer = { parentElement: body };
    const glow = { parentElement: layer, hidden: true, style: {} };
    const orbit = { style: {} };
    const document = {
        ...events(), body, hidden: false, focused: true, hitTarget: null,
        hasFocus() { return this.focused; },
        elementFromPoint() { return this.hitTarget; },
        querySelector: selector => selector === '[data-astral-cursor]' ? glow : selector === '.ar-cosmos__arc' ? orbit : null,
        querySelectorAll: selector => selector === '[data-astral-scene]' ? [scene] : selector === '[data-motion-toggle]' ? [button] : [],
    };
    const window = {
        ...events(), innerHeight: height, innerWidth: width, devicePixelRatio: pixelRatio,
        matchMedia: query => query === '(forced-colors: active)' ? contrast : media,
        requestAnimationFrame(callback) { frames.set(++nextFrame, callback); return nextFrame; },
        cancelAnimationFrame: id => frames.delete(id),
    };
    const storage = new Map([['astral-motion-paused', String(savedPause)]]);
    const sessionStorage = {
        getItem(key) { if (!storageAvailable) throw new Error('Storage blocked'); return storage.get(key); },
        setItem(key, value) { if (!storageAvailable) throw new Error('Storage blocked'); storage.set(key, value); },
    };
    runInNewContext(source, { document, window, sessionStorage });
    return {
        window, document, media, contrast, button, label, body, scene, rect, frames, storage, canvas, video, properties,
        arcs, orbit, glow, layer,
        move(clientX, clientY, extra = {}) {
            document.hitTarget = extra.target ?? null;
            window.emit('pointermove', { pointerType: 'mouse', clientX, clientY, ...extra });
        },
        get draws() { return draws; },
        step(now) { const callbacks = [...frames.values()]; frames.clear(); callbacks.forEach(callback => callback(now)); },
    };
}

test('mouse movement attracts nearby stars and moves the glow and orbit with the existing frame cap', () => {
    const baseline = harness({ viewport: true });
    const h = harness({ viewport: true });
    baseline.step(100);
    h.step(100);
    assert.equal(h.glow.hidden, true);

    const first = baseline.arcs[0];
    const x = first.x + 50;
    const y = first.y + 20;
    h.move(x, y);
    h.step(116);
    assert.equal(h.draws, 1);
    assert.equal(h.glow.hidden, true);
    h.step(150);
    baseline.step(150);

    assert.ok(h.arcs[0].x > baseline.arcs[0].x + 10);
    assert.ok(h.arcs[0].y > baseline.arcs[0].y);
    assert.ok(h.arcs[0].radius > baseline.arcs[0].radius);
    const distant = baseline.arcs.findIndex(star => Math.hypot(star.x - x, star.y - y) > 200);
    assert.deepEqual(h.arcs[distant], baseline.arcs[distant]);
    assert.equal(h.glow.hidden, false);
    assert.equal(h.glow.style.transform, `translate3d(${x.toFixed(2)}px, ${y.toFixed(2)}px, 0)`);
    const initialOrbit = h.orbit.style.translate;

    h.move(1050, 690);
    h.step(200);
    baseline.step(200);
    const [followX, followY] = h.glow.style.transform.match(/[\d.]+(?=px)/g).map(Number);
    assert.ok(followX > x && followX < 1050);
    assert.ok(followY > y && followY < 690);
    assert.notEqual(h.orbit.style.translate, initialOrbit);
    assert.deepEqual(h.arcs[0], baseline.arcs[0]);
    assert.ok(h.arcs.some((star, i) => star.radius > baseline.arcs[i].radius));
    assert.equal(h.frames.size, 1);
});

test('touch and pen are ignored while a mouse works at a narrow viewport width', () => {
    const h = harness({ viewport: true, width: 390 });
    h.move(55, 180, { pointerType: 'touch' });
    h.move(75, 230, { pointerType: 'pen' });
    h.step(100);
    assert.equal(h.glow.hidden, true);
    h.move(125, 270);
    h.step(150);
    assert.equal(h.glow.style.transform, 'translate3d(125.00px, 270.00px, 0)');
    h.window.emit('pointerout', { pointerType: 'mouse', relatedTarget: {} });
    assert.equal(h.glow.hidden, false, 'moving between elements keeps the light');
    h.window.emit('pointerdown', { pointerType: 'touch' });
    h.move(160, 460, { pointerType: 'touch' });
    h.step(200);
    assert.equal(h.glow.hidden, true);
});

test('leaving the viewport, cancellation, and focus loss clear the effect until later mouse input', () => {
    const h = harness({ viewport: true });
    h.move(220, 270);
    h.step(100);
    h.window.emit('pointerout', { pointerType: 'mouse', relatedTarget: null });
    assert.equal(h.glow.hidden, true);
    assert.equal(h.orbit.style.translate, '');
    h.move(230, 270);
    h.step(150);
    assert.equal(h.glow.hidden, false);
    h.window.emit('pointercancel', { pointerType: 'mouse' });
    assert.equal(h.glow.hidden, true);
    h.move(240, 270);
    h.step(200);
    assert.equal(h.glow.hidden, false);
    h.move(-8, 270);
    assert.equal(h.glow.hidden, true, 'pointer capture can deliver positions outside the window');
    h.move(250, 270);
    h.step(250);
    h.document.focused = false;
    h.window.emit('blur');
    h.move(300, 270);
    h.step(300);
    assert.equal(h.glow.hidden, true);
    h.document.focused = true;
    h.move(310, 270);
    h.step(350);
    assert.equal(h.glow.style.transform, 'translate3d(310.00px, 270.00px, 0)');
});

test('motion restrictions clear the light and discard mouse input until restored', () => {
    const restrictions = [
        { start: h => h.button.emit('click'), end: h => h.button.emit('click') },
        { start: h => { h.media.matches = true; h.media.emit('change'); },
            end: h => { h.media.matches = false; h.media.emit('change'); } },
        { start: h => { h.contrast.matches = true; h.contrast.emit('change'); },
            end: h => { h.contrast.matches = false; h.contrast.emit('change'); } },
        { start: h => { h.document.hidden = true; h.document.emit('visibilitychange'); },
            end: h => { h.document.hidden = false; h.document.emit('visibilitychange'); } },
        { start: h => h.window.emit('pagehide'), end: h => h.window.emit('pageshow') },
    ];
    for (const { start, end } of restrictions) {
        const h = harness({ viewport: true });
        h.move(140, 270);
        h.step(100);
        assert.equal(h.glow.hidden, false);
        start(h);
        assert.equal(h.glow.hidden, true);
        h.move(310, 430);
        h.step(150);
        assert.equal(h.frames.size, 0);
        end(h);
        h.step(200);
        assert.equal(h.glow.hidden, true, 'resuming does not reuse stale mouse input');
        h.move(390, 490);
        h.step(250);
        assert.equal(h.glow.style.transform, 'translate3d(390.00px, 490.00px, 0)');
    }
});

test('the glow uses map coordinates in fullscreen and respects local pause and hub replacement', () => {
    const h = harness({ viewport: true });
    const button = { paused: false, contains: target => target === button, getAttribute: () => String(button.paused) };
    const sanctum = { querySelector: () => button };
    const rect = { left: 150, top: 60, width: 700, height: 500 };
    const starStyles = new Map();
    const stars = {
        isConnected: true,
        style: { setProperty: (name, value) => starStyles.set(name, value), removeProperty: name => starStyles.delete(name) },
        append(child) { child.parentElement = this; },
        getBoundingClientRect: () => rect,
        closest: () => sanctum,
    };
    const viewport = { querySelector: () => stars };
    const target = { closest: selector => selector === '.ar-tree-viewport' ? viewport : null };
    h.move(280, 180, { target });
    h.step(100);
    assert.equal(h.layer.parentElement, stars);
    assert.equal(h.glow.style.transform, 'translate3d(130.00px, 120.00px, 0)');

    h.document.hitTarget = null;
    h.window.emit('scroll');
    h.step(135);
    assert.equal(h.layer.parentElement, h.body, 'scrolling can move the map out from under a stationary pointer');
    assert.equal(h.glow.style.transform, 'translate3d(280.00px, 180.00px, 0)');
    assert.equal(starStyles.has('--ar-tree-star-shift'), false);

    h.document.hitTarget = target;
    rect.top = 25;
    h.window.emit('scroll');
    h.step(175);
    assert.equal(h.layer.parentElement, stars);
    assert.equal(h.glow.style.transform, 'translate3d(130.00px, 155.00px, 0)');
    assert.match(h.orbit.style.translate, /^-17/);
    assert.ok(h.arcs[0].radius > 1.65);
    const embeddedStarShift = starStyles.get('--ar-tree-star-shift');
    assert.ok(embeddedStarShift);

    h.document.fullscreenElement = sanctum;
    h.document.emit('fullscreenchange');
    assert.equal(h.glow.hidden, true);
    h.move(390, 215, { target });
    h.step(230);
    assert.equal(h.layer.parentElement, stars);
    assert.equal(h.glow.style.transform, 'translate3d(240.00px, 190.00px, 0)');
    assert.notEqual(starStyles.get('--ar-tree-star-shift'), embeddedStarShift);

    h.document.emit('click', { target: button });
    button.paused = true;
    h.move(410, 310, { target });
    h.step(275);
    assert.equal(h.glow.hidden, true);
    assert.equal(starStyles.has('--ar-tree-star-shift'), false);
    h.document.hitTarget = null;
    h.window.emit('scroll');
    h.step(320);
    assert.equal(h.glow.style.transform, 'translate3d(410.00px, 310.00px, 0)');
    h.document.hitTarget = target;
    h.window.emit('scroll');
    h.step(365);
    assert.equal(h.layer.parentElement, stars);
    assert.equal(h.glow.hidden, true, 'scrolling into a paused tree respects its local preference');
    button.paused = false;
    h.move(410, 310, { target });
    h.step(410);
    assert.equal(h.glow.hidden, false);

    h.document.fullscreenElement = null;
    h.document.emit('fullscreenchange');
    assert.equal(h.layer.parentElement, h.body);
    h.move(480, 400);
    h.step(455);
    assert.equal(h.glow.style.transform, 'translate3d(480.00px, 400.00px, 0)');

    h.move(380, 280, { target });
    h.step(500);
    h.document.emit('playerhub:dispose', { target: { contains: element => element === stars } });
    assert.equal(h.layer.parentElement, h.body);
    assert.equal(h.glow.hidden, true);
    assert.equal(starStyles.has('--ar-tree-star-shift'), false);
});

test('the same light moves into the home video backdrop and returns to the page after scroll', () => {
    const h = harness({ viewport: true });
    const backdrop = {
        append(child) { child.parentElement = this; },
        getBoundingClientRect: () => ({ top: -40, left: 20 }),
    };
    const stage = { querySelector: selector => selector === '.ar-home-stage__viewport' ? backdrop : null };
    const target = { closest: selector => selector === '.ar-home-stage' ? stage : null };

    h.move(590, 270, { target });
    h.step(100);
    assert.equal(h.layer.parentElement, backdrop);
    assert.equal(h.glow.style.transform, 'translate3d(570.00px, 310.00px, 0)');

    h.document.hitTarget = null;
    h.window.emit('scroll');
    h.step(150);
    assert.equal(h.layer.parentElement, h.body);
    assert.equal(h.glow.style.transform, 'translate3d(590.00px, 270.00px, 0)');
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
    assert.equal(h.body.dataset.motionState, 'running', 'the shared setting still allows page-specific media');

    h.contrast.matches = false;
    h.contrast.emit('change');
    h.step(150);
    assert.equal(h.draws, 1);
    assert.equal(h.frames.size, 1);

    h.contrast.matches = true;
    h.contrast.emit('change');
    h.step(200);
    assert.equal(h.draws, 1);
    assert.equal(h.frames.size, 0);

    h.button.emit('click');
    h.contrast.matches = false;
    h.contrast.emit('change');
    assert.equal(h.frames.size, 0, 'a contrast change respects manual pause');
    h.button.emit('click');
    h.step(250);
    assert.equal(h.draws, 2);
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
    assert.equal(h.draws, 2);

    h.document.emit('playerhub:dispose', { target: hub });
    assert.equal(h.video.paused, true);
    h.window.emit('scroll');
    h.step(200);
    assert.equal(h.video.playCalls, 1, 'the removed scene stays stopped');
    assert.equal(h.draws, 3, 'the same background remains mounted');

    h.button.emit('click');
    h.document.emit('playerhub:ready', { target: hub });
    assert.equal(h.frames.size, 0, 'arrival respects the current pause preference');
    assert.equal(h.video.playCalls, 1);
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

test('the pointer light works without canvas and the shared frame stops after it settles', () => {
    const h = harness({ viewport: true, canvasAvailable: false });
    h.step(100);
    assert.equal(h.frames.size, 0);
    h.move(200, 250);
    h.step(150);
    assert.equal(h.glow.style.transform, 'translate3d(200.00px, 250.00px, 0)');
    assert.equal(h.frames.size, 0);

    h.move(350, 450);
    h.step(200);
    assert.notEqual(h.glow.style.transform, 'translate3d(200.00px, 250.00px, 0)');
    for (let time = 250; time <= 700; time += 50) h.step(time);
    assert.equal(h.glow.style.transform, 'translate3d(350.00px, 450.00px, 0)');
    assert.equal(h.frames.size, 0);
    assert.equal(h.draws, 0);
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
