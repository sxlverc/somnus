#!/usr/bin/env python3
"""
Measure the shipped loops and suggest a defaultVolume for each Sound.

The loops are now levelled to a common reference by remaster-assets.py, so
this should print the nominal position for every sound. It is kept because it
is the check that the app and the files agree: if a sound is ever re-processed
and lands somewhere else, the residual is corrected here, at the slider's
starting position, rather than by hand.

Measured the way the mastering measures - the median of the EBU R128
short-term (3 s) loudness - not integrated loudness. Integrated loudness of a
fire or a storm is dragged around by its loudest moments and its silences,
and that is how the defaults came to range from 0.39 to 1.00 for files whose
beds were only a few dB apart.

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

# Must match TARGET_S in remaster-assets.py.
REFERENCE = -25.0


def lufs(path):
    """Median short-term loudness, LUFS-S, as remaster-assets.py measures it."""
    out = subprocess.run(
        ["ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-v", "info",
         "-i", str(path), "-af",
         "ebur128=metadata=1,ametadata=mode=print:key=lavfi.r128.S",
         "-f", "null", "-"],
        capture_output=True, text=True).stderr
    vals = sorted(float(v) for v in re.findall(r"lavfi\.r128\.S=(-?[\d.]+)", out)
                  if float(v) > -70)
    return vals[len(vals) // 2] if vals else None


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

    # The fixed reference the assets are mastered to and the generated noise
    # is calibrated to - not the median of whatever is in the folder, which
    # would quietly move every default whenever one sound was re-processed.
    ref = REFERENCE

    print(f"reference = {ref:.2f} LUFS-S\n")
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
