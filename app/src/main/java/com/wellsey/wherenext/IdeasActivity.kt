package com.wellsey.wherenext

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Ideas: places you might go on a trip, kept in one list until you put them on a day. */
object Ideas {
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM")

    /** Opens the place in Google Maps (to look at, not for directions). */
    fun showOnMap(a: Activity, name: String, address: String, lat: Double?, lon: Double?, googleId: String?, link: String?) {
        val text = listOf(name, address).filter { it.isNotBlank() }.joinToString(", ")
        val url = when {
            googleId != null -> "https://www.google.com/maps/search/?api=1&query=${Uri.encode(text)}&query_place_id=${Uri.encode(googleId)}"
            lat != null && lon != null -> "https://www.google.com/maps/search/?api=1&query=$lat,$lon"
            address.isBlank() && Shared.isMaps(link) -> link!!
            else -> "https://www.google.com/maps/search/?api=1&query=${Uri.encode(text)}"
        }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val app = Intent(i).setPackage("com.google.android.apps.maps")
        try { a.startActivity(if (app.resolveActivity(a.packageManager) != null) app else i) } catch (_: ActivityNotFoundException) {
            Toast.makeText(a, "There's no app here that can open Google Maps", Toast.LENGTH_LONG).show()
        }
    }

    /** "example.com" for showing; the full address for opening. */
    fun siteLabel(url: String) = url.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

    fun openSite(a: Activity, url: String) {
        val u = url.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }
        try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (_: ActivityNotFoundException) {
            Toast.makeText(a, "There's no browser here to open that", Toast.LENGTH_LONG).show()
        }
    }

    /** Puts ideas on a day as plans, with everything filled in. Returns the new plans. */
    fun addToDay(a: Activity, tripId: String, ideas: List<Idea>, day: LocalDate): List<Stop> {
        val t = Store.trip(a, tripId) ?: return emptyList()
        val adding = ideas.map { it.toStop(Store.newId(), day) }
        Store.save(a, t.copy(stops = t.stops + adding))
        if (adding.size == 1) Store.offer("Added ${adding[0].name}, ${day.format(DAY)}", t, adding[0])
        // Look up places that were typed without being found, so directions and travel times work
        Locate.fill(a, tripId, adding.filter { it.lat == null && it.address.isNotBlank() }.map { it.id })
        return adding
    }

    /** "Add from ideas" for one day: tick the ones you want. Ones already on a day are listed last and say so. */
    fun pick(a: Activity, t: Trip, day: LocalDate, after: () -> Unit) {
        if (t.ideas.isEmpty()) {
            AlertDialog.Builder(a).setTitle("No ideas yet")
                .setMessage("Ideas are places you might go. Add some on the Ideas page, then put them on a day from here.")
                .setPositiveButton("Add ideas") { _, _ -> a.startActivity(Intent(a, IdeasActivity::class.java).putExtra("trip", t.id)) }
                .setNegativeButton("Not now", null).show()
            return
        }
        val list = t.ideas.sortedBy { t.planned(it).isNotEmpty() }
        val names = list.map { i ->
            val on = t.planned(i)
            i.name + if (on.isEmpty()) "" else "  (on ${on.joinToString { it.format(DAY) }})"
        }.toTypedArray()
        val ticked = BooleanArray(list.size)
        AlertDialog.Builder(a).setTitle("Add to ${day.format(DAY)}")
            .setMultiChoiceItems(names, ticked) { _, i, on -> ticked[i] = on }
            .setPositiveButton("Add") { _, _ ->
                val chosen = list.filterIndexed { i, _ -> ticked[i] }
                if (chosen.isEmpty()) return@setPositiveButton
                addToDay(a, t.id, chosen, day)
                if (chosen.size > 1) Toast.makeText(a, "Added ${chosen.size} ideas to ${day.format(DAY)}", Toast.LENGTH_SHORT).show()
                after()
            }
            .setNeutralButton("Manage ideas") { _, _ -> a.startActivity(Intent(a, IdeasActivity::class.java).putExtra("trip", t.id)) }
            .setNegativeButton("Cancel", null).show()
    }
}

