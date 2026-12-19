/**
 * 3D モデルアニメーション・コアシェーダー VFX 記述ヘルパー (@astralrecord/kit -> vfx / quat)
 *
 * 各スキルファイルから 1 関数呼び出しで高品質な Java 版 3D 演出＋コアシェーダー VFX と
 * Bedrock 版パーティクルフォールバックをまとめて生成するための共通モジュール。
 */
import type {
    DisplayBillboard,
    DisplayKeyframe,
    ParticleCommand,
    Quaternion,
    RgbColor,
    ScriptCommand,
    SpawnDisplayCommand,
    Vec3,
} from "@astralrecord/api";

/* ============================================================================
 * クォータニオン（3D 回転）ヘルパー
 * ========================================================================== */

export const quat = {
    /** X 軸（上下の傾き・縦振り）周りの回転クォータニオン */
    axisX: (degrees: number): Quaternion => {
        const half = (degrees * Math.PI) / 360;
        return [Math.sin(half), 0, 0, Math.cos(half)];
    },
    /** Y 軸（左右の振り抜き・水平回転）周りの回転クォータニオン */
    axisY: (degrees: number): Quaternion => {
        const half = (degrees * Math.PI) / 360;
        return [0, Math.sin(half), 0, Math.cos(half)];
    },
    /** Z 軸（斜めロール・スピン回転）周りの回転クォータニオン */
    axisZ: (degrees: number): Quaternion => {
        const half = (degrees * Math.PI) / 360;
        return [0, 0, Math.sin(half), Math.cos(half)];
    },
    /** 2 つの回転を合成する（a を外側から適用: 例 mul(axisZ(16), axisY(38)) = 斜め16°に傾けた面で左右スイング） */
    mul: (a: Quaternion, b: Quaternion): Quaternion => [
        a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
        a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
        a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2],
    ],
} as const;

/* ============================================================================
 * コアシェーダー VFX 定数・ビルダー
 * ========================================================================== */

const VFX_FONT = "astralrecord:skill_vfx";
const GLYPH_RING = "\uE600"; // ワールド空間の波紋衝撃波リング用グリフ
const GLYPH_FLARE = "\uE601"; // 放射状スパーク・発光フレア用グリフ

/** リソースパックのコアシェーダー（skill_vfx）が色パレット識別に使う G チャンネル値 */
export const VFX_PALETTE = {
    /** 星光・シアン系（アストラルエッジ・マナバースト） */
    ASTRAL: 252,
    /** 炎・琥珀系（スマッシュ・ブラストアロー） */
    AMBER: 251,
    /** 風・翡翠系（クイックショット） */
    JADE: 250,
    /** 雷・蒼白系（ライトニングボルト） */
    VOLT: 249,
} as const;

export type VfxPalette = (typeof VFX_PALETTE)[keyof typeof VFX_PALETTE];

function yawFromDir(dir: Vec3): number {
    return (Math.atan2(-dir.x, dir.z) * 180) / Math.PI;
}

function pitchFromDir(dir: Vec3): number {
    const len = Math.hypot(dir.x, dir.y, dir.z);
    if (len < 1e-6) return 0;
    const ny = Math.max(-1, Math.min(1, dir.y / len));
    return (-Math.asin(ny) * 180) / Math.PI;
}

function shaderColor(paletteG: number, kind: number, phase: number): RgbColor {
    const g = Math.max(249, Math.min(252, Math.trunc(paletteG)));
    const b = Math.max(1, Math.min(63, ((kind & 3) << 4) | (phase & 15)));
    return [254, g, b];
}

function shaderVfxCommand(opts: {
    origin: Vec3;
    yaw?: number;
    pitch?: number;
    glyph: string;
    palette: VfxPalette;
    kind: number;
    startWidth: number;
    endWidth: number;
    durationTicks: number;
    billboard: DisplayBillboard;
}): SpawnDisplayCommand {
    const dur = Math.max(2, Math.trunc(opts.durationTicks));
    const keyframes: DisplayKeyframe[] = [];
    // 1 tick 目で幅スケールと中心オフセットを終了幅へ補間開始しつつ、毎 tick でシェーダー進行位相 (0..15) を更新
    for (let age = 1; age < dur; age++) {
        const phase = Math.min(15, Math.round((age * 15) / Math.max(1, dur - 1)));
        if (age === 1) {
            keyframes.push({
                atTick: 1,
                durationTicks: dur - 1,
                scale: opts.endWidth / 0.4,
                translation: { x: 0, y: -opts.endWidth / 2, z: 0 },
                color: shaderColor(opts.palette, opts.kind, phase),
            });
        } else {
            keyframes.push({
                atTick: age,
                durationTicks: 1,
                color: shaderColor(opts.palette, opts.kind, phase),
            });
        }
    }
    return {
        type: "spawnDisplay",
        kind: "text",
        font: VFX_FONT,
        text: opts.glyph,
        color: shaderColor(opts.palette, opts.kind, 0),
        origin: opts.origin,
        yaw: opts.yaw ?? 0,
        pitch: opts.pitch ?? 0,
        scale: opts.startWidth / 0.4,
        translation: { x: 0, y: -opts.startWidth / 2, z: 0 },
        billboard: opts.billboard,
        brightness: [15, 15],
        durationTicks: dur,
        viewers: "java",
        keyframes,
    };
}

