package com.example.subtranslate.data

import com.example.subtranslate.model.LangCode
import com.example.subtranslate.model.TranslationEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class TranslationRepository {

    suspend fun translate(
        text: String,
        source: LangCode,
        target: LangCode,
        engine: TranslationEngine,
        geminiApiKey: String
    ): String = withContext(Dispatchers.IO) {
        if (text.isBlank() || source == target) return@withContext text
        return@withContext when (engine) {
            TranslationEngine.AI_GEMINI -> translateWithGemini(text, source, target, geminiApiKey)
            TranslationEngine.GOOGLE_TRANSLATE -> translateWithGoogle(text, source, target)
        }
    }

    private fun translateWithGoogle(text: String, source: LangCode, target: LangCode): String {
        val q = URLEncoder.encode(text, "UTF-8")
        val urlStr =
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=${source.code}&tl=${target.code}&dt=t&q=$q"
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val sentences = JSONArray(body).getJSONArray(0)
        return buildString {
            for (i in 0 until sentences.length()) {
                append(sentences.getJSONArray(i).getString(0))
            }
        }
    }

    private fun translateWithGemini(
        text: String,
        source: LangCode,
        target: LangCode,
        apiKey: String
    ): String {
        if (apiKey.isBlank()) return "Gemini API Key ထည့်ပေးပါ"

        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
        val prompt = """
            Translate this movie subtitle from ${source.label} to ${target.label}.
            Return ONLY the natural subtitle line without extra notes.
            Text: $text
        """.trimIndent()

        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", prompt))
                    )
                )
            )
        }

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            doOutput = true
            connectTimeout = 10000
            readTimeout = 10000
        }
        conn.outputStream.bufferedWriter().use { it.write(payload.toString()) }

        val response = conn.inputStream.bufferedReader().use { it.readText() }
        val parts = JSONObject(response)
            .getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")
        return parts.getJSONObject(0).getString("text").trim()
    }
}