/** The list of ideas for a trip. */
class IdeasActivity : Activity() {
    private lateinit var tripId: String
    private lateinit var list: LinearLayout

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Pal.init(this)
        val t = Store.trip(this, intent.getStringExtra("trip")) ?: return finish()
        tripId = t.id
        val page = Page(this, "Ideas for ${t.name}") { finish() }
        list = vbox()
        page.body.addView(list, lp(MATCH, WRAP))
        page.foot.addView(primary("Add an idea", Icon.Kind.PLUS) {
            startActivity(Intent(this, IdeaActivity::class.java).putExtra("trip", tripId))
        }, lp(MATCH, WRAP))
    }

    override fun onResume() {
        super.onResume()
        draw()
    }

    private fun draw() {
        val t = Store.trip(this, tripId) ?: return finish()
        list.removeAllViews()
        if (t.ideas.isEmpty()) {
            list.addView(label("Places you might go: a museum someone mentioned, a restaurant you saw online. " +
                "Keep them here, then put them on a day when you've decided.", 16f, Pal.sub).apply { pad(2, 10, 2, 0) })
            return
        }
        val (todo, done) = t.ideas.partition { t.planned(it).isEmpty() }
        if (todo.isNotEmpty()) list.addView(heading(if (done.isEmpty()) "${todo.size} ${if (todo.size == 1) "idea" else "ideas"}" else "Not on a day yet"))
        for (i in todo) list.addView(card(t, i), lp(MATCH, WRAP).top(dp(8)))
        if (done.isNotEmpty()) list.addView(heading("On a day"))
        for (i in done) list.addView(card(t, i), lp(MATCH, WRAP).top(dp(8)))
    }

    private fun card(t: Trip, i: Idea): View = vbox().apply {
        background = rounded(Pal.card, dp(14))
        pad(16, 12, 8, 10)
        addView(label(i.name, 18f, font = Font.BOLD))
        if (i.address.isNotBlank()) addView(label(i.address, 15f, Pal.sub).apply { pad(0, 2, 8, 0) })
        if (i.website.isNotBlank()) addView(label(Ideas.siteLabel(i.website), 15f, Pal.accent).apply { pad(0, 2, 8, 0) })
        if (i.notes.isNotBlank()) addView(label(i.notes, 15f).apply { pad(0, 4, 8, 0) })
        val on = t.planned(i)
        if (on.isNotEmpty()) addView(label("On " + on.joinToString { it.format(DateTimeFormatter.ofPattern("EEEE d MMMM")) }, 14f, Pal.accent, Font.BOLD).apply { pad(0, 6, 0, 0) })
        addView(hbox().apply {
            addView(quiet("Add to a day", Icon.Kind.PLUS, true) { pickDay(t, i) })
            addView(quiet("Map", Icon.Kind.MAP, true) { Ideas.showOnMap(this@IdeasActivity, i.name, i.address, i.lat, i.lon, i.googleId, i.link) },
                lp(WRAP, WRAP).apply { marginStart = dp(8) })
            if (i.website.isNotBlank()) addView(quiet("Website", Icon.Kind.SHARE, true) { Ideas.openSite(this@IdeasActivity, i.website) },
                lp(WRAP, WRAP).apply { marginStart = dp(8) })
        }, lp(MATCH, WRAP).top(dp(10)))
        contentDescription = i.name
        press(dp(14)) { startActivity(Intent(this@IdeasActivity, IdeaActivity::class.java).putExtra("trip", tripId).putExtra("idea", i.id)) }
    }

    private fun pickDay(t: Trip, i: Idea) {
        val today = LocalDate.now()
        pickOne("Add ${i.name} to", t.days.map { d -> d.format(DateTimeFormatter.ofPattern("EEEE d MMMM")) + if (d == today) " (today)" else "" },
            t.days.indexOf(today)) { n ->
            val day = t.days[n]
            Ideas.addToDay(this, tripId, listOf(i), day)
            // Back to the trip on that day, where Undo is offered
            startActivity(MainActivity.show(this, tripId, day))
        }
    }
}

