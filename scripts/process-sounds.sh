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
# 2. LOUDNESS MATCHING. Every sound is normalised to the same integrated
#    loudness so that two layers at the same slider position actually sound
#    equally loud. loudnorm runs in two passes with linear=true, which applies
#    one constant gain over the whole file - a single-pass or dynamic loudnorm
#    would ride the gain up and down and wreck the cross-fade seam.
#
# 3. ENCODING. Opus in Ogg at 48 kHz, which is Opus's native rate and the rate
#    Somnus's generated noise already runs at, so the audio path never
#    resamples. Not MP3: it has no gapless story worth relying on.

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
TARGET_TP=-2.0
TARGET_LRA=11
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

# id | start offset (s) | loop length (s) | crossfade (s)
#
# Offsets skip recorder handling at the top of a take. Loop lengths are chosen
# per sound: steady textures can be short because the ear cannot latch onto
# them, while sparse events (thunder, a cracking log) need a long loop or the
# listener starts anticipating them.
CONFIG="
rain          20 240 10
thunderstorm  30 360 12
muffled_rain  20 270 12
wipers        10 180  8
campfire      10 240 10
fireplace     30 300 12
rainforest    10 240 10
wind          20 300 12
ocean         10 240 12
stream        10 180 10
crickets      10 180 10
"

process() {
  local id=$1 start=$2 loop=$3 xf=$4
  local src
  src=$(ls "$RAW/$id".{wav,flac,ogg,mp3,aiff} 2>/dev/null | head -1 || true)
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

  # Pass 1: measure the exact window we are going to keep.
  local m
  # loudnorm prints its measurement JSON at info level, so -v error would
  # silently yield nothing to parse.
  m=$(ffmpeg -nostdin -hide_banner -nostats -v info -ss "$start" -t "$window" -i "$src" \
        -af "$RUMBLE,loudnorm=I=$TARGET_I:TP=$TARGET_TP:LRA=$TARGET_LRA:print_format=json" \
        -f null - 2>&1 | sed -n '/^{/,/^}/p')
  local mi mtp mlra mthresh
  mi=$(echo "$m"      | grep input_i      | cut -d'"' -f4 || true)
  mtp=$(echo "$m"     | grep input_tp     | cut -d'"' -f4 || true)
  mlra=$(echo "$m"    | grep input_lra    | cut -d'"' -f4 || true)
  mthresh=$(echo "$m" | grep input_thresh | cut -d'"' -f4 || true)
  if [[ -z "$mi" ]]; then
    echo "  $id: loudness measurement failed, skipping"
    return
  fi

  # Pass 2: constant-gain normalise, then fold the tail into the head.
  ffmpeg -nostdin -v error -y -ss "$start" -t "$window" -i "$src" -filter_complex "
    [0:a]aformat=sample_fmts=fltp:channel_layouts=stereo,
         $RUMBLE,
         loudnorm=I=$TARGET_I:TP=$TARGET_TP:LRA=$TARGET_LRA:linear=true:\
measured_I=$mi:measured_TP=$mtp:measured_LRA=$mlra:measured_thresh=$mthresh,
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
  printf "  %-13s %6.1fs  %5d KiB  (src %.0fs, in %s LUFS -> %s)\n" \
    "$id" "$outdur" "$outsize" "$dur" "$mi" "$TARGET_I"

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
echo "$CONFIG" | while read -r id start loop xf; do
  [[ -z "$id" ]] && continue
  if [[ $# -gt 0 ]] && ! printf '%s\n' "$@" | grep -qx "$id"; then continue; fi
  process "$id" "$start" "$loop" "$xf"
done

echo
echo "Total: $(du -sh "$OUT" 2>/dev/null | cut -f1) in $OUT"
