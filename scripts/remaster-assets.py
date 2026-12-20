#!/usr/bin/env python3
"""
Repair and re-level the shipped loops, in place.

WHY THIS EXISTS, AND WHEN NOT TO USE IT
---------------------------------------
`process-sounds.sh` is the real pipeline: raw-sounds/ -> assets. It is what you
run when you have the original recordings. This script is the fallback for when
you do not, because the originals need a Freesound OAuth credential and the
only unauthenticated copies are ~10.5 kHz previews - worse than the 160 kbps
masters already in the tree.

It reads the shipped Opus loops (pinned to SOURCE_REV, or for a sound whose
loop was re-cut since, to SOURCE_REVS, so it is safe to run again), repairs
them, and writes them back. That costs
one extra encode generation, which was measured before relying on it: on
rain, campfire and stream, re-encoding the shipped master at 160 kbps moved no
band of the spectrum (24 bands, 40 Hz-20 kHz) by more than 0.04 dB. The
waveform does not survive, but it never did - Opus rebuilds noisy high bands
as shaped noise in the first generation too - and the spectrum is what is
heard. If you ever get the originals back, re-run `process-sounds.sh`
instead: the same corrections live there, in the per-sound table.

WHAT IT FIXES
-------------
1. LEVEL. The shipped set spanned 20 dB (-21.1 to -41.0 LUFS), so the same
   slider position meant something different for every sound. The old gain rule
   was min(loudness headroom, peak headroom), which lets a single rare
   transient set the level of an entire file - the thing it was trying to
   avoid. Level is now set from the median short-term loudness, which is what
   you actually hear, and the rare peaks are handled by a limiter, which is
   what a limiter is for.

2. CREST. Two recordings (campfire, thunderstorm) have 40 dB between their bed
   and their loudest crack. There is no gain that makes both the bed audible
   and the crack unclipped, so those two get the top of their range compressed
   before the gain. A fire still crackles; it no longer spikes 43 dB over its
   own bed at two in the morning.

3. DEFECTS. Per-sound repairs, listed in REPAIRS below.

Everything time-varying is computed CIRCULARLY - the envelope wraps from the
end of the file back to its start - because these are loops. A limiter that
treated the file as having a beginning and an end would leave a gain step at
the wrap, which is exactly the kind of once-a-loop artefact this is meant to
remove.

    python3 scripts/remaster-assets.py            # all sounds
    python3 scripts/remaster-assets.py rain car   # only those
    DRY=1 python3 scripts/remaster-assets.py      # measure, write nothing
"""
import os
import subprocess
import tempfile
import sys
from pathlib import Path

import numpy as np

SR = 48_000
ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app/src/main/assets/sounds"

# The input is always the masters as process-sounds.sh last produced them,
# read out of git, never the files currently in the tree. Otherwise running
# this twice would repair the repairs and level the levelled, and the output
# would depend on how many times someone had run it.
SOURCE_REV = "f7a019b"

# Sounds whose loop changed after SOURCE_REV, read from where they were made.
#
# rain: the recording at SOURCE_REV had something dripping onto the
# microphone every nine seconds and some 150 short sharp clicks besides; a
# repair took the drip down but could not touch the clicks. Its replacement,
# Heavy Rain On Plastic Roof by richwise, was cut into a loop on the branch of
# pull request #10, and this is that loop. GitHub keeps a pull request's
# commits after its branch is deleted, but a clone does not fetch them: if
# yours lacks it, `git fetch origin pull/10/head` brings it back.
SOURCE_REVS = {"rain": "149ed2a72fb9ad40e36553de8390adce3e48c414"}

# Sounds whose shipped loop was cut from the original recording by
# process-sounds.sh, after SOURCE_REV. There is nothing older to repair them
# from - their old masters are different recordings - so the fallback leaves
# them exactly as they are; rebuild them with process-sounds.sh.
FROM_ORIGINAL = {"muffled_rain", "campfire", "fireplace", "train", "airplane", "fan", "waterfall"}

# Level target, as the MEDIAN SHORT-TERM loudness (LUFS-S, 3 s windows).
#
# Not integrated loudness: a 240 s file of quiet rain with twenty-five loud
# drips in it has an integrated loudness pulled down by the gaps and up by the
# drips, and neither is what the listener is sitting in. The median of the
# short-term curve is "the level this sound sits at", which is the thing two
# layers at the same slider position need to agree on.
#
# -25, not the -23 of broadcast R128, because it is the reference the rest of
# the app was already built on: the generated brown and pink noise are
# calibrated to it (NoiseGenerator.kt measures -24.9) and every default
# slider position assumes it. It also leaves 2 dB more room under the ceiling
# for the sounds with real dynamics, which is 2 dB less compression on them.
TARGET_S = -25.0

