# Somnus

Ambient sleep sounds for Android. Offline, no accounts, no tracking, no network
permission.

## Requirements

- JDK 21 (`/usr/lib/jvm/java-21-openjdk`). Pinned in `gradle.properties`
  because AGP 9.5 needs JDK 17+ and Gradle 9.9 does not support JDK 27.
- Android SDK at `~/Android/Sdk` with `platforms;android-37.1` and
  `build-tools;36.0.0`.

## Toolchain

Versions were resolved from Google Maven / Maven Central on 2026-12-14 and are
pinned in `gradle/libs.versions.toml`.

| | |
|---|---|
| AGP | 9.5.3 |
| Gradle | 9.9.4 (wrapper, SHA-256 pinned) |
| Kotlin | 2.5.0 |
| Compose BOM | 2026.12.00 |
| Media3 | 1.11.1 |
| compileSdk | 37.1 (`compileSdk = 37` + `compileSdkMinor = 1`) |
| targetSdk | 36 |
| minSdk | 26 |

Two non-obvious build details:

- The `org.jetbrains.kotlin.android` plugin is **not** applied. AGP 9 has
  built-in Kotlin support. KGP is aligned to 2.5.0 by the Compose compiler
  plugin, which overrides AGP's 2.2.10 default.
- `compileSdkMinor = 1` is required. Compose 1.13 refuses to compile against
  android-37.0, and plain `compileSdk = 37` resolves to exactly that. The
  property is `compileSdkMinor`, not `compileSdkMinorApiLevel`.

## Dev loop

The phone connects over wireless debugging. After a phone reboot the port
changes, but mDNS rediscovers it:

```fish
adb mdns services          # find the device
adb devices -l             # confirm it is connected
```

Build, install, look at the result:

```fish
./gradlew installDebug
adb shell am start -W -n dev.somnus.app/.MainActivity
adb exec-out screencap -p > /tmp/screen.png
adb logcat -d --pid=(adb shell pidof dev.somnus.app | string trim)
```

Mirror the phone while developing:

```fish
scrcpy
```

## Privacy

No accounts, no ads, no analytics, no tracking. Playback is entirely offline:
every sound is either a bundled asset or generated on the device, and nothing
is contacted to make sound. With the phone in flight mode the app behaves
exactly as it does online.

`INTERNET` exists for one thing only, the update check in
`dev.somnus.app.update`. It runs when the app is opened, at most twice a day,
never from a background service and never during playback. It is an
unauthenticated GET of this repository's public release list, with a generic
User-Agent; nothing about the device, the saved mixes or the user is sent.

The beta switch changes which of two public endpoints is asked - the single
latest release, or the release list - and nothing else. It does not change
what is sent, which is nothing either way.

The check can be turned off in Settings. That setting gates the request
itself, not just the dialog, so with it off the app makes no network calls at
all and behaves exactly as it did before `INTERNET` was added.

`REQUEST_INSTALL_PACKAGES` lets the app hand a downloaded APK to Android's
installer. Somnus never installs anything itself and never updates silently:
it asks first, and the final confirmation is the system's own dialog.

Media3 contributes `ACCESS_NETWORK_STATE` for streaming support this app does
not use, so it is stripped in `AndroidManifest.xml` via `tools:node="remove"`.

Verify after any dependency change:

```fish
apkanalyzer manifest permissions app/build/outputs/apk/debug/app-debug.apk
```

The expected set is `INTERNET`, `REQUEST_INSTALL_PACKAGES`, `WAKE_LOCK`,
`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK` and
`POST_NOTIFICATIONS`, plus the `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
that AndroidX generates for its own runtime receivers.

## Release builds

```fish
./gradlew assembleRelease
```

Signing credentials live in `keystore.properties` at the project root, which
is gitignored and `chmod 600`. It points at the keystore itself:

    ~/.android-keystores/somnus-release.jks

**Back that file up somewhere you will still have in five years.** An Android
signing key cannot be rotated for an app that is already installed: every
future update has to be signed by the same key, so losing it means anyone
running Somnus has to uninstall and lose their saved mixes before they can
install an update. Leaking it is just as permanent, which is why neither the
keystore nor its password is in git.

Without `keystore.properties` the project still builds; the release APK is
simply unsigned. Anyone who clones the repository can work on it.

## Beta releases

Somnus has one beta switch, in Settings, and it does two things: update checks
start accepting pre-releases, and the features listed in `BetaFeature` appear
in the app. Promoting a feature is deleting its entry from that enum and
dropping the one `beta` check that reads it.

To publish a beta, tag it with a pre-release suffix:

```fish
git tag v0.7.0-beta.1
git push origin v0.7.0-beta.1
```

`versionName` has to carry the suffix too, because `release.yml` refuses to
publish a tag that disagrees with it. That equality is also what makes the
suffix the only declaration a beta needs: `release.yml` reads it and marks the
GitHub release as a pre-release itself, so nothing has to be remembered at
publish time. It matters that this is not a checkbox anybody can forget.
GitHub defines `/releases/latest` as the newest release that is *not* a
pre-release, and that endpoint is the only one a stable install ever asks, so
an unmarked beta would be offered to exactly the people who turned the switch
off - and the `versionCode` rule below means some of them could not go back.

A beta needs its own `CHANGELOG.md` section, headed with the full version
including the suffix (`## [0.7.0-beta.1]`); the release fails without one,
the same as for any other version.

**Give every published build its own `versionCode`, betas included, in
order.** Android refuses to install an APK whose `versionCode` is below the
installed one, so a beta numbered above the stable release that follows it
strands everyone who installed it: the updater offers the release, the system
installer rejects it, and the only way out is uninstalling and losing the
saved mixes. The version *names* are compared by semantic-version precedence,
so `0.7.0` correctly supersedes `0.7.0-beta.1`; nothing makes the codes behave,
so they are a convention to keep by hand.

A beta is also the only way a release reaches anyone with the switch off
early, which is the point: stable users are never offered it, and the release
list request is made only by those who asked for it.

The release build is minified and resource-shrunk with R8. Media3 uses
reflection in places, so after a dependency bump, check that the release build
still *plays* rather than only that it compiles.
