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
# 2. LOUDNESS MATCHING, PEAK-CLAMPED. Sounds are normalised toward a common
#    integrated loudness so two layers at the same slider position sound
#    equally loud. The gain is computed once and applied as a constant, because
#    any dynamic gain would ride up and down and wreck the cross-fade seam.
#
#    The clamp matters. Thunder measures -30.9 LUFS integrated but already
#    peaks at -2.1 dBTP: a 29 dB crest factor. Pushing it to -20 LUFS would
#    need +10.9 dB and drive peaks to +8.8 dBTP. ffmpeg's loudnorm silently
#    abandons linear mode in that situation and compresses instead, which both
#    squashes the drama out of a thunderclap and breaks the seam. So the gain
#    is min(loudness headroom, peak headroom): sounds reach the common target
#    when they can, and otherwise sit as loud as they can without clipping.
#    Thunder ending up quieter on average than rain is correct - that is what
#    thunder is.
#
# 3. ENCODING. Opus in Ogg at 48 kHz, which is Opus's native rate and the rate
#    Somnus's generated noise already runs at, so the audio path never
#    resamples. Not MP3: it has no gapless story worth relying on.
#
# 4. REPAIR, for the sounds listed in REPAIR below. The rain master has
#    something dripping onto the microphone every nine seconds, 20 to 27 dB
#    above the rain, which in a loop played all night is some four hundred
#    pops an hour in the one sound meant to be featureless. scripts/derip.py
#    splices those out before anything else happens to the file. It refuses
#    any sound whose loud moments are spread out like real ones, so a fire's
#    crackles and a storm's thunder are safe from it.

set -euo pipefail
export LC_ALL=C

cd "$(dirname "$0")/.."
RAW=raw-sounds
OUT=app/src/main/assets/sounds
TMP="${TMPDIR:-/tmp}/somnus-sounds.$$"
SEAM_DIR="${SEAM_DIR:-$TMP}"
mkdir -p "$OUT" "$TMP" "$SEAM_DIR"
trap 'rm -rf "$TMP"' EXIT

# Loudness target. -20 LUFS leaves plenty of headroom under the app's own
# volume control while staying well above the noise floor of a quiet bedroom.
TARGET_I=-20
# -6 dBTP, not the -1 or -2 a single-track master would use. Somnus plays
# several of these at once and Android sums them in the mixer, so the headroom
# that matters is the headroom left for the SUM. Four uncorrelated ambient
# layers add about 6 dB of RMS, which this absorbs without the output stage
# clipping. The cost is absolute level, which the device volume makes back.
TARGET_TP=-6.0
# Broadband noise (rain, hiss, crackle) is the worst case for any codec: there
# is no tonal structure to model, so bits go straight into the noise floor.
# Measured on these sources, Opus holds full bandwidth right down to 80k, so
# this is not about bandwidth - it is margin on the hardest material, and it
# costs about 10 MB across the whole set. 128k would very likely be
# indistinguishable; drop it here if the APK ever needs to shrink.
BITRATE=160k

# Field recordings carry a lot of infrasonic rumble: mic handling, wind on the
# capsule, distant traffic. Measured on these sources, the band below 40 Hz held
# nearly as much energy as everything above it. It is inaudible on a phone
# speaker, it costs Opus bitrate that the audible range needs, and it makes the
# amplifier work all night for nothing. 30 Hz keeps thunder's weight on
# headphones while removing what is purely rumble. Two poles stacked = 24 dB/oct.
RUMBLE="highpass=f=30:poles=2,highpass=f=30:poles=2"

# id | start (s) | loop (s) | crossfade (s) | peak percentile
#
# Offsets skip recorder handling at the top of a take. Loop lengths are chosen
# per sound: steady textures can be short because the ear cannot latch onto
# them, while sparse events need a long loop or the listener starts
# anticipating them.
#
# The peak percentile decides what counts as "the loudest part" when setting
# gain. 100 means the single loudest sample, which is right when the loud
# moments ARE the content - a thunderclap must stay a thunderclap.
#
# It is wrong when a handful of rare transients buries everything else.
# Measured on the fireplace recording: median 1-second peak -37.2 dBFS, but
# maximum -2.4 dBFS. Letting that one pop set the gain left the whole file
# ~35 dB too quiet. At 99 the gain is set by the body of the sound and the
# rare overs are caught by the limiter instead - which also stops them
# startling someone who is already half asleep.
# Sounds whose master is repaired before processing. See derip.py, and note
# that it is the master that is repaired: the offsets below still refer to the
# original timeline, because the repair replaces audio rather than removing it.
#
# Empty, and worth keeping that way. Rain was on this list while it came from
# a recording with something dripping onto the microphone every nine seconds.
# Replacing that recording was the better fix: a repair hides a fault, and the
# one it could not hide was the 155 short sharp transients left behind, which
# is what a listener still heard. derip.py stays because it is what proved the
# fault was in the recording rather than in the processing.
REPAIR=""

CONFIG="
# rain starts at 140s: the master is clean throughout, but the only six sharp
# transients in it fall between 390s and 410s, and this window ends before them.
rain         140 240 10 100
thunderstorm   5 200 12 100
muffled_rain 150 270 12  95
car          105  48  6 100
wipers         2  34  3 100
campfire      10 240 10  99
fireplace     30 300 12  95
rainforest    10 240 10 100
wind          20 300 12 100
ocean         10 240 12 100
stream        10 180 10 100
crickets      10 180 10 100
"

