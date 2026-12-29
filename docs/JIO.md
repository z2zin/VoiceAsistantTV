# JioVoice backend (Jio set-top boxes)

On Jio set-top boxes (for example the JHSB200), the speech service can be **JioVoice**, the box's own voice assistant
(`com.android.app.jio.voiceassist`). It needs no API key.

## Why a separate backend

The Jio remote's microphone is not an Android audio input. The remote sends its audio over a private Bluetooth LE GATT
service that only JioVoice reads. `AudioRecord` gets nothing (`AUDIO_DEVICE_NONE`), so the Groq / Deepgram / OpenAI path
never hears anything on these boxes.

JioVoice exports a standard `android.speech.RecognitionService`
(`com.android.app.jio.voiceassist/.voice.VoiceService.VoiceServiceWrapper`). When it is started, it does three things:

1. opens the remote's microphone itself (its "BLE path", device type `STB`),
2. streams the audio to Jio's cloud speech recognition,
3. reports the text through the normal `RecognitionListener` callbacks.

`JioTranscriber` binds to that service by component name and passes the text to the rest of the app. Everything after
the speech step works as before: commands, weather, SmartTube / Nuvio search, music, opening apps, typing into a field,
and the optional smart correction.

## Choosing it

- **On the TV:** Settings › Speech to text › *Speech service* → **JioVoice**. The address, key, model and hint rows go
  away. *Test the connection* checks that JioVoice is installed and shows its version.
- **Over adb:**
  `adb shell am broadcast --include-stopped-packages -n com.voiceasistanttv.stt/.ConfigReceiver -a com.voiceasistanttv.stt.CONFIG --es provider jio`
- **In `config.json`:** `{"provider": "jio"}`

The speech language is sent as `<code>-IN`. JioVoice 2.4.9.2 knows en, hi, bn, gu, kn, ml, mr, or, pa, ta, te and as.
Any other choice falls back to `en-IN`.

## Requirements and known limits

| | |
|---|---|
| JioVoice version | **2.4.x** (the system app, `/system/priv-app/JioVoice`, versionCode 191 was checked). JioVoice **4.x**, which Jio Store pushes as an update, refuses callers other than Jio's own apps ("No allowed app found. Access of Recognition service denied."). If it was updated, go back to the system version with `adb shell pm uninstall com.android.app.jio.voiceassist`. |
| Jio account | JioVoice sends Jio's SSO token with the audio. Without a signed-in Jio account it opens the SSO login screen instead of transcribing. |
| Configuration | Until JioVoice has loaded its server configuration (first start after boot, no network), it answers error 5 ("CDN URL IS EMPTY OR SERVER URL NULL"). Try again a moment later. |
| Mic key | The key has to open *this* app's listening screen (default assistant, or a key mapper that starts `com.voiceasistanttv.stt/.AssistActivity` with action `android.intent.action.ASSIST`). If the key still opens JioVoice's own screen, JioVoice does the search itself. |
| End of speech | JioVoice decides when speech has ended. The *Silence*, *Sensitivity*, *Audio source* and *Microphone device* settings have no effect with this backend. |
| Privacy | Your voice goes to Jio's servers, as it does when you use JioVoice directly. Through its recognition service JioVoice only returns text: opening apps and the spoken answer belong to its own search screen, which is not used. The app ends the session as soon as the transcription arrives. |

## How it maps

| JioVoice callback | App |
|---|---|
| `onReadyForSpeech` | listening card |
| `onBeginningOfSpeech` / `onRmsChanged` | level animation |
| `onPartialResults` with `isFinalSTT = true` | **result**, session cancelled |
| `onResults` (after JioVoice's NLU) | result, if no final partial arrived first |
| `onError(n)` | error card (network, no speech, refused, and so on). JioVoice uses **8** for "nothing was said" (empty ASR text); it is shown as *not understood* |

The calling app must hold `RECORD_AUDIO` even though JioVoice does the recording: Android's `RecognitionService` base
class refuses other callers with error 9 ("call for recognition service without RECORD_AUDIO permissions"). The installer
already grants it (`pm grant com.voiceasistanttv.stt android.permission.RECORD_AUDIO`).

The request uses the same extras as JioVoice's own search screen: `isGB = true`, `deep_linking = false`,
`farField = STB`, `callingApp`, `android.speech.extra.LANGUAGE`, and `PARTIAL_RESULTS = true`.
