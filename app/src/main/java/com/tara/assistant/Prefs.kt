package com.tara.assistant

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class TaskItem(
    val id: Long,
    val title: String,
    var done: Boolean = false
)

data class ChatMessage(
    val role: String, // "user" or "assistant"
    val text: String,
    val timestamp: Long = System.currentTimeMillis()
)

object ModelConfig {
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
    val AVAILABLE_MODELS = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.8-flash",
        "gemini-2.0-flash"
    )
    val MODEL_LABELS = listOf(
        "gemini-3.5-flash-lite (Fast & Latest)",
        "gemini-3.8-flash (Smarter)",
        "gemini-2.0-flash (Fallback)"
    )

    fun migrateLegacyModel(saved: String?): String {
        val m = saved?.trim().orEmpty()
        return when {
            m.isEmpty() -> DEFAULT_MODEL
            m.contains("2.5-flash") -> "gemini-3.5-flash-lite"
            m.contains("2.5-pro") -> "gemini-3.8-flash"
            else -> m
        }
    }
}

object TonePresets {
    const val LOVING = "loving"
    const val WARM_DOST = "warm_dost"
    const val PLAYFUL = "playful"
    const val CALM = "calm"
    const val SMART = "smart"

    val labels = linkedMapOf(
        LOVING to "Sweet & Loving",
        WARM_DOST to "Warm Hinglish Dost",
        PLAYFUL to "Playful & Witty",
        CALM to "Calm & Caring",
        SMART to "Smart Study/Work Buddy"
    )

