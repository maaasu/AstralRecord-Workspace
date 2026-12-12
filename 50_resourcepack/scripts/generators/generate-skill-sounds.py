"""Generate Minecraft-native organic Foley skill cues as deterministic mono Ogg Vorbis.

Design rules:
- No synth laser sweeps, no square-wave buzz, no bright bell arpeggios.
- Short, dry physical textures (wind, wood, iron, stone, embers, glass/amethyst)
  designed to layer naturally over vanilla Minecraft combat sounds.
"""

import argparse
from io import BytesIO
from pathlib import Path

import numpy as np
import soundfile


RATE = 44100
OUTPUT = Path(__file__).resolve().parents[2] / "assets/astralrecord/sounds/skill"


def place(mix, offset, duration, voice):
    start = round(offset * RATE)
    count = round(duration * RATE)
    if count <= 0:
        return
    t = np.arange(count) / RATE
    end_fade = np.clip((duration - t) / min(0.025, duration * 0.35), 0, 1)
    mix[start:start + count] += voice(t) * end_fade


def env(t, attack, decay):
    return (1.0 - np.exp(-t / attack)) * np.exp(-t / decay)


def smooth_noise(rng, count, win):
    raw = rng.uniform(-1.0, 1.0, count)
    kernel = np.hanning(max(3, win))
    kernel /= max(1e-9, kernel.sum())
    return np.convolve(raw, kernel, mode="same")


def band_noise(rng, count, low_win, high_win):
    return smooth_noise(rng, count, low_win) - smooth_noise(rng, count, high_win)


def thump(t, hz, decay):
    """Short dry physical body impact (wood/stone/flesh) without synth pitch glide."""
    return np.sin(2.0 * np.pi * hz * t) * env(t, 0.0015, decay)


def glass_ping(t, hz, decay):
    """Subtle single-note amethyst/glass resonance (never an arpeggio)."""
    return (0.72 * np.sin(2.0 * np.pi * hz * t) + 0.28 * np.sin(2.0 * np.pi * hz * 2.02 * t)) * env(t, 0.002, decay)


def crackle_burst(rng, count, density):
    """Sparse organic crackle impulses (embers, gravel, electric sparks)."""
    impulses = np.where(rng.random(count) < density, rng.uniform(-1.0, 1.0, count), 0.0)
    return np.convolve(impulses, np.hanning(9) / 4.5, mode="same")


def astral_edge_sweep():
    """Dry blade air-whoosh with a faint iron edge and one subtle amethyst glint."""
    mix = np.zeros(round(0.28 * RATE))
    rng = np.random.default_rng(801)
    place(mix, 0.0, 0.22, lambda t: band_noise(rng, len(t), 11, 55) * 0.85 * env(t, 0.015, 0.055))
    place(mix, 0.02, 0.14, lambda t: band_noise(rng, len(t), 5, 19) * 0.35 * env(t, 0.006, 0.032))
    place(mix, 0.04, 0.22, lambda t: 0.16 * glass_ping(t, 1174.66, 0.065))
    return mix, 0.72


def astral_edge_hit():
    """Dry physical sword-hit thud + brief crisp iron/glass accent."""
    mix = np.zeros(round(0.18 * RATE))
    rng = np.random.default_rng(802)
    place(mix, 0.0, 0.09, lambda t: (0.65 * band_noise(rng, len(t), 5, 29) + 0.55 * thump(t, 145.0, 0.022)) * env(t, 0.001, 0.022))
    place(mix, 0.008, 0.14, lambda t: 0.14 * glass_ping(t, 1567.98, 0.042))
    return mix, 0.72


def astral_edge_thrust():
    """Focused dry air-pierce and tight wooden/iron impact."""
    mix = np.zeros(round(0.24 * RATE))
    rng = np.random.default_rng(803)
    place(mix, 0.0, 0.14, lambda t: band_noise(rng, len(t), 7, 35) * 0.75 * env(t, 0.004, 0.035))
    place(mix, 0.025, 0.12, lambda t: (0.68 * thump(t, 130.0, 0.030) + 0.45 * band_noise(rng, len(t), 4, 21)) * env(t, 0.001, 0.028))
    place(mix, 0.03, 0.18, lambda t: 0.16 * glass_ping(t, 1318.51, 0.055))
    return mix, 0.74


