#!/usr/bin/env python3
"""
Splice isolated pops out of a field recording, before it becomes a loop.

    scripts/derip.py raw-sounds/rain.wav repaired.wav
    scripts/derip.py --dry-run raw-sounds/rain.wav

Why this exists. The rain master is a good recording of heavy rain with one
fault: something drips onto the microphone or its housing every nine seconds
or so, roughly 20 to 27 dB above the rain itself. In a four-minute loop played
all night that is about four hundred pops an hour, in the one sound whose
whole job is to be a featureless bed. It is audible, and once heard it cannot
be unheard.

What makes it a fault rather than weather is its regularity. Measured as the
spread between successive gaps, the rain events sit at 24% while the fire
crackles are at 88% and the thunder at 164%. Nature is irregular; a drip is
not. That ratio is also the safety rail here: this tool refuses to touch a
sound whose events are spread out like real ones, so pointing it at the
campfire by mistake removes nothing.

How the repair works. Rain is stationary noise - one second of it is
statistically the same as the next - so a pop can simply be replaced with rain
from a second away, joined by short equal-power crossfades. There is no
interpolation and no filtering: the output is the same recording with 27 brief
windows swapped for neighbouring ones, which is why it cannot ring, smear or
dull anything.

Deliberately a pre-pass rather than a filter inside process-sounds.sh. It
works on the master before any trimming, gain or encoding, so the repair is
measured against the sound's own level rather than a normalised one, and the
pipeline downstream of it stays exactly as it was.

Only the standard library, like the rest of scripts/.
"""
import argparse
import math
import struct
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

RATE = 48_000
BLOCK_MS = 10
# How far above the surrounding sound an event has to be. Chosen from the
# measured gap: real raindrops in this recording reach about 8 dB over the
# bed, the drips reach 19 to 27.
OVER_DB = 15.0
# A drip lasts 20 to 60 ms. Take a little either side so the onset and the
# decay both go, then crossfade outside that again.
GUARD_MS = 10
FADE_MS = 15
# How far away to look for replacement rain, and how far it may wander.
DONOR_STEP_MS = 750
DONOR_TRIES = 40
# Above this, the events are irregular enough to be the content rather than a
# fault. See the module docstring.
MAX_IRREGULARITY = 0.45


