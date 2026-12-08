// Test-only projection of SunbirdCadence, SunbirdTeleport and SunbirdCastQueue.
// No runtime registration, damage, world loads, or packet emission.
type Point = Readonly<{ x: number; y: number; z: number }>;
type Scope = Readonly<{ instance: string; entity: number }>;
type Attack = "SOLAR_NOVA" | "SOLAR_FLARE" | "SUNSTRIKE" | "SOLAR_BEAM";
type Window = Readonly<{ id: number; attack: Attack | null; anchor: Point; facing: Point; safeCenter: Point | null; impactAt: number }>;
type Tackle = Readonly<{ origin: Point; destination: Point; facing: Point; impactAt: number }>;
type Event =
    | { kind: "warning" | "impact" | "cancel"; window: Window }
    | { kind: "tackleWarning" | "tackleImpact" | "tackleCancel"; tackle: Tackle }
    | { kind: "meteorCharge"; position: Point; finishesAt: number }
    | { kind: "releaseMeteor" }
    | { kind: "teleport"; origin: Point; destination: Point };
type Input = Readonly<{
    scope: Scope; tick: number; boss: Point; facing: Point; health: number; maximum: number;
    alive: boolean; canRunAi: boolean; scripted: boolean;
    targets: readonly Readonly<{ instance: string; position: Point }>[];
}>;
type Options = Readonly<{
    enabled: boolean; scope: Scope; arena: Point; firstPulse: number;
    nextDouble: () => number; loaded: (point: Point) => boolean;
}>;
const phaseOne: readonly Attack[] = ["SOLAR_NOVA", "SOLAR_FLARE", "SUNSTRIKE", "SOLAR_BEAM", "SOLAR_FLARE", "SUNSTRIKE"];
const phaseTwo: readonly Attack[] = ["SOLAR_NOVA", "SOLAR_BEAM", "SUNSTRIKE", "SOLAR_FLARE", "SOLAR_BEAM", "SUNSTRIKE"];
const warnings: Record<Attack, number> = { SOLAR_NOVA: 60, SOLAR_FLARE: 20, SUNSTRIKE: 25, SOLAR_BEAM: 30 };
const point = (x: number, y: number, z: number): Point => ({ x, y, z });
const finite = (p: Point): boolean => p != null && [p.x, p.y, p.z].every(Number.isFinite);
const distance = (a: Point, b: Point) => (a.x - b.x) ** 2 + (a.z - b.z) ** 2;
const outside = (arena: Point, p: Point) => distance(arena, p) > 18 ** 2;
function direction(origin: Point, target: Point, fallback: Point): Point {
    let x = target.x - origin.x, z = target.z - origin.z;
    if (x * x + z * z <= .001 && finite(fallback)) ({ x, z } = fallback);
    const lengthSquared = x * x + z * z;
    return lengthSquared > .001 ? point(x / Math.sqrt(lengthSquared), 0, z / Math.sqrt(lengthSquared)) : point(0, 0, 1);
}

