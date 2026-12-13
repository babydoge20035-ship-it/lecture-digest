package com.mohamed.lecturedigest

import android.content.Context
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The app's own count of the requests it sends to Gemini today, kept separately for
 * every API key, because a second key means a second daily allowance.
 *
 * Google does not offer a supported way to read what is left of a free key's allowance,
 * so this counts what the app itself sends. Google's own usage page stays the authority.
 * The day turns over at midnight Pacific time, because that is when Google resets, not
 * at the phone's local midnight.
 */
object Quota {

    /** Free tier allowance per model per key, per Google's own rate limit message. */
    const val DAILY_LIMIT = 20

    private const val PREFS = "lecture_digest_quota"

    private val PACIFIC: TimeZone = TimeZone.getTimeZone("America/Los_Angeles")

    private var app: Context? = null

    fun attach(context: Context) {
        app = context.applicationContext
    }

    /** The Pacific calendar day, which is the day Google's quota follows. */
    fun pacificDay(now: Date = Date()): String {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        format.timeZone = PACIFIC
        return format.format(now)
    }

    /**
     * A short stable name for one key, so each key keeps its own count without the app
     * writing the key itself into the counter's storage.
     */
    fun keyId(key: String): String {
        if (key.isBlank()) return "none"
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    /** The last four characters of a key, enough for him to tell two keys apart. */
    fun tail(key: String): String = if (key.length <= 4) key else key.takeLast(4)

    private fun prefs() = app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Requests sent so far today with this key, zero once the Pacific day has turned. */
    fun usedToday(key: String): Int {
        val store = prefs() ?: return 0
        val id = keyId(key)
        return if (store.getString("day_$id", "") == pacificDay()) {
            store.getInt("count_$id", 0)
        } else {
            0
        }
    }

    /** Counts one request about to go out with this key, retries included. */
    fun record(key: String) {
        val store = prefs() ?: return
        val id = keyId(key)
        val today = pacificDay()
        val soFar = if (store.getString("day_$id", "") == today) store.getInt("count_$id", 0) else 0
        store.edit()
            .putString("day_$id", today)
            .putInt("count_$id", soFar + 1)
            .apply()
    }
}
