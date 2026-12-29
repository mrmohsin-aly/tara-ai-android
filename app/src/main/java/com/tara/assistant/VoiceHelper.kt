package com.tara.assistant

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/**
 * Picks the most natural-sounding female Indian English / Hindi TTS voice
 * and dynamically adapts speech rate & pitch to match the user's mood.
 */
object VoiceHelper {

    fun getBestFemaleVoices(tts: TextToSpeech): List<Voice> {
        val all = tts.voices ?: return emptyList()
        val indianOrEnglish = all.filter { v ->
            val lang = v.locale?.toLanguageTag()?.lowercase().orEmpty()
            lang.startsWith("hi-in") || lang.startsWith("en-in") || lang.startsWith("en-gb") || lang.startsWith("en-us")
        }
        val pool = if (indianOrEnglish.isNotEmpty()) indianOrEnglish else all.toList()
        return pool.sortedByDescending { scoreVoice(it) }
    }

    private fun scoreVoice(v: Voice): Int {
        var score = 0
        val name = v.name.lowercase()
        val tag = v.locale?.toLanguageTag()?.lowercase().orEmpty()

        when {
            tag.startsWith("en-in") -> score += 60
            tag.startsWith("hi-in") -> score += 55
            tag.startsWith("en-gb") -> score += 20
            tag.startsWith("en-us") -> score += 15
        }

        val femaleHints = listOf(
            "female", "woman", "ena", "enc", "ene", "eng", "hia", "hid", "hie",
            "lekha", "swara", "heera", "neerja", "aditi", "kavya", "priya", "ananya",
            "samantha", "aria", "jenny", "maya", "raveena"
        )
        if (femaleHints.any { name.contains(it) }) score += 50

        val maleHints = listOf("male", "man", "end", "enf", "hib", "hic", "rishi", "prabhat", "madhur")
        if (maleHints.any { name.contains("-$it") || name.contains("_$it") || name.contains(it) }) {
            score -= 45
        }

        if (v.quality >= Voice.QUALITY_HIGH) score += 25
        else if (v.quality >= Voice.QUALITY_NORMAL) score += 10
        if (!v.isNetworkConnectionRequired) score += 5
        if (name.contains("network") || name.contains("neural") || name.contains("natural")) score += 12

        return score
    }

    fun applyVoice(tts: TextToSpeech, prefs: Prefs, mood: UserMood = UserMood.NEUTRAL) {
        val voices = tts.voices
        if (!voices.isNullOrEmpty()) {
            val saved = prefs.voiceName
            val chosen = if (saved.isNotBlank()) voices.firstOrNull { it.name == saved } else null
            val target = chosen ?: getBestFemaleVoices(tts).firstOrNull()
            if (target != null) {
                try {
                    tts.voice = target
                } catch (_: Exception) {
                    tts.language = Locale("en", "IN")
                }
            } else {
                tts.language = Locale("en", "IN")
            }
        } else {
            tts.language = Locale("en", "IN")
        }

        // Expressive emotional prosody adjustment on top of user preference
        val (rateDelta, pitchDelta) = when (mood) {
            UserMood.LAUGHING, UserMood.EXCITED -> 0.05f to 0.05f
            UserMood.HAPPY -> 0.02f to 0.03f
            UserMood.STRESSED, UserMood.SAD -> -0.05f to -0.03f
            UserMood.TIRED -> -0.07f to -0.04f
            UserMood.NEUTRAL -> 0f to 0f
        }
        tts.setSpeechRate((prefs.voiceRate + rateDelta).coerceIn(0.75f, 1.28f))
        tts.setPitch((prefs.voicePitch + pitchDelta).coerceIn(0.85f, 1.32f))
    }

    fun friendlyLabel(v: Voice): String {
        val tag = v.locale?.displayName ?: v.locale?.toLanguageTag().orEmpty()
        val offline = if (v.isNetworkConnectionRequired) "Online" else "Offline"
        val shortName = v.name
            .replace("en-in-x-", "IN-")
            .replace("hi-in-x-", "HI-")
            .replace("-local", "")
            .replace("-network", "")
        return "$shortName · $tag ($offline)"
    }
}
