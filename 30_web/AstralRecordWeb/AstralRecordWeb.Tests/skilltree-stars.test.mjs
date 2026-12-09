import { test } from 'node:test';
import assert from 'node:assert/strict';
import { initializeStarfield } from '../AstralRecordWeb/wwwroot/js/skilltree-stars.mjs';

function harness({ reduced = false, forcedColors = false, savedPause = false, observers = true, storageAvailable = true, canvasAvailable = true, siteMotion } = {}) {
    function events(target = {}) {
        const listeners = new Map();
        return Object.assign(target, {
            addEventListener(name, callback) {
                if (!listeners.has(name)) listeners.set(name, new Set());
                listeners.get(name).add(callback);
            },
            removeEventListener(name, callback) { listeners.get(name)?.delete(callback); },
            emit(name, event) { for (const callback of listeners.get(name) ?? []) callback(event); },
            listenerCount(name) { return listeners.get(name)?.size ?? 0; },
        });
    }
    const frames = new Map(), draws = [], arcs = [];
    let nextFrame = 0;
    const storage = new Map([['astral-skilltree-motion-paused', String(savedPause)]]);
    const media = events({ matches: reduced });
    const contrast = events({ matches: forcedColors });
    const context = {
        arcCalls: 0,
        setTransform(...args) { this.transform = args; },
        clearRect(...args) { draws.push(args); arcs.length = 0; },
        beginPath() {},
        arc(x, y, radius) { this.arcCalls++; arcs.push({ x, y, radius, color: this.fillStyle }); },
        fill() {},
    };
    const canvas = {
        style: {}, attributes: {},
        setAttribute(name, value) { this.attributes[name] = value; },
        getContext: () => canvasAvailable ? context : null,
        remove() { container.children = container.children.filter(child => child !== this); },
    };
    const rect = { top: 0, left: 0, right: 1200, bottom: 800, width: 1200, height: 800 };
    const win = events({
        innerWidth: 1200, innerHeight: 900, devicePixelRatio: 3,
        matchMedia: query => query === '(forced-colors: active)' ? contrast : media,
        sessionStorage: {
            getItem(key) { if (!storageAvailable) throw new Error('blocked'); return storage.get(key); },
            setItem(key, value) { if (!storageAvailable) throw new Error('blocked'); storage.set(key, value); },
        },
        requestAnimationFrame(callback) { frames.set(++nextFrame, callback); return nextFrame; },
        cancelAnimationFrame(id) { frames.delete(id); },
    });
    const doc = events({ hidden: false, defaultView: win, createElement: () => canvas, body: { dataset: { motionState: siteMotion } } });
    const viewport = events({ style: {} });
    const container = {
        parentElement: viewport, ownerDocument: doc, children: [], getBoundingClientRect: () => rect,
        appendChild(child) { this.children.push(child); },
    };
    const instances = [];
    if (observers) {
        win.IntersectionObserver = class {
            constructor(callback) { this.callback = callback; instances.push(this); }
            observe(element) { this.element = element; }
            disconnect() { this.disconnected = true; }
            show(value) { this.callback([{ isIntersecting: value }]); }
        };
        win.ResizeObserver = class {
            constructor(callback) { this.callback = callback; instances.push(this); }
            observe(element) { this.element = element; }
            disconnect() { this.disconnected = true; }
            resize() { this.callback(); }
        };
        win.MutationObserver = class {
            constructor(callback) { this.callback = callback; instances.push(this); }
            observe(element, options) { this.element = element; this.options = options; }
            disconnect() { this.disconnected = true; }
            change() { if (!this.disconnected) this.callback(); }
        };
    }
    const button = events({
        attributes: {},
        setAttribute(name, value) { this.attributes[name] = value; },
    });
    const controller = initializeStarfield(container, null, button);
    return {
        controller, canvas, container, context, doc, draws, arcs, frames, instances, media, contrast, rect, storage, win, button, viewport,
        move(clientX = rect.right - 1, clientY = rect.bottom - 1, pointerType = 'mouse') {
            viewport.emit('pointermove', { clientX, clientY, pointerType });
        },
        setSiteMotion(value) { doc.body.dataset.motionState = value; instances[2]?.change(); },
        step(now) { const queued = [...frames.values()]; frames.clear(); queued.forEach(callback => callback(now)); },
    };
}

