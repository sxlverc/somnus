#!/usr/bin/env python3
"""
Check every shipped loop for the defects that have actually shipped before.

    python3 scripts/verify-sounds.py           # all; exits 1 on any failure
    python3 scripts/verify-sounds.py rain car  # only those

Each check is a real defect someone heard, not a style preference:

  clip      Samples at full scale. Heard as a pop or crackle. (rain, 35 samples)
  peak      True peak over the ceiling. Several layers are summed on the device,
            so a hot layer clips the MIX even when it does not clip itself.
  level     Median short-term loudness off target. Two sounds at their default
            slider positions should be about equally loud. (the set spanned
            20 dB.) Targets come from remaster-assets.py.
  hole      The top of the spectrum collapsing while the bottom carries on -
            heard as the sound dropping out and coming back. (car, -27 dB for
            2.25 s, every 48 s)
  pop       Loud transients recurring at a steady interval: one event the ear
            learns to wait for. (rain, a drip 22 dB over the rain every 9.6 s)
  click     In a sound meant to be featureless, any isolated pop or sharp
            click at all, regular or not. (rain: a repair took its drip down
            and left ~150 sharp clicks, which were still heard as popping; the
            pop check above no longer saw them, because they were not regular.)
            Every sound is held to no sharp clicks. Pops count only for STEADY
            sounds: a thunder crack is the storm.
  tick      A burst of treble at the loop point, from the encoder coding the
            loop's first sample as a jump out of silence. (thunderstorm, 17.9 dB
            over its surroundings, once every 200 s.) remaster-assets.py starts
            each loop where a trial encode shows it ticks least.
  seam      The loop wrap sounding different from every other moment in the
            file. Judged against the file's own moment-to-moment variation, so
            a gusty wind is not held to the standard of steady rain.
  length    Not a whole number of seconds: something trimmed or padded the loop.

Needs ffmpeg and numpy.
"""
import subprocess
import sys
from pathlib import Path

import importlib.util

import numpy as np

SR = 48_000
ASSETS = Path(__file__).resolve().parent.parent / "app/src/main/assets/sounds"

# The level targets live in one place, the script that masters to them.
_spec = importlib.util.spec_from_file_location(
    "remaster", Path(__file__).resolve().parent / "remaster-assets.py")
_remaster = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(_remaster)
target_for = _remaster.target_for
edge_tick_db = _remaster.edge_tick_db
LEVEL_TOL = 1.5
CEILING_DBTP = -6.0
PEAK_TOL = 0.5          # what Opus may put back over the limiter, measured
HOLE_DB = 12.0          # spectral tilt drop that counts as a hole
HOLE_MIN_S = 0.3
POP_OVER_DB = 15.0
POP_CV = 0.25           # coefficient of variation below which spacing is "steady"
POP_MIN = 5
# Sounds whose job is to be featureless, held to no pops and no clicks at all.
STEADY = {"rain", "car", "ocean", "crickets", "rainforest", "train", "airplane", "fan", "waterfall"}
CLICK_OVER_DB = 16.0    # treble peak over its own surrounding 200 ms
CLICK_GONE_DB = 6.0     # ...and back within this of it 5 ms later: a click, not an onset
TICK_DB = 6.0           # treble at the wrap over the 200 ms around it


def decode(path):
    out = subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-i", str(path),
                          "-f", "f32le", "-ac", "2", "-ar", str(SR), "-"],
                         check=True, capture_output=True).stdout
    return np.frombuffer(out, dtype="<f4").reshape(-1, 2).astype(np.float64)


def ebur128(path):
    p = subprocess.run(["ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-v", "info",
                        "-i", str(path), "-af",
                        "ebur128=peak=true:metadata=1,ametadata=mode=print:key=lavfi.r128.S",
                        "-f", "null", "-"], capture_output=True)
    s, tp = [], None
    lines = p.stderr.decode("utf8", "replace").splitlines()
    for i, line in enumerate(lines):
        if "lavfi.r128.S=" in line:
            try:
                v = float(line.split("=")[-1])
                if v > -70:
                    s.append(v)
            except ValueError:
                pass
        if line.strip().startswith("True peak:"):
            for nxt in lines[i + 1:i + 3]:
                if "Peak:" in nxt:
                    tp = float(nxt.split()[1])
    return float(np.median(s)), tp


