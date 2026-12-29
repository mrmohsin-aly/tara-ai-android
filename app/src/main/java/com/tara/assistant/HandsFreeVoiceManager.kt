package com.tara.assistant

import android.content.Context
import android.content.Intent
import android.media.audiofx.AcousticEchoCanceler
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Hands-free continuous voice turn detector using Android SpeechRecognizer with
 * automatic end-of-speech silence detection and instant barge-in support.
 */
class HandsFreeVoiceManager(
    private val context: Context,
    private val prefs: Prefs,
    private val onPartialText: (String) -> Unit,
    private val onFinalText: (String) -> Unit,
    private val onStateChanged: (isListening: Boolean, status: String) -> Unit
) {
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    var isActive: Boolean = false
        private set
    private var isPausedForSpeech: Boolean = false

    val hasHardwareAec: Boolean
        get() = try { AcousticEchoCanceler.isAvailable() } catch (_: Exception) { false }

    fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onStateChanged(false, "Speech recognition unavailable")
            return
        }
        isActive = true
        isPausedForSpeech = false
        ensureRecognizer()
        startListeningOnce()
    }

    fun stop() {
        isActive = false
        isPausedForSpeech = false
        handler.removeCallbacksAndMessages(null)
        try {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {}
        recognizer = null
        onStateChanged(false, "Hands-Free OFF")
    }

    fun pauseWhileSpeaking() {
        isPausedForSpeech = true
        handler.removeCallbacksAndMessages(null)
        try {
            recognizer?.cancel()
        } catch (_: Exception) {}
    }

    fun resumeAfterSpeaking() {
        if (!isActive) return
        isPausedForSpeech = false
        handler.postDelayed({
            if (isActive && !isPausedForSpeech) startListeningOnce()
        }, 350)
    }

    private fun ensureRecognizer() {
        if (recognizer != null) return
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    onStateChanged(true, "Sun rahi hoon... bolo")
                }

                override fun onBeginningOfSpeech() {
                    onStateChanged(true, "Listening...")
                }

                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    onStateChanged(false, "Turn detected...")
                }

                override fun onError(error: Int) {
                    if (!isActive || isPausedForSpeech) return
                    val retryDelay = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 450L
                        else -> 900L
                    }
                    handler.postDelayed({
                        if (isActive && !isPausedForSpeech) startListeningOnce()
                    }, retryDelay)
                }

                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                    if (!text.isNullOrEmpty()) {
                        onFinalText(text)
                    } else if (isActive && !isPausedForSpeech) {
                        handler.postDelayed({ startListeningOnce() }, 400)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                    if (!partial.isNullOrEmpty()) {
                        onPartialText(partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }
    }

    private fun startListeningOnce() {
        if (!isActive || isPausedForSpeech) return
        ensureRecognizer()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.speechLang)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Tuned VAD silence thresholds for natural Hinglish conversational pauses
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
        }
        try {
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            handler.postDelayed({ if (isActive && !isPausedForSpeech) startListeningOnce() }, 800)
        }
    }
}
