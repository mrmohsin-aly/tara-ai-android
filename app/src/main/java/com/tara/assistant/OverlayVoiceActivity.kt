package com.tara.assistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent

/**
 * Lightweight translucent Activity used by TaraOverlayService to trigger Android
 * voice input while staying over the user's current screen.
 */
class OverlayVoiceActivity : Activity() {

    private val REQ_VOICE = 4041

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.speechLang)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Bolo: 'Wi-Fi on karo' / 'ye option on karo'")
        }
        try {
            startActivityForResult(intent, REQ_VOICE)
        } catch (_: Exception) {
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VOICE && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrEmpty()) {
                val cmd = Intent(this, TaraOverlayService::class.java).apply {
                    action = TaraOverlayService.ACTION_RUN_COMMAND
                    putExtra(TaraOverlayService.EXTRA_COMMAND, spoken)
                }
                startService(cmd)
            }
        }
        finish()
    }
}