def band_db(mono, block, lo, hi):
    m = (len(mono) // block) * block
    fr = mono[:m].reshape(-1, block) * np.hanning(block)
    p = np.abs(np.fft.rfft(fr, axis=1)) ** 2
    f = np.fft.rfftfreq(block, 1 / SR)
    return 10 * np.log10(p[:, (f >= lo) & (f < hi)].sum(axis=1) + 1e-20)


def transients(mono):
    """
    Pops: 10 ms blocks 15 dB over the median. Sharp clicks: 1 ms treble peaks
    CLICK_OVER_DB over their own surrounding 200 ms that are gone 5 ms later.
    Both circular, since a click across the wrap is heard all the same.
    """
    b10 = SR // 100
    m = (len(mono) // b10) * b10
    lv = 10 * np.log10((mono[:m].reshape(-1, b10) ** 2).mean(axis=1) + 1e-20)
    loud = np.where(lv - np.median(lv) > POP_OVER_DB)[0]
    pops = 0 if len(loud) == 0 else 1 + int((np.diff(loud) > 30).sum())

    spec = np.fft.rfft(mono)
    spec[np.fft.rfftfreq(len(mono), 1 / SR) < 2000] = 0
    treble = np.fft.irfft(spec, len(mono))
    b1 = SR // 1000
    m = (len(treble) // b1) * b1
    pk = 20 * np.log10(np.abs(treble[:m]).reshape(-1, b1).max(axis=1) + 1e-12)
    windows = np.lib.stride_tricks.sliding_window_view(np.pad(pk, 100, mode="wrap"), 201)
    local = np.median(windows, axis=1)
    clicks, last = 0, -20
    for i in np.where(pk - local >= CLICK_OVER_DB)[0]:
        if i - last < 20:
            continue
        if pk[(i + 5) % len(pk)] - local[i] < CLICK_GONE_DB:
            clicks += 1
            last = i
    return pops, clicks


def check(path):
    fails = []
    x = decode(path)
    n = len(x)
    mono = x.mean(axis=1)

    if n % SR:
        fails.append(f"length {n / SR:.4f}s is not whole seconds")

    clipped = int((np.abs(x) >= 0.999).any(axis=1).sum())
    if clipped:
        fails.append(f"clip: {clipped} samples at full scale")

    s50, tp = ebur128(path)
    if tp is not None and tp > CEILING_DBTP + PEAK_TOL:
        fails.append(f"peak: {tp:+.1f} dBTP over {CEILING_DBTP:.0f}")
    target = target_for(path.stem)
    if abs(s50 - target) > LEVEL_TOL:
        fails.append(f"level: {s50:.1f} LUFS-S, target {target:.1f}±{LEVEL_TOL}")

    # Hole: the treble falling away on its own. Both conditions, so neither a
    # sound getting quieter as a whole (a wave receding: the treble drops but
    # so does everything) nor a thunder roll (the bass rises, the treble does
    # not move) counts - only the top vanishing while the bottom carries on.
    block = 1200
    high = band_db(mono, block, 3000, 16000)
    tilt = high - band_db(mono, block, 30, 250)
    bad = (tilt < np.median(tilt) - HOLE_DB) & (high < np.median(high) - HOLE_DB)
    run_len, worst = 0, 0
    for b in bad:
        run_len = run_len + 1 if b else 0
        worst = max(worst, run_len)
    if worst * block / SR >= HOLE_MIN_S:
        fails.append(f"hole: treble {HOLE_DB:.0f}+ dB down for {worst * block / SR:.2f}s")

    # Pop: steady-interval loud transients.
    b50 = 2400
    m = (n // b50) * b50
    pk = 20 * np.log10(np.abs(mono[:m]).reshape(-1, b50).max(axis=1) + 1e-12)
    hot = np.where(pk > np.median(pk) + POP_OVER_DB)[0]
    if len(hot):
        groups = np.split(hot, np.where(np.diff(hot) > 4)[0] + 1)
        t = np.array([g[0] * b50 / SR for g in groups])
        if len(t) >= POP_MIN:
            gaps = np.diff(t)
            cv = gaps.std() / gaps.mean()
            if cv < POP_CV:
                fails.append(f"pop: {len(t)} transients every {gaps.mean():.1f}s (cv {cv:.2f})")

    pops, clicks = transients(mono)
    if path.stem not in STEADY:
        pops = 0  # a thunder crack is the sound; only STEADY sounds have no pops
    if pops or clicks:
        fails.append(f"click: {pops} pops and {clicks} sharp clicks"
                     + (" in a sound meant to be featureless" if path.stem in STEADY else ""))
    tick = edge_tick_db(x)
    if tick > TICK_DB:
        fails.append(f"tick: treble {tick:.1f} dB over its surroundings at the loop point")

    # Seam: how different are the 0.5 s either side of the wrap, compared with
    # every other pair of adjacent 0.5 s windows in the file?
    seam, limit = _remaster.seam_step(mono[:n])
    if seam > limit:
        fails.append(f"seam: {seam:.1f} dB step at the wrap, file's own p99 is {limit:.1f}")
    # And no click: the sample step across the wrap must be ordinary.
    steps = np.abs(np.diff(x, axis=0)).max(axis=1)
    wrap = np.abs(x[0] - x[-1]).max()
    if wrap > np.percentile(steps, 99.99):
        fails.append(f"seam: click at the wrap ({wrap:.4f}, p99.99 step {np.percentile(steps, 99.99):.4f})")

    return s50, tp, fails


def main():
    names = sys.argv[1:] or sorted(p.stem for p in ASSETS.glob("*.ogg"))
    bad = 0
    levels = []
    for name in names:
        s50, tp, fails = check(ASSETS / f"{name}.ogg")
        levels.append(s50)
        status = "ok  " if not fails else "FAIL"
        print(f"{status} {name:13s} {s50:6.1f} LUFS-S  {tp:+5.1f} dBTP")
        for f in fails:
            print(f"       - {f}")
        bad += bool(fails)
    if len(levels) > 1:
        # Spread at the default slider positions, which is what a listener
        # hears: the enclosing sounds' files are offset on purpose.
        at_default = [lv - _remaster.TARGET_OFFSET_DB.get(nm, 0.0) for nm, lv in zip(names, levels)]
        print(f"\nlevel spread at default slider positions: "
              f"{max(at_default) - min(at_default):.1f} dB across {len(levels)} sounds")
    print(f"{len(names) - bad}/{len(names)} pass")
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