def smash_swing():
    """Heavy low air-whoosh of a blunt weapon swinging down."""
    mix = np.zeros(round(0.24 * RATE))
    rng = np.random.default_rng(811)
    place(mix, 0.0, 0.22, lambda t: (0.82 * band_noise(rng, len(t), 19, 89) + 0.30 * thump(t, 95.0, 0.055)) * env(t, 0.018, 0.062))
    return mix, 0.74


def smash_impact():
    """Dry stone/dirt crunch with a heavy grounded thud."""
    mix = np.zeros(round(0.34 * RATE))
    rng = np.random.default_rng(812)
    place(mix, 0.0, 0.26, lambda t: (0.78 * thump(t, 72.0, 0.065) + 0.52 * smooth_noise(rng, len(t), 35)) * env(t, 0.002, 0.085))
    place(mix, 0.0, 0.16, lambda t: (0.55 * band_noise(rng, len(t), 5, 25) + 0.45 * crackle_burst(rng, len(t), 0.018)) * env(t, 0.001, 0.045))
    return mix, 0.78


def quick_shot_shoot():
    """Dry wooden bow-twang and brisk feather-air zip."""
    mix = np.zeros(round(0.18 * RATE))
    rng = np.random.default_rng(821)
    place(mix, 0.0, 0.08, lambda t: (0.62 * thump(t, 260.0, 0.018) + 0.35 * thump(t, 410.0, 0.012)) * env(t, 0.001, 0.022))
    place(mix, 0.006, 0.15, lambda t: band_noise(rng, len(t), 5, 23) * 0.68 * env(t, 0.004, 0.036))
    return mix, 0.72


def quick_shot_hit():
    """Short dry arrow-thunk."""
    mix = np.zeros(round(0.14 * RATE))
    rng = np.random.default_rng(822)
    place(mix, 0.0, 0.10, lambda t: (0.68 * thump(t, 195.0, 0.018) + 0.48 * band_noise(rng, len(t), 4, 19)) * env(t, 0.001, 0.020))
    return mix, 0.72


def blast_arrow_shoot():
    """Dry bow release with a brief ember puff."""
    mix = np.zeros(round(0.24 * RATE))
    rng = np.random.default_rng(831)
    place(mix, 0.0, 0.09, lambda t: 0.58 * thump(t, 210.0, 0.022))
    place(mix, 0.005, 0.21, lambda t: (0.72 * band_noise(rng, len(t), 11, 51) + 0.32 * crackle_burst(rng, len(t), 0.012)) * env(t, 0.006, 0.055))
    return mix, 0.74


def blast_arrow_explode():
    """Dry Minecraft-style blast puff + ember crackle."""
    mix = np.zeros(round(0.36 * RATE))
    rng = np.random.default_rng(832)
    place(mix, 0.0, 0.30, lambda t: (0.74 * smooth_noise(rng, len(t), 31) + 0.58 * thump(t, 68.0, 0.075)) * env(t, 0.002, 0.095))
    place(mix, 0.01, 0.24, lambda t: (0.48 * band_noise(rng, len(t), 5, 25) + 0.52 * crackle_burst(rng, len(t), 0.020)) * env(t, 0.002, 0.068))
    return mix, 0.78


def mana_burst_cast():
    """Soft expanding air wave with a warm single-note amethyst resonance."""
    mix = np.zeros(round(0.30 * RATE))
    rng = np.random.default_rng(841)
    place(mix, 0.0, 0.24, lambda t: band_noise(rng, len(t), 15, 69) * 0.72 * env(t, 0.014, 0.065))
    place(mix, 0.01, 0.26, lambda t: 0.26 * glass_ping(t, 783.99, 0.085))
    return mix, 0.72


