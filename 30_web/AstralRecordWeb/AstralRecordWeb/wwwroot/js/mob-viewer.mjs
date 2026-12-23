const MOB_ENTITY_TYPES = new Set([
    'BLAZE', 'BREEZE', 'CAMEL', 'CAVE_SPIDER', 'CHICKEN', 'COD', 'COW', 'CREEPER',
    'DOLPHIN', 'DONKEY', 'DROWNED', 'ELDER_GUARDIAN', 'ENDERMAN', 'ENDERMITE',
    'ENDER_DRAGON', 'EVOKER', 'FOX', 'FROG', 'GHAST', 'GIANT', 'GLOW_SQUID',
    'GOAT', 'GUARDIAN', 'HOGLIN', 'HORSE', 'HUSK', 'ILLUSIONER', 'IRON_GOLEM',
    'LLAMA', 'MAGMA_CUBE', 'MOOSHROOM', 'MULE', 'OCELOT', 'PANDA', 'PARROT', 'PHANTOM',
    'PIG', 'PIGLIN', 'PIGLIN_BRUTE', 'PILLAGER', 'POLAR_BEAR', 'PUFFERFISH', 'RABBIT',
    'RAVAGER', 'SALMON', 'SHEEP', 'SHULKER', 'SILVERFISH', 'SKELETON', 'SKELETON_HORSE',
    'SLIME', 'SNIFFER', 'SNOW_GOLEM', 'SPIDER', 'SQUID', 'STRAY', 'STRIDER', 'TADPOLE',
    'TROPICAL_FISH', 'TURTLE', 'VEX', 'VILLAGER', 'VINDICATOR', 'WANDERING_TRADER',
    'WARDEN', 'WITCH', 'WITHER', 'WITHER_SKELETON', 'WOLF', 'ZOGLIN', 'ZOMBIE',
    'ZOMBIE_HORSE', 'ZOMBIE_VILLAGER', 'ZOMBIFIED_PIGLIN', 'PARCHED'
]);

const MOB_IMAGE_URLS = new Map([
    ['BLAZE', '/images/mobs/blaze.png'], ['BREEZE', '/images/mobs/breeze.png'],
    ['CAMEL', '/images/mobs/camel.png'], ['ENDER_DRAGON', '/images/mobs/ender_dragon.png'],
    ['EVOKER', '/images/mobs/evoker.png'], ['HUSK', '/images/mobs/husk.png'],
    ['IRON_GOLEM', '/images/mobs/iron_golem.png'], ['PARCHED', '/images/mobs/parched.png'],
    ['PARROT', '/images/mobs/parrot.png'], ['PIG', '/images/mobs/pig.png'],
    ['PIGLIN', '/images/mobs/piglin.png'], ['SHEEP', '/images/mobs/sheep.png'],
    ['SKELETON', '/images/mobs/skeleton.png'], ['SPIDER', '/images/mobs/spider.png'],
    ['STRAY', '/images/mobs/stray.png'], ['TURTLE', '/images/mobs/turtle.png'],
    ['WITCH', '/images/mobs/witch.png'], ['WITHER_SKELETON', '/images/mobs/wither_skeleton.png'],
    ['WOLF', '/images/mobs/wolf.png'], ['ZOMBIE', '/images/mobs/zombie.png']
]);

export function mobEntityType(value) {
    const type = String(value ?? '').trim().toUpperCase();
    return MOB_ENTITY_TYPES.has(type) ? type : null;
}

const MOB_ID_IMAGES = new Map([
    ['arneria_nightbone', 'equipped'],
    ['arneria_wall_archer', 'equipped'],
    ['charon_ferryman', 'equipped'],
    ['copper_coven_bramble_guard', 'equipped'],
    ['eriva_camouflage_zombie', 'equipped'],
    ['eriva_reed_archer', 'equipped'],
    ['flower_archer_skeleton', 'equipped'],
    ['manor_bough_archer', 'equipped'],
    ['manor_thorn_guard', 'equipped'],
    ['midgard_savanna_sunbird', 'resourcepack'],
    ['mine_bell_knocker', 'equipped'],
    ['morgras', 'resourcepack'],
    ['moss_tomb_elite_stalker', 'equipped'],
    ['moss_tomb_elite_warden', 'equipped'],
    ['moss_tomb_moss_rusher', 'equipped'],
    ['moss_tomb_ruin_archer', 'equipped'],
    ['moss_tomb_ruin_guard', 'equipped'],
    ['orrery_heart_nyxeron', 'resourcepack'],
    ['purple_tree_melza', 'equipped'],
    ['purple_tree_velg', 'equipped'],
    ['selenea_eclipse_witch', 'resourcepack'],
    ['witch_forest_bramble_scarecrow', 'equipped'],
].map(([id, kind]) => [id, {
    path: `/images/mobs/id/${id}.png`,
    caption: kind === 'resourcepack'
        ? 'リソースパックの専用モデルを反映した外観'
        : '装備を反映した外観',
}]));

