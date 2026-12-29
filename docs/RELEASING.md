# Releases and CI

## Releasing

Releases are made by GitHub Actions (`.github/workflows/release.yml`); the version is never edited by hand.

- **Push to `main`** (except docs-only changes): a patch release, e.g. `v0.3.0` → `v0.3.1`.
- **Actions → Release → Run workflow**: choose `patch`, `minor` or `major`, and optionally *pre-release*.

The next version is the newest `vX.Y.Z` tag plus one step (`scripts/ci-next-version.sh`). Gradle gets it as
`-PappVersionName` / `-PappVersionCode`, with `versionCode = major*1000000 + minor*1000 + patch`, so it always grows.
A local build without these properties keeps the defaults in `app/build.gradle`.

Each release has:

| Asset | What |
| --- | --- |
| `VoiceSearch.apk` | user build (R8, shrunk), signed with the release key; the in-app updater installs this one |
| `VoiceSearch-debug.apk` | debuggable build, signed with the CI runner's one-off debug key; it does not install over the user build, and debug builds do not update each other (new key each run) |
| `VoiceSearch-installer.zip` | `VoiceSearch.apk` + `install.bat` and the setup scripts, as `scripts\release.bat` packs it |
| `SHA256SUMS` | checksums of the three files |

The release notes list the release certificate's SHA-256 and GitHub's generated changelog. Every file has a signed
build-provenance attestation:

```sh
gh attestation verify VoiceSearch.apk -R <owner>/VoiceAsistantTV
```

The in-app updater asks the repository it was built in (`-PupdateRepo`, the workflow passes `github.repository`) and
takes only the asset of its own build type. Pre-releases are not offered by the updater.

### Signing key

The release key comes from four repository secrets: `RELEASE_KEYSTORE_B64` (base64 of a PKCS12 keystore),
`RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_PASSWORD`, `RELEASE_KEY_ALIAS`. Without them the workflow stops: every release
must be signed with the same key, or Android refuses the update. Keep an offline copy of the keystore; a lost key means
users have to uninstall once.

## Security checks (all free for public repositories)

`ci.yml` runs on every push and pull request; findings appear under **Security → Code scanning**.

| Tool | Checks |
| --- | --- |
| Android Lint | Android security and correctness rules (SARIF upload) |
| CodeQL (`security-extended`) | static analysis of the Kotlin/Java code |
| mobsfscan | mobile-specific issues (manifest, crypto, storage, WebView, ...) |
| gitleaks | secrets in the whole git history |
| zizmor | security of the workflows themselves (injection, permissions, cache poisoning, pinning) |
| Dependency review | pull requests that add vulnerable dependencies (fails on high severity) |
| Gradle dependency submission | dependency graph on `main`, for Dependabot alerts |

`scorecard.yml` runs OpenSSF Scorecard weekly and on `main`. `dependabot.yml` proposes updates for the actions and the
Gradle plugins weekly, after a 7-day cooldown.

Hardening of the workflows: every action is pinned to a full commit SHA, the default token has no permissions and each
job asks only for what it needs, checkouts do not keep the token, the release build uses no Gradle cache, and the
keystore exists on the runner only during the build.