export function createCastQueue({ enabled, scope, arena, firstPulse, nextDouble, loaded }: Options) {
    if (!finite(arena) || !Number.isSafeInteger(firstPulse) || firstPulse < 0) throw new RangeError("Invalid arena or tick");
    const home = { ...arena }, owner = { ...scope };
    let closed = !enabled, processed = -1, id = 0, chargeUntil = -1, meteorTriggered = false;
    let pending: Window | null = null, tackle: Tackle | null = null;
    let nextAction = firstPulse + 40, nextTeleport = firstPulse + 240, actionIndex = 0, teleportIndex = 0;
    const immune = () => chargeUntil !== -1 || (pending !== null && pending.attack === null);
    function close(): Event[] {
        if (closed) return [];
        closed = true;
        const output: Event[] = [];
        if (pending) output.push({ kind: "cancel", window: pending });
        if (tackle) output.push({ kind: "tackleCancel", tackle });
        if (immune()) output.push({ kind: "releaseMeteor" });
        pending = tackle = null;
        chargeUntil = -1;
        return output;
    }
    function pulse(input: Input): Event[] {
        const { tick, alive, health, maximum, canRunAi, boss, facing } = input;
        if (closed || input.scope.instance !== owner.instance || input.scope.entity !== owner.entity
            || !Number.isSafeInteger(tick) || tick < firstPulse || tick <= processed || (tick - firstPulse) % 5) return [];
        processed = tick;
        if (!alive || !finite(boss) || ![health, maximum].every(hp => Number.isFinite(hp) && hp > 0)) return close();
        const output: Event[] = [];
        let primary: Point | null = null, inside: Point | null = null;
        let primaryDistance = 32 ** 2, insideDistance = Infinity;
        for (const target of input.targets) {
            if (target.instance !== owner.instance || !finite(target.position)) continue;
            const separation = distance(boss, target.position);
            if (separation <= primaryDistance && (!primary || separation < primaryDistance)) {
                primary = { ...target.position };
                primaryDistance = separation;
            }
            if (!outside(home, target.position) && separation < insideDistance) {
                inside = { ...target.position };
                insideDistance = separation;
            }
        }
        if (pending) {
            if (pending.attack !== null && (!primary || !canRunAi)) {
                output.push({ kind: "cancel", window: pending });
                pending = null;
            } else if (tick >= pending.impactAt) {
                output.push({ kind: "impact", window: pending });
                if (pending.attack === null) output.push({ kind: "releaseMeteor" });
                pending = null;
            }
        }
        let returned = false;
        if (tackle) {
            if (!canRunAi) {
                output.push({ kind: "tackleCancel", tackle });
                tackle = null;
            } else if (tick >= tackle.impactAt) {
                output.push({ kind: "tackleImpact", tackle });
                tackle = null;
                returned = true;
            }
        }
        if (chargeUntil !== -1 && tick >= chargeUntil) {
            chargeUntil = -1;
            const angle = nextDouble() * 2 * Math.PI, radius = Math.sqrt(nextDouble()) * (18 - 3);
            pending = { id: ++id, attack: null, anchor: home, facing: point(0, 0, 0),
                safeCenter: point(home.x + radius * Math.cos(angle), home.y, home.z + radius * Math.sin(angle)), impactAt: tick + 80 };
            output.push({ kind: "warning", window: pending });
        }
        const meteorDue = !meteorTriggered && health / maximum <= .30;
        let scripted = input.scripted || chargeUntil !== -1 || (pending !== null && (pending.attack === null || pending.attack === "SOLAR_NOVA"))
            || tackle !== null || returned;
        if (!scripted && !meteorDue && canRunAi && outside(home, boss) && inside) {
            const extent = Math.sqrt(distance(home, inside));
            const scale = extent > 9 ? 9 / extent : 1;
            const destination = point(home.x + scale * (inside.x - home.x), inside.y + 1, home.z + scale * (inside.z - home.z));
            if (loaded(destination)) {
                tackle = { origin: { ...boss }, destination, facing: direction(boss, destination, facing), impactAt: tick + 10 };
                output.push({ kind: "tackleWarning", tackle });
                nextAction = Math.max(nextAction, tick + 30);
                scripted = true;
            }
        }
        if (canRunAi && tick >= nextTeleport) {
            const angle = 2 * Math.PI * teleportIndex / 6;
            const destination = point(home.x + 7 * Math.cos(angle), home.y, home.z + 7 * Math.sin(angle));
            if (!scripted && !meteorDue && primary && loaded(destination)) {
                output.push({ kind: "teleport", origin: { ...boss }, destination });
                teleportIndex = (teleportIndex + 1) % 6;
                nextTeleport = tick + 240;
                nextAction = Math.max(nextAction, tick + 20);
            } else nextTeleport = tick + 20;
        }
        if (meteorDue) {
            meteorTriggered = true;
            nextAction = tick + 200;
            if (pending) output.push({ kind: "cancel", window: pending });
            if (tackle) output.push({ kind: "tackleCancel", tackle });
            pending = tackle = null;
            chargeUntil = tick + 100;
            output.push({ kind: "meteorCharge", position: point(home.x, home.y + 5, home.z), finishesAt: chargeUntil });
        } else if (canRunAi && !scripted && tick >= nextAction) {
            if (!primary || pending) {
                nextAction = tick + 20;
            } else {
                const phase = meteorTriggered ? phaseTwo : phaseOne;
                const attack = phase[actionIndex]!;
                actionIndex = (actionIndex + 1) % phase.length;
                nextAction = tick + (meteorTriggered ? 46 : 60);
                pending = { id: ++id, attack, anchor: attack === "SUNSTRIKE" ? primary : { ...boss },
                    facing: direction(boss, primary, facing), safeCenter: null, impactAt: tick + warnings[attack] };
                output.push({ kind: "warning", window: pending });
            }
        }
        return output;
    }
    return { pulse, close, immune };
}
