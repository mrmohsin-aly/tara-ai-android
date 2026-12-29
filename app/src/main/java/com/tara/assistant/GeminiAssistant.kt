package com.tara.assistant

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

data class AssistantTurn(
    val reply: String,
    val actions: List<Pair<String, JSONObject>> = emptyList(),
    val detectedMood: UserMood = UserMood.NEUTRAL
)

class GeminiAssistant(private val prefs: Prefs) {

    private fun buildSystemPrompt(
        screenContext: String?,
        mood: UserMood,
        relevantMemories: List<String>
    ): String {
        val sb = StringBuilder()
        sb.append("Tumhara naam \"").append(prefs.assistantName).append("\" hai.\n\n")
        sb.append(prefs.systemPrompt).append("\n\n")
        if (prefs.userName.isNotBlank()) {
            sb.append("User ka naam \"").append(prefs.userName).append("\" hai. Kabhi-kabhi pyaar se unka naam le kar baat karo.\n\n")
        }
        sb.append("DETECTED USER MOOD: ").append(mood.emoji).append(" ").append(mood.label)
            .append("\nMood instruction: ").append(mood.hint).append("\n\n")
        val memories = if (relevantMemories.isNotEmpty()) relevantMemories else prefs.getMemories()
        if (memories.isNotEmpty()) {
            sb.append("User ke baare mein relevant yaad rakhne wali baatein:\n")
            memories.forEach { sb.append("- ").append(it).append("\n") }
            sb.append("\n")
        }
        val tasks = prefs.getTasks().filter { !it.done }
        if (tasks.isNotEmpty()) {
            sb.append("Current pending tasks:\n")
            tasks.take(10).forEach { sb.append("- ").append(it.title).append("\n") }
            sb.append("\n")
        }
        if (!screenContext.isNullOrBlank()) {
            sb.append("LIVE SCREEN SNAPSHOT (abhi user ke phone par ye dikh raha hai):\n")
            sb.append(screenContext.take(2500)).append("\n\n")
        }
        sb.append("""
            Tum user ke Android phone par tasks aur screen actions execute kar sakti ho.
            ALWAYS respond in valid JSON object ONLY (no markdown fences) with this exact shape:
            {"reply":"short sweet loving Hinglish reply to speak to user","actions":[{"name":"action_name","args":{}}]}

            Available actions (use empty [] if just chatting):
            - read_screen: {} (reads active screen text and [toggle ON/OFF] states)
            - toggle_option: {"label":"option name on screen","state":"on"|"off"|"toggle"} (PREFERRED for switches/toggles/checkboxes like Wi-Fi, Bluetooth, Dark theme, Notifications, Airplane mode, etc.)
            - tap_text: {"text":"button label on screen"}
            - type_text: {"text":"text to type in focused input"}
            - scroll_screen: {"direction":"down"|"up"|"left"|"right"}
            - press_back: {}
            - press_home: {}
            - open_recents: {}
            - open_notifications: {}
            - take_screenshot: {}
            - open_app: {"app_name":"YouTube"}
            - open_url: {"url":"https://..."}
            - search_web: {"query":"..."}
            - set_alarm: {"hour":7,"minute":30,"label":"Wake up"}
            - set_timer: {"seconds":120,"label":"Chai"}
            - toggle_flashlight: {"on":true|false}
            - adjust_volume: {"direction":"up"|"down"|"mute"|"unmute"}
            - open_settings: {"page":"wifi"|"bluetooth"|"accessibility"|"display"|"main"}
            - add_task: {"title":"task text"}
            - list_tasks: {}
            - complete_task: {"title":"matching words"}
            - save_memory: {"note":"fact to remember"}
            - run_routine: {"routine":"good_morning"|"study_mode"|"sleep_mode"|"relax_mode"}
        """.trimIndent())
        return sb.toString()
    }

