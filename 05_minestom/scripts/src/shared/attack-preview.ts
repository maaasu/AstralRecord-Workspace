import type {
    AttackKind,
    DamageAreaCommand,
    DamageEntityCommand,
    ElementKind,
    MobEventContext,
    RgbColor,
    ScriptCommand,
    TelegraphCommand,
    Vec3,
} from "@astralrecord/api";
import { cmd, vec } from "@astralrecord/kit";

// 非対応パック・統合版でもシェーダーの外枠と同じ赤橙で危険範囲を伝える。
const warning = { particle: "dust", rgb: [255, 80, 48] as RgbColor } as const;

export function circle(origin: Vec3, radius: number, durationTicks: number, timerId?: string) {
    return cmd.telegraph({ ...warning, shape: "circle", origin, radius, durationTicks, timerId });
}

export function lane(origin: Vec3, direction: Vec3, length: number, width: number, durationTicks: number, timerId?: string) {
    return cmd.telegraph({ ...warning, shape: "box", origin, direction, length, width, durationTicks, timerId });
}

export function rect(origin: Vec3, direction: Vec3, length: number, width: number, durationTicks: number, timerId?: string) {
    return cmd.telegraph({ ...warning, shape: "rect", origin, direction, length, width, durationTicks, timerId });
}

export function cone(origin: Vec3, direction: Vec3, radius: number, angle: number, durationTicks: number, timerId?: string) {
    return cmd.telegraph({ ...warning, shape: "cone", origin, direction, radius, angle, durationTicks, timerId });
}

export function arc(
    origin: Vec3,
    direction: Vec3,
    radius: number,
    startAngle: number,
    endAngle: number,
    durationTicks: number,
    timerId?: string,
) {
    return cmd.telegraph({ ...warning, shape: "arc", origin, direction, radius, startAngle, endAngle, durationTicks, timerId });
}

export function ring(origin: Vec3, innerRadius: number, outerRadius: number, durationTicks: number, timerId?: string) {
    return cmd.telegraph({ ...warning, shape: "ring", origin, innerRadius, radius: outerRadius, durationTicks, timerId });
}

export function cross(origin: Vec3, direction: Vec3, length: number, width: number, durationTicks: number, timerId?: string) {
    return cmd.telegraph({ ...warning, shape: "cross", origin, direction, length, width, durationTicks, timerId });
}

export function sphere(origin: Vec3, radius: number, durationTicks: number, timerId?: string) {
    return cmd.telegraph({ ...warning, shape: "sphere", origin, radius, durationTicks, timerId });
}

export function cylinder(origin: Vec3, radius: number, height: number, durationTicks: number, timerId?: string) {
    return cmd.telegraph({ ...warning, shape: "cylinder", origin, radius, height, durationTicks, timerId });
}

export function beam(
    origin: Vec3,
    direction: Vec3,
    length: number,
    radius: number,
    durationTicks: number,
    timerId?: string,
    clipBlocks = true,
) {
    return cmd.telegraph({
        ...warning,
        shape: "beam",
        origin,
        direction,
        length,
        radius,
        width: radius * 2,
        clipBlocks,
        durationTicks,
        timerId,
    });
}

export function cuboid(
    origin: Vec3,
    direction: Vec3,
    width: number,
    height: number,
    length: number,
    durationTicks: number,
    timerId?: string,
) {
    return cmd.telegraph({ ...warning, shape: "cuboid", origin, direction, width, height, length, durationTicks, timerId });
}

/**
 * 予告表示（Java 側で自動生成する 2D/3D シェーダー予告）と着弾時の当たり判定で共有する範囲定義。
 * TS 側では当たり判定の形状と大きさだけを指定し、描画・遮蔽クリップ・表示設定切替は Java 共通側へ任せる。
 */
