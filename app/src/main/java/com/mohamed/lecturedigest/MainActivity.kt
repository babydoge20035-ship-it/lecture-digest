package com.mohamed.lecturedigest

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var inputScroll: ScrollView
    private lateinit var resultScreen: LinearLayout
    private lateinit var sourceField: EditText
    private lateinit var keyField: EditText
    private lateinit var fileLabel: TextView
    private lateinit var statusLabel: TextView
    private lateinit var progress: ProgressBar
    private lateinit var goButton: Button
    private lateinit var cancelButton: Button
    private lateinit var quotaLabel: TextView

    private var pickedUri: Uri? = null
    private var pickedMime: String = ""
    private var pickedName: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Quota.attach(this)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Palette.bg)

        inputScroll = ScrollView(this)
        resultScreen = LinearLayout(this)
        resultScreen.orientation = LinearLayout.VERTICAL
        resultScreen.visibility = View.GONE

        inputScroll.addView(buildInputScreen())
        root.addView(
            inputScroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            resultScreen,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
        refreshQuota()
    }

    override fun onResume() {
        super.onResume()
        refreshQuota()
    }

    /** The key in use: whatever is typed, else the one built into the app. */
    private fun activeKey(): String {
        val typed = keyField.text.toString().trim()
        return if (typed.isNotEmpty()) typed else BuildConfig.GEMINI_API_KEY
    }

    /**
     * Shows which key is being spent and how many requests that key has used today.
     * Every key has its own count, so switching keys shows the other key's number.
     */
    private fun refreshQuota() {
        if (!::quotaLabel.isInitialized) return
        val key = activeKey()
        val used = Quota.usedToday(key)
        val which = when {
            key.isEmpty() -> "No key yet"
            key == BuildConfig.GEMINI_API_KEY -> "Using the key built into the app"
            else -> "Using the key ending in " + Quota.tail(key)
        }
        quotaLabel.text = which + "\n" +
            "Requests sent today: $used of ${Quota.DAILY_LIMIT}\n" +
            "The app's own count, kept separately for each key. " +
            "Google's usage page is the authority. It resets at midnight Pacific time."
        quotaLabel.setTextColor(if (used >= Quota.DAILY_LIMIT) Palette.bad else Palette.muted)
    }

    // ---------------------------------------------------------------- screens

    private fun buildInputScreen(): View {
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(dp(22), dp(30), dp(22), dp(40))

        column.addView(heading(getString(R.string.app_name)))
        column.addView(note(getString(R.string.subtitle)))

        quotaLabel = TextView(this)
        quotaLabel.textSize = 12f
        quotaLabel.setTextColor(Palette.muted)
        quotaLabel.setPadding(0, dp(8), 0, dp(4))
        column.addView(quotaLabel)

        column.addView(caption(getString(R.string.source_label)))
        sourceField = EditText(this)
        sourceField.hint = getString(R.string.source_hint)
        sourceField.setTextColor(Palette.text)
        sourceField.setHintTextColor(Palette.muted)
        sourceField.textSize = 15f
        sourceField.minLines = 3
        sourceField.gravity = Gravity.TOP or Gravity.START
        sourceField.inputType =
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        sourceField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(editable: Editable?) {
                if (pickedUri != null && editable != null && editable.isNotEmpty()) {
                    pickedUri = null
                    pickedMime = ""
                    pickedName = ""
                    fileLabel.visibility = View.GONE
                }
            }
        })
        column.addView(sourceField, fullWidth())

        val pickRow = LinearLayout(this)
        pickRow.orientation = LinearLayout.HORIZONTAL

        val pickPdf = Button(this)
        pickPdf.text = getString(R.string.pick_pdf)
        styleSecondary(pickPdf)
        pickPdf.setOnClickListener { pickFile("application/pdf") }

        val pickMedia = Button(this)
        pickMedia.text = getString(R.string.pick_media)
        styleSecondary(pickMedia)
        pickMedia.setOnClickListener { pickFile(null) }

        pickRow.addView(
            pickPdf,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        pickRow.addView(
            pickMedia,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        column.addView(pickRow, fullWidth())

        fileLabel = TextView(this)
        fileLabel.setTextColor(Palette.accent)
        fileLabel.textSize = 13f
        fileLabel.visibility = View.GONE
        column.addView(fileLabel)

        column.addView(caption(getString(R.string.key_label)))
        keyField = EditText(this)
        keyField.hint = getString(R.string.key_hint)
        keyField.setTextColor(Palette.text)
        keyField.setHintTextColor(Palette.muted)
        keyField.textSize = 15f
        keyField.inputType =
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val saved = SecretStore.load(this)
        val legacy = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_API, "").orEmpty()
        if (saved.isEmpty() && legacy.isNotEmpty()) {
            // An older build kept it in plain preferences; move it into the protected store.
            SecretStore.save(this, legacy)
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_API).apply()
        }
        val remembered = if (saved.isNotEmpty()) saved else legacy
        keyField.setText(if (remembered.isNotEmpty()) remembered else BuildConfig.GEMINI_API_KEY)
        keyField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(editable: Editable?) {
                refreshQuota()
            }
        })
        column.addView(keyField, fullWidth())

        goButton = Button(this)
        goButton.text = getString(R.string.go)
        goButton.setTextColor(Palette.onAccent)
        goButton.backgroundTintList = ColorStateList.valueOf(Palette.primary)
        goButton.setOnClickListener { makeDigest() }
        val goParams = fullWidth()
        goParams.topMargin = dp(8)
        column.addView(goButton, goParams)

        cancelButton = Button(this)
        cancelButton.text = "Cancel"
        styleSecondary(cancelButton)
        cancelButton.visibility = View.GONE
        cancelButton.setOnClickListener {
            cancelRequested = true
            showStatus("Cancelling. The server may still finish the part it is on.")
        }
        column.addView(cancelButton, fullWidth())

        progress = ProgressBar(this)
        progress.visibility = View.GONE
        column.addView(progress)

        statusLabel = TextView(this)
        statusLabel.setTextColor(Palette.muted)
        statusLabel.textSize = 13f
        statusLabel.visibility = View.GONE
        column.addView(statusLabel)

        return column
    }

    private fun showResult(digest: Digest) {
        resultScreen.removeAllViews()

        val header = LinearLayout(this)
        header.orientation = LinearLayout.VERTICAL
        header.setPadding(dp(22), dp(26), dp(22), dp(6))

        val back = Button(this)
        back.text = getString(R.string.new_digest)
        styleSecondary(back)
        back.setOnClickListener {
            resultScreen.visibility = View.GONE
            inputScroll.visibility = View.VISIBLE
            refreshQuota()
        }
        header.addView(back)
        resultScreen.addView(header)

        val digestColumn = LinearLayout(this)
        digestColumn.orientation = LinearLayout.VERTICAL
        digestColumn.setPadding(dp(22), dp(6), dp(22), dp(48))

        digestColumn.addView(heading(digest.title.ifBlank { "Digest" }))
        digest.formatWarning?.let { digestColumn.addView(note(it)) }

        if (digest.summary.isNotBlank()) {
            digestColumn.addView(caption("Summary"))
            val body = body(digest.summary)
            body.setTextIsSelectable(true)
            digestColumn.addView(body)
        }

        if (digest.keyPoints.isNotEmpty()) {
            digestColumn.addView(caption("Key points"))
            digest.keyPoints.forEach { digestColumn.addView(bullet(it)) }
        }

        if (digest.flashcards.isNotEmpty()) {
            digestColumn.addView(caption("Flashcards (${digest.flashcards.size})"))
            digest.flashcards.forEachIndexed { index, card ->
                val box = LinearLayout(this)
                box.orientation = LinearLayout.VERTICAL
                box.setBackgroundColor(Palette.card)
                box.setPadding(dp(14), dp(12), dp(14), dp(12))

                val question = TextView(this)
                question.text = "${index + 1}. ${card.question}"
                question.setTextColor(Palette.text)
                question.textSize = 15f
                question.setTypeface(question.typeface, Typeface.BOLD)
                box.addView(question)

                val answer = TextView(this)
                answer.text = card.answer
                answer.setTextColor(Palette.muted)
                answer.textSize = 14f
                answer.setPadding(0, dp(6), 0, 0)
                box.addView(answer)

                val params = fullWidth()
                params.bottomMargin = dp(8)
                digestColumn.addView(box, params)
            }
        }

        if (digest.quiz.isNotEmpty()) {
            digestColumn.addView(caption("Quiz (${digest.quiz.size})"))

            val groups = ArrayList<RadioGroup>()
            val notes = ArrayList<TextView>()

            digest.quiz.forEachIndexed { index, item ->
                val question = TextView(this)
                question.text = "${index + 1}. ${item.question}"
                question.setTextColor(Palette.text)
                question.textSize = 15f
                question.setTypeface(question.typeface, Typeface.BOLD)
                question.setPadding(0, dp(12), 0, dp(4))
                digestColumn.addView(question)

                val group = RadioGroup(this)
                group.orientation = RadioGroup.VERTICAL
                item.options.forEachIndexed { optionIndex, option ->
                    val button = RadioButton(this)
                    button.id = View.generateViewId()
                    button.tag = optionIndex
                    button.text = option
                    button.setTextColor(Palette.text)
                    button.textSize = 14f
                    group.addView(button)
                }
                digestColumn.addView(group)
                groups.add(group)

                val note = TextView(this)
                note.textSize = 13f
                note.visibility = View.GONE
                note.setPadding(0, dp(2), 0, dp(8))
                digestColumn.addView(note)
                notes.add(note)
            }

            val check = Button(this)
            check.text = getString(R.string.check_answers)
            check.setTextColor(Palette.onAccent)
            check.backgroundTintList = ColorStateList.valueOf(Palette.accent)

            val score = TextView(this)
            score.setTextColor(Palette.text)
            score.textSize = 14f
            score.setPadding(0, dp(10), 0, 0)

            check.setOnClickListener {
                var right = 0
                digest.quiz.forEachIndexed { index, item ->
                    val group = groups[index]
                    val note = notes[index]
                    note.visibility = View.VISIBLE
                    val picked = group.checkedRadioButtonId
                    val correct = item.options.getOrNull(item.correctIndex).orEmpty()
                    if (picked == -1) {
                        note.setTextColor(Palette.muted)
                        note.text = "Not answered. Answer: $correct"
                    } else {
                        val chosen = group.findViewById<RadioButton>(picked)
                        val chosenIndex = (chosen?.tag as? Int) ?: -1
                        if (chosenIndex == item.correctIndex) {
                            right++
                            note.setTextColor(Palette.good)
                            note.text = if (item.explanation.isBlank()) {
                                "Correct."
                            } else {
                                "Correct. ${item.explanation}"
                            }
                        } else {
                            note.setTextColor(Palette.bad)
                            val why = if (item.explanation.isBlank()) "" else " ${item.explanation}"
                            note.text = "Not quite. Answer: $correct.$why"
                        }
                    }
                }
                score.text = "Score: $right / ${digest.quiz.size}"
            }

            digestColumn.addView(check, fullWidth())
            digestColumn.addView(score)
        }

        val digestScroll = ScrollView(this)
        digestScroll.addView(digestColumn)

        val transcript = digest.transcript
        if (transcript.isNullOrBlank()) {
            resultScreen.addView(digestScroll, weightOne())
            resultScreen.visibility = View.VISIBLE
            inputScroll.visibility = View.GONE
            return
        }

        val transcriptColumn = LinearLayout(this)
        transcriptColumn.orientation = LinearLayout.VERTICAL
        transcriptColumn.setPadding(dp(22), dp(6), dp(22), dp(48))

        digest.transcriptNote?.let { transcriptColumn.addView(note(it)) }

        val copy = Button(this)
        copy.text = "Copy transcript"
        styleSecondary(copy)
        copy.setOnClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Transcript", transcript))
            copy.text = "Copied"
        }
        transcriptColumn.addView(copy, fullWidth())

        val words = TextView(this)
        words.text = transcript
        words.setTextColor(Palette.text)
        words.textSize = 15f
        words.setLineSpacing(dp(4).toFloat(), 1f)
        words.setTextIsSelectable(true)
        words.setPadding(0, dp(10), 0, 0)
        transcriptColumn.addView(words)

        val transcriptScroll = ScrollView(this)
        transcriptScroll.addView(transcriptColumn)
        transcriptScroll.visibility = View.GONE

        val tabRow = LinearLayout(this)
        tabRow.orientation = LinearLayout.HORIZONTAL
        tabRow.setPadding(dp(22), dp(2), dp(22), dp(8))

        val wordCount = transcript.trim().split(" ", "\n", "\t").count { it.isNotBlank() }

        val digestTab = Button(this)
        digestTab.text = "Digest"
        val transcriptTab = Button(this)
        transcriptTab.text = "Transcript ($wordCount words)"

        fun select(showTranscript: Boolean) {
            digestScroll.visibility = if (showTranscript) View.GONE else View.VISIBLE
            transcriptScroll.visibility = if (showTranscript) View.VISIBLE else View.GONE
            digestTab.backgroundTintList = ColorStateList.valueOf(
                if (showTranscript) Palette.card else Palette.primary
            )
            digestTab.setTextColor(if (showTranscript) Palette.text else Palette.onAccent)
            transcriptTab.backgroundTintList = ColorStateList.valueOf(
                if (showTranscript) Palette.primary else Palette.card
            )
            transcriptTab.setTextColor(if (showTranscript) Palette.onAccent else Palette.text)
        }
        digestTab.setOnClickListener { select(false) }
        transcriptTab.setOnClickListener { select(true) }

        tabRow.addView(
            digestTab,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        tabRow.addView(
            transcriptTab,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )

        resultScreen.addView(tabRow)
        resultScreen.addView(digestScroll, weightOne())
        resultScreen.addView(transcriptScroll, weightOne())
        select(false)

        resultScreen.visibility = View.VISIBLE
        inputScroll.visibility = View.GONE
    }

    private fun weightOne(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)

    // ------------------------------------------------------------------ work

    private var busy = false
    private var stage = ""
    private var startedAt = 0L
    private var cancelRequested = false

    private val ticker = object : Runnable {
        override fun run() {
            if (!busy) return
            statusLabel.text = stage + "   " + elapsed()
            ui.postDelayed(this, 1000)
        }
    }

    private fun elapsed(): String {
        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    private fun say(text: String) {
        stage = text
        ui.post { statusLabel.text = text + "   " + elapsed() }
    }

    private fun pickFile(mime: String?) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            if (mime != null) {
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(mime))
            } else {
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*"))
            }
        }
        startActivityForResult(intent, PICK_FILE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_FILE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        // A file and typed text are alternatives: picking one clears the other.
        sourceField.setText("")
        pickedUri = uri
        pickedMime = normaliseMime(contentResolver.getType(uri).orEmpty())
        pickedName = displayName(uri)
        fileLabel.text = "Attached: $pickedName"
        fileLabel.visibility = View.VISIBLE
    }

    private fun makeDigest() {
        val apiKey = keyField.text.toString().trim()
        if (apiKey.isEmpty()) {
            showStatus("Paste your Gemini API key first. Create one at aistudio.google.com/apikey.")
            return
        }
        SecretStore.save(this, apiKey)

        val typed = sourceField.text.toString().trim()
        val uri = pickedUri
        if (uri == null && typed.isEmpty()) {
            showStatus("Give me something to work from: a YouTube link, a file, or pasted notes.")
            return
        }
        if (uri == null && typed.startsWith("http") && !isYouTube(typed)) {
            showStatus("Only YouTube links can be read from a URL. Paste the notes instead, or pick a file.")
            return
        }
        if (uri != null && pickedMime.isBlank()) {
            showStatus("That file type is not supported. Use a PDF or an audio or video file.")
            return
        }

        cancelRequested = false
        setBusy(true)
        say("Getting started")

        worker.execute {
            val outcome = runCatching {
                when {
                    uri != null && pickedMime == "application/pdf" -> fromPdf(apiKey, uri)
                    uri != null -> fromRecording(apiKey, uri, pickedMime)
                    isYouTube(typed) -> fromYouTube(apiKey, typed)
                    else -> GeminiClient.digest(apiKey, Source.Notes(typed))
                }
            }
            ui.post {
                setBusy(false)
                refreshQuota()
                outcome.fold(
                    onSuccess = { showResult(it) },
                    onFailure = { showStatus(it.message ?: "Something went wrong.") }
                )
            }
        }
    }

    /** A PDF: one request when it is short, chunks and a merge when it is a book. */
    private fun fromPdf(apiKey: String, uri: Uri): Digest {
        val size = fileSize(uri)
        say("Uploading the PDF (${size / (1024 * 1024)} MB)")
        val address = GeminiClient.upload(apiKey, contentResolver, uri, "application/pdf", size)
        checkCancelled()

        val pages = pageCount(uri)
        if (pages <= Config.CHUNK_PAGES) {
            say("Reading the document")
            return GeminiClient.document(apiKey, address, 1, if (pages > 0) pages else 1)
        }

        val planned = (pages + Config.CHUNK_PAGES - 1) / Config.CHUNK_PAGES
        val chunks = minOf(planned, Config.MAX_CHUNKS)
        val covered = chunks * Config.CHUNK_PAGES
        val parts = mutableListOf<GeminiClient.Partial>()

        for (index in 0 until chunks) {
            checkCancelled()
            val start = index * Config.CHUNK_PAGES + 1
            val end = minOf(start + Config.CHUNK_PAGES - 1, pages)
            say("Summarising pages $start-$end of $pages  (part ${index + 1} of $chunks)")
            parts.add(GeminiClient.pages(apiKey, address, start, end))
            if (index < chunks - 1) {
                checkCancelled()
                Thread.sleep(Config.PACE_MS)
            }
        }

        checkCancelled()
        say("Merging ${parts.size} parts into one digest")
        val note = if (chunks < planned) {
            "This book is long, so this digest covers pages 1-$covered of $pages."
        } else {
            null
        }
        return GeminiClient.combine(apiKey, parts, note)
    }

    /** An audio or video file: upload once, then let the server work in the background. */
    private fun fromRecording(apiKey: String, uri: Uri, mime: String): Digest {
        val size = fileSize(uri)
        val seconds = durationSeconds(uri)
        say("Uploading the recording (" + (size / (1024 * 1024)) + " MB)")
        val address = GeminiClient.upload(apiKey, contentResolver, uri, mime, size)
        checkCancelled()

        val part = JSONObject()
            .put("type", if (mime.startsWith("audio/")) "audio" else "video")
            .put("uri", address)
            .put("mime_type", mime)
        if (mime.startsWith("video/")) part.put("processing", "agentic")

        say("Working on the recording")
        val id = GeminiClient.startBackground(apiKey, part)
        val digest = awaitJob(apiKey, id, "the recording")

        val (text, note) = transcribeAll(apiKey, address, mime, seconds)
        return digest.copy(transcript = text, transcriptNote = note)
    }

    /**
     * Word for word text of a recording or a video, in pieces when the length is known.
     * A YouTube link has no known length, so it is asked for in one request, and the
     * transcript tab says plainly when the answer was cut short.
     */
    private fun transcribeAll(
        apiKey: String,
        address: String,
        mime: String?,
        seconds: Int
    ): Pair<String?, String?> {
        val words = StringBuilder()
        var note: String? = null
        val isAudio = mime != null && mime.startsWith("audio/")
        val window = if (isAudio) Config.TRANSCRIPT_WINDOW_SECONDS else Config.VIDEO_WINDOW_SECONDS

        if (seconds <= 0) {
            // A whole video is too long to hold a phone connection open for, so it runs on
            // Google's side and the app asks how it is doing.
            say("Transcribing the whole video")
            val piece = awaitTranscript(apiKey, address, mime, null, null)
            if (piece.cutOff) note = CUT_SHORT
            if (piece.text.isNotBlank()) words.append(piece.text)
            val whole = words.toString().trim()
            return Pair(if (whole.isEmpty()) null else whole, note)
        }

        val needed = (seconds + window - 1) / window
        val doing = minOf(needed, Config.MAX_TRANSCRIPT_WINDOWS)
        for (index in 0 until doing) {
            checkCancelled()
            val start = index * window
            val end = minOf(start + window, seconds)
            say("Transcribing part " + (index + 1) + " of " + doing)
            val piece = awaitTranscript(apiKey, address, mime, start, end)
            if (piece.cutOff) note = CUT_SHORT
            if (piece.text.isNotBlank()) {
                if (words.isNotEmpty()) words.append("\n\n")
                words.append(piece.text)
            }
            if (index < doing - 1) {
                checkCancelled()
                Thread.sleep(Config.PACE_MS)
            }
        }
        if (needed > doing) {
            val covered = doing * window / 60
            val total = (seconds + 59) / 60
            note = "This recording is long, so the transcript covers the first $covered minutes of $total."
        }
        val joined = words.toString().trim()
        return Pair(if (joined.isEmpty()) null else joined, note)
    }

    /** Starts one transcription and waits for it, keeping the stage text on screen. */
    private fun awaitTranscript(
        apiKey: String,
        address: String,
        mime: String?,
        start: Int?,
        end: Int?
    ): GeminiClient.TranscriptPart {
        val id = GeminiClient.startTranscript(apiKey, address, mime, start, end)
        while (true) {
            checkCancelled()
            Thread.sleep(Config.POLL_MS)
            val job = GeminiClient.pollTranscript(apiKey, id)
            if (job.done) {
                return job.part ?: throw GeminiException(job.failure ?: "The transcription failed.")
            }
        }
    }

    /** Length of a recording, in seconds, or zero when the phone cannot tell. */
    private fun durationSeconds(uri: Uri): Int = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            val millis = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            (millis / 1000).toInt()
        } finally {
            retriever.release()
        }
    }.getOrDefault(0)

    /** A YouTube link: Gemini reads the video itself, in the background. */
    private fun fromYouTube(apiKey: String, url: String): Digest {
        val part = JSONObject()
            .put("type", "video")
            .put("uri", url)
            .put("processing", "agentic")
        say("Sending the link to Gemini")
        val id = GeminiClient.startBackground(apiKey, part)
        val digest = awaitJob(apiKey, id, "the video")

        // A YouTube video's length is not known here, so the words are asked for in one
        // request, and the tab says so if the answer was cut short.
        val (text, note) = transcribeAll(apiKey, url, null, 0)
        return digest.copy(transcript = text, transcriptNote = note)
    }

    private fun awaitJob(apiKey: String, id: String, what: String): Digest {
        while (true) {
            checkCancelled()
            Thread.sleep(Config.POLL_MS)
            val poll = GeminiClient.poll(apiKey, id)
            if (poll.done) {
                return poll.digest ?: throw GeminiException(
                    poll.failure ?: "The job on $what failed. Try again."
                )
            }
            say("Still working on $what")
        }
    }

    private fun checkCancelled() {
        if (cancelRequested) throw GeminiException("Cancelled.")
    }

    private fun fileSize(uri: Uri): Long {
        val size = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
        }.getOrNull() ?: 0L
        return if (size > 0) size else 1L
    }

    private fun pageCount(uri: Uri): Int {
        return runCatching {
            val descriptor = contentResolver.openFileDescriptor(uri, "r") ?: return 0
            val renderer = PdfRenderer(descriptor)
            try {
                renderer.pageCount
            } finally {
                renderer.close()
                descriptor.close()
            }
        }.getOrDefault(0)
    }

    private fun setBusy(value: Boolean) {
        busy = value
        goButton.isEnabled = !value
        cancelButton.visibility = if (value) View.VISIBLE else View.GONE
        progress.visibility = if (value) View.VISIBLE else View.GONE
        if (value) {
            startedAt = SystemClock.elapsedRealtime()
            statusLabel.visibility = View.VISIBLE
            statusLabel.setTextColor(Palette.muted)
            ui.removeCallbacks(ticker)
            ui.post(ticker)
        } else {
            ui.removeCallbacks(ticker)
        }
    }

    private fun showStatus(message: String) {
        ui.removeCallbacks(ticker)
        progress.visibility = View.GONE
        statusLabel.text = message
        statusLabel.setTextColor(Palette.text)
        statusLabel.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- helpers

    private fun isYouTube(text: String): Boolean = Regex(
        "(youtube\\.com/(watch|shorts|live|embed)|youtu\\.be/)",
        RegexOption.IGNORE_CASE
    ).containsMatchIn(text)

    private fun normaliseMime(raw: String): String {
        val mime = raw.lowercase()
        return when {
            mime == "audio/mp4" || mime == "audio/x-m4a" -> "audio/m4a"
            mime == "audio/mpeg" || mime == "audio/mp3" -> "audio/mp3"
            mime == "audio/x-wav" || mime == "audio/wave" -> "audio/wav"
            mime == "application/pdf" -> "application/pdf"
            mime.startsWith("audio/") || mime.startsWith("video/") -> mime
            else -> ""
        }
    }

    private fun displayName(uri: Uri): String {
        val name = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
        return name ?: uri.lastPathSegment ?: "file"
    }

    private fun heading(text: String): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextColor(Palette.text)
        view.textSize = 25f
        view.setTypeface(view.typeface, Typeface.BOLD)
        view.setPadding(0, dp(4), 0, dp(6))
        return view
    }

    private fun caption(text: String): TextView {
        val view = TextView(this)
        view.text = text.uppercase()
        view.setTextColor(Palette.accent)
        view.textSize = 12f
        view.setTypeface(view.typeface, Typeface.BOLD)
        view.setPadding(0, dp(16), 0, dp(6))
        return view
    }

    private fun note(text: String): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextColor(Palette.muted)
        view.textSize = 14f
        view.setPadding(0, dp(2), 0, dp(8))
        return view
    }

    private fun body(text: String): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextColor(Palette.text)
        view.textSize = 15f
        view.setLineSpacing(dp(3).toFloat(), 1f)
        return view
    }

    private fun bullet(text: String): TextView {
        val view = TextView(this)
        view.text = "\u2022  $text"
        view.setTextColor(Palette.text)
        view.textSize = 15f
        view.setPadding(0, dp(3), 0, dp(3))
        return view
    }

    private fun styleSecondary(button: Button) {
        button.setTextColor(Palette.text)
        button.backgroundTintList = ColorStateList.valueOf(Palette.card)
    }

    private fun fullWidth(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val PICK_FILE = 1001
        const val PREFS = "lecture_digest"
        const val KEY_API = "gemini_api_key"
        const val CUT_SHORT =
            "Google's answer hit its length limit, so the transcript may stop before the end."
    }
}
