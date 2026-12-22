package com.wellsey.wherenext

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.location.Geocoder
import android.net.Uri
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

data class Place(
    val name: String,
    val address: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val googleId: String? = null,
)

/** What a lookup found, and anything worth saying about it. */
class Found(val places: List<Place>, val note: String? = null)

/**
 * Place lookup, map pictures and directions. With a Google key in Settings, places come from Google.
 * Without one (or if Google refuses), they come from OpenStreetMap, then the phone's own geocoder.
 */
object Places {
    private const val UA = "WhereNext/1.0 (Android trip planner; github.com/wellsey001)"

    private fun key(ctx: Context) = Prefs(ctx).googleKey.takeIf { it.isNotEmpty() }

    /** Groups one lookup's keystrokes together, which is how Google prices them. */
    fun newSession(): String = UUID.randomUUID().toString()

    /** Looks up what's been typed so far. Call off the main thread. */
    fun search(ctx: Context, query: String, near: Pair<Double, Double>?, session: String): Found {
        val q = query.trim()
        if (q.length < 3) return Found(emptyList())
        var note: String? = null
        key(ctx)?.let { k ->
            try {
                val r = google(k, q, near, session)
                return Found(r, if (r.isEmpty()) "Google found nothing for that." else null)
            } catch (e: Refused) {
                note = "Google refused your key (${e.message}). These are from OpenStreetMap."
            } catch (_: Exception) {}
        }
        var offline = false
        try {
            val r = photon(q, near)
            if (r.isNotEmpty()) return Found(r, note)
        } catch (_: Exception) { offline = true }
        val r = geocoder(ctx, q)
        return Found(r, when {
            r.isNotEmpty() -> note
            offline -> "Couldn't look that up. Check your connection."
            else -> "No matches. Try adding the town, or keep what you typed."
        })
    }

    /** Google's suggestions need a second request for the full address and position. */
    fun resolve(ctx: Context, p: Place, session: String): Place {
        if (p.lat != null) return p
        val k = key(ctx) ?: return p
        val id = p.googleId ?: return p
        return try {
            val o = JSONObject(get("https://places.googleapis.com/v1/places/${enc(id)}?sessionToken=${enc(session)}",
                mapOf("X-Goog-Api-Key" to k, "X-Goog-FieldMask" to "id,displayName,formattedAddress,location")))
            val loc = o.getJSONObject("location")
            Place(o.optJSONObject("displayName")?.optString("text")?.ifEmpty { null } ?: p.name, o.optString("formattedAddress"),
                loc.getDouble("latitude"), loc.getDouble("longitude"), id)
        } catch (_: Exception) { p }
    }

    /** Tries a key out. Returns null if it works, or what Google said. */
    fun testKey(key: String): String? = try {
        google(key, "Tower Bridge London", null, newSession())
        null
    } catch (e: Refused) { e.message } catch (_: Exception) { "no connection" }

    private fun google(key: String, q: String, near: Pair<Double, Double>?, session: String): List<Place> {
        val body = JSONObject().put("input", q).put("sessionToken", session)
        if (near != null) body.put("locationBias", JSONObject().put("circle", JSONObject()
            .put("center", JSONObject().put("latitude", near.first).put("longitude", near.second)).put("radius", 50000.0)))
        val list = JSONObject(post("https://places.googleapis.com/v1/places:autocomplete", body.toString(),
            mapOf("X-Goog-Api-Key" to key))).optJSONArray("suggestions") ?: JSONArray()
        return (0 until list.length()).mapNotNull { i ->
            val p = list.getJSONObject(i).optJSONObject("placePrediction") ?: return@mapNotNull null
            val f = p.optJSONObject("structuredFormat")
            val main = f?.optJSONObject("mainText")?.optString("text") ?: p.optJSONObject("text")?.optString("text") ?: ""
            Place(main, f?.optJSONObject("secondaryText")?.optString("text") ?: "", googleId = p.getString("placeId"))
        }
    }

    private fun photon(q: String, near: Pair<Double, Double>?): List<Place> {
        var url = "https://photon.komoot.io/api/?q=${enc(q)}&limit=15&lang=en"
        if (near != null) url += "&lat=${near.first}&lon=${near.second}"
        val list = JSONObject(get(url)).getJSONArray("features")
        return (0 until list.length()).map { i ->
            val f = list.getJSONObject(i)
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val p = f.getJSONObject("properties")
            val street = listOf(p.optString("housenumber"), p.optString("street")).filter { it.isNotEmpty() }.joinToString(" ")
            val town = listOf("city", "town", "village", "county").map { p.optString(it) }.firstOrNull { it.isNotEmpty() } ?: ""
            val name = p.optString("name").ifEmpty { street.ifEmpty { town } }
            val rest = listOf(street, if (street.isEmpty()) p.optString("district") else "", town, p.optString("postcode"), p.optString("country"))
                .filter { it.isNotEmpty() && it != name }.distinct()
            Place(name, rest.joinToString(", "), c.getDouble(1), c.getDouble(0))
        }.filter { it.name.isNotEmpty() }.distinctBy { it.name to it.address }
            // Places around the trip come before better-known ones on another continent
            .sortedBy { near != null && distance(near, it) > 80 }.take(6)
    }

    /** Rough distance in km, good enough to tell "in town" from "far away". */
    private fun distance(a: Pair<Double, Double>, p: Place): Double {
        val x = Math.toRadians(p.lon!! - a.second) * cos(Math.toRadians((p.lat!! + a.first) / 2))
        return 6371 * Math.hypot(x, Math.toRadians(p.lat - a.first))
    }

