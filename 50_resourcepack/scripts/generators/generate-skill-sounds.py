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


# ============================================================================
# Tier 1 職業スキル効果音（Hunter / Mage / Swordsman）
# ============================================================================


def hunter_arrow_rain_shoot():
    """Taut longbow draw-release with upward wind rush."""
    mix = np.zeros(round(0.24 * RATE))
    rng = np.random.default_rng(901)
    place(mix, 0.0, 0.09, lambda t: (0.64 * thump(t, 235.0, 0.022) + 0.34 * thump(t, 365.0, 0.015)) * env(t, 0.001, 0.024))
    place(mix, 0.01, 0.21, lambda t: band_noise(rng, len(t), 7, 33) * 0.76 * env(t, 0.008, 0.055))
    return mix, 0.74


def hunter_arrow_rain_volley():
    """Crisp cascading feather-air rustle of falling arrows."""
    mix = np.zeros(round(0.32 * RATE))
    rng = np.random.default_rng(902)
    for i, off in enumerate((0.0, 0.045, 0.095, 0.14)):
        place(mix, off, 0.14, lambda t, k=i: (0.55 * band_noise(rng, len(t), 5 + k, 25 + k * 4) + 0.25 * thump(t, 210.0 - k * 14, 0.014)) * env(t, 0.004, 0.032))
    return mix, 0.70


def hunter_arrow_rain_impact():
    """Short dry wood-and-turf arrow thud."""
    mix = np.zeros(round(0.14 * RATE))
    rng = np.random.default_rng(903)
    place(mix, 0.0, 0.11, lambda t: (0.68 * thump(t, 168.0, 0.018) + 0.48 * band_noise(rng, len(t), 5, 21)) * env(t, 0.001, 0.022))
    return mix, 0.70


def hunter_build_up_activate():
    """Focused breath-like wind swell with a single taut bowstring resonance."""
    mix = np.zeros(round(0.32 * RATE))
    rng = np.random.default_rng(904)
    place(mix, 0.0, 0.24, lambda t: band_noise(rng, len(t), 15, 65) * 0.74 * env(t, 0.022, 0.068))
    place(mix, 0.04, 0.22, lambda t: (0.38 * thump(t, 280.0, 0.036) + 0.22 * glass_ping(t, 880.0, 0.075)) * env(t, 0.004, 0.065))
    return mix, 0.72


def hunter_crash_arrow_shoot():
    """Heavy iron-tipped crossbow release with tight metallic snap."""
    mix = np.zeros(round(0.24 * RATE))
    rng = np.random.default_rng(905)
    place(mix, 0.0, 0.10, lambda t: (0.72 * thump(t, 185.0, 0.024) + 0.45 * band_noise(rng, len(t), 4, 19)) * env(t, 0.001, 0.024))
    place(mix, 0.012, 0.18, lambda t: (0.65 * band_noise(rng, len(t), 7, 31) + 0.20 * glass_ping(t, 1396.91, 0.042)) * env(t, 0.003, 0.042))
    return mix, 0.76


def hunter_crash_arrow_shatter():
    """Heavy shield-plate crack + crystalline glass fracture."""
    mix = np.zeros(round(0.34 * RATE))
    rng = np.random.default_rng(906)
    place(mix, 0.0, 0.20, lambda t: (0.76 * thump(t, 92.0, 0.048) + 0.58 * crackle_burst(rng, len(t), 0.026)) * env(t, 0.001, 0.055))
    place(mix, 0.015, 0.26, lambda t: (0.50 * band_noise(rng, len(t), 3, 15) + 0.26 * glass_ping(t, 1479.98, 0.072)) * env(t, 0.002, 0.065))
    return mix, 0.78


