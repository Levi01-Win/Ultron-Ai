package com.darkshadow.ultron

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class UltronResponse(
    val reply: String,
    val actionType: String? = null,
    val actionPayload: String? = null,
    val memoryKey: String? = null,
    val memoryValue: String? = null
)

object UltronAiClient {
    suspend fun ask(
        prompt: String,
        storage: UltronStorage
    ): UltronResponse = withContext(Dispatchers.IO) {
        val key = storage.apiKey
        if (key.isBlank()) {
            return@withContext UltronResponse(
                reply = "No API key configured. Open Settings to paste your Gemini or OpenRouter key."
            )
        }

        val memoriesText = storage.getMemories().joinToString("\n") { "- ${it.key}: ${it.value}" }
        val systemPrompt = """
            You are ULTRON, a precise, capable Android voice assistant.
            Keep spoken responses concise (1-3 sentences).
            Local Memory Vault:
            $memoriesText

            Return strict JSON with keys:
            - "reply": string (what to speak aloud)
            - "actionType": one of "none", "open_app", "web_search", "open_url", "set_timer", "set_alarm", "dial_number", "toggle_flashlight"
            - "actionPayload": string (e.g. app name like "YouTube", seconds for timer like "300", HH:MM for alarm, "on"/"off" for flashlight, or search query)
            - "memoryKey": string or "" (populate if user asks you to remember something)
            - "memoryValue": string or ""
        """.trimIndent()

        if (storage.provider == "openrouter") {
            callOpenRouter(key, storage.modelId.ifBlank { "openai/gpt-4o-mini" }, systemPrompt, prompt)
        } else {
            callGemini(key, storage.modelId.ifBlank { "gemini-2.5-flash" }, systemPrompt, prompt)
        }
    }

    private fun callGemini(apiKey: String, model: String, systemPrompt: String, userPrompt: String): UltronResponse {
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val body = JSONObject().apply {
            put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))))
            put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
        }
        val raw = postJson(endpoint, body.toString(), emptyMap())
        val text = JSONObject(raw)
            .getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
            .getJSONObject(0)
            .getString("text")
        return parseStructuredReply(text)
    }

    private fun callOpenRouter(apiKey: String, model: String, systemPrompt: String, userPrompt: String): UltronResponse {
        val body = JSONObject().apply {
            put("model", model)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userPrompt))
            })
        }
        val raw = postJson(
            "https://openrouter.ai/api/v1/chat/completions",
            body.toString(),
            mapOf("Authorization" to "Bearer $apiKey")
        )
        val text = JSONObject(raw)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
        return parseStructuredReply(text)
    }

    private fun parseStructuredReply(raw: String): UltronResponse {
        return try {
            val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val obj = JSONObject(cleaned)
            UltronResponse(
                reply = obj.optString("reply", cleaned),
                actionType = obj.optString("actionType").takeIf { it.isNotBlank() && it != "none" },
                actionPayload = obj.optString("actionPayload").takeIf { it.isNotBlank() },
                memoryKey = obj.optString("memoryKey").takeIf { it.isNotBlank() },
                memoryValue = obj.optString("memoryValue").takeIf { it.isNotBlank() }
            )
        } catch (_: Exception) {
            UltronResponse(reply = raw)
        }
    }

    private fun postJson(urlStr: String, payload: String, headers: Map<String, String>): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        OutputStreamWriter(conn.outputStream).use { it.write(payload) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val text = BufferedReader(InputStreamReader(stream)).use { it.readText() }
        if (conn.responseCode !in 200..299) {
            throw RuntimeException("HTTP ${conn.responseCode}: $text")
        }
        return text
    }
}
