#!/usr/bin/env python3
"""
Measure the shipped loops and suggest a defaultVolume for each Sound.

The recordings cannot all be normalised to the same perceived loudness: a
sound whose peaks already sit at the ceiling (thunder) cannot be raised to the
loudness of a steady one (rain) without a limiter that would squash it. See
the comment in process-sounds.sh.

So the residual difference is corrected in the app instead, at the slider's
starting position. This prints the values to paste into Sound.kt, derived from
EBU R128 integrated loudness of the actual assets.

Run after process-sounds.sh.
"""
import json
import math
import re
import subprocess
import sys
from pathlib import Path

ASSETS = Path(__file__).resolve().parent.parent / "app/src/main/assets/sounds"

# Where a typical slider should sit, and how far it may be pushed. The clamp
# stops a very quiet sound from defaulting to a position with no travel left.
NOMINAL = 0.60
LO, HI = 0.25, 1.00


def lufs(path):
    out = subprocess.run(
        ["ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-v", "info",
         "-i", str(path), "-af", "loudnorm=print_format=json", "-f", "null", "-"],
        capture_output=True, text=True).stderr
    m = re.search(r'"input_i"\s*:\s*"(-?[\d.]+)"', out)
    return float(m.group(1)) if m else None


def main():
    files = sorted(ASSETS.glob("*.ogg"))
    if not files:
        sys.exit(f"No assets in {ASSETS}; run process-sounds.sh first.")

    measured = {}
    for f in files:
        v = lufs(f)
        if v is None:
            print(f"  ! could not measure {f.name}", file=sys.stderr)
            continue
        measured[f.stem] = v

    # Reference = median, so the set as a whole keeps roughly the level the
    # nominal slider position implies, instead of being dragged by an outlier.
    ref = sorted(measured.values())[len(measured) // 2]

    print(f"reference (median) = {ref:.2f} LUFS\n")
    print(f"{'sound':14s} {'LUFS':>8s} {'vs ref':>8s}  defaultVolume")
    rows = []
    for name, v in sorted(measured.items(), key=lambda kv: kv[1]):
        # Quieter than reference -> start the slider higher.
        vol = NOMINAL * (10 ** ((ref - v) / 20))
        vol = max(LO, min(HI, vol))
        rows.append((name, vol))
        print(f"{name:14s} {v:8.2f} {ref - v:+8.2f}  {vol:.2f}")

    print("\nPaste into Sound.kt:\n")
    for name, vol in sorted(rows):
        print(f"    // {name}: defaultVolume = {vol:.2f}f")


if __name__ == "__main__":
    main()
