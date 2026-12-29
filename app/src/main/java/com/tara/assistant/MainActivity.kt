package com.tara.assistant

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.view.LayoutInflater
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var prefs: Prefs
    private lateinit var assistant: GeminiAssistant
    private lateinit var executor: DeviceActionExecutor
    private lateinit var memoryStore: SmartMemoryStore
    private lateinit var handsFree: HandsFreeVoiceManager
    private lateinit var adapter: ChatAdapter
    private val messages = mutableListOf<ChatMessage>()
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var lastMood: UserMood = UserMood.NEUTRAL
    private var orbAnimator: ObjectAnimator? = null

    private lateinit var ivOrb: ImageView
    private lateinit var tvTitle: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvAccessStatus: TextView
    private lateinit var btnEnableAccess: Button
    private lateinit var rvChat: RecyclerView
    private lateinit var etMessage: EditText
    private lateinit var btnSend: Button
    private lateinit var chipFloatingOrb: Button
    private lateinit var chipHandsFree: Button

    private val speechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrEmpty()) {
                sendUserMessage(spoken)
            }
        }
    }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchVoiceInput()
        else Toast.makeText(this, "Mic permission zaroori hai voice input ke liye.", Toast.LENGTH_SHORT).show()
    }

    private val handsFreePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startHandsFreeInternal()
        else Toast.makeText(this, "Hands-Free voice ke liye Mic permission zaroori hai.", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        val headerContainer = findViewById<View>(R.id.headerContainer)
        val composerContainer = findViewById<View>(R.id.composerContainer)
        val rootLayout = findViewById<View>(R.id.rootLayout)
        val baseHeaderTop = headerContainer.paddingTop
        val baseComposerBottom = composerContainer.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val sysBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            headerContainer.setPadding(
                headerContainer.paddingLeft,
                baseHeaderTop + sysBars.top,
                headerContainer.paddingRight,
                headerContainer.paddingBottom
            )
            val bottomInset = maxOf(sysBars.bottom, ime.bottom)
            composerContainer.setPadding(
                composerContainer.paddingLeft,
                composerContainer.paddingTop,
                composerContainer.paddingRight,
                baseComposerBottom + bottomInset
            )
            insets
        }

        prefs = Prefs(this)
        memoryStore = SmartMemoryStore(this).apply { migrateLegacy(prefs) }
        assistant = GeminiAssistant(prefs)
        executor = DeviceActionExecutor(this, prefs)
        tts = TextToSpeech(this, this)

        ivOrb = findViewById(R.id.ivOrb)
        tvTitle = findViewById(R.id.tvTitle)
        tvStatus = findViewById(R.id.tvStatus)
        tvAccessStatus = findViewById(R.id.tvAccessStatus)
        btnEnableAccess = findViewById(R.id.btnEnableAccess)
        rvChat = findViewById(R.id.rvChat)
        etMessage = findViewById(R.id.etMessage)
        btnSend = findViewById(R.id.btnSend)
        chipFloatingOrb = findViewById(R.id.chipFloatingOrb)
        chipHandsFree = findViewById(R.id.chipHandsFree)

        startOrbAnimation(fast = false)

        // Tap orb to barge-in (stop speaking immediately!)
        ivOrb.setOnClickListener {
            tts?.stop()
            if (handsFree.isActive) {
                handsFree.resumeAfterSpeaking()
                Toast.makeText(this, "Bolo, sun rahi hoon!", Toast.LENGTH_SHORT).show()
            } else {
                updateHeaderAndAccessStatus()
            }
        }

        handsFree = HandsFreeVoiceManager(
            context = this,
            prefs = prefs,
            onPartialText = { partial -> runOnUiThread { etMessage.setText(partial) } },
            onFinalText = { spoken ->
                runOnUiThread {
                    etMessage.setText("")
                    // Voice barge-in keyword
                    if (spoken.lowercase() in listOf("ruko", "stop", "chup", "quiet")) {
                        tts?.stop()
                        tvStatus.text = "Chup ho gayi · Listening..."
                        handsFree.resumeAfterSpeaking()
                    } else {
                        sendUserMessage(spoken)
                    }
                }
            },
            onStateChanged = { listening, status ->
                runOnUiThread {
                    tvStatus.text = status
                    startOrbAnimation(fast = listening)
                }
            }
        )

        messages.addAll(prefs.getMessages())
        if (messages.isEmpty()) {
            val name = prefs.assistantName.replace(Regex("(?i)\\s*ai$"), "")
            messages.add(
                ChatMessage(
                    "assistant",
                    "Hey! Main $name hoon — tumhari apni sweet assistant. Ab Hands-Free voice, Mood awareness, Smart Memory, aur One-Tap Routines sab ready hain!\n\nPyaar se kuch bhi bolo ya upar se try karo."
                )
            )
            prefs.saveMessages(messages)
        }

        adapter = ChatAdapter(messages) { speak(it, lastMood) }
        rvChat.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        rvChat.adapter = adapter

        btnSend.setOnClickListener {
            val txt = etMessage.text.toString().trim()
            if (txt.isNotEmpty()) {
                etMessage.setText("")
                sendUserMessage(txt)
            }
        }

        findViewById<Button>(R.id.btnMic).setOnClickListener {
            // Instant barge-in: stop TTS when user taps mic
            tts?.stop()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED
            ) {
                launchVoiceInput()
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }

        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettingsDialog() }
        findViewById<Button>(R.id.btnTasks).setOnClickListener { showTasksDialog() }
        btnEnableAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        chipHandsFree.setOnClickListener { toggleHandsFree() }
        chipFloatingOrb.setOnClickListener { toggleFloatingOrb() }
        findViewById<Button>(R.id.chipBankMode).setOnClickListener { toggleBankMode() }
        findViewById<Button>(R.id.chipRoutines).setOnClickListener { showRoutinesDialog() }
        findViewById<Button>(R.id.chipMemory).setOnClickListener { showMemoryDialog() }
        findViewById<Button>(R.id.chipReadScreen).setOnClickListener { sendUserMessage("Screen read karo aur batao kya dikh raha hai") }
        findViewById<Button>(R.id.chipYouTube).setOnClickListener { sendUserMessage("YouTube kholo") }
        findViewById<Button>(R.id.chipFlash).setOnClickListener {
            val res = executor.execute("toggle_flashlight", JSONObject())
            appendMessage("assistant", res.message)
        }
        findViewById<Button>(R.id.chipMood).setOnClickListener { sendUserMessage("Hey, aaj ka mood check karo aur thoda cheer up karo") }

        applyAccentTheme()
        MorningBriefingReceiver.schedule(this, prefs.morningBriefing)
        updateHeaderAndAccessStatus()
    }

    private fun toggleBankMode() {
        if (TaraAccessibilityService.isEnabled()) {
            val paused = TaraAccessibilityService.pauseForBankMode()
            if (TaraOverlayService.isRunning) {
                stopService(Intent(this, TaraOverlayService::class.java))
            }
            if (paused) {
                Toast.makeText(
                    this,
                    "Bank Mode ON: Accessibility & Orb paused! Ab UPI/Bank apps safe use karo.",
                    Toast.LENGTH_LONG
                ).show()
                appendMessage("assistant", "Bank Mode ON kar diya! Accessibility aur Floating Orb dono pause hain — aaraam se apna banking/UPI kaam karo.")
            } else {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        } else {
            Toast.makeText(this, "Bank payment ho gayi? Yahan se Tara Accessibility wapas ON karo.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        updateHeaderAndAccessStatus()
    }

    private fun applyAccentTheme() {
        val bg = when (prefs.accentTheme) {
            "oled" -> android.graphics.Color.parseColor("#000000")
            "rose" -> android.graphics.Color.parseColor("#110A14")
            "teal" -> android.graphics.Color.parseColor("#071114")
            else -> ContextCompat.getColor(this, R.color.bg_dark)
        }
        val accent = when (prefs.accentTheme) {
            "rose" -> ContextCompat.getColor(this, R.color.accent_pink)
            "teal" -> ContextCompat.getColor(this, R.color.accent_teal)
            else -> ContextCompat.getColor(this, R.color.accent_violet)
        }
        findViewById<View>(R.id.rootLayout).setBackgroundColor(bg)
        findViewById<View>(R.id.composerContainer).setBackgroundColor(bg)
        btnSend.backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
        findViewById<Button>(R.id.btnSettings).backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
    }

    private fun exportBackupJson() {
        val root = JSONObject().apply {
            put("app", "Tara AI")
            put("version", "4.1.0")
            put("exported_at", System.currentTimeMillis())
            put("assistant_name", prefs.assistantName)
            put("user_name", prefs.userName)
            put("tone", prefs.tone)
            put("tasks", org.json.JSONArray().apply {
                prefs.getTasks().forEach {
                    put(JSONObject().put("title", it.title).put("done", it.done))
                }
            })
            put("memories", org.json.JSONArray().apply {
                memoryStore.getAll().forEach {
                    put(JSONObject().put("category", it.category).put("note", it.note))
                }
            })
            put("chats", org.json.JSONArray().apply {
                messages.forEach {
                    put(JSONObject().put("role", it.role).put("text", it.text).put("ts", it.timestamp))
                }
            })
        }
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_SUBJECT, "TaraAI-backup.json")
            putExtra(Intent.EXTRA_TEXT, root.toString(2))
        }
        startActivity(Intent.createChooser(share, "Save or Share Tara AI Backup"))
    }

    private fun startOrbAnimation(fast: Boolean) {
        orbAnimator?.cancel()
        val scale = if (fast) 1.16f else 1.07f
        val duration = if (fast) 650L else 2200L
        orbAnimator = ObjectAnimator.ofPropertyValuesHolder(
            ivOrb,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, scale),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, scale)
        ).apply {
            this.duration = duration
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun toggleHandsFree() {
        if (handsFree.isActive) {
            handsFree.stop()
            chipHandsFree.text = "Hands-Free: OFF"
            startOrbAnimation(fast = false)
            updateHeaderAndAccessStatus()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startHandsFreeInternal()
        } else {
            handsFreePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startHandsFreeInternal() {
        handsFree.start()
        chipHandsFree.text = "Hands-Free: ON"
        val aecNote = if (handsFree.hasHardwareAec) " (AEC active)" else ""
        Toast.makeText(this, "Hands-Free ON$aecNote — ab bina tap kiye bolo!", Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        updateHeaderAndAccessStatus()
    }

    private fun toggleFloatingOrb() {
        if (TaraOverlayService.isRunning) {
            stopService(Intent(this, TaraOverlayService::class.java))
            chipFloatingOrb.text = "Floating Orb: OFF"
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Pehle 'Display over other apps' permission allow karo!", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }
        val svcIntent = Intent(this, TaraOverlayService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svcIntent)
        } else {
            startService(svcIntent)
        }
        chipFloatingOrb.text = "Floating Orb: ON"
        Toast.makeText(this, "Floating Orb ON! Double-tap Orb se direct voice chalega.", Toast.LENGTH_LONG).show()
    }

    private fun updateHeaderAndAccessStatus() {
        tvTitle.text = prefs.assistantName
        val mode = if (prefs.apiKey.isBlank()) "Demo Mode" else prefs.model
        val toneLabel = TonePresets.labels[prefs.tone] ?: "Custom"
        tvStatus.text = "${lastMood.emoji} ${lastMood.label} · $mode · $toneLabel"

        if (::chipFloatingOrb.isInitialized) {
            chipFloatingOrb.text = if (TaraOverlayService.isRunning) "Floating Orb: ON" else "Floating Orb: OFF"
        }
        if (::chipHandsFree.isInitialized) {
            chipHandsFree.text = if (::handsFree.isInitialized && handsFree.isActive) "Hands-Free: ON" else "Hands-Free: OFF"
        }

        val enabled = TaraAccessibilityService.isEnabled()
        if (enabled) {
            tvAccessStatus.text = "Live Screen Control ON (Passwords Masked)"
            btnEnableAccess.text = "Manage"
        } else {
            tvAccessStatus.text = "Live Screen Control OFF — Enable Accessibility"
            btnEnableAccess.text = "Enable"
        }
    }

    private fun launchVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.speechLang)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Bolo na, main sun rahi hoon...")
        }
        try {
            speechLauncher.launch(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Speech recognizer available nahi hai is device par.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendUserMessage(text: String) {
        appendMessage("user", text)
        btnSend.isEnabled = false
        lastMood = MoodDetector.detect(text)
        tvStatus.text = "${lastMood.emoji} Soch rahi hoon..."
        startOrbAnimation(fast = true)

        val screenSnapshot = if (prefs.autoReadScreen && TaraAccessibilityService.isEnabled()) {
            TaraAccessibilityService.instance?.readScreenSummary()
        } else null

        val relevantMemories = memoryStore.getRelevant(text, limit = 8).map {
            "[${it.category}] ${it.note}"
        }

        lifecycleScope.launch {
            val turn = assistant.ask(text, messages, screenSnapshot, relevantMemories)
            lastMood = turn.detectedMood
            val actionNotes = mutableListOf<String>()

            turn.actions.forEach { (actionName, args) ->
                val result = executor.execute(actionName, args)
                if (!result.ok || actionName == "list_tasks" || actionName == "read_screen" || actionName == "run_routine") {
                    actionNotes.add(result.message)
                } else {
                    actionNotes.add("✓ ${result.message}")
                }
            }

            val finalText = buildString {
                append(turn.reply)
                if (actionNotes.isNotEmpty()) {
                    append("\n\n")
                    append(actionNotes.joinToString("\n"))
                }
            }.trim()

            appendMessage("assistant", finalText)
            btnSend.isEnabled = true
            startOrbAnimation(fast = false)
            updateHeaderAndAccessStatus()

            if (prefs.autoSpeak) {
                if (handsFree.isActive) handsFree.pauseWhileSpeaking()
                speak(turn.reply, turn.detectedMood)
            } else if (handsFree.isActive) {
                handsFree.resumeAfterSpeaking()
            }
        }
    }

    private fun appendMessage(role: String, text: String) {
        messages.add(ChatMessage(role, text))
        prefs.saveMessages(messages)
        adapter.notifyItemInserted(messages.size - 1)
        rvChat.scrollToPosition(messages.size - 1)
    }

    private fun showRoutinesDialog() {
        val options = arrayOf(
            "☀️  Good Morning (Volume + Tasks recap)",
            "📚  Study / Focus Mode (Mute + DND)",
            "🌙  Sleep Mode (Low Vol + Flashlight OFF)",
            "💜  Relax Mode (Soft Vol + Breathing)"
        )
        val keys = arrayOf("good_morning", "study_mode", "sleep_mode", "relax_mode")
        AlertDialog.Builder(this)
            .setTitle("One-Tap Routines")
            .setItems(options) { _, which ->
                val res = RoutineEngine.run(this, prefs, executor, keys[which])
                appendMessage("assistant", res.message)
                if (prefs.autoSpeak) speak(res.message, UserMood.HAPPY)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showMemoryDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 12)
        }
        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val etNew = EditText(this).apply {
            hint = "Jaise: Mujhe masala chai pasand hai"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnAdd = Button(this).apply { text = "Save" }
        inputRow.addView(etNew)
        inputRow.addView(btnAdd)
        container.addView(inputRow)

        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                520
            )
            addView(listContainer)
        }
        container.addView(scroll)

        fun renderList() {
            listContainer.removeAllViews()
            val all = memoryStore.getAll()
            if (all.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "Abhi koi smart memory save nahi hai. Upar add karo ya chat mein bolo 'yaad rakhna ...'!"
                    setPadding(0, 20, 0, 8)
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                })
                return
            }
            all.forEach { entry ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 10, 0, 10)
                }
                val tv = TextView(this).apply {
                    text = "[${entry.category}] ${entry.note}"
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val del = TextView(this).apply {
                    text = "Delete"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@MainActivity, R.color.error_red))
                    setPadding(16, 0, 0, 0)
                    setOnClickListener {
                        memoryStore.delete(entry.id)
                        renderList()
                    }
                }
                row.addView(tv)
                row.addView(del)
                listContainer.addView(row)
            }
        }
        renderList()

        btnAdd.setOnClickListener {
            val txt = etNew.text.toString().trim()
            if (txt.isNotEmpty()) {
                memoryStore.addOrUpdate(txt)
                etNew.setText("")
                renderList()
            }
        }

        AlertDialog.Builder(this)
            .setTitle("Smart Long-Term Memory (${memoryStore.getAll().size})")
            .setView(container)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showTasksDialog() {
        val tasks = prefs.getTasks()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 12)
        }

        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val etNew = EditText(this).apply {
            hint = "Naya task likho..."
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnAdd = Button(this).apply { text = "Add" }
        inputRow.addView(etNew)
        inputRow.addView(btnAdd)
        container.addView(inputRow)

        val tvList = TextView(this).apply {
            textSize = 14f
            setPadding(0, 24, 0, 8)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        fun refreshText() {
            val current = prefs.getTasks()
            tvList.text = if (current.isEmpty()) {
                "Abhi koi task nahi hai. Pyaar se bolo ya upar add karo!"
            } else {
                current.joinToString("\n\n") { (if (it.done) "✅ " else "⬜ ") + it.title }
            }
        }
        refreshText()
        container.addView(tvList)

        btnAdd.setOnClickListener {
            val t = etNew.text.toString().trim()
            if (t.isNotEmpty()) {
                prefs.addTask(t)
                etNew.setText("")
                refreshText()
            }
        }

        AlertDialog.Builder(this)
            .setTitle("Tasks (${tasks.count { !it.done }} pending)")
            .setView(container)
            .setPositiveButton("Close", null)
            .setNeutralButton("Clear Done") { _, _ ->
                prefs.saveTasks(prefs.getTasks().filter { !it.done })
            }
            .show()
    }

    private fun showSettingsDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val etName = view.findViewById<EditText>(R.id.etName)
        val etUserName = view.findViewById<EditText>(R.id.etUserName)
        val etApiKey = view.findViewById<EditText>(R.id.etApiKey)
        val spModel = view.findViewById<Spinner>(R.id.spModel)
        val spTone = view.findViewById<Spinner>(R.id.spTone)
        val spVoice = view.findViewById<Spinner>(R.id.spVoice)
        val btnTestVoice = view.findViewById<Button>(R.id.btnTestVoice)
        val etSystemPrompt = view.findViewById<EditText>(R.id.etSystemPrompt)
        val swAutoSpeak = view.findViewById<SwitchMaterial>(R.id.swAutoSpeak)
        val swAutoScreen = view.findViewById<SwitchMaterial>(R.id.swAutoScreen)
        val spTheme = view.findViewById<Spinner>(R.id.spTheme)
        val swMorningBriefing = view.findViewById<SwitchMaterial>(R.id.swMorningBriefing)
        val btnOpenAccess = view.findViewById<Button>(R.id.btnOpenAccessibility)
        val btnExportBackup = view.findViewById<Button>(R.id.btnExportBackup)
        val btnClearChat = view.findViewById<Button>(R.id.btnClearChat)

        val themeKeys = listOf("violet", "rose", "teal", "oled")
        val themeLabels = listOf("Violet Glow", "Rose Pink", "Ocean Teal", "Pure Black OLED")
        spTheme.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, themeLabels)
        spTheme.setSelection(themeKeys.indexOf(prefs.accentTheme).coerceAtLeast(0))
        swMorningBriefing.isChecked = prefs.morningBriefing

        btnExportBackup.setOnClickListener { exportBackupJson() }

        val models = ModelConfig.AVAILABLE_MODELS
        spModel.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, ModelConfig.MODEL_LABELS)
        spModel.setSelection(models.indexOf(prefs.model).coerceAtLeast(0))

        val toneKeys = TonePresets.labels.keys.toList()
        val toneNames = toneKeys.map { TonePresets.labels[it] ?: it }
        spTone.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, toneNames)
        var initialToneCallbackSkipped = false
        spTone.setSelection(toneKeys.indexOf(prefs.tone).coerceAtLeast(0))
        spTone.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!initialToneCallbackSkipped) {
                    initialToneCallbackSkipped = true
                    return
                }
                etSystemPrompt.setText(TonePresets.prompts[toneKeys[pos]] ?: "")
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val voiceList: List<Voice> = if (ttsReady && tts != null) {
            VoiceHelper.getBestFemaleVoices(tts!!).take(12)
        } else emptyList()
        val voiceLabels = if (voiceList.isNotEmpty()) {
            listOf("Auto (Best Natural Female)") + voiceList.map { VoiceHelper.friendlyLabel(it) }
        } else {
            listOf("Auto (Best Natural Female)")
        }
        spVoice.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voiceLabels)
        val savedVoiceIdx = voiceList.indexOfFirst { it.name == prefs.voiceName }
        spVoice.setSelection(if (savedVoiceIdx >= 0) savedVoiceIdx + 1 else 0)

        btnTestVoice.setOnClickListener {
            val selectedIdx = spVoice.selectedItemPosition
            val tempVoiceName = if (selectedIdx > 0 && selectedIdx - 1 < voiceList.size) {
                voiceList[selectedIdx - 1].name
            } else ""
            val oldVoice = prefs.voiceName
            prefs.voiceName = tempVoiceName
            speak("Hey suno na, kaisi lagi meri nayi aawaz? Main hamesha tumhare saath hoon.", UserMood.HAPPY)
            prefs.voiceName = oldVoice
        }

        etName.setText(prefs.assistantName)
        etUserName.setText(prefs.userName)
        etApiKey.setText(prefs.apiKey)
        etSystemPrompt.setText(prefs.systemPrompt)
        swAutoSpeak.isChecked = prefs.autoSpeak
        swAutoScreen.isChecked = prefs.autoReadScreen

        btnOpenAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Tara AI Settings")
            .setView(view)
            .setPositiveButton("Save") { _, _ ->
                prefs.assistantName = etName.text.toString().trim()
                prefs.userName = etUserName.text.toString().trim()
                prefs.apiKey = etApiKey.text.toString().trim()
                prefs.model = models[spModel.selectedItemPosition]
                prefs.tone = toneKeys[spTone.selectedItemPosition]
                val vPos = spVoice.selectedItemPosition
                prefs.voiceName = if (vPos > 0 && vPos - 1 < voiceList.size) {
                    voiceList[vPos - 1].name
                } else ""
                prefs.systemPrompt = etSystemPrompt.text.toString().trim()
                    .ifBlank { TonePresets.prompts[TonePresets.LOVING]!! }
                prefs.autoSpeak = swAutoSpeak.isChecked
                prefs.autoReadScreen = swAutoScreen.isChecked
                prefs.accentTheme = themeKeys[spTheme.selectedItemPosition]
                prefs.morningBriefing = swMorningBriefing.isChecked
                MorningBriefingReceiver.schedule(this, prefs.morningBriefing)
                applyAccentTheme()
                tts?.let { VoiceHelper.applyVoice(it, prefs, lastMood) }
                updateHeaderAndAccessStatus()
                Toast.makeText(this, "Settings saved!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .create()

        btnClearChat.setOnClickListener {
            messages.clear()
            prefs.saveMessages(messages)
            adapter.notifyDataSetChanged()
            dialog.dismiss()
        }

        dialog.show()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            tts?.let {
                VoiceHelper.applyVoice(it, prefs, lastMood)
                it.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        runOnUiThread {
                            if (handsFree.isActive) handsFree.resumeAfterSpeaking()
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        runOnUiThread {
                            if (handsFree.isActive) handsFree.resumeAfterSpeaking()
                        }
                    }
                })
            }
        }
    }

    private fun speak(text: String, mood: UserMood) {
        if (!ttsReady) return
        tts?.let { VoiceHelper.applyVoice(it, prefs, mood) }
        val cleaned = text.replace(Regex("[*_`#✓]"), "")
        tts?.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, "tara_tts")
    }

    override fun onDestroy() {
        orbAnimator?.cancel()
        if (::handsFree.isInitialized) handsFree.stop()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