def hunter_fade_shot_burst():
    """Rapid fanned bow volley followed by a crisp retreating air-whoosh."""
    mix = np.zeros(round(0.28 * RATE))
    rng = np.random.default_rng(907)
    for off in (0.0, 0.018, 0.036):
        place(mix, off, 0.09, lambda t: (0.56 * thump(t, 250.0, 0.015) + 0.42 * band_noise(rng, len(t), 4, 17)) * env(t, 0.001, 0.018))
    place(mix, 0.04, 0.22, lambda t: band_noise(rng, len(t), 11, 49) * 0.78 * env(t, 0.012, 0.058))
    return mix, 0.75


def hunter_heal_arrow_shoot():
    """Soft wooden bow twang with a gentle airy chime."""
    mix = np.zeros(round(0.22 * RATE))
    rng = np.random.default_rng(908)
    place(mix, 0.0, 0.08, lambda t: 0.55 * thump(t, 240.0, 0.018))
    place(mix, 0.008, 0.19, lambda t: (0.55 * band_noise(rng, len(t), 9, 41) + 0.22 * glass_ping(t, 1046.5, 0.065)) * env(t, 0.006, 0.055))
    return mix, 0.70


def hunter_heal_arrow_bloom():
    """Warm leafy breeze and single crystalline droplet resonance."""
    mix = np.zeros(round(0.32 * RATE))
    rng = np.random.default_rng(909)
    place(mix, 0.0, 0.24, lambda t: band_noise(rng, len(t), 17, 73) * 0.65 * env(t, 0.018, 0.072))
    place(mix, 0.02, 0.26, lambda t: 0.28 * glass_ping(t, 987.77, 0.092))
    return mix, 0.70


def mage_blink_warp():
    """Crisp spatial air-snap and brief hollow wind fold."""
    mix = np.zeros(round(0.22 * RATE))
    rng = np.random.default_rng(911)
    place(mix, 0.0, 0.14, lambda t: (0.68 * band_noise(rng, len(t), 5, 25) + 0.36 * thump(t, 155.0, 0.022)) * env(t, 0.002, 0.032))
    place(mix, 0.02, 0.18, lambda t: (0.45 * band_noise(rng, len(t), 13, 57) + 0.22 * glass_ping(t, 1108.73, 0.052)) * env(t, 0.005, 0.048))
    return mix, 0.74


def mage_fireball_cast():
    """Ignition flame whoosh with dry ember crackle."""
    mix = np.zeros(round(0.26 * RATE))
    rng = np.random.default_rng(912)
    place(mix, 0.0, 0.22, lambda t: (0.78 * band_noise(rng, len(t), 13, 61) + 0.38 * crackle_burst(rng, len(t), 0.016)) * env(t, 0.010, 0.062))
    place(mix, 0.0, 0.12, lambda t: 0.42 * thump(t, 118.0, 0.032))
    return mix, 0.75


def mage_fireball_explode():
    """Deep fireball blast thump with crackling flame roar."""
    mix = np.zeros(round(0.38 * RATE))
    rng = np.random.default_rng(913)
    place(mix, 0.0, 0.32, lambda t: (0.78 * smooth_noise(rng, len(t), 33) + 0.64 * thump(t, 64.0, 0.082)) * env(t, 0.002, 0.105))
    place(mix, 0.01, 0.28, lambda t: (0.52 * band_noise(rng, len(t), 5, 25) + 0.54 * crackle_burst(rng, len(t), 0.022)) * env(t, 0.003, 0.078))
    return mix, 0.80


def mage_frost_ball_cast():
    """Chilled air gust with crisp ice-crystal clink."""
    mix = np.zeros(round(0.24 * RATE))
    rng = np.random.default_rng(914)
    place(mix, 0.0, 0.20, lambda t: band_noise(rng, len(t), 7, 35) * 0.70 * env(t, 0.008, 0.052))
    place(mix, 0.015, 0.19, lambda t: 0.26 * glass_ping(t, 1567.98, 0.058))
    return mix, 0.72


