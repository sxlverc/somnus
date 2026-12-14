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

The app declares no `INTERNET` permission. Media3 contributes
`ACCESS_NETWORK_STATE`, which is stripped in `AndroidManifest.xml` via
`tools:node="remove"`. Verify after any dependency change:

```fish
apkanalyzer manifest permissions app/build/outputs/apk/debug/app-debug.apk
```

The only permission the APK should declare is `WAKE_LOCK`.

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

The release build is minified and resource-shrunk with R8. Media3 uses
reflection in places, so after a dependency bump, check that the release build
still *plays* rather than only that it compiles.
