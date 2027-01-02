# Inkdeck

![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202026.09.00-4285F4?logo=jetpackcompose&logoColor=white)
![License](https://img.shields.io/badge/license-AGPL--3.0-blue)
[![CI](https://github.com/Selwiro/inkdeck/actions/workflows/ci.yml/badge.svg)](https://github.com/Selwiro/inkdeck/actions/workflows/ci.yml)

[简体中文](README.md) · **English**

[**Website & screenshots**](https://selwiro.github.io/inkdeck/) · [**Download**](https://github.com/Selwiro/inkdeck/releases) · [Issues](https://github.com/Selwiro/inkdeck/issues)

Inkdeck is an unofficial Anki-compatible client for e-ink Android devices; not affiliated with Anki Co., Ltd.

Inkdeck is an Anki-compatible study client rebuilt for e-ink Android devices. Import an `.apkg` deck, page through decks and cards, rate cards under Anki's own scheduling, and check today's statistics; images and audio inside the package display and play inline.

The current 0.2.0 build ([test pre-release](https://github.com/Selwiro/inkdeck/releases/tag/v0.2.0)) is offline by default, without ads or analytics; optional AnkiWeb manual sync is available from Settings (you sign in and start it yourself, the password is not stored, and the host key is encrypted on this device; there is no background auto-sync). The interface is rebuilt around e-ink refresh and contrast: no animation, no ripple, fixed black-on-white, full-page redraw. Import, due queue, scheduling and statistics are delegated to rslib, the official Anki Rust backend, so intervals and due dates match the official client.

## Highlights

- **Optional AnkiWeb sync:** manual only, from Settings; passwords are never stored, host keys are encrypted; full sync asks before replacing local or remote data and makes a safety backup before downloading.
- **Local-first:** the current build does not sign in or request network access; decks, media and study records stay in app-private storage. Phase 2 will add AnkiWeb sync with an AnkiWeb account and network access.
- **Official scheduling:** import, due queue, SM-2 / FSRS and rating intervals are all handled by rslib, following the deck's own configuration; the app never rewrites your study rhythm.
- **Built for e-ink:** no animation, no ripple, no Spinner; fixed black-on-white; card flips and page changes redraw the whole page, with a manual full refresh to clear ghosting.
- **Paged, not scrolling:** decks and cards use a fixed number of rows per page, with a pager and volume-key paging; no infinite scroll.
- **Four ratings:** Again / Hard / Good / Easy, with interval labels supplied by the backend; volume down reveals the answer or rates Good, volume up rates Again.
- **Undoable study actions:** Undo the last rating, suspend or bury from the answer face (including the round-complete page); the app returns to that card's answer side and rolls back the round summary. Bury the current card or every card of its note; user-buried cards return the next day.
- **Find suspended cards again:** Cards skipped as empty or auto-suspended by the leech limit can be browsed, paged, selected across pages and restored in a batch after confirmation.
- **Search and deck options:** Long-press a deck for read-only options (GetDeckConfig: limits, steps, intervals, leech, SM-2/FSRS). The search page accepts keywords plus rslib syntax such as `deck:`, `tag:` and `is:suspended`, pages the results and opens any card in the full card viewer.
- **Formulas and audio:** Existing formula images are shown; a missing formula image falls back to monospaced source plus "Formula not rendered" (never a misleading missing-image warning). Audio auto-plays once per question/answer side (can be disabled in Settings), plays multiple clips in order, and has a 48dp replay button with a static failure notice.
- **Card media works:** images and audio inside `.apkg` are imported; images scale proportionally and audio gets a 48dp play button.
- **Export and automatic backup:** Export the current deck as `.apkg` (with study progress and media) or the whole collection as `.colpkg` (with media); a daily automatic backup keeps the newest 5 copies and shows its time and path.
- **About and licenses:** The About page shows the version, the AGPL-3.0 notice, copyable source/release addresses and the list of runtime third-party components plus licenses reserved for 0.2.
- **Three UI languages:** English / Simplified Chinese / Traditional Chinese, following the system by default and pinnable in Settings.
- **Adjustable display:** 18 / 22 / 26sp font sizes, three contrast levels, and an on-demand full refresh.

## Screenshots

Screenshots live on the `gh-pages` branch and are served by the [project site](https://selwiro.github.io/inkdeck/) and the image links below; the main branch does not store images. The 0.1.0 UI is four fixed layouts, all black-on-white with no decoration:

| Decks | Review | Card browse | Today |
|:---:|:---:|:---:|:---:|
| <img src="https://raw.githubusercontent.com/Selwiro/inkdeck/gh-pages/assets/screens/decks.webp" width="180" alt="Decks"> | <img src="https://raw.githubusercontent.com/Selwiro/inkdeck/gh-pages/assets/screens/review.webp" width="180" alt="Review"> | <img src="https://raw.githubusercontent.com/Selwiro/inkdeck/gh-pages/assets/screens/card-browse.webp" width="180" alt="Card browse"> | <img src="https://raw.githubusercontent.com/Selwiro/inkdeck/gh-pages/assets/screens/stats.webp" width="180" alt="Today"> |

- **Decks:** header "Inkdeck"; one row per deck with the deck name and New / Learning / Due counts on the left, due total on the right; a pager sits below, then the Decks / Import / Stats / Settings navigation.
- **Study:** back arrow, deck name and queue counts, with Card list at the top right; the card body fills the page; the bottom action spans the full width — Show answer on the question side, Again / Hard / Good / Easy on the answer side.
- **Card browse:** opened from the card list; the body fills the remaining height and the bottom toggles between Show answer and Back to question; image cards scale proportionally, audio cards show a 48dp play button.
- **Stats:** page 1 is a 2×2 "Today" grid (reviewed / correct / minutes / due) plus an "Upcoming" key-value block; page 2 shows card composition and the read-only scheduler.

## Features

### Import and browsing

Choose an `.apkg` in Import, or share / open it from a file manager. The file is first copied into app cache and verified, then handed to rslib for an SQLite transaction; a failed import rolls back card and deck writes.

- Supports `.apkg` packages containing `collection.anki2` / `anki21` / `anki21b`; images and audio inside the package are imported too.
- Duplicate packages are detected by content hash; importing again only fills missing cards, never duplicates them, and removes empty decks created by that import.
- Parent and child decks are flattened with indentation; each row shows New, Learning and Due counts.
- Deck and card lists use a fixed page size (6 rows at 18sp, 5/4/3 by screen height at 22/26sp); both the pager and the volume keys page through them.
- The card list shows a plain-text preview of the note's first field; tap any row for the full card. The list never holds the whole collection, so hundreds of cards do not grow memory.

### Review and rating

Tapping a deck goes straight into that deck's study queue, not through the card list first. Tap Show answer to flip the card, then rate it; rslib computes the actual interval and due date from the deck's current scheduler, and the UI only displays them.

- Four ratings: Again / Hard / Good / Easy; the interval label under each comes from the backend.
- Volume down: reveal the answer on the question side, rate Good on the answer side. Volume up: rate Again on the answer side.
- The study header shows the current deck and remaining New / Learning / Due counts; Card list is at the top right.
- A finished round shows a summary (how many cards in each rating); entering the same deck again continues the round counters.
- When a card has no content (missing cloze, empty template, etc.), the Suspend and skip action moves on instead of blocking the whole deck.
- Holding a volume key fires once; at the edges the key is consumed and does not open the system volume panel.

### Statistics

The stats screen takes one snapshot from rslib's statistics API, does not aggregate locally, and draws no charts:

- **Today:** reviewed today, correct today, minutes today, due today.
- **Upcoming:** due tomorrow, daily load.
- **Card composition:** new, learning, young, mature, suspended.
- **Scheduling:** the current deck's scheduler (SM-2 or FSRS), read-only; the app does not offer a switch.

### Display, language and refresh

Settings have two pages (volume keys and the pager switch pages) and apply immediately and persist:

| Setting | Options | Notes |
|---|---|---|
| Font size | 18 / 22 / 26sp | CSS px inside cards scales with the body size; a template cannot pin the text to a fixed small size |
| Language | System / English / 简体中文 / 繁體中文 | Changing it restarts the backend so deck language matches the UI |
| Contrast | Standard / Soft / Softer | Only the ink shade changes; paper stays pure white |
| Refresh | Refresh screen now | Flashes a solid frame to force a full redraw and clear ghosting |

The UI is fixed black-on-white; invert and colour themes were removed on 2026-11-18. Greys, shadows, gradients and colour blocks smear into noise or grey bands on e-ink, so none are used. Touch targets are at least 48dp and body text at least 18sp.

### Undo, bury and suspended cards

- **Undo:** After a rating, suspend or bury, tap Undo above the rating bar (also available on the round-complete page). `CollectionService.Undo` rolls back scheduling and review records; the UI returns to that card's answer side with the four rating buttons and decrements the matching round-summary count. With no history the control is greyed out and disabled. Rating continues to work after an undo.
- **Bury:** Bury on the answer face buries only the current card; Bury note uses `note_ids` to bury every card of the note. It uses rslib's `BURY_USER` (not suspend), immediately moves to the next card, leaves this round, returns the next day by rslib rules and can be undone.
- **Suspended cards:** Stats page 3 opens Suspended cards, listing all `queue=suspended` cards by page (deck name + plain-text first-field preview). Select across pages and restore in a batch with confirmation; restored cards re-enter the study queue, and an empty list shows an empty state.

### Export, automatic backup and About

- **Automatic backup:** Once per day when the app returns to the foreground, `CollectionService.CreateBackup` writes a no-media `.colpkg` into app-private `files/backups/`; only the newest 5 are kept. Backup page 1 shows the latest time, full path and count, with a manual Back up now button.
- **Deck `.apkg`:** Backup page 2 exports the most recently opened deck (whole collection when none is selected) with study progress, deck config and media, so due dates, intervals and media survive import into desktop Anki.
- **Whole collection `.colpkg`:** Includes media, for moving devices or importing back into desktop Anki. Exports run in the background, so you can go back and keep studying; failures are only reported on the backup page.
- **About:** The version comes from `BuildConfig` (currently `0.2.0 (3)`). It lists rslib / Anki (AGPL-3.0-or-later), AndroidX / Compose (Apache-2.0), Protocol Buffers (BSD-3-Clause), Kotlin / Coroutines (Apache-2.0), and reserved entries for JLaTeXMath (GPL-2.0-or-later) and bundled open-source fonts. Full texts live in [`docs/licenses/`](docs/licenses/THIRD_PARTY_NOTICES.md).

### Card rendering and media

Card bodies use a hand-written HTML/CSS subset renderer; there is no WebView:

- Block tags: `div` / `p` / `ul` / `ol` / `li` / `h1`–`h6` / `blockquote` / `pre` / `table` / `hr`. Inline tags: `b` / `strong` / `i` / `em` / `u` / `span` / `br` / `img` / `code`.
- Common CSS properties: `font-size`, `font-weight`, `text-align`, `border`, `padding`, `margin`, `color`, `display:none`, `list-style-type`, plus `tag` / `.class` / `#id` selectors.
- Explicitly unsupported: floats, positioning, flex/grid, percentage widths, gradients, shadows, transforms, pseudo-element layout and `@media`. `background-color` is never painted, to avoid grey bands on e-ink.
- Images render at their aspect ratio (maximum 360dp) and are decoded with longest-edge sampling, so huge photos do not exhaust low-memory devices.
- `[sound:...]` becomes a 48dp play button at its position in the card; only one player is kept at a time and it requests transient audio focus.
- Missing images or audio show “(missing image / audio: filename)” instead of silently leaving a blank.

## Download and installation

The current version is **0.2.0 (versionCode 3, pre-release)**. It passed emulator regression and signed release-build verification; on-device re-verification on the Moaan InkPad X and T040–T042 (LaTeX spike/audio on device) are still pending. Version 0.1.0 passed the first on-device acceptance round on the Moaan InkPad X and remains published. 0.2.0 downloads:

- [arm64-v8a APK](https://github.com/Selwiro/inkdeck/releases/download/v0.2.0/inkdeck-0.2.0-arm64-v8a.apk) (about 24 MB)
- [armeabi-v7a APK](https://github.com/Selwiro/inkdeck/releases/download/v0.2.0/inkdeck-0.2.0-armeabi-v7a.apk) (about 20 MB)
- [SHA256SUMS.txt](https://github.com/Selwiro/inkdeck/releases/download/v0.2.0/SHA256SUMS.txt)

See the [v0.2.0 release page](https://github.com/Selwiro/inkdeck/releases/tag/v0.2.0) for notes and checksums; the previous release is [v0.1.0](https://github.com/Selwiro/inkdeck/releases/tag/v0.1.0).

| Item | Requirement |
|---|---|
| Android | Android 8.0 (API 26) or later |
| CPU | arm64-v8a / armeabi-v7a |
| APK size | about 19–22 MB per ABI (the rslib native library is the bulk) |
| Installation | self-signed APK |

The debug build contains arm64-v8a only; release builds can be split by ABI, with armeabi-v7a for older and 32-bit e-ink devices. APKs signed with different keys cannot overwrite each other, so uninstall the old package before switching keys.

See the Developer guide below for building and installing from source.

## Data and privacy

| Item | Handling |
|---|---|
| Data storage | Deck library and `collection.media/` under the app-private `files/anki/` directory |
| Network | Only optional manual AnkiWeb sync uses `INTERNET` to reach `sync.ankiweb.net`; the app does not use the network when not logged in/triggering a sync |
| Accounts | 0.2.0 supports an optional AnkiWeb account; no other account, subscription, ads or analytics; signing out clears the local token |
| `.apkg` import | Copied, verified and parsed on the device; the temporary package is removed after import |
| Card media | Images and audio are imported with the package and read from local files when rendered |
| Automatic backup | Once per day when the app returns to the foreground, written under app-private `files/backups/` (a no-media `.colpkg`), keeping only the newest 5 by filename; no upload, no network |
| Export `.apkg` / `.colpkg` | The user picks the destination through the system file picker (e.g. Download); `.apkg` defaults to the current deck (whole collection when none is selected), both exports include media and `.apkg` also includes study progress; exported files are yours to keep |
| Undo history | In-memory snapshots for the current process only; cleared on exit/restart and when entering Import, Backup & export or Suspended cards |
| System backup | `allowBackup=false`: the app does not participate in Android auto backup or device transfer. Use the in-app restore or export `.colpkg`/`.apkg` to migrate |
| Uninstall / clear data | Deletes the app-private directory, including decks and study records |

In-app export and automatic backup are available, but automatic backups exclude media and live in app-private storage, so uninstalling or clearing data removes them. For long-term storage or moving devices, export from the Backup page and keep the file outside the app.

## Known limitations

- **Local phase 1 only:** no card creation or editing, no `.colpkg` library import; AnkiWeb sync is phase 2.
- **Automatic backup needs the app open:** It runs once when the app returns to the foreground; there is no background scheduler. Automatic backups exclude media, live in app-private storage and keep only the newest 5, so uninstalling loses them. To keep media too, manually export the whole collection as `.colpkg` (`.apkg` covers only the current deck).
- **Undo is session-scoped:** Undo history only covers the current process, deck and day; after a restart earlier actions cannot be undone, and opening Import, Backup & export or Suspended cards clears the history.
- **Formula rendering is an intermediate step:** Only formula images shipped in the deck are displayed; missing images fall back to source text marked "Formula not rendered". Inline formulas are laid out as block images and `.svg` formula files are not rasterized yet; local JLaTeXMath rendering waits for real-device feasibility work (T040/T041).
- **Search pagination boundary:** rslib's `SearchCards` returns all matching ids in one response; the UI keeps only the current page, but the backend's transient list remains. Further large-library optimization needs upstream limit/offset support.
- **Rendering is a subset:** complex template CSS (flex/grid, floats, background colours, pseudo-element layout, `@media`) will not match the original exactly.
- **Limited device coverage:** on-device acceptance was done on one Moaan InkPad X (Android 8.1, armeabi-v7a); other e-ink models and OS versions have not been checked one by one.
- **Ghosting is not quantified:** users confirmed that a full refresh clears ghosting, but long paging sessions, multiple devices and contrast levels have not been measured.
- **No TTS or charts:** audio only plays files bundled in `.apkg`; statistics are text metrics, not trend charts.
- **Large APK:** the rslib native library is about 18–22 MB and there is no plan to trim it by service yet.

## Roadmap

The project is at **0.1.x** and will proceed in this order:

- **0.1.x:** on-device fixes, layout and display details, test coverage.
- **1.0.0:** first stable release, freezing the phase-1 local feature set.
- **Phase 2:** AnkiWeb integration (sign-in, upload / download, conflict handling).
- **Later:** evaluate card editing and other requests from user feedback; the jailbroken Kindle build is a separate deliverable sharing the same rslib core.
- Versions follow Semantic Versioning (SemVer).

## Developer guide

### Tech stack

| Technology | Purpose |
|---|---|
| Kotlin | Primary language |
| Jetpack Compose | Declarative UI and custom e-ink components |
| rslib (Anki Rust backend) | Import, deck tree, scheduling, statistics; upstream pinned to tag `26.09.4` |
| JNI bridge (Rust) | JNI channel from Kotlin to rslib |
| protobuf-java (dynamic parsing) | Reads and writes rslib protobuf requests / responses using a descriptor set |
| Gradle 9.6 / AGP 9.5 | Build; AGP 9 has built-in Kotlin support |
| JUnit 4 | JVM unit tests and instrumentation tests |

The architecture is a single Activity plus a Compose screen state machine: `MainViewModel` owns the screen and paging state, `AnkiRepository` serialises rslib calls onto one backend thread, and `InkdeckApp` owns the process-level backend and importer.

### Project structure

```text
inkdeck/
├── app/                         # Android application module
│   └── src/main/java/ink/inkdeck/
│       ├── ui/                  # Compose screens, e-ink components, HTML/CSS rendering
│       ├── data/                # Repository, settings, card and stats models
│       ├── importing/           # .apkg import, duplicate detection, temp-file cleanup
│       └── rslib/               # JNI, protobuf channel and backend lifecycle
├── rslib/
│   ├── build-android.sh         # Fetches upstream anki and cross-compiles the rslib bridge
│   └── bridge/                  # Rust JNI bridge
├── docs/
│   ├── build/                   # Build environment and packaging
│   ├── eink/                    # E-ink design baseline, device matrix, on-device results
│   └── rslib/                   # rslib integration and troubleshooting
├── gradle/libs.versions.toml    # Central dependency versions
├── README.md
├── README.en.md
└── LICENSE
```

`app/src/main/jniLibs/`, `rslib/anki/` and `app/src/main/assets/anki_descriptors.bin` are build artifacts and are not committed.

### Build environment

| Component | Version |
|---|---|
| JDK | 17 |
| Gradle | 9.6.0 (provided by the Wrapper) |
| Android Gradle Plugin | 9.5.0 |
| Kotlin | 2.4.21 |
| compileSdk / targetSdk | 37 / 35 |
| minSdk | 26 |
| build-tools | 36.0.0 (must be declared explicitly in `build.gradle.kts`) |
| NDK | 27.3 (builds the rslib native library) |
| Rust + cargo-ndk | stable + 4.1 (cross-compiles the bridge) |
| protoc | 36.2 |

The verified combination and troubleshooting notes are in [`docs/build/environment.md`](docs/build/environment.md).

### Building the native library

Build the native library first, or after changing rslib / bridge:

```sh
./rslib/build-android.sh   # builds arm64-v8a + armeabi-v7a and syncs the descriptor into app assets
```

The script fetches or reuses the pinned upstream anki tag (an existing `rslib/anki/` checkout is verified against the tag), builds the bridge, places `librslib_bridge.so` in `app/src/main/jniLibs/` and `anki_descriptors.bin` in `app/src/main/assets/`. `ANDROID_NDK_HOME` must be set; install the NDK first if it is missing. The `.so` files and descriptor are not committed; if they are missing, Gradle's `verifyNativeArtifacts` fails instead of producing an APK that installs but cannot open a collection.

### Building a debug APK

```sh
./gradlew :app:assembleDebug
```

Output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

The debug build contains arm64-v8a only. Install and launch:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n ink.inkdeck/.MainActivity
```

### Running tests

```sh
./gradlew :app:testDebugUnitTest
```

The project currently has **87 JVM unit tests** (HTML/CSS subset, first-field preview, width classes, backup retention and filenames, round-summary rollback, suspended-card mapping, deck-option mapping, LaTeX image-name resolution, search pagination, third-party license list and more).

Instrumentation tests need an emulator or device:

```sh
./gradlew :app:connectedDebugAndroidTest
```

There are **41 instrumentation tests** (rslib runtime channel, import, paged browsing, review, statistics, nested-deck search, plus export/automatic-backup policy, undo, suspended-card restore, bury, deck options, LaTeX extraction, search syntax and audio-autoplay persistence).

### Continuous integration

The [GitHub Actions workflow](https://github.com/Selwiro/inkdeck/actions/workflows/ci.yml) runs automatically on pushes and pull requests to `main`:

- Ubuntu, JDK 17 and the Android SDK with `platforms;android-37.0` and `build-tools;36.0.0`;
- installs NDK 27.3, Rust 1.100, cargo-ndk 4.1.2 and protoc, then runs `rslib/build-android.sh` for both ABIs and the descriptor;
- caches Gradle dependencies through `gradle/actions/setup-gradle`;
- runs `./gradlew testDebugUnitTest assembleDebug`, then `assembleRelease -Pinkdeck.abiSplits=true` with an ephemeral test signing key generated for that run;
- inspects the APKs for `assets/anki_descriptors.bin`, `lib/arm64-v8a/librslib_bridge.so` and `lib/armeabi-v7a/librslib_bridge.so`, and verifies the release signatures with `apksigner`;
- uploads the debug APK, release APKs and unit-test reports (HTML + XML) as artifacts, with logs pointing at the failing task or test.

The workflow needs no repository secrets: the CI signing key is generated per run only to verify the signing path and is not a release key. Emulator `connectedDebugAndroidTest` is still not enabled in CI.

### Building a release APK

```sh
./gradlew :app:assembleRelease
```

This produces a universal package of about 39 MB. To split by ABI:

```sh
./gradlew :app:assembleRelease -Pinkdeck.abiSplits=true
```

Outputs go to `app/build/outputs/apk/release/`: `app-arm64-v8a-release.apk` (about 22 MB) and `app-armeabi-v7a-release.apk` (about 18 MB). Release enables R8 and resource shrinking; JNI classes, exception classes and protobuf reflection entry points are kept in `app/proguard-rules.pro`.

### Release signing

Signing reads only environment variables or user-level Gradle properties; keystores and passwords are never committed:

| Environment variable | Purpose |
|---|---|
| `INKDECK_RELEASE_KEYSTORE` | Keystore path |
| `INKDECK_RELEASE_STORE_PASSWORD` | Keystore password |
| `INKDECK_RELEASE_KEY_ALIAS` | Key alias |
| `INKDECK_RELEASE_KEY_PASSWORD` | Key password |

If any of them is missing, every release packaging task fails in `verifyReleaseSigning`; the build never falls back to the debug key. Use debug builds for development verification. Release packages must use the fixed production key. Changing the key changes the signature, so uninstall the old package first.

### Build mirror

When Google Maven / Maven Central is slow from mainland China:

```sh
INKDECK_ALIYUN=1 ./gradlew :app:assembleDebug
```

The mirror is configured in the root `settings.gradle.kts`; missing artifacts fall back to the official repositories.

### Further reading

- [Build environment and toolchain](docs/build/environment.md)
- [Packaging, ABI, 16 KB page alignment and signing](docs/build/packaging.md)
- [E-ink design baseline and device matrix](docs/eink/README.md)
- [rslib integration and measurements](docs/rslib/integration.md)

## Feedback and contributing

Bug reports, suggestions and pull requests are all welcome. Version 0.1.0 was accepted on one e-ink device; 0.2.0 on-device re-verification is still pending and its verification so far is on an Android 14 emulator. Reports from other models — especially about display, paging and ghosting — are particularly useful.

### Reporting issues

Open an issue in [Issues](https://github.com/Selwiro/inkdeck/issues). A good bug report includes:

- The app version (the release tag, or the version in the APK filename).
- Device model, screen size and Android version, for example "Moaan InkPad X, 10-inch, Android 8.1".
- Where it happens: decks / review / card browsing / statistics / settings.
- Steps to reproduce, what you expected and what actually happened.
- A redacted card template or screenshot when the problem is card rendering, and an `ink.inkdeck` filter of `adb logcat` where possible.

Please protect your privacy: don't upload real deck contents, study history or screenshots containing personal information.

### Contributing code

For larger changes, discuss the approach in an issue first. Before submitting a pull request, run at least:

```sh
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

If the change touches e-ink layout, refresh behaviour or contrast, include a screenshot and name the device you verified it on, and update the matching record under `docs/eink/`. Conventions (build matrix, hard e-ink rules, dependency and licence requirements) are in "Developer documentation" above and in [`docs/eink/README.md`](docs/eink/README.md).

Commit messages use:

```text
type(scope): summary
```

Never commit real deck data, signing keys or passwords, or build artifacts such as `app/src/main/jniLibs/`, `rslib/anki/` and `app/src/main/assets/anki_descriptors.bin`.

## Acknowledgements

Inkdeck runs on Anki's backend and a stack of open-source projects and public documentation. Thanks to all maintainers and contributors.

### Core runtime libraries

| Project | License | Purpose |
|---|---|---|
| [Kotlin](https://kotlinlang.org/) / [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) | Apache-2.0 | Language and coroutines |
| [AndroidX](https://developer.android.com/jetpack/androidx) (Core / Activity / Lifecycle / ViewModel) | Apache-2.0 | App fundamentals, lifecycle and ViewModel |
| [Jetpack Compose](https://developer.android.com/jetpack/compose) (UI / Foundation) | Apache-2.0 | Declarative UI and hand-drawn e-ink components |
| [protobuf-java](https://github.com/protocolbuffers/protobuf) | BSD-3-Clause | Dynamic reads/writes of rslib protobuf requests and responses via descriptors |

### Anki backend and reference implementation

| Project | License | Purpose |
|---|---|---|
| [rslib](https://github.com/ankitects/anki) (Anki's Rust backend) | AGPL-3.0 | Import, deck tree, scheduling and statistics; pinned to upstream tag `26.09.4` |
| [AnkiDroid](https://github.com/ankidroid/Anki-Android) / [Anki-Android-Backend](https://github.com/ankidroid/Anki-Android-Backend) | GPL-3.0 | Design reference for the "three JNI functions + protobuf" channel; our bridge is a separate implementation |

### Development, build and test

| Project | License | Purpose |
|---|---|---|
| [Gradle](https://gradle.org/) / [Android Gradle Plugin](https://developer.android.com/build) | Apache-2.0 | Build system |
| Kotlin Gradle Plugin / Compose Compiler | Apache-2.0 | Compilation and Compose code generation |
| [OpenJDK](https://openjdk.org/) | GPLv2 + Classpath Exception | Build/runtime JDK |
| [JUnit 4](https://junit.org/junit4/) | Eclipse Public License 1.0 | JVM and instrumentation tests |
| [Android SDK / NDK / Build Tools](https://developer.android.com/studio) | Android SDK License (proprietary) | Android platform, native cross-compilation and packaging |
| [Rust](https://www.rust-lang.org/) toolchain | MIT / Apache-2.0 | Cross-compiling the rslib bridge |
| [cargo-ndk](https://github.com/bbqsrc/cargo-ndk) | Apache-2.0 | Driving the NDK toolchain to package the Android native library |
| [protoc](https://github.com/protocolbuffers/protobuf) | BSD-3-Clause | Generating Anki's protobuf descriptor set |

### References and standards

- [Anki manual](https://docs.ankiweb.net/): source of deck, card, scheduling and four-grade terminology.
- [Anki desktop](https://apps.ankiweb.net/): reference for the study flow and information architecture.
- [Android developer documentation](https://developer.android.com/docs): Compose, permissions, media playback and platform behaviour.
- The official [GNU AGPL-3.0](https://www.gnu.org/licenses/agpl-3.0.html) text.

### Full dependency list

Dependency coordinates and versions are pinned in [`gradle/libs.versions.toml`](gradle/libs.versions.toml). New dependencies must record their coordinates, version and license and be compatible with AGPL-3.0; this section only lists the main projects used directly or redistributed upstream.

## License and contributions

- **Source license**: this repository is licensed under the [GNU AGPL-3.0](LICENSE). You may read, modify, build and redistribute it, including for free, provided you keep the copyright and license notices and comply with AGPL-3.0.
- **Source duty from rslib**: because Inkdeck reuses Anki's rslib, distributing an APK requires providing the complete corresponding source: this repository, the upstream anki tag `26.09.4` fetched by `rslib/build-android.sh`, and the bridge source. If a network service is ever offered, AGPL section 13 also requires offering users a way to obtain the source.
- **External contributions**: Pull Requests are welcome; submitting one confirms you have the right to license the contribution under AGPL-3.0 and no DCO sign-off is required. Please open an issue first for larger changes and make sure the tests and the debug build pass.
- **Trademarks**: "Anki" is a trademark of Anki Co., Ltd. This project uses it only for descriptive compatibility statements and is not affiliated with Anki; the product name and package name contain neither `Anki` nor `E Ink`.

## Links

- [Website and screenshots](https://selwiro.github.io/inkdeck/)
- [GitHub Releases](https://github.com/Selwiro/inkdeck/releases)
- [Issues](https://github.com/Selwiro/inkdeck/issues)
- [Upstream Anki](https://github.com/ankitects/anki) (where rslib comes from)
- [Anki manual](https://docs.ankiweb.net/)

Website pages and screenshots live in the `gh-pages` branch; the Android source lives on `main`.

## Sponsor

Feed the author some tokens.

<img src="https://raw.githubusercontent.com/Selwiro/inkdeck/gh-pages/assets/donate/wechat.png" width="200" alt="WeChat reward QR code">
