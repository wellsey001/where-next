package com.wellsey.wherenext

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Finds where plans are when they only have a name (quick add, the calendar, other apps). */
object Locate {
    /** Looks up each plan without a position, near the trip, and saves what it finds. Runs in the background. */
    fun fill(ctx: Context, tripId: String, stopIds: List<String>, done: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        Thread {
            val found = HashMap<String, Place>()
            val t = Store.trip(app, tripId) ?: return@Thread
            val near = t.base?.spot?.let { it.lat to it.lon } ?: t.centre()
            for (s in t.stops.filter { it.id in stopIds && it.lat == null }) {
                val q = listOf(s.name, s.address).filter { it.isNotBlank() }.joinToString(", ")
                val session = Places.newSession()
                val hit = runCatching { Places.search(app, q, near, session, false).places }.getOrDefault(emptyList())
                    .firstOrNull()?.let { Places.resolve(app, it, session) } ?: continue
                if (hit.lat == null || hit.lon == null) continue
                // Only trust a match that shares a word with what was typed ("Louvre" → "Musée du Louvre")
                val typed = Rank.plain(s.name).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.toSet()
                val got = Rank.plain(hit.name + " " + hit.address).split(Regex("[^\\p{L}\\p{N}]+")).toSet()
                if (typed.isNotEmpty() && typed.none { it in got } && s.address.isBlank()) continue
                // Something far from the trip is probably a different place of the same name
                if (near != null && Rank.km(near, hit.lat, hit.lon) > Rank.NEAR) continue
                found[s.id] = hit
            }
            if (found.isNotEmpty()) {
                val now = Store.trip(app, tripId) ?: return@Thread
                for (s in now.stops) found[s.id]?.let { p ->
                    if (s.lat == null) Store.saveStop(app, tripId, s.copy(lat = p.lat, lon = p.lon, googleId = p.googleId,
                        address = s.address.ifBlank { p.address }))
                }
            }
            done?.let { android.os.Handler(android.os.Looper.getMainLooper()).post(it) }
        }.start()
    }
}

/** Looks up an idea typed by hand, so it has a position for maps and directions. */
fun Locate.fillIdea(ctx: Context, tripId: String, ideaId: String) {
    val app = ctx.applicationContext
    Thread {
        val t = Store.trip(app, tripId) ?: return@Thread
        val i = t.ideas.firstOrNull { it.id == ideaId && it.lat == null } ?: return@Thread
        val near = t.base?.spot?.let { it.lat to it.lon } ?: t.centre()
        val session = Places.newSession()
        val hit = runCatching { Places.search(app, listOf(i.name, i.address).filter { it.isNotBlank() }.joinToString(", "), near, session, false).places }
            .getOrDefault(emptyList()).firstOrNull()?.let { Places.resolve(app, it, session) } ?: return@Thread
        if (hit.lat == null || (near != null && Rank.km(near, hit.lat, hit.lon!!) > Rank.NEAR)) return@Thread
        val now = Store.trip(app, tripId) ?: return@Thread
        Store.save(app, now.copy(ideas = now.ideas.map { if (it.id == ideaId && it.lat == null) it.copy(lat = hit.lat, lon = hit.lon, googleId = hit.googleId) else it }))
    }.start()
}

/** Sharing a day or a trip, and opening a whole day's route. */
object DayTools {
    fun share(a: Activity, t: Trip, day: LocalDate?) {
        fun send(text: String) = a.startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, t.name), "Share"))
        val clock = { x: java.time.LocalTime -> clock(a, x) }
        if (day == null) send(Plan.tripText(t, clock))
        else a.pickOne("Share", listOf("This day", "The whole trip"), -1) { send(if (it == 0) Plan.dayText(t, day, clock) else Plan.tripText(t, clock)) }
    }

    /** Google Maps with every plan that day in order, starting from where you're staying. */
    fun route(a: Activity, t: Trip, day: LocalDate) {
        fun point(name: String, address: String, lat: Double?, lon: Double?) =
            if (lat != null && lon != null) "$lat,$lon" else listOf(name, address).filter { it.isNotBlank() }.joinToString(", ")
        val stops = t.on(day).filter { !it.done && (it.lat != null || it.address.isNotBlank()) }
        if (stops.isEmpty()) return Toast.makeText(a, "Nothing that day has a place to go to", Toast.LENGTH_SHORT).show()
        val points = stops.map { point(it.name, it.address, it.lat, it.lon) }
        val start = t.base?.let { point(it.name, it.address, it.lat, it.lon) }
        val enc = { s: String -> Uri.encode(s) }
        var url = "https://www.google.com/maps/dir/?api=1&destination=${enc(points.last())}"
        if (start != null) url += "&origin=${enc(start)}"
        val middle = points.dropLast(1).take(9)
        if (middle.isNotEmpty()) url += "&waypoints=" + middle.joinToString("%7C") { enc(it) }
        url += "&travelmode=" + when (t.mode) { Mode.WALK -> "walking"; Mode.BIKE -> "bicycling"; Mode.DRIVE -> "driving"; Mode.TRANSIT -> "transit" }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val app = Intent(i).setPackage("com.google.android.apps.maps")
        try { a.startActivity(if (app.resolveActivity(a.packageManager) != null) app else i) } catch (_: Exception) {
            Toast.makeText(a, "There's no app here that can open Google Maps", Toast.LENGTH_LONG).show()
        }
        if (t.mode == Mode.TRANSIT && middle.isNotEmpty()) Toast.makeText(a, "Google Maps can't plan public transport through stops, so it may show one leg at a time", Toast.LENGTH_LONG).show()
    }
}

