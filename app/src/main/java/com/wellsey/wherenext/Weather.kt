package com.wellsey.wherenext

import android.content.Context
import org.json.JSONObject
import java.time.LocalDate

/** Each day's weather from Open-Meteo (no key needed), kept for a few hours so it still shows offline. */
object Weather {
    class Day(val code: Int, val high: Int, val low: Int, val rain: Int) {
        val words get() = when (code) {
            0 -> "Sunny"; 1 -> "Mostly sunny"; 2 -> "Partly cloudy"; 3 -> "Cloudy"
            45, 48 -> "Fog"; in 51..57 -> "Drizzle"; in 61..67, in 80..82 -> "Rain"
            in 71..77, 85, 86 -> "Snow"; in 95..99 -> "Thunderstorms"; else -> "Mixed"
        }
        val symbol get() = when (code) {
            0, 1 -> "☀️"; 2 -> "⛅"; 3 -> "☁️"; 45, 48 -> "🌫️"; in 51..67, in 80..82 -> "🌧️"
            in 71..77, 85, 86 -> "❄️"; in 95..99 -> "⛈️"; else -> "🌤️"
        }
        fun line(fahrenheit: Boolean): String {
            fun t(c: Int) = if (fahrenheit) "${(c * 9 / 5.0 + 32).toInt()}°" else "$c°"
            return "$symbol $words, ${t(high)} / ${t(low)}" + if (rain >= 20) ", $rain% chance of rain" else ""
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("weather", Context.MODE_PRIVATE)

    /** What's saved for this trip, by day. */
    fun saved(ctx: Context, t: Trip): Map<LocalDate, Day> = runCatching {
        val o = JSONObject(prefs(ctx).getString(t.id, null) ?: return emptyMap())
        val d = o.getJSONObject("daily")
        val days = d.getJSONArray("time")
        (0 until days.length()).associate { i ->
            LocalDate.parse(days.getString(i)) to Day(d.getJSONArray("weather_code").optInt(i, -1),
                Math.round(d.getJSONArray("temperature_2m_max").optDouble(i)).toInt(),
                Math.round(d.getJSONArray("temperature_2m_min").optDouble(i)).toInt(),
                d.getJSONArray("precipitation_probability_max").optInt(i, 0))
        }
    }.getOrDefault(emptyMap())

    /** Fetches the forecast if it's old, then calls [done] on the main thread if anything new came in. */
    fun update(ctx: Context, t: Trip, done: () -> Unit) {
        val (lat, lon) = t.base?.spot?.let { it.lat to it.lon } ?: t.centre() ?: return
        val today = LocalDate.now()
        // Forecasts only go 16 days ahead
        val from = maxOf(today, t.start)
        val to = minOf(t.end, today.plusDays(15))
        if (to.isBefore(from)) return
        val p = prefs(ctx)
        val stamp = "$lat,$lon,$from,$to"
        if (p.getString(t.id + ".at", null) == stamp && System.currentTimeMillis() - p.getLong(t.id + ".when", 0) < 3 * 3_600_000) return
        Thread {
            runCatching {
                val s = Places.get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto" +
                    "&start_date=$from&end_date=$to")
                JSONObject(s).getJSONObject("daily")
                p.edit().putString(t.id, s).putString(t.id + ".at", stamp).putLong(t.id + ".when", System.currentTimeMillis()).apply()
                android.os.Handler(android.os.Looper.getMainLooper()).post(done)
            }
        }.start()
    }
}
