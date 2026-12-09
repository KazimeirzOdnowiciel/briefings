# Briefing for Android

Native Kotlin/Jetpack Compose reader for the daily briefing, built for the OnePlus Open (folded and unfolded).
It only reads the published data: `feed.json` and `editions/<date>.json` from the site. Never a second source.

**Install:** download the newest `briefing-*.apk` from
[Releases](https://github.com/KazimeirzOdnowiciel/briefings/releases/latest) and allow installs from your browser.
After that the app updates itself: an **UPDATE** pill appears when a newer release exists.

## Features

- **Today** (broadsheet design since 0.46): a nameplate and dateline, the lead story under a full-width photo,
  the market tape as a strip of figures, *In short / What changed / Following* as numbered briefs, then an
  **index of sections**: each entry has its lead headline, the second headline, a thumbnail and one pip per story read.
  Coming up, Sport (results column) and the long read (reversed out) follow.
- **A category**: a large section title over a rule with the section's colour, a strip of section names, then a **deck
  of story pages** you swipe through: photo, headline, serif summary, *why it matters* as a pull quote, and
  *Read here* / *Original*. Sport categories are results columns (scores as numerals, scorers, kick-off times).
- **Type**: Fraunces (variable, `res/font/fraunces.ttf`) for headlines and reading text, Inter (`res/font/inter.ttf`)
  for the interface; both OFL. `Display`, `Serif` and `Sans` in `Theme.kt`.
- In-app reader for extracted article text (serif, adjustable size), with prev/next, Save and Share
- Read tracking per story; unseen editions are marked in the date strip
- Unfolded (OnePlus Open): four-column Today, masthead and catch-up side by side, and two story cards visible at once
- Offline: every edition is cached as raw JSON, and search covers all of them. Saved stories, light/dark theme, pull-to-refresh
- Home-screen widget (Glance, broadsheet since 0.48): nameplate and date, the lead headline, an index of sections, and on a tall widget the next kick-offs from Tonight. Screenshotted with the rest (`widget-*.png`, via `GlanceRemoteViews`). Glance keeps only ten children per Row or Column and silently drops the rest, so build it from blocks
- 08:45 new-edition notification, sport channel for upsets and overtime
- Deep links `briefing://edition/YYYY-MM-DD`; in-app updates from GitHub releases

## Build

Toolchain on the build PC: JDK 21, Android SDK 35 (build-tools 35.0.0) and Gradle 8.10.2. There is no wrapper in the project.

```bash
cd android
export JAVA_HOME="C:/Program Files/Android/openjdk/jdk-21.0.8"
export ANDROID_HOME="$LOCALAPPDATA/Android/Sdk"
"$LOCALAPPDATA/hermes/tools/gradle-8.10.2/bin/gradle.bat" --no-daemon assembleRelease
# -> app/build/outputs/apk/release/app-release.apk
```

**Signing:** the release key is `briefing-release.jks` (alias `briefing`) with its password in `.briefing_keystore_pass`,
both in `~/.briefing/`. They are never committed, and `*.jks` is git-ignored. Without them the release build is
unsigned, so a fresh checkout still compiles. **Back the keystore up**: every release must be signed with
the same key, or Android refuses the update and the app has to be uninstalled first.

## Screenshots without a device

`gradle testDebugUnitTest --tests "*Screenshots*"` renders Today and several category screens with a real
edition (`app/src/test/resources/edition.json`), dark and light, phone and unfolded, to `app/build/screenshots/`.
It uses Roborazzi and Robolectric on the JVM.

## Release

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`, then build as above.
2. `python pipeline/release_app.py "what changed"` checks that the APK's version matches and that it is signed
   with the release key, then creates the `app-v<version>` release with `briefing-<version>.apk` attached.
3. Phones on an older version see the UPDATE pill on next launch.

## Data contract

See the main [README](../README.md#data-contract). The app shows the audio chip only when `audio` is set; since
2026-11-17 it is always `null`.

Source history before 0.38 lived outside git (built by the Hermes agent). Hermes's notes on the
toolchain traps, Glance and fold layout are in `%LOCALAPPDATA%\hermes\skills\software-development\briefing-android-app\`.