    suspend fun ask(
        userText: String,
        history: List<ChatMessage>,
        screenContext: String?,
        relevantMemories: List<String> = emptyList()
    ): AssistantTurn = withContext(Dispatchers.IO) {
        val detectedMood = MoodDetector.detect(userText)
        val key = prefs.apiKey.trim()
        if (key.isEmpty()) {
            return@withContext offlineDemoTurn(userText, screenContext).copy(detectedMood = detectedMood)
        }

        // Build ordered model candidates so deprecated models auto-fallback cleanly
        val primary = ModelConfig.migrateLegacyModel(prefs.model)
        val candidates = linkedSetOf(primary).apply {
            addAll(ModelConfig.AVAILABLE_MODELS)
        }.toMutableList()

        var lastError = ""
        val tried = mutableSetOf<String>()

        while (candidates.isNotEmpty()) {
            val model = candidates.removeAt(0)
            if (!tried.add(model)) continue

            val result = callModel(model, key, history, screenContext, detectedMood, relevantMemories)
            if (result.isSuccess) {
                if (model != prefs.model) {
                    prefs.model = model
                }
                return@withContext result.getOrThrow().copy(detectedMood = detectedMood)
            }

            val err = result.exceptionOrNull()?.message.orEmpty()
            lastError = err

            // If DNS/network error, no point retrying other models
            if (err.contains("NETWORK_DOWN:")) {
                return@withContext AssistantTurn(
                    "Aww, abhi internet ya network connect nahi ho pa raha. Wi-Fi ya mobile data check karke ek baar phir bolo na!"
                )
            }

            // If Gemini suggests a newer replacement model in the error message, try it immediately
            val suggested = Regex("models/([a-zA-Z0-9._-]+)").findAll(err)
                .map { it.groupValues[1] }
                .firstOrNull { it != model && !tried.contains(it) }
            if (suggested != null) {
                candidates.add(0, suggested)
            }

            // Only keep falling back for deprecated/unavailable model errors
            val shouldFallback = err.contains("no longer available", ignoreCase = true) ||
                err.contains("not found", ignoreCase = true) ||
                err.contains("not supported", ignoreCase = true) ||
                err.contains("HTTP 404")
            if (!shouldFallback) {
                break
            }
        }

        AssistantTurn("Oops, Gemini se connect karne mein dikkat aa gayi: $lastError")
    }