/** Adding or changing one idea: the place (looked up), its website and notes. */
class IdeaActivity : Activity() {
    private lateinit var trip: Trip
    private var old: Idea? = null
    private lateinit var where: LinearLayout
    private var place: Place? = null
    private var search: PlaceSearch? = null
    private var name: EditText? = null
    private var address: EditText? = null
    private lateinit var site: EditText
    private lateinit var notes: EditText

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Pal.init(this)
        trip = Store.trip(this, intent.getStringExtra("trip")) ?: return finish()
        old = trip.ideas.firstOrNull { it.id == intent.getStringExtra("idea") }
        val i = old
        val page = Page(this, if (i == null) "New idea" else "Edit idea") { leave() }
        val b = page.body
        b.addView(heading("Where?"))
        where = vbox()
        b.addView(where)
        b.addView(heading("Website (optional)"))
        site = field("example.com", i?.website.orEmpty()).apply {
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        b.addView(site, lp(MATCH, WRAP))
        b.addView(heading("Notes"))
        notes = field("Why it's worth going, opening times, who mentioned it", i?.notes.orEmpty(), multi = true)
        b.addView(notes, lp(MATCH, WRAP))
        if (i != null) b.addView(Button(this, "Delete idea", null, 0, Pal.danger, true) {
            Store.save(this, trip.copy(ideas = trip.ideas.filter { it.id != i.id }))
            Toast.makeText(this, "Deleted ${i.name}", Toast.LENGTH_SHORT).show()
            finish()
        }, lp(MATCH, WRAP).top(dp(24)))
        page.foot.addView(primary("Save idea") { save() }, lp(MATCH, WRAP))
        if (i != null) showPlace(Place(i.name, i.address, i.lat, i.lon, i.googleId)) else showSearch()
    }

    private fun showSearch() {
        place = null; name = null; address = null
        where.removeAllViews()
        val ps = PlaceSearch(this, "Search for a place", false, trip.name to trip.centre(), { requestPermissions(Here.WANTED, 1) }) { showPlace(it) }
        search = ps
        where.addView(ps)
        ps.input.requestFocus()
    }

    override fun onRequestPermissionsResult(code: Int, asked: Array<out String>, given: IntArray) {
        super.onRequestPermissionsResult(code, asked, given)
        search?.locate(code == 1)
    }

    private fun showPlace(p: Place) {
        place = p; search = null
        where.removeAllViews()
        val n = field("Name", p.name).apply { setSingleLine() }
        val a = field("Address", p.address, multi = true).apply { minLines = 1; textSize = 16f }
        name = n; address = a
        where.addView(n, lp(MATCH, WRAP))
        where.addView(a, lp(MATCH, WRAP).top(dp(8)))
        if (p.lat != null && p.lon != null) {
            val m = MapCard(this)
            where.addView(m, lp(MATCH, dp(150)).top(dp(8)))
            m.load(p.lat, p.lon)
            m.contentDescription = "Map. Open in Google Maps"
            m.press(dp(10)) { openMap() }
        }
        where.addView(hbox().apply {
            addView(quiet("Open in Google Maps", Icon.Kind.MAP, true) { openMap() })
            addView(quiet("Change place", Icon.Kind.SEARCH, true) { showSearch() }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
        }, lp(MATCH, WRAP).top(dp(8)))
    }

    private fun openMap() {
        val p = place ?: return
        Ideas.showOnMap(this, name?.text?.toString()?.trim().orEmpty().ifEmpty { p.name }, address?.text?.toString()?.trim().orEmpty(),
            p.lat, p.lon, p.googleId, old?.link)
    }

    private fun save() {
        val typed = search?.typed?.trim().orEmpty()
        val p = place
        val title = name?.text?.toString()?.trim().orEmpty().ifEmpty { p?.name ?: typed }
        if (title.isEmpty()) return Toast.makeText(this, "Search for a place, or type its name", Toast.LENGTH_SHORT).show()
        val addr = address?.text?.toString()?.trim().orEmpty()
        // Keep the found position only if the address wasn't changed by hand
        val same = p != null && addr == p.address
        val idea = Idea(old?.id ?: Store.newId(), title, addr, if (same) p!!.lat else null, if (same) p!!.lon else null,
            if (same) p!!.googleId else null, old?.link, site.text.toString().trim(), notes.text.toString().trim())
        val t = Store.trip(this, trip.id) ?: return finish()
        Store.save(this, t.copy(ideas = if (old == null) t.ideas + idea else t.ideas.map { if (it.id == idea.id) idea else it }))
        if (!same && addr.isNotBlank()) Locate.fillIdea(this, t.id, idea.id)
        finish()
    }

    private fun leave() {
        val i = old
        val dirty = (search?.typed ?: "").isNotEmpty() || site.text.toString().trim() != i?.website.orEmpty() ||
            notes.text.toString().trim() != i?.notes.orEmpty() || (i == null && place != null) ||
            (i != null && place != null && (name?.text?.toString() != i.name || address?.text?.toString() != i.address))
        if (dirty) ask("Leave without saving?", "This idea won't be saved.", "Leave", "Keep editing") { finish() } else finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = leave()
}
