package com.wellsey.wherenext

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Add or change a plan. Also opens when a place is shared from Google Maps. */
class StopActivity : Activity() {
    private lateinit var trip: Trip
    private var old: Stop? = null
    private var date: LocalDate = LocalDate.now()
    private var time: LocalTime? = null
    private var alert = ALERT_DEFAULT
    private var link: String? = null

    /** The place picked from the lookup, once there is one. */
    private var place: Place? = null
    private var name: EditText? = null
    private var address: EditText? = null
    private var search: PlaceSearch? = null
    private var nearMe = false
    private lateinit var where: LinearLayout
    private lateinit var whenBox: LinearLayout
    private lateinit var alertBox: LinearLayout
    private lateinit var notes: EditText
    private var changed = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Pal.init(this)
        val today = LocalDate.now()
        val shared = if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)
            ?.let { Shared.parse(it, intent.getStringExtra(Intent.EXTRA_SUBJECT)) } else null
        val t = Store.trip(this, intent.getStringExtra("trip")) ?: Plan.current(Store.trips(this), today, Prefs(this).lastTrip)
        if (t == null) {
            Toast.makeText(this, "Add a trip first, then share the place again", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, TripActivity::class.java))
            finish()
            return
        }
        trip = t
        val s = t.stops.firstOrNull { it.id == intent.getStringExtra("stop") }
        old = s
        date = s?.date ?: intent.getStringExtra("day")?.let(LocalDate::parse) ?: if (today in t) today else t.start
        time = s?.time
        alert = s?.alert ?: ALERT_DEFAULT
        link = s?.link ?: shared?.link?.takeIf(Shared::isMaps)

        val page = Page(this, if (s == null) "New plan" else "Edit plan") { leave() }
        val b = page.body
        b.addView(heading("Where?"))
        where = vbox()
        b.addView(where)
        b.addView(heading("When?"))
        whenBox = vbox()
        b.addView(whenBox)
        b.addView(heading("Remind me"))
        alertBox = vbox()
        b.addView(alertBox)
        b.addView(heading("Notes"))
        notes = field("Booking number, who's coming, what to bring", s?.notes ?: "", multi = true)
        b.addView(notes, lp(MATCH, WRAP))
        if (s != null) b.addView(Button(this, "Delete plan", null, 0, Pal.danger, true) {
            ask("Delete ${s.name}?", "You can't undo this.", "Delete") { Store.deleteStop(this, s.id); finish() }
        }, lp(MATCH, WRAP).top(dp(24)))
        page.foot.addView(primary("Save plan") { save() }, lp(MATCH, WRAP))

        when {
            s != null -> showPlace(Place(s.name, s.address, s.lat, s.lon, s.googleId))
            shared != null && shared.address.isNotEmpty() -> { showPlace(Place(shared.name, shared.address)); changed = true }
            else -> showSearch(shared?.name ?: "")
        }
        drawWhen()
        drawAlert()
    }

    private fun showSearch(text: String) {
        place = null; name = null; address = null
        where.removeAllViews()
        val ps = PlaceSearch(this, "Search for a place", false, trip.name to trip.centre(), { requestPermissions(Here.WANTED, 1) }) { link = null; changed = true; showPlace(it) }
        if (nearMe) ps.nearMe()
        search = ps
        where.addView(ps)
        if (text.isNotEmpty()) ps.input.setText(text)
        else if (old == null) { ps.input.requestFocus() }
        // Ask once, the first time there's a place to look for
        if (!Here.allowed(this) && !Prefs(this).askedLocation) {
            Prefs(this).askedLocation = true
            requestPermissions(Here.WANTED, 2)
        }
    }

    override fun onRequestPermissionsResult(code: Int, asked: Array<out String>, given: IntArray) {
        super.onRequestPermissionsResult(code, asked, given)
        search?.locate(code == 1)
    }

    private fun showPlace(p: Place) {
        search?.let { nearMe = it.useMe }
        place = p; search = null
        where.removeAllViews()
        val n = field("Name", p.name).apply { setSingleLine(); contentDescription = null }
        val a = field("Address", p.address, multi = true).apply { minLines = 1; textSize = 16f }
        name = n; address = a
        where.addView(n, lp(MATCH, WRAP))
        where.addView(a, lp(MATCH, WRAP).top(dp(8)))
        if (p.lat != null && p.lon != null) {
            val m = MapCard(this)
            where.addView(m, lp(MATCH, dp(150)).top(dp(8)))
            m.load(p.lat, p.lon)
            m.contentDescription = "Map. Get directions"
            m.press(dp(10)) { draft()?.let { Places.go(this, it) } }
        }
        where.addView(hbox().apply {
            addView(quiet("Directions", Icon.Kind.ROUTE, true) { draft()?.let { Places.go(this@StopActivity, it) } })
            addView(quiet("Change place", Icon.Kind.SEARCH, true) { link = null; showSearch("") }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
        }, lp(MATCH, WRAP).top(dp(8)))
    }

    private fun drawWhen() {
        whenBox.removeAllViews()
        val row = hbox()
        row.addView(choice("Date", date.format(DateTimeFormatter.ofPattern("EEE d MMM"))) {
            pickDate(date, trip.start, trip.end) { date = it; changed = true; drawWhen() }
        }, lp(0, WRAP, 1f).apply { marginEnd = dp(10) })
        row.addView(choice("Time", time?.let { clock(this, it) } ?: "Set a time") {
            pickTime(time ?: LocalTime.of(10, 0)) { time = it; changed = true; drawWhen(); drawAlert() }
        }, lp(0, WRAP, 1f))
        whenBox.addView(row)
        if (time != null) whenBox.addView(Button(this, "No set time", null, 0, Pal.accent, true) {
            time = null; changed = true; drawWhen(); drawAlert()
        }, lp(WRAP, WRAP).apply { gravity = android.view.Gravity.END })
        val trips = Store.trips(this)
        if (old == null && trips.size > 1) whenBox.addView(choice("Trip", trip.name) {
            pickOne("Which trip?", trips.map { it.name }, trips.indexOfFirst { it.id == trip.id }) {
                trip = trips[it]
                if (date !in trip) date = trip.start
                drawWhen()
                // Look near the new trip, keeping what was typed
                search?.let { s -> showSearch(s.typed) }
            }
        }, lp(MATCH, WRAP).top(dp(10)))
    }

    private fun drawAlert() {
        alertBox.removeAllViews()
        if (time == null) {
            alertBox.addView(label("Set a time to get an alert. It's in the morning summary either way.", 15f, Pal.sub).apply { pad(2, 0, 0, 0) })
            return
        }
        val usual = "Usual (${Plan.alertLabel(Prefs(this).alert).replaceFirstChar { it.lowercase() }})"
        val options = listOf(ALERT_DEFAULT) + CHOICES
        alertBox.addView(choice("Alert", if (alert == ALERT_DEFAULT) usual else Plan.alertLabel(alert)) {
            pickOne("Alert", options.map { if (it == ALERT_DEFAULT) usual else Plan.alertLabel(it) }, options.indexOf(alert)) {
                alert = options[it]; changed = true; drawAlert()
            }
        }, lp(MATCH, WRAP))
    }

    /** The plan as it stands on screen, or null (and says why) if there's no place yet. */
    private fun draft(): Stop? {
        val p = place
        val title = (name?.text?.toString() ?: search?.typed ?: "").trim()
        if (title.isEmpty()) {
            Toast.makeText(this, "Add a place first", Toast.LENGTH_SHORT).show()
            return null
        }
        val typed = address?.text?.toString()?.trim()?.replace(Regex("\\s*\\n\\s*"), ", ") ?: ""
        // A changed address means the picked position is no longer right
        val same = p != null && typed == p.address
        return Stop(old?.id ?: Store.newId(), date, time, title, typed,
            if (same) p!!.lat else null, if (same) p!!.lon else null, if (same) p!!.googleId else null,
            link, notes.text.toString().trim(), alert, old?.done ?: false)
    }

    private fun save() {
        val s = draft() ?: return
        Store.saveStop(this, trip.id, s)
        startActivity(MainActivity.show(this, trip.id, date))
        finish()
    }

    private fun leave() {
        val s = old
        val dirty = changed || notes.text.toString().trim() != (s?.notes ?: "") || (search?.typed ?: "").isNotEmpty() ||
            (place != null && s != null && (name!!.text.toString() != s.name || address!!.text.toString() != s.address))
        if (dirty) ask("Leave without saving?", "This plan won't be saved.", "Leave", "Keep editing") { finish() } else finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = leave()

    companion object {
        val CHOICES = listOf(ALERT_NONE, 0, 15, 30, 60, 120, 1440)
    }
}