def mage_frost_ball_shatter():
    """Brittle ice-block shatter and cold vapor hiss."""
    mix = np.zeros(round(0.30 * RATE))
    rng = np.random.default_rng(915)
    place(mix, 0.0, 0.16, lambda t: (0.68 * crackle_burst(rng, len(t), 0.030) + 0.56 * band_noise(rng, len(t), 3, 15)) * env(t, 0.001, 0.038))
    place(mix, 0.012, 0.24, lambda t: (0.34 * glass_ping(t, 1760.0, 0.068) + 0.42 * band_noise(rng, len(t), 9, 41)) * env(t, 0.004, 0.062))
    return mix, 0.76


def mage_frost_blizzard_cast():
    """Gathering winter gale and crystalline ice chime."""
    mix = np.zeros(round(0.38 * RATE))
    rng = np.random.default_rng(916)
    place(mix, 0.0, 0.34, lambda t: (0.76 * band_noise(rng, len(t), 13, 63) + 0.32 * smooth_noise(rng, len(t), 39)) * env(t, 0.025, 0.11))
    place(mix, 0.03, 0.28, lambda t: 0.22 * glass_ping(t, 1318.51, 0.095))
    return mix, 0.74


def mage_frost_blizzard_swirl():
    """Subtle howling snow-wind pulse for tornado ticks."""
    mix = np.zeros(round(0.26 * RATE))
    rng = np.random.default_rng(917)
    place(mix, 0.0, 0.24, lambda t: (0.68 * band_noise(rng, len(t), 9, 45) + 0.22 * crackle_burst(rng, len(t), 0.010)) * env(t, 0.020, 0.075))
    return mix, 0.64


def mage_heal_aura_cast():
    """Soft expanding warm breeze with gentle amethyst chordal resonance."""
    mix = np.zeros(round(0.32 * RATE))
    rng = np.random.default_rng(918)
    place(mix, 0.0, 0.24, lambda t: band_noise(rng, len(t), 17, 75) * 0.62 * env(t, 0.018, 0.070))
    place(mix, 0.01, 0.28, lambda t: 0.26 * glass_ping(t, 880.0, 0.095))
    return mix, 0.70


def mage_sparking_cast():
    """Crisp static discharge snap on orb release."""
    mix = np.zeros(round(0.20 * RATE))
    rng = np.random.default_rng(919)
    place(mix, 0.0, 0.16, lambda t: (0.68 * crackle_burst(rng, len(t), 0.030) + 0.58 * band_noise(rng, len(t), 4, 17)) * env(t, 0.001, 0.036))
    return mix, 0.73


def mage_sparking_burst():
    """Thunder-crack split into swirling static sparks."""
    mix = np.zeros(round(0.32 * RATE))
    rng = np.random.default_rng(920)
    place(mix, 0.0, 0.14, lambda t: (0.74 * band_noise(rng, len(t), 3, 15) + 0.56 * crackle_burst(rng, len(t), 0.034)) * env(t, 0.001, 0.032))
    place(mix, 0.015, 0.28, lambda t: (0.62 * smooth_noise(rng, len(t), 35) + 0.36 * thump(t, 84.0, 0.068)) * env(t, 0.004, 0.082))
    return mix, 0.78


def mage_sparking_zap():
    """Short electric crackle hit."""
    mix = np.zeros(round(0.15 * RATE))
    rng = np.random.default_rng(921)
    place(mix, 0.0, 0.12, lambda t: (0.72 * crackle_burst(rng, len(t), 0.036) + 0.48 * band_noise(rng, len(t), 3, 13)) * env(t, 0.001, 0.025))
    return mix, 0.72


def swordsman_bastion_strike_parry():
    """Heavy iron-shield deflection clang."""
    mix = np.zeros(round(0.28 * RATE))
    rng = np.random.default_rng(931)
    place(mix, 0.0, 0.16, lambda t: (0.76 * thump(t, 132.0, 0.035) + 0.52 * band_noise(rng, len(t), 4, 19)) * env(t, 0.001, 0.038))
    place(mix, 0.006, 0.24, lambda t: 0.28 * glass_ping(t, 1244.51, 0.075))
    return mix, 0.78