/** Brings plans in from the calendar (Sundial and others), Are We Still On? and Dead Letter. */
object Import {
    const val CALENDAR_CODE = 40

    fun menu(a: Activity, t: Trip, after: () -> Unit) {
        val awso = a.packageManager.getLaunchIntentForPackage("com.wellsey.stillon")
        val dl = Intent("com.wellsey.deadletter.BOOKINGS").setPackage("com.wellsey.deadletter")
        val hasDl = a.packageManager.resolveActivity(dl, 0) != null
        val options = listOf("From Sundial (your calendar)", "From Are We Still On?", "Booking emails, from Dead Letter")
        AlertDialog.Builder(a).setTitle("Bring in plans")
            .setItems(options.toTypedArray()) { _, i ->
                when (i) {
                    0 -> calendar(a, t, after)
                    1 -> if (awso == null) Toast.makeText(a, "Are We Still On? isn't on this phone. It's in Knock-Off.", Toast.LENGTH_LONG).show()
                        else { Toast.makeText(a, "On a plan, tap More, then Add to Where Next?", Toast.LENGTH_LONG).show(); a.startActivity(awso) }
                    2 -> if (!hasDl) Toast.makeText(a, "Get the newest Dead Letter from Knock-Off first", Toast.LENGTH_LONG).show()
                        else a.startActivity(dl.putExtra("from", t.start.toString()).putExtra("to", t.end.toString()))
                }
            }.setNegativeButton("Cancel", null).show()
    }

    /** Events in the trip's dates from every calendar on the phone, Sundial's included. */
    fun calendar(a: Activity, t: Trip, after: () -> Unit) {
        if (a.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), CALENDAR_CODE)
            return
        }
        val zone = ZoneId.systemDefault()
        val from = t.start.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = t.end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, from); android.content.ContentUris.appendId(it, to)
        }.build()
        class Ev(val title: String, val place: String, val notes: String, val day: LocalDate, val time: java.time.LocalTime?)
        val found = ArrayList<Ev>()
        runCatching {
            a.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.DESCRIPTION, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY),
                null, null, CalendarContract.Instances.BEGIN)?.use { c ->
                while (c.moveToNext()) {
                    val title = c.getString(0)?.trim().orEmpty()
                    if (title.isEmpty()) continue
                    val allDay = c.getInt(4) == 1
                    // All-day events are stored in UTC
                    val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(c.getLong(3)), if (allDay) ZoneId.of("UTC") else zone)
                    if (at.toLocalDate() !in t) continue
                    found += Ev(title, c.getString(1)?.trim().orEmpty(), c.getString(2)?.trim().orEmpty().take(400), at.toLocalDate(),
                        if (allDay) null else at.toLocalTime().withSecond(0).withNano(0))
                }
            }
        }
        val fresh = found.filter { e -> t.stops.none { it.name.equals(e.title, true) && it.date == e.day && it.time == e.time } }
        if (fresh.isEmpty()) return Toast.makeText(a, if (found.isEmpty()) "Nothing in your calendar during ${t.name}"
            else "Everything in your calendar is already here", Toast.LENGTH_LONG).show()
        val picked = BooleanArray(fresh.size) { true }
        val names = fresh.map { e ->
            e.day.format(java.time.format.DateTimeFormatter.ofPattern("EEE d")) + ", " + (e.time?.let { clock(a, it) } ?: "all day") + "\n" + e.title
        }.toTypedArray()
        AlertDialog.Builder(a).setTitle("Add from Sundial")
            .setMultiChoiceItems(names, picked) { _, i, on -> picked[i] = on }
            .setPositiveButton("Add") { _, _ ->
                val adding = fresh.filterIndexed { i, _ -> picked[i] }.map { e ->
                    Stop(Store.newId(), e.day, e.time, e.title, e.place, notes = e.notes)
                }
                if (adding.isEmpty()) return@setPositiveButton
                val now = Store.trip(a, t.id) ?: return@setPositiveButton
                Store.save(a, now.copy(stops = now.stops + adding))
                Toast.makeText(a, if (adding.size == 1) "Added 1 plan" else "Added ${adding.size} plans", Toast.LENGTH_SHORT).show()
                Locate.fill(a, t.id, adding.map { it.id }, after)
                after()
            }.setNegativeButton("Cancel", null).show()
    }
}
