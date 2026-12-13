package com.mohamed.lecturedigest

import android.graphics.Color

/**
 * Everything worth tuning lives here: the model, the endpoint, the size limit
 * and the instructions sent to Gemini. Nothing else in the app needs editing
 * to change how the digest is produced.
 */
object Config {

    /** Gemini model. Current family: gemini-4-carbon / gemini-4-neon / gemini-4-hydrogen. */
    const val MODEL = "gemini-4-hydrogen"

    /** Interactions API endpoint (the current Gemini API surface). */
    const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/interactions"

    /** Pages per chunk when a PDF is too long to digest in one request. */
    const val CHUNK_PAGES = 100

    /**
     * Pages per chunk. The free tier allows only 20 requests a day, so a book has to
     * use as few requests as it can: 100 pages a chunk keeps a 300 page book to 4 calls.
     */
    /** Pause between chunk requests so the free tier does not answer 429. */
    const val PACE_MS = 12_000L

    /** Beyond this many chunks a book is trimmed, and the digest says what it covered. */
    const val MAX_CHUNKS = 10

    /** How often to ask the server whether a long job has finished. */
    const val POLL_MS = 5_000L

    const val SYSTEM_INSTRUCTION =
        "You are a study assistant. You turn lectures, videos, PDFs and notes into accurate study " +
            "material. Never invent facts that are not in the material. Write in the same language " +
            "as the source."

    /** Window of audio transcribed per request. Fifteen minutes keeps each answer short. */
    const val TRANSCRIPT_WINDOW_SECONDS = 15 * 60

    /** Window of video transcribed per request. */
    const val VIDEO_WINDOW_SECONDS = 20 * 60

    /** Beyond this many windows a recording is transcribed only in part, and says so. */
    const val MAX_TRANSCRIPT_WINDOWS = 8

    const val TRANSCRIBE_INSTRUCTION =
        "You transcribe recordings word for word. You never summarise, never paraphrase, never " +
            "add commentary, and never leave anything out."

    val TRANSCRIBE_PROMPT: String = """
        Write out everything that is said in this recording, word for word, in the language it is
        spoken. Keep the order. Do not summarise, do not comment, do not add headings. If two
        people speak, start a new line when the speaker changes. Return only the words.
    """.trimIndent()

    val CHUNK_PROMPT: String = """
        Summarise pages %d to %d of this book. Give the argument, the facts a student must keep and
        the terms worth memorising. Cover the whole range, not just the start. Be faithful: never
        add anything the pages do not say.
    """.trimIndent()

    val COMBINE_PROMPT: String = """
        Below are summaries of consecutive parts of one book, in order. Merge them into one digest
        of the entire book: a summary that follows the book from beginning to end, 8 to 10 key
        points, 12 to 15 flashcards drawn from across the whole book rather than the early
        chapters, and 6 quiz questions spanning the whole book.
    """.trimIndent()

    val PROMPT: String = """
        Study the material provided and build study material from it.

        Return one JSON object matching the schema:
        - title: a short title for the material, at most 12 words
        - summary: 150 to 300 words of clear prose covering the main argument and the structure
        - key_points: 5 to 8 bullet points, one sentence each
        - flashcards: 8 to 15 cards, a question on one side and a short answer on the other
        - quiz: 5 multiple choice questions, 4 options each, exactly one correct, correct_index
          is 0 to 3, plus a one line explanation of the answer
    """.trimIndent()
}

/** Colours used by the hand built screens. */
object Palette {
    val bg: Int = Color.parseColor("#0B1020")
    val card: Int = Color.parseColor("#161C2F")
    val text: Int = Color.parseColor("#ECEEF5")
    val muted: Int = Color.parseColor("#9AA4BF")
    val primary: Int = Color.parseColor("#6C8CFF")
    val accent: Int = Color.parseColor("#FFB84D")
    val good: Int = Color.parseColor("#4ADE80")
    val bad: Int = Color.parseColor("#F87171")
    val onAccent: Int = Color.parseColor("#0B1020")
}