test('mounts an inert teal and gold canvas with bounded density and pixel ratio', () => {
    const h = harness();
    assert.deepEqual(h.container.children, [h.canvas]);
    assert.equal(h.canvas.attributes['aria-hidden'], 'true');
    assert.equal(h.canvas.style.pointerEvents, 'none');
    assert.equal(h.canvas.width, 1800);
    assert.equal(h.canvas.height, 1200);
    assert.deepEqual(h.context.transform, [1.5, 0, 0, 1.5, 0, 0]);
    assert.equal(h.frames.size, 1);
    assert.ok(h.arcs.length > 0);
    assert.match(h.context.fillStyle, /rgba\((74, 109, 98|134, 98, 52),/);
    h.controller.dispose();
});

test('draws at no more than 30 fps and limits stars to 80', () => {
    const h = harness();
    const initialDraws = h.draws.length;
    h.move();
    assert.equal(h.frames.size, 1);
    h.step(100);
    h.step(116);
    h.step(132);
    assert.equal(h.draws.length, initialDraws + 1);
    h.step(150);
    assert.equal(h.draws.length, initialDraws + 2);
    assert.equal(h.context.arcCalls, h.draws.length * 80);
    h.controller.dispose();
});

test('the map shows slow drift without pointer activity', () => {
    const h = harness();
    h.step(100);
    const original = h.arcs.slice();
    for (let time = 150; time <= 2100; time += 50) h.step(time);
    const distances = h.arcs.map((star, index) => Math.hypot(star.x - original[index].x, star.y - original[index].y));
    const goldStars = distances.filter((_, index) => h.arcs[index].color.includes('134, 98, 52'));
    const tealStars = distances.filter((_, index) => h.arcs[index].color.includes('74, 109, 98'));
    assert.ok(goldStars.some(distance => distance >= 12 && distance <= 17));
    assert.ok(tealStars.every(distance => distance >= 2 && distance <= 7));
    assert.equal(h.frames.size, 1);
    h.controller.dispose();
});

test('parallax moves only the local star canvas and follows fullscreen geometry', () => {
    const h = harness();
    const reference = harness();
    const step = now => { h.step(now); reference.step(now); };
    step(100);
    h.move(100, 100, 'touch');
    h.move(250, 100, 'pen');
    step(150);
    assert.deepEqual(h.arcs, reference.arcs);
    h.move(700, 400);
    reference.move(500, 400);
    for (let time = 200; time <= 500; time += 50) step(time);
    assert.equal(h.arcs.length, reference.arcs.length);
    for (const [index, star] of h.arcs.entries()) {
        const baseline = reference.arcs[index];
        const dx = star.x - baseline.x;
        assert.equal(star.radius, baseline.radius);
        assert.equal(star.color, baseline.color);
        assert.equal(star.y, baseline.y);
        if (star.color.includes('134, 98, 52')) assert.ok(dx >= 5 && dx <= 7, dx);
        else assert.ok(dx >= 2 && dx <= 3, dx);
    }
    assert.deepEqual(h.viewport.style, {});
    assert.equal(h.canvas.style.transform, undefined);

    for (const map of [h, reference]) {
        Object.assign(map.rect, { top: 12, left: 20, right: 1460, bottom: 882, width: 1440, height: 870 });
        map.doc.emit('fullscreenchange');
        map.instances[1].resize();
    }
    for (let time = 550; time <= 1350; time += 50) step(time);
    assert.deepEqual(h.arcs, reference.arcs);
    h.move(h.rect.left + 1, h.rect.top + 1);
    step(1400);
    assert.ok(h.arcs[0].x < reference.arcs[0].x && h.arcs[0].y < reference.arcs[0].y);
    h.viewport.emit('pointerleave');
    for (let time = 1450; time <= 2250; time += 50) step(time);
    assert.deepEqual(h.arcs, reference.arcs);
    h.controller.dispose();
    reference.controller.dispose();
});

test('saved pause and map controls stop drift and resume the last frame', () => {
    const h = harness({ savedPause: true });
    assert.ok(h.arcs.length > 0);
    h.move();
    assert.equal(h.frames.size, 0);
    h.controller.resume();
    assert.equal(h.storage.get('astral-skilltree-motion-paused'), 'false');
    assert.equal(h.frames.size, 1);
    h.step(100);
    h.move();
    h.step(150);
    const before = h.arcs.slice();
    h.controller.pause();
    assert.equal(h.storage.get('astral-skilltree-motion-paused'), 'true');
    assert.equal(h.frames.size, 0);
    h.step(3000);
    assert.deepEqual(h.arcs, before);
    h.controller.resume();
    h.step(3100);
    assert.deepEqual(h.arcs, before);
    h.controller.dispose();
});

test('reduced motion, forced colors and visibility stop the local starfield', () => {
    const h = harness({ reduced: true });
    assert.ok(h.arcs.length > 0);
    const stillSky = h.arcs.slice();
    h.move();
    assert.equal(h.frames.size, 0);
    h.media.matches = false; h.media.emit('change');
    h.step(100);
    assert.deepEqual(h.arcs, stillSky);
    h.step(150);
    const latest = h.arcs.slice();
    assert.ok(latest[0].x !== stillSky[0].x);

    h.contrast.matches = true; h.contrast.emit('change');
    h.move();
    assert.equal(h.frames.size, 0);
    h.contrast.matches = false; h.contrast.emit('change');
    h.step(5000);
    assert.deepEqual(h.arcs, latest);
    assert.equal(h.frames.size, 1);

    h.doc.hidden = true; h.doc.emit('visibilitychange');
    assert.equal(h.frames.size, 0);
    h.doc.hidden = false; h.doc.emit('visibilitychange');
    h.step(10000);
    assert.deepEqual(h.arcs, latest);
    assert.equal(h.frames.size, 1);
    h.instances[0].show(false);
    assert.equal(h.frames.size, 0);
    h.instances[0].show(true);
    assert.equal(h.frames.size, 1);
    h.win.emit('pagehide');
    assert.equal(h.frames.size, 0);
    h.win.emit('pageshow');
    assert.equal(h.frames.size, 1);
    h.controller.dispose();
});

test('site motion gates the starfield without changing the tree preference', () => {
    const h = harness({ siteMotion: 'paused' });
    const [,, siteObserver] = h.instances;
    assert.equal(siteObserver.element, h.doc.body);
    assert.deepEqual(siteObserver.options, { attributes: true, attributeFilter: ['data-motion-state'] });
    h.move();
    assert.equal(h.frames.size, 0);
    h.setSiteMotion('running');
    h.move();
    assert.equal(h.frames.size, 1);
    h.setSiteMotion('reduced');
    h.move();
    assert.equal(h.frames.size, 0);
    assert.equal(h.storage.get('astral-skilltree-motion-paused'), 'false');
    h.controller.pause();
    h.setSiteMotion('running');
    h.move();
    assert.equal(h.frames.size, 0);
    assert.equal(h.storage.get('astral-skilltree-motion-paused'), 'true');
    h.setSiteMotion('paused');
    h.controller.resume();
    h.move();
    assert.equal(h.frames.size, 0);
    h.setSiteMotion('running');
    h.move();
    assert.equal(h.frames.size, 1);
    h.controller.dispose();
    assert.equal(siteObserver.disconnected, true);
    h.setSiteMotion('running');
    assert.equal(h.frames.size, 0);
});

test('motion button reflects site and browser restrictions and restores the saved tree choice', () => {
    const h = harness({ savedPause: true, siteMotion: 'paused' });
    const state = () => [h.button.textContent, h.button.disabled, h.button.attributes['aria-pressed']];
    assert.deepEqual(state(), ['サイト全体の演出を一時停止中', true, 'true']);
    h.button.emit('click');
    assert.equal(h.storage.get('astral-skilltree-motion-paused'), 'true');
    h.setSiteMotion('running');
    assert.deepEqual(state(), ['背景の動きを再生', false, 'true']);
    h.button.emit('click');
    assert.deepEqual(state(), ['背景の動きを停止', false, 'false']);
    assert.equal(h.storage.get('astral-skilltree-motion-paused'), 'false');
    h.setSiteMotion('paused');
    h.setSiteMotion('running');
    assert.deepEqual(state(), ['背景の動きを停止', false, 'false']);
    h.media.matches = true; h.media.emit('change');
    assert.deepEqual(state(), ['背景の動き：控えめ', true, 'true']);
    h.media.matches = false; h.media.emit('change');
    assert.deepEqual(state(), ['背景の動きを停止', false, 'false']);
    h.controller.dispose();
    assert.equal(h.button.listenerCount('click'), 0);
    h.setSiteMotion('paused');
    assert.deepEqual(state(), ['背景の動きを停止', false, 'false']);
});

test('fallback viewport tracking and resize keep animation bounded', () => {
    const h = harness({ observers: false, storageAvailable: false });
    h.rect.top = 950; h.rect.bottom = 1750;
    h.win.emit('scroll');
    assert.equal(h.frames.size, 0);
    h.rect.top = 0; h.rect.bottom = 800;
    h.win.emit('scroll');
    h.move();
    assert.equal(h.frames.size, 1);
    h.rect.width = 3000; h.rect.height = 2000;
    h.win.emit('resize');
    assert.ok(h.canvas.width * h.canvas.height <= 2_250_000);
    assert.ok(h.canvas.width / h.canvas.height > 1.49 && h.canvas.width / h.canvas.height < 1.51);
    h.rect.width = 7680; h.rect.height = 4320;
    h.win.emit('resize');
    assert.ok(h.canvas.width * h.canvas.height <= 2_250_000);
    assert.doesNotThrow(() => h.controller.pause());
    h.controller.dispose();
    assert.equal(h.frames.size, 0);
    assert.equal(h.win.listenerCount('scroll'), 0);
    assert.equal(h.win.listenerCount('resize'), 0);
    assert.equal(h.container.children.length, 0);
});

test('without a canvas the starfield mounts no drawing loop', () => {
    const h = harness({ canvasAvailable: false });
    h.move();
    h.step(100);
    assert.equal(h.container.children.length, 0);
    assert.equal(h.frames.size, 0);
    assert.equal(h.draws.length, 0);
    h.controller.dispose();
});

test('dispose disconnects observers and listeners and cannot restart animation', () => {
    const h = harness();
    h.controller.dispose();
    h.controller.dispose();
    assert.equal(h.frames.size, 0);
    assert.equal(h.instances.every(observer => observer.disconnected), true);
    assert.equal(h.doc.listenerCount('visibilitychange'), 0);
    assert.equal(h.media.listenerCount('change'), 0);
    assert.equal(h.contrast.listenerCount('change'), 0);
    assert.equal(h.viewport.listenerCount('pointermove'), 0);
    assert.equal(h.container.children.length, 0);
    h.doc.emit('visibilitychange');
    h.controller.resume();
    assert.equal(h.frames.size, 0);
});
