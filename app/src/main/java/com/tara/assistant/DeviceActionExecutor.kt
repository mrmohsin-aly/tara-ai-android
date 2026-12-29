package com.tara.assistant

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import org.json.JSONObject

data class ActionResult(
    val ok: Boolean,
    val message: String
)

class DeviceActionExecutor(
    private val context: Context,
    private val prefs: Prefs
) {
    private var torchOn = false
    private val memoryStore = SmartMemoryStore(context).apply { migrateLegacy(prefs) }

    fun execute(actionName: String, args: JSONObject): ActionResult {
        return try {
            when (actionName.lowercase()) {
                "read_screen" -> {
                    val svc = TaraAccessibilityService.instance
                        ?: return ActionResult(false, "Accessibility Service abhi OFF hai. Screen read karne ke liye Settings se ON karo.")
                    ActionResult(true, svc.readScreenSummary())
                }

                "toggle_option" -> {
                    val label = args.optString("label").ifBlank { args.optString("text") }
                    val state = args.optString("state", "toggle")
                    val svc = TaraAccessibilityService.instance
                        ?: return ActionResult(false, "Option toggle karne ke liye Accessibility Service ON honi chahiye.")
                    val res = svc.setToggleOption(label, state)
                    ActionResult(res.ok, res.message)
                }

                "tap_text" -> {
                    val text = args.optString("text")
                    val svc = TaraAccessibilityService.instance
                        ?: return ActionResult(false, "Tap karne ke liye Accessibility Service ON honi chahiye.")
                    val ok = svc.tapByText(text)
                    ActionResult(ok, if (ok) "'$text' par tap kar diya!" else "'$text' screen par clickable nahi mila.")
                }

                "type_text" -> {
                    val text = args.optString("text")
                    val svc = TaraAccessibilityService.instance
                        ?: return ActionResult(false, "Type karne ke liye Accessibility Service ON honi chahiye.")
                    val ok = svc.typeIntoFocused(text)
                    ActionResult(ok, if (ok) "Text likh diya: $text" else "Koi non-password input field focus mein nahi mila.")
                }

                "scroll_screen" -> {
                    val dir = args.optString("direction", "down")
                    val svc = TaraAccessibilityService.instance
                        ?: return ActionResult(false, "Scroll karne ke liye Accessibility Service ON honi chahiye.")
                    val ok = svc.scroll(dir)
                    ActionResult(ok, if (ok) "Screen $dir scroll kar di." else "Scroll nahi ho paaya.")
                }

                "press_back" -> globalAction("back", "Back press kar diya.")
                "press_home" -> globalAction("home", "Home screen par aa gaye.")
                "open_recents" -> globalAction("recents", "Recent apps khol diye.")
                "open_notifications" -> globalAction("notifications", "Notifications panel khol diya.")
                "take_screenshot" -> globalAction("screenshot", "Screenshot le liya!")

                "open_app" -> openAppByName(args.optString("app_name"))

                "open_url" -> {
                    val raw = args.optString("url").trim()
                    val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    ActionResult(true, "Link khol diya: $url")
                }

                "search_web" -> {
                    val q = args.optString("query").trim()
                    val url = "https://www.google.com/search?q=" + Uri.encode(q)
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    ActionResult(true, "Search khol diya: $q")
                }

                "set_alarm" -> {
                    val hour = args.optInt("hour", 7)
                    val minute = args.optInt("minute", 0)
                    val label = args.optString("label", "Tara Alarm")
                    val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        putExtra(AlarmClock.EXTRA_MESSAGE, label)
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    ActionResult(true, "Alarm set karne ke liye khol diya: %02d:%02d (%s)".format(hour, minute, label))
                }

                "set_timer" -> {
                    val seconds = args.optInt("seconds", 60)
                    val label = args.optString("label", "Tara Timer")
                    val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                        putExtra(AlarmClock.EXTRA_MESSAGE, label)
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    ActionResult(true, "Timer set kar diya: $seconds seconds ($label)")
                }

                "toggle_flashlight" -> {
                    val enable = if (args.has("on")) args.optBoolean("on") else !torchOn
                    val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    val camId = cm.cameraIdList.firstOrNull()
                        ?: return ActionResult(false, "Flashlight hardware nahi mila.")
                    cm.setTorchMode(camId, enable)
                    torchOn = enable
                    ActionResult(true, if (enable) "Flashlight ON kar di!" else "Flashlight OFF kar di.")
                }

                "adjust_volume" -> {
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val dir = args.optString("direction", "up").lowercase()
                    when (dir) {
                        "up" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                        "down" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                        "mute" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                        "unmute" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    }
                    ActionResult(true, "Volume $dir kar diya.")
                }

                "open_settings" -> {
                    val target = when (args.optString("page").lowercase()) {
                        "wifi" -> Settings.ACTION_WIFI_SETTINGS
                        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                        "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                        "display" -> Settings.ACTION_DISPLAY_SETTINGS
                        else -> Settings.ACTION_SETTINGS
                    }
                    context.startActivity(Intent(target).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                    ActionResult(true, "Settings page khol diya.")
                }

                "add_task" -> {
                    val title = args.optString("title").trim()
                    if (title.isEmpty()) return ActionResult(false, "Task title khali hai.")
                    prefs.addTask(title)
                    ActionResult(true, "Task add kar diya: $title")
                }

                "list_tasks" -> {
                    val tasks = prefs.getTasks()
                    if (tasks.isEmpty()) ActionResult(true, "Abhi koi task saved nahi hai.")
                    else {
                        val txt = tasks.joinToString("\n") { (if (it.done) "[x] " else "[ ] ") + it.title }
                        ActionResult(true, "Tasks:\n$txt")
                    }
                }

                "complete_task" -> {
                    val query = args.optString("title").trim().lowercase()
                    val tasks = prefs.getTasks()
                    val item = tasks.firstOrNull { !it.done && it.title.lowercase().contains(query) }
                        ?: return ActionResult(false, "Pending task '$query' nahi mila.")
                    item.done = true
                    prefs.saveTasks(tasks)
                    ActionResult(true, "Task complete mark kar diya: ${item.title}")
                }

                "save_memory" -> {
                    val note = args.optString("note").trim()
                    if (note.isEmpty()) return ActionResult(false, "Memory note khali hai.")
                    memoryStore.addOrUpdate(note)
                    prefs.addMemory(note)
                    ActionResult(true, "Yaad rakh liya: $note")
                }

                "run_routine" -> {
                    val routine = args.optString("routine").ifBlank { args.optString("name") }
                    val res = RoutineEngine.run(context, prefs, this, routine)
                    ActionResult(true, res.message)
                }

                else -> ActionResult(false, "Unknown action: $actionName")
            }
        } catch (e: Exception) {
            ActionResult(false, "Action failed ($actionName): ${e.message ?: "error"}")
        }
    }

    private fun globalAction(action: String, successMsg: String): ActionResult {
        val svc = TaraAccessibilityService.instance
            ?: return ActionResult(false, "Is action ke liye Accessibility Service ON karni hogi.")
        val ok = svc.performGlobal(action)
        return ActionResult(ok, if (ok) successMsg else "Action $action perform nahi ho paaya.")
    }

    private fun openAppByName(name: String): ActionResult {
        val q = name.trim().lowercase()
        if (q.isEmpty()) return ActionResult(false, "App ka naam nahi mila.")

        val pm = context.packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launchIntent, PackageManager.MATCH_ALL)

        val match = apps.firstOrNull {
            val label = it.loadLabel(pm).toString().lowercase()
            val pkg = it.activityInfo.packageName.lowercase()
            label == q || label.contains(q) || pkg.contains(q)
        } ?: return ActionResult(false, "'$name' app phone mein nahi mila.")

        val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return ActionResult(false, "'$name' launch nahi ho saka.")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        val niceName = match.loadLabel(pm).toString()
        return ActionResult(true, "$niceName khol diya!")
    }
}
