(() => {
    'use strict';

    const main = document.querySelector('main#main-content');
    const hub = main?.querySelector('[data-player-hub]');
    const status = main?.querySelector('[data-player-hub-status]');
    let content = main?.querySelector('[data-player-hub-content]');
    if (!hub || !content || !status || !window.fetch || !window.history.pushState
        || !window.AbortSignal?.any || !window.AbortSignal?.timeout) return;

    const tiles = new Map([...hub.querySelectorAll('[data-hub-page]')].map(link => [link.dataset.hubPage, link]));
    const overview = tiles.get('/MyPage');
    const tree = tiles.get('/SkillTree/Index');
    const hubScroll = hub.querySelector('nav');
    let renderedUrl = new URL(location.href);
    let pending, revision = 0;
    let pageReady = document.readyState === 'loading'
        ? new Promise(resolve => document.addEventListener('DOMContentLoaded', resolve, { once: true }))
        : Promise.resolve();

    function revealCurrentTile() {
        const current = hub.querySelector('[aria-current="page"]');
        if (!current || !hubScroll.clientWidth) return;
        const tile = current.getBoundingClientRect();
        const row = hubScroll.getBoundingClientRect();
        if (tile.left < row.left) hubScroll.scrollLeft += tile.left - row.left - 8;
        else if (tile.right > row.right) hubScroll.scrollLeft += tile.right - row.right + 8;
    }

    async function fetchPage(url, signal) {
        const response = await fetch(url, { credentials: 'same-origin', cache: 'no-store', signal });
        if (!response.ok || response.redirected) throw new Error('プレイヤー画面を取得できません。');
        const page = new DOMParser().parseFromString(await response.text(), 'text/html');
        const nextContent = page.querySelector('main#main-content > [data-player-hub-content]');
        const nextHub = page.querySelector('main#main-content > [data-player-hub]');
        const current = nextHub?.querySelector('[aria-current="page"]');
        if (!nextContent || !current || !tiles.has(current.dataset.hubPage)) throw new Error('プレイヤー画面が見つかりません。');
        return { page, nextContent, nextHub, current };
    }

    async function prepareStyles(page, url, signal) {
        const current = [...document.head.querySelectorAll('link[rel="stylesheet"]')];
        const byUrl = new Map(current.map(link => [link.href, link]));
        const next = new Map(), added = [], ready = [];
        // Some pages declare their styles alongside the content.
        for (const source of page.querySelectorAll('link[rel="stylesheet"]')) {
            const href = new URL(source.getAttribute('href'), url).href;
            if (next.has(href)) continue;
            const existing = byUrl.get(href);
            if (existing) {
                next.set(href, existing);
                continue;
            }
            const link = document.importNode(source);
            const media = link.media;
            link.href = href;
            link.media = 'not all';
            ready.push(new Promise((resolve, reject) => {
                link.onload = resolve;
                link.onerror = () => reject(new Error('ページのスタイルを取得できません。'));
                signal.addEventListener('abort', () => reject(signal.reason), { once: true });
            }));
            document.head.append(link);
            added.push({ link, media });
            next.set(href, link);
        }
        try {
            await Promise.all(ready);
            signal.throwIfAborted();
        } catch (error) {
            for (const { link } of added) link.remove();
            throw error;
        }
        return () => {
            for (const link of current) if (next.get(link.href) !== link) link.remove();
            let previous;
            for (const link of next.values()) {
                if (previous && !(previous.compareDocumentPosition(link) & Node.DOCUMENT_POSITION_FOLLOWING)) previous.after(link);
                previous = link;
            }
            for (const { link, media } of added) link.media = media;
        };
    }

    async function runPageScripts(sources, url, visit) {
        const scripts = sources.filter(script => {
            const type = script.type.toLowerCase();
            return !script.hasAttribute('data-player-hub-shell')
                && ['', 'module', 'text/javascript', 'application/javascript'].includes(type);
        });
        for (const source of scripts) {
            const script = document.createElement('script');
            for (const { name, value } of source.attributes) script.setAttribute(name, value);
            if (source.hasAttribute('src')) {
                const src = new URL(source.getAttribute('src'), url);
                if (script.type === 'module') src.searchParams.set('hub', String(visit));
                script.src = src.href;
            } else script.textContent = source.textContent;

            const loaded = script.src || script.type === 'module' ? new Promise((resolve, reject) => {
                script.onload = resolve;
                script.onerror = () => reject(new Error('ページのスクリプトを初期化できません。'));
            }) : Promise.resolve();
            content.append(script);
            await loaded;
        }
    }

    function selectTile(nextHub, current) {
        const nextTree = nextHub.querySelector('[data-hub-page="/SkillTree/Index"]');
        tree.href = nextTree.getAttribute('href');
        tree.dataset.hubTreeFallback = nextTree.dataset.hubTreeFallback;
        for (const [page, tile] of tiles) {
            if (page === current.dataset.hubPage) tile.setAttribute('aria-current', 'page');
            else tile.removeAttribute('aria-current');
        }
        document.querySelectorAll('.ar-navbar a, #site-menu a').forEach(link => {
            if (link.pathname !== overview.pathname || link.hash) return;
            if (current.dataset.hubPage === overview.dataset.hubPage) link.setAttribute('aria-current', 'page');
            else link.removeAttribute('aria-current');
        });
        revealCurrentTile();
    }

    function focusPage(hash) {
        const heading = content.querySelector('h1') ?? content.querySelector('h2') ?? content;
        if (!heading.hasAttribute('tabindex')) heading.tabIndex = -1;
        heading.focus({ preventScroll: true });
        const anchor = hash && document.getElementById(decodeURIComponent(hash.slice(1)));
        if (anchor && content.contains(anchor)) anchor.scrollIntoView({ behavior: 'instant' });
        else window.scrollTo({ top: 0, left: 0, behavior: 'instant' });
        status.textContent = document.title;
    }

    async function navigate(url, { push, resolveTree = false }) {
        pending?.abort();
        const controller = new AbortController();
        pending = controller;
        const visit = ++revision;
        const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(15000)]);
        const requestedUrl = url;
        hub.classList.add('is-loading');
        status.textContent = '';
        try {
            let result = await fetchPage(url, signal);
            if (resolveTree) {
                const editorLink = result.nextHub.querySelector('[data-hub-page="/SkillTree/Index"][data-hub-tree-fallback="false"]');
                if (editorLink) {
                    url = new URL(editorLink.getAttribute('href'), url);
                    result = await fetchPage(url, signal);
                }
            }
            const replacing = pageReady.then(async () => {
                signal.throwIfAborted();
                const { nextContent, nextHub, page, current } = result;
                const applyStyles = await prepareStyles(page, url, signal);
                if (push && location.href !== url.href) history.pushState(null, '', url);
                const scripts = [...page.querySelectorAll('script')];
                content.dispatchEvent(new Event('playerhub:dispose'));
                nextContent.querySelectorAll('script:not([type="application/json"]), link[rel="stylesheet"]').forEach(element => element.remove());
                content.replaceWith(nextContent);
                content = nextContent;
                applyStyles();
                renderedUrl = url;
                document.title = page.title;
                selectTile(nextHub, current);
                content.querySelectorAll('[data-player-avatar]').forEach(image => {
                    image.addEventListener('error', () => { image.hidden = true; }, { once: true });
                    if (image.complete && !image.naturalWidth) image.hidden = true;
                });
                focusPage(url.hash);
                content.dispatchEvent(new Event('playerhub:ready', { bubbles: true }));
                await runPageScripts(scripts, url, visit);
            });
            pageReady = replacing.catch(() => {});
            await replacing;
        } catch {
            if (!controller.signal.aborted) {
                if (push) location.assign(renderedUrl === url ? url : requestedUrl);
                else location.reload();
            }
        } finally {
            if (pending === controller) {
                pending = undefined;
                hub.classList.remove('is-loading');
            }
        }
    }

    main.addEventListener('click', event => {
        const link = event.target.closest('a[href]');
        if (!link || event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey
            || event.shiftKey || event.altKey || link.hasAttribute('target') || link.hasAttribute('download')) return;
        const url = new URL(link.href);
        if (url.origin !== location.origin) return;
        const detailLink = content.contains(link) && !url.searchParams.has('handler') &&
            ['/Bestiary/Index', '/Players/Index', '/Market/Index'].some(page => {
                const base = tiles.get(page).pathname.replace(/\/$/, '').toLowerCase();
                const path = url.pathname.replace(/\/$/, '').toLowerCase();
                if (path === base) return true;
                return path.startsWith(base + '/') && (page === '/Market/Index'
                    ? path === base + '/history' : !path.slice(base.length + 1).includes('/'));
            });
        if (!hub.contains(link) && !link.matches('[data-player-hub-link], .ar-tree-back') && !detailLink) return;
        const resolveTree = link.dataset.hubTreeFallback === 'true';
        event.preventDefault();
        if (url.href === renderedUrl.href && url.href === location.href && !resolveTree && !pending) return;
        void navigate(url, { push: true, resolveTree });
    });

    window.addEventListener('popstate', () => {
        const url = new URL(location.href);
        if (url.pathname === renderedUrl.pathname && url.search === renderedUrl.search) {
            pending?.abort();
            renderedUrl = url;
            return;
        }
        void navigate(url, { push: false });
    });
    window.addEventListener('resize', revealCurrentTile, { passive: true });
    revealCurrentTile();
})();
