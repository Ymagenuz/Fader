# Fader

Smooth, continuous volume control for Bluetooth earphones on Android.

Bluetooth earphones only understand a fixed number of volume steps, and the gap between two
steps is often too big: one is a little too quiet, the next a little too loud. Fader adds a
second volume control that can rest anywhere in between.

## How it works

- The **system volume** keeps setting the loudest level. Fader does not replace it and does
  not intercept the phone's volume buttons.
- The **fader** turns the sound down from there, on the phone, before it is sent to the
  earphones. It uses Android's `DynamicsProcessing` audio effect on the output mix (audio
  session 0), so it applies to media from every app.
- Gain changes are ramped on their own thread in 10 ms ticks rather than applied in one jump.

The fader's scale is `gain = 40 · log10(position)` dB, which feels roughly even to the ear:

| Fader | Gain |
|---|---|
| 100% | 0 dB (no change) |
| 75% | −5 dB |
| 50% | −12 dB |
| 25% | −24 dB |
| 10% | −40 dB |
| 0% | silent |

Typical use: set the system volume to the loudest you would want, then ride the fader.

## Features

- Vertical fader with a dB scale, a percent readout and ± buttons for half-percent moves
- System volume slider on the same screen
- **Bluetooth only** (on by default): the phone speaker and wired headphones are left untouched,
  and the trim engages when Bluetooth earphones connect
- A small fader panel that slides in over whatever app you are using, so you can change the
  level without leaving it. Open it from the Fader tile in Quick Settings or by tapping Fader's
  notification; tap outside it or go back to close it. Add the tile from Fader's settings
  (Android 13+) or from the Quick Settings edit screen. The tile also shows the current dB.
- Keeps working with the app closed, through a foreground service whose notification has
  Quieter, Louder and Turn off actions. The notification stays while Fader is on: swiped
  away, it comes straight back.
- Starts again after a reboot or an app update if it was on
- Updates itself from this repository's GitHub releases. It checks once a day when you open
  it; a dot on the settings button means a new version is out, and the settings sheet has the
  Update button. Android asks before installing, and refuses an update that is not signed
  with the same key as the installed app.
- Portrait and landscape layouts; sideways, the fader takes the full height beside the other controls
- Light and dark themes

## Requirements

- Android 9 (API 28) or newer
- A phone that provides the `DynamicsProcessing` effect. Without it Fader falls back to the
  `Equalizer` effect, which is coarse, only reaches about −15 dB and is not guaranteed flat.

Tested on one setup only: a Xiaomi 17 (HyperOS 4, Android 17) with Sony WH-1000XM4 headphones
over A2DP.

## Install

