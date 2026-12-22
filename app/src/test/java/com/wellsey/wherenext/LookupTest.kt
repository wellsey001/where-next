package com.wellsey.wherenext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LookupTest {
    private val leeds = 53.7965 to -1.5478
    private fun p(name: String, lat: Double, lon: Double, c: String) = Place(name, "$name $lat", lat, lon, country = c)

    @Test fun understandsKindsOfPlace() {
        assertEquals(Asked(Kind.TRAIN, "leeds", false), Kind.read("Leeds train station"))
        assertEquals(Asked(Kind.TRAIN, "leeds", false), Kind.read("leeds train sta"))
        assertEquals(Asked(Kind.TRAIN, "kings cross", false), Kind.read("Kings Cross station"))
        assertEquals(Asked(Kind.TRAIN, "leeds", false), Kind.read("train station leeds"))
        assertEquals(Asked(Kind.TRAIN, null, false), Kind.read("Train Stations"))
        assertEquals(Asked(Kind.TRAIN, null, false), Kind.read("train stations near me"))
        assertEquals(Asked(Kind.BUS, "leeds", false), Kind.read("Leeds bus station"))
        assertEquals(Asked(Kind.PUB, "york", true), Kind.read("pubs in York"))
        assertEquals(Asked(Kind.PUB, "york", true), Kind.read("York pubs"))
        assertEquals(Asked(Kind.PUB, "the crown", false), Kind.read("The Crown pub"))
        assertEquals(Asked(Kind.CAFE, null, false), Kind.read("cafés"))
        assertEquals(Asked(Kind.AIRPORT, "manchester", false), Kind.read("Manchester Airport"))
    }

    @Test fun leavesOrdinaryNamesAlone() {
        for (s in listOf("Dishoom", "Barcelona", "Pub Owl", "Shopwell", "Louvre", "Millgarth police station", "Hotel Chocolat", "Bar Soba"))
            assertNull(s, Kind.read(s))
    }

    @Test fun nearestThenCountryThenTheRest() {
        val all = listOf(p("Tesco Kyiv", 50.4, 30.5, "ua"), p("Tesco London", 51.5, -0.1, "gb"), p("Tesco Far", 53.9, -1.5, "gb"), p("Tesco Close", 53.80, -1.55, "gb"))
        assertEquals(listOf("Tesco Close", "Tesco Far", "Tesco London", "Tesco Kyiv"), Rank.places(all, leeds, "gb", "tesco").map { it.name })
        assertEquals("Tesco Kyiv", Rank.places(all, null, null, "tesco").first().name)
    }

    @Test fun countryNeverHidesEverythingElse() {
        val uk = (1..12).map { p("Porto $it", 51.0 + it, -1.0, "gb") }
        val r = Rank.places(uk + p("Porto", 41.1, -8.6, "pt"), null, "gb", "porto")
        assertEquals(8, r.size)
        assertEquals("pt", r.last().country)
    }

    @Test fun townsPreferTheExactNameThenTheCountry() {
        val boston = listOf(p("Boston", 42.3, -71.0, "us"), p("Boston Spa", 53.9, -1.3, "gb"), p("Boston", 52.9, 0.0, "gb"))
        assertEquals(listOf("gb", "us", "gb"), Rank.towns(boston, "gb", "boston").map { it.country })
        val lisbon = listOf(p("Lisbon Road", 53.0, -1.0, "gb"), p("Lisbon", 38.7, -9.1, "pt"))
        assertEquals("pt", Rank.towns(lisbon, "gb", "Lisbon").first().country)
    }

    @Test fun distances() {
        assertEquals("210 yards", Rank.distance(0.2, true))
        assertEquals("1.2 miles", Rank.distance(2.0, true))
        assertEquals("200 m", Rank.distance(0.2, false))
        assertEquals("12 km", Rank.distance(12.3, false))
    }
}
