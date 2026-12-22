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

/** What a lookup found, and anything worth saying about it. */
class Found(val places: List<Place>, val note: String? = null, val from: Pair<Double, Double>? = null)

/**
 * Place lookup, map pictures and directions. With a Google key in Settings, places come from Google.
 * Without one (or if Google refuses), they come from OpenStreetMap, then the phone's own geocoder.
 */
object Places {
    private const val UA = "WhereNext/1.0 (Android trip planner; github.com/wellsey001)"

    private fun key(ctx: Context) = Prefs(ctx).googleKey.takeIf { it.isNotEmpty() }

    /** Groups one lookup's keystrokes together, which is how Google prices them. */
    fun newSession(): String = UUID.randomUUID().toString()

    /**
     * Looks up what's been typed so far. [towns] is for a trip's destination, so only towns, regions and countries.
     * Call off the main thread.
     */
    fun search(ctx: Context, query: String, near: Pair<Double, Double>?, session: String, towns: Boolean): Found {
        val q = query.trim()
        if (q.length < 3) return Found(emptyList())
        val country = Here.country(ctx)
        val asked = if (towns) null else Kind.read(q)
        if (asked != null) {
            if (asked.text == null) return nearby(ctx, asked.kind, near)
            if (asked.around) {
                val town = try { Rank.towns(photon(asked.text, null, TOWNS) + home(asked.text, country, TOWNS), country, asked.text).firstOrNull() }
                    catch (_: Exception) { return Found(emptyList(), OFFLINE) }
                if (town?.lat != null) return nearby(ctx, asked.kind, town.lat to town.lon!!).let { r ->
                    Found(r.places, r.note ?: "${asked.kind.label} in ${town.name}, ${town.address}")
                }
            }
        }
        var note: String? = null
        key(ctx)?.let { k ->
            try {
                var r = google(k, q, near, session, country, false)
                // With nowhere to look near, ask for the chosen country on its own first
                if (near == null && country != null) r = (google(k, q, null, session, country, true).take(3) + r).distinctBy { it.googleId }
                return Found(r, if (r.isEmpty()) "Google found nothing for that." else null)
            } catch (e: Refused) {
                note = "Google refused your key (${e.message}). These are from OpenStreetMap."
            } catch (_: Exception) {}
        }
        var offline = false
        try {
            val r = if (towns) Rank.towns(photon(q, null, TOWNS) + home(q, country, TOWNS), country, q)
            else {
                // "Leeds train station" is just called "Leeds", so match the name among stations before anything else
                val kind = asked?.text?.let { t ->
                    val tags = asked.kind.tags
                    Rank.places((photon(t, near, tags) + home(t, country, tags)).map { named(it, asked.kind) }, near, country, t, 5)
                }.orEmpty()
                val rest = Rank.places(photon(q, near) + home(q, country), near, country, q)
                (kind + rest).distinctBy { Rank.plain(it.name) to Rank.plain(it.address) }.take(8)
            }
            if (r.isNotEmpty()) return Found(r, note, near)
        } catch (_: Exception) { offline = true }
        val r = geocoder(ctx, q)
        return Found(r, when {
            r.isNotEmpty() -> note
            offline -> OFFLINE
            else -> "No matches. Try adding the town, or keep what you typed."
        }, near)
    }

    /** The closest places of one kind. Call off the main thread. */
    fun nearby(ctx: Context, kind: Kind, near: Pair<Double, Double>?): Found {
        if (near == null) return Found(emptyList(), "Tap Near me, or type a town: \"${kind.label.lowercase()} in York\".")
        var note: String? = null
        key(ctx)?.let { k ->
            try { return Found(googleNearby(k, kind, near), null, near) } catch (e: Refused) {
                note = "Google refused your key (${e.message}). These are from OpenStreetMap."
            } catch (_: Exception) {}
        }
        return try {
            fun within(km: Int) = photonList("https://photon.komoot.io/reverse?lat=${near.first}&lon=${near.second}&radius=$km&limit=40&lang=en" + tags(kind.tags), true)
                .map { named(it, kind) }.distinctBy { Rank.plain(it.name) to it.address }.sortedBy { Rank.km(near, it) }.take(20)
            var r = within(5)
            if (r.size < 5) r = within(50)
            Found(r, if (r.isEmpty()) "No ${kind.label.lowercase()} found within 30 miles." else note, near)
        } catch (_: Exception) { Found(emptyList(), OFFLINE) }
    }