    @Suppress("DEPRECATION")
    private fun geocoder(ctx: Context, q: String): List<Place> = try {
        if (!Geocoder.isPresent()) emptyList()
        else Geocoder(ctx, Locale.getDefault()).getFromLocationName(q, 5).orEmpty().map { a ->
            val full = (0..a.maxAddressLineIndex).joinToString(", ") { a.getAddressLine(it) }
            Place(full.substringBefore(","), full.substringAfter(", ", ""), a.latitude, a.longitude)
        }
    } catch (_: Exception) { emptyList() }

    // ---------------------------------------------------------------- Google Maps

    /** Opens Google Maps with the route from where you are now. Leaving the start out means "my location". */
    fun directions(ctx: Context, s: Stop): Intent {
        // OpenStreetMap places go by position; Google ones by id; typed ones by whatever was typed.
        val text = listOf(s.name, s.address).filter { it.isNotBlank() }.joinToString(", ")
        val url = when {
            s.googleId != null -> "https://www.google.com/maps/dir/?api=1&destination=${enc(text)}&destination_place_id=${enc(s.googleId)}"
            s.lat != null && s.lon != null -> "https://www.google.com/maps/dir/?api=1&destination=${s.lat},${s.lon}"
            s.address.isBlank() && Shared.isMaps(s.link) -> s.link!!
            else -> "https://www.google.com/maps/dir/?api=1&destination=${enc(text)}"
        }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val app = Intent(i).setPackage("com.google.android.apps.maps")
        return if (app.resolveActivity(ctx.packageManager) != null) app else i
    }

    fun go(ctx: Context, s: Stop) {
        try { ctx.startActivity(directions(ctx, s)) } catch (_: ActivityNotFoundException) {
            Toast.makeText(ctx, "There's no app here that can open Google Maps", Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------- map pictures

    class Map(val image: Bitmap, val fromGoogle: Boolean)

    /** A map centred on a place, [w] by [h] pixels. Call off the main thread. */
    fun map(ctx: Context, lat: Double, lon: Double, w: Int, h: Int): Map? {
        if (w <= 0 || h <= 0) return null
        key(ctx)?.let { k ->
            try {
                val b = getBytes("https://maps.googleapis.com/maps/api/staticmap?center=$lat,$lon&zoom=16&scale=2" +
                    "&size=${(w / 2).coerceAtMost(640)}x${(h / 2).coerceAtMost(640)}&markers=color:0x00703C%7C$lat,$lon&key=${enc(k)}")
                BitmapFactory.decodeByteArray(b, 0, b.size)?.let { return Map(it, true) }
            } catch (_: Exception) {}
        }
        return osm(ctx, lat, lon, w / 2, h / 2)?.let { Map(it, false) }
    }

    /** Joins OpenStreetMap tiles around a point. */
    private fun osm(ctx: Context, lat: Double, lon: Double, w: Int, h: Int): Bitmap? {
        val z = 16
        val tiles = 1 shl z
        val r = Math.toRadians(lat)
        val left = (lon + 180) / 360 * 256.0 * tiles - w / 2.0
        val top = (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * 256.0 * tiles - h / 2.0
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        var any = false
        for (tx in floor(left / 256).toInt()..floor((left + w) / 256).toInt()) {
            for (ty in floor(top / 256).toInt()..floor((top + h) / 256).toInt()) {
                if (ty !in 0 until tiles) continue
                val t = tile(ctx, z, Math.floorMod(tx, tiles), ty) ?: continue
                c.drawBitmap(t, (tx * 256 - left).toFloat(), (ty * 256 - top).toFloat(), null)
                any = true
            }
        }
        return if (any) bmp else null
    }

    private fun tile(ctx: Context, z: Int, x: Int, y: Int): Bitmap? {
        val f = File(File(ctx.cacheDir, "tiles").apply { mkdirs() }, "${z}_${x}_$y.png")
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 30L * 86_400_000) {
            try { f.writeBytes(getBytes("https://tile.openstreetmap.org/$z/$x/$y.png")) } catch (_: Exception) {}
        }
        return if (f.exists()) BitmapFactory.decodeFile(f.path) else null
    }

    // ---------------------------------------------------------------- web requests

    private class Refused(m: String) : IOException(m)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun <T> request(url: String, headers: kotlin.collections.Map<String, String>, body: String?, read: (HttpURLConnection) -> T): T {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 10000
            c.setRequestProperty("User-Agent", UA)
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            if (c.responseCode in 400..499) {
                val said = runCatching { JSONObject(c.errorStream.use { String(it.readBytes()) }).getJSONObject("error").getString("status") }
                throw Refused(said.getOrDefault("error ${c.responseCode}").lowercase().replace('_', ' '))
            }
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return read(c)
        } finally {
            c.disconnect()
        }
    }

    private fun getBytes(url: String, headers: kotlin.collections.Map<String, String> = emptyMap()) =
        request(url, headers, null) { c -> c.inputStream.use { it.readBytes() } }

    private fun get(url: String, headers: kotlin.collections.Map<String, String> = emptyMap()) = String(getBytes(url, headers))

    private fun post(url: String, body: String, headers: kotlin.collections.Map<String, String>) =
        request(url, headers, body) { c -> c.inputStream.use { String(it.readBytes()) } }
}