def decode(path):
    """The master as 32-bit samples, at the rate the pipeline works in."""
    out = subprocess.run(
        ["ffmpeg", "-nostdin", "-v", "error", "-i", str(path),
         "-ar", str(RATE), "-ac", "2", "-f", "s32le", "-"],
        check=True, stdout=subprocess.PIPE,
    ).stdout
    return list(struct.unpack("<%di" % (len(out) // 4), out))


def block_levels(samples):
    """dBFS per block, from a mono mix of the two channels.

    Every fourth frame is enough to find something 15 dB above its
    surroundings, and it keeps a standard-library pass over a 480-second
    master down to a few seconds.
    """
    step = BLOCK_MS * RATE // 1000
    levels = []
    full = 2.0 ** 31
    for start in range(0, len(samples) // 2 - step, step):
        total = 0.0
        n = 0
        for f in range(start, start + step, 4):
            v = (samples[f * 2] + samples[f * 2 + 1]) * 0.5
            total += v * v
            n += 1
        rms = math.sqrt(total / n) if n else 0.0
        levels.append(20 * math.log10(rms / full) if rms > 0 else -200.0)
    return levels


def find_events(levels):
    """Blocks that stand far above the median, grouped into one event each."""
    ordered = sorted(levels)
    median = ordered[len(ordered) // 2]
    loud = [i for i, v in enumerate(levels) if v - median > OVER_DB]
    events, run = [], []
    gap = 300 // BLOCK_MS  # anything within 300 ms is the same event
    for i in loud:
        if run and i - run[-1] > gap:
            events.append(run)
            run = []
        run.append(i)
    if run:
        events.append(run)
    return events, median


def irregularity(events):
    """Spread of the gaps between events, over their mean. Lower is more
    metronomic, and a metronome in a field recording is a fault."""
    if len(events) < 4:
        return 1.0
    starts = [e[0] for e in events]
    gaps = [b - a for a, b in zip(starts, starts[1:])]
    mean = sum(gaps) / len(gaps)
    if mean <= 0:
        return 1.0
    var = sum((g - mean) ** 2 for g in gaps) / len(gaps)
    return math.sqrt(var) / mean


def splice(samples, events):
    """Replace each event with rain from nearby, crossfaded at both joins."""
    block = BLOCK_MS * RATE // 1000
    guard = GUARD_MS * RATE // 1000
    fade = FADE_MS * RATE // 1000
    frames = len(samples) // 2
    spans = [(e[0] * block, (e[-1] + 1) * block) for e in events]
    repaired = 0

    for a, b in spans:
        a = max(fade, a - guard)
        b = min(frames - fade, b + guard)
        if b <= a:
            continue
        donor = find_donor(a, b, spans, frames, fade)
        if donor is None:
            print("  no clean donor near %.2fs, left alone" % (a / RATE))
            continue
        width = b - a

        for i in range(-fade, width + fade):
            # Equal power, because rain is uncorrelated noise: two linear
            # fades summing to 1.0 in amplitude would dip 3 dB in the middle
            # of every join. The same reasoning as the loop seam.
            if i < 0:
                t = (i + fade) / (2.0 * fade)
                w_new = math.sin(t * math.pi / 2) ** 2
            elif i >= width:
                t = (i - width) / (2.0 * fade)
                w_new = math.cos(t * math.pi / 2) ** 2
            else:
                w_new = 1.0
            src = (donor + i) * 2
            dst = (a + i) * 2
            for c in (0, 1):
                old = samples[dst + c]
                new = samples[src + c]
                samples[dst + c] = int(old * (1.0 - w_new) + new * w_new)
        repaired += 1

    return repaired


def find_donor(a, b, spans, frames, fade):
    """The nearest window of the same length that holds no event itself."""
    step = DONOR_STEP_MS * RATE // 1000
    width = b - a
    for n in range(1, DONOR_TRIES):
        for direction in (-1, 1):
            start = a + direction * n * step
            if start - fade < 0 or start + width + fade > frames:
                continue
            if all(start + width + fade < s or start - fade > e for s, e in spans):
                return start
    return None


def write(path, samples):
    with wave.open(str(path), "wb") as w:
        w.setnchannels(2)
        w.setsampwidth(4)
        w.setframerate(RATE)
        w.writeframes(struct.pack("<%di" % len(samples), *samples))


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("source")
    ap.add_argument("output", nargs="?")
    ap.add_argument("--dry-run", action="store_true",
                    help="report what would be repaired and stop")
    ap.add_argument("--force", action="store_true",
                    help="repair even if the events look like content")
    args = ap.parse_args()

    if not args.dry_run and not args.output:
        ap.error("an output path is required unless --dry-run")

    samples = decode(Path(args.source))
    levels = block_levels(samples)
    events, median = find_events(levels)
    spread = irregularity(events)

    print("%s: %.0fs, bed %.1f dBFS" % (args.source, len(samples) / 2 / RATE, median))
    if not events:
        print("  nothing above %.0f dB over the bed" % OVER_DB)
        if args.output:
            write(args.output, samples)
        return 0

    peaks = [max(levels[i] for i in e) - median for e in events]
    print("  %d events, %.1f to %.1f dB over the bed, gaps %s regular (%.0f%%)"
          % (len(events), min(peaks), max(peaks),
             "very" if spread < MAX_IRREGULARITY else "not", 100 * spread))

    if spread >= MAX_IRREGULARITY and not args.force:
        print("  these look like the sound itself, not a fault. Not touching it.")
        print("  (--force if you are sure)")
        return 1

    if args.dry_run:
        return 0

    repaired = splice(samples, events)
    after, _ = find_events(block_levels(samples))
    print("  repaired %d, %d still above the threshold" % (repaired, len(after)))
    write(args.output, samples)
    print("  wrote %s" % args.output)
    return 0


if __name__ == "__main__":
    sys.exit(main())
