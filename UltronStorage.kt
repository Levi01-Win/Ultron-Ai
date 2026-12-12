package com.darkshadow.ultron

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class MemoryRecord(val key: String, val value: String)
data class ChatEntry(val role: String, val text: String, val timestamp: Long)

class UltronStorage(context: Context) {
    private val prefs = context.getSharedPreferences("ultron_local_vault", Context.MODE_PRIVATE)

    var wakeWord: String
        get() = prefs.getString("wake_word", "Hey Ultron") ?: "Hey Ultron"
        set(value) = prefs.edit().putString("wake_word", value.trim().ifEmpty { "Hey Ultron" }).apply()

    var apiKey: String
        get() = prefs.getString("api_key", "") ?: ""
        set(value) = prefs.edit().putString("api_key", value.trim()).apply()

    var provider: String
        get() = prefs.getString("provider", "gemini") ?: "gemini"
        set(value) = prefs.edit().putString("provider", value).apply()

    var modelId: String
        get() = prefs.getString("model_id", "gemini-2.5-flash") ?: "gemini-2.5-flash"
        set(value) = prefs.edit().putString("model_id", value.trim()).apply()

    var continuousWake: Boolean
        get() = prefs.getBoolean("continuous_wake", false)
        set(value) = prefs.edit().putBoolean("continuous_wake", value).apply()

    fun getMemories(): List<MemoryRecord> {
        val raw = prefs.getString("memories_json", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            MemoryRecord(obj.optString("key"), obj.optString("value"))
        }
    }

    fun saveMemory(key: String, value: String) {
        val list = getMemories().filterNot { it.key.equals(key, ignoreCase = true) }.toMutableList()
        list.add(0, MemoryRecord(key, value))
        val arr = JSONArray()
        list.forEach { m ->
            arr.put(JSONObject().apply {
                put("key", m.key)
                put("value", m.value)
            })
        }
        prefs.edit().putString("memories_json", arr.toString()).apply()
    }

    fun deleteMemory(key: String) {
        val list = getMemories().filterNot { it.key.equals(key, ignoreCase = true) }
        val arr = JSONArray()
        list.forEach { m ->
            arr.put(JSONObject().apply {
                put("key", m.key)
                put("value", m.value)
            })
        }
        prefs.edit().putString("memories_json", arr.toString()).apply()
    }

    fun getHistory(): List<ChatEntry> {
        val raw = prefs.getString("chat_history", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return List(arr.length()) { i ->
            val obj = arr.getJSONObject(i)
            ChatEntry(obj.optString("role"), obj.optString("text"), obj.optLong("ts"))
        }
    }

    fun appendHistory(role: String, text: String) {
        val list = getHistory().toMutableList()
        list.add(ChatEntry(role, text, System.currentTimeMillis()))
        val trimmed = list.takeLast(60)
        val arr = JSONArray()
        trimmed.forEach { item ->
            arr.put(JSONObject().apply {
                put("role", item.role)
                put("text", item.text)
                put("ts", item.timestamp)
            })
        }
        prefs.edit().putString("chat_history", arr.toString()).apply()
    }

    fun clearHistory() {
        prefs.edit().remove("chat_history").apply()
    }
}
