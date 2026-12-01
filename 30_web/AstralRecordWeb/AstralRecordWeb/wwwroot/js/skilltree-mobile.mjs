export const mobileTreeQuery = '(max-width: 860px)';

export function sheetGesture(state, distance) {
    if (distance <= -36) return 'large';
    if (distance >= 96 || (distance >= 36 && state === 'small')) return 'closed';
    if (distance >= 36) return 'small';
    return state;
}

export function visibleMapCenter(mapTop, mapBottom, visibleTop, visibleBottom) {
    const top = Math.max(mapTop, visibleTop);
    const bottom = Math.min(mapBottom, visibleBottom);
    if (bottom <= top) return (mapBottom - mapTop) / 2;
    return (top + bottom) / 2 - mapTop;
}

let hintSeen = false;

export function initializeMobileTree(viewer, { detail, viewport, focusSelection, setDesktopDetail, leaveExpanded, state, signal }) {
    const query = selector => viewer.querySelector(selector);
    const media = window.matchMedia(mobileTreeQuery);
    const narrowMap = window.matchMedia('(width < 600px)');
    const inline = Boolean(viewer.closest('.ar-tree-inline-editor'));
    const tools = query('[data-tree-tools]');
    const toolsSheet = query('.ar-tree-tools-sheet');
    const toolsDetail = query('[data-tree-tools-detail]');
    const grip = query('[data-tree-sheet-grip]');
    const more = query('[data-tree-more]');
    const moreActions = query('.ar-tree-more-actions');
    const tray = query('.ar-tree-tray');
    const hint = query('[data-tree-gesture-hint]');
    const notices = query('.ar-tree-notices');
    const minimapToggle = query('[data-tree-tools-minimap]');
    const options = [...viewer.querySelectorAll('[data-editor-source-label], [data-editor-status-label]')];
    let active = false, sheet = 'closed', opener, gesture, skipClick = false;
    let toolsOpen = false, moreOpen = false, hintTimer, toastTimer;
    let minimapOverride = state?.minimapOverride;
    let desktopDetail = state?.detailVisible ?? true;

    const on = (target, name, callback, extra) => target?.addEventListener(name, callback, { ...extra, signal });
    const focus = target => target?.focus({ preventScroll: true });
    const wantsChoice = () => options.some(option => !option.hidden);
    const setTools = (open, restore = false) => {
        toolsOpen = active && open;
        toolsSheet.inert = active && !toolsOpen;
        tools.setAttribute('aria-expanded', String(toolsOpen));
        if (toolsOpen) focus(query('[data-tree-tools-close]'));
        else if (restore) focus(tools);
    };
    const setMore = (open, restore = false) => {
        if (!more) return;
        moreOpen = active && open;
        moreActions.inert = active && !moreOpen;
        more.setAttribute('aria-expanded', String(moreOpen));
        if (moreOpen) focus(moreActions.querySelector('button:not(:disabled, [hidden])'));
        else if (restore) focus(more);
    };
    const renderMinimap = () => {
        const visible = minimapOverride ?? !narrowMap.matches;
        viewer.classList.toggle('is-minimap-visible', visible);
        minimapToggle.setAttribute('aria-pressed', String(visible));
        minimapToggle.textContent = visible ? 'ミニマップを隠す' : 'ミニマップを表示';
    };
    const mapBottom = () => Math.min(window.innerHeight,
        tray?.getBoundingClientRect().top ?? Infinity,
        sheet === 'closed' ? Infinity : detail.getBoundingClientRect().top);
    const updateMapControls = () => {
        if (!active) return;
        const rect = viewport.getBoundingClientRect();
        const overlap = Math.max(0, Math.min(rect.height, rect.bottom - mapBottom()));
        viewer.style.setProperty('--tree-map-obscured', overlap + 'px');
        viewer.style.setProperty('--tree-open-sheet-height', (sheet === 'closed' ? 0 : detail.offsetHeight) + 'px');
    };
    const setSheet = (next, restore = false) => {
        if (!active) return;
        const changed = sheet !== next;
        sheet = next;
        detail.dataset.sheetState = sheet;
        detail.hidden = sheet === 'closed';
        toolsDetail.textContent = detail.hidden ? '詳細を表示' : '詳細を隠す';
        toolsDetail.setAttribute('aria-expanded', String(!detail.hidden));
        grip.setAttribute('aria-expanded', String(sheet === 'large'));
        grip.setAttribute('aria-label', sheet === 'large' ? 'ノード詳細を縮める' : 'ノード詳細を広げる');
        if (changed) detail.scrollTop = 0;
        updateMapControls();
        if (sheet !== 'closed' && changed) focusSelection();
        if (restore && sheet === 'closed') focus(opener?.isConnected && opener.getClientRects().length ? opener : viewport);
    };
    const showToast = () => {
        if (!active || !notices) return;
        clearTimeout(toastTimer);
        notices.classList.toggle('is-toast-visible', Boolean(notices.textContent.trim()));
        toastTimer = setTimeout(() => notices.classList.remove('is-toast-visible'), 4000);
    };
    const showHint = () => {
        const key = 'astral-skilltree-touch-hint';
        try {
            if (localStorage.getItem(key)) return;
            localStorage.setItem(key, '1');
        } catch { /* The hint can still be limited to once per page. */ }
        if (hintSeen) return;
        hintSeen = true;
        hint.hidden = false;
        hintTimer = setTimeout(() => { hint.hidden = true; }, 3000);
    };
    const sync = () => {
        const wasActive = active;
        active = media.matches && !inline;
        if (active && !wasActive) {
            leaveExpanded();
            if (!state?.mobileSheet) desktopDetail = !detail.hidden;
        }
        viewer.classList.toggle('is-mobile-tree', active);
        const restoreFocus = !active && [detail, toolsSheet, moreActions].some(element => element?.contains(document.activeElement));
        setTools(false);
        setMore(false);
        if (active) {
            renderMinimap();
            setSheet(state?.mobileSheet ?? 'closed');
            showHint();
            showToast();
        } else {
            delete detail.dataset.sheetState;
            sheet = 'closed';
            hint.hidden = true;
            notices?.classList.remove('is-toast-visible');
            viewer.style.removeProperty('--tree-map-obscured');
            viewer.style.removeProperty('--tree-open-sheet-height');
            if (wasActive) setDesktopDetail(desktopDetail);
            if (restoreFocus && wasActive) focus(viewport);
        }
        state = undefined;
    };

    on(tools, 'click', () => {
        const open = !toolsOpen;
        if (open) setMore(false);
        setTools(open, !open);
    });
    on(query('[data-tree-tools-close]'), 'click', () => setTools(false, true));
    on(toolsDetail, 'click', () => {
        if (sheet === 'closed') {
            opener = tools;
            setTools(false);
            setSheet(wantsChoice() ? 'large' : 'small');
            focus(grip);
        } else {
            setSheet('closed');
            setTools(false, true);
        }
    });
    for (const name of ['reset', 'home']) {
        on(query('[data-tree-tools-' + name + ']'), 'click', () => {
            setTools(false, true);
            query('[data-tree-' + name + ']').click();
        });
    }
    on(minimapToggle, 'click', () => {
        minimapOverride = minimapToggle.getAttribute('aria-pressed') !== 'true';
        renderMinimap();
    });
    on(more, 'click', () => {
        if (!moreOpen) setTools(false);
        setMore(!moreOpen, moreOpen);
    });
    on(moreActions, 'click', event => {
        if (moreOpen && event.target.closest('button:not(:disabled)')) setMore(false, true);
    });
    on(document, 'click', event => {
        if (moreOpen && !moreActions.contains(event.target) && !more.contains(event.target))
            setMore(false, moreActions.contains(document.activeElement));
    });
    on(query('[data-tree-sheet-close]'), 'click', () => setSheet('closed', true));
    on(grip, 'click', event => {
        if (skipClick && event.detail !== 0) return;
        setSheet(sheet === 'large' ? 'small' : 'large');
    });
    on(grip, 'pointerdown', event => {
        if (!active || event.button !== 0 || gesture) return;
        skipClick = false;
        gesture = { id: event.pointerId, y: event.clientY };
        grip.setPointerCapture(event.pointerId);
    });
    on(grip, 'pointerup', event => {
        if (gesture?.id !== event.pointerId) return;
        const distance = event.clientY - gesture.y;
        const next = sheetGesture(sheet, distance);
        gesture = null;
        skipClick = Math.abs(distance) >= 36;
        if (next !== sheet) setSheet(next, next === 'closed');
    });
    on(grip, 'lostpointercapture', () => { gesture = null; });
    on(viewer, 'keydown', event => {
        if (event.key !== 'Escape' || event.defaultPrevented || query('dialog[open]')) return;
        if (moreOpen) setMore(false, true);
        else if (toolsOpen) setTools(false, true);
        else if (sheet !== 'closed') setSheet('closed', true);
        else return;
        event.preventDefault();
    });

    const observer = new MutationObserver(records => {
        if (!active) return;
        if (sheet === 'small' && records.some(record => record.attributeName === 'hidden' && record.oldValue !== null && !record.target.hidden))
            setSheet('large');
        if (records.some(record => notices?.contains(record.target))) showToast();
    });
    for (const option of options) observer.observe(option, { attributeFilter: ['hidden'], attributeOldValue: true });
    if (notices) observer.observe(notices, { subtree: true, childList: true, characterData: true });
    signal.addEventListener('abort', () => {
        observer.disconnect();
        clearTimeout(toastTimer);
        clearTimeout(hintTimer);
    }, { once: true });
    on(media, 'change', sync);
    on(narrowMap, 'change', renderMinimap);
    on(window, 'scroll', updateMapControls, { passive: true });
    on(window, 'resize', updateMapControls, { passive: true });

    return {
        sync, updateMapControls,
        active: () => active,
        isInteracting: () => Boolean(gesture),
        detailVisible: () => active ? desktopDetail : !detail.hidden,
        viewState: () => ({ mobileSheet: sheet, minimapOverride }),
        centerY: () => {
            const rect = viewport.getBoundingClientRect();
            const navbar = document.querySelector('.ar-navbar');
            return visibleMapCenter(rect.top, rect.bottom, navbar?.getBoundingClientRect().bottom ?? 0, mapBottom());
        },
        openDetail: (source, requested = 'small') => {
            if (!active) return;
            const openedFromTools = toolsOpen;
            if (openedFromTools) setTools(false);
            setMore(false);
            if (openedFromTools || source && !detail.contains(source)) opener = openedFromTools ? tools : source;
            setSheet(wantsChoice() ? 'large' : requested);
            focus(grip);
        }
    };
}
