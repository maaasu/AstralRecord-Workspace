"""Generate Minecraft-native organic Foley gathering cues as deterministic mono Ogg Vorbis.

Design rules:
- No synth laser sweeps, no square-wave buzz, no bright bell arpeggios.
- Short, dry physical textures (iron pickaxe on stone, crumbling rock, rustling leaves/stems,
  botanical snip) designed to layer naturally over vanilla Minecraft block sounds.
"""

import argparse
from io import BytesIO
from pathlib import Path

import numpy as np
import soundfile


RATE = 44100
OUTPUT = Path(__file__).resolve().parents[2] / "assets/astralrecord/sounds/gathering"


def place(mix, offset, duration, voice):
    start = round(offset * RATE)
    count = round(duration * RATE)
    if count <= 0:
        return
    t = np.arange(count) / RATE
    end_fade = np.clip((duration - t) / min(0.02, duration * 0.35), 0, 1)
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
    return np.sin(2.0 * np.pi * hz * t) * env(t, 0.0012, decay)


def mineral_clink(t, hz, decay):
    """Dry iron-on-stone / quartz overtone tap without bell sustain."""
    return (
        0.58 * np.sin(2.0 * np.pi * hz * t)
        + 0.28 * np.sin(2.0 * np.pi * hz * 1.49 * t)
        + 0.14 * np.sin(2.0 * np.pi * hz * 2.31 * t)
    ) * env(t, 0.0008, decay)


def crackle_burst(rng, count, density):
    impulses = np.where(rng.random(count) < density, rng.uniform(-1.0, 1.0, count), 0.0)
    return np.convolve(impulses, np.hanning(7) / 3.5, mode="same")


def mining_hit():
    """Crisp iron pickaxe clink on ore/stone with tiny dry rock chips."""
    mix = np.zeros(round(0.20 * RATE))
    rng = np.random.default_rng(1201)
    place(mix, 0.0, 0.065, lambda t: (
        0.62 * band_noise(rng, len(t), 3, 17)
        + 0.45 * thump(t, 185.0, 0.016)
    ) * env(t, 0.0008, 0.018))
    place(mix, 0.002, 0.095, lambda t: 0.34 * mineral_clink(t, 1680.0, 0.022))
    place(mix, 0.032, 0.14, lambda t: crackle_burst(rng, len(t), 0.008) * 0.48 * env(t, 0.004, 0.042))
    return mix, 0.72


def mining_break():
    """Heavy rock fracture, tumbling pebbles, and subtle mineral glint."""
    mix = np.zeros(round(0.36 * RATE))
    rng = np.random.default_rng(1202)
    place(mix, 0.0, 0.12, lambda t: (
        0.78 * band_noise(rng, len(t), 5, 31)
        + 0.65 * thump(t, 118.0, 0.034)
    ) * env(t, 0.001, 0.036))
    place(mix, 0.015, 0.18, lambda t: 0.24 * mineral_clink(t, 1420.0, 0.042))
    place(mix, 0.045, 0.26, lambda t: crackle_burst(rng, len(t), 0.011) * 0.62 * env(t, 0.008, 0.072))
    place(mix, 0.12, 0.20, lambda t: band_noise(rng, len(t), 7, 39) * 0.26 * env(t, 0.010, 0.055))
    return mix, 0.76


def harvesting_hit():
    """Soft leaf/stem brush with a crisp light pluck."""
    mix = np.zeros(round(0.18 * RATE))
    rng = np.random.default_rng(1211)
    place(mix, 0.0, 0.13, lambda t: band_noise(rng, len(t), 7, 37) * 0.72 * env(t, 0.006, 0.034))
    place(mix, 0.018, 0.055, lambda t: (
        0.52 * band_noise(rng, len(t), 3, 13)
        + 0.30 * thump(t, 260.0, 0.010)
    ) * env(t, 0.001, 0.012))
    return mix, 0.66


def harvesting_break():
    """Clean botanical snip followed by airy foliage rustle."""
    mix = np.zeros(round(0.28 * RATE))
    rng = np.random.default_rng(1212)
    place(mix, 0.0, 0.06, lambda t: (
        0.60 * band_noise(rng, len(t), 3, 15)
        + 0.36 * thump(t, 310.0, 0.011)
    ) * env(t, 0.0008, 0.014))
    place(mix, 0.02, 0.22, lambda t: band_noise(rng, len(t), 6, 41) * 0.76 * env(t, 0.010, 0.062))
    place(mix, 0.035, 0.18, lambda t: 0.14 * mineral_clink(t, 1180.0, 0.048))
    return mix, 0.70


def spawn():
    """Subtle organic settle/rustle when a gathering node appears."""
    mix = np.zeros(round(0.24 * RATE))
    rng = np.random.default_rng(1221)
    place(mix, 0.0, 0.19, lambda t: band_noise(rng, len(t), 9, 49) * 0.62 * env(t, 0.022, 0.058))
    place(mix, 0.03, 0.12, lambda t: crackle_burst(rng, len(t), 0.004) * 0.30 * env(t, 0.010, 0.035))
    return mix, 0.42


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
    ("mining_hit", mining_hit, 0x41534901),
    ("mining_break", mining_break, 0x41534902),
    ("harvesting_hit", harvesting_hit, 0x41534911),
    ("harvesting_break", harvesting_break, 0x41534912),
    ("spawn", spawn, 0x41534921),
)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()

    for name, synth, serial in CUES:
        path = OUTPUT / f"{name}.ogg"
        encoded = encode(*synth(), serial)
        if args.check:
            if not path.is_file() or path.read_bytes() != encoded:
                raise SystemExit(f"mismatch: {path}")
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(encoded)
    print("OK" if args.check else f"generated {len(CUES)} gathering cues")


if __name__ == "__main__":
    main()
