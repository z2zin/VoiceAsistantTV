# AGENTS.md

Instructions for AI coding agents working on this repository. This file is the single source of truth.
`CLAUDE.md` and `.github/copilot-instructions.md` only point here. Human contributors: see `README.md` and
`CONTRIBUTING.md`.

## What this is

Voice Search (STT) is a small Android TV app (package `com.voiceasistanttv.stt`). It takes over the remote's
assistant / microphone key. The user speaks, a cloud speech-to-text API (Groq by default, or Deepgram, OpenAI, a
self-hosted server) or the JioVoice recognizer on Jio set-top boxes turns it into text. The text is then typed into the
focused field, searched (SmartTube, Nuvio, TV search providers), or handled as a command (weather, music, volume, sleep
timer, opening apps). Kotlin, Gradle, one module (`app`). License GPL-3.0.

All code is in `app/src/main/java/com/voiceasistanttv/stt/`. The `## Layout` section of `README.md` lists every file.
The main pieces:

| Class | Role |
| --- | --- |
| `AssistService` | `VoiceInteractionService`; makes the app the default assistant, so the key opens it |
| `AssistActivity` | listening screen and result cards; routes the text to commands, weather, search or typing |
| `MainActivity` | remote-friendly settings screen (side panels in `Panels.kt`, shared views in `Ui.kt`) |
| `SpeechInput` | speech backend interface; `SpeechInput.create()` picks `Transcriber` or `JioTranscriber` |
| `Transcriber` | microphone, silence detection, early ("speculative") upload; uses `SttClient` |
| `SttClient` | HTTP clients: OpenAI-compatible multipart, and Deepgram raw WAV |
| `JioTranscriber` | binds to JioVoice's `RecognitionService` on Jio boxes (see `docs/JIO.md`) |
| `CloudRecognitionService` | system `RecognitionService` for other apps' `SpeechRecognizer` calls |
| `TvSearch` | finds and queries other apps' TV search providers (see `docs/TV-SEARCH.md`) |
| `InjectorService` | accessibility service: types text into the focused field |
| `TextDelivery` | hands text to `InjectorService`, or to the clipboard |
| `VoiceCommands`, `VoiceRoute`, `AppIndex` | command parsing (English and Turkish), app-prefixed routes, "open <app>" |
| `QueryRefiner`, `GroqLimit` | optional name correction through Groq; per-model daily limit tracking |
| `Updater` | "Check for updates": GitHub release lookup, download, checks, Android's installer |
| `Config`, `ConfigReceiver` | all settings (SharedPreferences); adb settings receiver protected by `android.permission.DUMP` |
| `SelfSetup`, `AdbClient`, `PhoneSetup`, `QrCode` | "Set up on this TV" over the TV's own adb; key entry from a phone |
| `Lang` | interface language and string lookup |

Strings: `app/src/main/res/values/strings.xml` (English, default) and `values-tr/strings.xml` (Turkish). Every
user-visible string needs both.

## Build

- JDK 17 (CI uses Temurin 17; `compileOptions` and `jvmTarget` are 17). The Gradle wrapper is 8.7, AGP 8.3.2,
  Kotlin 1.9.24.
- An Android SDK with platform 34. Point Gradle at it with `sdk.dir=...` in `local.properties` (git-ignored) or with
  `ANDROID_HOME`.
- Commands, from the repository root:

```sh
./gradlew --no-daemon assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
./gradlew --no-daemon lintDebug                # app/build/reports/lint-results-debug.{txt,html,sarif}
./gradlew --no-daemon assembleDebug lintDebug  # what CI runs
```

- There are no unit tests. Build plus lint must pass, and behavior is checked on a device (below).
- Lint does not fail the build (`abortOnError false`). Read `app/build/reports/lint-results-debug.txt` and do not add new
  warnings.
- On Windows, `scripts\build.bat` builds and `scripts\all.bat` builds, installs and tests.
- Pre-commit hooks are in `.pre-commit-config.yaml` (whitespace, YAML/JSON/XML checks, private keys, gitleaks,
  actionlint, zizmor, shellcheck). Run `pre-commit run --all-files` before committing. CI runs them too.

## Test on a device

Use a real Android TV device over adb. The debug build has the same package name as the release build.

```sh
adb connect <tv-ip>:5555
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
```

The full setup commands (assistant role, recognition service, accessibility service) are in `README.md` under
"Manual commands". `scripts/tv-setup.sh` is the same setup as a shell script.

Debug builds accept test extras on `AssistActivity` (ignored in release builds; see `isDebuggable()`):

```sh
# Run a phrase through the normal path without a microphone
adb shell am start -n com.voiceasistanttv.stt/.AssistActivity --es debug_text "weather in london"
# The same, without the Groq name correction
adb shell am start -n com.voiceasistanttv.stt/.AssistActivity --es debug_text "interstellar" --ez debug_norefine true
# Parse several phrases (split by |), log the result, no side effects
adb shell am start -n com.voiceasistanttv.stt/.AssistActivity --es debug_parse "volume up|open prime video"
```

Other extras: `debug_delay` (int ms, simulated speaking time), `debug_wav` and `debug_nospec` (in `Transcriber`),
`debug_uri`, `debug_extras`, `debug_no_a11y_home`, `debug_home_delay` (music). Read `AssistActivity.onCreate` before
using them.

Logs use the tag `VoiceTV`:

```sh
adb logcat -s VoiceTV
```

Settings can be sent over adb without the UI, for example:

```sh
adb shell am broadcast --include-stopped-packages -n com.voiceasistanttv.stt/.ConfigReceiver \
  -a com.voiceasistanttv.stt.CONFIG --es provider jio
```

