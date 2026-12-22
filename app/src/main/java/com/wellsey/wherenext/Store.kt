package com.wellsey.wherenext

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** Trips and plans, kept on the phone. Every change updates the reminders and the widget too. */
object Store {
    private var cache: List<Trip>? = null

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("trips", Context.MODE_PRIVATE)

    fun newId(): String = UUID.randomUUID().toString()

    @Synchronized
    fun trips(ctx: Context): List<Trip> = cache ?: read(prefs(ctx).getString("trips", null)).also { cache = it }

    fun trip(ctx: Context, id: String?) = trips(ctx).firstOrNull { it.id == id }

    fun save(ctx: Context, trip: Trip) =
        write(ctx, trips(ctx).filter { it.id != trip.id } + trip)

    fun deleteTrip(ctx: Context, id: String) = write(ctx, trips(ctx).filter { it.id != id })

    /** Adds or replaces a plan, moving it between trips if needed. */
    fun saveStop(ctx: Context, tripId: String, stop: Stop) = write(ctx, trips(ctx).map { t ->
        val others = t.stops.filter { it.id != stop.id }
        if (t.id == tripId) t.copy(stops = others + stop) else t.copy(stops = others)
    })

    fun deleteStop(ctx: Context, stopId: String) = write(ctx, trips(ctx).map { t -> t.copy(stops = t.stops.filter { it.id != stopId }) })

    @Synchronized
    private fun write(ctx: Context, list: List<Trip>) {
        val sorted = list.sortedBy { it.start }
        cache = sorted
        prefs(ctx).edit().putString("trips", JSONArray(sorted.map(::toJson)).toString()).commit()
        Alerts.sync(ctx)
        TodayWidget.refresh(ctx)
    }

    private fun read(s: String?): List<Trip> {
        if (s == null) return emptyList()
        val a = JSONArray(s)
        return (0 until a.length()).map { fromJson(a.getJSONObject(it)) }
    }

    private fun toJson(t: Trip): JSONObject = JSONObject()
        .put("id", t.id).put("name", t.name).put("start", t.start.toString()).put("end", t.end.toString())
        .put("destination", t.destination).putOpt("lat", t.lat).putOpt("lon", t.lon)
        .put("stops", JSONArray(t.stops.map { s ->
            JSONObject().put("id", s.id).put("date", s.date.toString()).putOpt("time", s.time?.toString())
                .put("name", s.name).put("address", s.address).putOpt("lat", s.lat).putOpt("lon", s.lon)
                .putOpt("gid", s.googleId).putOpt("link", s.link).put("notes", s.notes)
                .put("alert", s.alert).put("done", s.done)
        }))

    private fun JSONObject.num(k: String) = if (has(k)) getDouble(k) else null
    private fun JSONObject.str(k: String) = if (has(k)) getString(k) else null

    private fun fromJson(o: JSONObject): Trip {
        val a = o.getJSONArray("stops")
        return Trip(
            o.getString("id"), o.getString("name"), LocalDate.parse(o.getString("start")), LocalDate.parse(o.getString("end")),
            o.optString("destination"), o.num("lat"), o.num("lon"),
            (0 until a.length()).map { i ->
                val s = a.getJSONObject(i)
                Stop(
                    s.getString("id"), LocalDate.parse(s.getString("date")), s.str("time")?.let(LocalTime::parse),
                    s.getString("name"), s.optString("address"), s.num("lat"), s.num("lon"), s.str("gid"), s.str("link"),
                    s.optString("notes"), s.optInt("alert", ALERT_DEFAULT), s.optBoolean("done"),
                )
            },
        )
    }
}

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Optional Google Maps Platform key, for place lookup and map pictures. */
    var googleKey: String
        get() = p.getString("googleKey", "") ?: ""
        set(v) = p.edit().putString("googleKey", v.trim()).apply()

    /** Country to suggest places from first: a two-letter code, "" for the phone's own, or [Here.NONE]. */
    var country: String
        get() = p.getString("country", "") ?: ""
        set(v) = p.edit().putString("country", v).apply()

    var askedLocation: Boolean
        get() = p.getBoolean("askedLocation", false)
        set(v) = p.edit().putBoolean("askedLocation", v).apply()

    var lastTrip: String?
        get() = p.getString("lastTrip", null)
        set(v) = p.edit().putString("lastTrip", v).apply()

    var summaryOn: Boolean
        get() = p.getBoolean("summaryOn", true)
        set(v) = p.edit().putBoolean("summaryOn", v).apply()

    var summaryTime: LocalTime
        get() = LocalTime.ofSecondOfDay(p.getInt("summaryTime", 8 * 3600).toLong())
        set(v) = p.edit().putInt("summaryTime", v.toSecondOfDay()).apply()

    /** Minutes before each plan, or [ALERT_NONE]. */
    var alert: Int
        get() = p.getInt("alert", 60)
        set(v) = p.edit().putInt("alert", v).apply()

    var lastCheck: Long
        get() = p.getLong("lastCheck", 0)
        set(v) = p.edit().putLong("lastCheck", v).apply()

    var askedNotify: Boolean
        get() = p.getBoolean("askedNotify", false)
        set(v) = p.edit().putBoolean("askedNotify", v).apply()
}