def swordsman_bastion_strike_counter():
    """Fierce armored counter-slash air cut and steel impact."""
    mix = np.zeros(round(0.26 * RATE))
    rng = np.random.default_rng(932)
    place(mix, 0.0, 0.20, lambda t: band_noise(rng, len(t), 9, 43) * 0.82 * env(t, 0.008, 0.048))
    place(mix, 0.025, 0.16, lambda t: (0.72 * thump(t, 110.0, 0.034) + 0.42 * band_noise(rng, len(t), 4, 19)) * env(t, 0.001, 0.034))
    return mix, 0.78


def swordsman_challenging_roar_roar():
    """Deep grounded battle-horn / war-shout pressure wave."""
    mix = np.zeros(round(0.38 * RATE))
    rng = np.random.default_rng(933)
    place(mix, 0.0, 0.34, lambda t: (0.72 * thump(t, 76.0, 0.115) + 0.48 * thump(t, 114.0, 0.095) + 0.55 * smooth_noise(rng, len(t), 41)) * env(t, 0.018, 0.115))
    place(mix, 0.015, 0.26, lambda t: band_noise(rng, len(t), 13, 55) * 0.55 * env(t, 0.015, 0.080))
    return mix, 0.78


def swordsman_exept_stamp_leap():
    """Heavy armored takeoff gust."""
    mix = np.zeros(round(0.22 * RATE))
    rng = np.random.default_rng(934)
    place(mix, 0.0, 0.19, lambda t: (0.76 * band_noise(rng, len(t), 15, 67) + 0.36 * thump(t, 108.0, 0.036)) * env(t, 0.010, 0.052))
    return mix, 0.74


def swordsman_exept_stamp_dive():
    """Sharp downward air-slice during slam descent."""
    mix = np.zeros(round(0.22 * RATE))
    rng = np.random.default_rng(935)
    place(mix, 0.0, 0.20, lambda t: band_noise(rng, len(t), 7, 33) * 0.84 * env(t, 0.006, 0.055))
    return mix, 0.76


def swordsman_exept_stamp_impact():
    """Seismic stone-crushing slam thud and gravel scatter."""
    mix = np.zeros(round(0.40 * RATE))
    rng = np.random.default_rng(936)
    place(mix, 0.0, 0.34, lambda t: (0.84 * thump(t, 58.0, 0.095) + 0.62 * smooth_noise(rng, len(t), 37)) * env(t, 0.002, 0.11))
    place(mix, 0.0, 0.22, lambda t: (0.58 * band_noise(rng, len(t), 5, 25) + 0.54 * crackle_burst(rng, len(t), 0.024)) * env(t, 0.001, 0.058))
    return mix, 0.82


def swordsman_flame_rush_sweep():
    """Blazing horizontal sword cut with fire whoosh."""
    mix = np.zeros(round(0.26 * RATE))
    rng = np.random.default_rng(937)
    place(mix, 0.0, 0.22, lambda t: (0.82 * band_noise(rng, len(t), 11, 51) + 0.36 * crackle_burst(rng, len(t), 0.016)) * env(t, 0.010, 0.055))
    place(mix, 0.01, 0.12, lambda t: 0.42 * thump(t, 140.0, 0.025))
    return mix, 0.76


def swordsman_flame_rush_cleave():
    """Heavy overhead flame cleave with ember burst."""
    mix = np.zeros(round(0.30 * RATE))
    rng = np.random.default_rng(938)
    place(mix, 0.0, 0.25, lambda t: (0.78 * band_noise(rng, len(t), 13, 59) + 0.52 * thump(t, 86.0, 0.055)) * env(t, 0.008, 0.068))
    place(mix, 0.02, 0.22, lambda t: (0.48 * crackle_burst(rng, len(t), 0.022) + 0.35 * band_noise(rng, len(t), 5, 23)) * env(t, 0.002, 0.055))
    return mix, 0.80


