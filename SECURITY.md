# Security policy

## Supported versions

Only the latest release gets fixes. Releases are made from `main` automatically, so a fix ships as a new patch release;
older versions are not patched. Update with **Status → Check for updates** in the app, or from the
[Releases](https://github.com/z2zin/VoiceAsistantTV/releases) page.

## Reporting a vulnerability

Please do **not** open a public issue for a security problem.

Use GitHub's private vulnerability reporting: open the repository's **Security** tab and choose
**Report a vulnerability** ([direct link](https://github.com/z2zin/VoiceAsistantTV/security/advisories/new)). Only the
maintainers see the report.

Include what you can: the app version, the device and Android version, what an attacker can do, and the steps to
reproduce it. Do not include real API keys; revoke any key that was exposed while you tested.

This is a hobby project maintained in spare time. Reports are handled on a best-effort basis: expect a first answer
within a few weeks, and a fix in a new release when one is possible. Please give us a reasonable time to fix the problem
before you publish details. You will be credited in the advisory unless you prefer not to be.

## Scope

Things that are in scope, because the app does them:

- **API keys on the device.** Keys for the speech services (Groq, Deepgram, OpenAI, your own server) and the optional
  TMDB, YouTube, Spotify and MusicLink keys are stored in the app's private settings on the TV. They must not end up in
  the APK, in logs, or in any request to a server other than the one they belong to. Settings can also be sent over adb
  to `ConfigReceiver`, which requires `android.permission.DUMP`, so that other apps on the TV cannot change them.
- **The accessibility service.** `InjectorService` types the recognized text into the focused field of other apps and can
  press Home. It must not read or record screen content beyond what that needs.
- **The in-app updater.** It asks the GitHub API for the newest release of the repository it was built from, downloads
  the APK from that repository's GitHub releases, compares its SHA-256 with the digest GitHub reports for the asset (when GitHub provides one), and
  checks that it is signed with the same certificate as the installed app before Android's installer is asked. A way to
  make it install a different APK is in scope.
- **Setup without a computer.** The app connects to the TV's own adb with a key kept only in memory, and opens a
  short-lived plain-HTTP page on the local network so a phone can send keys, protected by a code shown on the TV.
- **The release process.** The release signing key lives in the repository's Actions secrets and is used only by the
  release workflow. Problems in the workflows that could expose it, or let someone publish a release, are in scope.

Out of scope: the speech and search services themselves (Groq, Deepgram, OpenAI, JioVoice, YouTube, TMDB, Spotify and
others), the apps this app opens (SmartTube, Nuvio, BitChord, Spotify, ...), and problems that need someone who already
has adb or root access to the TV.

## Verifying a release

Every release is built by GitHub Actions from a tagged commit. To check a download:

1. **Checksums.** Compare the file with `SHA256SUMS` from the same release:

   ```sh
   sha256sum -c SHA256SUMS --ignore-missing
   ```

2. **Signing certificate.** The release notes show the SHA-256 of the certificate that signed `VoiceSearch.apk`. Compare
   it with:

   ```sh
   apksigner verify --print-certs VoiceSearch.apk
   ```

   `apksigner` is in the Android SDK build-tools. The certificate should be the same in every release; a change means
   the app cannot update over the old one and needs an explanation.

3. **Build provenance.** Every asset has a signed build-provenance attestation. With the GitHub CLI:

   ```sh
   gh attestation verify VoiceSearch.apk -R z2zin/VoiceAsistantTV
   ```

If any of these checks fails, do not install the file, and please report it as described above.
