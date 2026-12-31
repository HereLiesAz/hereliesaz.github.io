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
    private var executedSteps = 0
    private var paused = false
    private var running = false
    private var targetPackage = "com.google.android.apps.photos"
    private var recording = false
    private var recordingName = "Recorded macro"
    private var activeMacroName = "Macro"
    private val recordedSteps = mutableListOf<MacroStep>()
    private var lastRecordedAt = 0L
    private data class LoopFrame(val startIndex: Int, var remaining: Int)
    private val loopFrames = mutableListOf<LoopFrame>()

    private val commands = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_RUN -> startMacro(intent)
                ACTION_RECORD_START -> {
                    recordingName = intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "Recorded macro" }
                    targetPackage = intent.getStringExtra(EXTRA_TARGET).orEmpty().ifBlank { "com.google.android.apps.photos" }
                    recordedSteps.clear()
                    lastRecordedAt = System.currentTimeMillis()
                    recording = true
                    appendLog("Started recording $recordingName for $targetPackage")
                }
                ACTION_RECORD_STOP -> saveRecording()
                ACTION_PAUSE -> {
                    paused = !paused
                    if (paused) {
                        handler.removeCallbacksAndMessages(null)
                        appendLog("Macro paused")
                    } else if (running) {
                        appendLog("Macro resumed")
                        executeNext()
                    }
                }
                ACTION_STOP -> stopMacro("stopped by user")
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val filter = IntentFilter().apply {
            addAction(ACTION_RUN)
            addAction(ACTION_RECORD_START)
            addAction(ACTION_RECORD_STOP)
            addAction(ACTION_PAUSE)
            addAction(ACTION_STOP)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(commands, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(commands, filter)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!recording || event?.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED) return
        if (event.packageName?.toString() != targetPackage) return
        val source = event.source ?: return
        val action = when {
            !source.contentDescription.isNullOrBlank() -> MacroAction.TapDescription
            !source.text.isNullOrBlank() -> MacroAction.TapText
            !source.viewIdResourceName.isNullOrBlank() -> MacroAction.TapViewId
            else -> null
        }
        val value = when (action) {
            MacroAction.TapDescription -> source.contentDescription?.toString().orEmpty()
            MacroAction.TapText -> source.text?.toString().orEmpty()
            MacroAction.TapViewId -> source.viewIdResourceName.orEmpty()
            else -> ""
        }
        if (action != null && value.isNotBlank()) {
            val now = System.currentTimeMillis()
            if (recordedSteps.isNotEmpty()) {
                recordedSteps += MacroStep(
                    MacroAction.Wait,
                    delayMs = (now - lastRecordedAt).coerceIn(250L, 10_000L),
                )
            }
            if (recordedSteps.size + 2 <= 500) {
                recordedSteps += MacroStep(action, value, delayMs = 500L)
                lastRecordedAt = now
            } else {
                saveRecording()
            }
        }
        source.recycle()
    }

    private fun saveRecording() {
        recording = false
        if (recordedSteps.isNotEmpty()) {
            MacroStore(this).save(PhotoMacro(name = recordingName, targetPackage = targetPackage, steps = recordedSteps.toList()))
            appendLog("Saved macro $recordingName with ${recordedSteps.size} steps")
        }
        recordedSteps.clear()
    }
    override fun onInterrupt() = stopMacro("accessibility interrupted")

    override fun onDestroy() {
        runCatching { unregisterReceiver(commands) }
        stopMacro("service stopped")
        super.onDestroy()
    }

    private fun startMacro(intent: Intent) {
        if (recording) saveRecording()
        stopMacro("replaced by another macro")
        val raw = intent.getStringExtra(EXTRA_STEPS) ?: return
        targetPackage = intent.getStringExtra(EXTRA_TARGET).orEmpty().ifBlank { "com.google.android.apps.photos" }
        activeMacroName = intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "Macro" }
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return
        val parsedSteps = (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val action = runCatching { MacroAction.valueOf(item.optString("action")) }.getOrNull()
                ?: return@mapNotNull null
            MacroStep(
                action = action,
                value = item.optString("value"),
                x = item.optDouble("x").toFloat(),
                y = item.optDouble("y").toFloat(),
                x2 = item.optDouble("x2").toFloat(),
                y2 = item.optDouble("y2").toFloat(),
                delayMs = item.optLong("delayMs", 500L).coerceIn(0L, 30_000L),
                repeatCount = item.optInt("repeatCount", 1).coerceIn(1, 100),
                skipCount = item.optInt("skipCount", 1).coerceIn(0, 500),
            )
        }
        val validationError = validateMacroSteps(parsedSteps)
        if (validationError != null) {
            appendLog("Rejected macro: $validationError")
            return
        }
        steps = parsedSteps
        stepIndex = 0
        executedSteps = 0
        loopFrames.clear()
        paused = false
        running = true
        appendLog("Started $activeMacroName for $targetPackage (${steps.size} steps)")
        handler.postDelayed({ executeNext() }, 2_000L)
    }

    private fun executeNext() {
        if (!running || paused) return
        executedSteps++
        if (executedSteps > 10_000) {
            stopMacro("10,000-step safety limit reached")
            return
        }
        if (stepIndex >= steps.size) {
            stopMacro("completed")
            return
        }
        val step = steps[stepIndex++]
        val activeRoot = rootInActiveWindow
        val currentPackage = activeRoot?.packageName?.toString()
        activeRoot?.recycle()
        if (currentPackage != targetPackage) {
            stopMacro("foreground app changed")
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
            MacroAction.TapCoordinates, MacroAction.LongPressCoordinates, MacroAction.SwipeCoordinates -> {
                val path = Path().apply {
                    moveTo(step.x, step.y)
                    if (step.action == MacroAction.SwipeCoordinates) lineTo(step.x2, step.y2)
                }
                val duration = when (step.action) {
                    MacroAction.LongPressCoordinates -> 900L
                    MacroAction.SwipeCoordinates -> 500L
                    else -> 80L
                }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
                    .build()
                if (dispatchGesture(gesture, null, null)) scheduleNext(duration + step.delayMs) else stopMacro("gesture dispatch failed")
            }
            MacroAction.IfTextExists, MacroAction.IfTextMissing -> {
                val exists = textExists(step.value)
                val condition = if (step.action == MacroAction.IfTextExists) exists else !exists
                if (!condition) stepIndex = (stepIndex + step.skipCount).coerceAtMost(steps.size)
                scheduleNext(0L)
            }
            MacroAction.LoopStart -> {
                loopFrames += LoopFrame(stepIndex, step.repeatCount)
                scheduleNext(0L)
            }
            MacroAction.LoopEnd -> {
                val frame = loopFrames.lastOrNull()
                if (frame == null) {
                    stopMacro("invalid loop state")
                } else if (frame.remaining > 1) {
                    frame.remaining--
                    stepIndex = frame.startIndex
                    scheduleNext(0L)
                } else {
                    loopFrames.removeAt(loopFrames.lastIndex)
                    scheduleNext(0L)
                }
            }
        }
    }

    private fun textExists(value: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(value)
        val exists = matches.isNotEmpty()
        matches.forEach { it.recycle() }
        if (matches.none { it === root }) root.recycle()
        return exists
    }

    private enum class Match { TEXT, DESCRIPTION, VIEW_ID }

    private fun clickMatching(value: String, match: Match, delayMs: Long) {
        val root = rootInActiveWindow
        val nodes = when (match) {
            Match.TEXT -> root?.findAccessibilityNodeInfosByText(value)
            Match.DESCRIPTION -> root?.let { findByDescription(it, value) }
            Match.VIEW_ID -> root?.findAccessibilityNodeInfosByViewId(value)
        }.orEmpty()
        val node = nodes.firstOrNull { it.isVisibleToUser }
        val parent = if (node?.isClickable == true) null else node?.parent
        val clickable = if (node?.isClickable == true) node else parent
        val clicked = clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        if (parent != null) parent.recycle()
        nodes.forEach { it.recycle() }
        if (root != null && nodes.none { it === root }) root.recycle()
        if (!clicked) {
            stopMacro("could not find accessibility target: $value")
            return
        }
        scheduleNext(delayMs)
    }

    private fun findByDescription(root: AccessibilityNodeInfo, value: String): List<AccessibilityNodeInfo> {
        val found = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo, isRoot: Boolean) {
            if (node.contentDescription?.toString()?.contains(value, ignoreCase = true) == true) {
                found += node
            } else {
                for (index in 0 until node.childCount) {
                    node.getChild(index)?.let { visit(it, false) }
                }
                if (!isRoot) node.recycle()
            }
        }
        visit(root, true)
        return found
    }

    private fun scheduleNext(delayMs: Long) {
        handler.postDelayed({ if (!paused) executeNext() }, delayMs.coerceIn(0L, 30_000L))
    }

    private fun appendLog(message: String) {
        runCatching { MacroStore(this).appendLog(message) }
    }

    private fun stopMacro(reason: String = "stopped") {
        if (running) appendLog("$activeMacroName: $reason")
        running = false
        paused = false
        recording = false
        handler.removeCallbacksAndMessages(null)
        steps = emptyList()
        loopFrames.clear()
        stepIndex = 0
        executedSteps = 0
    }

    companion object {
        const val ACTION_RUN = "com.hereliesaz.admin.PHOTO_MACRO_RUN"
        const val ACTION_RECORD_START = "com.hereliesaz.admin.PHOTO_MACRO_RECORD_START"
        const val ACTION_RECORD_STOP = "com.hereliesaz.admin.PHOTO_MACRO_RECORD_STOP"
        const val ACTION_PAUSE = "com.hereliesaz.admin.PHOTO_MACRO_PAUSE"
        const val ACTION_STOP = "com.hereliesaz.admin.PHOTO_MACRO_STOP"
        const val EXTRA_STEPS = "steps"
        const val EXTRA_TARGET = "target"
        const val EXTRA_NAME = "name"
    }
}