export type AttackAreaSpec =
    | {
          readonly shape: "circle";
          readonly origin: Vec3;
          readonly radius: number;
          readonly height?: number;
      }
    | {
          readonly shape: "box";
          readonly origin: Vec3;
          readonly direction: Vec3;
          readonly length: number;
          readonly width: number;
          readonly height?: number;
      }
    | {
          readonly shape: "rect";
          readonly origin: Vec3;
          readonly direction: Vec3;
          readonly length: number;
          readonly width: number;
          readonly height?: number;
      }
    | {
          readonly shape: "cone";
          readonly origin: Vec3;
          readonly direction: Vec3;
          readonly radius: number;
          readonly angle: number;
          readonly height?: number;
      }
    | {
          readonly shape: "arc";
          readonly origin: Vec3;
          readonly direction: Vec3;
          readonly radius: number;
          readonly startAngle: number;
          readonly endAngle: number;
          readonly height?: number;
      }
    | {
          readonly shape: "ring";
          readonly origin: Vec3;
          readonly innerRadius: number;
          readonly outerRadius: number;
          readonly height?: number;
      }
    | {
          readonly shape: "cross";
          readonly origin: Vec3;
          readonly direction: Vec3;
          readonly length: number;
          readonly width: number;
          readonly height?: number;
      }
    | {
          readonly shape: "sphere";
          readonly origin: Vec3;
          readonly radius: number;
      }
    | {
          readonly shape: "cylinder";
          readonly origin: Vec3;
          readonly radius: number;
          readonly height: number;
      }
    | {
          readonly shape: "beam";
          readonly origin: Vec3;
          readonly direction: Vec3;
          readonly length: number;
          readonly radius: number;
          readonly clipBlocks?: boolean;
      }
    | {
          readonly shape: "cuboid";
          readonly origin: Vec3;
          readonly direction: Vec3;
          readonly width: number;
          readonly height: number;
          readonly length: number;
      };

/** 範囲攻撃のダメージ条件（着弾時に damageArea コマンドへそのまま展開する）。 */
export interface AreaDamageSpec {
    readonly attack: AttackKind;
    readonly ratio: number;
    readonly element?: ElementKind;
    readonly height?: number;
    readonly knockback?: number;
    readonly hitParticle?: string;
    readonly hitSound?: string;
    readonly defensePenetration?: number;
    readonly maxHealthDamageRatio?: number;
    readonly maxTargets?: number;
}

export interface AreaPreviewOptions {
    readonly timerId?: string;
    readonly particle?: string;
    readonly rgb?: RgbColor;
}

