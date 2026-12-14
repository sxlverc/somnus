# Credits

Every recording bundled with Somnus is released under the
[Creative Commons Zero 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/) public-domain dedication.
CC0 requires no attribution; these credits are given anyway, out of respect
for the people who made the recordings.

Sources are trimmed, loudness-matched to a common target and cross-faded into
seamless loops by `scripts/process-sounds.sh`, so the shipped files differ
substantially from the originals linked below.

| Sound | Recording | By | Source | Original |
|---|---|---|---|---|
| `campfire` *(not shipped)* | [campfire.wav](https://freesound.org/people/Spandau/sounds/40699) | Spandau | Freesound | 236s, preview encode |
| `fireplace` *(not shipped)* | [Aachen_Burning Fireplace Crackling Fire Sounds.wav](https://freesound.org/people/visionear/sounds/501417) | visionear | Freesound | 714s, preview encode |
| `ocean` *(not shipped)* | [Gentle Ocean Waves Mix (2018)](https://freesound.org/people/esh9419/sounds/417797) | esh9419 | Freesound | 720s, preview encode |
| `rain` | [Steady rain on my deck](https://freesound.org/people/reg7783/sounds/723101) | reg7783 | Freesound | 482s, preview encode |
| `rainforest` *(not shipped)* | [Amazon Forest](https://freesound.org/people/jonasrocha/sounds/159583) | jonasrocha | Freesound | 699s, preview encode |
| `thunderstorm` | [Distant thunder and rain in Warren 8-3-22 8pm..wav](https://freesound.org/people/Ambient-X/sounds/646450) | Ambient-X | Freesound | 709s, preview encode |
| `wind` *(not shipped)* | [AE0027 Wind howling through cracks in a window 07-27-2009.flac](https://freesound.org/people/audible-edge/sounds/76454) | audible-edge | Freesound | 480s, preview encode |

## Generated sounds

Brown and pink noise are synthesised at runtime by `NoiseGenerator.kt` and
are not recordings. They have no source and no licence to honour.

## Regenerating

```sh
python3 scripts/freesound.py login        # once, interactive
python3 scripts/freesound.py fetch rain:321227 ...
./scripts/process-sounds.sh               # raw-sounds/ -> assets
python3 scripts/make-credits.py           # this file
```
