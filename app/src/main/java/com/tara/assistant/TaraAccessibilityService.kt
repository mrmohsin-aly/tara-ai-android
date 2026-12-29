package com.tara.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

data class ToggleResult(
    val ok: Boolean,
    val message: String
)

class TaraAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: TaraAccessibilityService? = null
            private set

        @Volatile
        var lastActivePackage: String = ""
            private set

        @Volatile
        var onBankAppVisibilityChanged: ((Boolean) -> Unit)? = null

        fun isEnabled(): Boolean = instance != null

        /**
         * Safely disables Tara's Accessibility Service in one tap so banking/UPI apps
         * work cleanly without digging into Android Settings.
         */
        fun pauseForBankMode(): Boolean {
            val svc = instance ?: return false
            return try {
                svc.disableSelf()
                instance = null
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private var wasOnBankApp = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank() && pkg != packageName) {
            lastActivePackage = pkg
            val isBank = BankSafetyGuard.isBankOrUpiPackage(pkg)
            if (isBank != wasOnBankApp) {
                wasOnBankApp = isBank
                onBankAppVisibilityChanged?.invoke(isBank)
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) instance = null
    }

    /**
     * Gets the active window root belonging to the app UNDERNEATH Tara's overlay,
     * falling back to rootInActiveWindow if needed.
     */
    private fun getTargetWindowRoot(): AccessibilityNodeInfo? {
        try {
            val allWindows = windows
            if (!allWindows.isNullOrEmpty()) {
                // Prefer the focused/active non-Tara application window
                val appWin = allWindows.firstOrNull { w ->
                    val root = w.root
                    root != null && root.packageName?.toString() != packageName &&
                        (w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION)
                }
                if (appWin?.root != null) return appWin.root
            }
        } catch (_: Exception) {}

        val fallback = rootInActiveWindow
        return if (fallback != null && fallback.packageName?.toString() != packageName) {
            fallback
        } else {
            fallback
        }
    }

    /**
     * Reads visible text, buttons, inputs, and ON/OFF toggle states from the screen.
     * Password inputs are always masked and banking/UPI screens are never read.
     */
    fun readScreenSummary(maxItems: Int = 80): String {
        val root = getTargetWindowRoot()
            ?: return "Screen content abhi read nahi ho pa raha (active window null hai)."
        val pkg = root.packageName?.toString() ?: lastActivePackage
        if (BankSafetyGuard.isBankOrUpiPackage(pkg)) {
            return "Bank/UPI app khula hai — safety ke liye screen reading automatically paused hai."
        }
        val lines = LinkedHashSet<String>()
        collectNodes(root, lines, maxItems)

        if (lines.isEmpty()) {
            return "Active app: $pkg\nScreen par koi readable text ya option nahi mila."
        }
        return buildString {
            append("Active app: ").append(pkg).append("\n")
            append("Visible screen elements:\n")
            lines.forEach { append("- ").append(it).append("\n") }
        }.trim()
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo?,
        out: LinkedHashSet<String>,
        maxItems: Int
    ) {
        if (node == null || out.size >= maxItems) return

        // Handle Settings-style rows where a container has a TextView label + Switch/CheckBox sibling
        if (node.childCount in 2..6 && node.isClickable) {
            val toggle = findDirectToggle(node)
            if (toggle != null) {
                val rowText = collectRowLabel(node)
                if (rowText.isNotEmpty()) {
                    val state = if (toggle.isChecked) "ON" else "OFF"
                    out.add("[toggle $state] $rowText")
                }
            }
        }

        val label = when {
            node.isPassword -> "[password hidden]"
            !node.text.isNullOrBlank() -> node.text.toString().trim()
            !node.contentDescription.isNullOrBlank() -> node.contentDescription.toString().trim()
            else -> ""
        }

        if (label.isNotEmpty() && label.length <= 160) {
            val tag = when {
                node.isCheckable -> if (node.isChecked) "[toggle ON] " else "[toggle OFF] "
                node.isEditable -> "[input] "
                node.isClickable -> "[button] "
                else -> ""
            }
            out.add(tag + label)
        }

        for (i in 0 until node.childCount) {
            if (out.size >= maxItems) break
            collectNodes(node.getChild(i), out, maxItems)
        }
    }

    private fun findDirectToggle(container: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (container == null) return null
        if (container.isCheckable) return container
        for (i in 0 until container.childCount) {
            val child = container.getChild(i) ?: continue
            if (child.isCheckable) return child
            if (child.childCount in 1..4) {
                val nested = findDirectToggle(child)
                if (nested != null) return nested
            }
        }
        return null
    }

    private fun collectRowLabel(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        val parts = mutableListOf<String>()
        gatherTexts(node, parts)
        return parts.distinct().joinToString(" ").take(120)
    }

    private fun gatherTexts(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null || out.size >= 4) return
        if (node.isPassword) return
        val t = node.text?.toString()?.trim()
        if (!t.isNullOrBlank() && t.length <= 80 && t.lowercase() !in listOf("on", "off")) {
            out.add(t)
        } else if (!node.contentDescription.isNullOrBlank() && node.contentDescription.length <= 80) {
            val d = node.contentDescription.toString().trim()
            if (d.lowercase() !in listOf("on", "off")) out.add(d)
        }
        for (i in 0 until node.childCount) {
            gatherTexts(node.getChild(i), out)
        }
    }

    /**
     * Intelligently turns an on-screen toggle/switch/checkbox ON or OFF (or toggles it).
     * Avoids flipping it to the wrong state if it's already in the requested state.
     */
    fun setToggleOption(targetLabel: String, desiredState: String): ToggleResult {
        val query = targetLabel.trim().lowercase()
        val desired = desiredState.trim().lowercase()
        if (query.isEmpty()) return ToggleResult(false, "Option ka naam khali hai.")

        val root = getTargetWindowRoot()
            ?: return ToggleResult(false, "Active screen read nahi ho pa rahi.")

        val labelNode = findTextNode(root, query)
            ?: return ToggleResult(false, "'$targetLabel' screen par nahi mila.")

        // Walk up to find a row container holding a checkable Switch/CheckBox
        var current: AccessibilityNodeInfo? = labelNode
        var depth = 0
        while (current != null && depth < 5) {
            val toggle = findDirectToggle(current)
            if (toggle != null) {
                val isCurrentlyOn = toggle.isChecked
                when (desired) {
                    "on", "true", "enable" -> {
                        if (isCurrentlyOn) {
                            return ToggleResult(true, "'$targetLabel' pehle se ON hai.")
                        }
                    }
                    "off", "false", "disable" -> {
                        if (!isCurrentlyOn) {
                            return ToggleResult(true, "'$targetLabel' pehle se OFF hai.")
                        }
                    }
                }
                val clicked = performClickUpward(toggle) || performClickUpward(current)
                return if (clicked) {
                    val newStateText = if (desired == "toggle") "toggle" else desired.uppercase()
                    ToggleResult(true, "'$targetLabel' ko $newStateText kar diya!")
                } else {
                    ToggleResult(false, "'$targetLabel' switch par click nahi ho paaya.")
                }
            }
            current = current.parent
            depth++
        }

        // Fallback: tap the matching clickable row/button directly
        val fallbackClick = performClickUpward(labelNode)
        return if (fallbackClick) {
            ToggleResult(true, "'$targetLabel' par tap kar diya!")
        } else {
            ToggleResult(false, "'$targetLabel' clickable ya switch format mein nahi mila.")
        }
    }

    private fun performClickUpward(start: AccessibilityNodeInfo?): Boolean {
        var cur = start
        var steps = 0
        while (cur != null && steps < 5) {
            if (cur.isClickable) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            cur = cur.parent
            steps++
        }
        return false
    }

    private fun findTextNode(node: AccessibilityNodeInfo?, query: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val text = node.text?.toString()?.lowercase() ?: ""
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        if (text.contains(query) || desc.contains(query)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findTextNode(node.getChild(i), query)
            if (found != null) return found
        }
        return null
    }

    fun tapByText(target: String): Boolean {
        val query = target.trim().lowercase()
        if (query.isEmpty()) return false
        val root = getTargetWindowRoot() ?: return false
        val match = findTextNode(root, query) ?: return false
        return performClickUpward(match)
    }

    fun typeIntoFocused(text: String): Boolean {
        val root = getTargetWindowRoot() ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditable(root)
        return if (focused != null && !focused.isPassword) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } else {
            false
        }
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && !node.isPassword) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    fun scroll(direction: String): Boolean {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val cy = dm.heightPixels / 2f
        val path = Path()
        when (direction.lowercase()) {
            "down" -> {
                path.moveTo(cx, cy * 1.45f)
                path.lineTo(cx, cy * 0.55f)
            }
            "up" -> {
                path.moveTo(cx, cy * 0.55f)
                path.lineTo(cx, cy * 1.45f)
            }
            "right" -> {
                path.moveTo(cx * 1.6f, cy)
                path.lineTo(cx * 0.4f, cy)
            }
            "left" -> {
                path.moveTo(cx * 0.4f, cy)
                path.lineTo(cx * 1.6f, cy)
            }
            else -> return false
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 320))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun performGlobal(action: String): Boolean {
        return when (action.lowercase()) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            "screenshot" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                } else false
            }
            else -> false
        }
    }
}
