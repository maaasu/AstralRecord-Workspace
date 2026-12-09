import assert from 'node:assert/strict';
import test from 'node:test';
import { initializeFullscreen } from '../AstralRecordWeb/wwwroot/js/skilltree-fullscreen.mjs';

class Element extends EventTarget {
    hidden = false;
    isConnected = true;
    children = new Map();
    attributes = new Map();
    querySelector(selector) { return this.children.get(selector) ?? null; }
    setAttribute(name, value) { this.attributes.set(name, value); }
    removeAttribute(name) { this.attributes.delete(name); }
    focus() { document.activeElement = this; }
    append(element) { element.parent = this; }
    prepend(element) { this.append(element); }
    click() { this.dispatchEvent(new Event('click')); }
}

function fixture({ start = false, narrow = false, mode = 'edit', values = new Map() } = {}) {
    const sanctum = new Element();
    const viewer = new Element();
    const doc = new EventTarget();
    const scrolls = [];
    const media = Object.assign(new EventTarget(), { matches: narrow });
    const storage = { getItem: key => values.get(key) ?? null, setItem: (key, value) => values.set(key, value) };
    function add(parent, selector) {
        const element = new Element();
        parent.append(element);
        parent.children.set(selector, element);
        return element;
    }
    function classList() {
        const classes = new Set();
        return { contains: name => classes.has(name), toggle: (name, active) => active ? classes.add(name) : classes.delete(name) };
    }
    globalThis.document = Object.assign(doc, { body: { classList: classList() }, fullscreenElement: null });
    globalThis.window = { matchMedia: () => media, scrollX: 12, scrollY: 34, scrollTo: value => scrolls.push(value) };
    Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: storage });
    sanctum.dataset = { treeMode: mode };
    sanctum.classList = classList();
    sanctum.closest = () => start ? viewer : null;
    viewer.closest = () => sanctum;
    const rail = add(viewer, '.ar-tree-rail');
    const detail = new Element();
    const stage = add(viewer, '.ar-tree-display-home');
    const toolbar = add(viewer, '[data-tree-toolbar-display]');
    const map = add(viewer, '.ar-tree-map-tools');
    const search = add(viewer, '[data-tree-search]');
    const classes = add(viewer, '.ar-tree-class-switch');
    const toolbarSearch = add(viewer, '[data-tree-toolbar-search]');
    add(viewer, '[data-tree-toolbar-classes]');
    const options = add(viewer, '[data-tree-display-options]');
    const expand = add(options, '[data-tree-expand]');
    const label = add(expand, '[data-tree-expand-label]');
    const escapeNote = add(options, '.ar-tree-fullscreen-escape');
    escapeNote.id = 'tree-fullscreen-escape';
    const hint = add(options, '[data-tree-fullscreen-hint]');
    const dismiss = add(hint, '[data-tree-fullscreen-dismiss]');
    hint.hidden = true;
    add(options, '[data-tree-detail-toggle]');
    const toolsToggle = add(viewer, '[data-tree-full-tools]');
    doc.activeElement = expand;
    const lifecycle = new AbortController();
    const initialize = state => initializeFullscreen(viewer, { detail, setDetailVisible: visible => { detail.hidden = !visible; }, signal: lifecycle.signal, state });
    const escape = () => doc.dispatchEvent(Object.assign(new Event('keydown', { cancelable: true }), { key: 'Escape' }));
    return { sanctum, rail, detail, stage, toolbar, map, search, classes, toolbarSearch, options, expand, label, escapeNote, hint, dismiss, toolsToggle, initialize, escape, scrolls, lifecycle };
}

test('shows desktop guidance for five seconds and records it only once', t => {
    t.mock.timers.enable({ apis: ['setTimeout'] });
    const values = new Map();
    const mobile = fixture({ narrow: true, start: true, values });
    mobile.initialize();
    assert.equal(mobile.hint.hidden, true);
    assert.equal(mobile.sanctum.classList.contains('is-expanded'), false);
    mobile.lifecycle.abort();

    const desktop = fixture({ values });
    desktop.initialize();
    assert.equal(desktop.hint.hidden, false);
    assert.equal(desktop.label.textContent, '全画面で編集');
    t.mock.timers.tick(4999);
    assert.equal(desktop.hint.hidden, false);
    desktop.dismiss.focus();
    t.mock.timers.tick(1);
    assert.equal(desktop.hint.hidden, true);
    assert.equal(document.activeElement, desktop.expand);
    assert.equal(values.get('astralrecord:skilltree-fullscreen-hint'), 'true');
    desktop.lifecycle.abort();

    const next = fixture({ values, mode: 'view' });
    next.initialize();
    assert.equal(next.label.textContent, '全画面で表示');
    assert.equal(next.hint.hidden, true);
    next.lifecycle.abort();
});

test('expands on navigation and restores toolbar, panels and focus on Escape', async () => {
    const page = fixture({ start: true });
    let requests = 0;
    page.sanctum.requestFullscreen = async () => {
        requests++;
        document.fullscreenElement = page.sanctum;
        document.dispatchEvent(new Event('fullscreenchange'));
    };
    document.exitFullscreen = async () => {
        document.fullscreenElement = null;
        document.dispatchEvent(new Event('fullscreenchange'));
    };
    page.detail.hidden = true;
    const fullscreen = page.initialize();
    assert.equal(requests, 0);
    assert.equal(document.body.classList.contains('ar-tree-expanded'), true);
    assert.equal(page.label.textContent, '全画面を終了');
    assert.equal(page.escapeNote.hidden, false);
    assert.equal(page.options.parent, page.toolbar);
    assert.equal(page.search.parent, page.toolbarSearch);
    assert.equal(page.rail.hidden, true);
    assert.equal(page.detail.hidden, false);
    page.toolsToggle.click();
    assert.equal(page.rail.hidden, false);
    page.escape();
    assert.equal(document.body.classList.contains('ar-tree-expanded'), false);
    assert.equal(page.label.textContent, '全画面で編集');
    assert.equal(page.escapeNote.hidden, true);
    assert.equal(page.options.parent, page.stage);
    assert.equal(page.search.parent, page.map);
    assert.equal(page.classes.parent, page.rail);
    assert.equal(page.detail.hidden, true);
    assert.deepEqual(page.scrolls, [{ left: 12, top: 34, behavior: 'instant' }]);
    page.expand.click();
    assert.equal(requests, 1);
    assert.equal(document.body.classList.contains('ar-tree-expanded'), true);
    await document.exitFullscreen();
    assert.equal(document.body.classList.contains('ar-tree-expanded'), false);
    assert.equal(page.label.textContent, '全画面で編集');
    assert.equal(fullscreen.viewState().fullscreenTools, true);
    page.sanctum.requestFullscreen = async () => { throw new Error('Native fullscreen unavailable'); };
    page.expand.click();
    await Promise.resolve();
    assert.equal(document.body.classList.contains('ar-tree-expanded'), true);
    fullscreen.leave(false);
    assert.equal(document.body.classList.contains('ar-tree-expanded'), false);
    page.lifecycle.abort();
});
