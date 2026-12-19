import { defineSkill } from "@astralrecord/api";
import { cmd, param, vec } from "@astralrecord/kit";

// 魔法スキルとみなす武器タグ・スキル ID 接頭辞
const MAGIC_WEAPON_TAGS = new Set(["staff", "wand", "tome"]);
const MAGIC_SKILL_PREFIXES = ["mage_", "wizard_", "archmage_", "astral_wizard_", "arc_sage_"];
const MAGIC_ADVENTURER_SKILLS = new Set(["adventurer_mana_burst", "adventurer_lightning_bolt"]);
const ARCANE_FLOW_BUFF_ID = "buff:mage_arcane_flow";
const ARCANE_FLOW_LAST_TAG = "arcane_flow_last_skill";
// アーケインフローの詠唱短縮バフ持続（10秒 = 200 tick）
const ARCANE_FLOW_DURATION_TICKS = 200;

function isMagicSkill(skillId: string, weaponTag: string): boolean {
    if (MAGIC_WEAPON_TAGS.has(weaponTag.toLowerCase())) return true;
    if (MAGIC_ADVENTURER_SKILLS.has(skillId)) return true;
    return MAGIC_SKILL_PREFIXES.some(prefix => skillId.startsWith(prefix));
}

/** スキル ID を決定論的な正の整数ハッシュへ変換し、タグ値で直前スキルを比較する */
function hashSkillId(skillId: string): number {
    let h = 2166136261;
    for (let i = 0; i < skillId.length; i++) {
        h ^= skillId.charCodeAt(i);
        h = Math.imul(h, 16777619);
    }
    return (h >>> 0) % 10000000 + 1;
}

/**
 * メイジ Tier 1 パッシブスキル: アーケインフロー (mage_arcane_flow)
 * 前回と異なる魔法スキルを発動すると魔力の流れが整い、詠唱時間を 5% (Lv1) 〜 10% (Lv5) 短縮する。
 * 同じ魔法スキルを連続発動すると流れが途切れ、短縮バフは解除される。
 */
export default defineSkill({
    id: "mage_arcane_flow",
    onSkillCast(ctx) {
        if (ctx.castSkillId === "mage_arcane_flow") return {};
        if (!isMagicSkill(ctx.castSkillId, ctx.castWeaponTag)) return {};

        const reductionPercent = param.num(ctx.params, "castTimeReductionPercent", 5.0); // 詠唱短縮率 (Lv1: 5% 〜 Lv5: 10%)
        const currentHash = hashSkillId(ctx.castSkillId);
        const previousHash = ctx.caster.tags?.[ARCANE_FLOW_LAST_TAG] ?? 0;

        // 初回または前回と異なる魔法スキルなら詠唱短縮バフを更新
        if (previousHash !== currentHash) {
            return {
                commands: [
                    cmd.setTag({ key: ARCANE_FLOW_LAST_TAG, value: currentHash, durationTicks: ARCANE_FLOW_DURATION_TICKS * 2 }),
                    cmd.buffSelf(ARCANE_FLOW_BUFF_ID, ARCANE_FLOW_DURATION_TICKS, [
                        { status: "CAST_TIME_REDUCTION", operation: "FLAT", value: reductionPercent },
                    ]),
                    // 魔力循環を示す控えめな星紫ダスト
                    cmd.dust(vec.addY(ctx.caster.position, 1.15), [188, 128, 255], 0.9, 6, vec.of(0.45, 0.45, 0.45)),
                ],
            };
        }

        // 同じ魔法スキルを連続使用した場合はフローを解除
        return {
            commands: [
                cmd.setTag({ key: ARCANE_FLOW_LAST_TAG, value: currentHash, durationTicks: ARCANE_FLOW_DURATION_TICKS * 2 }),
                cmd.removeBuff(ARCANE_FLOW_BUFF_ID),
            ],
        };
    },
    onDeactivate() {
        return {
            commands: [
                cmd.removeBuff(ARCANE_FLOW_BUFF_ID),
                cmd.clearTag({ key: ARCANE_FLOW_LAST_TAG }),
            ],
        };
    },
});
