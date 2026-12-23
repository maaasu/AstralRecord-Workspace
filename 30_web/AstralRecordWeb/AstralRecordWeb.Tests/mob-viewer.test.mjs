import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readdirSync } from 'node:fs';
import { resolve } from 'node:path';
import { installMobViewers, mobEntityType, mobImagePath } from '../AstralRecordWeb/wwwroot/js/mob-viewer.mjs';

test('known Bukkit entity types resolve to local mob image paths', () => {
    assert.equal(mobEntityType(' zombie '), 'ZOMBIE');
    assert.equal(mobEntityType('parched'), 'PARCHED');
    assert.equal(mobImagePath('PARCHED'), '/images/mobs/parched.png');
    assert.equal(mobImagePath('WITHER_SKELETON'), '/images/mobs/wither_skeleton.png');
    assert.equal(mobImagePath('WITCH'), '/images/mobs/witch.png');
});

test('every current enemy and boss image path is a bundled PNG', () => {
    for (const type of ['BLAZE', 'BREEZE', 'CAMEL', 'ENDER_DRAGON', 'EVOKER', 'HUSK', 'IRON_GOLEM', 'PARCHED', 'PARROT', 'PIG', 'PIGLIN', 'SHEEP', 'SKELETON', 'SPIDER', 'STRAY', 'TURTLE', 'WITCH', 'WITHER_SKELETON', 'WOLF', 'ZOMBIE']) {
        const imagePath = mobImagePath(type);
        assert.ok(imagePath, `${type} has an image path`);
        assert.ok(existsSync(resolve('30_web/AstralRecordWeb/AstralRecordWeb/wwwroot', `.${imagePath}`)), `${type} image exists`);
    }
});

test('entity types cannot form arbitrary image paths', () => {
    for (const value of ['../secret', 'https://example.org/mob', 'ZOMBIE?x=1', '<img>', '', 'UNKNOWN_ENTITY']) {
        assert.equal(mobEntityType(value), null);
        assert.equal(mobImagePath(value), null);
    }
});

test('a bundled mob ID takes precedence over the entity type, including an entity without a base image', () => {
    assert.equal(mobImagePath('ZOMBIE', 'eriva_camouflage_zombie'), '/images/mobs/id/eriva_camouflage_zombie.png');
    assert.equal(mobImagePath('BOGGED', 'charon_ferryman'), '/images/mobs/id/charon_ferryman.png');
    assert.equal(mobImagePath('ZOMBIE', 'unknown_mob'), '/images/mobs/zombie.png');
    assert.equal(mobImagePath('BOGGED', 'unknown_mob'), null);
});

test('the bundled ID portraits are allowlisted and unrecognized IDs cannot form image paths', () => {
    const images = readdirSync(resolve('30_web/AstralRecordWeb/AstralRecordWeb/wwwroot/images/mobs/id'));
    assert.ok(images.length > 0);
    for (const file of images) {
        assert.equal(mobImagePath(null, file.slice(0, -4)), `/images/mobs/id/${file}`);
    }
    for (const id of ['../../zombie', 'eriva_camouflage_zombie.png', 'https://example.org/mob', '__proto__']) {
        assert.equal(mobImagePath(null, id), null);
        assert.equal(mobImagePath('ZOMBIE', id), '/images/mobs/zombie.png');
    }
});

test('a failed ID image retries the entity image before showing the fallback', (context) => {
    const fallback = { hidden: true };
    const target = {
        dataset: { mobId: 'eriva_camouflage_zombie', entityType: 'ZOMBIE' },
        closest: () => null,
        querySelector: () => fallback,
        hasAttribute: () => false,
        append(image) { image.parentElement = this; },
    };
    const image = new EventTarget();
    image.remove = () => { image.parentElement = null; };
    globalThis.window = {};
    globalThis.document = {
        querySelectorAll: selector => selector === '[data-mob-viewer]' ? [target] : [],
        createElement: () => image,
    };
    context.after(() => {
        delete globalThis.document;
        delete globalThis.window;
    });

    installMobViewers();
    assert.equal(image.src, '/images/mobs/id/eriva_camouflage_zombie.png');
    image.dispatchEvent(new Event('error'));
    assert.equal(image.src, '/images/mobs/zombie.png');
    assert.equal(fallback.hidden, true);
    image.dispatchEvent(new Event('error'));
    assert.equal(target.dataset.mobVisualState, 'unavailable');
    assert.equal(fallback.hidden, false);
});

test('equipped and held-weapon mobs resolve to dedicated portraits', () => {
    assert.equal(mobImagePath('STRAY', 'moss_tomb_elite_stalker'), '/images/mobs/id/moss_tomb_elite_stalker.png');
    assert.equal(mobImagePath('WITHER_SKELETON', 'moss_tomb_elite_warden'), '/images/mobs/id/moss_tomb_elite_warden.png');
    assert.equal(mobImagePath('SKELETON', 'moss_tomb_ruin_guard'), '/images/mobs/id/moss_tomb_ruin_guard.png');
    assert.equal(mobImagePath('SKELETON', 'moss_tomb_ruin_archer'), '/images/mobs/id/moss_tomb_ruin_archer.png');
    assert.equal(mobImagePath('SKELETON', 'arneria_nightbone'), '/images/mobs/id/arneria_nightbone.png');
    assert.equal(mobImagePath('SKELETON', 'arneria_wall_archer'), '/images/mobs/id/arneria_wall_archer.png');
});
