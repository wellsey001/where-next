package com.wellsey.wherenext

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real travel times between plans, worked out in the background after something changes and saved with each plan,
 * so alerts and warnings work without a connection. With a Google key that allows the Routes API, times come from Google
 * (public transport included). Otherwise walking, cycling and driving come from OpenStreetMap's route planner,
 * and public transport stays a rough guess.
 */
object Routes {
    private val busy = AtomicBoolean(false)
    @Volatile private var again = false

    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        if (!busy.compareAndSet(false, true)) { again = true; return }
        Thread {
            try {
                do {
                    again = false
                    val found = HashMap<String, Travel>()
                    val today = LocalDate.now()
                    for (t in Store.trips(app)) {
                        if (t.end.isBefore(today)) continue
                        for (s in t.stops) {
                            if (s.date.isBefore(today) || s.done) continue
                            val a = Plan.from(t, s) ?: continue
                            val b = s.spot ?: continue
                            val key = Plan.routeKey(t.mode, a, b)
                            val had = s.travel
                            if (had != null && had.key == key && !had.rough) continue
                            val mins = route(app, t.mode, a, b) ?: continue
                            found[s.id] = Travel(key, mins, false)
                        }
                    }
                    Store.setTravel(app, found)
                } while (again)
            } finally { busy.set(false) }
        }.start()
    }

    /** Minutes from [a] to [b], or null if it can't be found right now. */
    private fun route(ctx: Context, mode: Mode, a: Spot, b: Spot): Int? {
        Places.key(ctx)?.let { k -> runCatching { return google(k, mode, a, b) } }
        if (mode == Mode.TRANSIT) return null
        val profile = when (mode) { Mode.WALK -> "foot"; Mode.BIKE -> "bike"; else -> "car" }
        return runCatching {
            val o = JSONObject(Places.get("https://routing.openstreetmap.de/routed-$profile/route/v1/driving/" +
                "${a.lon},${a.lat};${b.lon},${b.lat}?overview=false"))
            val secs = o.getJSONArray("routes").getJSONObject(0).getDouble("duration")
            round5(secs / 60 + if (mode == Mode.DRIVE) 5 else 0)
        }.getOrNull()
    }

    private fun google(key: String, mode: Mode, a: Spot, b: Spot): Int {
        fun point(s: Spot) = JSONObject().put("location", JSONObject().put("latLng", JSONObject().put("latitude", s.lat).put("longitude", s.lon)))
        val body = JSONObject().put("origin", point(a)).put("destination", point(b))
            .put("travelMode", when (mode) { Mode.WALK -> "WALK"; Mode.BIKE -> "BICYCLE"; Mode.DRIVE -> "DRIVE"; Mode.TRANSIT -> "TRANSIT" })
        val o = JSONObject(Places.post("https://routes.googleapis.com/directions/v2:computeRoutes", body.toString(),
            mapOf("X-Goog-Api-Key" to key, "X-Goog-FieldMask" to "routes.duration")))
        val d = (o.optJSONArray("routes") ?: JSONArray()).getJSONObject(0).getString("duration") // "1234s"
        return round5(d.removeSuffix("s").toDouble() / 60 + if (mode == Mode.DRIVE) 5 else 0)
    }

    private fun round5(m: Double) = (kotlin.math.ceil(m / 5) * 5).toInt().coerceAtLeast(5)
}
