(() => {
    'use strict';
    const menu = document.getElementById('site-menu');
    const toggle = document.querySelector('[data-bs-target="#site-menu"]');
    menu?.addEventListener('show.bs.offcanvas', () => toggle?.setAttribute('aria-expanded', 'true'));
    menu?.addEventListener('hidden.bs.offcanvas', () => toggle?.setAttribute('aria-expanded', 'false'));
    menu?.querySelectorAll('a:not([data-logout-open])').forEach(link => link.addEventListener('click', () => {
        window.bootstrap?.Offcanvas.getInstance(menu)?.hide();
    }));

    const dialog = document.getElementById('logout-confirm');
    let logoutTrigger;
    document.querySelectorAll('[data-logout-open]').forEach(link => link.addEventListener('click', event => {
        if (!dialog?.showModal) return; // The /Logout page remains a confirmation without JavaScript.
        event.preventDefault();
        logoutTrigger = link;
        if (menu?.classList.contains('show') || menu?.classList.contains('hiding')) {
            menu.addEventListener('hidden.bs.offcanvas', () => dialog.showModal(), { once: true });
            window.bootstrap?.Offcanvas.getInstance(menu)?.hide();
        } else dialog.showModal();
    }));
    document.querySelector('[data-logout-cancel]')?.addEventListener('click', () => dialog.close());
    dialog?.addEventListener('close', () => {
        (logoutTrigger?.closest('.offcanvas') ? toggle : logoutTrigger)?.focus();
    });

    const motion = matchMedia('(prefers-reduced-motion: reduce)');
    if ('IntersectionObserver' in window && !motion.matches) {
        const observer = new IntersectionObserver(entries => entries.forEach(entry => {
            if (entry.isIntersecting) {
                entry.target.classList.add('ar-revealed');
                observer.unobserve(entry.target);
            }
        }), { threshold: .08 });
        document.querySelectorAll('.ar-feature-card, .ar-world-copy, .ar-discord-panel, .ar-edition-card, .ar-player-card, .ar-legal-shell .ar-terms-section').forEach(element => {
            element.classList.add('ar-reveal-ready');
            observer.observe(element);
        });
        motion.addEventListener('change', () => {
            if (motion.matches) { observer.disconnect(); document.querySelectorAll('.ar-reveal-ready').forEach(e => e.classList.add('ar-revealed')); }
        });
    }

    // Home header center reveal: hide while hero crest is visible at top, reveal on scroll.
    const heroCrest = document.querySelector('.ar-home-crest');
    if (heroCrest && document.body.classList.contains('ar-journal--home')) {
        if ('IntersectionObserver' in window) {
            const crestObserver = new IntersectionObserver(entries => {
                const entry = entries[0];
                if (!entry) return;
                document.body.classList.toggle('is-scrolled-hero', !entry.isIntersecting);
            }, { threshold: 0.05, rootMargin: '-64px 0px 0px 0px' });
            crestObserver.observe(heroCrest);
        } else {
            const syncScroll = () => document.body.classList.toggle('is-scrolled-hero', window.scrollY > 180);
            window.addEventListener('scroll', syncScroll, { passive: true });
            syncScroll();
        }
    }

    // Subtle cursor-responsive 3D parallax on the hero title emblem (desktop fine pointer + running motion only).
    const heroSection = document.querySelector('.ar-home-hero');
    if (heroCrest && heroSection && matchMedia('(hover: hover) and (pointer: fine)').matches) {
        const resetCrest = () => {
            heroCrest.style.setProperty('--ar-crest-tx', '0px');
            heroCrest.style.setProperty('--ar-crest-ty', '0px');
            heroCrest.style.setProperty('--ar-crest-rx', '0deg');
            heroCrest.style.setProperty('--ar-crest-ry', '0deg');
        };
        let frame = 0;
        let targetX = 0;
        let targetY = 0;
        const applyTilt = () => {
            frame = 0;
            const state = document.documentElement.dataset.motionState || document.body.dataset.motionState;
            if (motion.matches || state === 'paused' || state === 'reduced') {
                resetCrest();
                return;
            }
            heroCrest.style.setProperty('--ar-crest-tx', `${(targetX * 6).toFixed(2)}px`);
            heroCrest.style.setProperty('--ar-crest-ty', `${(targetY * 4).toFixed(2)}px`);
            heroCrest.style.setProperty('--ar-crest-rx', `${(-targetY * 2.1).toFixed(2)}deg`);
            heroCrest.style.setProperty('--ar-crest-ry', `${(targetX * 2.4).toFixed(2)}deg`);
        };
        heroSection.addEventListener('pointermove', event => {
            if (event.pointerType && event.pointerType !== 'mouse') return;
            const rect = heroSection.getBoundingClientRect();
            if (!rect.width || !rect.height) return;
            targetX = Math.max(-1, Math.min(1, ((event.clientX - rect.left) / rect.width) * 2 - 1));
            targetY = Math.max(-1, Math.min(1, ((event.clientY - rect.top) / rect.height) * 2 - 1));
            if (!frame) frame = requestAnimationFrame(applyTilt);
        }, { passive: true });
        heroSection.addEventListener('pointerleave', () => {
            targetX = 0;
            targetY = 0;
            if (frame) { cancelAnimationFrame(frame); frame = 0; }
            resetCrest();
        }, { passive: true });
    }

    // Header center server IP click-to-copy with feedback animation.
    document.querySelectorAll('[data-copy-header-ip]').forEach(button => {
        let timer;
        button.addEventListener('click', async () => {
            const ip = button.dataset.ip;
            if (!ip) return;
            try {
                if (navigator.clipboard?.writeText) {
                    await navigator.clipboard.writeText(ip);
                } else {
                    const input = document.createElement('input');
                    input.value = ip;
                    document.body.append(input);
                    input.select();
                    document.execCommand('copy');
                    input.remove();
                }
                button.classList.add('is-copied');
                clearTimeout(timer);
                timer = setTimeout(() => button.classList.remove('is-copied'), 1800);
            } catch {
                // Ignore clipboard denial.
            }
        });
    });
})();
