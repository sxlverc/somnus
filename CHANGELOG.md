# Changelog

What changed in each release, written for the person using the app rather
than the person who wrote it. These notes become the GitHub release body and
the text shown in Somnus's own update prompt, so they describe what is
different to use, not what the diff touched.

Keep the newest version at the top, as `## [x.y.z]`. The release workflow
takes everything between that heading and the next one.

## [0.7.0]

- **Four new sounds.** Train: a closed compartment on an almost empty
  intercity, rolling at a steady speed. Airplane: the cabin of a jet in level
  flight, the low roar a lot of people sleep best to. Fan: an electric fan,
  wide and even, with far less whine than most fans have. Waterfall: a large
  forest waterfall, a fuller, heavier rush than the stream. Like every other
  sound they have no clicks or pops, loop without a seam, and start as loud
  as everything else.
- **The train and the airplane are places, like the car.** Switch one on and
  the rest of your mix is heard from inside it, muffled a little, and more as
  you turn it up.
- **Saved mixes remember where you are.** With beta on, saving a mix also
  saves how closed in, how far away and how large a room it was, and loading
  it puts all of that back, so a cabin in a storm comes back as a cabin in a
  storm. A mix shows "with where you are" under its name when it carries
  these. Mixes saved before, or with beta off, load just as they always did.

## [0.6.0]

- **New rain, because the old one popped.** Something dripped onto the
  microphone every nine seconds while that recording was made, about 20 dB
  above the rain itself, which in a loop played all night came to some four
  hundred pops an hour in the one sound meant to be featureless. Rain is now
  a recording of heavy rain on a plastic roof, by richwise, which has none:
  no pops, and none of the sharp isolated drops the old one was full of. It
  is denser and a little brighter, and it is the steadiest thing to fall
  asleep to that this app has shipped.
- **Four new noises.** Deep brown (almost all rumble, best on headphones),
  green (a soft, full hush with no hiss), grey (tilted so no part of it
  stands out to the ear) and white (the classic fan). Like brown and pink
  they are generated on the phone, so they never loop and never click, and
  they start as loud as everything else.
- **No clicks.** Every sound was combed for sharp clicks: single treble
  spikes you would never notice in the daytime but would in a dark, quiet
  room. Each one was softened into the sound around it. The stream, the
  wipers, the wind and the storm had the most. The loops no longer tick at
  the moment they start over, either.
- **A softer campfire, fireplace and muffled rain.** All three are new
  recordings. The campfire is a small fire in a forest at night, with
  crickets and wind in the leaves. The fireplace is a closed wood-burning
  stove, darker and gentler than the open hearth it replaces. Muffled rain is
  a summer night's rain heard through a window, in place of rain on a tent.
  The fires still crackle, since that is what a fire is, but far less sharply.
- **The car no longer drops out.** Once a loop, about every 48 seconds, the
  rain on the windscreen vanished for two seconds and came back while the
  engine carried on. That stretch has been repaired.
- **Every sound starts out about as loud as every other.** They used to be up
  to 20 dB apart, so the same slider position meant something different for
  every sound: the campfire was barely there even at full volume, while the
  crickets were loud at a third. They now sit within half a decibel of each
  other at their starting positions, and every slider has room in both
  directions.
- The campfire's loudest cracks and the storm's biggest claps have been
  brought in, so they can be heard without being the thing that wakes you.
  The rain under the thunder no longer drops away when it thunders.
- Your saved mixes still sound the way you balanced them. A sound you had
  turned up or down keeps the level you chose; a sound you had never touched
  moves to its new starting position, since the old one was the problem.

- **Beta, if you want it.** A switch in Settings hands you the unfinished
  things: pre-release versions from the update check, and any feature still
  being worked on. Leave it off and nothing changes - Somnus stays on stable
  releases and shows only finished features. Settings names what is in beta
  at any moment rather than asking you to accept an unknown amount of risk,
  and it can be turned off again as easily as on.
- **Where you are listening from, in beta.** Somnus could already make a mix
  sound as though you were hearing it from inside a car, but only by switching
  the car on, which also meant hearing the engine. Three controls now colour
  the whole mix, whatever happens to be in it. **Closed in** muffles
  everything the way a windscreen does. **Distance** moves the mix to the
  other side of the room: quieter, duller and narrower between the ears,
  which is what distance sounds like, rather than simply turned down.
  **Room** adds the reflections of a larger space.
- Those three are remembered from one night to the next, and they belong to
  you rather than to a mix, so switching every sound off and starting again
  does not put you back outside. They are in beta because their amounts were
  worked out on paper rather than by ear.
- **The room can be heard now.** Its reflections were sitting 22 dB under
  everything else, so the only audible thing the control did was make the mix
  quieter as you asked for a bigger space. It now adds a room at a level you
  can hear, and the loudness stays where you put it across the whole slider.
- Settings said update checks happen once a day. They have happened at most
  twice a day since 0.4.0, and now the description says so.
- Nudging a sound's volume while the sleep timer was fading out no longer
  snaps that sound back to full volume.
- An update check could previously run before Somnus had finished reading
  your settings, so a check you had switched off could still reach the
  network once, in the first moments after opening the app. It now waits for
  the setting before deciding.

## [0.5.0]

- **Checking for updates by hand now offers the update.** Previously it told
  you a newer version existed and left you to find it yourself.
- **The recordings are credited before the author**, which is the right way
  round.
- Release notes are written for each version rather than assembled from
  commit titles, so this list is about the app rather than its plumbing.

## [0.4.0]

- Somnus now credits its author as well as the twelve people whose
  recordings it is built from, with a link to the source.
- Update checking is steadier. Somnus looks twice a day rather than once,
  and a check made while you are offline no longer counts as a check, so a
  new version is not missed because the Wi-Fi was down at the wrong moment.
- Checking by hand in Settings now tells you if it could not reach GitHub,
  instead of reporting that you are up to date.

## [0.3.0]

- **Settings.** A short screen for the handful of things worth choosing.
- **Four accent colours** — ember, lavender, moss and slate. All are matched
  to the same brightness, so changing the colour never makes the app
  brighter in a dark room. Ember is the warmest and the easiest on the eyes
  before sleep.
- **The fade-in is yours to set**, anywhere from instant to twenty seconds.
- **Credits** for every recording, with a tap to open its source.
- **Update checking can be switched off**, which stops Somnus using the
  network at all.

## [0.2.0]

- **Somnus can update itself.** It offers a new version at most once a day,
  shows the download progress, and leaves the install to Android.
- **A Quick Settings tile and a home-screen shortcut** that start the last
  mix without opening the app.
- **Sound rises gently** when playback starts instead of arriving at full
  volume.
- **Playback stops when headphones are unplugged**, rather than switching to
  the speaker.
- **The volume sliders feel right.** They follow the ear rather than the
  numbers, so quiet settings are adjustable instead of crammed into the
  bottom of the travel.

## [0.1.0]

First release.

- Twelve recordings and two generated noises, mixable in any combination,
  each with its own volume.
- Presets, and your own mixes saved by name.
- A sleep timer that fades out gently over the last minutes rather than
  cutting off.
- Plays all night with the screen off, with lock-screen controls.
- Works entirely offline. No accounts, no ads, no tracking.
