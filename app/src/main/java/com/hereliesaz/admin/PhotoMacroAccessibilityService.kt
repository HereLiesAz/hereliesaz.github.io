package com.hereliesaz.admin

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray

class PhotoMacroAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var steps = emptyList<MacroStep>()
    private var stepIndex = 0
    private var paused = false
    private var running = false
    private var targetPackage = "com.google.android.apps.photos"

    private val commands = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_RUN -> startMacro(intent)
                ACTION_PAUSE -> {
                    paused = !paused
                    if (!paused && running) executeNext()
                }
                ACTION_STOP -> stopMacro()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val filter = IntentFilter().apply {
            addAction(ACTION_RUN)
            addAction(ACTION_PAUSE)
            addAction(ACTION_STOP)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(commands, filter, RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(commands, filter)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = stopMacro()

    override fun onDestroy() {
        runCatching { unregisterReceiver(commands) }
        stopMacro()
        super.onDestroy()
    }

    private fun startMacro(intent: Intent) {
        val raw = intent.getStringExtra(EXTRA_STEPS) ?: return
        targetPackage = intent.getStringExtra(EXTRA_TARGET).orEmpty().ifBlank { "com.google.android.apps.photos" }
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return
        steps = (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val action = runCatching { MacroAction.valueOf(item.optString("action")) }.getOrNull()
                ?: return@mapNotNull null
            MacroStep(action, item.optString("value"), item.optDouble("x").toFloat(), item.optDouble("y").toFloat(),
                item.optLong("delayMs", 500L).coerceIn(0L, 30_000L))
        }
        if (steps.isEmpty()) return
        stepIndex = 0
        paused = false
        running = true
        executeNext()
    }

    private fun executeNext() {
        if (!running || paused) return
        if (stepIndex >= steps.size) {
            stopMacro()
            return
        }
        val step = steps[stepIndex++]
        val currentPackage = rootInActiveWindow?.packageName?.toString()
        if (step.action !in setOf(MacroAction.Wait, MacroAction.Back) &&
            currentPackage != null && currentPackage != targetPackage
        ) {
            stopMacro()
            return
        }
        when (step.action) {
            MacroAction.Wait -> scheduleNext(step.delayMs)
            MacroAction.Back -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
                scheduleNext(step.delayMs)
            }
            MacroAction.TapText -> clickMatching(step.value, Match.TEXT, step.delayMs)
            MacroAction.TapDescription -> clickMatching(step.value, Match.DESCRIPTION, step.delayMs)
            MacroAction.TapViewId -> clickMatching(step.value, Match.VIEW_ID, step.delayMs)
            MacroAction.TapCoordinates -> {
                val path = Path().apply { moveTo(step.x, step.y) }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
                    .build()
                dispatchGesture(gesture, null, null)
                scheduleNext(step.delayMs)
            }
        }
    }

    private enum class Match { TEXT, DESCRIPTION, VIEW_ID }

    private fun clickMatching(value: String, match: Match, delayMs: Long) {
        val root = rootInActiveWindow
        val nodes = when (match) {
            Match.TEXT -> root?.findAccessibilityNodeInfosByText(value)
            Match.DESCRIPTION -> root?.let { findByDescription(it, value) }
            Match.VIEW_ID -> root?.findAccessibilityNodeInfosByViewId(value)
        }.orEmpty()
        val node = nodes.firstOrNull { it.isVisibleToUser && (it.isClickable || it.parent?.isClickable == true) }
        val clickable = if (node?.isClickable == true) node else node?.parent
        val clicked = clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        nodes.forEach { it.recycle() }
        if (root != null && nodes.none { it === root }) root.recycle()
        if (!clicked) {
            stopMacro()
            return
        }
        scheduleNext(delayMs)
    }

    private fun findByDescription(root: AccessibilityNodeInfo, value: String): List<AccessibilityNodeInfo> {
        val found = mutableListOf<AccessibilityNodeInfo>()
        if (root.contentDescription?.toString()?.contains(value, ignoreCase = true) == true) found += root
        for (i in 0 until root.childCount) root.getChild(i)?.let { child ->
            found += findByDescription(child, value)
        }
        return found
    }

    private fun scheduleNext(delayMs: Long) {
        handler.postDelayed({ if (!paused) executeNext() }, delayMs.coerceIn(0L, 30_000L))
    }

    private fun stopMacro() {
        running = false
        paused = false
        handler.removeCallbacksAndMessages(null)
        steps = emptyList()
        stepIndex = 0
    }

    companion object {
        const val ACTION_RUN = "com.hereliesaz.admin.PHOTO_MACRO_RUN"
        const val ACTION_PAUSE = "com.hereliesaz.admin.PHOTO_MACRO_PAUSE"
        const val ACTION_STOP = "com.hereliesaz.admin.PHOTO_MACRO_STOP"
        const val EXTRA_STEPS = "steps"
        const val EXTRA_TARGET = "target"
    }
}
