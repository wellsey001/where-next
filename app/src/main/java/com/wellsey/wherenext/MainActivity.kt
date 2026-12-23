package com.wellsey.wherenext

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** One trip, a day at a time: what's next, a summary of the day, and its plans in order. */
class MainActivity : Activity() {
    private var tripId: String? = null
    /** The day being shown, or null for the whole trip. */
    private var day: LocalDate? = null
    private lateinit var scroll: ScrollView
    private val handler = Handler(Looper.getMainLooper())
    private val minute = object : Runnable {
        override fun run() {
            draw()
            handler.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 50)
        }
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Pal.init(this)
        if (saved != null) {
            tripId = saved.getString("trip")
            day = saved.getString("day")?.let(LocalDate::parse)
        } else open(intent)
        draw()
        Opening.play(this, saved, R.raw.opening, 0xFF00643A.toInt())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Tapping the icon comes back to wherever you were; only a link to a day moves you
        if (intent.hasExtra("day")) { open(intent); draw() }
    }

    private fun open(i: Intent) {
        val today = LocalDate.now()
        val t = Store.trip(this, i.getStringExtra("trip")) ?: Plan.current(Store.trips(this), today, Prefs(this).lastTrip)
        choose(t, i.getStringExtra("day")?.let { runCatching { LocalDate.parse(it) }.getOrNull() })
    }

    private fun choose(t: Trip?, on: LocalDate? = null) {
        val today = LocalDate.now()
        tripId = t?.id
        if (t != null) Prefs(this).lastTrip = t.id
        day = when {
            t == null -> null
            on != null && on in t -> on
            today in t -> today
            else -> null
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("trip", tripId)
        out.putString("day", day?.toString())
    }

    override fun onResume() {
        super.onResume()
        Seasonal.attach(this, if (Pal.dark) android.graphics.Color.WHITE else 0xFF8DB8E8.toInt())
        // Left open overnight, "today" should move on by itself
        val t = Store.trip(this, tripId)
        val seen = shownOn
        if (t != null && seen != null && seen != LocalDate.now() && day == seen && LocalDate.now() in t) day = LocalDate.now()
        minute.run()
        if (Build.VERSION.SDK_INT >= 33 && Store.trips(this).isNotEmpty() && !Prefs(this).askedNotify &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Prefs(this).askedNotify = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private var shownOn: LocalDate? = null

    override fun onPause() {
        super.onPause()
        shownOn = LocalDate.now()
        handler.removeCallbacks(minute)
    }

    // ---------------------------------------------------------------- drawing

    private fun draw() {
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        var trip = Store.trip(this, tripId)
        if (trip == null) { choose(Plan.current(Store.trips(this), today, null)); trip = Store.trip(this, tripId) }
        if (trip == null) return empty()
        if (day != null && day!! !in trip) day = null

        val y = if (::scroll.isInitialized && scroll.tag == key(trip)) scroll.scrollY else 0
        val root = vbox().apply { setBackgroundColor(Pal.bg) }
        root.addView(header(trip, today))
        root.addView(strip(trip, today))

        val body = vbox().apply { pad(16, 6, 16, 24) }
        val next = Plan.next(trip, now)
        // The sign shows today and on the whole-trip view, not while looking at another day
        if (next != null && (day == null || day == today)) body.addView(sign(trip, next, now), lp(MATCH, WRAP).top(dp(8)))
        for (d in day?.let { listOf(it) } ?: trip.days) dayBlock(body, trip, d, today)
        scroll = ScrollView(this).apply { addView(body); tag = key(trip); isFillViewport = true }
        root.addView(scroll, lp(MATCH, 0, 1f))
        root.addView(hbox().apply {
            pad(16, 8, 16, 12)
            addView(primary("Add a plan", Icon.Kind.PLUS) { addPlan(trip, day ?: if (today in trip) today else trip.start) }, lp(MATCH, WRAP))
        })
        // The opening animation sits above this, so only the page itself is swapped
        setContentView(root)
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun key(t: Trip) = t.id + day

    private fun addPlan(t: Trip, d: LocalDate) =
        startActivity(Intent(this, StopActivity::class.java).putExtra("trip", t.id).putExtra("day", d.toString()))

    private fun header(t: Trip, today: LocalDate) = hbox().apply {
        pad(16, 8, 4, 2)
        val name = vbox().apply {
            addView(hbox().apply {
                addView(label(t.name, 24f, font = Font.HEAVY, lines = 1), lp(WRAP, WRAP, 0f).apply { weight = 0f })
                addView(Icon(context, Icon.Kind.DOWN, Pal.sub), lp(dp(22), dp(22)).apply { marginStart = dp(4) })
            })
            addView(label("${Plan.range(t.start, t.end)}, ${Plan.status(t, today).replaceFirstChar { it.lowercase() }}", 14f, Pal.sub, lines = 1))
            contentDescription = "${t.name}. Switch trip"
            press(dp(8)) { pickTrip() }
            pad(4, 4, 4, 4)
        }
        addView(name, lp(0, WRAP, 1f))
        addView(iconButton(Icon.Kind.EDIT, "Edit trip") {
            startActivity(Intent(this@MainActivity, TripActivity::class.java).putExtra("trip", t.id))
        })
        addView(iconButton(Icon.Kind.GEAR, "Settings") { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) })
    }

    private fun pickTrip() {
        val trips = Store.trips(this)
        val names = trips.map { "${it.name}\n${Plan.range(it.start, it.end)}" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Your trips")
            .setSingleChoiceItems(names, trips.indexOfFirst { it.id == tripId }) { d, i -> d.dismiss(); choose(trips[i]); draw() }
            .setPositiveButton("New trip") { _, _ -> startActivity(Intent(this, TripActivity::class.java)) }
            .setNegativeButton("Close", null).show()
    }

    /** All, Mon 4, Tue 5… Today has a yellow bar under it. */
    private fun strip(t: Trip, today: LocalDate): View {
        val row = hbox().apply { pad(12, 6, 12, 6) }
        var chosen: View? = null
        fun chip(top: String, big: String, on: Boolean, isToday: Boolean, say: String, pick: () -> Unit) {
            val fore = if (on) Pal.onAccent else Pal.text
            val v = vbox().apply {
                gravity = Gravity.CENTER
                background = rounded(if (on) Pal.accent else Pal.card, dp(10))
                minimumWidth = dp(54)
                minimumHeight = dp(60)
                pad(8, 5, 8, 5)
                addView(label(top, 13f, if (on) fore else Pal.sub, lines = 1).apply { gravity = Gravity.CENTER })
                addView(label(big, 20f, fore, Font.BOLD, 1).apply { gravity = Gravity.CENTER })
                addView(View(context).apply { background = rounded(if (isToday) Pal.yellow else 0, dp(2)) }, lp(dp(24), dp(4)))
                contentDescription = say
                isSelected = on
                press(dp(10), light = on || Pal.dark, pick)
            }
            if (on) chosen = v
            row.addView(v, lp(WRAP, WRAP).apply { marginEnd = dp(8) })
        }
        chip("Whole", "trip", day == null, false, "Whole trip") { day = null; draw() }
        for (d in t.days) {
            chip(d.format(DateTimeFormatter.ofPattern("EEE")), d.dayOfMonth.toString(), d == day, d == today,
                d.format(Plan.LONG) + if (d == today) ", today" else "") { day = d; draw() }
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
            chosen?.let { c -> post { scrollTo((c.left - (width - c.width) / 2).coerceAtLeast(0), 0) } }
        }
    }

    private fun sign(t: Trip, s: Stop, now: LocalDateTime) = SignPanel(this).apply {
        val today = s.date == now.toLocalDate()
        addView(label("Next, " + Plan.until(s.at!!, now), 16f, Pal.yellow, Font.BOLD))
        addView(label(s.name, 28f, Color.WHITE, Font.HEAVY, 3).apply { pad(0, 4, 0, 0) })
        if (s.address.isNotBlank()) addView(label(s.address, 16f, Color.WHITE).apply { pad(0, 3, 0, 0) })
        addView(hbox().apply {
            addView(vbox().apply {
                addView(label(clock(context, s.time!!), 26f, Pal.yellow, Font.HEAVY, 1))
                if (!today) addView(label(s.date.format(DateTimeFormatter.ofPattern("EEE d MMM")), 14f, Color.WHITE, lines = 1))
            }, lp(0, WRAP, 1f))
            addView(Button(context, "Directions", Icon.Kind.ROUTE, Color.WHITE, 0xFF0B2A1C.toInt(), true) { Places.go(this@MainActivity, s) })
        }, lp(MATCH, WRAP).top(dp(14)))
        press(dp(16), light = true) { edit(t, s) }
    }

    private fun dayBlock(body: LinearLayout, t: Trip, d: LocalDate, today: LocalDate) {
        val stops = t.on(d)
        body.addView(label(Plan.dayName(d, today), 22f, font = Font.HEAVY).apply { pad(2, 22, 0, 0) })
        val under = (if (d == today || d == today.plusDays(1)) d.format(Plan.LONG) + ", day " else "Day ") + "${t.dayNumber(d)} of ${t.length}"
        body.addView(label(under, 14f, Pal.sub).apply { pad(2, 0, 0, 0) })
        body.addView(label(Plan.summary(stops) { clock(this, it) }, 17f).apply { pad(2, 6, 0, 4) })
        for (s in stops) body.addView(card(t, s), lp(MATCH, WRAP).top(dp(8)))
    }

    private fun card(t: Trip, s: Stop) = vbox().apply {
        background = rounded(Pal.card, dp(14))
        pad(16, 13, 10, 10)
        val faded = s.done
        addView(hbox().apply {
            gravity = Gravity.TOP
            addView(vbox().apply {
                addView(label(s.time?.let { clock(context, it) } ?: "Any time", 16f, if (faded) Pal.sub else Pal.accent, Font.BOLD, 1))
                addView(label(s.name, 20f, if (faded) Pal.sub else Pal.text, Font.BOLD, 3).apply {
                    if (s.done) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                })
                if (s.address.isNotBlank()) addView(label(s.address, 15f, Pal.sub))
                if (s.notes.isNotBlank()) addView(label(s.notes, 16f, if (faded) Pal.sub else Pal.text).apply { pad(0, 6, 0, 0) })
            }, lp(0, WRAP, 1f))
            addView(tick(s))
        })
        if (!s.done) addView(quiet("Directions", Icon.Kind.ROUTE, true) { Places.go(this@MainActivity, s) }, lp(WRAP, WRAP).top(dp(10)))
        press(dp(14)) { edit(t, s) }
    }

    private fun tick(s: Stop) = android.widget.FrameLayout(this).apply {
        val ring = android.widget.FrameLayout(context).apply {
            background = if (s.done) rounded(Pal.accent, dp(15)) else rounded(0, dp(15), dp(2), Pal.sub)
            if (s.done) addView(Icon(context, Icon.Kind.TICK, Pal.onAccent), android.widget.FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }
        addView(ring, android.widget.FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        layoutParams = lp(dp(48), dp(48))
        contentDescription = if (s.done) "${s.name}, done. Undo" else "Mark ${s.name} as done"
        press(dp(24)) {
            tripId?.let { Store.saveStop(this@MainActivity, it, s.copy(done = !s.done)) }
            draw()
        }
    }

    private fun edit(t: Trip, s: Stop) = startActivity(Intent(this, StopActivity::class.java).putExtra("trip", t.id).putExtra("stop", s.id))

    private fun empty() = setContentView(vbox().apply {
        setBackgroundColor(Pal.bg)
        addView(hbox().apply {
            gravity = Gravity.END
            pad(4, 8, 4, 0)
            addView(iconButton(Icon.Kind.GEAR, "Settings") { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) })
        })
        addView(vbox().apply {
            gravity = Gravity.CENTER_VERTICAL
            pad(24, 0, 24, 60)
            addView(label("Where next?", 34f, font = Font.HEAVY))
            addView(label("Add a trip, then the places you're going and when. Each day you'll see what's planned and how to get there.", 18f, Pal.sub)
                .apply { pad(0, 10, 0, 24) })
            addView(primary("Plan a trip", Icon.Kind.PLUS) { startActivity(Intent(this@MainActivity, TripActivity::class.java)) })
        }, lp(MATCH, 0, 1f))
    })

    companion object {
        /** An intent that opens the app on one day of a trip. */
        fun show(ctx: Context, trip: String?, day: LocalDate): Intent = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("trip", trip).putExtra("day", day.toString())
    }
}
