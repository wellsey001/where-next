package com.wellsey.wherenext

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyManager
import java.util.Locale

/** Where the phone is, and which country it's from. The position is only used for lookups and never saved. */
object Here {
    val WANTED = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun allowed(ctx: Context) = WANTED.any { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Finds the position, using a recent one if there is one. Null if it can't be found. Answers on the main thread, once. */
    @SuppressLint("MissingPermission")
    fun find(ctx: Context, done: (Pair<Double, Double>?) -> Unit) {
        val lm = ctx.getSystemService(LocationManager::class.java)
        if (!allowed(ctx) || !lm.isLocationEnabled) return done(null)
        val fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val sources = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { (fine || it != LocationManager.GPS_PROVIDER) && it in lm.allProviders && lm.isProviderEnabled(it) }
        val old = sources.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        fun pair(l: Location?) = l?.let { it.latitude to it.longitude }
        if (old != null && System.currentTimeMillis() - old.time < 3 * 60_000) return done(pair(old))
        if (sources.isEmpty()) return done(pair(old))
        val stop = CancellationSignal()
        val main = Handler(Looper.getMainLooper())
        var answered = false
        var waiting = sources.size
        fun answer(l: Location?) { if (!answered) { answered = true; stop.cancel(); done(pair(l ?: old)) } }
        for (s in sources) lm.getCurrentLocation(s, stop, ctx.mainExecutor) { l -> waiting--; if (l != null || waiting == 0) answer(l) }
        main.postDelayed({ answer(null) }, 12_000)
    }

    /** The phone's own country: its SIM's, or the one in its language settings. */
    fun home(ctx: Context): String? =
        (ctx.getSystemService(TelephonyManager::class.java)?.simCountryIso?.ifEmpty { null } ?: Locale.getDefault().country)
            .lowercase().takeIf { it.length == 2 }

    /** The country to suggest first, from Settings, or null for no preference. */
    fun country(ctx: Context): String? = when (val c = Prefs(ctx).country) {
        "" -> home(ctx)
        NONE -> null
        else -> c
    }

    fun name(code: String): String = Locale("", code).getDisplayCountry(Locale.UK).ifEmpty { code.uppercase() }

    fun miles(ctx: Context) = country(ctx) ?: home(ctx) in setOf("gb", "us", "lr", "im", "je", "gg")

    const val NONE = "none"
}
