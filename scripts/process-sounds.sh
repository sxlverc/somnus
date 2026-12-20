#!/usr/bin/env bash
# Turn raw CC0 recordings into seamless, loudness-matched Opus loops for Somnus.
#
#   scripts/process-sounds.sh            process every configured sound
#   scripts/process-sounds.sh rain wind  process only those
#   VERIFY=1 scripts/process-sounds.sh   also render seam spectrograms
#
# Three things matter here and each is done deliberately:
#
# 1. SEAMLESS LOOPING. The file is cut to LOOP+XFADE seconds, then the first
#    XFADE seconds are cross-faded with the last XFADE seconds and the tail is
#    discarded. The result is a file of exactly LOOP seconds whose end flows
#    into its own start, so ExoPlayer's REPEAT_MODE_ALL wrap is inaudible.
#    The fades are quarter-sine (equal POWER, not equal amplitude): ambience is
#    uncorrelated noise, so two linear fades summing to 1.0 in amplitude would
#    dip ~3 dB in the middle of every wrap. qsin keeps perceived level flat.
#
# 2. EVERYTHING AFTER THE LOOP is done by scripts/remaster-assets.py, which
#    this hands a lossless loop to: crest control, levelling and limiting,
#    then the Opus encode. One implementation, shared with the repair path,
#    so a sound comes out the same however it was produced.
#
#    It used to be done here, with ffmpeg, and it went wrong in ways that
#    shipped. The gain was min(loudness headroom, peak headroom), so a single
#    rare transient set the level of a whole file: the set spanned 20 dB, and
#    the campfire sat 20 dB under the crickets. The "peak percentile" read
#    astats with reset=1, which is one FRAME (~20 ms), not one second, so the
#    99th percentile was the loudest few cracks rather than the body of the
#    sound. And the limiter ran before the cross-fade, so nothing guarded the
#    peaks of what was actually encoded. See remaster-assets.py for the rules
#    that replaced these.
#
# 3. VERIFICATION. Every sound processed is checked by verify-sounds.py, which
#    fails on clipping, level, spectral holes, periodic pops and seam steps.
#    A window that looks fine in a waveform can still fail it; if one does,
#    move the window, do not loosen the check.

set -euo pipefail
export LC_ALL=C

cd "$(dirname "$0")/.."
RAW=raw-sounds
OUT=app/src/main/assets/sounds
TMP="${TMPDIR:-/tmp}/somnus-sounds.$$"
SEAM_DIR="${SEAM_DIR:-$TMP}"
mkdir -p "$OUT" "$TMP" "$SEAM_DIR"
trap 'rm -rf "$TMP"' EXIT

# Field recordings carry a lot of infrasonic rumble: mic handling, wind on the
# capsule, distant traffic. Measured on these sources, the band below 40 Hz held
# nearly as much energy as everything above it. It is inaudible on a phone
# speaker, it costs Opus bitrate that the audible range needs, and it makes the
# amplifier work all night for nothing. 30 Hz keeps thunder's weight on
# headphones while removing what is purely rumble. Two poles stacked = 24 dB/oct.
RUMBLE="highpass=f=30:poles=2,highpass=f=30:poles=2"

# id | start (s) | loop (s) | crossfade (s)
#
# Offsets skip recorder handling at the top of a take. Loop lengths are chosen
# per sound: steady textures can be short because the ear cannot latch onto
# them, while sparse events need a long loop or the listener starts
# anticipating them.
#
# car starts at 112, not 105. The take dulls from about 109.2 s to 111.8 s -
# everything above ~300 Hz falls by up to 26 dB and comes back - and starting
# at 105 put that in every loop, where it was heard as the car dropping out
# once every 48 s. The window was moved using measurements of the shipped
# master; run verify-sounds.py on the result, since the rest of the take past
# 159 s has not been measured.
#
# rain starts at 140 s of Heavy Rain On Plastic Roof: the master is clean
# throughout, but its only six sharp transients fall between 390 s and 410 s,
# and this window ends before them.
#
# muffled_rain starts at 190 s of Rainy Night in Summer: the take swells from
# -21 to -17 dB and back, with no pops anywhere and two clicks near its end,
# and the level at 190 s matches the level at 472 s, so the cross-fade joins
# like to like.
#
# campfire is campfire in a forest at night: a small fire with crickets and
# wind in the leaves, steady from end to end, and far fewer hard snaps than
# the fire it replaced.
#
# fireplace starts at 30 s of Wood Burning Stove, once the log is loaded and
# the door is shut, and ends at 126 s, before a low knock at 128 s as a log
# settles. A closed stove is darker and softer than an open hearth.
#
# train is Atmo Intercity: a closed six-seat compartment on an almost empty
# train at a steady speed, the least hum of the trains measured.
#
# airplane is an Airbus A320 cabin in level flight, within 1 dB from end to
# end.
#
# fan starts at 22 s of VentilatorRT, after the level steps up at 20 s. Its
# two channels are two microphones, on and off the fan's axis; they are as
# loud as each other and barely correlated, so they are kept as a wide image
# rather than folded to mono.
#
# waterfall ends by 180 s of Waterfall in a Forest Ambience: its uploader
# looped the recording after minute 3, and that join is not ours to keep.
CONFIG="
rain         140 240 10
thunderstorm   5 200 12
muffled_rain 190 270 12
car          112  48  6
wipers         2  34  3
campfire       1 128 10
fireplace     30  86 10
rainforest    10 240 10
wind          20 300 12
ocean         10 240 12
stream        10 180 10
crickets      10 180 10
train         30 268 12
airplane       5 240 12
fan           22 140 12
waterfall      5 160 12
"

