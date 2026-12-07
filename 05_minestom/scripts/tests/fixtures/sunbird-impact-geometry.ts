// Test-only Java SunbirdImpact projection: Y is deliberately not read.
type Horizontal = Readonly<{ x: number; z: number }>;
type Attack = "SOLAR_NOVA" | "SOLAR_FLARE" | "SUNSTRIKE" | "SOLAR_BEAM";
type Point = Horizontal | null;
type Shape = Readonly<{ extent: number; halfWidth: number }>;

const arenaRadius = 18;
const safeRadius = 3;
const attacks: Record<Attack, Shape> = {
    SOLAR_NOVA: { extent: 12, halfWidth: 0 },
    SOLAR_FLARE: { extent: 5, halfWidth: 0 },
    SUNSTRIKE: { extent: 3, halfWidth: 0 },
    SOLAR_BEAM: { extent: 24, halfWidth: 1.25 }
};
const finite = (p: Point): p is Horizontal => p !== null && Number.isFinite(p.x) && Number.isFinite(p.z);
const distanceSquared = (a: Horizontal, b: Horizontal) => {
    const dx = a.x - b.x, dz = a.z - b.z;
    return dx * dx + dz * dz;
};

function hits({ extent, halfWidth }: Shape, origin: Point, direction: Point, target: Point): boolean {
    if (!finite(origin) || !finite(target)) return false;
    if (halfWidth === 0) return distanceSquared(origin, target) <= extent * extent;
    if (!finite(direction)) return false;
    const magnitude = direction.x * direction.x + direction.z * direction.z;
    if (!Number.isFinite(magnitude) || magnitude <= .001) return false;
    const inverse = 1 / Math.sqrt(magnitude);
    const ux = direction.x * inverse, uz = direction.z * inverse;
    const x = target.x - origin.x, z = target.z - origin.z;
    const forward = x * ux + z * uz;
    return !(forward < 0 || forward > extent) && Math.abs(x * uz - z * ux) <= halfWidth;
}

export const ordinaryHits = (attack: Attack, origin: Point, direction: Point, target: Point) =>
    hits(attacks[attack], origin, direction, target);

export const meteorHits = (arena: Point, safe: Point, target: Point): boolean =>
    finite(safe) && finite(target) && hits({ extent: arenaRadius, halfWidth: 0 }, arena, null, target)
        && distanceSquared(safe, target) > safeRadius * safeRadius;

export const outsideArena = (arena: Point, target: Point): boolean =>
    finite(arena) && finite(target) && distanceSquared(arena, target) > arenaRadius * arenaRadius;

export const tackleHits = (origin: Point, facing: Point, destination: Point, target: Point): boolean =>
    finite(origin) && finite(destination) && hits({
        extent: Math.hypot(destination.x - origin.x, destination.z - origin.z), halfWidth: 1.5
    }, origin, facing, target);
