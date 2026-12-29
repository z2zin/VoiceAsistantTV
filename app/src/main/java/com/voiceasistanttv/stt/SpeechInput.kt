package com.voiceasistanttv.stt

import android.content.Context

/**
 * One utterance from start to text. [Transcriber] records with AudioRecord and sends the clip to a cloud STT;
 * [JioTranscriber] hands the whole job to the JioVoice recognizer that is built into Jio set-top boxes.
 * Both report through [Transcriber.Listener] on the main thread.
 */
interface SpeechInput {
    fun start(l: Transcriber.Listener)

    /** The user is done: close the recording and transcribe. */
    fun stopNow()

    /** Cancels everything; no callback is made. */
    fun cancel()

    companion object {
        /**
         * The backend that fits the settings. The Transcriber-only options (speculative, debug feed, prompt) are ignored by
         * the Jio backend: it has no prompt field and does its own end-of-speech detection.
         */
        fun create(
            context: Context,
            attribution: Context? = null,
            languageOverride: String? = null,
            speculative: Boolean = false,
            debugFeed: String? = null,
            promptOverride: String? = null,
            refine: Boolean = false
        ): SpeechInput =
            if (Config.isJio) JioTranscriber(context, refine = refine)
            else Transcriber(
                context,
                attribution,
                languageOverride,
                speculative = speculative,
                debugFeed = debugFeed,
                promptOverride = promptOverride,
                refine = refine
            )
    }
}
