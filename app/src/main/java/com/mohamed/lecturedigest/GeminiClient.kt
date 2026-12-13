package com.mohamed.lecturedigest

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class Flashcard(val question: String, val answer: String)

data class QuizItem(
    val question: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String
)

data class Digest(
    val title: String,
    val summary: String,
    val keyPoints: List<String>,
    val flashcards: List<Flashcard>,
    val quiz: List<QuizItem>,
    /** Set when Gemini answered but not in the expected shape. */
    val formatWarning: String? = null
)

/** What the user gave us to work from. */
sealed class Source {
    data class Notes(val text: String) : Source()
    data class YouTube(val url: String) : Source()
    data class Upload(val bytes: ByteArray, val mimeType: String) : Source()
}

class GeminiException(message: String) : Exception(message)

/**
 * Talks to the Gemini Interactions API.
 *
 * A YouTube link is sent as a video part holding the URL, which Gemini reads
 * itself. This app never downloads, scrapes or transcodes a video, so when
 * Gemini refuses a link the failure is reported and nothing else happens.
 */
object GeminiClient {

    fun digest(apiKey: String, source: Source): Digest {
        val reply = post(apiKey, buildBody(source))
        return parse(reply)
    }

    private fun buildBody(source: Source): String {
        val input = JSONArray()
        input.put(JSONObject().put("type", "text").put("text", Config.PROMPT))

        when (source) {
            is Source.Notes ->
                input.put(JSONObject().put("type", "text").put("text", source.text))

            is Source.YouTube ->
                input.put(JSONObject().put("type", "video").put("uri", source.url))

            is Source.Upload -> {
                val partType = when {
                    source.mimeType == "application/pdf" -> "document"
                    source.mimeType.startsWith("audio/") -> "audio"
                    else -> "video"
                }
                val encoded = Base64.encodeToString(source.bytes, Base64.NO_WRAP)
                input.put(
                    JSONObject()
                        .put("type", partType)
                        .put("mime_type", source.mimeType)
                        .put("data", encoded)
                )
            }
        }

        val format = JSONObject()
            .put("type", "text")
            .put("mime_type", "application/json")
            .put("schema", schema())

        return JSONObject()
            .put("model", Config.MODEL)
            .put("system_instruction", Config.SYSTEM_INSTRUCTION)
            .put("input", input)
            .put("response_format", format)
            .toString()
    }

    private fun schema(): JSONObject {
        val card = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("question", JSONObject().put("type", "string"))
                    .put("answer", JSONObject().put("type", "string"))
            )
            .put("required", JSONArray().put("question").put("answer"))

