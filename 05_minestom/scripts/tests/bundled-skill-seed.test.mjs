import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { spawnSync } from "node:child_process";
import { copyFile, cp, mkdtemp, readFile, readdir, rm, symlink } from "node:fs/promises";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { fileURLToPath } from "node:url";
import test from "node:test";

const scripts = fileURLToPath(new URL("../", import.meta.url));
const candidate = fileURLToPath(new URL("../../src/main/resources/dev/astralrecord/dev2/feature/scripting/seed/", import.meta.url));
const approvedManifest = "33a3e103a987709541e5f69b21ee8f6e2c614142b7af0831863ed8bfdc101871";
const palette = [
    ["administrator_shield_recharge", "src/skills/administrator-shield-recharge.ts",
        "d0a6724b6e5041c1cdf20c658a1a4c6e844679ca7a044d4609b45f09e582becb"],
    ["adventurer_astral_edge", "src/skills/adventurer-astral-edge.ts",
        "7d3678a31194fd54892dd4d0fca83b0e6e4d69c4104ef4523fa703af1d296d11"],
    ["adventurer_blast_arrow", "src/skills/adventurer-blast-arrow.ts",
        "1e4f14f00577c5e805ac3b18ad82c89e2d1602553eab11850c793d4cb215b3f0"],
    ["adventurer_lightning_bolt", "src/skills/adventurer-lightning-bolt.ts",
        "793437edafc24085935087782b1b16dee70e853202b26b939e68e4f279f0f55e"],
    ["adventurer_mana_burst", "src/skills/adventurer-mana-burst.ts",
        "d74b7c9a9290ed3a29aeca2e58931c75c620fde732da8dca4a6d66025157eaa5"],
    ["adventurer_meditation", "src/skills/adventurer-meditation.ts",
        "ceaa92c97c7c612049f8d170cf3f57b471efbc731eba52d153516906ba7932f2"],
    ["adventurer_quick_shot", "src/skills/adventurer-quick-shot.ts",
        "cfd14ce7f240b064ecfdc53bce0eab83bb1ad64b64528e895c5cca0c4f4e0fe9"],
    ["adventurer_smash", "src/skills/adventurer-smash.ts",
        "0211eff313b0d8def771e331d54839c475b1521407247adee0db602d7771ecba"],
    ["archer_air_shift", "src/skills/archer-air-shift.ts",
        "34a5cfbda6f08f2c1d381c446a2a37f725786c0af4d3f9512233d7b555fc7389"],
    ["archer_heal_arrow_alpha", "src/skills/archer-heal-arrow-alpha.ts",
        "7ccf5d1e9c097c7bd7421fb842521fcafb100ed7c3187ba7326e67a025aaec65"],
    ["archer_starweave_followup", "src/skills/archer-starweave-followup.ts",
        "950b408d5a22b621631b856f29a1310d82e9cf2756a3cbd605c11f1dcd886fa8"],
    ["hunter_arrow_rain", "src/skills/hunter-arrow-rain.ts",
        "c594417ec86f3bea495941c489a62cd7e51c86615a43217a39fc5908857df05e"],
    ["hunter_build_up", "src/skills/hunter-build-up.ts",
        "9467fc4de22e7f6d6de892a6beadd02723333becaced9e1af494d336716dff04"],
    ["hunter_crash_arrow", "src/skills/hunter-crash-arrow.ts",
        "f23a364a3aaeb992947a0482e1073befce34d36a875187d4576fd3a58b6eea19"],
    ["hunter_fade_shot", "src/skills/hunter-fade-shot.ts",
        "5c4e56550fc2a1f56c6824a9b27767ad86bfc50d015fa7f6006098f384814b50"],
    ["hunter_heal_arrow", "src/skills/hunter-heal-arrow.ts",
        "58d342bbe4abf39927ca9ab28012871c45287ba3b9119fa299d401a101d246ab"],
    ["hunter_spell_step", "src/skills/hunter-spell-step.ts",
        "27ce76b55ebfa603579d51a002f25dd95dbad12037a5f6e850c2bf82aaafdb94"],
    ["mage_arcane_flow", "src/skills/mage-arcane-flow.ts",
        "d6fdcf24f93140b75c2545d3b9cf3539d5446ae801ede3fa005adb60d4c317c3"],
    ["mage_fireball", "src/skills/mage-fireball.ts",
        "46a819544668d60752926cbfdeb286236b8d9ff0edd452ca8a8c3b50916ad25b"],
    ["mage_frost_ball", "src/skills/mage-frost-ball.ts",
        "85f67b33ef986f60dd3d9ddd0f6c40c181d424cd47872fcd25d99f9bfc4318da"],
    ["mage_frost_blizzard", "src/skills/mage-frost-blizzard.ts",
        "fb97a1721f5991b227c0c8753bcbdb46b0b0ede6e388d9a395a361b52f55d765"],
    ["mage_heal_aura", "src/skills/mage-heal-aura.ts",
        "42900f2d2200c00a007e755776808673961eff6437d0e2f6cdc69c618e044a06"],
    ["melee_dual_crest", "src/skills/melee-dual-crest.ts",
        "bf20edfbd4a6876f6f6c087e06f95aa5d3707fd2f72ce944f6723ed7a060b03f"],
    ["paladin_defense_conversion", "src/skills/paladin-defense-conversion.ts",
        "52f7db823ea3010c575684ff38b577c4fb955425fc16b7dae667645c03d45138"],
    ["paladin_divine_chaser", "src/skills/paladin-divine-chaser.ts",
        "7320eef19756bcd3c490205f2c778d86936c76f837dedec0675dcda732ad1a1c"],
    ["paladin_guard_convert", "src/skills/paladin-guard-convert.ts",
        "60ac9e24fcf76d3f0b273d18135f972c9d5b80d21d79e91a65eb000e7dfc639e"],
    ["paladin_holy_smash", "src/skills/paladin-holy-smash.ts",
        "e19bbb3bddb554fd1dc11429c90b7e119400911473cf24c12ed392d29e6daa28"],
    ["paladin_holy_smite", "src/skills/paladin-holy-smite.ts",
        "f59634c2dd5b93f7dd4f15d503d1e1d4339f9d7cba4e2c118052bf0fce55e407"],
    ["paladin_shield_impact", "src/skills/paladin-shield-impact.ts",
        "a702a2b952fb3f021c2ec61b767dd62529ed3f29c4ac545bd25b9e8f5ca087fb"],
    ["phantom_archer_curse_weaving", "src/skills/phantom-archer-curse-weaving.ts",
        "550b1e62cc1bfe7ec24423acb1b750258666b7c478c485c75013a66fb45d40a0"],
    ["phantom_archer_shadow_stitch", "src/skills/phantom-archer-shadow-stitch.ts",
        "7930c4e5c08915eac0f1ad5316ab742c7f5bb238c4923193eb56f0a0add5a1d8"],
    ["phantom_archer_soul_pierce", "src/skills/phantom-archer-soul-pierce.ts",
        "13819beb6506a0faba1b7a4993f42a9ffd988843ba20957bd8d6ea9f35e4a0c7"],
    ["phantom_archer_spectral_attunement", "src/skills/phantom-archer-spectral-attunement.ts",
        "17569e3f78c8b6af608db7c1201013a66690f8750e2afe04f9d38c552d3d8614"],
    ["phantom_archer_wraith_step", "src/skills/phantom-archer-wraith-step.ts",
        "c0c6f3ac359f26348597480dcb86ad13344828a3e6928f73febad19e38d6333a"],
    ["sharpshooter_fire_arrow", "src/skills/sharpshooter-fire-arrow.ts",
        "33e47b990bb1fb2f4cc3c32b32f51dd4a5f3ebb16c0ca09de43b5a645f7e5ebe"],
    ["sharpshooter_glacial_trap", "src/skills/sharpshooter-glacial-trap.ts",
        "47cb7c62eb52ccd4ab8d84d4a66c9f8b375a08eda3638e81e612bcdcce368543"],
    ["sharpshooter_ice_arrow", "src/skills/sharpshooter-ice-arrow.ts",
        "1375c8154254279377e3a5303747afaf9f603af9d295139df41aaf3f4181ef82"],
    ["sharpshooter_inheritance_mastery", "src/skills/sharpshooter-inheritance-mastery.ts",
        "7789d24c7e67ecdaa020336c69babdc714b8a9337e058aab20621fa9a33baec6"],
    ["sharpshooter_phantom_shot", "src/skills/sharpshooter-phantom-shot.ts",
        "0ba0196f1a0ea9a19840a20ba990990058a7ca9573749a290793c3144942e738"],
    ["sharpshooter_piercing_line", "src/skills/sharpshooter-piercing-line.ts",
        "11f264acdaf319b550c8f9f8815efccbbbd0591790a8a14ab282c38d7f40e49c"],
    ["sharpshooter_ricochet_arrow", "src/skills/sharpshooter-ricochet-arrow.ts",
        "eb989e5b57d740d13ff4cd8c1942da169750d1758ec0958ae29e6717b19a65ac"],
    ["sharpshooter_spreading_ambition", "src/skills/sharpshooter-spreading-ambition.ts",
        "eb8cad181d6e73fe763a06007fb8765453384d404920c50d7a55c8f400322c10"],
    ["sharpshooter_thermal_break", "src/skills/sharpshooter-thermal-break.ts",
        "13196c1594636946c42f18b3b8c59b701837bda53591c7b40329648eff008a2b"],
    ["swordmaster_blade_tempest", "src/skills/swordmaster-blade-tempest.ts",
        "0e0f716eca867a9898e470c85beb49e98c9c53921655382d0029ce0bc50f90f7"],
    ["swordmaster_crescent_duet", "src/skills/swordmaster-crescent-duet.ts",
        "a1308d14f3a04d07de3d4e39e8b369772ec54105e459d5906410371f77165b4f"],
    ["swordmaster_crimson_drive", "src/skills/swordmaster-crimson-drive.ts",
        "e1263ab193e269affe8c434eff65c26a81a4c89d1337915bb6f4b5581ab09ddf"],
    ["swordmaster_flame_lotus", "src/skills/swordmaster-flame-lotus.ts",
        "1a756d09438fcbd9e2fcf94b98cb70b05f7950c6c3473db5d483ee657da78abf"],
    ["swordmaster_frost_bloom", "src/skills/swordmaster-frost-bloom.ts",
        "8c765c7de7c77af55ff905ad04adb3c2261134990941e7cdb999a66b84858fd3"],
    ["swordmaster_gale_reaper", "src/skills/swordmaster-gale-reaper.ts",
        "509966998ab25450941f27483e1ff768020f80f58caf3be1c8f01d04e32a20b0"],
    ["swordmaster_heartseeker", "src/skills/swordmaster-heartseeker.ts",
        "1c38383aa9fd5634c302f32d5e5bc4a0a8ced35389db705d5211e8bd02a27dd3"],
    ["swordmaster_mirage_retreat", "src/skills/swordmaster-mirage-retreat.ts",
        "6ae81c28767112e4309e79eabb09652bab9c5b13d0dd0db9379df8ef2e8fe0d0"],
    ["swordmaster_overdrive", "src/skills/swordmaster-overdrive.ts",
        "1bda93083acdd91557d3b6b12ea322ccd1bbcd3801511562022b144d3b15d1f3"],
    ["swordmaster_revenge_accel", "src/skills/swordmaster-revenge-accel.ts",
        "d76e27e529a174139250f541c3cc5ca4d9853651d208734e178acda75446f468"],
    ["swordmaster_riposte", "src/skills/swordmaster-riposte.ts",
        "88b21a186eadb58d99091f8e9067c0428cfea707d955049721605daee1cc8116"],
    ["swordmaster_serene_mend", "src/skills/swordmaster-serene-mend.ts",
        "c1b074786835146fcbb235ce0204ec69b9d633052f540d8d7cdf0c9ac88f7740"],
    ["swordmaster_star_cleave", "src/skills/swordmaster-star-cleave.ts",
        "d98ca619cf496820e441e5aa3b22809051279e1dcc66f4afb1710f11e746e5cd"],
    ["swordmaster_thunder_line", "src/skills/swordmaster-thunder-line.ts",
        "e7c1c57e68d1b4b2f9e2d4af4d862528e0c6026925f57b465ac79e4c1e416ce3"],
    ["swordmaster_trinity_edge", "src/skills/swordmaster-trinity-edge.ts",
        "372fea7358107a5cec6b76a1d01dc623ca550e999d639906cb21d4b0b438df82"],
    ["swordmaster_vortex_edge", "src/skills/swordmaster-vortex-edge.ts",
        "37838aadf27c9920f4b69dd99ade206962a4c6ef866bfac612a98c873521d0bb"],
    ["swordsman_bastion_strike", "src/skills/swordsman-bastion-strike.ts",
        "d4a5bf6fa28690cedb72214586c3e9bc3090ad67858d038536cd8ccdad2407cd"],
    ["swordsman_challenging_roar", "src/skills/swordsman-challenging-roar.ts",
        "6f497a2ceeb6cc3e352ecb2e73dc60d20bc8f39692bc02c95d87f5a694864443"],
    ["swordsman_exept_stamp", "src/skills/swordsman-exept-stamp.ts",
        "bcf81f673e9614494a6114ad7cc12c36dd6c182b5b057fd42b008b6ca5290b4f"],
    ["swordsman_flame_rush", "src/skills/swordsman-flame-rush.ts",
        "7e0cf2e0515498972e6cdbd2eaa17f6b6f075fb96288fae69943042fa1a542ac"],
    ["swordsman_shield_activate", "src/skills/swordsman-shield-activate.ts",
        "4bdf91c5474a5f767f573be1e8c613a95b86e38c8e22fd66bd8723aab1da53b0"],
    ["swordsman_shield_drain", "src/skills/swordsman-shield-drain.ts",
        "4176fecbf7d41dcf86fc83d8ed4f0f46f35623257bb367ab04bbf1bccaf89641"],
    ["wizard_arcane_lance", "src/skills/wizard-arcane-lance.ts",
        "65427a0690cb6fa71488b7e57d399ba5bae402026950fce7afc49dc7db28ddf9"],
    ["wizard_arcane_overload", "src/skills/wizard-arcane-overload.ts",
        "60d5a2895d1a718fd5843ac479d2fdd2952feebee7c1a8dee02a2c071bd59366"],
    ["wizard_burn_meteor_strike", "src/skills/wizard-burn-meteor-strike.ts",
        "6c874f47d5587fc7dd1967de5d8d6ff41bb11ac169791e38b9c5e427ff15f136"],
    ["wizard_lightning_strike", "src/skills/wizard-lightning-strike.ts",
        "95e986d47fc51c0f4a2928100fb5d0f5ea2a5b07a2aaadf33e9c0b22b075f152"],
    ["wizard_mana_siphon", "src/skills/wizard-mana-siphon.ts",
        "5fc8faf0ef21ca7c7d89ea10ed3d1d3d7f6077404f770ed5d38c7edfb5eec831"],
    ["wizard_mana_veil", "src/skills/wizard-mana-veil.ts",
        "f557aed688c0fe5dd6fd5be86bd3a1fa71d4f9fb4bfff1d40b963c60674587dc"],
    ["wizard_prism_condition", "src/skills/wizard-prism-condition.ts",
        "ab47bdabd94d02e3d559f362967d54ab07a4fb8a1227cf744b5615ccff23fe32"],
    ["wizard_prismatic_dart", "src/skills/wizard-prismatic-dart.ts",
        "89d335b53e96e0af77a1091e1ce707b953819d966f596c3e840867985aef68bb"],
    ["wizard_rime_nova", "src/skills/wizard-rime-nova.ts",
        "5c5050459bdb247651bc0b1c9eac60405d64ef57fb1a86565fddda82ce8694ea"],
    ["wizard_self_heal", "src/skills/wizard-self-heal.ts",
        "8eb8a45138302b9ca5fcf52e766a9ca8aeb7406e9ecf3fb8fc1c464196346cdc"],
    ["wizard_spectral_orrery", "src/skills/wizard-spectral-orrery.ts",
        "994e4ac5008cbcf65552810fde2e54558a8be984a6b0609c3c298983368ebe8c"],
    ["wizard_storm_chain", "src/skills/wizard-storm-chain.ts",
        "22c00f2ac47ab03338c928849e42432f7de81f178815387167a232b6c9e82d67"]
];
const sha = bytes => createHash("sha256").update(bytes).digest("hex");