export function mobImagePath(entityType, mobId) {
    const equipped = MOB_ID_IMAGES.get(mobId);
    if (equipped) return equipped.path;
    const type = mobEntityType(entityType);
    return type ? MOB_IMAGE_URLS.get(type) ?? null : null;
}

function showCaption(target, message) {
    const caption = target.closest('[data-mob-stage]')?.querySelector('[data-mob-visual-caption]');
    if (!caption) return;
    caption.textContent = message;
    caption.hidden = !message;
}

function fallback(target) {
    target.dataset.mobVisualState = 'unavailable';
    showCaption(target, '');
    const existing = target.querySelector('[data-mob-visual-fallback]');
    if (existing) {
        existing.hidden = false;
        return;
    }

    const label = document.createElement('span');
    label.className = target.hasAttribute('data-mob-thumbnail') ? 'mob-thumbnail__fallback' : 'mob-viewer__fallback';
    label.dataset.mobVisualFallback = '';
    label.textContent = '外見画像なし';
    target.append(label);
}

function render(target, imageClass) {
    if (target.dataset.mobVisualState) return;
    const { entityType, mobId, mobName } = target.dataset;
    const equipped = target.hasAttribute('data-mob-use-base-image') ? null : MOB_ID_IMAGES.get(mobId);
    const base = mobImagePath(entityType);
    const src = equipped?.path ?? base;
    if (!src) {
        fallback(target);
        return;
    }

    const image = document.createElement('img');
    image.className = imageClass;
    image.alt = mobName ? `${mobName}の外見` : 'Minecraft のモブの外見';
    image.loading = 'lazy';
    image.decoding = 'async';
    image.referrerPolicy = 'no-referrer';
    let showingEquipped = Boolean(equipped);
    image.addEventListener('load', () => {
        if (image.parentElement !== target) return;
        target.dataset.mobVisualState = 'loaded';
        showCaption(target, showingEquipped ? equipped.caption : '');
        const fallbackLabel = target.querySelector('[data-mob-visual-fallback]');
        if (fallbackLabel) fallbackLabel.hidden = true;
    });
    image.addEventListener('error', () => {
        if (image.parentElement !== target) return;
        if (showingEquipped && base) {
            showingEquipped = false;
            image.src = base;
            return;
        }
        image.remove();
        fallback(target);
    });
    target.dataset.mobVisualState = 'loading';
    target.append(image);
    image.src = src;
}

function observe(selector, imageClass) {
    const targets = [...document.querySelectorAll(selector)];
    if (!('IntersectionObserver' in window)) {
        targets.forEach(target => render(target, imageClass));
        return;
    }

    const observer = new IntersectionObserver(entries => {
        for (const entry of entries) {
            if (!entry.isIntersecting) continue;
            render(entry.target, imageClass);
            observer.unobserve(entry.target);
        }
    }, { rootMargin: '240px 0px' });
    targets.forEach(target => observer.observe(target));
}

export function installMobViewers() {
    observe('[data-mob-viewer]', 'mob-viewer__image');
    observe('[data-mob-thumbnail]', 'mob-thumbnail__image');
}

function installLevelImageSwitch() {
    const selector = document.querySelector('[data-bestiary-level-selector]');
    const target = document.querySelector('[data-mob-viewer]');
    if (!selector || !target || !MOB_ID_IMAGES.has(target.dataset.mobId)) return;

    const standardLevels = new Set([...document.querySelectorAll('[data-mob-standard-equipment="true"]')]
        .map(panel => panel.dataset.level));
    const showLevelImage = () => {
        const useBase = !standardLevels.has(selector.value);
        if (target.hasAttribute('data-mob-use-base-image') === useBase) return;
        target.toggleAttribute('data-mob-use-base-image', useBase);
        if (!target.dataset.mobVisualState) return;
        target.querySelector('.mob-viewer__image')?.remove();
        showCaption(target, '');
        delete target.dataset.mobVisualState;
        render(target, 'mob-viewer__image');
    };
    selector.addEventListener('change', showLevelImage);
    showLevelImage();
}

if (typeof document !== 'undefined') {
    installLevelImageSwitch();
    installMobViewers();
}