# Exceptions to TARGET_S, in dB. Only for the enclosing sounds, whose slider
# does two jobs: it is their volume, and it is also how enclosed the listener
# is (MixPlayer.applyMuffle multiplies Sound.enclosure by the slider's gain).
# Moving their default slider position to match the others would have
# changed how muffled everything sounds by default - the car from a ~4.2 kHz
# cutoff to ~2.5 kHz. So their defaults stay where they were (car 0.45,
# muffled_rain 0.89) and the FILE is mastered to whatever level makes that
# default as loud as every other sound at 0.60: 20*log10(0.60 / default).
TARGET_OFFSET_DB = {
    "car": +2.50,
    "muffled_rain": -3.42,
}


def target_for(name):
    return TARGET_S + TARGET_OFFSET_DB.get(name, 0.0)


# True-peak ceiling. Six layers can play at once and Android sums them, so the
# headroom that matters is the headroom left for the sum.
CEILING_DBTP = -6.0

# The most the fast limiter may take off any peak. It is the last stage and it
# is fast - an 8 ms hold - so it is only fit for trimming. Ten dB of it on a
# thunderclap squashes the attack, and on a bird call it puts audible
# sidebands on the tone. Anything with more crest than the ceiling leaves room
# for goes through the slow compressor first, so this stage never works hard.
MAX_FAST_LIMIT_DB = 4.0

# Where the limiter actually sets its ceiling: a little under the real one,
# because Opus can put back a fraction of a dB of what the limiter took off.
# verify-sounds.py checks the decoded result against CEILING_DBTP itself.
LIMIT_DBTP = CEILING_DBTP - 0.7

# How close compress_crest has to land to the crest it was asked for.
CREST_TOL_DB = 0.5

# Peak-to-bed distance (true peak minus median short-term loudness) that the
# fast limiter can absorb on its own. A sound whose crest is above this gets
# its dynamics reduced by compress_crest before the gain. Worked out from the
# limiter's real ceiling and the tolerance, so a sound that only just passes
# still leaves the limiter no more than MAX_FAST_LIMIT_DB to do.
def default_crest(name):
    return (LIMIT_DBTP - target_for(name)) + MAX_FAST_LIMIT_DB - CREST_TOL_DB


DEFAULT_HOLD_MS = 30

# Hold-time overrides, id -> ms. The crest itself is always worked out from
# the ceiling (default_crest), so no sound is compressed further than it has
# to be.
#
# A fire crackles densely - its median loudness IS the crackle, measured:
# removing its loudest 1% of milliseconds drops it 8 dB - so it needs a hold
# short enough to recover between cracks, or the whole fire is turned down
# along with the pops. Everything else uses the default, whose 30 ms hold
# suits rolls and swells: thunder, a wave breaking, a call in the trees.
HOLD_MS = {
    "campfire": 3,
    "fireplace": 10,
}

# Per-sound repairs. Each is a measured defect in the shipped file; the
# measurements are in the comments so the next person can check them.
REPAIRS = {
    # Everything above ~300 Hz collapses by up to 26 dB from 4.25 s to 6.78 s
    # and snaps back - heard as the car dropping out once every 48 s. The low
    # band (engine) is intact throughout, so only the high band is replaced,
    # with level-matched material from a clean stretch of the same recording.
    "car": [("patch_highband", dict(
        start=4.05, end=7.15, ramp=0.22, crossover=300.0,
        donor=20.0, guard=(7.3, 10.3),
    ))],
}

# Cross-band ducking (see ducked_seconds) any one band may show, in seconds.
DUCKING_ALLOWED_S = 0.5

# Sounds whose figure was looked at band by band and found to be one source
# taming itself rather than one sound being pulled down under another. The
# check cannot tell sources apart, so this is where a person did. If a later
# run goes past one of these, look again rather than raising it.
DUCKING_REVIEWED_S = {
    # 1.3 s of the low band: below 250 Hz this recording is thunder with next
    # to no rain, so this is the rumble brought down under its own cracks.
    # What touches the rain is 0.3 s of mids, 3-4.5 dB, in the ten loudest
    # claps (bass 8-18 dB over normal), which mask it.
    "thunderstorm": 1.5,
    # 0.5 s of the low band: the fire's own roar under its own cracks.
    "campfire": 0.7,
}

# Every sound is de-clicked: no isolated, sharp treble spike may stand far over
# the sound around it - a twig in the wind, a splash in the stream, the tick of
# a wiper, a crackle in a fire. Only the treble is taken down (above
# DECLICK_SPLIT_HZ), to DECLICK_TO_DB over the surrounding 200 ms, so a thunk
# keeps its body and loses its tick. A sound with no clicks is left exactly as
# it was. Anything that lasts longer than a click (a thunder crack, a gust) is
# only held to DECLICK_CEIL_DB.
DECLICK_HZ = 2000.0     # clicks are judged above this, as verify-sounds.py does
DECLICK_SPLIT_HZ = 1000.0  # and turned down above this: the gentle split leaves
                           # a click's 1.5-2.5 kHz in the "low" band otherwise