/** AttackAreaSpec と完全一致する 2D/3D テレグラフ（シェーダー警告付き）を生成する。 */
export function previewArea(
    area: AttackAreaSpec,
    durationTicks: number,
    opts: AreaPreviewOptions = {},
): TelegraphCommand {
    const particle = opts.particle ?? warning.particle;
    // dust 以外のパーティクルが明示指定された場合は rgb を付けず、指定パーティクルをそのまま描画する。
    const rgb = opts.rgb ?? (opts.particle && opts.particle !== "dust" ? undefined : warning.rgb);
    const timerId = opts.timerId;
    switch (area.shape) {
        case "circle":
            return cmd.telegraph({
                shape: "circle",
                origin: area.origin,
                radius: area.radius,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
        case "box":
            return cmd.telegraph({
                shape: "box",
                origin: area.origin,
                direction: area.direction,
                length: area.length,
                width: area.width,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
        case "rect":
            return cmd.telegraph({
                shape: "rect",
                origin: area.origin,
                direction: area.direction,
                length: area.length,
                width: area.width,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
        case "cone":
            return cmd.telegraph({
                shape: "cone",
                origin: area.origin,
                direction: area.direction,
                radius: area.radius,
                angle: area.angle,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
        case "arc":
            return cmd.telegraph({
                shape: "arc",
                origin: area.origin,
                direction: area.direction,
                radius: area.radius,
                startAngle: area.startAngle,
                endAngle: area.endAngle,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
        case "ring":
            return cmd.telegraph({
                shape: "ring",
                origin: area.origin,
                innerRadius: area.innerRadius,
                radius: area.outerRadius,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
        case "cross":
            return cmd.telegraph({
                shape: "cross",
                origin: area.origin,
                direction: area.direction,
                length: area.length,
                width: area.width,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
        case "sphere":
            return cmd.telegraph({
                shape: "sphere",
                origin: area.origin,
                radius: area.radius,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
        case "cylinder":
            return cmd.telegraph({
                shape: "cylinder",
                origin: area.origin,
                radius: area.radius,
                height: area.height,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
        case "beam":
            return cmd.telegraph({
                shape: "beam",
                origin: area.origin,
                direction: area.direction,
                length: area.length,
                radius: area.radius,
                width: area.radius * 2,
                clipBlocks: area.clipBlocks ?? true,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
        case "cuboid":
            return cmd.telegraph({
                shape: "cuboid",
                origin: area.origin,
                direction: area.direction,
                width: area.width,
                height: area.height,
                length: area.length,
                durationTicks,
                particle,
                rgb,
                timerId,
            });
    }
}

/** AttackAreaSpec と同じ座標・寸法の damageArea コマンドを生成する。 */
export function damageFromArea(area: AttackAreaSpec, damage: AreaDamageSpec): DamageAreaCommand {
    const areaHeight = "height" in area ? area.height : undefined;
    const common = {
        origin: area.origin,
        height: areaHeight ?? damage.height,
        attack: damage.attack,
        ratio: damage.ratio,
        element: damage.element,
        knockback: damage.knockback,
        hitParticle: damage.hitParticle,
        hitSound: damage.hitSound,
        defensePenetration: damage.defensePenetration,
        maxHealthDamageRatio: damage.maxHealthDamageRatio,
        maxTargets: damage.maxTargets,
    };
    switch (area.shape) {
        case "circle":
            return cmd.damageArea({
                ...common,
                shape: "radius",
                radius: area.radius,
            });
        case "box":
            return cmd.damageArea({
                ...common,
                shape: "box",
                direction: area.direction,
                length: area.length,
                width: area.width,
            });
        case "rect":
            return cmd.damageArea({
                ...common,
                shape: "rect",
                direction: area.direction,
                length: area.length,
                width: area.width,
            });
        case "cone":
            return cmd.damageArea({
                ...common,
                shape: "cone",
                direction: area.direction,
                range: area.radius,
                angle: area.angle,
            });
        case "arc":
            return cmd.damageArea({
                ...common,
                shape: "arc",
                direction: area.direction,
                range: area.radius,
                startAngle: area.startAngle,
                endAngle: area.endAngle,
            });
        case "ring":
            return cmd.damageArea({
                ...common,
                shape: "ring",
                innerRadius: area.innerRadius,
                radius: area.outerRadius,
            });
        case "cross":
            return cmd.damageArea({
                ...common,
                shape: "cross",
                direction: area.direction,
                length: area.length,
                width: area.width,
            });
        case "sphere":
            return cmd.damageArea({
                ...common,
                shape: "sphere",
                radius: area.radius,
            });
        case "cylinder":
            return cmd.damageArea({
                ...common,
                shape: "cylinder",
                radius: area.radius,
                height: area.height,
            });
        case "beam":
            return cmd.damageArea({
                ...common,
                shape: "beam",
                direction: area.direction,
                length: area.length,
                radius: area.radius,
                clipBlocks: area.clipBlocks ?? true,
            });
        case "cuboid":
            return cmd.damageArea({
                ...common,
                shape: "cuboid",
                direction: area.direction,
                width: area.width,
                height: area.height,
                length: area.length,
            });
    }
}

export interface PrepareAreaAttackOptions {
    /** 予告の自動キャンセル・着弾通知で共有するタイマー ID */
    readonly timerId: string;
    /** 予告表示と着弾判定の両方に使う範囲定義 */
    readonly area: AttackAreaSpec;
    /** 予告から着弾までの猶予 tick */
    readonly warningTicks: number;
    /** 着弾時に与えるダメージ設定 */
    readonly damage: AreaDamageSpec;
    /** パーティクル色などの上書き（省略時は赤橙の標準危険色） */
    readonly preview?: Omit<AreaPreviewOptions, "timerId">;
    /** 着弾タイマーの state へ併せて引き継ぐ追加情報 */
    readonly state?: Record<string, unknown>;
}

/**
 * 範囲攻撃の当たり判定を定義しつつ、同一形状のシェーダー当たり判定表示（telegraph）と
 * 着弾タイマーを必ずセットで生成する。
 */
export function prepareAreaAttack(opts: PrepareAreaAttackOptions): ScriptCommand[] {
    const timerState: Record<string, unknown> = {
        ...opts.state,
        origin: opts.area.origin,
        attackArea: opts.area,
        attackDamage: opts.damage,
    };
    if ("direction" in opts.area) {
        timerState.direction = opts.area.direction;
    }
    return [
        previewArea(opts.area, opts.warningTicks, { ...opts.preview, timerId: opts.timerId }),
        cmd.timer(opts.timerId, opts.warningTicks, { state: timerState }),
    ];
}

/** prepareAreaAttack で保存した当たり判定・ダメージ設定から damageArea コマンドを取り出す。 */
export function areaDamageFromState(ctx: MobEventContext): DamageAreaCommand[] {
    const area = ctx.state.attackArea as AttackAreaSpec | undefined;
    const damage = ctx.state.attackDamage as AreaDamageSpec | undefined;
    if (!area || !damage) return [];
    return [damageFromArea(area, damage)];
}

/** prepareAreaAttack で保存した当たり判定定義を onTimer 側で参照する。 */
export function areaFromState(ctx: MobEventContext): AttackAreaSpec | undefined {
    return ctx.state.attackArea as AttackAreaSpec | undefined;
}

// 単体攻撃は溜め開始時の射程を示し、別のプレイヤーへの標的変更を防ぐ。
export const MELEE_TIMER = "melee_hit";

export function prepareMelee(origin: Vec3, radius: number, ticks: number, hit: DamageEntityCommand) {
    return [
        circle(origin, radius, ticks, MELEE_TIMER),
        cmd.timer(MELEE_TIMER, ticks, { state: { origin, radius, hit } }),
    ];
}

export function resolveMelee(ctx: MobEventContext) {
    const { origin, radius, hit } = ctx.state as { origin: Vec3; radius: number; hit: DamageEntityCommand };
    const target = ctx.nearbyPlayers.find(p => p.id === hit.targetId);
    // 円から逃れた、遮蔽に隠れた、または攻撃者が吹き飛ばされた場合は空振り。
    if (!target || target.visible === false || vec.distance(origin, target.position) > radius
        || vec.distance(ctx.self.position, target.position) > radius) return {};
    return { commands: [hit] };
}

interface Shot {
    origin: Vec3;
    direction: Vec3;
    range: number;
    hitRadius: number;
}

// 予告と発射で 3D 発射点（目線）・3D 射線・判定半径を共有し、Java 側で壁衝突クリップと 3D 表示を自動処理する。
export function prepareShot(_feet: Vec3, shot: Shot, ticks: number, timerId: string) {
    return [
        beam(shot.origin, shot.direction, shot.range, shot.hitRadius, ticks, timerId, true),
        cmd.timer(timerId, ticks, { state: { shot } }),
    ];
}

// 構えた位置から外れるほど吹き飛ばされたら、離れた場所からの発射を中止する。
export function lockedShot(ctx: MobEventContext) {
    const shot = ctx.state.shot as Shot | undefined;
    return shot && vec.distance(shot.origin, ctx.self.eyePosition) <= shot.hitRadius ? shot : undefined;
}
