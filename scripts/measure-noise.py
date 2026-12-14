#!/usr/bin/env python3
"""
Measure the loudness of Somnus's synthesised noise.

Generated noise has no natural level, so it must be matched by hand to the
recordings or it will not sit in a mix. This renders the generators exactly as
NoiseGenerator.kt implements them and reports integrated loudness, so the
BROWN_LEVEL / PINK_LEVEL constants can be checked against the reference that
scripts/measure-levels.py prints for the recorded assets.

This is a transcription, not the real code: if you change the algorithm in
NoiseGenerator.kt, change it here too, then re-derive the constants.
"""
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


BROWN_LEVEL = level("BROWN_LEVEL", 1.0)
PINK_LEVEL = level("PINK_LEVEL", 1.0)


def brown(seed):
    rng, last = random.Random(seed), 0.0
    while True:
        w = rng.random() * 2 - 1
        last = (last + 0.02 * w) / 1.02
        yield max(-1.0, min(1.0, last * 3.5 * BROWN_LEVEL))


def pink(seed):
    rng = random.Random(seed)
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
        yield max(-1.0, min(1.0, p * PINK_LEVEL))


def main():
    print(f"BROWN_LEVEL={BROWN_LEVEL}  PINK_LEVEL={PINK_LEVEL}  (read from Kotlin)\n")
    with tempfile.TemporaryDirectory() as tmp:
        for name, gen in (("brown", brown), ("pink", pink)):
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
            print(f"  {name:6s} {float(i):7.2f} LUFS   peak {float(tp):6.2f} dBTP")
    print("\nCompare against the reference printed by scripts/measure-levels.py.")


if __name__ == "__main__":
    main()