    private fun callModel(
        modelName: String,
        apiKey: String,
        history: List<ChatMessage>,
        screenContext: String?,
        mood: UserMood,
        relevantMemories: List<String>
    ): Result<AssistantTurn> {
        val model = URLEncoder.encode(modelName, "UTF-8")
        val encodedKey = URLEncoder.encode(apiKey, "UTF-8")
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$encodedKey"

        val contents = JSONArray()
        history.takeLast(14).forEach { msg ->
            contents.put(JSONObject().apply {
                put("role", if (msg.role == "user") "user" else "model")
                put("parts", JSONArray().put(JSONObject().put("text", msg.text)))
            })
        }

        val body = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", buildSystemPrompt(screenContext, mood, relevantMemories))))
            })
            put("contents", contents)
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.8)
                put("topP", 0.92)
                put("maxOutputTokens", 512)
                put("responseMimeType", "application/json")
            })
        }

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 30000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }

        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body.toString())
                writer.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseStr = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }

            if (code !in 200..299) {
                val errMsg = try {
                    JSONObject(responseStr).optJSONObject("error")?.optString("message")
                } catch (_: Exception) { null } ?: "HTTP $code"
                return Result.failure(Exception(errMsg))
            }

            val rawText = JSONObject(responseStr)
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.trim()
                ?: return Result.failure(Exception("Gemini se empty response aaya."))

            Result.success(parseAssistantJson(rawText))
        } catch (_: UnknownHostException) {
            Result.failure(Exception("NETWORK_DOWN: No internet or DNS issue"))
        } catch (e: Exception) {
            Result.failure(Exception(e.message ?: "unknown error"))
        } finally {
            conn.disconnect()
        }
    }

    private fun parseAssistantJson(raw: String): AssistantTurn {
        val cleaned = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return try {
            val obj = JSONObject(cleaned)
            val reply = obj.optString("reply").ifBlank { "Ho gaya!" }
            val arr = obj.optJSONArray("actions") ?: JSONArray()
            val list = mutableListOf<Pair<String, JSONObject>>()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val name = a.optString("name").trim()
                if (name.isNotEmpty()) {
                    list.add(name to (a.optJSONObject("args") ?: JSONObject()))
                }
            }
            AssistantTurn(reply, list)
        } catch (_: Exception) {
            AssistantTurn(cleaned)
        }
    }

    private fun offlineDemoTurn(userText: String, screenContext: String?): AssistantTurn {
        val t = userText.lowercase()
        return when {
            t.contains("screen") && (t.contains("read") || t.contains("kya") || t.contains("dekh")) -> {
                if (screenContext.isNullOrBlank()) {
                    AssistantTurn(
                        "Main screen read karne ke liye bilkul ready hoon! Bas Settings se Accessibility ON kar do.",
                        listOf("read_screen" to JSONObject())
                    )
                } else {
                    AssistantTurn("Ye rahi tumhari screen ki details:\n$screenContext")
                }
            }
            t.contains("flashlight on") || t.contains("torch on") ->
                AssistantTurn("Flashlight on kar di hai, dekho!", listOf("toggle_flashlight" to JSONObject().put("on", true)))
            t.contains("flashlight off") || t.contains("torch off") ->
                AssistantTurn("Flashlight band kar di.", listOf("toggle_flashlight" to JSONObject().put("on", false)))
            t.contains("scroll down") || t.contains("neeche scroll") ->
                AssistantTurn("Neeche scroll kar rahi hoon.", listOf("scroll_screen" to JSONObject().put("direction", "down")))
            t.contains("scroll up") || t.contains("upar scroll") ->
                AssistantTurn("Upar scroll kar rahi hoon.", listOf("scroll_screen" to JSONObject().put("direction", "up")))
            t.contains("back") && t.length < 18 ->
                AssistantTurn("Back ja rahi hoon.", listOf("press_back" to JSONObject()))
            t.contains("home") && t.length < 18 ->
                AssistantTurn("Home screen par chalte hain.", listOf("press_home" to JSONObject()))
            t.contains("youtube") && (t.contains("khol") || t.contains("open")) ->
                AssistantTurn("YouTube khol rahi hoon!", listOf("open_app" to JSONObject().put("app_name", "YouTube")))
            t.contains("whatsapp") && (t.contains("khol") || t.contains("open")) ->
                AssistantTurn("WhatsApp khol rahi hoon!", listOf("open_app" to JSONObject().put("app_name", "WhatsApp")))
            t.contains("camera") && (t.contains("khol") || t.contains("open")) ->
                AssistantTurn("Camera khol rahi hoon!", listOf("open_app" to JSONObject().put("app_name", "Camera")))
            t.startsWith("task ") || t.contains("add task") -> {
                val title = userText.replace(Regex("(?i)(add task|task add karo|task)"), "").trim().ifBlank { userText }
                AssistantTurn("Task add kar diya hai!", listOf("add_task" to JSONObject().put("title", title)))
            }
            Regex("(?i)^(.+?)\\s+(on|off|chalu|band)(\\s+karo|\\s+kardo|\\s+kar\\s+do)?$").find(t) != null -> {
                val m = Regex("(?i)^(.+?)\\s+(on|off|chalu|band)(\\s+karo|\\s+kardo|\\s+kar\\s+do)?$").find(t)!!
                val label = m.groupValues[1].trim()
                val rawState = m.groupValues[2].lowercase()
                val state = if (rawState == "on" || rawState == "chalu") "on" else "off"
                AssistantTurn(
                    "$label ko ${state.uppercase()} kar rahi hoon!",
                    listOf("toggle_option" to JSONObject().put("label", label).put("state", state))
                )
            }
            else -> AssistantTurn(
                "Hey suno na! Abhi main Demo Mode mein hoon — basic commands jaise 'YouTube kholo', 'flashlight on', 'screen read karo' seedhe chal jayengi. Pyaari live baatein aur smart control ke liye Settings mein apni Gemini API key daal do."
            )
        }
    }
}
