import type { DamageEntityCommand, MobEventContext, Vec3 } from "@astralrecord/api";
import { cmd, vec } from "@astralrecord/kit";

// 非対応パックでもシェーダーの外枠と同じ赤橙で危険範囲を伝える。
const warning = { particle: "dust", rgb: [255, 80, 48] } as const;

export function circle(origin: Vec3, radius: number, durationTicks: number, timerId?: string) {
    return cmd.telegraph({ ...warning, shape: "circle", origin, radius, durationTicks, timerId });
}

export function lane(origin: Vec3, direction: Vec3, length: number, width: number, durationTicks: number, timerId?: string) {
    return cmd.telegraph({ ...warning, shape: "box", origin, direction, length, width, durationTicks, timerId });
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

// 予告と発射で原点・射線・判定幅を共有する。飛距離は床に投影し、半径を全幅に直す。
export function prepareShot(feet: Vec3, shot: Shot, ticks: number, timerId: string) {
    const flat = vec.horizontal(shot.direction);
    const length = vec.length(flat) * shot.range;
    return [
        length > 0 ? lane(feet, vec.normalize(flat), length, shot.hitRadius * 2, ticks, timerId)
            : circle(feet, shot.hitRadius, ticks, timerId),
        cmd.timer(timerId, ticks, { state: { shot } }),
    ];
}

// 構えた位置から外れるほど吹き飛ばされたら、離れた場所からの発射を中止する。
export function lockedShot(ctx: MobEventContext) {
    const shot = ctx.state.shot as Shot | undefined;
    return shot && vec.distance(shot.origin, ctx.self.eyePosition) <= shot.hitRadius ? shot : undefined;
}
