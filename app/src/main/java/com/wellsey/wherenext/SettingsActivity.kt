package com.wellsey.wherenext

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.Toast

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var body: LinearLayout

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Pal.init(this)
        prefs = Prefs(this)
        body = Page(this, "Settings") { finish() }.body
    }

    override fun onResume() {
        super.onResume()
        draw()
    }

    private fun draw() {
        body.removeAllViews()
        val allowed = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
        body.addView(heading("Reminders"))
        if (!allowed) row("Notifications are off", "Reminders can't reach you. Tap to turn them on.", Pal.danger) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        switch("Morning summary", "The day's plans, each day of a trip", prefs.summaryOn) { prefs.summaryOn = it; Alerts.sync(this); draw() }
        if (prefs.summaryOn) row("Summary time", clock(this, prefs.summaryTime)) {
            pickTime(prefs.summaryTime) { prefs.summaryTime = it; Alerts.sync(this); draw() }
        }
        row("Alert before each plan", Plan.alertLabel(prefs.alert)) {
            val c = StopActivity.CHOICES
            pickOne("Alert before each plan", c.map(Plan::alertLabel), c.indexOf(prefs.alert)) { prefs.alert = c[it]; Alerts.sync(this); draw() }
        }
        switch("Time to leave", "An alert when it's time to set off, using the travel time from your last plan or where you're staying", prefs.leaveOn) {
            prefs.leaveOn = it; Alerts.sync(this)
        }
        switch("Packing reminder", "At 7pm the evening before a trip, if anything isn't packed", prefs.packOn) { prefs.packOn = it; Alerts.sync(this) }
        row("Reminders arriving late?", "Some phones pause apps to save battery. Tap for this app's settings, then allow background activity and auto launch.") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        body.addView(heading("Place lookup"))
        val home = Here.home(this)?.let(Here::name)
        val auto = "Automatic" + (home?.let { " ($it)" } ?: "")
        row("Country to suggest first", when (val c = prefs.country) { "" -> auto; Here.NONE -> "No preference"; else -> Here.name(c) }) {
            val rest = java.util.Locale.getISOCountries().map { it.lowercase() }.filter { it != "gb" }.sortedBy(Here::name)
            val codes = listOf("", Here.NONE, "gb") + rest
            pickOne("Suggest places in", codes.map { if (it == "") auto else if (it == Here.NONE) "No preference" else Here.name(it) },
                codes.indexOf(prefs.country)) { prefs.country = codes[it]; draw() }
        }
        val located = Here.allowed(this)
        row("Your location", if (located) "On. Used to suggest places near you." else "Off. Tap to suggest places near you.") {
            if (located || prefs.askedLocation && !shouldShowRequestPermissionRationale(Here.WANTED[1])) startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            else { prefs.askedLocation = true; requestPermissions(Here.WANTED, 1) }
        }
        row("Google key", if (prefs.googleKey.isEmpty()) "Not set. Places come from OpenStreetMap." else "Set. Places come from Google.") { keyDialog() }

        body.addView(heading("App"))
        val widgets = getSystemService(android.appwidget.AppWidgetManager::class.java)
        if (widgets.isRequestPinAppWidgetSupported) row("Add the widget", "Today's plans on your home screen") {
            widgets.requestPinAppWidget(android.content.ComponentName(this, TodayWidget::class.java), null, null)
        }
        switch("Opening animation", "Plays when you open the app", Opening.isOn(this)) { Opening.setOn(this, it) }
        row("Seasonal looks", Seasonal.mode(this).label + " · " + Seasonal.BLURB) { Seasonal.choose(this) { draw() } }
        val v = packageManager.getPackageInfo(packageName, 0).versionName
        body.addView(label("Where Next? $v", 13f, Pal.sub).apply { gravity = Gravity.CENTER; pad(0, 24, 0, 0) }, lp(MATCH, WRAP))
    }

    private fun keyDialog() {
        val f = field("AIza…", prefs.googleKey).apply {
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val box = vbox().apply {
            pad(22, 6, 22, 0)
            addView(label("Paste a Google Maps Platform key with Places API (New) turned on. Add Maps Static API too for Google's map pictures, and Routes API for travel times by public transport.", 15f)
                .apply { pad(0, 0, 0, 12) })
            addView(f, lp(MATCH, WRAP))
        }
        AlertDialog.Builder(this).setTitle("Google key").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val k = f.text.toString().trim()
                prefs.googleKey = k
                draw()
                if (k.isNotEmpty()) Thread {
                    val said = Places.testKey(k)
                    runOnUiThread { Toast.makeText(applicationContext, if (said == null) "Google lookup is working" else "Google didn't accept that key: $said", Toast.LENGTH_LONG).show() }
                }.start()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun row(title: String, sub: String, color: Int = Pal.text, onClick: () -> Unit) {
        body.addView(vbox().apply {
            background = rounded(Pal.card, dp(10))
            pad(16, 12, 16, 12)
            addView(label(title, 17f, color, Font.BOLD))
            addView(label(sub, 15f, Pal.sub))
            press(dp(10), onClick = onClick)
        }, lp(MATCH, WRAP).top(dp(6)))
    }

    private fun switch(title: String, sub: String, on: Boolean, change: (Boolean) -> Unit) {
        val sw = Switch(this).apply { isChecked = on; contentDescription = title; setOnCheckedChangeListener { _, v -> change(v) } }
        body.addView(hbox().apply {
            background = rounded(Pal.card, dp(10))
            pad(16, 12, 14, 12)
            addView(vbox().apply { addView(label(title, 17f, font = Font.BOLD)); addView(label(sub, 15f, Pal.sub)) }, lp(0, WRAP, 1f))
            addView(sw)
            press(dp(10)) { sw.toggle() }
        }, lp(MATCH, WRAP).top(dp(6)))
    }
}