/** Java 版の 3D／シェーダー演出と併用して立体感・手応えを補う控えめな共通パーティクル */
function accentParticle(cmd: Omit<ParticleCommand, "type" | "viewers">): ParticleCommand {
    return { type: "particle", viewers: "all", ...cmd };
}

/* ============================================================================
 * スキル共通 高レベル VFX プリセット（1 呼び出しで Java 3D+Shader & Bedrock 粒子を生成）
 * ========================================================================== */

export const vfx = {
    PALETTE: VFX_PALETTE,

    /** 地面または進行軸直交のコアシェーダー衝撃波リング（Java 専用） */
    shaderRing: (
        origin: Vec3,
        palette: VfxPalette,
        startWidth: number,
        endWidth: number,
        durationTicks = 8,
        opts: { yaw?: number; pitch?: number; kind?: number; billboard?: DisplayBillboard } = {},
    ): SpawnDisplayCommand =>
        shaderVfxCommand({
            origin,
            yaw: opts.yaw ?? 0,
            pitch: opts.pitch ?? 90, // 90° で地面に水平配置
            glyph: GLYPH_RING,
            palette,
            kind: opts.kind ?? 0,
            startWidth,
            endWidth,
            durationTicks,
            billboard: opts.billboard ?? "fixed",
        }),

    /** カメラ正対のコアシェーダー発光フレア（Java 専用） */
    shaderFlare: (
        origin: Vec3,
        palette: VfxPalette,
        startWidth: number,
        endWidth: number,
        durationTicks = 6,
        kind = 1,
    ): SpawnDisplayCommand =>
        shaderVfxCommand({
            origin,
            glyph: GLYPH_FLARE,
            palette,
            kind,
            startWidth,
            endWidth,
            durationTicks,
            billboard: "center",
        }),

    /**
     * 斜め二層スイング斬撃（主刃 + 逆斜め残光 + 足元シェーダー波紋リング + Bedrock 弧粒子）
     * アストラルエッジ等の薙ぎ払い演出を 1 呼び出しで生成する。
     */
    slashSweep: (opts: {
        eye: Vec3;
        forward: Vec3;
        reach: number;
        slashModel: string;
        trailModel: string;
        palette?: VfxPalette;
        /** Bedrock 向けフォールバック粒子の扇形半角 (度) */
        fallbackHalfAngleDeg?: number;
        fallbackParticle?: string;
    }): ScriptCommand[] => {
        const { eye, forward, reach } = opts;
        const yaw = yawFromDir(forward);
        const pitch = pitchFromDir(forward);
        const palette = opts.palette ?? VFX_PALETTE.ASTRAL;
        const ringOrigin: Vec3 = {
            x: eye.x + forward.x * (reach * 0.35),
            y: eye.y - 0.55,
            z: eye.z + forward.z * (reach * 0.35),
        };
        return [
            // 主刃: Z軸 +16° の斜め傾きで右(+38°)から左(-42°→-56°)へ高速スイングし、薄く広がりながら消滅
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: opts.slashModel,
                origin: eye,
                yaw,
                pitch,
                scale: { x: reach * 0.88, y: reach * 0.5, z: reach * 0.88 },
                leftRotation: quat.mul(quat.axisZ(16), quat.axisY(38)),
                durationTicks: 8,
                viewers: "java",
                keyframes: [
                    {
                        atTick: 1,
                        durationTicks: 4,
                        leftRotation: quat.mul(quat.axisZ(16), quat.axisY(-42)),
                        scale: { x: reach * 1.05, y: reach * 0.42, z: reach * 1.05 },
                    },
                    {
                        atTick: 5,
                        durationTicks: 3,
                        leftRotation: quat.mul(quat.axisZ(16), quat.axisY(-56)),
                        scale: { x: reach * 1.14, y: 0.04, z: reach * 1.14 },
                    },
                ],
            },
            // 副残光刃: 逆斜めロール(-11°)で 1 tick 遅れて広く薄く追従する二層目の斬撃軌跡
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: opts.trailModel,
                origin: eye,
                yaw,
                pitch,
                scale: { x: reach * 0.94, y: reach * 0.34, z: reach * 0.94 },
                leftRotation: quat.mul(quat.axisZ(-11), quat.axisY(44)),
                durationTicks: 9,
                viewers: "java",
                keyframes: [
                    {
                        atTick: 2,
                        durationTicks: 6,
                        leftRotation: quat.mul(quat.axisZ(-11), quat.axisY(-48)),
                        scale: { x: reach * 1.16, y: 0.03, z: reach * 1.16 },
                    },
                ],
            },
            // 足元の水平シェーダー衝撃波リング
            vfx.shaderRing(ringOrigin, palette, 1.35, reach * 1.05, 8, { yaw, pitch: 90, kind: 0 }),
            // Java 版の 3D／シェーダー演出に星光の粒を添える控えめな弧パーティクル（全クライアント共通）
            accentParticle({
                pattern: "arc",
                origin: { x: eye.x, y: eye.y - 0.4, z: eye.z },
                direction: forward,
                radius: reach * 0.78,
                startAngle: -(opts.fallbackHalfAngleDeg ?? 65),
                endAngle: opts.fallbackHalfAngleDeg ?? 65,
                points: 10,
                particle: opts.fallbackParticle ?? "end_rod",
            }),
        ];
    },

    /**
     * 2 点間を貫通伸長＋高速ロールする 3D 突きランス＋着弾星芒スパーク＋直交シェーダー衝撃波
     */
    thrustLance: (opts: {
        from: Vec3;
        to: Vec3;
        lanceModel: string;
        impactModel: string;
        palette?: VfxPalette;
        fallbackParticle?: string;
    }): ScriptCommand[] => {
        const dx = opts.to.x - opts.from.x;
        const dy = opts.to.y - opts.from.y;
        const dz = opts.to.z - opts.from.z;
        const dist = Math.hypot(dx, dy, dz);
        if (dist < 0.05) return [];
        const dir: Vec3 = { x: dx / dist, y: dy / dist, z: dz / dist };
        const yaw = yawFromDir(dir);
        const pitch = pitchFromDir(dir);
        const palette = opts.palette ?? VFX_PALETTE.ASTRAL;
        return [
            // ランス本体: 距離 dist に合わせて Z 方向へ一気に伸長→ロールしながら細く収束
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: opts.lanceModel,
                origin: opts.from,
                yaw,
                pitch,
                scale: { x: 0.32, y: 0.32, z: dist * 0.35 },
                leftRotation: quat.axisZ(0),
                durationTicks: 7,
                viewers: "java",
                keyframes: [
                    {
                        atTick: 1,
                        durationTicks: 2,
                        leftRotation: quat.axisZ(45),
                        scale: { x: 0.62, y: 0.62, z: dist },
                    },
                    {
                        atTick: 3,
                        durationTicks: 4,
                        leftRotation: quat.axisZ(135),
                        scale: { x: 0.08, y: 0.08, z: dist * 1.03 },
                    },
                ],
            },
            // 着弾点の 3D 星芒スパーク（鋭く拡大→回転収束）
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: opts.impactModel,
                origin: opts.to,
                yaw,
                pitch,
                scale: 0.65,
                leftRotation: quat.axisZ(15),
                durationTicks: 7,
                viewers: "java",
                keyframes: [
                    {
                        atTick: 1,
                        durationTicks: 3,
                        leftRotation: quat.mul(quat.axisX(40), quat.axisY(85)),
                        scale: 1.95,
                    },
                    {
                        atTick: 4,
                        durationTicks: 3,
                        leftRotation: quat.mul(quat.axisX(80), quat.axisY(150)),
                        scale: 0.12,
                    },
                ],
            },
            // 突き進行軸に直交する着弾シェーダー衝撃波リング
            vfx.shaderRing(opts.to, palette, 0.85, 2.4, 7, { yaw, pitch, kind: 2 }),
            // 突き軌道と着弾点に控えめなパーティクルを併用（全クライアント共通）
            accentParticle({
                pattern: "line",
                origin: opts.from,
                end: opts.to,
                spacing: 0.6,
                particle: opts.fallbackParticle ?? "end_rod",
            }),
            accentParticle({
                pattern: "cloud",
                origin: opts.to,
                particle: "crit",
                count: 6,
                spread: { x: 0.3, y: 0.3, z: 0.3 },
                speed: 0.08,
            }),
        ];
    },

    /** 命中・着弾時の回転拡大 3D モデル＋シェーダーフレア（共通バースト演出） */
    burstImpact: (opts: {
        origin: Vec3;
        model: string;
        palette: VfxPalette;
        startScale?: number;
        endScale?: number;
        durationTicks?: number;
        flareStart?: number;
        flareEnd?: number;
        shaderKind?: number;
        withGroundRing?: boolean;
        ringEndWidth?: number;
        fallbackParticle?: string;
    }): ScriptCommand[] => {
        const start = opts.startScale ?? 0.55;
        const end = opts.endScale ?? 1.5;
        const dur = Math.max(4, opts.durationTicks ?? 6);
        const mid = Math.max(2, Math.floor(dur / 2));
        const cmds: ScriptCommand[] = [
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: opts.model,
                origin: opts.origin,
                scale: start,
                leftRotation: quat.axisY(0),
                durationTicks: dur,
                viewers: "java",
                keyframes: [
                    {
                        atTick: 1,
                        durationTicks: mid,
                        leftRotation: quat.mul(quat.axisZ(35), quat.axisY(80)),
                        scale: end,
                    },
                    {
                        atTick: 1 + mid,
                        durationTicks: Math.max(1, dur - 1 - mid),
                        leftRotation: quat.mul(quat.axisZ(65), quat.axisY(140)),
                        scale: 0.12,
                    },
                ],
            },
            vfx.shaderFlare(
                opts.origin,
                opts.palette,
                opts.flareStart ?? 0.85,
                opts.flareEnd ?? 1.75,
                Math.max(5, dur),
                opts.shaderKind ?? 1,
            ),
        ];
        if (opts.withGroundRing) {
            cmds.push(
                vfx.shaderRing(
                    { x: opts.origin.x, y: opts.origin.y + 0.08, z: opts.origin.z },
                    opts.palette,
                    0.9,
                    opts.ringEndWidth ?? 2.5,
                    dur + 1,
                ),
            );
        }
        if (opts.fallbackParticle) {
            cmds.push(
                accentParticle({
                    pattern: "cloud",
                    origin: opts.origin,
                    particle: opts.fallbackParticle,
                    count: 6,
                    spread: { x: 0.3, y: 0.3, z: 0.3 },
                    speed: 0.06,
                }),
            );
        }
        return cmds;
    },

    /** 振り下ろし縦弧＋着弾衝撃波（スマッシュ等の重打撃演出） */
    smashArc: (eye: Vec3, forward: Vec3, model: string, size = 2.6): SpawnDisplayCommand => ({
        type: "spawnDisplay",
        kind: "item",
        itemModel: model,
        origin: eye,
        yaw: yawFromDir(forward),
        pitch: pitchFromDir(forward),
        scale: { x: size * 0.4, y: size * 0.85, z: size * 0.85 },
        leftRotation: quat.axisX(-55),
        durationTicks: 7,
        viewers: "java",
        keyframes: [
            { atTick: 1, durationTicks: 3, leftRotation: quat.axisX(38), scale: { x: size * 0.45, y: size, z: size } },
            { atTick: 4, durationTicks: 3, leftRotation: quat.axisX(52), scale: { x: 0.05, y: size * 1.1, z: size * 1.1 } },
        ],
    }),

    /** 地面衝撃波（拡大回転 3D モデル＋水平シェーダーリング＋Bedrock 地面リング） */
    groundShockwave: (opts: {
        origin: Vec3;
        radius: number;
        model: string;
        palette?: VfxPalette;
        fallbackParticle?: string;
    }): ScriptCommand[] => {
        const diam = Math.max(1.6, opts.radius * 2.0);
        const palette = opts.palette ?? VFX_PALETTE.AMBER;
        return [
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: opts.model,
                origin: { x: opts.origin.x, y: opts.origin.y + 0.08, z: opts.origin.z },
                scale: { x: diam * 0.35, y: diam * 0.55, z: diam * 0.35 },
                leftRotation: quat.axisY(0),
                durationTicks: 8,
                viewers: "java",
                keyframes: [
                    { atTick: 1, durationTicks: 3, leftRotation: quat.axisY(45), scale: { x: diam, y: diam * 0.72, z: diam } },
                    { atTick: 4, durationTicks: 4, leftRotation: quat.axisY(90), scale: { x: diam * 1.15, y: 0.06, z: diam * 1.15 } },
                ],
            },
            vfx.shaderRing(
                { x: opts.origin.x, y: opts.origin.y + 0.12, z: opts.origin.z },
                palette,
                diam * 0.45,
                diam * 1.15,
                8,
            ),
            accentParticle({
                pattern: "ring",
                origin: { x: opts.origin.x, y: opts.origin.y + 0.15, z: opts.origin.z },
                radius: opts.radius,
                points: 14,
                particle: opts.fallbackParticle ?? "crit",
            }),
        ];
    },

    /** 爆発球＋水平衝撃波リング＋中心フレア（ブラストアロー等） */
    explosion: (opts: {
        origin: Vec3;
        radius: number;
        model: string;
        palette?: VfxPalette;
        fallbackParticle?: string;
    }): ScriptCommand[] => {
        const diam = Math.max(2.0, opts.radius * 2.0);
        const palette = opts.palette ?? VFX_PALETTE.AMBER;
        return [
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: opts.model,
                origin: opts.origin,
                scale: diam * 0.32,
                leftRotation: quat.axisY(0),
                durationTicks: 9,
                viewers: "java",
                keyframes: [
                    { atTick: 1, durationTicks: 3, leftRotation: quat.axisY(55), scale: { x: diam * 1.02, y: diam * 0.95, z: diam * 1.02 } },
                    { atTick: 4, durationTicks: 5, leftRotation: quat.axisY(120), scale: { x: diam * 1.18, y: 0.08, z: diam * 1.18 } },
                ],
            },
            vfx.shaderRing({ x: opts.origin.x, y: opts.origin.y + 0.08, z: opts.origin.z }, palette, diam * 0.4, diam * 1.18, 8),
            vfx.shaderFlare(opts.origin, palette, 1.0, diam * 0.75, 6, 1),
            accentParticle({
                pattern: "sphere",
                origin: opts.origin,
                radius: opts.radius * 0.65,
                points: 14,
                particle: opts.fallbackParticle ?? "flame",
            }),
            accentParticle({
                pattern: "cloud",
                origin: opts.origin,
                particle: "flame",
                count: 8,
                spread: { x: 0.45, y: 0.4, z: 0.45 },
                speed: 0.08,
            }),
        ];
    },

    /** 前方扇状の波動拡散（マナバースト等） */
    magicWave: (opts: {
        origin: Vec3;
        forward: Vec3;
        range: number;
        model: string;
        palette?: VfxPalette;
        fallbackHalfAngleDeg?: number;
        fallbackParticle?: string;
    }): ScriptCommand[] => {
        const reach = Math.max(1.8, opts.range);
        const yaw = yawFromDir(opts.forward);
        const pitch = pitchFromDir(opts.forward);
        const palette = opts.palette ?? VFX_PALETTE.ASTRAL;
        const ringOrigin: Vec3 = {
            x: opts.origin.x + opts.forward.x * (reach * 0.45),
            y: opts.origin.y - 0.35,
            z: opts.origin.z + opts.forward.z * (reach * 0.45),
        };
        return [
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: opts.model,
                origin: opts.origin,
                yaw,
                pitch,
                scale: { x: reach * 0.35, y: reach * 0.35, z: reach * 0.3 },
                leftRotation: quat.axisZ(0),
                durationTicks: 8,
                viewers: "java",
                keyframes: [
                    { atTick: 1, durationTicks: 3, scale: { x: reach * 1.02, y: reach * 0.55, z: reach * 1.02 } },
                    { atTick: 4, durationTicks: 4, scale: { x: reach * 1.16, y: 0.06, z: reach * 1.14 } },
                ],
            },
            vfx.shaderRing(ringOrigin, palette, 1.2, reach * 1.1, 8, { yaw, pitch: 90 }),
            accentParticle({
                pattern: "arc",
                origin: opts.origin,
                direction: opts.forward,
                radius: reach * 0.75,
                startAngle: -(opts.fallbackHalfAngleDeg ?? 45),
                endAngle: opts.fallbackHalfAngleDeg ?? 45,
                points: 10,
                particle: opts.fallbackParticle ?? "enchant",
            }),
        ];
    },

    /** 2 点間を結ぶ高速ロール連鎖ビーム＋終点スパーク（ライトニングボルト連鎖等） */
    chainBeam: (opts: {
        from: Vec3;
        to: Vec3;
        beamModel: string;
        impactModel: string;
        palette?: VfxPalette;
        fallbackParticle?: string;
    }): ScriptCommand[] => {
        const dx = opts.to.x - opts.from.x;
        const dy = opts.to.y - opts.from.y;
        const dz = opts.to.z - opts.from.z;
        const dist = Math.hypot(dx, dy, dz);
        if (dist < 0.05) return [];
        const dir: Vec3 = { x: dx / dist, y: dy / dist, z: dz / dist };
        const yaw = yawFromDir(dir);
        const pitch = pitchFromDir(dir);
        const palette = opts.palette ?? VFX_PALETTE.VOLT;
        return [
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: opts.beamModel,
                origin: opts.from,
                yaw,
                pitch,
                scale: { x: 0.52, y: 0.52, z: dist },
                leftRotation: quat.axisZ(0),
                durationTicks: 6,
                viewers: "java",
                keyframes: [
                    { atTick: 1, durationTicks: 2, leftRotation: quat.axisZ(75), scale: { x: 0.64, y: 0.64, z: dist } },
                    { atTick: 3, durationTicks: 3, leftRotation: quat.axisZ(150), scale: { x: 0.08, y: 0.08, z: dist } },
                ],
            },
            ...vfx.burstImpact({
                origin: opts.to,
                model: opts.impactModel,
                palette,
                startScale: 0.5,
                endScale: 1.4,
                durationTicks: 6,
                flareStart: 0.75,
                flareEnd: 1.6,
                shaderKind: 2,
            }),
            accentParticle({
                pattern: "line",
                origin: opts.from,
                end: opts.to,
                spacing: 0.55,
                particle: opts.fallbackParticle ?? "electric_spark",
            }),
        ];
    },

    /** 回転しながら展開・収束する 3D 立体魔法陣＋水平シェーダーリング＋補助パーティクル */
    magicCircle: (opts: {
        origin: Vec3;
        radius: number;
        model: string;
        palette?: VfxPalette;
        durationTicks?: number;
        heightScale?: number;
        spinDeg?: number;
        fallbackParticle?: string;
    }): ScriptCommand[] => {
        const diam = Math.max(1.4, opts.radius * 2.0);
        const hScale = opts.heightScale ?? Math.max(1.0, opts.radius * 0.65);
        const dur = Math.max(6, Math.trunc(opts.durationTicks ?? 18));
        const mid = Math.max(2, Math.floor(dur * 0.3));
        const holdEnd = Math.max(mid + 1, dur - 4);
        const spin = opts.spinDeg ?? 90;
        const palette = opts.palette ?? VFX_PALETTE.ASTRAL;
        const groundOrigin: Vec3 = { x: opts.origin.x, y: opts.origin.y + 0.06, z: opts.origin.z };
        return [
            {
                type: "spawnDisplay",
                kind: "item",
                itemModel: opts.model,
                origin: groundOrigin,
                scale: { x: diam * 0.35, y: hScale * 0.3, z: diam * 0.35 },
                leftRotation: quat.axisY(0),
                durationTicks: dur,
                viewers: "java",
                keyframes: [
                    {
                        atTick: 1,
                        durationTicks: mid,
                        leftRotation: quat.axisY(spin * 0.45),
                        scale: { x: diam, y: hScale, z: diam },
                    },
                    {
                        atTick: 1 + mid,
                        durationTicks: Math.max(1, holdEnd - mid),
                        leftRotation: quat.axisY(spin),
                        scale: { x: diam * 1.04, y: hScale * 1.05, z: diam * 1.04 },
                    },
                    {
                        atTick: Math.min(dur - 1, 1 + holdEnd),
                        durationTicks: Math.max(1, dur - holdEnd - 1),
                        leftRotation: quat.axisY(spin * 1.25),
                        scale: { x: diam * 1.12, y: 0.04, z: diam * 1.12 },
                    },
                ],
            },
            vfx.shaderRing(
                { x: opts.origin.x, y: opts.origin.y + 0.12, z: opts.origin.z },
                palette,
                diam * 0.45,
                diam * 1.12,
                Math.min(12, dur),
            ),
            accentParticle({
                pattern: "ring",
                origin: { x: opts.origin.x, y: opts.origin.y + 0.18, z: opts.origin.z },
                radius: opts.radius,
                points: Math.min(20, Math.max(10, Math.round(opts.radius * 4))),
                particle: opts.fallbackParticle ?? "end_rod",
            }),
        ];
    },
} as const;
