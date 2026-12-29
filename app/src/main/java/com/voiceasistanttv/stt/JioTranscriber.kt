package com.voiceasistanttv.stt

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Speech backend for Jio set-top boxes (JioVoice, `com.android.app.jio.voiceassist`).
 *
 * On these boxes the remote's microphone is not an Android audio input: the remote streams its audio over a private
 * Bluetooth LE GATT service that only JioVoice reads, so AudioRecord hears nothing (the input device is NONE). JioVoice
 * exports a standard [RecognitionService] (`VoiceServiceWrapper`) that opens the remote's microphone itself, sends the
 * audio to Jio's cloud ASR and answers through the normal [RecognitionListener]. This class binds to it explicitly, so it
 * works whatever `voice_recognition_service` is set to.
 *
 * Verified against JioVoice 2.4.9.2 (versionCode 191, the system app on the JHSB200): the service has no caller check.
 * JioVoice 4.x (installed by Jio Store) answers third-party callers with "No allowed app found" and an error.
 *
 * JioVoice reports the transcription as a partial result with `isFinalSTT = true` as soon as the ASR is done, and the
 * final [SpeechRecognizer.RESULTS_RECOGNITION] only after its own NLU call. The first one is used and the session is
 * cancelled, so the NLU wait is not paid.
 */