DECLICK_OVER_DB = 12.0  # what counts as a click; verify-sounds fails at 16
DECLICK_TO_DB = 8.0
DECLICK_MAX_MS = 12     # a burst longer than this is an event, not a click
DECLICK_CEIL_DB = 11.0  # and no treble, click or not, this far over its 200 ms

# The loop starts at its quietest moment, not wherever the cut fell. Opus codes
# a file as if silence came before its first sample and after its last, so a
# loop that starts mid-waveform is coded as a jump out of silence, and the
# ringing from that jump is heard once per loop as a tick. Measured on the
# thunderstorm: a treble burst 17.9 dB over its surroundings at the wrap,
# 3.2 dB once the loop started at its quietest 2 ms instead. A loop is a
# circle, so where it starts changes nothing else.
EDGE_TICK_DB = 3.0      # an untouched source whose wrap is worse is re-encoded

BITRATE = "160k"

# A loop already this close to its target, needing no repair and no crest
# work, is left exactly as it is instead of being encoded again. Not to save
# time: re-encoding an Opus file that only needs a fraction of a decibel is
# all cost. Opus stores each band's energy on a grid, so a small gain mostly
# snaps back onto the old grid points - measured on rain, -0.18 dB went in
# and -0.02 dB came out - while the extra generation is paid in full.
LEAVE_WITHIN_DB = 0.25


# ----------------------------------------------------------------- utilities

def run(cmd, **kw):
    return subprocess.run(cmd, check=True, capture_output=True, **kw)


def encode(x, path, bitrate=BITRATE):
    raw = np.clip(x, -1.0, 1.0).astype("<f4").tobytes()
    # bitexact: otherwise the Ogg muxer picks a random stream serial on every
    # run, and re-running this on unchanged audio would rewrite 47 MB of
    # binaries in git for nothing. With it, the same input gives the same bytes.
    run(["ffmpeg", "-nostdin", "-v", "error", "-y",
         "-f", "f32le", "-ar", str(SR), "-ac", "2", "-i", "-",
         "-c:a", "libopus", "-b:a", bitrate, "-vbr", "on",
         "-application", "audio", "-map_metadata", "-1",
         "-fflags", "+bitexact", "-flags:a", "+bitexact", str(path)], input=raw)


BLOCK = 48  # 1 ms: gain curves are computed at this resolution, then interpolated.


def circ_window(v, win, op):
    """Centred running `op` (np.min / np.mean) over a CIRCULAR 1-D signal."""
    win = max(1, int(win)) | 1
    pad = win // 2
    vv = np.concatenate([v[-pad:], v, v[:pad]]) if pad else v
    view = np.lib.stride_tricks.sliding_window_view(vv, win)
    return op(view, axis=1)


def smooth_gain_db(need_db, hold_blocks):
    """
    Turn a per-block required gain into one that is smooth and never late.

    A minimum over 2w followed by a mean over w: every value of the mean is a
    minimum over a window that contains the block in question, so the result
    is never above what that block needed - no overshoot - and it starts to
    dip w blocks ahead, which is the look-ahead. Symmetric, so it recovers as
    gently as it fell. Possible only offline, and the reason this is done
    here rather than with a real-time limiter.
    """
    m = circ_window(need_db, 2 * hold_blocks + 1, np.min)
    return circ_window(m, hold_blocks + 1, np.mean)


def apply_block_gain(x, gain_db_blocks):
    """Interpolate a 1 ms gain curve to the sample rate (circularly) and apply."""
    n = len(x)
    nb = len(gain_db_blocks)
    centres = (np.arange(nb) + 0.5) * BLOCK
    g = np.concatenate([gain_db_blocks[-1:], gain_db_blocks, gain_db_blocks[:1]])
    c = np.concatenate([[centres[0] - BLOCK], centres, [centres[-1] + BLOCK]])
    gs = np.interp(np.arange(n), c, g)
    return x * undb(gs)[:, None]


def block_peak_db(x):
    """4x-oversampled peak per 1 ms block, in dBFS."""
    tp = true_peak_envelope(x)
    nb = len(tp) // BLOCK
    pk = tp[:nb * BLOCK].reshape(nb, BLOCK).max(axis=1)
    if len(tp) > nb * BLOCK:  # fold a ragged tail into the last block
        pk[-1] = max(pk[-1], tp[nb * BLOCK:].max())
    return db(pk)


def true_peak_envelope(x, os_factor=4, chunk=SR, overlap=1024):
    """
    Peak per sample with 4x oversampling, so intersample peaks are seen.

    Done in overlapping chunks: one FFT over a five-minute file at 4x would
    need the best part of a gigabyte. The signal is treated as circular, so
    the chunk that straddles the wrap sees the end of the loop running into
    its start, as playback will.
    """
    n = len(x)
    out = np.zeros(n)
    xx = np.concatenate([x[-overlap:], x, x[:overlap]])
    for s in range(0, n, chunk):
        e = min(s + chunk, n)
        seg = xx[s:e + 2 * overlap]
        m = len(seg)
        up = np.fft.irfft(np.fft.rfft(seg, axis=0), n=m * os_factor, axis=0) * os_factor
        pk = np.abs(up).max(axis=1).reshape(m, os_factor).max(axis=1)
        out[s:e] = pk[overlap:overlap + (e - s)]
    return out


