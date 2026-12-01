import { mobileTreeQuery } from './skilltree-mobile.mjs';

const storageKey = 'astralrecord:skilltree-fullscreen-panels';
const hintKey = 'astralrecord:skilltree-fullscreen-hint';
const expandedViews = new WeakMap();
let hintSeen = false;

export function initializeFullscreen(viewer, { detail, setDetailVisible, state, signal }) {
    const sanctum = viewer.closest('.ar-tree-sanctum');
    const classes = viewer.querySelector('.ar-tree-class-switch');
    const search = viewer.querySelector('[data-tree-search]');
    const options = viewer.querySelector('[data-tree-display-options]');
    const expand = options.querySelector('[data-tree-expand]');
    const label = expand.querySelector('[data-tree-expand-label]');
    const escapeNote = options.querySelector('.ar-tree-fullscreen-escape');
    const hint = options.querySelector('[data-tree-fullscreen-hint]');
    const dismiss = hint.querySelector('[data-tree-fullscreen-dismiss]');
    const mobile = window.matchMedia(mobileTreeQuery);
    const detailToggle = options.querySelector('[data-tree-detail-toggle]');
    const toolsToggle = viewer.querySelector('[data-tree-full-tools]');
    const rail = viewer.querySelector('.ar-tree-rail');
    const isExpanded = () => sanctum.classList.contains('is-expanded');
    let nativeFullscreen = document.fullscreenElement === sanctum;
    let desktopDetail = state?.desktopDetail ?? state?.detailVisible ?? true;
    let hintTimer;
    let saved;
    try { saved = JSON.parse(localStorage.getItem(storageKey)); } catch { /* Storage is optional. */ }
    let toolsOpen = state?.fullscreenTools ?? saved?.tools ?? false;
    let fullscreenDetail = state?.fullscreenDetail ?? saved?.detail ?? true;

    const remember = () => {
        try { localStorage.setItem(storageKey, JSON.stringify({ tools: toolsOpen, detail: fullscreenDetail })); }
        catch { /* The current view retains both settings. */ }
    };
    const renderTools = () => {
        rail.hidden = isExpanded() && !toolsOpen;
        toolsToggle.textContent = toolsOpen ? '地図ツールを隠す' : '地図ツール';
        toolsToggle.setAttribute('aria-expanded', String(toolsOpen));
    };
    const placeControls = () => {
        if (isExpanded()) {
            viewer.querySelector('[data-tree-toolbar-classes]').append(classes);
            viewer.querySelector('[data-tree-toolbar-search]').append(search);
            viewer.querySelector('[data-tree-toolbar-display]').append(options);
        } else {
            rail.prepend(classes);
            viewer.querySelector('.ar-tree-map-tools').prepend(search);
            viewer.querySelector('.ar-tree-display-home').append(options);
        }
    };
    const render = () => {
        const expanded = isExpanded();
        label.textContent = expanded ? '全画面を終了' : sanctum.dataset.treeMode === 'edit' ? '全画面で編集' : '全画面で表示';
        expand.setAttribute('aria-pressed', String(expanded));
        escapeNote.hidden = !expanded;
        if (expanded) expand.setAttribute('aria-describedby', escapeNote.id);
        else expand.removeAttribute('aria-describedby');
        renderTools();
    };
    const closeHint = (restoreFocus = false) => {
        clearTimeout(hintTimer);
        hint.hidden = true;
        if (restoreFocus && document.activeElement === dismiss) expand.focus({ preventScroll: true });
    };
    const setExpanded = (expanded, restoreFocus = true) => {
        if (expanded === isExpanded()) return;
        if (expanded) {
            closeHint();
            desktopDetail = !detail.hidden;
            expandedViews.set(sanctum, { focus: document.activeElement, x: window.scrollX, y: window.scrollY });
        }
        sanctum.classList.toggle('is-expanded', expanded);
        document.body.classList.toggle('ar-tree-expanded', expanded);
        placeControls();
        render();
        setDetailVisible(expanded ? fullscreenDetail : desktopDetail);
        if (expanded && restoreFocus) expand.focus({ preventScroll: true });
        if (!expanded) {
            const previous = expandedViews.get(sanctum);
            if (restoreFocus) {
                (previous?.focus?.isConnected ? previous.focus : expand).focus({ preventScroll: true });
                if (previous) window.scrollTo({ left: previous.x, top: previous.y, behavior: 'instant' });
            }
            expandedViews.delete(sanctum);
            if (document.fullscreenElement === sanctum) void document.exitFullscreen().catch(() => {});
        }
    };

    expand.addEventListener('click', () => {
        if (mobile.matches) return;
        const enter = !isExpanded();
        setExpanded(enter);
        if (enter && sanctum.requestFullscreen) {
            void sanctum.requestFullscreen().then(() => {
                if (!isExpanded() && document.fullscreenElement === sanctum) return document.exitFullscreen();
            }).catch(() => { /* CSS fullscreen remains active. */ });
        }
    }, { signal });
    dismiss.addEventListener('click', () => closeHint(true), { signal });
    mobile.addEventListener('change', () => { if (mobile.matches) closeHint(); }, { signal });
    signal.addEventListener('abort', () => closeHint(), { once: true });
    toolsToggle.addEventListener('click', () => { toolsOpen = !toolsOpen; renderTools(); remember(); }, { signal });
    detailToggle.addEventListener('click', () => {
        if (isExpanded()) { fullscreenDetail = !detail.hidden; remember(); }
    }, { signal });
    document.addEventListener('fullscreenchange', () => {
        const active = document.fullscreenElement === sanctum;
        if (nativeFullscreen && !active) setExpanded(false);
        nativeFullscreen = active;
    }, { signal });
    document.addEventListener('keydown', event => {
        if (!isExpanded() || event.defaultPrevented || sanctum.querySelector('dialog[open]')) return;
        if (viewer.inert) {
            if (event.key === 'Tab') event.preventDefault();
            return;
        }
        if (event.key === 'Escape') { event.preventDefault(); setExpanded(false); }
        else if (event.key === 'Tab') {
            const focusable = [...sanctum.querySelectorAll('button, input, select, a[href], summary, [tabindex="0"]')]
                .filter(element => !element.disabled && element.tabIndex >= 0 && element.getClientRects().length
                    && getComputedStyle(element).visibility !== 'hidden');
            const first = focusable[0], last = focusable.at(-1);
            if (event.shiftKey && (document.activeElement === first || !sanctum.contains(document.activeElement))) {
                event.preventDefault(); last?.focus({ preventScroll: true });
            } else if (!event.shiftKey && (document.activeElement === last || !sanctum.contains(document.activeElement))) {
                event.preventDefault(); first?.focus({ preventScroll: true });
            }
        }
    }, { signal });

    render();
    if (isExpanded()) { placeControls(); setDetailVisible(fullscreenDetail); }
    options.hidden = false;
    if (!state && !mobile.matches && sanctum.closest('[data-tree-start-fullscreen="true"]')) {
        // A navigation can open the fixed layout before a browser fullscreen gesture is available.
        setExpanded(true);
    } else if (!mobile.matches && !isExpanded() && !hintSeen) {
        try { hintSeen = localStorage.getItem(hintKey) === 'true'; } catch { /* Storage is optional. */ }
        if (!hintSeen) {
            hintSeen = true;
            try { localStorage.setItem(hintKey, 'true'); } catch { /* This visit still shows the hint once. */ }
            hint.hidden = false;
            hintTimer = setTimeout(() => closeHint(true), 5000);
        }
    }
    return {
        leave: (restoreFocus = true) => setExpanded(false, restoreFocus),
        viewState: () => ({ desktopDetail, fullscreenDetail, fullscreenTools: toolsOpen })
    };
}
