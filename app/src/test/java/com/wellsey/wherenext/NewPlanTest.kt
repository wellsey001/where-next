package com.wellsey.wherenext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class NewPlanTest {
    // Fri 1 Jan 2027 to Tue 5 Jan
    private val d1 = LocalDate.of(2027, 1, 1)
    private val trip = Trip("t", "Paris", d1, d1.plusDays(4))
    private fun q(s: String, today: LocalDate = d1) = QuickAdd.read(s, trip, today)

    @Test fun quickAddReadsTimesAndDays() {
        assertEquals(Quick("Louvre", d1.plusDays(1), LocalTime.of(10, 0)), q("Louvre 10am tomorrow"))
        assertEquals(Quick("Dinner", d1.plusDays(3), LocalTime.of(19, 30)), q("dinner at 7:30pm on Monday"))
        assertEquals(Quick("Dinner", null, LocalTime.of(19, 0)), q("dinner at 7"))
        assertEquals(Quick("Sagrada Familia", d1.plusDays(2), LocalTime.of(14, 30)), q("Sagrada Familia day 3 14:30"))
        assertEquals(Quick("Eiffel Tower", d1.plusDays(4), LocalTime.NOON), q("Eiffel Tower at noon on the 5th"))
        assertEquals(Quick("Musée d'Orsay", LocalDate.of(2027, 1, 4), null), q("Musée d'Orsay 4 Jan"))
        assertEquals(Quick("Show", d1, LocalTime.of(19, 0)), q("show tonight"))
        assertEquals(Quick("Sun Inn", null, LocalTime.of(13, 0)), q("Sun Inn 1pm"))
        assertEquals(Quick("Pier 39", d1.plusDays(1), null), q("Pier 39 on Saturday"))
        assertEquals(Quick("Market", d1.plusDays(1), LocalTime.of(9, 15)), q("Market sat 9.15am"))
        assertEquals(Quick("Brunch", d1.plusDays(2), LocalTime.of(11, 0)), q("brunch, Sunday 11am"))
    }

    @Test fun quickAddLooksForDaysInsideTheTrip() {
        // Before the trip, Monday means the trip's Monday
        assertEquals(LocalDate.of(2027, 1, 4), q("Tour on Monday", LocalDate.of(2026, 12, 26)).date)
    }

    private val louvre = Stop("a", d1, LocalTime.of(10, 0), "Louvre", "Rue de Rivoli", 48.8606, 2.3376)
    private val tower = Stop("b", d1, LocalTime.of(11, 0), "Eiffel Tower", "Champ de Mars", 48.8584, 2.2945)
    private val hotel = Base("Hôtel Lutetia", "45 Bd Raspail", 48.8510, 2.3270)

    @Test fun travelComesFromThePlanBeforeOrTheHotel() {
        val t = trip.copy(stops = listOf(louvre, tower), base = hotel)
        assertEquals("Hôtel Lutetia", Plan.from(t, louvre)!!.name)
        assertEquals("Louvre", Plan.from(t, tower)!!.name)
        val walk = Plan.travel(t, tower)!!
        assertTrue(walk.rough)
        assertTrue("${walk.minutes}", walk.minutes in 35..55)
        // A real route, once worked out, is used while it's still the same route
        val real = tower.copy(travel = Travel(walk.key, 42, false))
        assertEquals(42, Plan.travel(t.copy(stops = listOf(louvre, real)), real)!!.minutes)
        assertTrue(Plan.travel(t.copy(stops = listOf(louvre, real), mode = Mode.DRIVE), real)!!.rough)
        assertNull(Plan.travel(trip.copy(stops = listOf(louvre)), louvre))
    }

    @Test fun tooTightWhenThereIsNoTimeToGetThere() {
        val t = trip.copy(stops = listOf(louvre, tower.copy(time = LocalTime.of(10, 30))))
        val tight = Plan.tight(t, t.stops[1])!!
        assertEquals(30, tight.gap)
        assertTrue(tight.late)
        assertNull(Plan.tight(trip.copy(stops = listOf(louvre, tower.copy(time = LocalTime.of(13, 0)))), tower.copy(time = LocalTime.of(13, 0))))
    }

    @Test fun leaveNowAlertsAndPackingReminder() {
        val t = trip.copy(stops = listOf(louvre, tower), base = hotel, packing = listOf(Pack("1", "Passport")))
        val all = Plan.reminders(listOf(t), null, 60, leave = true, pack = LocalTime.of(19, 0))
        val leave = all.filter { it.why == Why.LEAVE }
        assertEquals(2, leave.size)
        val tr = Plan.travel(t, tower)!!.minutes
        assertEquals(LocalDateTime.of(2027, 1, 1, 11, 0).minusMinutes(tr + 5L), leave.first { it.stop!!.id == "b" }.at)
        assertEquals(LocalDateTime.of(2026, 12, 31, 19, 0), all.single { it.why == Why.PACK }.at)
        assertNull(Plan.reminders(listOf(t.copy(packing = listOf(Pack("1", "Passport", true)))), null, 60, pack = LocalTime.of(19, 0))
            .firstOrNull { it.why == Why.PACK })
        // Without the leave option nothing changes
        assertEquals(2, Plan.reminders(listOf(t), null, 60).size)
    }

    @Test fun shareText() {
        val t = trip.copy(stops = listOf(louvre, tower), base = hotel)
        val text = Plan.dayText(t, d1) { it.toString() }
        assertTrue(text, text.startsWith("Paris, Friday 1 January (day 1 of 5)\n10:00  Louvre"))
        assertNotNull(Plan.tripText(t) { it.toString() }.lines().firstOrNull { it == "Staying at Hôtel Lutetia, 45 Bd Raspail" })
    }
}

class IdeasTest {
    @Test fun ideaBecomesAPlanAndShowsWhereItIs() {
        val d = java.time.LocalDate.of(2027, 1, 1)
        val idea = Idea("i1", "Musée d'Orsay", "1 Rue de la Légion d'Honneur", 48.86, 2.326, "g1", null, "musee-orsay.fr", "Go on Thursday evening")
        var t = Trip("t", "Paris", d, d.plusDays(3), ideas = listOf(idea))
        assertTrue(t.planned(idea).isEmpty())
        val s = idea.toStop("s1", d.plusDays(2))
        assertEquals("musee-orsay.fr", s.website)
        assertEquals("Go on Thursday evening", s.notes)
        assertEquals(null, s.time)
        assertEquals("i1", s.idea)
        t = t.copy(stops = listOf(s))
        assertEquals(listOf(d.plusDays(2)), t.planned(idea))
        // Delete the plan and the idea is free again
        assertTrue(t.copy(stops = emptyList()).planned(idea).isEmpty())
    }
}