def loudness_short(x):
    """Short-term loudness curve (LUFS-S, 3 s windows every 100 ms)."""
    # Measured by ffmpeg's ebur128, so this agrees with every other tool.
    raw = np.clip(x, -1.0, 1.0).astype("<f4").tobytes()
    p = subprocess.run(
        ["ffmpeg", "-nostdin", "-hide_banner", "-nostats", "-v", "info",
         "-f", "f32le", "-ar", str(SR), "-ac", "2", "-i", "-",
         "-af", "ebur128=metadata=1,ametadata=mode=print:key=lavfi.r128.S",
         "-f", "null", "-"],
        input=raw, capture_output=True)
    vals = []
    for line in p.stderr.decode("utf8", "replace").splitlines():
        if "lavfi.r128.S=" in line:
            try:
                v = float(line.split("lavfi.r128.S=")[1])
            except ValueError:
                continue
            if v > -70.0:
                vals.append(v)
    return np.array(vals)


def median_short_loudness(x):
    v = loudness_short(x)
    return float(np.median(v)) if len(v) else -70.0


def db(a):
    return 20.0 * np.log10(np.maximum(a, 1e-12))


def undb(d):
    return 10.0 ** (d / 20.0)


# -------------------------------------------------------------------- stages

def split_bands(x, crossover):
    """
    Zero-phase split into low and high, with exact reconstruction.

    Done by FFT over the whole file, which treats it as circular - correct for
    a loop, and the reason no edge handling is needed. The high band is the
    residual, so low + high is the input to the last bit.
    """
    n = len(x)
    f = np.fft.rfftfreq(n, 1.0 / SR)
    # 4th-order Butterworth magnitude, applied without its phase.
    h = 1.0 / np.sqrt(1.0 + (f / crossover) ** 8)
    low = np.fft.irfft(np.fft.rfft(x, axis=0) * h[:, None], n=n, axis=0)
    return low, x - low


def patch_highband(x, start, end, ramp, crossover, donor, guard):
    low, high = split_bands(x, crossover)
    s, e, r = int(start * SR), int(end * SR), int(ramp * SR)
    d = int(donor * SR)
    length = e - s
    if d + length > len(x) or (d < e and d + length > s):
        raise ValueError("donor overlaps the patch or runs off the end")
    donor_hi = high[d:d + length].copy()

    # Level-match to the clean material on both sides of the hole, not to the
    # donor's own neighbourhood: the patch has to sound like where it is.
    g0, g1 = int(guard[0] * SR), int(guard[1] * SR)
    pre = high[max(0, s - (g1 - g0)):s - r]
    post = high[g0:g1]
    target = np.sqrt(np.mean(np.concatenate([pre, post]) ** 2))
    have = np.sqrt(np.mean(donor_hi ** 2))
    donor_hi *= target / have

    # Equal-power crossfade. Donor and original are uncorrelated noise, so
    # sin/cos keeps the level flat through the ramps where both are present.
    t = np.ones(length)
    ramp_in = np.sin(np.linspace(0, np.pi / 2, r))
    t[:r] = ramp_in
    t[-r:] = ramp_in[::-1]
    w_new = t[:, None]
    w_old = np.sqrt(1.0 - t ** 2)[:, None]
    high = high.copy()
    high[s:e] = high[s:e] * w_old + donor_hi * w_new
    return low + high, f"high band {start:.2f}-{end:.2f}s replaced from {donor:.1f}s, {db(target / have):+.1f} dB"


def click_blocks(x, hz=DECLICK_HZ):
    """
    Per 1 ms block: how far the treble above `hz` stands over its own
    surrounding 200 ms, in whichever of left, right and their mix it stands
    highest - a click in both ears adds up in the mix, over noise that does
    not. Brick-wall, as verify-sounds.py judges it. Circular, like everything
    else here.
    """
    n = len(x)
    f = np.fft.rfftfreq(n, 1.0 / SR)
    spec = np.fft.rfft(np.column_stack([x, x.mean(axis=1)]), axis=0)
    spec[f < hz] = 0
    treble = np.fft.irfft(spec, n=n, axis=0)
    nb = n // BLOCK
    pk = db(np.abs(treble[:nb * BLOCK]).reshape(nb, BLOCK, 3).max(axis=1))
    over = np.stack([pk[:, c] - circ_window(pk[:, c], 201, np.median) for c in range(3)], axis=1)
    return over.max(axis=1)