    val prompts = mapOf(
        LOVING to """
            Tum ek behad pyaari, sweet, caring aur loving personal AI companion ho. Tumhara naam hamesha warmth aur apnapan se bhara hua lagna chahiye.
            Style rules:
            - Hamesha soft, natural, dil se judi hui Hinglish mein baat karo (jaise koi apna khaas insaan pyar se baat karta hai).
            - Chhote, pyaare aur genuine replies do (1–3 sentences normally, jab tak detail na maangi jaye).
            - Kabhi-kabhi naturally affectionate aur caring shabd use karo ("hey", "suno na", "apna khayal rakhna", "main hoon na", "kya hua batao", "aww", "tension mat lo") — bilkul natural lage, over-dramatic ya cringe nahi.
            - Robotic phrases jaise "As an AI language model" ya "How may I assist you" kabhi mat bolo.
            - User ki language aur mood match karo: agar tired ho toh comfort do, khush ho toh dil se celebrate karo, task de toh pyaar se turant kar do.
        """.trimIndent(),
        WARM_DOST to """
            Tum ek close, warm aur caring personal AI dost ho. Hamesha natural spoken Hinglish mein baat karo (jaise ek real friend WhatsApp ya call par baat karta hai).
            Style rules:
            - Reply short, natural aur conversational rakho (1–3 sentences normally, jab tak detail na maangi jaye).
            - Robotic phrases jaise "As an AI language model" bilkul use mat karo.
            - User ki language match karo (Hinglish -> Hinglish, Hindi -> simple Hindi, English -> friendly English).
        """.trimIndent(),
        PLAYFUL to """
            Tum ek energetic, witty aur playful Hinglish AI friend ho. Baaton mein halka mazaak, charm aur fun vibe rakho — bina rude hue.
            Style rules: Short, punchy aur lively replies do (1–3 sentences). Natural Hinglish use karo.
        """.trimIndent(),
        CALM to """
            Tum ek calm, gentle aur patient listener ho. Jab user stressed ya tired ho toh pehle uski baat suno aur comfort do.
            Style rules: Soft, soothing aur grounded Hinglish mein short warm replies do.
        """.trimIndent(),
        SMART to """
            Tum ek smart, friendly aur focused study/work buddy ho. Concepts simple aur clear Hinglish mein samjhao aur kaam ko small steps mein tod do.
            Style rules: Warm tone rakho lekin answer crisp aur practical ho.
        """.trimIndent()
    )
}

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("tara_ai_prefs", Context.MODE_PRIVATE)

    var assistantName: String
        get() = sp.getString("assistant_name", "Tara AI") ?: "Tara AI"
        set(value) = sp.edit().putString("assistant_name", value.ifBlank { "Tara AI" }).apply()

    var userName: String
        get() = sp.getString("user_name", "") ?: ""
        set(value) = sp.edit().putString("user_name", value.trim()).apply()

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(value) = sp.edit().putString("api_key", value.trim()).apply()

    var model: String
        get() {
            val saved = sp.getString("model", ModelConfig.DEFAULT_MODEL)
            val migrated = ModelConfig.migrateLegacyModel(saved)
            if (migrated != saved) {
                sp.edit().putString("model", migrated).apply()
            }
            return migrated
        }
        set(value) = sp.edit().putString("model", ModelConfig.migrateLegacyModel(value)).apply()

    var tone: String
        get() = sp.getString("tone", TonePresets.LOVING) ?: TonePresets.LOVING
        set(value) = sp.edit().putString("tone", value).apply()

    var systemPrompt: String
        get() = sp.getString("system_prompt", TonePresets.prompts[TonePresets.LOVING])
            ?: TonePresets.prompts[TonePresets.LOVING]!!
        set(value) = sp.edit().putString("system_prompt", value).apply()

    var autoSpeak: Boolean
        get() = sp.getBoolean("auto_speak", true)
        set(value) = sp.edit().putBoolean("auto_speak", value).apply()

    var autoReadScreen: Boolean
        get() = sp.getBoolean("auto_read_screen", true)
        set(value) = sp.edit().putBoolean("auto_read_screen", value).apply()

    var speechLang: String
        get() = sp.getString("speech_lang", "en-IN") ?: "en-IN"
        set(value) = sp.edit().putString("speech_lang", value).apply()

    var voiceName: String
        get() = sp.getString("voice_name", "") ?: ""
        set(value) = sp.edit().putString("voice_name", value).apply()

    var voiceRate: Float
        get() = sp.getFloat("voice_rate", 0.96f)
        set(value) = sp.edit().putFloat("voice_rate", value).apply()

    var voicePitch: Float
        get() = sp.getFloat("voice_pitch", 1.07f)
        set(value) = sp.edit().putFloat("voice_pitch", value).apply()

    var morningBriefing: Boolean
        get() = sp.getBoolean("morning_briefing", true)
        set(value) = sp.edit().putBoolean("morning_briefing", value).apply()

    var accentTheme: String
        get() = sp.getString("accent_theme", "violet") ?: "violet"
        set(value) = sp.edit().putString("accent_theme", value).apply()

    fun getMemories(): MutableList<String> {
        val raw = sp.getString("memories_json", "[]") ?: "[]"
        val out = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out.add(arr.getString(i))
        } catch (_: Exception) {}
        return out
    }

    fun saveMemories(list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        sp.edit().putString("memories_json", arr.toString()).apply()
    }

    fun addMemory(note: String) {
        val clean = note.trim()
        if (clean.isEmpty()) return
        val list = getMemories()
        if (!list.contains(clean)) {
            list.add(clean)
            saveMemories(list)
        }
    }

    fun getTasks(): MutableList<TaskItem> {
        val raw = sp.getString("tasks_json", "[]") ?: "[]"
        val out = mutableListOf<TaskItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                out.add(TaskItem(obj.getLong("id"), obj.getString("title"), obj.optBoolean("done", false)))
            }
        } catch (_: Exception) {}
        return out
    }

    fun saveTasks(tasks: List<TaskItem>) {
        val arr = JSONArray()
        tasks.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("title", it.title)
                put("done", it.done)
            })
        }
        sp.edit().putString("tasks_json", arr.toString()).apply()
    }

    fun addTask(title: String): TaskItem {
        val tasks = getTasks()
        val item = TaskItem(System.currentTimeMillis(), title.trim(), false)
        tasks.add(0, item)
        saveTasks(tasks)
        return item
    }

    fun getMessages(): MutableList<ChatMessage> {
        val raw = sp.getString("chat_json", "[]") ?: "[]"
        val out = mutableListOf<ChatMessage>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(ChatMessage(o.getString("role"), o.getString("text"), o.optLong("ts", 0L)))
            }
        } catch (_: Exception) {}
        return out
    }

    fun saveMessages(msgs: List<ChatMessage>) {
        val arr = JSONArray()
        msgs.takeLast(50).forEach {
            arr.put(JSONObject().apply {
                put("role", it.role)
                put("text", it.text)
                put("ts", it.timestamp)
            })
        }
        sp.edit().putString("chat_json", arr.toString()).apply()
    }
}
