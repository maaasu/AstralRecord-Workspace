"""Generate the three original level-up cues as mono Ogg Vorbis."""

import argparse
from io import BytesIO
from pathlib import Path

import numpy as np
import soundfile


RATE = 44100
OUTPUT = Path(__file__).resolve().parents[2] / "assets/astralrecord/sounds/level_up"


def place(mix, offset, duration, voice):
    start = round(offset * RATE)
    count = round(duration * RATE)
    t = np.arange(count) / RATE
    end_fade = np.clip((duration - t) / 0.045, 0, 1)
    mix[start:start + count] += voice(t) * end_fade


def envelope(t, attack, decay):
    return (1 - np.exp(-t / attack)) * np.exp(-t / decay)


def sweep(t, start, end, duration):
    phase = start * t + (end - start) * t ** 2 / (2 * duration)
    return np.sin(2 * np.pi * phase)


def bell(t, pitch, decay, partials):
    return sum(
        gain * np.sin(2 * np.pi * pitch * ratio * t)
        * envelope(t, 0.003, decay / np.sqrt(ratio))
        for ratio, gain in partials
    )


METAL = ((1, 1), (1.49, 0.3), (2.11, 0.25), (2.77, 0.17), (4.08, 0.09))
CRYSTAL = ((1, 1), (2.01, 0.26), (3.98, 0.10), (5.43, 0.04))


def player():
    mix = np.zeros(round(2.15 * RATE))
    rng = np.random.default_rng(217)

    def impact(t):
        noise = rng.uniform(-1, 1, len(t))
        rumble = np.convolve(noise, np.hanning(45) / 22, mode="same")
        phase = 47 * t + 53 * (1 - np.exp(-15 * t)) / 15
        return envelope(t, 0.004, 0.18) * (
            0.81 * np.sin(2 * np.pi * phase) + 0.28 * rumble
        ) + 0.20 * noise * envelope(t, 0.001, 0.021)

    place(mix, 0, 0.63, impact)
    place(mix, 0.10, 0.59, lambda t: np.sin(np.pi * t / 0.59) ** 2 * (
        0.26 * sweep(t, 83, 290, 0.59) + 0.08 * sweep(t, 166, 580, 0.59)
        + 0.035 * sweep(t, 330, 873, 0.59)
    ))

    # D major: the rising bell call lands over an open fifth and a major third.
    for offset, pitch, gain in ((0.02, 293.66, .27), (.20, 369.99, .31),
                                (.40, 440, .33), (.70, 587.33, .44)):
        place(mix, offset, 2.15 - offset, lambda t: gain * bell(t, pitch, .38, METAL))
    for pitch, gain in ((146.83, .32), (220, .24), (369.99, .20)):
        place(mix, .70, 1.45, lambda t: gain * bell(t, pitch, .48, CRYSTAL))
    return mix, .80


def reincarnation():
    mix = np.zeros(round(1.94 * RATE))
    place(mix, 0, .71, lambda t: .11 * np.sin(np.pi * t / .71) ** 2 * sweep(t, 480, 1280, .71))
    # The wide E–B leap and light delayed double give this cue a floating attack.
    for offset, pitch, gain in ((0, 329.63, .27), (.15, 493.88, .29), (.30, 622.25, .30),
                                (.50, 739.99, .32), (.75, 987.77, .31)):
        place(mix, offset, 1.94 - offset, lambda t: gain * bell(t, pitch, .31, CRYSTAL))
        echo = offset + .071
        place(mix, echo, 1.94 - echo, lambda t: .22 * gain * bell(t, pitch * 1.002, .32, CRYSTAL))
    for pitch in (329.63, 493.88):
        place(mix, .75, 1.19, lambda t: .18 * bell(t, pitch, .47, CRYSTAL))
    return mix, .68


def class_level():
    mix = np.zeros(round(1.43 * RATE))
    brass = ((1, 1), (2, .38), (3, .20), (4, .06))
    # A clipped double strike, a rising third, then a full G-major cadence.
    for offset, pitch, duration in ((0, 392, .12), (.10, 392, .14), (.30, 493.88, .23),
                                    (.45, 587.33, .27), (.65, 783.99, .78)):
        place(mix, offset, duration, lambda t: .34 * bell(t, pitch, .20, brass))
    for pitch, gain in ((196, .30), (392, .24), (493.88, .18)):
        place(mix, .65, .78, lambda t: gain * bell(t, pitch, .27, brass))
    return mix, .70


def encode(samples, peak, serial):
    buffer = BytesIO()
    soundfile.write(buffer, samples * (peak / np.max(np.abs(samples))), RATE,
                    format="OGG", subtype="VORBIS")
    data = bytearray(buffer.getvalue())

    # libvorbis selects a random stream serial. Set a stable serial and recompute each Ogg page CRC.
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if not args.check:
        OUTPUT.mkdir(parents=True, exist_ok=True)

    cues = {"player": player, "reincarnation": reincarnation, "class": class_level}
    for serial, (name, cue) in enumerate(cues.items(), start=0x4C564C01):
        path = OUTPUT / f"{name}.ogg"
        data = encode(*cue(), serial)
        if args.check:
            if not path.is_file() or path.read_bytes() != data:
                raise SystemExit(f"Generated audio differs: {path}")
        else:
            path.write_bytes(data)
        decoded, rate = soundfile.read(BytesIO(data))
        print(f"{name}: {len(decoded) / rate:.2f} s, {rate} Hz, peak {np.max(np.abs(decoded)):.3f}")


if __name__ == "__main__":
    main()
