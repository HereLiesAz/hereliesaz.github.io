package com.hereliesaz.admin

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class MacroAction { TapText, TapDescription, TapViewId, TapCoordinates, Back, Wait }

data class MacroStep(
    val action: MacroAction,
    val value: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val delayMs: Long = 500L,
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
                    put("delayMs", step.delayMs)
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
                delayMs = item.optLong("delayMs", 500L).coerceIn(0L, 30_000L),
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
