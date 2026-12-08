package com.steadfast.app.ai

import com.steadfast.app.logging.SteadfastLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class GeminiCoachClient {

    suspend fun generateCoaching(apiKey: String, prompt: String): Result<String> =
        withContext(Dispatchers.IO) {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Add your Gemini API key in AI Coach settings, or use 'Send to Free AI' below.")
                )
            }

            runCatching {
                var lastError: Throwable? = null
                for (model in MODELS) {
                    val attempt = runCatching { callModel(model, cleanKey, prompt) }
                    val text = attempt.getOrNull()
                    if (text != null) return@runCatching text
                    lastError = attempt.exceptionOrNull()
                    // Only fall through to the next model when this one doesn't exist for us.
                    if (lastError !is ModelUnavailableException) break
                }
                throw lastError ?: IllegalStateException("Gemini request failed")
            }
        }

    private class ModelUnavailableException(message: String) : Exception(message)

    private fun callModel(model: String, apiKey: String, prompt: String): String {
        val endpoint = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            // Key in a header, not the URL, so it doesn't end up in logs or proxies.
            setRequestProperty("x-goog-api-key", apiKey)
        }

        val body = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))
            )
        }.toString()
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }

        val status = conn.responseCode
        val stream = if (status in 200..299) conn.inputStream else conn.errorStream
        val rawResponse = stream?.let { s -> BufferedReader(InputStreamReader(s, Charsets.UTF_8)).use { it.readText() } } ?: ""
        if (status == 404) {
            SteadfastLogger.w("GEMINI", "Model $model unavailable (404), trying next")
            throw ModelUnavailableException("Model $model not available")
        }
        if (status !in 200..299) {
            SteadfastLogger.e("GEMINI", "HTTP $status from $model: $rawResponse")
            error("Gemini API HTTP $status: $rawResponse")
        }
        SteadfastLogger.i("GEMINI", "Coaching response received from $model (HTTP $status)")

        val candidates = JSONObject(rawResponse).optJSONArray("candidates")
            ?: error("No candidates returned by Gemini API.")
        val parts = candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        val text = buildString {
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                if (part.optBoolean("thought", false)) continue
                append(part.optString("text", ""))
            }
        }.trim()
        if (text.isEmpty()) error("Gemini returned an empty answer.")
        return text
    }

    companion object {
        // Model names change often; the first one this API key can use wins.
        // The *-latest aliases follow Google's current release automatically.
        private val MODELS = listOf(
            "gemini-flash-lite-latest",
            "gemini-3.5-flash-lite",
            "gemini-flash-latest",
            "gemini-3.6-flash"
        )
    }
}
