import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

// 遠距離攻撃スキルとみなす武器タグ・スキル ID 接頭辞
const RANGED_WEAPON_TAGS = new Set(["bow", "shortbow", "longbow", "crossbow"]);
const RANGED_SKILL_PREFIXES = ["hunter_", "archer_", "sharpshooter_", "phantom_archer_", "elemental_shooter_", "spectral_archer_"];
const RANGED_ADVENTURER_SKILLS = new Set(["adventurer_quick_shot", "adventurer_blast_arrow"]);

function isRangedSkill(skillId: string, weaponTag: string): boolean {
    if (RANGED_WEAPON_TAGS.has(weaponTag.toLowerCase())) return true;
    if (RANGED_ADVENTURER_SKILLS.has(skillId)) return true;
    return RANGED_SKILL_PREFIXES.some(prefix => skillId.startsWith(prefix));
}

/**
 * ハンター Tier 1 パッシブスキル: スペルステップ (hunter_spell_step)
 * 遠距離攻撃スキル発動後、1 秒 (20 tick) 以内の次の地上ドッジは ENG を消費しない（1 回で消費）。
 * GroundDodge.java 側が "spell_step_free_dodge" タグを参照・消費して ENG 0 ドッジを実行する。
 */
export default defineSkill({
    id: "hunter_spell_step",
    onSkillCast(ctx) {
        if (ctx.castSkillId === "hunter_spell_step") return {};
        if (!isRangedSkill(ctx.castSkillId, ctx.castWeaponTag)) return {};

        const windowTicks = Math.max(5, param.int(ctx.params, "windowTicks", 20)); // 無料ドッジ受付猶予 (20 tick = 1秒)
        const feet = ctx.caster.position;

        return {
            commands: [
                // 次の 1 回のドッジで ENG 消費を免除するタグを付与
                cmd.setTag({ key: "spell_step_free_dodge", value: 1, durationTicks: windowTicks }),
                // 足元に軽快な翡翠のステップ光輪（控えめで視界を遮らない演出）
                vfx.shaderRing(vec.addY(feet, 0.12), vfx.PALETTE.JADE, 0.55, 1.75, 6),
                cmd.dust(vec.addY(feet, 0.25), [128, 245, 178], 0.9, 6, vec.of(0.45, 0.12, 0.45)),
            ],
        };
    },
    onDeactivate() {
        return { commands: [cmd.clearTag({ key: "spell_step_free_dodge" })] };
    },
});
