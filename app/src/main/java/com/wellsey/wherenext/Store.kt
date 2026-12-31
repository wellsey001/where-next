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

    /** What was last deleted, so it can be put back. */
    class Undo(val label: String, val trip: Trip, val stop: Stop?, val at: Long = System.currentTimeMillis())
    var undo: Undo? = null
        private set

    /** Something to offer an Undo for, such as a plan just added. */
    fun offer(label: String, trip: Trip, stop: Stop?) { undo = Undo(label, trip, stop) }

    fun deleteTrip(ctx: Context, id: String) {
        trip(ctx, id)?.let { undo = Undo("Deleted ${it.name}", it, null) }
        write(ctx, trips(ctx).filter { it.id != id })
    }

    /** Puts back what was last deleted, or takes away what was just added. */
    fun undo(ctx: Context): Trip? {
        val u = undo ?: return null
        undo = null
        return if (u.label.startsWith("Added")) { deleteStopQuietly(ctx, u.stop!!.id); trip(ctx, u.trip.id) }
        else if (u.stop == null) { write(ctx, trips(ctx).filter { it.id != u.trip.id } + u.trip); u.trip }
        else { saveStop(ctx, u.trip.id, u.stop); trip(ctx, u.trip.id) }
    }

    private fun deleteStopQuietly(ctx: Context, stopId: String) =
        write(ctx, trips(ctx).map { t -> t.copy(stops = t.stops.filter { it.id != stopId }) })

    /** Adds or replaces a plan, moving it between trips if needed. */
    fun saveStop(ctx: Context, tripId: String, stop: Stop) = write(ctx, trips(ctx).map { t ->
        val others = t.stops.filter { it.id != stop.id }
        if (t.id == tripId) t.copy(stops = others + stop) else t.copy(stops = others)
    })

    fun deleteStop(ctx: Context, stopId: String) {
        for (t in trips(ctx)) t.stops.firstOrNull { it.id == stopId }?.let { undo = Undo("Deleted ${it.name}", t, it) }
        deleteStopQuietly(ctx, stopId)
    }

    /** Tickets that no plan uses any more are thrown away, unless Undo could still bring them back. */
    fun tidyTickets(ctx: Context) {
        val used = trips(ctx).flatMap { t -> t.stops.flatMap { s -> s.tickets.map { it.file } } }.toSet() +
            (undo?.let { u -> (u.stop?.let(::listOf) ?: u.trip.stops).flatMap { s -> s.tickets.map { it.file } } } ?: emptyList())
        Tickets.dir(ctx).listFiles()?.filter { it.name !in used && System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
    }

    @Synchronized
    private fun write(ctx: Context, list: List<Trip>) {
        val sorted = list.sortedBy { it.start }
        cache = sorted
        prefs(ctx).edit().putString("trips", JSONArray(sorted.map(::toJson)).toString()).commit()
        Alerts.sync(ctx)
        TodayWidget.refresh(ctx)
        Routes.refresh(ctx)
    }

    /** Saves travel times worked out in the background, without touching anything changed meanwhile. */
    fun setTravel(ctx: Context, found: Map<String, Travel>) {
        if (found.isEmpty()) return
        write(ctx, trips(ctx).map { t -> t.copy(stops = t.stops.map { s -> found[s.id]?.let { s.copy(travel = it) } ?: s }) })
    }

    private fun read(s: String?): List<Trip> {
        if (s == null) return emptyList()
        val a = JSONArray(s)
        return (0 until a.length()).map { fromJson(a.getJSONObject(it)) }
    }

    private fun toJson(t: Trip): JSONObject = JSONObject()
        .put("id", t.id).put("name", t.name).put("start", t.start.toString()).put("end", t.end.toString())
        .put("destination", t.destination).putOpt("lat", t.lat).putOpt("lon", t.lon)
        .put("mode", t.mode.name)
        .putOpt("base", t.base?.let { b -> JSONObject().put("name", b.name).put("address", b.address).putOpt("lat", b.lat).putOpt("lon", b.lon).putOpt("gid", b.googleId) })
        .put("packing", JSONArray(t.packing.map { JSONObject().put("id", it.id).put("text", it.text).put("done", it.done) }))
        .put("ideas", JSONArray(t.ideas.map { i ->
            JSONObject().put("id", i.id).put("name", i.name).put("address", i.address).putOpt("lat", i.lat).putOpt("lon", i.lon)
                .putOpt("gid", i.googleId).putOpt("link", i.link).put("website", i.website).put("notes", i.notes)
        }))
        .put("stops", JSONArray(t.stops.map { s ->
            JSONObject().put("id", s.id).put("date", s.date.toString()).putOpt("time", s.time?.toString())
                .put("name", s.name).put("address", s.address).putOpt("lat", s.lat).putOpt("lon", s.lon)
                .putOpt("gid", s.googleId).putOpt("link", s.link).put("notes", s.notes)
                .put("alert", s.alert).put("done", s.done).put("ref", s.ref)
                .put("tickets", JSONArray(s.tickets.map { JSONObject().put("file", it.file).put("name", it.name) }))
                .putOpt("travel", s.travel?.let { JSONObject().put("key", it.key).put("min", it.minutes).put("rough", it.rough) }).put("website", s.website).putOpt("idea", s.idea)
        }))

    private fun JSONObject.num(k: String) = if (has(k)) getDouble(k) else null
    private fun JSONObject.str(k: String) = if (has(k)) getString(k) else null

    private fun JSONObject.list(k: String): List<JSONObject> = optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()

    private fun fromJson(o: JSONObject): Trip = Trip(
        o.getString("id"), o.getString("name"), LocalDate.parse(o.getString("start")), LocalDate.parse(o.getString("end")),
        o.optString("destination"), o.num("lat"), o.num("lon"),
        o.list("stops").map { s ->
            Stop(
                s.getString("id"), LocalDate.parse(s.getString("date")), s.str("time")?.let(LocalTime::parse),
                s.getString("name"), s.optString("address"), s.num("lat"), s.num("lon"), s.str("gid"), s.str("link"),
                s.optString("notes"), s.optInt("alert", ALERT_DEFAULT), s.optBoolean("done"), s.optString("ref"),
                s.list("tickets").map { Ticket(it.getString("file"), it.optString("name")) },
                s.optJSONObject("travel")?.let { Travel(it.getString("key"), it.getInt("min"), it.optBoolean("rough")) },
                s.optString("website"), s.str("idea"),
            )
        },
        o.optJSONObject("base")?.let { b -> Base(b.getString("name"), b.optString("address"), b.num("lat"), b.num("lon"), b.str("gid")) },
        runCatching { Mode.valueOf(o.getString("mode")) }.getOrDefault(Mode.WALK),
        o.list("packing").map { Pack(it.getString("id"), it.getString("text"), it.optBoolean("done")) },
        o.list("ideas").map { i -> Idea(i.getString("id"), i.getString("name"), i.optString("address"), i.num("lat"), i.num("lon"), i.str("gid"), i.str("link"), i.optString("website"), i.optString("notes")) },
    )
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

    /** An extra alert when it's time to set off, using the travel time. */
    var leaveOn: Boolean
        get() = p.getBoolean("leaveOn", true)
        set(v) = p.edit().putBoolean("leaveOn", v).apply()

    /** The evening-before reminder to pack. */
    var packOn: Boolean
        get() = p.getBoolean("packOn", true)
        set(v) = p.edit().putBoolean("packOn", v).apply()

    var askedNotify: Boolean
        get() = p.getBoolean("askedNotify", false)
        set(v) = p.edit().putBoolean("askedNotify", v).apply()
}
