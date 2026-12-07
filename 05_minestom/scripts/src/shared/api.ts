/** Build-time content contract; the host supplies concrete context capabilities. */
export interface ScriptIdentity {
    readonly id: string;
}
export interface SkillDefinition<CastContext> extends ScriptIdentity {
    readonly onCast?: (context: CastContext) => undefined;
}
export interface BossDefinition<EncounterContext> extends ScriptIdentity {
    readonly onStart?: (context: EncounterContext) => undefined;
    readonly onThink?: (context: EncounterContext) => undefined;
    readonly onHealthChanged?: (context: EncounterContext) => undefined;
    readonly onEnd?: (context: EncounterContext) => undefined;
}
export interface MobDefinition<MobContext> extends ScriptIdentity {
    readonly onStart?: (context: MobContext) => undefined;
    readonly onThink?: (context: MobContext) => undefined;
    readonly onEnd?: (context: MobContext) => undefined;
}

export function defineSkill<Context>(content: SkillDefinition<Context>): SkillDefinition<Context> {
    return Object.freeze(content);
}
export function defineBoss<Context>(content: BossDefinition<Context>): BossDefinition<Context> {
    return Object.freeze(content);
}
export function defineMob<Context>(content: MobDefinition<Context>): MobDefinition<Context> {
    return Object.freeze(content);
}
