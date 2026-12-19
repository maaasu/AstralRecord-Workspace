import { defineMob } from "@astralrecord/api";
import type { ScriptCommand, Vec3 } from "@astralrecord/api";
import { cmd, param, vec, vfx } from "@astralrecord/kit";

/**
 * アルネリア草原「ウォール・アーチャー」(arneria_wall_archer) の攻撃 AI。
 * - フィールド敵として出現地点を中心に索敵 (14m) / 追尾解除 (18m) / 活動限界 (18m) を守る。
 * - 視線が通る 14m 以内の標的へ約 0.8 秒（16 tick）構えてから、回避可能な矢（100% 倍率）を放つ。
 * - クールダウン中（48 tick）は理想の間合い（10m 前後）を保ち、6m 未満まで詰められたら後退して距離を取る。
 * - リーシュ超過や交戦解除時には予約中の射撃タイマーを必ず取り消し、帰り際の不意打ちを防ぐ。
 */
const SHOT_TIMER_ID = "bow_shot";

export default defineMob({
    id: "arneria_wall_archer",

    onStart(ctx) {
        return {
            state: {
                // 出現地点（フィールドで離れすぎた際の帰還先）
                homePos: ctx.self.position,
                // 交戦中フラグ（14m で交戦開始、18m 超で解除するヒステリシス用）
                engaged: false,
                // リーシュ超過による帰還中フラグ（出現地点付近へ戻るまで再交戦しない）
                returning: false,
                // 次の射撃開始を許可する tick（スポーン直後の即撃ちを防ぐため 18 tick 待つ）
                nextShotTick: ctx.tick + 18,
                // 弓を構えている終了予定 tick（この間は移動せず照準を維持する）
                aimUntilTick: 0,
                // 構え中の照準対象プレイヤー ID（構え開始時の対象を最後まで追う）
                aimTargetId: "",
            },
        };
    },

    onDamaged(ctx) {
        // リーシュ超過による帰還中は再交戦しない（境界での往復を防ぐ）
        if (param.bool(ctx.state, "returning", false)) return {};
        // 遠距離攻撃などで被弾したときも交戦状態へ入り反撃・位置取りする
        return {
            state: {
                ...ctx.state,
                engaged: true,
            },
        };
    },

    onThink(ctx) {
        const homePos = (ctx.state.homePos as Vec3 | undefined) ?? ctx.self.position;
        const engaged = param.bool(ctx.state, "engaged", false);
        const returning = param.bool(ctx.state, "returning", false);
        const aimUntilTick = param.num(ctx.state, "aimUntilTick", 0);
        const aimTargetId = param.str(ctx.state, "aimTargetId", "");
        const nextShotTick = param.num(ctx.state, "nextShotTick", 0);

        // YAML（v1.arneria_wall_archer.yml）の targeting / combat 定義に揃えた調整パラメータ
        const aggroRange = param.num(ctx.params, "aggroRange", 14.0); // 索敵開始距離 (m)
        const deaggroRange = param.num(ctx.params, "deaggroRange", 18.0); // 追跡解除距離 (m)
        const leashRange = param.num(ctx.params, "leashRange", 18.0); // 出現地点からの最大活動半径 (m)
        const activationRange = param.num(ctx.params, "activationRange", 14.0); // 弓を構え始める最大射程 (m)
        const preferredRange = param.num(ctx.params, "preferredRange", 10.0); // 維持したい理想の間合い (m)
        const retreatRange = param.num(ctx.params, "retreatRange", 6.0); // これより近いと距離を取る後退しきい値 (m)
        const castTimeTicks = param.int(ctx.params, "castTimeTicks", 16); // 構え時間 (16 tick = 0.8秒、回避の猶予)
        const cooldownTicks = param.int(ctx.params, "cooldownTicks", 48); // 発射後の再装填待ち (48 tick = 2.4秒)
        const moveSpeed = param.num(ctx.params, "moveSpeed", 0.30); // 追跡・接近時の移動速度（MOVEMENT_SPEED 98 準拠）
        const retreatSpeed = param.num(ctx.params, "retreatSpeed", 0.24); // 後退速度（少し控えめにして追い詰め可能にする）

        const distFromHome = vec.horizontalDistance(ctx.self.position, homePos);

        // リーシュ超過による帰還中: 出現地点付近 (2.0m 以内) に戻るまで標的を無視して戻る
        if (returning) {
            if (distFromHome <= 2.0) {
                return {
                    state: { ...ctx.state, returning: false, engaged: false, aimUntilTick: 0, aimTargetId: "" },
                    commands: [cmd.cancelTimer(SHOT_TIMER_ID)],
                };
            }
            return {
                commands: [cmd.moveToward({ position: homePos, speed: moveSpeed })],
            };
        }

        // 自身が活動半径を超えたら構えを解き、帰還モードへ移行する
        if (distFromHome > leashRange) {
            return {
                state: { ...ctx.state, returning: true, engaged: false, aimUntilTick: 0, aimTargetId: "" },
                commands: [
                    cmd.cancelTimer(SHOT_TIMER_ID),
                    cmd.moveToward({ position: homePos, speed: moveSpeed }),
                ],
            };
        }

        const target = ctx.target;
        const dist = target?.distance ?? 99;
        const targetDistFromHome = target ? vec.horizontalDistance(target.position, homePos) : 99;
        const activeRange = engaged ? deaggroRange : aggroRange;

        // 標的がいない／索敵範囲外／活動半径外なら交戦を解除し、予約中の矢を取り消して出現地点付近へ戻る
        if (!target || dist > activeRange || targetDistFromHome > leashRange) {
            const shouldReset = engaged || aimUntilTick > 0 || aimTargetId !== "";
            const commands: ScriptCommand[] = [];
            // onTimer は本体 state を書き戻せないため、念のため cancelTimer を呼ぶ（未登録時は no-op）
            if (aimUntilTick > 0) {
                commands.push(cmd.cancelTimer(SHOT_TIMER_ID));
            }
            if (distFromHome > 2.0) {
                commands.push(cmd.moveToward({ position: homePos, speed: moveSpeed }));
            }
            return {
                ...(shouldReset
                    ? { state: { ...ctx.state, engaged: false, aimUntilTick: 0, aimTargetId: "" } }
                    : {}),
                ...(commands.length > 0 ? { commands } : {}),
            };
        }

        const visible = target.visible !== false;

        // 弓の構え中は移動を止め、構え開始時に狙った標的へ向きを合わせて射撃予告と発射先を一致させる
        if (ctx.tick < aimUntilTick) {
            const aimTarget = ctx.nearbyPlayers.find(p => p.id === aimTargetId);
            return aimTarget
                ? { commands: [cmd.lookAt({ targetId: aimTarget.id })] }
                : {};
        }

        // 視線が遮られている、または射程外なら距離を詰めて射線を通す
        if (!visible || dist > activationRange) {
            return {
                state: engaged ? ctx.state : { ...ctx.state, engaged: true },
                commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed })],
            };
        }

        // 射撃可能タイミング: 16 tick 構えてから回避可能な矢を放つ
        if (ctx.tick >= nextShotTick) {
            const aimPos = vec.addY(target.position, 1.0); // 発射予告の照準高さ（胴体付近）
            const aimDir = vec.toward(ctx.self.eyePosition, aimPos);
            return {
                state: {
                    ...ctx.state,
                    engaged: true,
                    nextShotTick: ctx.tick + castTimeTicks + cooldownTicks,
                    // 非同期フック遅延で発射前に構えが解けるのを防ぐため +2 tick の余裕を持たせる
                    aimUntilTick: ctx.tick + castTimeTicks + 2,
                    aimTargetId: target.id,
                },
                commands: [
                    cmd.lookAt({ targetId: target.id }),
                    // 構え開始の合図音（低めのピッチで白骨の弓兵らしさを出す）
                    cmd.sound("minecraft:item.crossbow.loading_start", ctx.self.position, 0.8, 0.92),
                    // 矢の構えを視覚的に知らせる骨色の控えめな光粒（全クライアント共通）
                    cmd.particle({
                        pattern: "dust",
                        origin: vec.forwardFrom(ctx.self.eyePosition, aimDir, 0.7),
                        rgb: [225, 215, 195],
                        size: 0.9,
                        count: 5,
                        spread: { x: 0.12, y: 0.12, z: 0.12 },
                        viewers: "all",
                    }),
                    // 16 tick 後に発射（発射時の照準補正・範囲確認用に標的 ID、保険の狙い方向、出現地点を渡す）
                    cmd.timer(SHOT_TIMER_ID, castTimeTicks, {
                        state: { targetId: target.id, fallbackDir: aimDir, homePos },
                    }),
                ],
            };
        }

        // クールダウン中の間合い調整: 近づく相手からは後退して距離を取り、遠すぎたら推奨距離まで接近する
        if (dist < retreatRange) {
            const away = vec.toward(target.position, ctx.self.position, true);
            const retreatPos = vec.add(ctx.self.position, vec.mul(away, 3.0));
            // 活動半径内に収まる場合のみ後退する（リーシュ境界でのガタつきを防ぐ）
            if (vec.horizontalDistance(retreatPos, homePos) <= leashRange - 1.0) {
                return {
                    state: engaged ? ctx.state : { ...ctx.state, engaged: true },
                    commands: [
                        // Y 速度（落下重力）を壊さないよう velocity ではなく moveToward で後退し、lookAt で標的を見据える
                        cmd.moveToward({ position: retreatPos, speed: retreatSpeed }),
                        cmd.lookAt({ targetId: target.id }),
                    ],
                };
            }
            return {
                state: engaged ? ctx.state : { ...ctx.state, engaged: true },
                commands: [cmd.lookAt({ targetId: target.id })],
            };
        }

        if (dist > preferredRange + 2.0) {
            return {
                state: engaged ? ctx.state : { ...ctx.state, engaged: true },
                commands: [cmd.moveToward({ targetId: target.id, speed: moveSpeed * 0.85 })],
            };
        }

        return {
            state: engaged ? ctx.state : { ...ctx.state, engaged: true },
            commands: [cmd.lookAt({ targetId: target.id })],
        };
    },

    onTimer(ctx) {
        if (ctx.timerId !== SHOT_TIMER_ID) return {};

        // 構え開始時に狙った標的だけを追尾する（別プレイヤーへ予告なく切り替えない）
        const targetId = param.str(ctx.state, "targetId", "");
        const homePos = (ctx.state.homePos as Vec3 | undefined) ?? ctx.self.position;
        const leashRange = param.num(ctx.params, "leashRange", 18.0);
        const lockedTarget = ctx.nearbyPlayers.find(p => p.id === targetId);
        const inLeash = lockedTarget
            ? vec.horizontalDistance(lockedTarget.position, homePos) <= leashRange
            : false;
        const fallbackDir = (ctx.state.fallbackDir as Vec3 | undefined) ?? ctx.self.direction;
        const shootDir = lockedTarget && inLeash && lockedTarget.visible !== false
            ? vec.toward(ctx.self.eyePosition, vec.addY(lockedTarget.position, 1.0))
            : vec.normalize(fallbackDir);

        // YAML 定義の既定値（damageRatio: 1.0, projectileSpeed: 1.25）に揃える
        const damageRatio = param.num(ctx.params, "damageRatio", 1.0);
        const projectileSpeed = param.num(ctx.params, "projectileSpeed", 1.25);
        // 判定半径: プレイヤー半幅 0.30m + YAML の追加半径 0.20m = 0.50m（歩いて横回避できる幅）
        const hitRadius = param.num(ctx.params, "projectileHitRadius", 0.20) + 0.30;

        return {
            commands: [
                cmd.sound("minecraft:entity.arrow.shoot", ctx.self.position, 0.9, 0.95),
                // Java 版向けの発射フレア（アルネリア草原のクレイ・センチネルと同じ琥珀パレットで統一）
                vfx.shaderFlare(vec.forwardFrom(ctx.self.eyePosition, shootDir, 0.5), vfx.PALETTE.AMBER, 0.35, 0.85, 5, 1),
                cmd.projectile({
                    origin: ctx.self.eyePosition,
                    direction: shootDir,
                    speed: projectileSpeed,
                    range: 20.0, // 交戦・追跡範囲（18m）を少し超えるまで届く射程 (m)
                    hitRadius,
                    attack: "RANGED",
                    ratio: damageRatio,
                    itemModel: "minecraft:arrow", // 矢の 3D モデルを追従表示（itemModel 指定が必須）
                    material: "minecraft:arrow",
                    modelScale: 0.85,
                    trailParticle: "crit",
                    hitParticle: "crit",
                }),
            ],
        };
    },
});