process() {
  local id=$1 start=$2 loop=$3 xf=$4
  # Preference order matters: a leftover low-quality preview must never beat an
  # original. `ls` with a brace expansion would not do this, because it sorts
  # its output alphabetically and .mp3 sorts before .wav.
  local src=""
  for ext in wav flac aiff aif ogg opus m4a mp3; do
    if [[ -f "$RAW/$id.$ext" ]]; then src="$RAW/$id.$ext"; break; fi
  done
  if [[ -z "$src" ]]; then
    echo "  $id: no source in $RAW, skipping"
    return
  fi

  local window=$((loop + xf))
  local dur
  dur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$src")
  if awk -v d="$dur" -v s="$start" -v w="$window" 'BEGIN{exit !(d < s + w)}'; then
    echo "  $id: source is ${dur%.*}s, need $((start + window))s from offset ${start}s"
    return
  fi

  # Cut the window, filter the rumble, resample once at high precision, and
  # hand it over as float WAV. The cross-fade, and everything that decides
  # level, happens in remaster-assets.py: float throughout, so this stage
  # neither truncates to 16 bits nor clips anything the next one would have
  # turned down.
  local winwav="$TMP/$id.wav"
  ffmpeg -nostdin -v error -y -ss "$start" -t "$window" -i "$src" \
    -af "aformat=sample_fmts=fltp:channel_layouts=stereo,$RUMBLE,aresample=48000:resampler=soxr:precision=28" \
    -c:a pcm_f32le -map_metadata -1 "$winwav"

  python3 scripts/remaster-assets.py --wav "$id" "$winwav" "$OUT/$id.ogg" "$loop" "$xf"

  local outdur outsize
  outdur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$OUT/$id.ogg")
  outsize=$(( $(stat -c%s "$OUT/$id.ogg") / 1024 ))
  printf "  %-13s %6.1fs %5d KiB\n" "$id" "$outdur" "$outsize"

  if [[ "${VERIFY:-0}" == "1" ]]; then
    # Render the wrap point: the last 2s followed by the first 2s. A click or
    # level jump at the join shows up as a vertical line in the middle.
    ffmpeg -nostdin -v error -y -i "$OUT/$id.ogg" -filter_complex "
      [0:a]atrim=$(awk -v d="$outdur" 'BEGIN{printf "%.3f", d-2}'):$outdur,asetpts=N/SR/TB[e];
      [0:a]atrim=0:2,asetpts=N/SR/TB[s];
      [e][s]concat=n=2:v=0:a=1,showspectrumpic=s=600x260:legend=0[v]" \
      -map "[v]" -frames:v 1 "$SEAM_DIR/seam-$id.png"
  fi
}

echo "Processing into $OUT"
done_ids=()
while read -r id start loop xf; do
  [[ -z "$id" ]] && continue
  if [[ $# -gt 0 ]] && ! printf '%s\n' "$@" | grep -qx "$id"; then continue; fi
  process "$id" "$start" "$loop" "$xf"
  [[ -f "$OUT/$id.ogg" ]] && done_ids+=("$id")
done <<< "$CONFIG"

echo
echo "Total: $(du -sh "$OUT" 2>/dev/null | cut -f1) in $OUT"

if [[ ${#done_ids[@]} -gt 0 ]]; then
  echo
  python3 scripts/verify-sounds.py "${done_ids[@]}"
fi
