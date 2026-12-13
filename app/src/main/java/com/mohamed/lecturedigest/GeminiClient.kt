package com.mohamed.lecturedigest

import android.content.ContentResolver
import android.util.Base64
import android.net.Uri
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
    val formatWarning: String? = null,
    /** Word for word text of a recording, when one was asked for. */
    val transcript: String? = null,
    /** Set when the transcript is partial, so the screen can say so. */
    val transcriptNote: String? = null
)

/** What the user gave us to work from. */
sealed class Source {
    data class Notes(val text: String) : Source()
    data class YouTube(val url: String) : Source()
    data class Upload(val bytes: ByteArray, val mimeType: String) : Source()
}

class GeminiException(message: String, val retryable: Boolean = false) : Exception(message)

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
            Quota.record(apiKey)
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw GeminiException(explain(code, text), retryable = retryable(code, text))
            }
            return text
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Retrying helps with per minute limits and server hiccups. It does not help when the
     * daily free allowance is gone, so that one is reported straight away.
     */
    private fun retryable(code: Int, body: String): Boolean {
        if (code >= 500) return true
        if (code != 429) return false
        return !body.contains("per day", ignoreCase = true)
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
            code == 429 && message.contains("per day", ignoreCase = true) ->
                "The free Gemini allowance for today is used up. The free tier allows 20 requests " +
                    "a day and it resets at midnight Pacific time. A long book uses several of " +
                    "them, so save the big ones for a fresh day.\n\n$message"
            code == 429 ->
                "The free quota for this key is used up for the moment. Wait a minute and try again.\n\n$message"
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

    // ------------------------------------------------- long jobs, books, files

    private const val UPLOAD_ENDPOINT =
        "https://generativelanguage.googleapis.com/upload/v1beta/files"

    /** A chunk of a book, summarised on its own. */
    data class Partial(val start: Int, val end: Int, val summary: String, val keyPoints: List<String>)

    /** One look at a background job. */
    data class Poll(val done: Boolean, val digest: Digest?, val failure: String?)

    /** Uploads the file once and returns the address the API can refer to. */
    fun upload(
        apiKey: String,
        resolver: ContentResolver,
        uri: Uri,
        mime: String,
        size: Long
    ): String {
        val connection = (URL(UPLOAD_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 600_000
            doOutput = true
            setFixedLengthStreamingMode(size)
            setRequestProperty("x-goog-api-key", apiKey)
            setRequestProperty("X-Goog-Upload-Protocol", "raw")
            setRequestProperty("X-Goog-Upload-Header-Content-Length", size.toString())
            setRequestProperty("X-Goog-Upload-Header-Content-Type", mime)
            setRequestProperty("Content-Type", mime)
        }
        try {
            val source = resolver.openInputStream(uri)
                ?: throw GeminiException("That file could not be opened.")
            source.use { input ->
                connection.outputStream.use { sink -> input.copyTo(sink, 64 * 1024) }
            }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw GeminiException(explain(code, text), retryable = retryable(code, text))
            }
            val file = JSONObject(text).optJSONObject("file")
                ?: throw GeminiException("The upload came back without a file.")
            val address = file.optString("uri")
            if (address.isBlank()) throw GeminiException("The upload came back without an address.")

            // A big recording can still be processing on Google's side when the upload
            // finishes. Asking for it too early would fail, so wait until it is ready.
            val name = file.optString("name")
            var state = file.optString("state")
            var waited = 0L
            while (state != "ACTIVE" && name.isNotBlank() && waited < 180_000L) {
                Thread.sleep(3_000L)
                waited += 3_000L
                val fresh = runCatching {
                    JSONObject(get(apiKey, "https://generativelanguage.googleapis.com/v1beta/" + name))
                }.getOrNull() ?: break
                state = fresh.optString("state")
            }
            if (state != "ACTIVE") {
                throw GeminiException(
                    "The file is still being processed on Google's side. Try again in a moment."
                )
            }
            return address
        } finally {
            connection.disconnect()
        }
    }

    /** Starts a background job for a video or audio part; returns its id. */
    fun startBackground(apiKey: String, part: JSONObject): String {
        val body = JSONObject()
            .put("model", Config.MODEL)
            .put("system_instruction", Config.SYSTEM_INSTRUCTION)
            .put("input", JSONArray().put(textPart(Config.PROMPT)).put(part))
            .put("background", true)
            .put("response_format", format())
            .toString()
        val reply = retrying { post(apiKey, body) }
        val id = JSONObject(reply).optString("id")
        if (id.isBlank()) throw GeminiException("The job did not start.")
        return id
    }

    /** Asks the server how a background job is doing. */
    fun poll(apiKey: String, id: String): Poll {
        val reply = get(apiKey, Config.ENDPOINT + "/" + id)
        val root = JSONObject(reply)
        return when (root.optString("status")) {
            "completed" -> Poll(true, parse(reply), null)
            "failed", "cancelled" -> Poll(true, null, failureText(root))
            else -> Poll(false, null, null)
        }
    }


    /** A whole small document in one request, full digest. */
    fun document(apiKey: String, fileAddress: String, start: Int, end: Int): Digest {
        val part = JSONObject()
            .put("type", "document")
            .put("uri", fileAddress)
            .put("mime_type", "application/pdf")
            .put(
                "processing",
                JSONObject()
                    .put("type", "static")
                    .put(
                        "page_options",
                        JSONObject().put("start_page", start).put("end_page", end)
                    )
            )
        val body = JSONObject()
            .put("model", Config.MODEL)
            .put("system_instruction", Config.SYSTEM_INSTRUCTION)
            .put("input", JSONArray().put(textPart(Config.PROMPT)).put(part))
            .put("response_format", format())
            .toString()
        return parse(retrying { post(apiKey, body) })
    }

    /** Summarises one page range of an uploaded PDF. */
    fun pages(apiKey: String, fileAddress: String, start: Int, end: Int): Partial {
        val part = JSONObject()
            .put("type", "document")
            .put("uri", fileAddress)
            .put("mime_type", "application/pdf")
            .put(
                "processing",
                JSONObject()
                    .put("type", "static")
                    .put(
                        "page_options",
                        JSONObject().put("start_page", start).put("end_page", end)
                    )
            )
        val body = JSONObject()
            .put("model", Config.MODEL)
            .put("system_instruction", Config.SYSTEM_INSTRUCTION)
            .put(
                "input",
                JSONArray()
                    .put(textPart(String.format(Config.CHUNK_PROMPT, start, end)))
                    .put(part)
            )
            .put("response_format", partialFormat())
            .toString()
        val reply = retrying { post(apiKey, body) }
        val root = JSONObject(reply)
        val parsed = runCatching { JSONObject(jsonText(root)) }.getOrNull()
            ?: throw GeminiException("A part of the book came back in an unexpected shape.")
        val points = mutableListOf<String>()
        parsed.optJSONArray("key_points")?.let { array ->
            for (i in 0 until array.length()) {
                val point = array.optString(i).trim()
                if (point.isNotEmpty()) points.add(point)
            }
        }
        return Partial(start, end, parsed.optString("summary").trim(), points)
    }

    /** Merges the parts into one digest for the whole book. */
    fun combine(apiKey: String, parts: List<Partial>, coverageNote: String?): Digest {
        val merged = StringBuilder()
        parts.forEach { part ->
            merged.append("Pages ").append(part.start).append("-").append(part.end).append(": ")
                .append(part.summary).append("\nKey points: ")
                .append(part.keyPoints.joinToString("; ")).append("\n\n")
        }
        val body = JSONObject()
            .put("model", Config.MODEL)
            .put("system_instruction", Config.SYSTEM_INSTRUCTION)
            .put(
                "input",
                JSONArray().put(textPart(Config.COMBINE_PROMPT + "\n\n" + merged.toString()))
            )
            .put("response_format", format())
            .toString()
        val digest = parse(retrying { post(apiKey, body) })
        return if (coverageNote == null) digest else digest.copy(formatWarning = coverageNote)
    }

    private fun textPart(text: String): JSONObject =
        JSONObject().put("type", "text").put("text", text)

    private fun format(): JSONObject = JSONObject()
        .put("type", "text")
        .put("mime_type", "application/json")
        .put("schema", schema())

    private fun partialFormat(): JSONObject = JSONObject()
        .put("type", "text")
        .put("mime_type", "application/json")
        .put(
            "schema",
            JSONObject()
                .put("type", "object")
                .put(
                    "properties",
                    JSONObject()
                        .put("summary", JSONObject().put("type", "string"))
                        .put(
                            "key_points",
                            JSONObject().put("type", "array")
                                .put("items", JSONObject().put("type", "string"))
                        )
                )
                .put("required", JSONArray().put("summary").put("key_points"))
        )

    private fun jsonText(root: JSONObject): String {
        val text = outputText(root).trim()
        var clean = text
        for (prefix in listOf("```json", "```")) {
            if (clean.startsWith(prefix)) clean = clean.substring(prefix.length)
        }
        if (clean.endsWith("```")) clean = clean.substring(0, clean.length - 3)
        return clean.trim()
    }

    private fun failureText(root: JSONObject): String {
        val errors = root.optJSONArray("errors")
        if (errors != null && errors.length() > 0) {
            val first = errors.optJSONObject(0)
            val message = first?.optString("message").orEmpty()
            if (message.isNotBlank()) return "The job failed: $message"
        }
        return "The job failed on Google's side. Try again."
    }

    private fun get(apiKey: String, url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 90_000
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw GeminiException(explain(code, text), retryable = retryable(code, text))
            }
            return text
        } finally {
            connection.disconnect()
        }
    }


    /**
     * Word for word text of one stretch of an uploaded recording.
     *
     * Audio can be cut into windows with start and end offsets, so a long lecture is
     * transcribed piece by piece instead of in one answer that might run out of room.
     * Video files have no offsets here, so they are sent whole.
     */
    fun transcribe(
        apiKey: String,
        address: String,
        mime: String?,
        startSeconds: Int?,
        endSeconds: Int?
    ): TranscriptPart {
        val reply = retrying {
            post(apiKey, transcriptBody(address, mime, startSeconds, endSeconds).toString())
        }
        val root = JSONObject(reply)
        return TranscriptPart(outputText(root).trim(), root.optString("status") == "incomplete")
    }

    /**
     * Starts a transcription that runs on Google's side. A whole video can take minutes, far
     * longer than a phone connection will wait, so the app polls instead of holding a request.
     */
    fun startTranscript(
        apiKey: String,
        address: String,
        mime: String?,
        startSeconds: Int?,
        endSeconds: Int?
    ): String {
        val body = transcriptBody(address, mime, startSeconds, endSeconds)
            .put("background", true)
            .toString()
        val reply = retrying { post(apiKey, body) }
        val id = JSONObject(reply).optString("id")
        if (id.isBlank()) throw GeminiException("The transcription did not start.")
        return id
    }

    /** One look at a running transcription. */
    data class TranscriptJob(val done: Boolean, val part: TranscriptPart?, val failure: String?)

    fun pollTranscript(apiKey: String, id: String): TranscriptJob {
        val root = JSONObject(get(apiKey, Config.ENDPOINT + "/" + id))
        return when (root.optString("status")) {
            "completed" -> TranscriptJob(true, TranscriptPart(outputText(root).trim(), false), null)
            "incomplete" -> TranscriptJob(true, TranscriptPart(outputText(root).trim(), true), null)
            "failed", "cancelled" -> TranscriptJob(true, null, failureText(root))
            else -> TranscriptJob(false, null, null)
        }
    }

    private fun transcriptBody(
        address: String,
        mime: String?,
        startSeconds: Int?,
        endSeconds: Int?
    ): JSONObject {
        val isAudio = mime != null && mime.startsWith("audio/")
        val part = JSONObject()
            .put("type", if (isAudio) "audio" else "video")
            .put("uri", address)
        if (mime != null) part.put("mime_type", mime)

        val processing = JSONObject().put("type", "static")
        if (startSeconds != null && endSeconds != null) {
            processing.put("start_offset", startSeconds.toString() + "s")
            processing.put("end_offset", endSeconds.toString() + "s")
        }
        if (!isAudio) {
            // Words come from the sound track. Skipping the frames keeps a long video small.
            processing.put("content_layers", JSONArray().put("audio"))
        }
        part.put("processing", processing)

        return JSONObject()
            .put("model", Config.MODEL)
            .put("system_instruction", Config.TRANSCRIBE_INSTRUCTION)
            .put("input", JSONArray().put(textPart(Config.TRANSCRIBE_PROMPT)).put(part))
    }

    /** One stretch of transcript, and whether the model ran out of room producing it. */
    data class TranscriptPart(val text: String, val cutOff: Boolean)

    /** Retries the requests that are worth retrying: rate limits and server hiccups. */
    private fun <T> retrying(block: () -> T): T {
        var last: GeminiException? = null
        for (attempt in 1..4) {
            try {
                return block()
            } catch (e: GeminiException) {
                last = e
                if (!e.retryable || attempt == 4) throw e
                Thread.sleep(minOf(60_000L, 10_000L * (1L shl (attempt - 1))))
            }
        }
        throw last ?: GeminiException("The request failed.")
    }

}
