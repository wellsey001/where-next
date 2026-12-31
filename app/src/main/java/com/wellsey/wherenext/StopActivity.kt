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
    private var tickets: List<Ticket> = emptyList()
    private lateinit var ref: EditText
    private lateinit var site: EditText
    private var fromIdea: String? = null
    private lateinit var ticketBox: LinearLayout

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Pal.init(this)
        val today = LocalDate.now()
        // From Are We Still On? or Dead Letter: a plan with a name, place, day and time, still to be saved
        val given = if (intent.action == ADD) Shared(intent.getStringExtra("name").orEmpty(), intent.getStringExtra("place").orEmpty(), null) else null
        val givenDay = if (given != null) intent.getStringExtra("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } else null
        val shared = given ?: if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)
            ?.let { Shared.parse(it, intent.getStringExtra(Intent.EXTRA_SUBJECT)) } else null
        val t = Store.trip(this, intent.getStringExtra("trip")) ?: givenDay?.let { d -> Store.trips(this).firstOrNull { d in it } }
            ?: Plan.current(Store.trips(this), today, Prefs(this).lastTrip)
        if (t == null) {
            Toast.makeText(this, "Add a trip first, then share the place again", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, TripActivity::class.java))
            finish()
            return
        }
        trip = t
        val s = t.stops.firstOrNull { it.id == intent.getStringExtra("stop") }
        old = s
        date = s?.date ?: givenDay ?: intent.getStringExtra("day")?.let(LocalDate::parse) ?: if (today in t) today else t.start
        time = s?.time ?: if (given != null) intent.getStringExtra("time")?.let { runCatching { LocalTime.parse(it) }.getOrNull() } else null
        tickets = s?.tickets.orEmpty()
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
        notes = field("Who's coming, what to bring", s?.notes ?: (if (given != null) intent.getStringExtra("notes").orEmpty() else ""), multi = true)
        b.addView(notes, lp(MATCH, WRAP))
        b.addView(heading("Website (optional)"))
        site = field("example.com", s?.website.orEmpty()).apply {
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        b.addView(site, lp(MATCH, WRAP))
        fromIdea = s?.idea
        b.addView(heading("Tickets and booking"))
        ref = field("Booking reference", s?.ref ?: (if (given != null) intent.getStringExtra("ref").orEmpty() else "")).apply {
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        b.addView(ref, lp(MATCH, WRAP))
        ticketBox = vbox()
        b.addView(ticketBox, lp(MATCH, WRAP))
        drawTickets()
        if (s != null) b.addView(Button(this, "Delete plan", null, 0, Pal.danger, true) {
            // No need to ask first: the main page offers Undo
            Store.deleteStop(this, s.id)
            startActivity(MainActivity.show(this, trip.id, s.date))
            finish()
        }, lp(MATCH, WRAP).top(dp(24)))
        if (given != null) changed = true
        page.foot.addView(primary("Save plan") { save() }, lp(MATCH, WRAP))

        when {
            s != null -> showPlace(Place(s.name, s.address, s.lat, s.lon, s.googleId))
            shared != null && shared.address.isNotEmpty() -> { showPlace(Place(shared.name, shared.address)); changed = true }
            else -> showSearch(shared?.name ?: "")
        }
        drawWhen()
        drawAlert()
    }

    private fun drawTickets() {
        ticketBox.removeAllViews()
        for (tk in tickets) ticketBox.addView(hbox().apply {
            background = rounded(Pal.card, dp(10))
            pad(14, 4, 4, 4)
            addView(Icon(context, Icon.Kind.TICKET, Pal.accent), lp(dp(22), dp(22)).apply { marginEnd = dp(10) })
            addView(label(tk.name, 16f, lines = 2), lp(0, WRAP, 1f))
            addView(iconButton(Icon.Kind.CLOSE, "Remove ${tk.name}", Pal.sub) { tickets = tickets - tk; changed = true; drawTickets() })
            press(dp(10)) { Tickets.open(this@StopActivity, tk) }
        }, lp(MATCH, WRAP).top(dp(8)))
        ticketBox.addView(quiet("Attach a ticket", Icon.Kind.TICKET, true) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf")), PICK)
        }, lp(WRAP, WRAP).top(dp(8)))
        if (tickets.isEmpty()) ticketBox.addView(label("A picture or PDF. It's kept in the app, so it opens with no signal.", 14f, Pal.sub).apply { pad(2, 6, 0, 0) })
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val uri = data?.data ?: return
        if (code != PICK || result != RESULT_OK) return
        Thread {
            val tk = Tickets.copyIn(applicationContext, uri)
            runOnUiThread {
                if (tk == null) Toast.makeText(this, "That needs to be a picture or a PDF", Toast.LENGTH_LONG).show()
                else { tickets = tickets + tk; changed = true; drawTickets() }
            }
        }.start()
    }

    private fun showSearch(text: String) {
        place = null; name = null; address = null
        where.removeAllViews()
        val ps = PlaceSearch(this, "Search for a place", false, trip.name to trip.centre(), { requestPermissions(Here.WANTED, 1) }) { link = null; changed = true; showPlace(it) }
        if (nearMe) ps.nearMe()
        search = ps
        // A new plan can come straight from an idea, with everything already filled in
        val ideas = Store.trip(this, trip.id)?.ideas.orEmpty()
        if (old == null && ideas.isNotEmpty()) where.addView(quiet("Pick from your ideas (${ideas.size})", Icon.Kind.IDEA, true) {
            pickOne("Your ideas", ideas.map { i -> i.name + Store.trip(this, trip.id)!!.planned(i).let { if (it.isEmpty()) "" else "  (already on a day)" } }, -1) { n ->
                val i = ideas[n]
                link = i.link; fromIdea = i.id; changed = true
                if (site.text.isBlank()) site.setText(i.website)
                if (notes.text.isBlank()) notes.setText(i.notes)
                showPlace(Place(i.name, i.address, i.lat, i.lon, i.googleId))
            }
        }, lp(WRAP, WRAP).apply { bottomMargin = dp(8) })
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
            link, notes.text.toString().trim(), alert, old?.done ?: false, ref.text.toString().trim(), tickets, old?.travel,
            site.text.toString().trim(), fromIdea)
    }

    private fun save() {
        val s = draft() ?: return
        if (s.date !in trip) {
            // A booking from another app can fall just outside the trip, like a hotel the night before
            return ask("Stretch ${trip.name}?", "This plan is on ${s.date.format(Plan.LONG)}, outside the trip's dates. Make the trip include it?", "Stretch it") {
                Store.save(this, trip.copy(start = minOf(trip.start, s.date), end = maxOf(trip.end, s.date)))
                trip = Store.trip(this, trip.id)!!
                save()
            }
        }
        Store.saveStop(this, trip.id, s)
        if (s.lat == null && s.address.isNotBlank()) Locate.fill(this, trip.id, listOf(s.id))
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
        /** Other apps (Are We Still On?, Dead Letter) send plans to be added with this. */
        const val ADD = "com.wellsey.wherenext.ADD"
        private const val PICK = 5
    }
}