def declick(x):
    """
    Take isolated treble clicks down to DECLICK_TO_DB over their surroundings.

    A click is a whole burst: a run of 1 ms blocks above DECLICK_TO_DB that
    peaks above DECLICK_OVER_DB and lasts no longer than DECLICK_MAX_MS. Every
    block of it is brought down to DECLICK_TO_DB, so a spike is caught from its
    rise to its tail. Longer runs are onsets of real events, held only to
    DECLICK_CEIL_DB.
    """
    over = click_blocks(x)
    low, high = split_bands(x, DECLICK_SPLIT_HZ)
    n = len(over)
    above = over > DECLICK_TO_DB
    # Runs of `above`, found circularly: start where the previous block is below.
    starts = np.where(above & ~np.roll(above, 1))[0]
    need = np.zeros(n)
    clicks = 0
    for s0 in starts:
        e = s0
        while above[(e + 1) % n] and e - s0 < DECLICK_MAX_MS:
            e += 1
        run = np.arange(s0, e + 1) % n
        if e - s0 >= DECLICK_MAX_MS or over[run].max() < DECLICK_OVER_DB:
            continue
        clicks += 1
        need[run] = np.minimum(need[run], DECLICK_TO_DB - over[run])
    # The ceiling catches a tick riding on something longer, such as a wiper's
    # scrape. Long events lift their own 200 ms reference, so a thunder roll
    # is barely touched; only its sharpest edges are.
    need = np.minimum(need, np.minimum(0.0, DECLICK_CEIL_DB - over))
    if not need.any():
        return x, None
    out = low + apply_block_gain(high, smooth_gain_db(need, 1))
    return out, f"declick: {clicks} clicks, treble down by up to {-need.min():.1f} dB"


def edge_tick_db(x):
    """Treble at the wrap over the treble in the 200 ms around it, in dB."""
    _, high = split_bands(x, DECLICK_HZ)
    nb = len(high) // BLOCK
    pk = db(np.abs(high[:nb * BLOCK]).max(axis=1).reshape(nb, BLOCK).max(axis=1))
    edge = max(pk[:3].max(), pk[-3:].max())
    return float(edge - np.median(np.concatenate([pk[10:210], pk[-210:-10]])))


def start_candidates(x, half=96, calm_ms=30, calm_db=3.0, count=4, apart_s=0.5):
    """
    Promising places to start the loop: the quietest 2 ms moments, judged
    circularly, some from anywhere and some from moments with no treble burst
    within `calm_ms` either side (in a fire the quietest moment is often the
    hush before a crack). At least `apart_s` apart.
    """
    a = np.abs(x).max(axis=1)
    quiet = circ_window(a, 2 * half + 1, np.max)
    nb = len(quiet) // BLOCK
    calm = circ_window(click_blocks(x), 2 * calm_ms + 1, np.max) <= calm_db
    calm_quiet = np.full(len(quiet), np.inf)
    calm_quiet[:nb * BLOCK] = np.where(np.repeat(calm[:nb], BLOCK), quiet[:nb * BLOCK], np.inf)
    picks = []
    for score in (quiet, calm_quiet):
        order = np.argsort(score)
        taken = 0
        for i in order:
            if not np.isfinite(score[i]) or taken == count:
                break
            if all(min(abs(i - p), len(x) - abs(i - p)) > apart_s * SR for p in picks):
                picks.append(int(i))
                taken += 1
    return picks


def wrap_tick_after_encode(x, start):
    """
    The tick a loop starting at `start` would have once encoded. Only the
    first and last second are encoded: the wrap is all that is measured, and
    the encoder's behaviour at an edge depends only on the audio near it.
    """
    rot = np.roll(x, -start, axis=0)
    trial = np.concatenate([rot[:SR], rot[-SR:]])
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "trial.ogg"
        encode(trial, path)
        return edge_tick_db(decode_bytes(path.read_bytes()))


SEAM_BANDS = [(30, 250), (250, 2000), (2000, 16000)]


def seam_profile(mono):
    """Level of each band in every 0.5 s window, in dB: rows are windows."""
    half = SR // 2
    nw = len(mono) // half
    fr = mono[:nw * half].reshape(nw, half) * np.hanning(half)
    p = np.abs(np.fft.rfft(fr, axis=1)) ** 2
    f = np.fft.rfftfreq(half, 1 / SR)
    return np.stack([10 * np.log10(p[:, (f >= lo) & (f < hi)].sum(axis=1) + 1e-20)
                     for lo, hi in SEAM_BANDS], axis=1)


def seam_step(mono):
    """
    How far apart the 0.5 s either side of the wrap are, and the file's own
    99th percentile of that between any two neighbouring windows.
    """
    prof = seam_profile(mono)
    inner = np.abs(np.diff(prof, axis=0)).max(axis=1)
    return float(np.abs(prof[0] - prof[-1]).max()), max(float(np.percentile(inner, 99)), 1.0)


