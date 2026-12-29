# Contributing

Thanks for helping. This is a small hobby project, so reviews can take a while. Bug reports, fixes and tested
improvements are all welcome.

Before you start on something large, open an issue first so we can agree on the approach.

## Build

You need:

- the Android SDK (Android Studio brings it; `compileSdk` is 34)
- JDK 17 (Android Studio's bundled JBR works)

Then, from the project root:

```sh
./gradlew assembleDebug        # -> app/build/outputs/apk/debug/app-debug.apk
./gradlew lintDebug            # Android Lint, as CI runs it
```

On Windows, `gradlew.bat assembleDebug` does the same. The helper scripts in `scripts\` wrap this:

| Script | What it does |
| --- | --- |
| `scripts\build.bat` | Finds Android Studio's JDK and the SDK, writes `local.properties` if it is missing, runs `gradlew.bat assembleDebug`. Log: `logs\build.log` |
| `scripts\install.bat` | Installs the debug APK on the TV in `scripts\tv.txt`, copies `config.json` (if present) and runs `scripts/tv-setup.sh` to set the assistant, recognition and accessibility services. Log: `logs\install.log` |
| `scripts\all.bat` | `build.bat`, then `install.bat`, then `test-key.bat` |
| `scripts\test-key.bat` | Checks the assistant settings and what happens when the microphone key is pressed. Log: `logs\key-test.log` |
| `scripts\logcat.bat` | `logcat.bat clear`, press the key on the TV, then `logcat.bat` writes `logs\logcat.log` |
| `scripts\diag.bat` | Collects wider diagnostics when the assistant key is not taken over |
| `scripts\release.bat` | Builds the release APK and the installer zip in `dist\` (for local use; real releases come from CI) |
| `scripts\restore.bat` | Restores the assistant, recognition and accessibility settings from before the install |

The scripts read the TV's `IP:port` from `scripts\tv.txt` (copy `scripts\tv.example.txt`). `tv.txt`, `config.json`,
`logs/` and build outputs are in `.gitignore`; keep it that way.

The app has **no third-party libraries**: only the Android framework and the Kotlin standard library. The
`dependencies` block in `app/build.gradle` is empty on purpose. Do not add a library without discussing it in an issue
first. The APK size (about 290 KB) and the small attack surface depend on this.

## Test on a real device

There are no automated tests. Changes are tested by hand on a real Android TV device over adb. Emulators do not have the
assistant key, the remote's microphone path or the TV vendors' firmware quirks that much of the code deals with.

1. Turn on developer mode and network debugging on the TV (see the README, "Quick install", step 2).
2. Connect and install:

   ```sh
   adb connect 192.168.1.50:5555
   adb install -r -g app/build/outputs/apk/debug/app-debug.apk
   ```

   On a fresh install, also run the setup (`scripts\install.bat` does this, or see "Manual commands" in the README).
3. Go through the checks in the README under "Build from source → Test": connection test, microphone test, then the
   remote's microphone key in a search field.
4. Watch the log while you test. The app logs under the tag `VoiceTV`:

   ```sh
   adb logcat -s VoiceTV
   ```

Debug builds accept a few test extras in `AssistActivity` (they are ignored in release builds). The useful one is
`debug_text`, which runs a sentence through the normal path without speaking:

```sh
adb shell am start -n com.voiceasistanttv.stt/.AssistActivity --es debug_text "weather in london"
```

Add `--ez debug_norefine true` to skip the name correction. `--es debug_parse "volume up|open prime video"` only logs
what the command parsers make of each sentence and has no side effects.

Say in the pull request which device, Android version and speech provider you tested with. If you could only test part of
a change, say which part.

User-visible text lives in `app/src/main/res/values/strings.xml` (English) and `values-tr/strings.xml` (Turkish). Add new
strings to both. If you cannot write the Turkish one, say so in the pull request.

## Code style

Follow the code around your change: plain Kotlin, Android framework APIs, short comments that say why something is done.
`.editorconfig` sets the basic formatting. The repository has pre-commit hooks; install them once:

```sh
pip install pre-commit
pre-commit install
```

Never commit API keys, keystores, your TV's IP address or log files. CI scans the whole history for secrets, but a key
that reached a public repository must be treated as leaked and revoked.

## Commit messages

- Subject in the imperative, about 50 characters, no trailing period: "Fix opening SmartTube Movies results",
  not "Fixed ..." or "Fixes ...".
- A blank line, then a body that explains **why** the change is needed and what it does. Mention what you tested it on.
- One logical change per commit.

## Pull requests

1. Fork the repository and create a branch from `main`.
2. Make the change, build it, and test it on a device.
3. Update the docs (`README.md`, `README.tr.md`, `docs/*.md`) if behaviour, settings or commands change.
4. Open a pull request against `main` and fill in the template.
5. CI must pass before a merge. `.github/workflows/ci.yml` runs these jobs:

   | Job | What it checks |
   | --- | --- |
   | Build (debug) + Android Lint | `./gradlew assembleDebug lintDebug` on JDK 17; uploads the debug APK as an artifact |
   | CodeQL (Kotlin/Java, security-extended) | static analysis of the code |
   | Secret scan (gitleaks, full history) | secrets anywhere in the git history |
   | Mobile security scan (mobsfscan) | Android-specific issues; findings go to code scanning |
   | Workflow security (zizmor) | the GitHub Actions workflows themselves |
   | Dependency review | pull requests only; fails on new dependencies with high-severity vulnerabilities |
   | Submit Gradle dependencies | pushes to `main` only; feeds Dependabot alerts |

   Lint, CodeQL, mobsfscan and zizmor results appear under **Security → Code scanning**. Look at new findings from your
   change even when the job itself is green.

## Releases

Releases are automatic; see [docs/RELEASING.md](docs/RELEASING.md). Every push to `main` that is not docs-only publishes
a patch release. Minor and major releases are started by hand from the Actions tab.

**Never edit `versionName` or `versionCode` by hand.** The release workflow computes them from the git tags and passes
them to Gradle. The defaults in `app/build.gradle` are only for local builds.

## AI-assisted contributions

Contributions written with an AI assistant are welcome, on the same terms as any other: you must have read and
understood the change, and tested it on a device yourself. You are responsible for it, not the tool.

Name the assistant in a `Co-Authored-By:` trailer at the end of the commit message, for example:

```text
Co-Authored-By: Claude <noreply@anthropic.com>
```

## License

The project is GPL-3.0 (see `LICENSE.txt` and `NOTICE.md`). By contributing you agree that your contribution is
licensed under the same terms.

## Conduct and security

- Be respectful: [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).
- Do not report vulnerabilities in public issues: see [SECURITY.md](SECURITY.md).
