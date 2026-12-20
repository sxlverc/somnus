# Credits

Every recording bundled with Somnus is released under the
[Creative Commons Zero 1.0 Universal](https://creativecommons.org/publicdomain/zero/1.0/) public-domain dedication.
CC0 requires no attribution; these credits are given anyway, out of respect
for the people who made the recordings.

Sources are trimmed, cross-faded into seamless loops and brought to a common
level by `scripts/process-sounds.sh`, so the shipped files differ
substantially from the originals linked below.

| Sound | Recording | By | Source | Original |
|---|---|---|---|---|
| `airplane` | [Airliner, Jet, Interior Ambience, Idle in flight](https://freesound.org/people/Kinoton/sounds/438972/) | Kinoton | Freesound (original) | 300s, 48.0 kHz / 16-bit / 2 ch WAV |
| `campfire` | [campfire in a forest at night.wav](https://freesound.org/people/Duophonic/sounds/248303/) | Duophonic | Freesound (original) | 141s, 96.0 kHz / 32-bit / 2 ch WAV |
| `car` | [Driving in rainstorm, interior](https://freesound.org/people/AugustSandberg/sounds/335483/) | AugustSandberg | Freesound (original) | 192s, 48.0 kHz / 24-bit / 2 ch WAV |
| `crickets` | [crickets.wav](https://freesound.org/people/ES335-001/sounds/440574/) | ES335-001 | Freesound (original) | 258s, 44.1 kHz / 24-bit / 2 ch WAV |
| `fan` | [VentilatorRT.wav](https://freesound.org/people/peqdavid5/sounds/478643/) | peqdavid5 | Freesound (original) | 180s, 48.0 kHz / 24-bit / 2 ch WAV |
| `fireplace` | [Wood Burning Stove](https://freesound.org/people/richwise/sounds/455132/) | richwise | Freesound (original) | 182s, 48.0 kHz / 32-bit / 2 ch WAV |
| `muffled_rain` | [Rainy Night in Summer](https://freesound.org/people/bobgon55/sounds/398626/) | bobgon55 | Freesound (original) | 633s, 44.1 kHz / 16-bit / 2 ch FLAC |
| `ocean` | [Rolling Ocean Waves – Long Relaxing Swells](https://freesound.org/people/bassimat/sounds/867643/) | bassimat | Freesound (original) | 300s, 48.0 kHz / 24-bit / 2 ch WAV |
| `rain` | [Heavy Rain On Plastic Roof](https://freesound.org/people/richwise/sounds/414375/) | richwise | Freesound (original) | 593s, 48.0 kHz / 2 ch MP3 |
| `rainforest` | [Jungle Night Ambience Southern Thailand](https://freesound.org/people/Skjor1/sounds/386474/) | Skjor1 | Freesound (original) | 292s, 48.0 kHz / 24-bit / 2 ch WAV |
| `stream` | [200620 Brook, Stream, flowing water, close, gentle, Mineral Springs Rd, Hamilton, 3pm.flac](https://freesound.org/people/TRP/sounds/567730/) | TRP | Freesound (original) | 241s, 48.0 kHz / 24-bit / 2 ch FLAC |
| `thunderstorm` | [Dry storm thunders](https://freesound.org/people/fran_marenco/sounds/796529/) | fran_marenco | Freesound (original) | 229s, 48.0 kHz / 24-bit / 2 ch WAV |
| `train` | [Atmo Intercity](https://freesound.org/people/So0N/sounds/536899/) | So0N | Freesound (original) | 464s, 96.0 kHz / 32-bit / 2 ch WAV |
| `waterfall` | [Waterfall in a Forest Ambience](https://freesound.org/people/rainostr/sounds/547707/) | rainostr | Freesound (original) | 1816s, 48.0 kHz / 16-bit / 2 ch WAV |
| `wind` | [young trees creaking in the wind](https://freesound.org/people/Garuda1982/sounds/624737/) | Garuda1982 | Freesound (original) | 400s, 48.0 kHz / 16-bit / 2 ch WAV |
| `wipers` | [Windscreen wipers.wav](https://freesound.org/people/lyndseymel/sounds/241369/) | lyndseymel | Freesound (original) | 41s, 44.1 kHz / 16-bit / 2 ch WAV |

## Generated sounds

The six noises (brown, pink, deep brown, green, grey and white) are
synthesised at runtime by `NoiseGenerator.kt` and are not recordings. They have no source and no licence to honour.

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
