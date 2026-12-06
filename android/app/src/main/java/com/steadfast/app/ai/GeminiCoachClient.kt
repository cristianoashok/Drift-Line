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
                val endpoint = URL(
                    "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$cleanKey"
                )
                val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 25_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }

                val body = JSONObject().apply {
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().apply {
                                put(
                                    "parts",
                                    JSONArray().put(JSONObject().put("text", prompt))
                                )
                            }
                        )
                    )
                }.toString()

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(body)
                }

                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val rawResponse = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use {
                    it.readText()
                }
                if (status !in 200..299) {
                    SteadfastLogger.e("GEMINI", "HTTP $status: $rawResponse")
                    error("Gemini API HTTP $status: $rawResponse")
                }
                SteadfastLogger.i("GEMINI", "Coaching response received (HTTP $status)")

                val json = JSONObject(rawResponse)
                val candidates = json.optJSONArray("candidates")
                    ?: error("No candidates returned by Gemini API.")
                val first = candidates.getJSONObject(0)
                val parts = first.getJSONObject("content").getJSONArray("parts")
                parts.getJSONObject(0).getString("text").trim()
            }
        }
}