        val question = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("question", JSONObject().put("type", "string"))
                    .put(
                        "options",
                        JSONObject().put("type", "array")
                            .put("items", JSONObject().put("type", "string"))
                    )
                    .put("correct_index", JSONObject().put("type", "integer"))
                    .put("explanation", JSONObject().put("type", "string"))
            )
            .put(
                "required",
                JSONArray().put("question").put("options").put("correct_index")
            )

        return JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("title", JSONObject().put("type", "string"))
                    .put("summary", JSONObject().put("type", "string"))
                    .put(
                        "key_points",
                        JSONObject().put("type", "array")
                            .put("items", JSONObject().put("type", "string"))
                    )
                    .put(
                        "flashcards",
                        JSONObject().put("type", "array").put("items", card)
                    )
                    .put(
                        "quiz",
                        JSONObject().put("type", "array").put("items", question)
                    )
            )
            .put(
                "required",
                JSONArray().put("title").put("summary").put("key_points")
                    .put("flashcards").put("quiz")
            )
    }

    private fun post(apiKey: String, body: String): String {
        val connection = (URL(Config.ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 240_000
            doOutput = true
            setRequestProperty("x-goog-api-key", apiKey)
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw GeminiException(explain(code, text))
            return text
        } finally {
            connection.disconnect()
        }
    }

    /** Turns a Google error payload into something a person can act on. */
    private fun explain(code: Int, body: String): String {
        val detail = runCatching {
            val error = JSONObject(body).optJSONObject("error")
            error?.optString("message").orEmpty()
        }.getOrDefault("")
        val message = detail.ifBlank { body.take(400) }

        return when {
            code == 400 && message.contains("API key", ignoreCase = true) ->
                "The Gemini API key was rejected. Check it in Google AI Studio and paste it again."
            code == 400 && message.contains("video", ignoreCase = true) ->
                "Gemini could not read that video. Only public YouTube links work, and this app " +
                    "never downloads videos, so try a public link or paste the notes instead.\n\n$message"
            code == 400 ->
                "Gemini rejected the request.\n\n$message"
            code == 403 ->
                "This key is not allowed to use ${Config.MODEL}.\n\n$message"
            code == 404 ->
                "Model \"${Config.MODEL}\" was not found for this key.\n\n$message"
            code == 429 ->
                "The free quota for this key is used up. Wait a while or use another key.\n\n$message"
            code in 500..599 ->
                "Google's side failed (HTTP $code). Try again.\n\n$message"
            else ->
                "Request failed (HTTP $code).\n\n$message"
        }
    }

    private fun parse(reply: String): Digest {
        val root = JSONObject(reply)
        val text = outputText(root)

        if (text.isBlank()) {
            val status = root.optString("status")
            throw GeminiException(
                "Gemini returned no text (status: ${status.ifBlank { "unknown" }})."
            )
        }

        val json = text.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```")
            .trim()

        val parsed = runCatching { JSONObject(json) }.getOrNull()
            ?: return Digest(
                title = "",
                summary = text,
                keyPoints = emptyList(),
                flashcards = emptyList(),
                quiz = emptyList(),
                formatWarning = "Gemini answered, but not as JSON, so only the text is shown."
            )

        val keyPoints = mutableListOf<String>()
        parsed.optJSONArray("key_points")?.let { array ->
            for (i in 0 until array.length()) {
                val point = array.optString(i).trim()
                if (point.isNotEmpty()) keyPoints.add(point)
            }
        }

        val flashcards = mutableListOf<Flashcard>()
        parsed.optJSONArray("flashcards")?.let { array ->
            for (i in 0 until array.length()) {
                val card = array.optJSONObject(i) ?: continue
                val question = card.optString("question").trim()
                val answer = card.optString("answer").trim()
                if (question.isNotEmpty() && answer.isNotEmpty()) {
                    flashcards.add(Flashcard(question, answer))
                }
            }
        }

        val quiz = mutableListOf<QuizItem>()
        parsed.optJSONArray("quiz")?.let { array ->
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val question = item.optString("question").trim()
                val options = mutableListOf<String>()
                item.optJSONArray("options")?.let { list ->
                    for (j in 0 until list.length()) {
                        val option = list.optString(j).trim()
                        if (option.isNotEmpty()) options.add(option)
                    }
                }
                if (question.isEmpty() || options.size < 2) continue
                val index = item.optInt("correct_index", 0).coerceIn(0, options.size - 1)
                quiz.add(QuizItem(question, options, index, item.optString("explanation").trim()))
            }
        }

        return Digest(
            title = parsed.optString("title").trim(),
            summary = parsed.optString("summary").trim(),
            keyPoints = keyPoints,
            flashcards = flashcards,
            quiz = quiz
        )
    }

    /** Collects the text of every model_output step in the reply. */
    private fun outputText(root: JSONObject): String {
        val builder = StringBuilder()
        val steps = root.optJSONArray("steps") ?: return ""
        for (i in 0 until steps.length()) {
            val step = steps.optJSONObject(i) ?: continue
            if (step.optString("type") != "model_output") continue
            val content = step.optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                val part = content.optJSONObject(j) ?: continue
                if (part.optString("type") == "text") {
                    builder.append(part.optString("text"))
                }
            }
        }
        return builder.toString()
    }
}