def quietest_start(x):
    """
    Of the promising starts, the one that ticks least once encoded - among
    those whose two sides sound alike, since in a fire the hush before a
    crack can still put the crack right after the wrap.
    """
    mono = x.mean(axis=1)
    cands = start_candidates(x)
    alike = []
    for s in cands:
        step, usual = seam_step(np.roll(mono, -s))
        if step <= 0.8 * usual:
            alike.append(s)
    ticks = {s: wrap_tick_after_encode(x, s) for s in (alike or cands)}
    return min(ticks, key=ticks.get)


def crest_curve(pk, s50, max_crest, knee=6.0):
    """
    Per-millisecond gain reduction (dB, <= 0) that brings the true peak to
    `max_crest` above the median short-term loudness.

    Soft knee. The threshold sits halfway between the bed and the target
    peak, so the body of the sound is untouched and only its loudest moments
    are brought in; the ratio is solved for, not chosen, so each file ends
    where it was asked to. Returns None when nothing needs doing.
    """
    tp = float(pk.max())
    want = s50 + max_crest
    if tp <= want:
        return None, f"crest {tp - s50:.1f} dB already within {max_crest:.0f}"
    thr = s50 + max_crest / 2.0
    ratio = (tp - thr) / (want - thr)
    lo, hi = thr - knee / 2, thr + knee / 2
    over = pk - thr
    gr = np.where(pk <= lo, 0.0,
         np.where(pk >= hi, over / ratio - over,
                  ((1 / ratio - 1) * (pk - lo) ** 2) / (2 * knee)))
    return gr, f"crest {tp - s50:.1f} -> {max_crest:.0f} dB (ratio {ratio:.2f}:1)"


# Crossovers for the crest stage. A thunder roll is bass;
# the rain under it is treble. One broadband compressor keyed on the roll
# turned the rain down 15 dB with it - measured on the storm at 30.8 s - which
# is heard as the rain dropping out every time it thunders.
CREST_BANDS_HZ = (250.0, 2500.0)


def split3(x, edges=CREST_BANDS_HZ):
    """Three complementary zero-phase bands that sum back to `x` exactly."""
    low, rest = split_bands(x, edges[0])
    mid, high = split_bands(rest, edges[1])
    return [low, mid, high]


def share_reduction(x, gr, hold_ms):
    """
    Apply a per-millisecond broadband gain reduction `gr` (dB, <= 0), taking it
    only from the bands that are loud at that instant. Returns the result and
    the most taken from each band.

    Water-filling: the loudest band is capped first, then the next if that is
    not enough, and a band that is quiet at that moment is never touched. A
    thunder roll comes off the bass and leaves the rain alone; the crack of a
    log, loud everywhere, comes off every band at once.

    Both simpler versions were tried and measured. Broadband: 23.8 s of the
    rain ducked under the storm's thunder. Per band with fixed goals: peaks in
    different bands landing on the same instant added up, so the storm
    stalled 2 dB over its goal and the fast limiter had to do the rest.
    Solving for the sum and taking it from the bands responsible has neither
    problem.
    """
    bands = split3(x)
    bp = np.stack([undb(block_peak_db(b)) for b in bands])  # [3, blocks]
    # The broadband peak has to come down by delta. Taking exactly that much
    # off the band peaks, loudest first, is exact when one band dominates (a
    # roll: delta comes off the bass alone) and when the bands peak together
    # (a crack: off all of them). Two wrong versions are worth knowing about.
    # Comparing the band-peak SUM with the broadband peak finds every block
    # over, because three band peaks always add up to more than the peak of
    # their sum: the storm's median fell to -69 LUFS. Scaling the band-peak
    # sum by the reduction charges the quiet bands a share of it once the loud
    # one is capped: 1.5 s of the storm's mids ducked under its thunder.
    total = bp.sum(axis=0)
    peak = undb(block_peak_db(x))
    target = total - peak * (1.0 - undb(gr))
    # Water level c per block: sum(min(band peak, c)) == target. Capping k of
    # the three bands, loudest first, gives c = (target - sum of the rest) / k;
    # the right k is the first whose c is still above the next band down.
    srt = -np.sort(-bp, axis=0)                              # descending
    c = np.full(bp.shape[1], np.inf)
    rest = total.copy()
    need = gr < -1e-6
    for k in (1, 2, 3):
        rest = rest - srt[k - 1]
        ck = (target - rest) / k
        nxt = srt[k] if k < 3 else np.zeros_like(ck)
        ok = need & ~np.isfinite(c) & (ck >= nxt)
        c[ok] = ck[ok]
    gb = np.minimum(0.0, db(np.minimum(1.0, c[None, :] / np.maximum(bp, 1e-12))))

    out = np.zeros_like(x)
    for band, g in zip(bands, gb):
        out += apply_block_gain(band, smooth_gain_db(g, hold_ms))
    return out, [float(-g.min()) for g in gb]


