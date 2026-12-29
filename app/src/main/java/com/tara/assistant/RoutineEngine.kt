package com.tara.assistant

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings

data class RoutineResult(
    val title: String,
    val message: String
)

/**
 * One-tap multi-step smart routines tailored for everyday phone flows.
 */
object RoutineEngine {

    fun run(context: Context, prefs: Prefs, executor: DeviceActionExecutor, key: String): RoutineResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val pending = prefs.getTasks().filter { !it.done }
        val userGreeting = if (prefs.userName.isNotBlank()) " ${prefs.userName}" else ""

        return when (key.lowercase()) {
            "good_morning", "morning" -> {
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.55).toInt(), 0)
                val taskText = if (pending.isEmpty()) {
                    "Aaj abhi koi pending task nahi hai — bilkul chill start!"
                } else {
                    "Aaj ke ${pending.size} pending tasks:\n" + pending.take(4).joinToString("\n") { "• ${it.title}" }
                }
                RoutineResult(
                    "Good Morning",
                    "Good morning$userGreeting! Umeed hai neend acchi aayi hogi. Volume comfortable set kar diya hai.\n\n$taskText"
                )
            }

            "study_mode", "study", "focus" -> {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                try {
                    context.startActivity(Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                } catch (_: Exception) {}
                RoutineResult(
                    "Study Mode",
                    "Focus mode ON$userGreeting! Media volume zero kar diya hai aur DND settings khol di hain. Chalo mann laga ke padhte hain!"
                )
            }

            "sleep_mode", "sleep", "good_night" -> {
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.15).toInt(), 0)
                executor.execute("toggle_flashlight", org.json.JSONObject().put("on", false))
                RoutineResult(
                    "Sleep Mode",
                    "Good night$userGreeting! Flashlight OFF aur volume low kar diya hai. Apna khayal rakhna, meethi neend aaye!"
                )
            }

            "relax_mode", "relax" -> {
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.35).toInt(), 0)
                RoutineResult(
                    "Relax Mode",
                    "Deep breath lo$userGreeting. Volume soft kar diya hai. Thoda paani pee lo aur bina kisi tension ke 5 minute rest karo — main yahin hoon."
                )
            }

            else -> RoutineResult("Routine", "Routine '$key' nahi mili. Try: Good Morning, Study Mode, Sleep Mode, ya Relax Mode.")
        }
    }
}