    private const val OFFLINE = "Couldn't look that up. Check your connection."
    private val TOWNS = listOf("place", "boundary:administrative")

    /** Stations are listed under the town's name alone, which would look odd in a day's plans. */
    private fun named(p: Place, k: Kind) = when {
        k == Kind.TRAIN && !p.name.contains("station", true) -> p.copy(name = "${p.name} station")
        else -> p
    }

    private fun tags(t: List<String>) = t.joinToString("") { "&osm_tag=${enc(it)}" }

    /** The same search, but only in the chosen country. */
    private fun home(q: String, country: String?, tags: List<String> = emptyList()) =
        if (country == null) emptyList() else photon(q, null, tags, country)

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
        google(key, "Tower Bridge London", null, newSession(), null, false)
        null
    } catch (e: Refused) { e.message } catch (_: Exception) { "no connection" }

    private fun google(key: String, q: String, near: Pair<Double, Double>?, session: String, country: String?, only: Boolean): List<Place> {
        val body = JSONObject().put("input", q).put("sessionToken", session)
        if (country != null) if (only) body.put("includedRegionCodes", JSONArray(listOf(country))) else body.put("regionCode", country)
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

    private fun googleNearby(key: String, kind: Kind, near: Pair<Double, Double>): List<Place> {
        val body = JSONObject().put("includedTypes", JSONArray(kind.google)).put("maxResultCount", 20).put("rankPreference", "DISTANCE")
            .put("locationRestriction", JSONObject().put("circle", JSONObject()
                .put("center", JSONObject().put("latitude", near.first).put("longitude", near.second)).put("radius", 50000.0)))
        val list = JSONObject(post("https://places.googleapis.com/v1/places:searchNearby", body.toString(), mapOf("X-Goog-Api-Key" to key,
            "X-Goog-FieldMask" to "places.id,places.displayName,places.formattedAddress,places.location"))).optJSONArray("places") ?: JSONArray()
        return (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val loc = o.getJSONObject("location")
            Place(o.optJSONObject("displayName")?.optString("text") ?: "", o.optString("formattedAddress"),
                loc.getDouble("latitude"), loc.getDouble("longitude"), o.getString("id"))
        }
    }

    private fun photon(q: String, near: Pair<Double, Double>?, tags: List<String> = emptyList(), country: String? = null): List<Place> {
        var url = "https://photon.komoot.io/api/?q=${enc(q)}&limit=15&lang=en" + tags(tags)
        if (near != null) url += "&lat=${near.first}&lon=${near.second}"
        if (country != null) url += "&countrycode=${country.uppercase()}"
        return photonList(url, false)
    }

    /** [strict] leaves out anything without a name of its own, such as an unnamed car park. */
    private fun photonList(url: String, strict: Boolean): List<Place> {
        val list = JSONObject(get(url)).getJSONArray("features")
        return (0 until list.length()).mapNotNull { i ->
            val f = list.getJSONObject(i)
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val p = f.getJSONObject("properties")
            if (p.optString("osm_value") in setOf("vacant", "disused", "construction")) return@mapNotNull null
            if (strict && p.optString("name").isEmpty()) return@mapNotNull null
            val street = listOf(p.optString("housenumber"), p.optString("street")).filter { it.isNotEmpty() }.joinToString(" ")
            val town = listOf("city", "town", "village", "county").map { p.optString(it) }.firstOrNull { it.isNotEmpty() } ?: ""
            val name = p.optString("name").ifEmpty { street.ifEmpty { town } }
            // A town's own entry has no street, so its county or state tells two of the same name apart
            val area = if (street.isEmpty()) listOf("county", "state").map { p.optString(it) }.firstOrNull { it.isNotEmpty() && it != name } ?: "" else ""
            val rest = listOf(street, if (street.isEmpty()) p.optString("district") else "", town, area, p.optString("postcode"), p.optString("country"))
                .filter { it.isNotEmpty() && it != name }.distinct()
            if (name.isEmpty()) null
            else Place(name, rest.joinToString(", "), c.getDouble(1), c.getDouble(0), country = p.optString("countrycode").lowercase().ifEmpty { null })
        }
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
