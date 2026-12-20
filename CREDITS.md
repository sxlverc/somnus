# Credits

Every recording bundled with Somnus is released under the
[Creative Commons Zero 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/) public-domain dedication.
CC0 requires no attribution; these credits are given anyway, out of respect
for the people who made the recordings.

Sources are trimmed, cross-faded into seamless loops, de-popped and brought
to a common level by `scripts/process-sounds.sh`, so the shipped files differ
substantially from the originals linked below.

| Sound | Recording | By | Source | Original |
|---|---|---|---|---|
| `campfire` | [Campfire 02](https://freesound.org/people/HECKFRICKER/sounds/729396/) | HECKFRICKER | Freesound (original) | 268s, 44.1 kHz / 16-bit / 2 ch WAV |
| `car` | [Driving in rainstorm, interior](https://freesound.org/people/AugustSandberg/sounds/335483/) | AugustSandberg | Freesound (original) | 192s, 48.0 kHz / 24-bit / 2 ch WAV |
| `crickets` | [crickets.wav](https://freesound.org/people/ES335-001/sounds/440574/) | ES335-001 | Freesound (original) | 258s, 44.1 kHz / 24-bit / 2 ch WAV |
| `fireplace` | [Aachen_Burning Fireplace Crackling Fire Sounds.wav](https://freesound.org/people/visionear/sounds/501417/) | visionear | Freesound (original) | 714s, 48.0 kHz / 24-bit / 2 ch WAV |
| `muffled_rain` | [rain drops on tent recorded from inside +big great thunder clap and roll.flac](https://freesound.org/people/kyles/sounds/452515/) | kyles | Freesound (original) | 547s, 48.0 kHz / 24-bit / 2 ch FLAC |
| `ocean` | [Rolling Ocean Waves – Long Relaxing Swells](https://freesound.org/people/bassimat/sounds/867643/) | bassimat | Freesound (original) | 300s, 48.0 kHz / 24-bit / 2 ch WAV |
| `rain` | [Steady rain on my deck](https://freesound.org/people/reg7783/sounds/723101/) | reg7783 | Freesound (original) | 482s, 48.0 kHz / 24-bit / 2 ch WAV |
| `rainforest` | [Jungle Night Ambience Southern Thailand](https://freesound.org/people/Skjor1/sounds/386474/) | Skjor1 | Freesound (original) | 292s, 48.0 kHz / 24-bit / 2 ch WAV |
| `stream` | [200620 Brook, Stream, flowing water, close, gentle, Mineral Springs Rd, Hamilton, 3pm.flac](https://freesound.org/people/TRP/sounds/567730/) | TRP | Freesound (original) | 241s, 48.0 kHz / 24-bit / 2 ch FLAC |
| `thunderstorm` | [Dry storm thunders](https://freesound.org/people/fran_marenco/sounds/796529/) | fran_marenco | Freesound (original) | 229s, 48.0 kHz / 24-bit / 2 ch WAV |
| `wind` | [young trees creaking in the wind](https://freesound.org/people/Garuda1982/sounds/624737/) | Garuda1982 | Freesound (original) | 400s, 48.0 kHz / 16-bit / 2 ch WAV |
| `wipers` | [Windscreen wipers.wav](https://freesound.org/people/lyndseymel/sounds/241369/) | lyndseymel | Freesound (original) | 41s, 44.1 kHz / 16-bit / 2 ch WAV |

## Generated sounds

Brown and pink noise are synthesised at runtime by `NoiseGenerator.kt` and
are not recordings. They have no source and no licence to honour.

## Regenerating

```sh
python3 scripts/freesound.py login        # once, interactive
python3 scripts/freesound.py fetch rain:321227 ...
./scripts/process-sounds.sh               # raw-sounds/ -> assets, then verifies
python3 scripts/make-credits.py           # this file
```

Without the originals, `scripts/remaster-assets.py` repairs and re-levels
the shipped loops in place, from a pinned revision so it is safe to re-run.
Either way, `python3 scripts/verify-sounds.py` is the check that the result
is fit to ship; CI runs it on every change.
