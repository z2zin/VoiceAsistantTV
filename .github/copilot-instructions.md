# Copilot instructions

Follow [`AGENTS.md`](../AGENTS.md) in the repository root. It is the single source of truth for this project. The most
important rules, for code review and code suggestions:

1. **No third-party libraries.** `dependencies {}` in `app/build.gradle` stays empty. Only Android framework and Kotlin
   standard library APIs. No androidx, no Compose.
2. **Never hand-edit `versionName` or `versionCode`.** The release workflow derives them from git tags
   (`scripts/ci-next-version.sh`, `docs/RELEASING.md`).
3. **Never commit secrets:** keystores, keys, passwords, API keys, TV IP addresses or logs. The release key comes only
   from the `RELEASE_*` repository secrets.
4. **Privacy:** no new network destination and no new kind of data sent unless the "Privacy" section of `README.md`
   is updated in the same change. No analytics, ads or tracking. API keys are never logged.
5. **Accessibility service stays minimal:** `InjectorService` reads no events, only sets text in the focused field after
   an utterance, never overwrites text in another app's search box, and acts only on the target app.
6. **Updater contract:** release assets `VoiceSearch.apk` / `VoiceSearch-debug.apk` and `BuildConfig.UPDATE_REPO` must
   not change without updating `Updater.kt` and `.github/workflows/release.yml` together.
7. **Workflows:** actions pinned to full commit SHAs with a version comment, `permissions: {}` at the top and
   least privilege per job, `persist-credentials: false`, untrusted values through `env:`.
8. **minSdk 23, targetSdk 34.** Guard newer APIs with `Build.VERSION.SDK_INT`. Every user-visible string needs English
   (`values/strings.xml`) and Turkish (`values-tr/strings.xml`).

Build and lint: `./gradlew --no-daemon assembleDebug lintDebug` (JDK 17).
