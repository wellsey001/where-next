package com.wellsey.wherenext

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.ceil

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
    /** Booking reference, shown on the sign. */
    val ref: String = "",
    /** Ticket pictures and PDFs, kept on the phone so they work offline. */
    val tickets: List<Ticket> = emptyList(),
    /** How long it takes to get here from the place before, once worked out. */
    val travel: Travel? = null,
    /** The place's own website. */
    val website: String = "",
    /** The idea this plan came from, if it did. */
    val idea: String? = null,
) {
    val at: LocalDateTime? get() = time?.let { date.atTime(it) }
    val spot: Spot? get() = if (lat != null && lon != null) Spot(name, lat, lon) else null
}

/** A ticket saved in the app: [file] is its name in the tickets folder, [name] what it was called. */
data class Ticket(val file: String, val name: String)

/** A travel time worked out for one route ([key]), in whole minutes. [rough] if it's a guess rather than a real route. */
data class Travel(val key: String, val minutes: Int, val rough: Boolean)

/** A place with a position. */
data class Spot(val name: String, val lat: Double, val lon: Double)

/** Where you're staying on a trip. */
data class Base(val name: String, val address: String = "", val lat: Double? = null, val lon: Double? = null, val googleId: String? = null) {
    val spot: Spot? get() = if (lat != null && lon != null) Spot(name, lat, lon) else null
}

/** How you get around on a trip, for travel times. */
enum class Mode(val label: String, val how: String) {
    WALK("Walking", "walk"), TRANSIT("Public transport", "by public transport"), DRIVE("Driving", "drive"), BIKE("Cycling", "cycle")
}

/** A place you might go on a trip, kept until you put it on a day. */
data class Idea(
    val id: String,
    val name: String,
    val address: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val googleId: String? = null,
    val link: String? = null,
    val website: String = "",
    val notes: String = "",
) {
    /** A plan for [day] with everything filled in from the idea, and no time yet. */
    fun toStop(id: String, day: LocalDate) = Stop(id, day, null, name, address, lat, lon, googleId, link, notes, website = website, idea = this.id)
}

