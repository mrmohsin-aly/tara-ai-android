package com.tara.assistant

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

class TaraOverlayService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_STOP = "com.tara.assistant.OVERLAY_STOP"
        const val ACTION_BANK_PAUSE = "com.tara.assistant.OVERLAY_BANK_PAUSE"
        const val ACTION_RUN_COMMAND = "com.tara.assistant.OVERLAY_RUN_COMMAND"
        const val EXTRA_COMMAND = "extra_command"
        private const val CHANNEL_ID = "tara_overlay_channel"
        private const val NOTIF_ID = 2026

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private lateinit var memoryStore: SmartMemoryStore
    private lateinit var assistant: GeminiAssistant
    private lateinit var executor: DeviceActionExecutor
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var rootView: View? = null
    private var orbView: ImageView? = null
    private var orbAnimator: ObjectAnimator? = null
    private var panelView: LinearLayout? = null
    private var statusView: TextView? = null
    private var inputView: EditText? = null
    private var params: WindowManager.LayoutParams? = null
    private var lastScreenSnapshot: String? = null
    private var lastTapTime: Long = 0L

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        prefs = Prefs(this)
        memoryStore = SmartMemoryStore(this).apply { migrateLegacy(prefs) }
        assistant = GeminiAssistant(prefs)
        executor = DeviceActionExecutor(this, prefs)
        tts = TextToSpeech(this, this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        startForeground(NOTIF_ID, buildNotification())
        attachOverlay()

        TaraAccessibilityService.onBankAppVisibilityChanged = { isBank ->
            rootView?.post {
                if (isBank) {
                    collapsePanel()
                    rootView?.visibility = View.GONE
                } else {
                    rootView?.visibility = View.VISIBLE
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_BANK_PAUSE -> {
                TaraAccessibilityService.pauseForBankMode()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RUN_COMMAND -> {
                val cmd = intent.getStringExtra(EXTRA_COMMAND)?.trim()
                if (!cmd.isNullOrEmpty()) {
                    expandPanel(captureScreenFirst = false)
                    runCommand(cmd)
                }
            }
        }
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Tara Floating Orb",
                NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val bankPauseIntent = PendingIntent.getService(
            this, 2, Intent(this, TaraOverlayService::class.java).apply { action = ACTION_BANK_PAUSE },
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, TaraOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("${prefs.assistantName} Orb Active")
            .setContentText("Auto-hides on bank/UPI apps · Tap Bank Mode to pause.")
            .setSmallIcon(R.drawable.ic_tara_orb)
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Bank Mode", bankPauseIntent).build())
            .addAction(Notification.Action.Builder(null, "Hide", stopIntent).build())
            .setOngoing(true)
            .build()
    }

    private fun startOrbPulse(fast: Boolean) {
        val orb = orbView ?: return
        orbAnimator?.cancel()
        val scale = if (fast) 1.18f else 1.08f
        val duration = if (fast) 600L else 1900L
        orbAnimator = ObjectAnimator.ofPropertyValuesHolder(
            orb,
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

    private fun attachOverlay() {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.overlay_panel, null)
        rootView = view
        orbView = view.findViewById(R.id.overlayOrb)
        panelView = view.findViewById(R.id.overlayPanel)
        statusView = view.findViewById(R.id.overlayStatus)
        inputView = view.findViewById(R.id.overlayInput)
        val closeBtn = view.findViewById<TextView>(R.id.overlayCloseBtn)
        val micBtn = view.findViewById<Button>(R.id.overlayMicBtn)
        val sendBtn = view.findViewById<Button>(R.id.overlaySendBtn)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 360
        }
        params = lp

        startOrbPulse(fast = false)

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        orbView?.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = lp.x
                    initY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    lp.x = initX + dx
                    lp.y = initY + dy
                    wm.updateViewLayout(view, lp)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 330L) {
                            // Double-tap -> instant voice capture on current screen!
                            lastScreenSnapshot = TaraAccessibilityService.instance?.readScreenSummary()
                            triggerVoice()
                        } else {
                            expandPanel(captureScreenFirst = true)
                        }
                        lastTapTime = now
                    }
                    true
                }
                else -> false
            }
        }

        closeBtn.setOnClickListener { collapsePanel() }
        micBtn.setOnClickListener {
            lastScreenSnapshot = TaraAccessibilityService.instance?.readScreenSummary()
            collapsePanel()
            triggerVoice()
        }
        sendBtn.setOnClickListener {
            val txt = inputView?.text?.toString()?.trim().orEmpty()
            if (txt.isNotEmpty()) {
                inputView?.setText("")
                lastScreenSnapshot = TaraAccessibilityService.instance?.readScreenSummary()
                runCommand(txt)
            }
        }

        wm.addView(view, lp)
    }

    private fun triggerVoice() {
        tts?.stop()
        val vIntent = Intent(this, OverlayVoiceActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(vIntent)
    }

    private fun expandPanel(captureScreenFirst: Boolean) {
        if (captureScreenFirst) {
            lastScreenSnapshot = TaraAccessibilityService.instance?.readScreenSummary()
        }
        val lp = params ?: return
        val view = rootView ?: return
        lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        orbView?.visibility = View.GONE
        panelView?.visibility = View.VISIBLE
        wm.updateViewLayout(view, lp)
    }

    private fun collapsePanel() {
        val lp = params ?: return
        val view = rootView ?: return
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        panelView?.visibility = View.GONE
        orbView?.visibility = View.VISIBLE
        wm.updateViewLayout(view, lp)
    }

    private fun runCommand(command: String) {
        statusView?.text = "Kar rahi hoon: $command"
        startOrbPulse(fast = true)
        val snapshot = lastScreenSnapshot ?: TaraAccessibilityService.instance?.readScreenSummary()
        val relevant = memoryStore.getRelevant(command, limit = 6).map { "[${it.category}] ${it.note}" }

        serviceScope.launch {
            val turn = assistant.ask(
                command,
                listOf(ChatMessage("user", command)),
                snapshot,
                relevant
            )
            val notes = mutableListOf<String>()
            turn.actions.forEach { (name, args) ->
                val res = executor.execute(name, args)
                notes.add(if (res.ok) "✓ ${res.message}" else res.message)
            }
            val display = buildString {
                append(turn.reply)
                if (notes.isNotEmpty()) {
                    append("\n")
                    append(notes.joinToString("\n"))
                }
            }.trim()

            statusView?.text = display
            startOrbPulse(fast = false)
            if (prefs.autoSpeak && ttsReady) {
                tts?.let { VoiceHelper.applyVoice(it, prefs, turn.detectedMood) }
                tts?.speak(
                    turn.reply.replace(Regex("[*_`#✓]"), ""),
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    "tara_overlay_tts"
                )
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            tts?.let { VoiceHelper.applyVoice(it, prefs) }
        }
    }

    override fun onDestroy() {
        isRunning = false
        orbAnimator?.cancel()
        serviceScope.cancel()
        tts?.stop()
        tts?.shutdown()
        try {
            rootView?.let { wm.removeView(it) }
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