Test on a real device before you push a behavior change, and say in the commit body what you tested and on which
device. If you could not test on a device, say so.

## Project rules

### Code

- **No third-party libraries.** `dependencies {}` in `app/build.gradle` is empty on purpose. Use only Android framework
  and Kotlin standard library APIs (the QR encoder in `QrCode.kt` and the JSON handling with `org.json` follow this). No
  androidx, no Compose. The release APK is about 290 KB; keep it small.
- `minSdk 23`, `targetSdk 34`, `compileSdk 34`. Guard newer APIs with `Build.VERSION.SDK_INT` checks, as the existing
  code does.
- The UI must work with a TV remote only (D-pad, OK, Back, assistant key). No touch-only interactions.
- Kotlin official code style (`kotlin.code.style=official`). Follow the formatting in `.editorconfig`.
- Comments explain why, in plain English.

### Versions and releases

- **Never hand-edit `versionName` or `versionCode`.** CI derives them from the newest `vX.Y.Z` tag
  (`scripts/ci-next-version.sh`) and passes `-PappVersionName` / `-PappVersionCode`. The defaults in
  `app/build.gradle` are only for local builds. See `docs/RELEASING.md`.
- Every push to `main` that is not docs-only makes a patch release (`.github/workflows/release.yml`).
- **Never commit keystores, keys or passwords.** The release key comes only from the repository secrets
  `RELEASE_KEYSTORE_B64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_PASSWORD`, `RELEASE_KEY_ALIAS`. `.gitignore` already
  excludes `*.jks`, `*.keystore`, `keystore.properties`, `config.json`, `scripts/tv.txt`, `*.apk`, `local.properties`.
  Never commit API keys, TV IP addresses or logs.
- The in-app updater depends on the release asset names `VoiceSearch.apk` and `VoiceSearch-debug.apk` and on
  `BuildConfig.UPDATE_REPO` (Gradle property `updateRepo`). Do not rename the assets or change the property without
  updating `Updater.kt`, `release.yml` and `docs/RELEASING.md` together.

### Workflows (`.github/workflows/`)

- Pin every action to a full commit SHA with a version comment: `uses: owner/action@<40-char sha> # vX.Y.Z`.
- Top-level `permissions: {}`. Each job asks only for the permissions it needs. Comment every permission beyond
  `contents: read`.
- `actions/checkout` with `persist-credentials: false`.
- No Gradle cache in jobs that publish APKs.
- Pass untrusted values (inputs, event data) through `env:`, never as `${{ }}` inside `run:`.
- Run `actionlint` and `zizmor` on any workflow change. They should report nothing.

### Privacy

The app must not send user data beyond what the README's "Privacy" section lists. In short:

- Audio goes only to the chosen speech provider (or Jio's servers with JioVoice), and only while the listening screen is
  open. It is not stored.
- Recognized text goes only to: Groq for smart correction (if on), YouTube, Cinemeta / TMDB, the TV search providers the
  user ticked, Open-Meteo (city name only), and Spotify or iTunes Search + MusicLink (only with the user's keys).
- On-device commands (music, volume, timer, opening apps) send nothing besides the transcription request. The installed
  app list never leaves the device.
- Warm-up requests are empty `HEAD` requests. The updater contacts GitHub only when the user asks.
- API keys stay in the app's settings. They are never embedded in the APK and never logged.
- No analytics, ads or tracking. Ever.

A new network destination or a new kind of data sent is a privacy change: update the Privacy section of `README.md`
(and the "Gizlilik" section of `README.tr.md`) in the same commit, and say why in the commit body.

### Accessibility service

`InjectorService` must stay minimal. Read its comments before changing it. Today it:

- ignores all accessibility events (`onAccessibilityEvent` is empty) and does not read or record screen content;
- acts only after an utterance: it finds the focused editable field and sets the text (append or replace, as the user
  chose in settings), else the text goes to the clipboard;
- skips this app's own windows and walks at most `MAX_NODES` nodes;
- for "Search in <app>" (`fillSearch`): touches only the target app's window, writes only into an **empty** field,
  never overwrites existing text, and stops when another app comes to the front;
- uses one global action: Home (`goHome`), which the user can turn off.

Do not widen its event types, flags or scope in `app/src/main/res/xml/accessibility_service.xml` without a clear reason
in the commit body and an update to the README's Privacy section.

### Other sensitive parts

- `ConfigReceiver` must stay protected by `android.permission.DUMP`, so only adb can change settings.
- `AdbClient` connects to 127.0.0.1 only. `SelfSetup` runs only `scripts/tv-setup.sh` (copied into the APK at build
  time). Keep it that way.
- `PhoneSetup` serves its page only while its panel is open.

## Docs

- Keep `README.md`, `README.tr.md` and `docs/*.md` (`FEATURES.md`, `JIO.md`, `TV-SEARCH.md`, `RELEASING.md`) in step
  with behavior changes, in the same commit.
- Style: plain English, short sentences, no emoji. Write what the user sees and does. Name settings as
  *Settings › section › row*.
- Do not claim device support or measurements you did not check.

## Commits and pull requests

- Subject: imperative mood, about 50-70 characters, no trailing period ("Fix opening SmartTube Movies results").
- Body: what changed and why, wrapped at about 72 characters. Say what you tested and on which device.
- AI-assisted commits end with a `Co-Authored-By:` trailer, for example
  `Co-Authored-By: Claude <noreply@anthropic.com>`.
- One logical change per commit. Follow `.github/pull_request_template.md` for pull requests.
- Report security issues as described in `SECURITY.md`, not in public issues.
