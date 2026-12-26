package com.wellsey.wherenext

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month

/** What a quick-add line said: "Louvre 10am tomorrow", "dinner at 7 on Friday", "Sagrada Familia day 3 14:30". */
data class Quick(val name: String, val date: LocalDate?, val time: LocalTime?)

/** Reads a quick-add line. No Android in here, so it's tested on its own. */
object QuickAdd {
    private const val O = "(?i)"
    private val AMPM = Regex("$O(?:\\bat\\s+)?\\b(\\d{1,2})(?:[:.](\\d{2}))?\\s*([ap])\\.?m\\.?\\b")
    private val H24 = Regex("$O(?:\\bat\\s+)?\\b([01]?\\d|2[0-3])[:.h]([0-5]\\d)\\b")
    private val NOON = Regex("$O(?:\\bat\\s+)?\\b(noon|midday|midnight)\\b")
    /** "at 7": evenings for small numbers, since nobody plans things at 7 in the morning without saying so. */
    private val BARE = Regex("$O\\bat\\s+(\\d{1,2})\\b(?![:./])")
    private val TONIGHT = Regex("$O\\b(?:this\\s+)?(tonight|this evening)\\b")
    private val RELATIVE = Regex("$O\\b(?:on\\s+)?(today|tomorrow|tmrw|tmw)\\b")
    private val DAY_N = Regex("$O\\b(?:on\\s+)?day\\s+(\\d{1,2})\\b")
    private val WEEKDAY = Regex("$O\\b(?:(on|next|this)\\s+)?(monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tues?|wed|thu(?:rs?)?|fri|sat|sun)\\b")
    private const val MONTHS = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private val DAY_MONTH = Regex("$O\\b(?:on\\s+)?(?:the\\s+)?(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?$MONTHS\\b")
    private val MONTH_DAY = Regex("$O\\b(?:on\\s+)?$MONTHS\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b")
    private val ORDINAL = Regex("$O\\b(?:on\\s+)?the\\s+(\\d{1,2})(?:st|nd|rd|th)\\b|\\bon\\s+(\\d{1,2})(?:st|nd|rd|th)\\b")

    /** [today] is the real date; days like "Friday" are found within [trip] where they can be. */
    fun read(typed: String, trip: Trip, today: LocalDate): Quick {
        var text = " " + typed.trim() + " "
        var time: LocalTime? = null
        var date: LocalDate? = null

        fun take(r: Regex, use: (MatchResult) -> Boolean) {
            val m = r.find(text) ?: return
            if (use(m)) text = text.removeRange(m.range).let { it.substring(0, m.range.first) + " " + it.substring(m.range.first) }
        }

        take(AMPM) { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            if (h !in 1..12) false else {
                val pm = m.groupValues[3].lowercase() == "p"
                time = LocalTime.of(h % 12 + if (pm) 12 else 0, min); true
            }
        }
        if (time == null) take(H24) { m -> time = LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()); true }
        if (time == null) take(NOON) { m -> time = if (m.groupValues[1].lowercase() == "midnight") LocalTime.MIDNIGHT else LocalTime.NOON; true }
        if (time == null) take(BARE) { m ->
            val h = m.groupValues[1].toInt()
            if (h !in 1..12) false else { time = LocalTime.of(if (h <= 7) h + 12 else h % 12 + if (h == 12) 12 else 0, 0); true }
        }
        take(TONIGHT) { date = today; if (time == null) time = LocalTime.of(19, 0); true }

        val from = if (today in trip) today else if (today.isBefore(trip.start)) trip.start else today
        if (date == null) take(RELATIVE) { m ->
            date = if (m.groupValues[1].lowercase() == "today") today else today.plusDays(1); true
        }
        if (date == null) take(DAY_N) { m ->
            val n = m.groupValues[1].toInt()
            if (n !in 1..trip.length) false else { date = trip.start.plusDays(n - 1L); true }
        }
        if (date == null) take(DAY_MONTH) { m -> date = onDay(m.groupValues[1].toInt(), month(m.groupValues[2]), trip, today); date != null }
        if (date == null) take(MONTH_DAY) { m -> date = onDay(m.groupValues[2].toInt(), month(m.groupValues[1]), trip, today); date != null }
        if (date == null) take(ORDINAL) { m ->
            val n = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toInt()
            date = onDay(n, null, trip, today); date != null
        }
        if (date == null) take(WEEKDAY) { m ->
            val word = m.groupValues[2].lowercase()
            // "Sun" and "Sat" can start a name ("Sun Inn"), so as the first word they need "on" in front, or the full name
            if (word in setOf("sun", "sat", "mon", "wed") && m.groupValues[1].isEmpty() && text.substring(0, m.range.first).isBlank()) false
            else {
                val dow = DayOfWeek.values().first { it.name.lowercase().startsWith(word.take(3)) }
                var d = from
                if (m.groupValues[1].lowercase() == "next" && d == today) d = d.plusDays(1)
                while (d.dayOfWeek != dow) d = d.plusDays(1)
                date = d; true
            }
        }

        val name = text.replace(Regex("\\s+"), " ").trim()
            .replace(Regex("(?i)^(?:at|on|for|,|-|–)\\s+|\\s+(?:at|on|for|,|-|–)$"), "").trim(' ', ',', '-', '–')
            .replaceFirstChar { it.uppercase() }
        return Quick(name, date, time)
    }

    private fun month(s: String): Month = Month.values().first { it.name.lowercase().startsWith(s.lowercase().take(3)) }

    /** That day of the month: in the trip if possible, otherwise the next one coming up. */
    private fun onDay(day: Int, month: Month?, trip: Trip, today: LocalDate): LocalDate? {
        if (day !in 1..31) return null
        trip.days.firstOrNull { it.dayOfMonth == day && (month == null || it.month == month) }?.let { return it }
        var d = today
        repeat(400) {
            if (d.dayOfMonth == day && (month == null || d.month == month)) return d
            d = d.plusDays(1)
        }
        return null
    }
}
