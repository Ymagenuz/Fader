# Fader

Smooth, continuous volume control and an equalizer for Android, with settings for each audio
output: Bluetooth earphones, wired headphones, USB audio, the phone speaker.

Bluetooth earphones only understand a fixed number of volume steps, and the gap between two
steps is often too big: one is a little too quiet, the next a little too loud. Fader adds a
second volume control that can rest anywhere in between.

## How it works

- The **system volume** keeps setting the loudest level. Fader does not replace it and does
  not intercept the phone's volume buttons.
- The **fader** turns the sound down from there, on the phone, before it reaches the output.
  It uses Android's `DynamicsProcessing` audio effect on the output mix (audio session 0), so
  it applies to media from every app.
- Gain and equalizer changes are ramped on their own thread in 10 ms ticks rather than applied
  in one jump.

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

The **equalizer** has ten bands an octave apart, from 31 Hz to 16 kHz, each from −12 to +12 dB.
Between the bands the response follows a smooth curve through their settings that never
overshoots them. Boosts are taken out of the headroom: when a band is raised, everything is
lowered by the highest band's boost, so the loudest part of the spectrum plays at the fader's
level and nothing clips. On the audio effect the curve is applied in 30 bands a third of an
octave wide, from 20 Hz to 20 kHz, ahead of the fader's gain. While the equalizer is on, the
effect works on blocks of 2048 samples, about 21 Hz per frequency bin, so that the lowest bands
can be told apart. With it off, the fader alone needs no such resolution, and the effect works
on the default 512-sample blocks, which delay the sound a quarter as much.

Every output keeps its own fader level and equalizer. When the sound moves to another output,
Fader switches to what was last used there at once, without a glide, so earphones that were
turned down never start with a loud moment. The equalizer is the exception: its curve is kept,
but it comes back off, to be switched on by hand, since it delays the sound most (see
Limitations). An output Fader has not seen before starts at 100% with the equalizer off, and
Fader leaves it untouched: the audio effect joins an output's path only once its settings
change something, and then stays until the sound moves elsewhere or Fader is switched off.
Adding or removing the effect shifts the sound by its delay, which would be heard as a gap or a
skip mid-song. Switching the equalizer on or off changes the delay the same way, and while
Android reconfigures the effect it passes the sound at full level for a moment. Fader silences the
output for that moment, so expect 0.1 to 0.2 seconds of silence then: the curve glides in after the
change and out before it.

## Features

- Vertical fader with a dB scale, a percent readout and ± buttons for half-percent moves
- System volume slider on the same screen
- Ten-band equalizer with presets (Flat, Bass boost and cut, Treble boost and cut, Vocal,
  Loudness), drawn as its response curve; drag a band's point up or down
- Settings kept per output: each pair of Bluetooth earphones, each USB audio device, wired
  headphones and the phone speaker. The status line names the output in use.
- A small fader panel that slides in over whatever app you are using, so you can change the
  level without leaving it. Open it from the Fader tile in Quick Settings or by tapping Fader's
  notification; tap outside it or go back to close it. Add the tile from Fader's settings
  (Android 13+) or from the Quick Settings edit screen. The tile also shows the current dB.
