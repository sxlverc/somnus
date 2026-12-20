#!/usr/bin/env python3
"""
Measure the loudness of Somnus's synthesised noise.

Generated noise has no natural level, so it must be matched by hand to the
recordings or it will not sit in a mix. This renders the generators exactly as
NoiseGenerator.kt implements them and reports integrated loudness, so the
*_LEVEL constants can be checked against the -25 LUFS reference the recorded
assets are mastered to (scripts/measure-levels.py prints it).

    python3 scripts/measure-noise.py          # as the app plays them
    python3 scripts/measure-noise.py --raw    # level factors at 1, and the
                                              # factor that would hit -25 LUFS

This is a transcription, not the real code: if you change the algorithm in
NoiseGenerator.kt, change it here too, then re-derive the constants.
"""
import math
import random
import re
import struct
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

SR, SECS = 48_000, 60
KT = Path(__file__).resolve().parent.parent / \
    "app/src/main/java/dev/somnus/app/audio/NoiseGenerator.kt"


def level(name, default):
    """Read the constant out of the Kotlin so the two cannot drift silently."""
    m = re.search(rf"{name}\s*=\s*([\d.]+)f", KT.read_text())
    return float(m.group(1)) if m else default


RAW = "--raw" in sys.argv
REFERENCE = -25.0
LEVELS = {k: 1.0 if RAW else level(f"{k.upper()}_LEVEL", 1.0)
          for k in ("brown", "pink", "deep_brown", "green", "grey", "white")}


class OnePole:
    """NoiseGenerator.kt's OnePole: y += a * (x - y)."""
    def __init__(self, fc):
        self.a, self.y = 1.0 - math.exp(-2.0 * math.pi * fc / SR), 0.0

    def lp(self, x):
        self.y += self.a * (x - self.y)
        return self.y

    def hp(self, x):
        return x - self.lp(x)


def brown_core(rng):
    last = 0.0
    while True:
        last = (last + 0.02 * (rng.random() * 2 - 1)) / 1.02
        yield last * 3.5


def pink_core(rng):
    b0 = b1 = b2 = b3 = b4 = b5 = b6 = 0.0
    while True:
        w = rng.random() * 2 - 1
        b0 = 0.99886 * b0 + w * 0.0555179
        b1 = 0.99332 * b1 + w * 0.0750759
        b2 = 0.96900 * b2 + w * 0.1538520
        b3 = 0.86650 * b3 + w * 0.3104856
        b4 = 0.55000 * b4 + w * 0.5329522
        b5 = -0.7616 * b5 - w * 0.0168980
        p = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362) * 0.11
        b6 = w * 0.115926
        yield p


def clamp(v):
    return max(-1.0, min(1.0, v))


def brown(seed):
    for v in brown_core(random.Random(seed)):
        yield clamp(v * LEVELS["brown"])


def pink(seed):
    for v in pink_core(random.Random(seed)):
        yield clamp(v * LEVELS["pink"])


def deep_brown(seed):
    lp = OnePole(90)
    for v in brown_core(random.Random(seed)):
        yield clamp(lp.lp(v) * LEVELS["deep_brown"])


def green(seed):
    hp1, hp2, lp1, lp2 = OnePole(330), OnePole(330), OnePole(900), OnePole(900)
    for v in pink_core(random.Random(seed)):
        yield clamp(lp2.lp(lp1.lp(hp2.hp(hp1.hp(v)))) * LEVELS["green"])


def grey(seed):
    rng = random.Random(seed)
    shelf, lp1, lp2, hp1, hp2 = OnePole(200), OnePole(4200), OnePole(4200), OnePole(2600), OnePole(2600)
    while True:
        w = rng.random() * 2 - 1
        lifted = w + 2.6 * shelf.lp(w)
        presence = hp2.hp(hp1.hp(lp2.lp(lp1.lp(lifted))))
        yield clamp((lifted - 0.62 * presence) * LEVELS["grey"])


def white(seed):
    rng = random.Random(seed)
    while True:
        yield clamp((rng.random() * 2 - 1) * LEVELS["white"])


def main():
    print("level factors:", ", ".join(f"{k}={v}" for k, v in LEVELS.items()),
          "(all 1: --raw)" if RAW else "(read from Kotlin)", "\n")
    with tempfile.TemporaryDirectory() as tmp:
        for name, gen in (("brown", brown), ("pink", pink), ("deep_brown", deep_brown),
                          ("green", green), ("grey", grey), ("white", white)):
            # Independent L/R generators, as NoiseDataSource does.
            left, right = gen(1), gen((~1) * 31)
            path = Path(tmp) / f"{name}.wav"
            with wave.open(str(path), "w") as f:
                f.setnchannels(2); f.setsampwidth(2); f.setframerate(SR)
                buf = bytearray()
                for _ in range(SR * SECS):
                    buf += struct.pack("<hh",
                                       int(next(left) * 32767),
                                       int(next(right) * 32767))
                f.writeframes(bytes(buf))
            out = subprocess.run(
                ["ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-v", "info",
                 "-i", str(path), "-af", "loudnorm=print_format=json",
                 "-f", "null", "-"],
                capture_output=True, text=True).stderr
            i = re.search(r'"input_i"\s*:\s*"(-?[\d.]+)"', out).group(1)
            tp = re.search(r'"input_tp"\s*:\s*"(-?[\d.]+)"', out).group(1)
            line = f"  {name:10s} {float(i):7.2f} LUFS   peak {float(tp):6.2f} dBTP"
            if RAW:
                line += f"   factor for {REFERENCE:.0f} LUFS: {10 ** ((REFERENCE - float(i)) / 20):.3f}"
            print(line)
    print(f"\nThe recorded assets are mastered to {REFERENCE:.0f} LUFS.")


if __name__ == "__main__":
    main()