def swordsman_shield_drain_slash():
    """Wide metallic sweep with hollow resonant draw."""
    mix = np.zeros(round(0.28 * RATE))
    rng = np.random.default_rng(939)
    place(mix, 0.0, 0.22, lambda t: (0.78 * band_noise(rng, len(t), 11, 53) + 0.38 * thump(t, 125.0, 0.032)) * env(t, 0.012, 0.058))
    place(mix, 0.03, 0.22, lambda t: 0.22 * glass_ping(t, 1046.5, 0.072))
    return mix, 0.76


def swordsman_shield_drain_absorb():
    """Tight crystalline shield-reinforce chime."""
    mix = np.zeros(round(0.22 * RATE))
    rng = np.random.default_rng(940)
    place(mix, 0.0, 0.14, lambda t: band_noise(rng, len(t), 13, 55) * 0.52 * env(t, 0.008, 0.038))
    place(mix, 0.01, 0.19, lambda t: 0.28 * glass_ping(t, 1318.51, 0.068))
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
    # --- Tier 1 Hunter ---
    ("hunter_arrow_rain/shoot", hunter_arrow_rain_shoot, 0x41534601),
    ("hunter_arrow_rain/volley", hunter_arrow_rain_volley, 0x41534602),
    ("hunter_arrow_rain/impact", hunter_arrow_rain_impact, 0x41534603),
    ("hunter_build_up/activate", hunter_build_up_activate, 0x41534611),
    ("hunter_crash_arrow/shoot", hunter_crash_arrow_shoot, 0x41534621),
    ("hunter_crash_arrow/shatter", hunter_crash_arrow_shatter, 0x41534622),
    ("hunter_fade_shot/burst", hunter_fade_shot_burst, 0x41534631),
    ("hunter_heal_arrow/shoot", hunter_heal_arrow_shoot, 0x41534641),
    ("hunter_heal_arrow/bloom", hunter_heal_arrow_bloom, 0x41534642),
    # --- Tier 1 Mage ---
    ("mage_blink/warp", mage_blink_warp, 0x41534701),
    ("mage_fireball/cast", mage_fireball_cast, 0x41534711),
    ("mage_fireball/explode", mage_fireball_explode, 0x41534712),
    ("mage_frost_ball/cast", mage_frost_ball_cast, 0x41534721),
    ("mage_frost_ball/shatter", mage_frost_ball_shatter, 0x41534722),
    ("mage_frost_blizzard/cast", mage_frost_blizzard_cast, 0x41534731),
    ("mage_frost_blizzard/swirl", mage_frost_blizzard_swirl, 0x41534732),
    ("mage_heal_aura/cast", mage_heal_aura_cast, 0x41534741),
    ("mage_sparking/cast", mage_sparking_cast, 0x41534751),
    ("mage_sparking/burst", mage_sparking_burst, 0x41534752),
    ("mage_sparking/zap", mage_sparking_zap, 0x41534753),
    # --- Tier 1 Swordsman ---
    ("swordsman_bastion_strike/parry", swordsman_bastion_strike_parry, 0x41534801),
    ("swordsman_bastion_strike/counter", swordsman_bastion_strike_counter, 0x41534802),
    ("swordsman_challenging_roar/roar", swordsman_challenging_roar_roar, 0x41534811),
    ("swordsman_exept_stamp/leap", swordsman_exept_stamp_leap, 0x41534821),
    ("swordsman_exept_stamp/dive", swordsman_exept_stamp_dive, 0x41534822),
    ("swordsman_exept_stamp/impact", swordsman_exept_stamp_impact, 0x41534823),
    ("swordsman_flame_rush/sweep", swordsman_flame_rush_sweep, 0x41534831),
    ("swordsman_flame_rush/cleave", swordsman_flame_rush_cleave, 0x41534832),
    ("swordsman_shield_drain/slash", swordsman_shield_drain_slash, 0x41534841),
    ("swordsman_shield_drain/absorb", swordsman_shield_drain_absorb, 0x41534842),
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
