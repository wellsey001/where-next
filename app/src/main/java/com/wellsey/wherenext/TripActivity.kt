package com.wellsey.wherenext

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import java.time.LocalDate

/** Add or change a trip: where, when, and what to call it. */
class TripActivity : Activity() {
    private var old: Trip? = null
    private lateinit var start: LocalDate
    private lateinit var end: LocalDate
    private var place: Place? = null
    private lateinit var search: PlaceSearch
    private lateinit var name: android.widget.EditText
    private lateinit var dates: LinearLayout
    private var changed = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Pal.init(this)
        val t = Store.trip(this, intent.getStringExtra("trip"))
        old = t
        start = t?.start ?: LocalDate.now()
        end = t?.end ?: start
        val page = Page(this, if (t == null) "New trip" else "Edit trip") { leave() }
        val b = page.body

        b.addView(heading("Where are you going?"))
        search = PlaceSearch(this, "Town, city or country", true, null, {}) { p ->
            place = p
            changed = true
            // Setting the text starts another lookup, so stop that one
            search.input.setText(p.name)
            search.input.setSelection(p.name.length)
            search.quiet()
        }
        if (t != null) { search.input.setText(t.destination); search.quiet() }
        b.addView(search)
        b.addView(heading("When?"))
        dates = hbox()
        b.addView(dates)
        drawDates()
        b.addView(heading("Trip name (optional)"))
        name = field("Same as the place", if (t != null && t.name != t.destination) t.name else "")
        name.setSingleLine()
        b.addView(name, lp(MATCH, WRAP))
        if (t != null) b.addView(Button(this, "Delete trip", null, 0, Pal.danger, true) {
            ask("Delete ${t.name}?", if (t.stops.isEmpty()) "You can't undo this." else "Its ${t.stops.size} plans go too. You can't undo this.", "Delete") {
                Store.deleteTrip(this, t.id); finish()
            }
        }, lp(MATCH, WRAP).top(dp(24)))
        page.foot.addView(primary("Save trip") { save() }, lp(MATCH, WRAP))
    }

    private fun drawDates() {
        dates.removeAllViews()
        fun show(d: LocalDate) = d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM"))
        dates.addView(choice("First day", show(start)) {
            pickDate(start) { d ->
                // Moving the start keeps the trip the same length
                end = d.plusDays(java.time.temporal.ChronoUnit.DAYS.between(start, end)); start = d; changed = true; drawDates()
            }
        }, lp(0, WRAP, 1f).apply { marginEnd = dp(10) })
        dates.addView(choice("Last day", show(end)) { pickDate(end, min = start) { d -> end = d; changed = true; drawDates() } }, lp(0, WRAP, 1f))
    }

    private fun save() {
        val where = search.typed
        val called = name.text.toString().trim().ifEmpty { where }
        if (called.isEmpty()) return say("Type where you're going first")
        if (end.isAfter(start.plusDays(180))) return say("Trips can be up to 6 months long")
        val t = old
        val lost = t?.stops.orEmpty().map { it.date }.filter { it.isBefore(start) || it.isAfter(end) }.distinct().sorted()
        if (t != null && lost.isNotEmpty()) {
            // Moving a whole trip should bring its plans along
            val shift = java.time.temporal.ChronoUnit.DAYS.between(t.start, start)
            val moved = t.stops.map { it.copy(date = it.date.plusDays(shift)) }
            if (shift != 0L && moved.none { it.date.isBefore(start) || it.date.isAfter(end) }) {
                return ask("Move the plans too?", "Your trip's dates have changed. Every plan will move by the same number of days.", "Move them") { store(where, called, moved) }
            }
            return ask("Some plans are outside these dates", "You have plans on ${lost.joinToString(", ") { it.format(Plan.LONG) }}. Move or delete them first, or pick dates that include them.", "OK", "Cancel") {}
        }
        store(where, called, t?.stops.orEmpty())
    }

    private fun store(where: String, called: String, stops: List<Stop>) {
        val t = old
        val same = t != null && place == null && t.destination == where
        val picked = place?.takeIf { it.name == where }
        val trip = Trip(t?.id ?: Store.newId(), called, start, end, where,
            if (same) t!!.lat else picked?.lat, if (same) t!!.lon else picked?.lon, stops)
        Store.save(this, trip)
        startActivity(MainActivity.show(this, trip.id, if (LocalDate.now() in trip) LocalDate.now() else start))
        finish()
    }

    private fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun leave() {
        val typed = search.typed != (old?.destination ?: "")
        if (changed || typed) ask("Leave without saving?", "Your changes to this trip will be lost.", "Leave", "Keep editing") { finish() } else finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = leave()

    override fun onResume() {
        super.onResume()
        Seasonal.attach(this, if (Pal.dark) android.graphics.Color.WHITE else 0xFF8DB8E8.toInt())
    }
}
