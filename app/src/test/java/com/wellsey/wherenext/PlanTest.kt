package com.wellsey.wherenext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class PlanTest {
    private val d1 = LocalDate.of(2027, 1, 5)
    private fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2027, 1, day, h, m)
    private fun stop(name: String, day: Int, h: Int?, m: Int = 0, alert: Int = ALERT_DEFAULT, done: Boolean = false) =
        Stop(name, LocalDate.of(2027, 1, day), h?.let { LocalTime.of(it, m) }, name, alert = alert, done = done)
    private fun trip(vararg s: Stop) = Trip("t", "Lisbon", d1, d1.plusDays(4), stops = s.toList())
    private val clock = { t: LocalTime -> t.toString() }

    @Test fun daysCoverTheWholeTrip() {
        val t = trip()
        assertEquals(5, t.days.size)
        assertEquals(LocalDate.of(2027, 1, 9), t.days.last())
        assertTrue(d1 in t); assertFalse(d1.minusDays(1) in t); assertFalse(d1.plusDays(5) in t)
        assertEquals(2, t.dayNumber(d1.plusDays(1)))
    }

    @Test fun plansComeInTimeOrderWithAnyTimeFirst() =
        assertEquals(listOf("any", "early", "late"), trip(stop("late", 5, 19), stop("early", 5, 9), stop("other", 6, 8), stop("any", 5, null)).on(d1).map { it.name })

    @Test fun nextSkipsDoneAndPastButAllowsRunningLate() {
        val t = trip(stop("a", 5, 9), stop("b", 5, 11), stop("c", 6, 9), stop("d", 5, 10, done = true))
        assertEquals("a", Plan.next(t, at(5, 9, 10))?.name)
        assertEquals("b", Plan.next(t, at(5, 9, 25))?.name)
        assertEquals("c", Plan.next(t, at(5, 20))?.name)
        assertNull(Plan.next(t, at(6, 20)))
    }

    @Test fun showsTheTripYoureOn() {
        val now = trip()
        val later = now.copy(id = "l", start = d1.plusDays(30), end = d1.plusDays(33))
        val past = now.copy(id = "p", start = d1.minusDays(30), end = d1.minusDays(28))
        val all = listOf(past, now, later)
        assertEquals("t", Plan.current(all, d1, "l")?.id)
        assertEquals("l", Plan.current(all, d1.plusDays(10), "p")?.id)
        assertEquals("l", Plan.current(all, d1.plusDays(60), null)?.id)
        assertNull(Plan.current(emptyList(), d1, null))
    }

    @Test fun remindersFollowSettingsAndEachPlansOwnChoice() {
        val t = trip(stop("usual", 5, 10), stop("off", 5, 11, alert = ALERT_NONE), stop("dayBefore", 6, 12, alert = 1440), stop("any", 5, null), stop("done", 5, 13, done = true))
        val r = Plan.reminders(listOf(t), LocalTime.of(8, 0), 60)
        assertEquals(5, r.count { it.stop == null })
        assertEquals(listOf(at(5, 9), at(5, 12)), r.filter { it.stop != null }.map { it.at })
        assertEquals(0, Plan.reminders(listOf(t), null, ALERT_NONE).count { it.stop?.name == "usual" })
    }

    @Test fun missedRemindersOnlyShowIfStillUseful() {
        val all = Plan.reminders(listOf(trip(stop("a", 5, 10), stop("b", 5, 15))), LocalTime.of(8, 0), 60)
        assertEquals(1, Plan.due(all, at(5, 7), at(5, 8)).size)
        // Phone off from 7 until noon: the summary still helps, the 10:00 plan has gone
        assertEquals(listOf(null), Plan.due(all, at(5, 7), at(5, 12)).map { it.stop?.name })
        assertEquals(listOf("b"), Plan.due(all, at(5, 12), at(5, 14)).map { it.stop?.name })
        assertEquals(0, Plan.due(all, at(5, 14), at(5, 14, 1)).size)
        assertEquals(at(5, 9), Plan.nextAlarm(all, at(5, 8)))
    }

    @Test fun summaryReadsNaturally() {
        assertEquals("Nothing planned.", Plan.summary(emptyList(), clock))
        assertEquals("1 plan: 09:30, Louvre.", Plan.summary(listOf(stop("Louvre", 5, 9, 30)), clock))
        assertEquals("1 plan. Any time you like.", Plan.summary(listOf(stop("Walk", 5, null)), clock))
        assertEquals("3 plans. First is 09:30, Louvre. Last is 19:00, Septime. 1 can be any time.",
            Plan.summary(trip(stop("Septime", 5, 19), stop("Louvre", 5, 9, 30), stop("Walk", 5, null)).on(d1), clock))
        assertEquals("2 plans. One has a time: 09:30, Louvre.", Plan.summary(trip(stop("Louvre", 5, 9, 30), stop("Walk", 5, null)).on(d1), clock))
    }

    @Test fun waitingTimes() {
        assertEquals("in 40 min", Plan.until(at(5, 10), LocalDateTime.of(2027, 1, 5, 9, 20, 59)))
        assertEquals("now", Plan.until(at(5, 10), LocalDateTime.of(2027, 1, 5, 10, 0, 30)))
        assertEquals("started 5 min ago", Plan.until(at(5, 10), at(5, 10, 5)))
        assertEquals("in 2 h 5 min", Plan.until(at(5, 10), at(5, 7, 55)))
        assertEquals("in 9 h", Plan.until(at(5, 19), at(5, 10)))
        assertEquals("tomorrow", Plan.until(at(6, 10), at(5, 10)))
        assertEquals("in 3 h", Plan.until(at(6, 1), at(5, 22)))
        assertEquals("in 3 days", Plan.until(at(8, 10), at(5, 23)))
    }

    @Test fun dateRanges() {
        assertEquals("5 to 9 January", Plan.range(d1, d1.plusDays(4)))
        assertEquals("30 December to 3 January 2027", Plan.range(LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 3)))
        assertEquals("Starts tomorrow", Plan.status(trip(), d1.minusDays(1)))
        assertEquals("Day 5 of 5", Plan.status(trip(), d1.plusDays(4)))
        assertEquals("Finished", Plan.status(trip(), d1.plusDays(5)))
    }

    @Test fun readsPlacesSharedFromGoogleMaps() {
        val s = Shared.parse("Time Out Market\nAv. 24 de Julho 49, Lisboa\nhttps://maps.app.goo.gl/abc123", null)
        assertEquals("Time Out Market", s.name)
        assertEquals("Av. 24 de Julho 49, Lisboa", s.address)
        assertTrue(Shared.isMaps(s.link))
        assertEquals("Belém Tower", Shared.parse("https://maps.app.goo.gl/x", "Belém Tower").name)
        for (bad in listOf("https://evil.test/maps", "http://maps.app.goo.gl/x", "https://maps.app.goo.gl.evil.test/x", "https://google.com@evil.test/maps/x", "https://www.google.com/url?q=x"))
            assertFalse(bad, Shared.isMaps(bad))
        assertTrue(Shared.isMaps("https://www.google.com/maps/place/x"))
    }
}