def lightning_bolt_cast():
    """Short dry static snap + crisp air crack."""
    mix = np.zeros(round(0.18 * RATE))
    rng = np.random.default_rng(851)
    place(mix, 0.0, 0.14, lambda t: (0.65 * crackle_burst(rng, len(t), 0.028) + 0.58 * band_noise(rng, len(t), 4, 19)) * env(t, 0.001, 0.032))
    return mix, 0.72


def lightning_bolt_impact():
    """Dry thunder snap and short rolling air rumble."""
    mix = np.zeros(round(0.32 * RATE))
    rng = np.random.default_rng(852)
    place(mix, 0.0, 0.12, lambda t: (0.72 * band_noise(rng, len(t), 3, 15) + 0.52 * crackle_burst(rng, len(t), 0.032)) * env(t, 0.001, 0.028))
    place(mix, 0.015, 0.28, lambda t: (0.65 * smooth_noise(rng, len(t), 39) + 0.35 * thump(t, 78.0, 0.07)) * env(t, 0.004, 0.085))
    return mix, 0.76


def lightning_bolt_chain():
    """Short dry electric arc snap."""
    mix = np.zeros(round(0.16 * RATE))
    rng = np.random.default_rng(853)
    place(mix, 0.0, 0.13, lambda t: (0.70 * crackle_burst(rng, len(t), 0.035) + 0.52 * band_noise(rng, len(t), 3, 13)) * env(t, 0.001, 0.028))
    return mix, 0.72


def encode(samples, peak, serial):
    buffer = BytesIO()
    soundfile.write(buffer, samples * (peak / np.max(np.abs(samples))), RATE,
                    format="OGG", subtype="VORBIS")
    data = bytearray(buffer.getvalue())

    offset = 0
    while offset < len(data):
        segment_end = offset + 27 + data[offset + 26]
        end = segment_end + sum(data[offset + 27:segment_end])
        data[offset + 14:offset + 18] = serial.to_bytes(4, "little")
        data[offset + 22:offset + 26] = bytes(4)
        crc = 0
        for byte in data[offset:end]:
            crc ^= byte << 24
            for _ in range(8):
                polynomial = 0x04C11DB7 if crc & 0x80000000 else 0
                crc = ((crc << 1) ^ polynomial) & 0xFFFFFFFF
        data[offset + 22:offset + 26] = crc.to_bytes(4, "little")
        offset = end
    return bytes(data)


CUES = (
    ("adventurer_astral_edge/sweep", astral_edge_sweep, 0x41534501),
    ("adventurer_astral_edge/hit", astral_edge_hit, 0x41534502),
    ("adventurer_astral_edge/thrust", astral_edge_thrust, 0x41534503),
    ("adventurer_smash/swing", smash_swing, 0x41534511),
    ("adventurer_smash/impact", smash_impact, 0x41534512),
    ("adventurer_quick_shot/shoot", quick_shot_shoot, 0x41534521),
    ("adventurer_quick_shot/hit", quick_shot_hit, 0x41534522),
    ("adventurer_blast_arrow/shoot", blast_arrow_shoot, 0x41534531),
    ("adventurer_blast_arrow/explode", blast_arrow_explode, 0x41534532),
    ("adventurer_mana_burst/cast", mana_burst_cast, 0x41534541),
    ("adventurer_lightning_bolt/cast", lightning_bolt_cast, 0x41534551),
    ("adventurer_lightning_bolt/impact", lightning_bolt_impact, 0x41534552),
    ("adventurer_lightning_bolt/chain", lightning_bolt_chain, 0x41534553),
)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()

    for rel_name, synth, serial in CUES:
        path = OUTPUT / f"{rel_name}.ogg"
        encoded = encode(*synth(), serial)
        if args.check:
            if not path.is_file() or path.read_bytes() != encoded:
                raise SystemExit(f"mismatch: {path}")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(encoded)
    print("OK" if args.check else f"generated {len(CUES)} cues")


if __name__ == "__main__":
    main()
