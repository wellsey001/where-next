package com.wellsey.wherenext

import android.content.Context
import java.time.ZoneId

/** What this app adds to its link with Knock-Off. Suite.java checks who's asking. */
object SuiteHooks : SuiteBase() {
    override fun searches() = true

    override fun search(ctx: Context, text: String): List<Suite.Hit> = Store.trips(ctx).flatMap { t ->
        t.stops.filter { s -> listOf(s.name, s.address, s.notes).any { it.contains(text, ignoreCase = true) } }.map { t to it }
    }.sortedByDescending { it.second.date }.take(20).map { (t, s) ->
        val at = (s.at ?: s.date.atStartOfDay()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        Suite.Hit(s.name, t.name, at, MainActivity.show(ctx, t.id, s.date))
    }
}