Download the APK from the [latest release](https://github.com/Ymagenuz/Fader/releases/latest)
and open it on the phone. Android first asks you to allow installs from the app you opened it
with. Later versions come through Fader's own Update button.

## Build and install

You need JDK 17 or newer and the Android SDK with Platform 37.2 and Build-Tools 37.0.0. Point
`ANDROID_HOME` at the SDK, or put `sdk.dir=...` in `local.properties`. The Gradle wrapper
downloads Gradle itself.

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows use `gradlew.bat` in place of `./gradlew`.

### Release build

Release builds are signed with a key kept outside the repository. Create it once, with the
`keytool` that comes with the JDK; it asks for a password:

```sh
keytool -genkeypair -v -keystore /path/to/fader-release.jks -alias fader \
    -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Fader"
```

Then tell Gradle where it is, in `gradle.properties` in the Gradle user home (`~/.gradle`, or
wherever `GRADLE_USER_HOME` points), not in the project:

```properties
fader.storeFile=/path/to/fader-release.jks
fader.storePassword=your keystore password
```

`./gradlew :app:assembleRelease` then writes the signed APK to
`app/build/outputs/apk/release/app-release.apk`. Back up the keystore and its password: every
later update has to be signed with the same key. A release build cannot be installed over a
debug build, since the two are signed with different keys; uninstall the debug build first.

To publish a version, raise `versionCode` and `versionName` in `app/build.gradle.kts`, build the
release, and create a GitHub release tagged `v` and the version name (for example `v1.1`) with
the APK attached. Installed copies find it the next time they check.

The app asks for the notification permission when you first switch it on. Its other
permissions are `MODIFY_AUDIO_SETTINGS` for the audio effect, the foreground service
permissions, `RECEIVE_BOOT_COMPLETED` to start again after a reboot, and `INTERNET` and
`REQUEST_INSTALL_PACKAGES` for updates. The update check asks GitHub's API for this
repository's latest release and sends nothing else. The first update has you allow Fader to
install apps, on Android's own settings page.

## Measured accuracy

On the test setup, the level the phone hands to the Bluetooth output follows the scale within
0.1 dB:

- at 13 tone frequencies from 40 Hz to 22 kHz
- at fader positions from 100% down to 3% (0 dB to −61 dB)
- for loud and quiet signals alike (−3 dBFS and −40 dBFS tones, checked at 40 Hz, 1 kHz and
  10 kHz)

At 0% the output drops to its noise floor. These are signal levels read from the phone's audio
server, not acoustic measurements at the earphones.

Getting there took a workaround. With some of its stages left unused, `DynamicsProcessing` on
this phone was neither flat nor accurate: its input gain cut bass by twice the requested
decibels and left treble untouched. Fader therefore declares every stage in use, sets each one
neutral, and applies the gain on the limiter's post gain. The reasoning is in
[GainEffect.kt](app/src/main/java/app/fader/audio/GainEffect.kt).

## Testing on your own device

Phone makers modify audio effects, so it is worth checking a new device. With the debug build
installed, the phone on adb and audio playing to Bluetooth:

```sh
tools/band-sweep.sh                 # default set of frequencies
tools/band-sweep.sh 100 1000 10000  # or your own
```

The script plays a quiet test tone, moves the fader through its range at each frequency and
prints how far each reading is from the scale. It refuses to start, and stops, if media is not
routed to Bluetooth. It needs bash (Git Bash works on Windows) and takes about 20 seconds per
frequency.

The debug build can also be driven directly:

```sh
adb shell am broadcast -n app.fader/.debug.DebugReceiver \
    --ez enabled true --ef position 0.5 --es tone on --ef toneDb -30 --ef toneHz 1000
```

See [DebugReceiver.kt](app/src/debug/java/app/fader/debug/DebugReceiver.kt) for all options and
[Probe.kt](app/src/debug/java/app/fader/debug/Probe.kt) for measuring a single
`DynamicsProcessing` configuration on its own.

## Limitations

- **Low-latency audio may bypass it.** Apps that play through a phone's fast output path (some
  games and instrument apps) may not pass through the output-mix effect.
- **The trim lives in the app's process.** If the system kills the app, the volume returns to
  the system level until the service restarts.
- **The cut is digital.** A very low fader setting under a high system volume uses less of the
  Bluetooth codec's resolution. Keep the system volume near the loudest you want and the fader
  in its upper range.
- **One app at a time.** If another app takes control of `DynamicsProcessing` on the output
  mix, such as a system-wide equaliser, Fader's trim stops. Fader checks every few seconds
  and tries to re-attach.
- **Media playback only.** Phone calls have not been tested.
- **Updates come from GitHub.** Where GitHub is slow or blocked, checking and downloading fail;
  the rest of the app works as before.

## Project layout

| Path | Contents |
|---|---|
| `app/src/main/java/app/fader/audio/` | Gain effect, ramping engine and the fader's scale |
| `app/src/main/java/app/fader/FaderController.kt` | State, audio route detection, system volume |
| `app/src/main/java/app/fader/PanelActivity.kt` | The panel over other apps |
| `app/src/main/java/app/fader/service/` | Foreground service, Quick Settings tile and boot receiver |
| `app/src/main/java/app/fader/update/` | Updates from GitHub releases |
| `app/src/main/java/app/fader/ui/` | Compose screens (main and panel), fader control and theme |
| `app/src/debug/` | Test tone, effect probe and adb receiver (debug builds only) |
| `tools/band-sweep.sh` | On-device accuracy check |