- Keeps working with the app closed, through a foreground service. Its notification's buttons
  open no screen, so the app in front keeps playing, and while Fader is on it comes straight back
  if swiped away. Fader's settings offer three styles:
  - **Super Island** (called Live Update on phones other than Xiaomi's; Android 16 and later, the
    default): pinned at the top of the notification shade, with the volume in the status bar
    (HyperOS's Super Island). Its headline is where the sound plays and how loud, put as the
    system volume step that would sound the same: "WF-1000XM6   ♪ 25.1" for system volume 40 with
    the fader at 70% on Bluetooth earphones, where Fader's own percentage on its own was easily
    taken for the volume. It is worked out from the phone's volume curve for the output in use;
    for headphones that set their own volume (absolute volume) it is an estimate. The line below
    shows what it comes from, "Fader 70%  ·  sysvol 40/150". Under them are a bar that works like
    a health bar (the whole bar, gray, is the system volume, the loudest the fader can make it;
    the amber is the fader's percentage of it) and two buttons, ━ and ✚, to move the fader 5%.
    Turn Fader off from its tile or its screen. Where Live Updates are turned off for Fader it
    falls back to the standard notification, and the settings say so and lead to where they are
    turned back on.
  - **Standard notification** (the only one before Android 16): sorted with the others by time,
    with a single line instead, where it plays, the system volume and the fader ("Phone speaker
    · 30/150 · 100%"), over a bar to tap, without being expanded: each tenth of the bar sets the
    fader to that share of its travel, and − and + move it 5%; expanded, it also has Turn Fader
    off.
  - **No notification**, for those who use the tile. Android has a running app keep a
    notification, so Fader posts one in a category of its own, "Running without a notification",
    and the settings lead to where it is turned off. Fader keeps running without it, and from
    Android 13 Android lists it among the active apps in Quick Settings. Swiped away, it also
    stays away until Fader next starts. Fader then does not ask for the notification permission.
- Starts again after a reboot or an app update if it was on
- Updates itself from this repository's GitHub releases. It checks once a day when you open
  it; a dot on the settings (gear) button means a new version is out, and the settings sheet
  has the Update button. Android asks before installing, and refuses an update that is not signed
  with the same key as the installed app.
- Portrait and landscape layouts; sideways, the fader takes the full height beside the other controls
- Light and dark themes

## Requirements

- Android 9 (API 28) or newer
- A phone that provides the `DynamicsProcessing` effect. Without it Fader falls back to the
  `Equalizer` effect, which is coarse, only reaches about −15 dB, is not guaranteed flat and
  follows the equalizer curve only roughly.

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

The app asks for the notification permission when you first switch it on, unless its
notification is set to none. Its other
permissions are `MODIFY_AUDIO_SETTINGS` for the audio effect, the foreground service
permissions, `POST_PROMOTED_NOTIFICATIONS` to pin its notification as a Live Update,
`RECEIVE_BOOT_COMPLETED` to start again after a reboot, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` to
ask for an exemption from battery saving, and `INTERNET` and `REQUEST_INSTALL_PACKAGES` for
updates. The update check asks GitHub's API for this
repository's latest release and sends nothing else. The first update has you allow Fader to
install apps, on Android's own settings page.

## Measured accuracy

On the test setup, with −20 dBFS test tones, the level the phone hands to the Bluetooth output
follows the fader's scale within 0.1 dB at 11 frequencies from 40 Hz to 20 kHz and at fader
positions from 100% down to 3% (0 dB to −61 dB). At 0% the output drops to its noise floor.

The equalizer, at 19 frequencies from 31 Hz to 16 kHz (the band centres and halfway between):

- a flat curve leaves the level unchanged within 0.1 dB
- one band raised or lowered by 6 dB, and the Bass boost preset, follow the curve within 0.5 dB
- a curve that alternates +6 and −6 dB from band to band, steeper than any preset, follows it
  within 1 dB from 250 Hz up. Below that the blocks are too short to resolve it: the dips and
  peaks come out up to 5 dB shallower at 44 and 63 Hz.

These are signal levels read from the phone's audio server, not acoustic measurements at the
earphones.

Getting there took two workarounds. `DynamicsProcessing` comes in two variants, and on this
phone the one that favours time resolution ignored every equalizer band from the sixth on;
with some of its stages left unused it was also neither flat nor accurate, its input gain
cutting bass by twice the requested decibels. Fader therefore uses the variant that favours
frequency resolution, the only one Android's own code implements, declares every stage in use,
sets each one neutral, applies the gain on the limiter's post gain and, while the equalizer is
on, asks for 2048-sample blocks instead of the default 512, which could not separate the 31 and
63 Hz bands. The reasoning is in [GainEffect.kt](app/src/main/java/app/fader/audio/GainEffect.kt).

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

`tools/eq-sweep.sh` checks the equalizer the same way: at the band centres and halfway between
them, it applies a flat curve, a single band raised and lowered, the bass boost and a zigzag, and
prints how far each reading is from the curve the app computes. It takes about 10 seconds per
frequency and leaves the Bluetooth output's equalizer off and flat.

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
- **It delays the sound** on outputs where its effect is in use: by about 11 ms with the fader
  alone (512-sample blocks) and about 45 ms with the equalizer on (2048-sample blocks). Video
  players do not know about it, so the sound runs that much behind the picture, below the lag
  that is usually noticed. An output left at 100% with the equalizer off has no delay at all.
- **Battery saving can freeze it.** HyperOS freezes apps in the background even while they run a
  foreground service, and drops the changes they miss. Fader then does not notice that the sound
  moved to another output: the notification goes stale and the new output plays without its own
  level until Fader is woken by a tap on the notification, by Quick Settings or by opening it.
  To prevent that, tap Allow next to Keep up in the background in Fader's settings and choose
  No restrictions. Until then, a dot on the settings button is a reminder.
- **One app at a time.** If another app takes control of `DynamicsProcessing` on the output
  mix, such as a system-wide equaliser, Fader's trim stops. Fader checks every few seconds
  and tries to re-attach.
- **The headphone jack is one output.** It cannot tell one pair of wired headphones from another,
  so they all share one set of settings. Bluetooth devices are told apart by name.
- **The panel from the notification can pause videos.** It opens as a screen of its own, and
  some video apps pause when another screen comes over them while they play on the phone's
  speaker (Douyin does; on headphones it plays on). The tile's panel and the notification's
  buttons and level bar leave the app playing.
- **Media playback only.** Phone calls have not been tested.
- **Updates come from GitHub.** Where GitHub is slow or blocked, checking and downloading fail;
  the rest of the app works as before.

## Project layout

| Path | Contents |
|---|---|
| `app/src/main/java/app/fader/audio/` | Gain effect, ramping engine, the fader's scale and the equalizer curve |
| `app/src/main/java/app/fader/FaderController.kt` | State, output detection, system volume |
| `app/src/main/java/app/fader/Output.kt`, `DeviceSettings.kt` | Outputs and the settings kept for each |
| `app/src/main/java/app/fader/BackgroundLimits.kt` | The phone's battery limits on Fader, and asking to lift them |
| `app/src/main/java/app/fader/PanelActivity.kt`, `PanelDialog.kt` | The panel over other apps, from the notification and from the tile |
| `app/src/main/java/app/fader/service/` | Foreground service, Quick Settings tile and boot receiver |
| `app/src/main/java/app/fader/update/` | Updates from GitHub releases |
| `app/src/main/java/app/fader/ui/` | Compose screens (main, equalizer and panel), fader control and theme |
| `app/src/debug/` | Test tone, effect probe and adb receiver (debug builds only) |
| `tools/band-sweep.sh`, `tools/eq-sweep.sh` | On-device accuracy checks of the fader and the equalizer |
