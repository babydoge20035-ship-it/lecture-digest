package com.mohamed.lecturedigest

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The app's own count of the requests it sends to Gemini today.
 *
 * Google does not offer a supported way to read what is left of a free key's daily
 * allowance, so this counts what the app itself sends and shows it. Google's own usage
 * page stays the authority. The day turns over at midnight Pacific time, because that
 * is when Google resets the quota, not at the phone's local midnight.
 */
object Quota {

    /** Free tier allowance for one model, per Google's own rate limit message. */
    const val DAILY_LIMIT = 20

    private const val PREFS = "lecture_digest_quota"
    private const val KEY_COUNT = "requests"
    private const val KEY_DAY = "pacific_day"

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

    private fun prefs() = app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Requests sent so far today, zero once the Pacific day has turned over. */
    fun usedToday(): Int {
        val store = prefs() ?: return 0
        return if (store.getString(KEY_DAY, "") == pacificDay()) {
            store.getInt(KEY_COUNT, 0)
        } else {
            0
        }
    }

    /** Counts one request the app is about to send, retries included. */
    fun record() {
        val store = prefs() ?: return
        val today = pacificDay()
        val soFar = if (store.getString(KEY_DAY, "") == today) store.getInt(KEY_COUNT, 0) else 0
        store.edit().putString(KEY_DAY, today).putInt(KEY_COUNT, soFar + 1).apply()
    }

    fun isSpent(): Boolean = usedToday() >= DAILY_LIMIT
}