test("同梱77スキルから承認済みマニフェストとJavaScriptの実バイトを再現できる",
    { timeout: 30_000 }, async t => {
        const scratch = await mkdtemp(join(tmpdir(), "astral-bundled-skill-seed-"));
        t.after(() => rm(scratch, { recursive: true, force: true }));
        for (const file of ["build.mjs", "package.json", "package-lock.json", "tsconfig.json", "catalog.json"]) {
            await copyFile(join(scripts, file), join(scratch, file));
        }
        await cp(join(scripts, "src"), join(scratch, "src"), { recursive: true, verbatimSymlinks: true });
        await symlink(join(scripts, "node_modules"), join(scratch, "node_modules"), "junction");

        const built = spawnSync(process.execPath, ["build.mjs"], { cwd: scratch, encoding: "utf8", timeout: 20_000 });
        assert.ifError(built.error);
        assert.equal(built.status, 0, built.stderr || built.stdout);
        const out = join(scratch, "dist");
        const manifest = await readFile(join(candidate, "current.json"));
        assert.equal(sha(manifest), approvedManifest);
        assert.deepEqual(JSON.parse(manifest), { schemaVersion: 1, apiVersion: 1,
            entries: palette.map(([id, , sha256]) => ({ kind: "skill", id, file: "bundles/" + sha256 + ".js", sha256 })) });
        assert.deepEqual(await readFile(join(out, "current.json")), manifest);
        const filenames = palette.map(([, , hash]) => hash + ".js").sort();
        assert.deepEqual((await readdir(join(candidate, "bundles"))).sort(), filenames);
        assert.deepEqual((await readdir(join(out, "bundles"))).sort(), filenames);
        for (const [, , hash] of palette) {
            const relative = join("bundles", hash + ".js");
            const expected = await readFile(join(candidate, relative));
            assert.equal(sha(expected), hash);
            assert.deepEqual(await readFile(join(out, relative)), expected);
        }
    });
