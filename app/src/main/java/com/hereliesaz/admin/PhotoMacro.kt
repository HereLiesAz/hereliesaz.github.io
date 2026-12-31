package com.hereliesaz.admin

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class MacroAction { TapText, TapDescription, TapViewId, TapCoordinates, SwipeCoordinates, LongPressCoordinates, Back, Wait, IfTextExists, IfTextMissing, LoopStart, LoopEnd }

data class MacroStep(
    val action: MacroAction,
    val value: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val x2: Float = 0f,
    val y2: Float = 0f,
    val delayMs: Long = 500L,
    val repeatCount: Int = 1,
    val skipCount: Int = 1,
)

data class PhotoMacro(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val targetPackage: String = "com.google.android.apps.photos",
    val steps: List<MacroStep>,
)

class MacroStore(context: Context) {
    private val prefs = context.getSharedPreferences("photo_macros", Context.MODE_PRIVATE)

    fun all(): List<PhotoMacro> = runCatching {
        val array = JSONArray(prefs.getString("macros", "[]"))
        (0 until array.length()).map { index -> decode(array.getJSONObject(index)) }
    }.getOrDefault(emptyList())

    fun save(macro: PhotoMacro) {
        require(validateMacroSteps(macro.steps) == null) { validateMacroSteps(macro.steps) ?: "Invalid macro." }
        val updated = all().filterNot { it.id == macro.id } + macro
        val array = JSONArray()
        updated.forEach { array.put(encode(it)) }
        prefs.edit().putString("macros", array.toString()).apply()
    }

    fun delete(id: String) {
        val array = JSONArray()
        all().filterNot { it.id == id }.forEach { array.put(encode(it)) }
        prefs.edit().putString("macros", array.toString()).apply()
    }

    fun appendLog(message: String) {
        val entries = runCatching { JSONArray(prefs.getString("logs", "[]")) }.getOrDefault(JSONArray())
        entries.put(JSONObject().put("at", System.currentTimeMillis()).put("message", message.take(240)))
        while (entries.length() > 100) entries.remove(0)
        prefs.edit().putString("logs", entries.toString()).apply()
    }

    fun recentLogs(limit: Int = 30): List<String> = runCatching {
        val entries = JSONArray(prefs.getString("logs", "[]"))
        (maxOf(0, entries.length() - limit) until entries.length()).map { index ->
            val entry = entries.getJSONObject(index)
            "${entry.optLong("at")}: ${entry.optString("message")}"
        }.reversed()
    }.getOrDefault(emptyList())

    private fun encode(macro: PhotoMacro) = JSONObject().apply {
        put("id", macro.id)
        put("name", macro.name)
        put("targetPackage", macro.targetPackage)
        put("steps", JSONArray().apply {
            macro.steps.forEach { step ->
                put(JSONObject().apply {
                    put("action", step.action.name)
                    put("value", step.value)
                    put("x", step.x.toDouble())
                    put("y", step.y.toDouble())
                    put("x2", step.x2.toDouble())
                    put("y2", step.y2.toDouble())
                    put("delayMs", step.delayMs)
                    put("repeatCount", step.repeatCount)
                    put("skipCount", step.skipCount)
                })
            }
        })
    }

    private fun decode(json: JSONObject): PhotoMacro {
        val stepsJson = json.optJSONArray("steps") ?: JSONArray()
        val steps = (0 until stepsJson.length()).mapNotNull { index ->
            val item = stepsJson.optJSONObject(index) ?: return@mapNotNull null
            val action = runCatching { MacroAction.valueOf(item.getString("action")) }.getOrNull()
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
        return PhotoMacro(
            id = json.optString("id", UUID.randomUUID().toString()),
            name = json.optString("name", "Untitled macro"),
            targetPackage = json.optString("targetPackage", "com.google.android.apps.photos"),
            steps = steps,
        )
    }
}


fun validateMacroSteps(steps: List<MacroStep>): String? {
    if (steps.isEmpty()) return "A macro needs at least one step."
    if (steps.size > 500) return "A macro cannot exceed 500 steps."
    var loopDepth = 0
    steps.forEachIndexed { index, step ->
        if (step.delayMs !in 0L..30_000L) return "Step ${index + 1} has an invalid delay."
        if (step.repeatCount !in 1..100) return "Step ${index + 1} repeat count must be 1–100."
        if (step.skipCount !in 0..500) return "Step ${index + 1} has an invalid conditional skip count."
        if (!step.x.isFinite() || !step.y.isFinite() || !step.x2.isFinite() || !step.y2.isFinite()) {
            return "Step ${index + 1} has invalid coordinates."
        }
        if (step.action in setOf(MacroAction.TapText, MacroAction.TapDescription, MacroAction.TapViewId,
                MacroAction.IfTextExists, MacroAction.IfTextMissing) && step.value.isBlank()) {
            return "Step ${index + 1} needs a text or view-ID target."
        }
        if (step.action in setOf(MacroAction.IfTextExists, MacroAction.IfTextMissing) &&
            steps.drop(index + 1).take(step.skipCount).any { it.action == MacroAction.LoopStart || it.action == MacroAction.LoopEnd }
        ) {
            return "Step ${index + 1} cannot conditionally skip a loop boundary."
        }
        when (step.action) {
            MacroAction.LoopStart -> {
                loopDepth++
                if (loopDepth > 5) return "Loops may only be nested five levels deep."
            }
            MacroAction.LoopEnd -> {
                if (loopDepth == 0) return "Step ${index + 1} closes a loop that was never opened."
                loopDepth--
            }
            else -> Unit
        }
    }
    if (loopDepth != 0) return "Every loop start needs a matching loop end."
    return null
}