class JioTranscriber(
    private val context: Context,
    /** Correct misheard names in the answer (see [QueryRefiner]); only where the text is searched or routed. */
    private val refine: Boolean = false
) : SpeechInput {

    private val main = Handler(Looper.getMainLooper())
    private val call = SttClient.Call()
    private var recognizer: SpeechRecognizer? = null
    private var listener: Transcriber.Listener? = null
    private var finished = false
    private var speaking = false
    private var cancelled = false

    private val watchdog = Runnable {
        if (!finished) {
            Log.w(TAG, "jio: no answer in time")
            fail(Transcriber.Code.NETWORK, Lang.s(R.string.err_jio_timeout))
        }
    }

    override fun start(l: Transcriber.Listener) {
        main.post { begin(l) }
    }

    private fun begin(l: Transcriber.Listener) {
        if (cancelled || listener != null) return
        listener = l
        val component = ComponentName(JIO_PACKAGE, JIO_SERVICE)
        if (!available(context)) {
            fail(Transcriber.Code.CONFIG, Lang.s(R.string.err_jio_missing))
            return
        }
        val r = try {
            SpeechRecognizer.createSpeechRecognizer(context, component)
        } catch (e: Exception) {
            Log.w(TAG, "jio: could not create the recognizer: ${e.message}")
            fail(Transcriber.Code.CONFIG, Lang.s(R.string.err_jio_missing))
            return
        }
        recognizer = r
        r.setRecognitionListener(Bridge())
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Config.jioLanguage())
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // The same extras JioVoice's own search screen sends (search/modified/ui/ao.smali, startRecognizer).
            .putExtra("isGB", true)
            .putExtra("deep_linking", false)
            .putExtra("farField", JIO_DEVICE_STB) // STB = the Bluetooth remote's microphone path
            .putExtra("callingApp", JIO_PACKAGE)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        Log.i(TAG, "jio: start, language=${Config.jioLanguage()}")
        main.postDelayed(watchdog, (Config.maxSeconds + TIMEOUT_MARGIN_S) * 1000L)
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            Log.w(TAG, "jio: startListening failed: ${e.message}")
            fail(Transcriber.Code.CONFIG, Lang.s(R.string.err_jio_missing))
        }
    }

    override fun stopNow() {
        main.post { if (!finished) recognizer?.stopListening() }
    }

    override fun cancel() {
        cancelled = true
        call.cancel()
        main.post { close() }
    }

    private fun close() {
        finished = true
        main.removeCallbacks(watchdog)
        val r = recognizer ?: return
        recognizer = null
        try {
            r.cancel()
        } catch (_: Exception) {
        }
        try {
            r.destroy()
        } catch (_: Exception) {
        }
    }

    private fun fail(code: Transcriber.Code, msg: String) {
        if (finished) return
        Log.w(TAG, "jio: error $code: $msg")
        val l = listener
        close()
        if (!cancelled) l?.onError(code, msg)
    }

    private fun deliver(raw: String, how: String) {
        if (finished) return
        val text = raw.trim().removeSuffix(".").trim()
        val l = listener
        close() // also stops JioVoice before its NLU request / TTS
        if (cancelled || l == null) return
        Log.i(TAG, "jio: result from $how, ${text.length} chars")
        if (text.isEmpty()) {
            l.onError(Transcriber.Code.EMPTY, Lang.s(R.string.err_not_understood))
            return
        }
        if (!refine) {
            l.onResult(text)
            return
        }
        // The name correction is a blocking network call.
        Thread({
            val shown = QueryRefiner.refine(context, text, call)
            main.post { if (!cancelled) l.onResult(shown) }
        }, "VoiceTV-jio-refine").also { it.isDaemon = true }.start()
    }

    private fun first(b: Bundle?): String? =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull { it != null }

    private inner class Bridge : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (!finished) listener?.onReady()
        }

        override fun onBeginningOfSpeech() {
            if (finished) return
            speaking = true
            listener?.onSpeechStart()
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (finished) return
            // JioVoice sends a small dB-like value; the listening card wants a 16-bit RMS. Only the animation uses it.
            val db = rmsdB.coerceIn(0f, 12f)
            val rms = if (db <= 0f) 0 else Math.pow(10.0, db / 12.0 * 4.0).toInt()
            listener?.onLevel(rms, speaking)
        }

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
            if (!finished) listener?.onProcessing()
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = first(partialResults) ?: return
            if (partialResults?.getBoolean(KEY_FINAL_STT, false) == true) deliver(text, "final-stt")
        }

        override fun onResults(results: Bundle?) {
            val text = first(results)
            if (text == null) fail(Transcriber.Code.EMPTY, Lang.s(R.string.err_not_understood))
            else deliver(text, "results")
        }

        override fun onError(error: Int) {
            val code = when (error) {
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> Transcriber.Code.NETWORK
                SpeechRecognizer.ERROR_AUDIO -> Transcriber.Code.MIC_UNAVAILABLE
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Transcriber.Code.NO_SPEECH
                // JioVoice 2.4.9.2 answers 8 (RECOGNIZER_BUSY) when its ASR returns an empty text
                // (stt output [""], NLU "error: empty input"), i.e. nothing was said. Seen on the JHSB200.
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> Transcriber.Code.EMPTY
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Transcriber.Code.NO_PERMISSION
                // JioVoice answers 5 when its configuration (CDN / server address) is not loaded yet; 4.x also uses it to refuse us.
                SpeechRecognizer.ERROR_CLIENT -> Transcriber.Code.CONFIG
                else -> Transcriber.Code.API
            }
            val msg = when (code) {
                Transcriber.Code.NO_SPEECH, Transcriber.Code.EMPTY -> Lang.s(R.string.err_not_understood)
                Transcriber.Code.CONFIG -> Lang.s(R.string.err_jio_refused, error)
                else -> Lang.s(R.string.err_jio_error, error)
            }
            fail(code, msg)
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    companion object {
        private const val TAG = "VoiceTV"
        const val JIO_PACKAGE = "com.android.app.jio.voiceassist"
        const val JIO_SERVICE = "com.android.app.jio.voiceassist.voice.VoiceService.VoiceServiceWrapper"
        private const val JIO_DEVICE_STB = "STB"
        private const val KEY_FINAL_STT = "isFinalSTT"
        private const val TIMEOUT_MARGIN_S = 15

        /** Is JioVoice's recognizer on this device (installed and enabled)? */
        fun available(context: Context): Boolean = try {
            val i = Intent(RecognitionService.SERVICE_INTERFACE).setComponent(ComponentName(JIO_PACKAGE, JIO_SERVICE))
            context.packageManager.resolveService(i, 0) != null
        } catch (_: Exception) {
            false
        }

        /** JioVoice's version name, or null. */
        fun version(context: Context): String? = try {
            context.packageManager.getPackageInfo(JIO_PACKAGE, 0).versionName
        } catch (_: Exception) {
            null
        }
    }
}
