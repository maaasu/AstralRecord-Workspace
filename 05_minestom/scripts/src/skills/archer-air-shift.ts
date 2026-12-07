import { defineSkill } from "@astralrecord/api";

type AirShiftPolicy = Readonly<{
    version: 1;
    direction: "inputOrBackwards";
    reuse: "untilLanding";
    horizontalParameter: string;
    verticalParameter: string;
    soundParameter: string;
    volumeParameter: string;
    pitchParameter: string;
    firstSound: string;
    firstVolume: number;
    firstPitch: number;
    deniedSound: string;
    deniedVolume: number;
    deniedPitch: number;
    lineSpacing: number;
}>;

// レベル解決済みの速度と演出指定を使い、武器・時間クールタイムは要求しない。
const policy = Object.freeze({
    version: 1,
    direction: "inputOrBackwards",
    reuse: "untilLanding",
    horizontalParameter: "horizontalStrength",
    verticalParameter: "verticalStrength",
    soundParameter: "triggerSound",
    volumeParameter: "triggerSoundVolume",
    pitchParameter: "triggerSoundPitch",
    firstSound: "entity.wind_charge.wind_burst",
    firstVolume: 0.85,
    firstPitch: 1.15,
    deniedSound: "block.note_block.bass",
    deniedVolume: 0.5,
    deniedPitch: 0.7,
    lineSpacing: 0.28,
} satisfies AirShiftPolicy);

const hooks = { compileAirShift: () => policy };
export default defineSkill({ id: "archer_air_shift", ...hooks });
