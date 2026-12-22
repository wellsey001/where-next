package com.wellsey.wherenext

import java.text.Normalizer
import kotlin.math.cos
import kotlin.math.hypot

// How a lookup is understood and put in order. No Android in here, so it can be tested on its own.

data class Place(
    val name: String,
    val address: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val googleId: String? = null,
    /** Two-letter country code, lower case, when known. */
    val country: String? = null,
)

/** A kind of place you can pick from a button or by typing its name. */
enum class Kind(val label: String, val tags: List<String>, val google: List<String>, words: String, val button: Boolean = true) {
    TRAIN("Train stations", listOf("railway:station", "railway:halt"), listOf("train_station", "subway_station", "light_rail_station"),
        "(?:(?:train|rail|railway|tube|underground|metro)(?: s[a-z]*)?|(?<!bus |coach |police |fire |petrol |service |power )stations?)"),
    PUB("Pubs", listOf("amenity:pub", "amenity:bar"), listOf("pub", "bar"), "(?:pubs?|bars?)"),
    SHOP("Shops", listOf("shop"), listOf("store", "supermarket", "shopping_mall"), "(?:shops?|shopping)"),
    SEE("Attractions", listOf("tourism:attraction", "tourism:museum", "tourism:gallery", "tourism:viewpoint", "tourism:zoo", "tourism:aquarium",
        "tourism:theme_park", "historic:castle", "historic:monument"), listOf("tourist_attraction", "museum"),
        "(?:attractions?|museums?|things to do|things to see|sights)"),
    FOOD("Restaurants", listOf("amenity:restaurant", "amenity:fast_food"), listOf("restaurant"), "(?:restaurants?|places to eat|takeaways?)"),
    CAFE("Cafés", listOf("amenity:cafe"), listOf("cafe", "coffee_shop"), "(?:caf[eé]s?|coffee shops?)"),
    HOTEL("Hotels", listOf("tourism:hotel", "tourism:guest_house", "tourism:hostel"), listOf("lodging"), "(?:hotels?|b&bs?|hostels?)"),
    PARKING("Car parks", listOf("amenity:parking"), listOf("parking"), "(?:car parks?|parking)"),
    BUS("Bus stations", listOf("amenity:bus_station"), listOf("bus_station"), "(?:(?:bus|coach) stations?)", false),
    AIRPORT("Airports", listOf("aeroway:aerodrome"), listOf("airport"), "(?:airports?)", false);

    private val only = Regex("^$words(?: near(?:by| me)?)?$")
    private val first = Regex("^$words (?:in |near |around |at )?(.+)$")
    private val last = Regex("^(.+?) $words$")

    companion object {
        /** Works out what was typed: "pubs", "pubs in York", "Leeds train station". Null if it's just a name. */
        fun read(typed: String): Asked? {
            val q = typed.trim().lowercase().replace(Regex("\\s+"), " ")
            for (k in listOf(BUS) + entries.filter { it != BUS }) {
                if (k.only.matches(q)) return Asked(k, null, false)
                // Stations and airports are named after their town; other places aren't
                val named = k == TRAIN || k == BUS || k == AIRPORT
                k.last.find(q)?.let { return Asked(k, it.groupValues[1], !named && it.value.endsWith("s")) }
                k.first.find(q)?.let {
                    val said = Regex(" (in|near|around|at) ").containsMatchIn(q)
                    if (said || named) return Asked(k, it.groupValues[1], !named)
                }
            }
            return null
        }
    }
}

/** [text] is a name to match, or if [around] a town to look in. No text means "near here". */
data class Asked(val kind: Kind, val text: String?, val around: Boolean)

object Rank {
    /** Rough distance in km. */
    fun km(a: Pair<Double, Double>, lat: Double, lon: Double): Double =
        6371 * hypot(Math.toRadians(lon - a.second) * cos(Math.toRadians((lat + a.first) / 2)), Math.toRadians(lat - a.first))

    fun km(a: Pair<Double, Double>, p: Place): Double = if (p.lat == null || p.lon == null) Double.MAX_VALUE else km(a, p.lat, p.lon)

    fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+|['’.]"), "").lowercase().trim()

    /**
     * Nearby places first (closest at the top), then the chosen country, then everywhere else.
     * Two places are always kept for everywhere else, so the choice of country never hides something.
     */
    fun places(found: List<Place>, near: Pair<Double, Double>?, country: String?, typed: String, limit: Int = 8): List<Place> {
        val words = plain(typed).split(" ")
        val all = found.distinctBy { plain(it.name) to plain(it.address) }
        val (close, far) = all.partition { near != null && km(near, it) <= NEAR }
        val nearby = close.sortedWith(compareBy({ p -> !words.all { it in plain(p.name) } }, { km(near!!, it) }))
        val (home, away) = far.partition { country != null && it.country == country }
        val others = away.take(if (nearby.size + home.size >= limit) 2 else limit)
        return (nearby + home).take(limit - others.size.coerceAtMost(2)).let { it + others }.take(limit)
    }

    /** For "where are you going?": a town of exactly that name beats a street or a near miss in your own country. */
    fun towns(found: List<Place>, country: String?, typed: String, limit: Int = 6): List<Place> {
        val q = plain(typed)
        fun group(p: Place): Int {
            val exact = plain(p.name) == q
            val home = country != null && p.country == country
            return if (exact && home) 0 else if (exact) 1 else if (home) 2 else 3
        }
        val sorted = found.distinctBy { plain(it.name) to plain(it.address) }.sortedBy(::group)
        val abroad = sorted.filter { group(it) == 1 }.drop(3).toSet()
        return sorted.filter { it !in abroad }.take(limit)
    }

    /** "250 yards", "1.2 miles" or "400 m", "3.4 km". */
    fun distance(km: Double, miles: Boolean): String = if (miles) {
        val mi = km / 1.609344
        if (mi < 0.25) "${((mi * 1760) / 10).toInt() * 10} yards" else if (mi < 10) "%.1f miles".format(mi) else "${mi.toInt()} miles"
    } else if (km < 1) "${(km * 100).toInt() * 10} m" else if (km < 10) "%.1f km".format(km) else "${km.toInt()} km"

    const val NEAR = 60.0
}
