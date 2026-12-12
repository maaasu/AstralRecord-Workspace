"""Generate original player skill cues as deterministic mono Ogg Vorbis."""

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
    end_fade = np.clip((duration - t) / min(0.035, duration * 0.35), 0, 1)
    mix[start:start + count] += voice(t) * end_fade


def envelope(t, attack, decay):
    return (1 - np.exp(-t / attack)) * np.exp(-t / decay)


def sweep_tone(t, start_hz, end_hz, duration):
    phase = start_hz * t + (end_hz - start_hz) * t ** 2 / (2 * duration)
    return np.sin(2 * np.pi * phase)


def bandpass_noise(rng, count, low_win, high_win):
    raw = rng.uniform(-1.0, 1.0, count)
    low = np.convolve(raw, np.hanning(low_win) / max(1e-9, np.hanning(low_win).sum()), mode="same")
    high = np.convolve(raw, np.hanning(high_win) / max(1e-9, np.hanning(high_win).sum()), mode="same")
    return low - high


def shimmer(t, fundamental, decay):
    partials = ((1.0, 1.0), (1.5, 0.36), (2.01, 0.28), (3.02, 0.14), (4.05, 0.06))
    return sum(
        gain * np.sin(2 * np.pi * fundamental * ratio * t)
        * envelope(t, 0.0025, decay / np.sqrt(ratio))
        for ratio, gain in partials
    )


def astral_edge_sweep():
    duration = 0.46
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(701)

    def whoosh(t):
        air = bandpass_noise(rng, len(t), 9, 41)
        body = sweep_tone(t, 240, 920, 0.24) * 0.22 + sweep_tone(t, 520, 1560, 0.24) * 0.12
        return (air * 0.55 + body) * envelope(t, 0.012, 0.085)

    def steel_flash(t):
        return (
            0.34 * sweep_tone(t, 1650, 740, 0.16)
            + 0.18 * sweep_tone(t, 2850, 1280, 0.16)
        ) * envelope(t, 0.002, 0.048)

    place(mix, 0.0, 0.26, whoosh)
    place(mix, 0.02, 0.18, steel_flash)
    place(mix, 0.03, 0.41, lambda t: 0.24 * shimmer(t, 880.0, 0.15))
    place(mix, 0.07, 0.37, lambda t: 0.21 * shimmer(t, 1318.51, 0.14))
    place(mix, 0.12, 0.32, lambda t: 0.16 * shimmer(t, 1760.0, 0.12))
    return mix, 0.84


def astral_edge_hit():
    duration = 0.28
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(702)

    def bite(t):
        crack = bandpass_noise(rng, len(t), 5, 25)
        punch = np.sin(2 * np.pi * (180 * t - 42 * (1 - np.exp(-38 * t)) / 38))
        return 0.52 * crack * envelope(t, 0.001, 0.022) + 0.44 * punch * envelope(t, 0.0015, 0.036)

    place(mix, 0.0, 0.12, bite)
    place(mix, 0.005, 0.24, lambda t: 0.30 * shimmer(t, 1174.66, 0.085))
    place(mix, 0.03, 0.22, lambda t: 0.22 * shimmer(t, 1760.0, 0.075))
    return mix, 0.82


def astral_edge_thrust():
    duration = 0.38
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(703)

    def pierce(t):
        jet = bandpass_noise(rng, len(t), 7, 33)
        lance = sweep_tone(t, 420, 2150, 0.14) * 0.32 + sweep_tone(t, 980, 3100, 0.14) * 0.16
        return (jet * 0.45 + lance) * envelope(t, 0.003, 0.055)

    def burst(t):
        sub = np.sin(2 * np.pi * (135 * t + 75 * (1 - np.exp(-26 * t)) / 26))
        spark = bandpass_noise(rng, len(t), 4, 19)
        return 0.46 * sub * envelope(t, 0.002, 0.065) + 0.32 * spark * envelope(t, 0.001, 0.032)

    place(mix, 0.0, 0.18, pierce)
    place(mix, 0.03, 0.18, burst)
    place(mix, 0.035, 0.33, lambda t: 0.26 * shimmer(t, 1046.5, 0.13))
    place(mix, 0.06, 0.30, lambda t: 0.24 * shimmer(t, 1567.98, 0.12))
    place(mix, 0.09, 0.27, lambda t: 0.18 * shimmer(t, 2093.0, 0.11))
    return mix, 0.85


def smash_swing():
    """Heavy overhead swing with low wind roar."""
    duration = 0.34
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(711)

    def cleave(t):
        air = bandpass_noise(rng, len(t), 15, 65)
        low = sweep_tone(t, 260, 88, 0.28) * 0.48 + sweep_tone(t, 520, 170, 0.24) * 0.18
        return (air * 0.58 + low) * envelope(t, 0.018, 0.095)

    place(mix, 0.0, 0.32, cleave)
    return mix, 0.84


def smash_impact():
    """Ground-shattering heavy slam with sub-bass shockwave and stone crack."""
    duration = 0.52
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(712)

    def thud(t):
        sub = np.sin(2 * np.pi * (52 * t + 95 * (1 - np.exp(-18 * t)) / 18))
        rumble = bandpass_noise(rng, len(t), 23, 95)
        return (0.82 * sub + 0.42 * rumble) * envelope(t, 0.003, 0.17)

    def crack(t):
        debris = bandpass_noise(rng, len(t), 5, 29)
        ring = sweep_tone(t, 780, 240, 0.15) * 0.22
        return (0.58 * debris + ring) * envelope(t, 0.001, 0.045)

    place(mix, 0.0, 0.50, thud)
    place(mix, 0.0, 0.18, crack)
    return mix, 0.88


