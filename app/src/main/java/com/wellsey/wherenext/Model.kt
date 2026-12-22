package com.wellsey.wherenext

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

// Nothing in this file touches Android, so the rules about days, order and reminders can be tested on their own.

/** Somewhere to be. Times are local to the place, so they don't shift when the phone changes time zone. */
data class Stop(
    val id: String,
    val date: LocalDate,
    /** Null means "any time that day". */
    val time: LocalTime?,
    val name: String,
    val address: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val googleId: String? = null,
    /** A Google Maps link, for places shared from Google Maps. */
    val link: String? = null,
    val notes: String = "",
    /** Minutes before to alert. [ALERT_DEFAULT] follows the app's setting, [ALERT_NONE] is off. */
    val alert: Int = ALERT_DEFAULT,
    val done: Boolean = false,
) {
    val at: LocalDateTime? get() = time?.let { date.atTime(it) }
}

const val ALERT_NONE = -1
const val ALERT_DEFAULT = -2

data class Trip(
    val id: String,
    val name: String,
    val start: LocalDate,
    val end: LocalDate,
    val destination: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val stops: List<Stop> = emptyList(),
) {
    val length: Int get() = ChronoUnit.DAYS.between(start, end).toInt() + 1
    val days: List<LocalDate> get() = (0 until length).map { start.plusDays(it.toLong()) }
    operator fun contains(day: LocalDate) = !day.isBefore(start) && !day.isAfter(end)
    fun dayNumber(day: LocalDate) = ChronoUnit.DAYS.between(start, day).toInt() + 1

    /** That day's plans: "any time" ones first, then in time order. */
    fun on(day: LocalDate): List<Stop> =
        stops.filter { it.date == day }.sortedWith(compareBy({ it.time != null }, { it.time }, { it.name }))

    /** Where to look for places first: somewhere already in this trip, or the destination. */
    fun centre(): Pair<Double, Double>? {
        if (lat != null && lon != null) return lat to lon
        return stops.lastOrNull { it.lat != null && it.lon != null }?.let { it.lat!! to it.lon!! }
    }
}

/** A reminder that has to go off at [at]. No [stop] means it's the morning summary. */
data class Due(val at: LocalDateTime, val trip: Trip, val stop: Stop?)

object Plan {
    /** How long after its start time a plan still counts as the next one. */
    private const val GRACE = 20L

    /** The next place to be, from now on. Ticked-off plans are skipped. */
    fun next(trip: Trip, now: LocalDateTime): Stop? = trip.stops
        .filter { !it.done && it.at != null && it.at!!.plusMinutes(GRACE).isAfter(now) }
        .minByOrNull { it.at!! }

    /** The trip to show first: the one you're on, then the one last looked at, then the next one coming up. */
    fun current(trips: List<Trip>, today: LocalDate, last: String?): Trip? =
        trips.filter { today in it }.let { on -> on.firstOrNull { it.id == last } ?: on.maxByOrNull { it.start } }
            ?: trips.firstOrNull { it.id == last && !it.end.isBefore(today) }
            ?: trips.filter { it.start.isAfter(today) }.minByOrNull { it.start }
            ?: trips.maxByOrNull { it.end }

    /** Every reminder these trips need. [summary] is when the morning summary goes out, or null for off. */
    fun reminders(trips: List<Trip>, summary: LocalTime?, defaultAlert: Int): List<Due> {
        val out = ArrayList<Due>()
        for (t in trips) {
            if (summary != null) for (d in t.days) out += Due(d.atTime(summary), t, null)
            for (s in t.stops) {
                val minutes = if (s.alert == ALERT_DEFAULT) defaultAlert else s.alert
                val at = s.at
                if (at == null || s.done || minutes < 0) continue
                out += Due(at.minusMinutes(minutes.toLong()), t, s)
            }
        }
        return out.sortedBy { it.at }
    }

    /** Reminders that came due after [last], leaving out any that would be no use now (the phone was off, say). */
    fun due(all: List<Due>, last: LocalDateTime, now: LocalDateTime): List<Due> = all.filter { d ->
        d.at.isAfter(last) && !d.at.isAfter(now) &&
            if (d.stop == null) d.at.toLocalDate() == now.toLocalDate() else d.stop.at!!.plusMinutes(GRACE).isAfter(now)
    }

    fun nextAlarm(all: List<Due>, now: LocalDateTime): LocalDateTime? = all.firstOrNull { it.at.isAfter(now) }?.at