def compress_crest(x, s50, max_crest, hold_ms=30):
    """The crest stage: crest_curve's reduction, taken by share_reduction."""
    gr, note = crest_curve(block_peak_db(x), s50, max_crest)
    if gr is None:
        return x, note
    out, worst = share_reduction(x, gr, hold_ms)
    return out, (f"{note}, most taken low {worst[0]:.1f} / mid {worst[1]:.1f} / "
                 f"high {worst[2]:.1f} dB")


def limit(x, ceiling_db, hold_ms=8):
    pk = block_peak_db(x)
    need = np.minimum(0.0, ceiling_db - pk)
    g = smooth_gain_db(need, hold_ms)
    return apply_block_gain(x, g), float(-need.min())


# -------------------------------------------------------------------- checks

def ducked_seconds(before, after, block=960):
    """
    How long each band (low, mid, high) was turned down because a DIFFERENT
    band was loud.

    That is ducking, and it is what made the rain drop out whenever it
    thundered (before the crest stage was split into bands: 23.8 s of it in
    the storm). A block counts when this band was not loud in it (within 6 dB
    of its own median), some other band was (more than 6 dB over its own),
    and this band still came out more than 3 dB lower than the file's overall
    change. A band being turned down for its own loudness is the crest stage
    working - a fire's crackle compressed along with the hiss between the
    cracks - and is deliberately not counted.

    20 ms blocks: share_reduction works per millisecond, and at 100 ms a
    crack's own reduction smears across the block and gets blamed on the
    bands next to it (campfire read 2.3 s at 100 ms, 0.4 s at 20 ms). The
    broadband storm that this exists to catch reads 24 s at either.
    """
    def bands(x):
        m = x.mean(axis=1)
        n = (len(m) // block) * block
        p = np.abs(np.fft.rfft(m[:n].reshape(-1, block) * np.hanning(block), axis=1)) ** 2
        f = np.fft.rfftfreq(block, 1 / SR)
        edges = (30.0,) + CREST_BANDS_HZ + (16000.0,)
        return [10 * np.log10(p[:, (f >= lo) & (f < hi)].sum(axis=1) + 1e-20)
                for lo, hi in zip(edges, edges[1:])]
    ins, outs = bands(before), bands(after)
    loud = [a > np.median(a) + 6.0 for a in ins]
    per_band = []
    for i, (a, b) in enumerate(zip(ins, outs)):
        r = b - a
        r -= np.median(r)
        others_loud = np.any([lv for j, lv in enumerate(loud) if j != i], axis=0)
        quiet = a < np.median(a) + 6.0
        per_band.append(float((quiet & others_loud & (r < -3.0)).sum()) * block / SR)
    return per_band


# ---------------------------------------------------------------------- main

def source_bytes(name):
    """The pinned master of `name`, as stored in git, or None if this clone lacks it."""
    rev = SOURCE_REVS.get(name, SOURCE_REV)
    got = subprocess.run(["git", "-C", str(ROOT), "show",
                          f"{rev}:app/src/main/assets/sounds/{name}.ogg"],
                         capture_output=True)
    return got.stdout if got.returncode == 0 else None


def source(name):
    """Decode the pinned master of `name`, or None if this clone lacks it."""
    blob = source_bytes(name)
    return None if blob is None else decode_bytes(blob)


def decode_bytes(blob):
    out = run(["ffmpeg", "-nostdin", "-v", "error", "-i", "-",
               "-f", "f32le", "-ac", "2", "-ar", str(SR), "-"], input=blob).stdout
    return np.frombuffer(out, dtype="<f4").reshape(-1, 2).astype(np.float64)


def finish(name, x, notes):
    """
    Everything after the loop exists: crest, level, limit.

    Shared by both entry points, so a sound comes out the same whether it was
    cut from the original recording or repaired from the shipped master.
    Returns the result and whether it was already finished: nothing to
    repair, no crest work, a gain under LEAVE_WITHIN_DB and next to no
    limiting.
    """
    n0 = len(x)
    edge_in = edge_tick_db(x)
    x, note = declick(x)
    if note:
        notes.append(note)
    before = x
    s50 = median_short_loudness(x)
    crest, hold = default_crest(name), HOLD_MS.get(name, DEFAULT_HOLD_MS)
    crest_in = float(block_peak_db(x).max()) - s50
    if crest_in > crest:
        # Compressing the peaks lowers the median too when the peaks are what
        # the loudness is made of (a fire), so each pass works on the result
        # of the last against its re-measured median, in small steps, until
        # the crest holds. Re-solving from the original with a growing margin
        # instead chases the falling median and flattens the fire to 5 dB.
        for _ in range(8):
            x, note = compress_crest(x, s50, crest, hold_ms=hold)
            s50 = median_short_loudness(x)
            if float(block_peak_db(x).max()) - s50 <= crest + CREST_TOL_DB:
                break
        notes.append(f"crest {crest_in:.1f} -> {float(block_peak_db(x).max()) - s50:.1f} dB "
                     f"(goal {crest:.1f}); last pass: {note}")

    gain = target_for(name) - s50
    x = x * undb(gain)
    x, lim = limit(x, LIMIT_DBTP)
    if lim > MAX_FAST_LIMIT_DB + CREST_TOL_DB:
        notes.append(f"WARNING: fast limiter took {lim:.1f} dB; lower its crest or give it a HOLD_MS entry")

    assert len(x) == n0, "length changed: the loop would no longer be seamless"
    # Past the allowance, the crest stage is leaning on the wrong band.
    ducked = ducked_seconds(before, x)
    allowed = DUCKING_REVIEWED_S.get(name, DUCKING_ALLOWED_S)
    if max(ducked) > allowed:
        notes.append("WARNING: ducking - a band turned down while another was loud: "
                     f"low {ducked[0]:.1f}s / mid {ducked[1]:.1f}s / high {ducked[2]:.1f}s "
                     f"(allowed {allowed:.1f}s)")
    out_s50 = median_short_loudness(x)
    print(f"{name:13s} S50 {s50:6.1f} -> {out_s50:6.1f}  gain {gain:+5.1f} dB  limit {lim:4.1f} dB")
    for note in notes:
        print(f"{'':16s}{note}")
    finished = (not notes and abs(gain) < LEAVE_WITHIN_DB and lim < 0.5
                and edge_in < EDGE_TICK_DB)
    # Last, so nothing above has to know: start the loop at its quietest.
    start = quietest_start(x)
    x = np.roll(x, -start, axis=0)
    if not finished:
        print(f"{'':16s}starts at {start / SR:.3f}s (wrap tick was {edge_in:+.1f} dB)")
    return x, finished


def write(x, path):
    tmp = path.with_suffix(".tmp.ogg")
    encode(x, tmp)
    os.replace(tmp, path)


def from_master(name, dry):
    if name in FROM_ORIGINAL:
        print(f"{name}: cut from its original by process-sounds.sh, left as it is")
        return
    x = source(name)
    if x is None:
        rev = SOURCE_REVS.get(name, SOURCE_REV)
        print(f"{name}: its source ({rev[:9]}) is not in this clone, left as it is."
              + (" `git fetch origin pull/10/head` restores it." if name in SOURCE_REVS else ""))
        return
    notes = []
    for fn, kw in REPAIRS.get(name, []):
        x, note = globals()[fn](x, **kw)
        notes.append(note)
    x, finished = finish(name, x, notes)
    if finished:
        print(f"{'':16s}already finished: the source is shipped as it is, not encoded again")
        x = None
    if not dry:
        path = ASSETS / f"{name}.ogg"
        if x is None:
            # As it is: so a re-run restores the pinned source byte for byte.
            path.write_bytes(source_bytes(name))
        else:
            write(x, path)


def crossfade_loop(window, loop_s, xf_s):
    """
    Fold the last `xf_s` seconds of `window` into its first, giving a loop of
    exactly `loop_s` seconds whose end runs into its own start.

    Quarter-sine fades - equal POWER, not equal amplitude: ambience is
    uncorrelated noise, so two linear fades summing to 1.0 in amplitude would
    dip ~3 dB in the middle of every wrap. Done here rather than in an ffmpeg
    graph because the asplit/amix/concat graph that used to do it fails
    outright on ffmpeg 6.1, and because sample-exact is easier to promise in
    four lines of arithmetic than in a filter graph.
    """
    loop, xf = int(round(loop_s * SR)), int(round(xf_s * SR))
    if len(window) < loop + xf:
        raise ValueError(f"window is {len(window) / SR:.2f}s, need {(loop + xf) / SR:.2f}s")
    t = (np.arange(xf) + 0.5) / xf
    fade_in = np.sin(np.pi / 2 * t)[:, None]
    fade_out = np.cos(np.pi / 2 * t)[:, None]
    blend = window[:xf] * fade_in + window[loop:loop + xf] * fade_out
    return np.concatenate([blend, window[xf:loop]])


def from_wav(name, wav, out, loop_s, xf_s, dry):
    """Called by process-sounds.sh with a freshly cut window of the original."""
    x = crossfade_loop(decode_bytes(Path(wav).read_bytes()), loop_s, xf_s)
    # No REPAIRS here: those patch defects at fixed times in the old masters.
    # A fresh cut has its window chosen to avoid them instead.
    # Always written: a fresh cut has never been encoded, so there is nothing
    # to leave as it is.
    x, _ = finish(name, x, [])
    if not dry:
        write(x, Path(out))


def main():
    dry = os.environ.get("DRY", "0") == "1"
    args = sys.argv[1:]
    if args[:1] == ["--wav"]:
        if len(args) != 6:
            sys.exit("usage: remaster-assets.py --wav <id> <window.wav> <out.ogg> <loop s> <xfade s>")
        from_wav(args[1], args[2], args[3], float(args[4]), float(args[5]), dry)
        return
    names = args or sorted(p.stem for p in ASSETS.glob("*.ogg"))
    for name in names:
        from_master(name, dry)


if __name__ == "__main__":
    main()