process() {
  local id=$1 start=$2 loop=$3 xf=$4 pct=${5:-100}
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

  # Repair first, so everything downstream measures and loops the fixed audio.
  if printf '%s\n' $REPAIR | grep -qx "$id"; then
    local fixed="$TMP/$id-repaired.wav"
    if python3 "$(dirname "$0")/derip.py" "$src" "$fixed" | sed 's/^/  /'; then
      src="$fixed"
    else
      echo "  $id: repair declined, using the master as it is"
    fi
  fi

  local window=$((loop + xf))
  local dur
  dur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$src")
  if awk -v d="$dur" -v s="$start" -v w="$window" 'BEGIN{exit !(d < s + w)}'; then
    echo "  $id: source is ${dur%.*}s, need $((start + window))s from offset ${start}s"
    return
  fi

  # Pass 1: measure the exact window we are going to keep.
  # loudnorm prints its measurement JSON at info level, so -v error would
  # silently yield nothing to parse.
  local m
  m=$(ffmpeg -nostdin -hide_banner -nostats -v info -ss "$start" -t "$window" -i "$src" \
        -af "$RUMBLE,loudnorm=I=$TARGET_I:TP=$TARGET_TP:print_format=json" \
        -f null - 2>&1 | sed -n '/^{/,/^}/p')
  local mi mtp
  mi=$(echo "$m"  | grep input_i  | cut -d'"' -f4 || true)
  mtp=$(echo "$m" | grep input_tp | cut -d'"' -f4 || true)
  if [[ -z "$mi" || -z "$mtp" ]]; then
    echo "  $id: loudness measurement failed, skipping"
    return
  fi

  # Reference peak: either the single loudest sample, or the level the sound
  # spends 99% of its time under. astats reports per-window sample peaks.
  local peakref
  if [[ "$pct" == "100" ]]; then
    peakref="$mtp"
  else
    peakref=$(ffmpeg -nostdin -hide_banner -nostats -v info -ss "$start" -t "$window" -i "$src" \
      -af "$RUMBLE,astats=metadata=1:reset=1,ametadata=print:key=lavfi.astats.Overall.Peak_level" \
      -f null - 2>&1 | grep -oE '=-?[0-9.]+$' | tr -d '=' | sort -n \
      | awk -v p="$pct" '{a[NR]=$1} END{ i=int(NR*p/100); if(i<1)i=1; printf "%.2f", a[i] }')
    [[ -z "$peakref" ]] && peakref="$mtp"
  fi

  # gain = min(how far below the loudness target, how far below the peak
  # ceiling). Whichever runs out first decides.
  local gain limiter
  gain=$(awk -v i="$mi" -v tp="$peakref" -v ti="$TARGET_I" -v ttp="$TARGET_TP" \
    'BEGIN{ g = ti - i; h = ttp - tp; printf "%.2f", (g < h ? g : h) }')
  limiter=$(awk -v i="$mi" -v tp="$peakref" -v ti="$TARGET_I" -v ttp="$TARGET_TP" \
    'BEGIN{ print ((ti - i) < (ttp - tp)) ? "loudness" : "peak" }')

  # Hard ceiling after the gain. A no-op when the gain came off the absolute
  # peak; the safety net when it came off a percentile.
  local ceil
  ceil=$(awk -v t="$TARGET_TP" 'BEGIN{ printf "%.6f", 10 ^ (t / 20) }')

  # Pass 2: apply that one constant gain, then fold the tail into the head.
  ffmpeg -nostdin -v error -y -ss "$start" -t "$window" -i "$src" -filter_complex "
    [0:a]aformat=sample_fmts=fltp:channel_layouts=stereo,
         $RUMBLE,
         volume=${gain}dB,
         alimiter=limit=${ceil}:attack=5:release=60:level=disabled,
         aresample=48000,asplit=3[h][b][t];
    [h]atrim=0:$xf,asetpts=N/SR/TB,afade=t=in:st=0:d=$xf:curve=qsin[head];
    [b]atrim=$xf:$loop,asetpts=N/SR/TB[body];
    [t]atrim=$loop:$window,asetpts=N/SR/TB,afade=t=out:st=0:d=$xf:curve=qsin[tail];
    [head][tail]amix=inputs=2:normalize=0[blend];
    [blend][body]concat=n=2:v=0:a=1[out]" \
    -map "[out]" -c:a libopus -b:a "$BITRATE" -vbr on -application audio \
    -map_metadata -1 "$OUT/$id.ogg"

  local outdur outsize
  outdur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$OUT/$id.ogg")
  outsize=$(( $(stat -c%s "$OUT/$id.ogg") / 1024 ))
  printf "  %-13s %6.1fs %5d KiB  in %7s LUFS  peak(p%s) %7s  gain %+6s dB (%s)\n" \
    "$id" "$outdur" "$outsize" "$mi" "$pct" "$peakref" "$gain" "$limiter"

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
echo "$CONFIG" | while read -r id start loop xf pct; do
  [[ -z "$id" ]] && continue
  if [[ $# -gt 0 ]] && ! printf '%s\n' "$@" | grep -qx "$id"; then continue; fi
  process "$id" "$start" "$loop" "$xf" "$pct"
done

echo
echo "Total: $(du -sh "$OUT" 2>/dev/null | cut -f1) in $OUT"