    /** "3 plans. First is 09:30, Louvre. Last is 19:00, Septime." */
    fun summary(stops: List<Stop>, clock: (LocalTime) -> String): String {
        if (stops.isEmpty()) return "Nothing planned."
        val timed = stops.filter { it.time != null }
        val count = if (stops.size == 1) "1 plan." else "${stops.size} plans."
        val anyTime = stops.size - timed.size
        val out = StringBuilder(count)
        if (timed.isNotEmpty()) {
            val first = timed.first()
            if (stops.size == 1) return "1 plan: ${clock(first.time!!)}, ${first.name}."
            out.append(if (timed.size == 1) " One has a time: " else " First is ")
                .append(clock(first.time!!)).append(", ").append(first.name).append(".")
            if (timed.size > 1) out.append(" Last is ").append(clock(timed.last().time!!)).append(", ").append(timed.last().name).append(".")
            if (anyTime > 0 && timed.size > 1) out.append(" $anyTime can be any time.")
        } else out.append(if (stops.size == 1) " Any time you like." else " None has a set time.")
        return out.toString()
    }

    /** "in 40 min", "in 2 h 5 min", "now", "tomorrow", "in 3 days". */
    fun until(at: LocalDateTime, now: LocalDateTime): String {
        // Whole minutes, so 10:30 is "in 30 min" for all of 10:00
        val mins = Duration.between(now.truncatedTo(ChronoUnit.MINUTES), at).toMinutes()
        val days = ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())
        return when {
            mins < 0 -> "started ${-mins} min ago"
            mins == 0L -> "now"
            mins < 60 -> "in $mins min"
            days == 0L || mins < 6 * 60 -> "in ${mins / 60} h" + if (mins % 60 > 0) " ${mins % 60} min" else ""
            days == 1L -> "tomorrow"
            else -> "in $days days"
        }
    }

    fun alertLabel(minutes: Int): String = when {
        minutes < 0 -> "No alert"
        minutes == 0 -> "At the time"
        minutes == 1440 -> "1 day before"
        minutes % 60 == 0 -> if (minutes == 60) "1 hour before" else "${minutes / 60} hours before"
        else -> "$minutes min before"
    }

    /** "Today", "Tomorrow", or "Tuesday 5 January". */
    fun dayName(day: LocalDate, today: LocalDate): String = when (day) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> day.format(LONG)
    }

    val LONG: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM")

    /** "5 to 9 January", "30 December to 3 January 2027". */
    fun range(a: LocalDate, b: LocalDate): String {
        val full = DateTimeFormatter.ofPattern("d MMMM")
        return when {
            a == b -> a.format(full)
            a.year == b.year && a.month == b.month -> "${a.dayOfMonth} to ${b.format(full)}"
            a.year == b.year -> "${a.format(full)} to ${b.format(full)}"
            else -> "${a.format(full)} to ${b.format(DateTimeFormatter.ofPattern("d MMMM yyyy"))}"
        }
    }

    /** "Day 2 of 5", "Starts in 21 days", "Finished". */
    fun status(t: Trip, today: LocalDate): String {
        val wait = ChronoUnit.DAYS.between(today, t.start)
        return when {
            wait == 1L -> "Starts tomorrow"
            wait > 1 -> "Starts in $wait days"
            today.isAfter(t.end) -> "Finished"
            else -> "Day ${t.dayNumber(today)} of ${t.length}"
        }
    }
}

/** What Google Maps sends when you share a place: its name, usually an address, and a link. */
data class Shared(val name: String, val address: String, val link: String?) {
    companion object {
        private val URL = Regex("https?://\\S+")

        fun parse(text: String, subject: String?): Shared {
            val link = URL.find(text)?.value
            val lines = text.replace(URL, "").lines().map { it.trim() }.filter { it.isNotEmpty() }
            val name = lines.firstOrNull() ?: subject.orEmpty().trim()
            return Shared(name, lines.drop(1).joinToString(", "), link)
        }

        /** Only links that really go to Google Maps get opened. */
        fun isMaps(link: String?): Boolean {
            val m = Regex("^https://([^/?#]+)(/[^?#]*)?").find(link ?: return false) ?: return false
            val host = m.groupValues[1].lowercase()
            val path = m.groupValues[2]
            return host == "maps.app.goo.gl" || (host == "goo.gl" && path.startsWith("/maps")) ||
                Regex("^maps\\.google\\.(com|co\\.uk)$").matches(host) ||
                (Regex("^(www\\.)?google\\.(com|co\\.uk)$").matches(host) && path.startsWith("/maps"))
        }
    }
}