def quick_shot_shoot():
    """Crisp, brisk bowstring snap with high wind whistle."""
    duration = 0.26
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(721)

    def snap(t):
        twang = sweep_tone(t, 680, 290, 0.12) * 0.42 + sweep_tone(t, 1450, 920, 0.10) * 0.22
        air = bandpass_noise(rng, len(t), 5, 21)
        return (twang + air * 0.48) * envelope(t, 0.0015, 0.048)

    place(mix, 0.0, 0.24, snap)
    place(mix, 0.01, 0.18, lambda t: 0.18 * shimmer(t, 1396.91, 0.06))
    return mix, 0.82


def quick_shot_hit():
    """Clean piercing arrow strike."""
    duration = 0.20
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(722)

    def strike(t):
        impact = bandpass_noise(rng, len(t), 4, 19)
        body = np.sin(2 * np.pi * (240 * t + 110 * (1 - np.exp(-42 * t)) / 42))
        return (0.55 * impact * envelope(t, 0.001, 0.018) + 0.45 * body * envelope(t, 0.001, 0.032))

    place(mix, 0.0, 0.18, strike)
    return mix, 0.82


def blast_arrow_shoot():
    """Heavier flame-charged arrow launch."""
    duration = 0.34
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(731)

    def launch(t):
        twang = sweep_tone(t, 440, 175, 0.16) * 0.45
        flame = bandpass_noise(rng, len(t), 9, 45) * 0.62
        flare = sweep_tone(t, 320, 860, 0.22) * 0.18
        return (twang + flame + flare) * envelope(t, 0.004, 0.088)

    place(mix, 0.0, 0.32, launch)
    return mix, 0.85


def blast_arrow_explode():
    """Fiery blast detonation with punchy boom and crackling tail."""
    duration = 0.56
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(732)

    def boom(t):
        sub = np.sin(2 * np.pi * (46 * t + 115 * (1 - np.exp(-20 * t)) / 20))
        roar = bandpass_noise(rng, len(t), 17, 79)
        return (0.78 * sub + 0.54 * roar) * envelope(t, 0.002, 0.18)

    def flash(t):
        crackle = bandpass_noise(rng, len(t), 3, 17)
        return 0.52 * crackle * envelope(t, 0.001, 0.055)

    place(mix, 0.0, 0.54, boom)
    place(mix, 0.0, 0.22, flash)
    return mix, 0.88


def mana_burst_cast():
    """Resonant arcane wave release with crystalline harmonic swell."""
    duration = 0.48
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(741)

    def pulse(t):
        wave = sweep_tone(t, 190, 620, 0.22) * 0.36 + sweep_tone(t, 380, 1240, 0.22) * 0.18
        air = bandpass_noise(rng, len(t), 11, 49) * 0.34
        return (wave + air) * envelope(t, 0.008, 0.11)

    place(mix, 0.0, 0.30, pulse)
    place(mix, 0.015, 0.44, lambda t: 0.25 * shimmer(t, 659.25, 0.16))
    place(mix, 0.045, 0.41, lambda t: 0.22 * shimmer(t, 987.77, 0.15))
    place(mix, 0.08, 0.38, lambda t: 0.18 * shimmer(t, 1318.51, 0.14))
    return mix, 0.84


def lightning_bolt_cast():
    """High-voltage electric discharge launch."""
    duration = 0.30
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(751)

    def zap(t):
        crackle = bandpass_noise(rng, len(t), 3, 13)
        mod = 0.55 + 0.45 * np.sin(2 * np.pi * 68 * t)
        chirp = sweep_tone(t, 1950, 540, 0.18) * 0.34
        return (crackle * 0.62 * mod + chirp) * envelope(t, 0.002, 0.072)

    place(mix, 0.0, 0.28, zap)
    return mix, 0.84


def lightning_bolt_impact():
    """Sharp thunderbolt crack followed by brief electric rumble."""
    duration = 0.46
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(752)

    def crack(t):
        snap = bandpass_noise(rng, len(t), 3, 15)
        buzz = np.sign(np.sin(2 * np.pi * 120 * t)) * 0.22
        return (0.72 * snap + buzz) * envelope(t, 0.001, 0.045)

    def thunder(t):
        low = np.sin(2 * np.pi * (62 * t + 70 * (1 - np.exp(-16 * t)) / 16))
        rumble = bandpass_noise(rng, len(t), 19, 85)
        return (0.58 * low + 0.42 * rumble) * envelope(t, 0.004, 0.15)

    place(mix, 0.0, 0.18, crack)
    place(mix, 0.01, 0.44, thunder)
    return mix, 0.87


def lightning_bolt_chain():
    """High-pitched arc lightning jump between shocked targets."""
    duration = 0.26
    mix = np.zeros(round(duration * RATE))
    rng = np.random.default_rng(753)

    def arc_zap(t):
        spark = bandpass_noise(rng, len(t), 3, 11)
        buzz = sweep_tone(t, 2600, 980, 0.14) * 0.36
        mod = 0.5 + 0.5 * np.sin(2 * np.pi * 92 * t)
        return (spark * 0.64 * mod + buzz) * envelope(t, 0.001, 0.055)

    place(mix, 0.0, 0.24, arc_zap)
    return mix, 0.83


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
