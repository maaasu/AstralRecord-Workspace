(() => {
    'use strict';

    const home = document.querySelector('.ar-home');
    if (!home) return;

    const mobile = window.matchMedia('(max-width: 767px)');
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
    const connection = navigator.connection;
    const dialog = home.querySelector('[data-home-dialog]');
    const automaticMediaAllowed = () => !reducedMotion.matches && !connection?.saveData;
    const motionIsRunning = () => document.body.dataset.motionState === 'running';

    // 背景動画の可視性は、最上部からゲーム紹介までを囲むステージ全体で判定する。
    const scenes = [...home.querySelectorAll('[data-home-video-scene]')].map(region => ({
        region,
        video: region.querySelector('[data-home-video]'),
        poster: region.querySelector('[data-home-poster]'),
        visible: false,
        requested: false,
        failed: false,
        fallback: null,
        request: 0,
    }));

    function canPlay(scene) {
        return scene.visible && automaticMediaAllowed() && motionIsRunning() && !document.hidden && !dialog.open;
    }

    function pause(scene) {
        if (scene.requested) scene.request++;
        scene.requested = false;
        scene.video.autoplay = false;
        scene.video.pause();
    }

    function syncVideo(scene) {
        const { video, poster } = scene;
        if (!canPlay(scene)) {
            pause(scene);
            if (!automaticMediaAllowed() && video.hasAttribute('src')) {
                delete video.dataset.videoReady;
                video.removeAttribute('src');
                video.load();
                scene.fallback = null;
                scene.failed = false;
            }
            return;
        }
        if (scene.requested || scene.failed) return;

        if (video.error && scene.fallback) {
            video.src = scene.fallback;
            scene.fallback = null;
        } else if (!video.hasAttribute('src')) {
            const image = poster.matches('img') ? poster : poster.querySelector('img');
            video.poster = (mobile.matches ? poster.querySelector('source')?.srcset : null) || image.src;
            const { videoMobile, videoDesktop, videoWebm } = video.dataset;
            if (mobile.matches) {
                video.src = videoMobile;
            } else if (videoWebm && video.canPlayType('video/webm; codecs="vp9"')) {
                scene.fallback = videoDesktop;
                video.src = videoWebm;
            } else {
                video.src = videoDesktop;
            }
        }

        video.muted = true;
        video.autoplay = true;
        scene.requested = true;
        const request = ++scene.request;
        video.play().catch(() => {
            if (request !== scene.request || video.error) return;
            pause(scene);
            scene.failed = true;
            delete video.dataset.videoReady;
        });
    }

    scenes.forEach(scene => {
        scene.video.addEventListener('playing', () => {
            if (canPlay(scene)) scene.video.dataset.videoReady = 'true';
            else pause(scene);
        });
        scene.video.addEventListener('error', () => {
            if (!scene.video.hasAttribute('src')) return;
            pause(scene);
            delete scene.video.dataset.videoReady;
            scene.failed = !scene.fallback;
            syncVideo(scene);
        });
    });

    const syncVideos = () => scenes.forEach(syncVideo);
    new MutationObserver(syncVideos).observe(document.body, {
        attributes: true,
        attributeFilter: ['data-motion-state'],
    });
    document.addEventListener('visibilitychange', syncVideos);
    reducedMotion.addEventListener('change', syncVideos);
    connection?.addEventListener?.('change', syncVideos);
    window.addEventListener('pagehide', () => scenes.forEach(pause));
    window.addEventListener('pageshow', syncVideos);
    document.querySelector('[data-motion-toggle]').addEventListener('click', () => {
        if (!motionIsRunning()) return;
        scenes.forEach(scene => {
            if (!scene.failed) return;
            if (scene.video.error) scene.video.removeAttribute('src');
            scene.failed = false;
        });
        syncVideos();
    });

    if ('IntersectionObserver' in window) {
        const sceneByRegion = new Map(scenes.map(scene => [scene.region, scene]));
        const observer = new IntersectionObserver(entries => entries.forEach(entry => {
            const scene = sceneByRegion.get(entry.target);
            scene.visible = entry.isIntersecting;
            syncVideo(scene);
        }));
        scenes.forEach(scene => observer.observe(scene.region));
    } else {
        const syncGeometry = () => scenes.forEach(scene => {
            const rect = scene.region.getBoundingClientRect();
            scene.visible = rect.bottom > 0 && rect.top < window.innerHeight;
            syncVideo(scene);
        });
        window.addEventListener('scroll', syncGeometry, { passive: true });
        window.addEventListener('resize', syncGeometry, { passive: true });
        syncGeometry();
    }

    if ('IntersectionObserver' in window && !reducedMotion.matches && motionIsRunning()) {
        const elements = [...home.querySelectorAll('[data-home-reveal]')];
        const observer = new IntersectionObserver(entries => entries.forEach(entry => {
            if (!entry.isIntersecting) return;
            entry.target.classList.remove('ar-home-reveal');
            entry.target.classList.add('ar-home-entered');
            observer.unobserve(entry.target);
        }), { threshold: .1 });
        elements.forEach(element => {
            element.classList.add('ar-home-reveal');
            observer.observe(element);
        });
        reducedMotion.addEventListener('change', () => {
            if (!reducedMotion.matches) return;
            observer.disconnect();
            elements.forEach(element => element.classList.remove('ar-home-reveal'));
        });
    }

    const fullVideo = dialog.querySelector('video');
    let opener;
    let pointerOnBackdrop = false;
    const onBackdrop = event => {
        const { top, bottom, left, right } = dialog.getBoundingClientRect();
        return event.target === dialog
            && (event.clientX < left || event.clientX >= right || event.clientY < top || event.clientY >= bottom);
    };

    if (!dialog.showModal) return;
    home.querySelectorAll('[data-video-open]').forEach(trigger => {
        trigger.setAttribute('aria-haspopup', 'dialog');
        trigger.addEventListener('click', event => {
            if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
            event.preventDefault();
            opener = trigger;
            // Each trigger may carry its own film; the dialog's own data is the default.
            const film = { ...fullVideo.dataset, ...trigger.dataset };
            const title = dialog.querySelector('[data-video-title]');
            if (title && film.videoTitle) title.textContent = film.videoTitle;
            if (film.videoPoster) fullVideo.poster = film.videoPoster;
            dialog.showModal();
            document.documentElement.classList.add('ar-video-open');
            syncVideos();
            const source = mobile.matches ? film.videoMobile : film.videoDesktop;
            if (fullVideo.getAttribute('src') !== source) fullVideo.src = source;
            fullVideo.play().catch(() => { /* Native controls remain available. */ });
        });
    });
    dialog.querySelector('[data-video-close]').addEventListener('click', () => dialog.close());
    dialog.addEventListener('pointerdown', event => { pointerOnBackdrop = onBackdrop(event); });
    dialog.addEventListener('click', event => {
        if (pointerOnBackdrop && onBackdrop(event)) dialog.close();
        pointerOnBackdrop = false;
    });
    dialog.addEventListener('close', () => {
        fullVideo.pause();
        fullVideo.currentTime = 0;
        document.documentElement.classList.remove('ar-video-open');
        opener?.focus({ preventScroll: true });
        syncVideos();
    });
})();