/** One thing to pack. */
data class Pack(val id: String, val text: String, val done: Boolean = false)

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
    val base: Base? = null,
    val mode: Mode = Mode.WALK,
    val packing: List<Pack> = emptyList(),
    val ideas: List<Idea> = emptyList(),
) {
    /** The days an idea has been put on. */
    fun planned(idea: Idea): List<LocalDate> = stops.filter { it.idea == idea.id }.map { it.date }.distinct().sorted()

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

/** A reminder that has to go off at [at]. No [stop] means it's the morning summary or the packing reminder. */
data class Due(val at: LocalDateTime, val trip: Trip, val stop: Stop?, val why: Why = if (stop == null) Why.SUMMARY else Why.PLAN)

enum class Why { SUMMARY, PLAN, LEAVE, PACK }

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

    /**
     * Every reminder these trips need. [summary] is when the morning summary goes out, or null for off.
     * [leave] adds a "time to leave" alert where the travel time is known. [pack] is when, the evening before, to remind you to pack.
     */
    fun reminders(trips: List<Trip>, summary: LocalTime?, defaultAlert: Int, leave: Boolean = false, pack: LocalTime? = null): List<Due> {
        val out = ArrayList<Due>()
        for (t in trips) {
            if (summary != null) for (d in t.days) out += Due(d.atTime(summary), t, null)
            if (pack != null && t.packing.any { !it.done }) out += Due(t.start.minusDays(1).atTime(pack), t, null, Why.PACK)
            for (s in t.stops) {
                val minutes = if (s.alert == ALERT_DEFAULT) defaultAlert else s.alert
                val at = s.at
                if (at == null || s.done || minutes < 0) continue
                val go = if (leave) leaveAt(t, s) else null
                if (go != null) out += Due(go, t, s, Why.LEAVE)
                val alert = at.minusMinutes(minutes.toLong())
                // Two alerts within ten minutes of each other is one too many
                if (go == null || Duration.between(alert, go).abs().toMinutes() >= 10) out += Due(alert, t, s)
            }
        }
        return out.sortedBy { it.at }
    }

    // ---------------------------------------------------------------- getting between places

    /** Spare minutes to allow when leaving. */
    const val SPARE = 5L

    /** Where you'll be coming from: the plan before on the same day, or where you're staying. */
    fun from(t: Trip, s: Stop): Spot? {
        val before = if (s.time == null) null else t.on(s.date).lastOrNull { it.id != s.id && it.time != null && it.time < s.time }
        return if (before == null) t.base?.spot else before.spot
    }

    /** Names one route, so a saved travel time is only used while the route is the same. */
    fun routeKey(mode: Mode, a: Spot, b: Spot) = "%s|%.4f,%.4f|%.4f,%.4f".format(java.util.Locale.ROOT, mode.name, a.lat, a.lon, b.lat, b.lon)

    /** How long it takes to get to [s] from the place before: the real route if it's been worked out, otherwise a guess. */
    fun travel(t: Trip, s: Stop): Travel? {
        val a = from(t, s) ?: return null
        val b = s.spot ?: return null
        val key = routeKey(t.mode, a, b)
        if (s.travel?.key == key) return s.travel
        return Travel(key, guess(km(a, b), t.mode), true)
    }

    fun km(a: Spot, b: Spot) = Rank.km(a.lat to a.lon, b.lat, b.lon)

    /** A rough travel time from the distance as the crow flies, rounded up to 5 minutes. */
    fun guess(km: Double, mode: Mode): Int {
        val road = km * 1.3
        val mins = when (mode) {
            Mode.WALK -> road / 4.8 * 60
            Mode.BIKE -> road / 15 * 60
            Mode.DRIVE -> road / 30 * 60 + 5
            Mode.TRANSIT -> if (road < 1) road / 4.8 * 60 else road / 18 * 60 + 10
        }
        return (ceil(mins / 5) * 5).toInt().coerceAtLeast(5)
    }

    /** When to set off for [s], or null if there's nowhere known to set off from. */
    fun leaveAt(t: Trip, s: Stop): LocalDateTime? {
        val at = s.at ?: return null
        val tr = travel(t, s) ?: return null
        if (tr.minutes < 5) return null
        return at.minusMinutes(tr.minutes + SPARE)
    }

    /** "25 min walk", "about 1 h 10 min by public transport". */
    fun journey(tr: Travel, mode: Mode): String {
        val m = tr.minutes
        val time = if (m < 60) "$m min" else "${m / 60} h" + if (m % 60 > 0) " ${m % 60} min" else ""
        return (if (tr.rough) "about " else "") + time + " " + mode.how
    }

    /** Too little time to get from the plan before to this one. */
    data class Tight(val after: Stop, val gap: Int, val travel: Travel, val late: Boolean)

    /** Less than [ROOM] minutes to spare once you've travelled, or no way to get there in time. */
    fun tight(t: Trip, s: Stop): Tight? {
        val time = s.time ?: return null
        val before = t.on(s.date).lastOrNull { it.id != s.id && it.time != null && it.time < time } ?: return null
        if (before.spot == null || s.spot == null) return null
        val tr = travel(t, s) ?: return null
        val gap = Duration.between(before.time, time).toMinutes().toInt()
        return if (gap < tr.minutes + ROOM) Tight(before, gap, tr, gap < tr.minutes) else null
    }

    private const val ROOM = 15

    // ---------------------------------------------------------------- sharing

    /** A day's plans as plain text, for a message. */
    fun dayText(t: Trip, d: LocalDate, clock: (LocalTime) -> String): String {
        val stops = t.on(d)
        val head = "${t.name}, ${d.format(LONG)} (day ${t.dayNumber(d)} of ${t.length})"
        if (stops.isEmpty()) return "$head\nNothing planned."
        return head + "\n" + stops.joinToString("\n") { s ->
            (s.time?.let(clock) ?: "Any time") + "  " + s.name + if (s.address.isNotBlank()) "\n      " + s.address else ""
        }
    }

    /** The whole trip as plain text. */
    fun tripText(t: Trip, clock: (LocalTime) -> String): String {
        val head = "${t.name}, ${range(t.start, t.end)}" + (t.base?.let { "\nStaying at ${it.name}" + if (it.address.isNotBlank()) ", ${it.address}" else "" } ?: "")
        return head + t.days.filter { t.on(it).isNotEmpty() }.joinToString("") { d ->
            "\n\n" + d.format(LONG) + "\n" + t.on(d).joinToString("\n") { s ->
                (s.time?.let(clock) ?: "Any time") + "  " + s.name + if (s.address.isNotBlank()) ", " + s.address else ""
            }
        }
    }

    /** Reminders that came due after [last], leaving out any that would be no use now (the phone was off, say). */
    fun due(all: List<Due>, last: LocalDateTime, now: LocalDateTime): List<Due> = all.filter { d ->
        d.at.isAfter(last) && !d.at.isAfter(now) &&
            if (d.stop == null) d.at.toLocalDate() == now.toLocalDate()
            else if (d.why == Why.LEAVE) d.stop.at!!.isAfter(now) else d.stop.at!!.plusMinutes(GRACE).isAfter(now)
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
