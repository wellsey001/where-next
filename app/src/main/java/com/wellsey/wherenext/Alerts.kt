package com.wellsey.wherenext

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** "09:30" or "9:30 am", whichever the phone uses. */
fun clock(ctx: Context, t: LocalTime): String =
    t.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm a"))

/**
 * The morning summary and the alert before each plan. One alarm is set at a time, for whichever is next.
 * When it goes off, everything due is shown and the alarm moves on.
 */
class Alerts : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            SNOOZE -> {
                val id = intent.getStringExtra("stop") ?: return
                ctx.getSystemService(NotificationManager::class.java).cancel(id, 1)
                setAlarm(ctx, System.currentTimeMillis() + 10 * 60_000, pending(ctx, AGAIN, id))
            }
            AGAIN -> {
                val id = intent.getStringExtra("stop") ?: return
                for (t in Store.trips(ctx)) t.stops.firstOrNull { it.id == id && !it.done && it.time != null }?.let { plan(ctx, t, it) }
            }
            // The alarm itself, a restart, an update, or the clock changing
            else -> check(ctx)
        }
    }

    companion object {
        private const val TICK = "com.wellsey.wherenext.TICK"
        private const val SNOOZE = "com.wellsey.wherenext.SNOOZE"
        private const val AGAIN = "com.wellsey.wherenext.AGAIN"
        private const val PLANS = "plans"
        private const val MORNING = "morning"
        private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        private fun all(ctx: Context): List<Due> {
            val p = Prefs(ctx)
            return Plan.reminders(Store.trips(ctx), if (p.summaryOn) p.summaryTime else null, p.alert, p.leaveOn,
                if (p.packOn) java.time.LocalTime.of(19, 0) else null)
        }

        /** Shows what's due and sets the next alarm. */
        fun check(ctx: Context) {
            val now = LocalDateTime.now()
            val last = Instant.ofEpochMilli(Prefs(ctx).lastCheck).atZone(ZoneId.systemDefault()).toLocalDateTime()
            for (d in Plan.due(all(ctx), last, now)) when (d.why) {
                Why.SUMMARY -> morning(ctx, d.trip)
                Why.PACK -> pack(ctx, d.trip)
                Why.LEAVE -> leave(ctx, d.trip, d.stop!!)
                Why.PLAN -> plan(ctx, d.trip, d.stop!!)
            }
            sync(ctx)
            TodayWidget.refresh(ctx)
        }

        /** Sets the next alarm after something changes, without showing anything. */
        fun sync(ctx: Context) {
            Prefs(ctx).lastCheck = System.currentTimeMillis()
            val pi = pending(ctx, TICK, null)
            val next = Plan.nextAlarm(all(ctx), LocalDateTime.now())
            if (next == null) ctx.getSystemService(AlarmManager::class.java).cancel(pi)
            else setAlarm(ctx, next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pi)
        }

        private fun setAlarm(ctx: Context, at: Long, pi: PendingIntent) {
            val am = ctx.getSystemService(AlarmManager::class.java)
            if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }

        private fun pending(ctx: Context, action: String, stop: String?): PendingIntent = PendingIntent.getBroadcast(
            ctx, stop.hashCode(), Intent(ctx, Alerts::class.java).setAction(action).putExtra("stop", stop), FLAGS)

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(PLANS, "Before each plan", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
            nm.createNotificationChannel(NotificationChannel(MORNING, "Morning summary", NotificationManager.IMPORTANCE_DEFAULT))
        }

        private fun builder(ctx: Context, channel: String, trip: Trip, day: LocalDate, code: Int) = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(0xFF00703C.toInt())
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(ctx, code, MainActivity.show(ctx, trip.id, day), FLAGS))

        private fun directions(ctx: Context, s: Stop) = Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Directions",
            PendingIntent.getActivity(ctx, s.id.hashCode(), Places.directions(ctx, s), FLAGS)).build()

        private fun plan(ctx: Context, trip: Trip, s: Stop) {
            channels(ctx)
            val n = builder(ctx, PLANS, trip, s.date, s.id.hashCode())
                .setContentTitle("${s.name}, ${clock(ctx, s.time!!)}")
                .setContentText(listOf(Plan.until(s.at!!, LocalDateTime.now()).replaceFirstChar { it.uppercase() }, s.address)
                    .filter { it.isNotBlank() }.joinToString(" · "))
                .setCategory(Notification.CATEGORY_EVENT)
                .addAction(directions(ctx, s))
                .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Remind me in 10 min", pending(ctx, SNOOZE, s.id)).build())
            val more = listOf(s.address, s.notes).filter { it.isNotBlank() }
            if (s.notes.isNotBlank()) n.setStyle(Notification.BigTextStyle().bigText(
                (listOf(Plan.until(s.at!!, LocalDateTime.now()).replaceFirstChar { it.uppercase() }) + more).joinToString("\n")))
            ctx.getSystemService(NotificationManager::class.java).notify(s.id, 1, n.build())
        }

        private fun leave(ctx: Context, trip: Trip, s: Stop) {
            channels(ctx)
            val tr = Plan.travel(trip, s) ?: return
            val from = Plan.from(trip, s)
            val n = builder(ctx, PLANS, trip, s.date, s.id.hashCode())
                .setContentTitle("Time to leave for ${s.name}")
                .setContentText("${Plan.journey(tr, trip.mode).replaceFirstChar { it.uppercase() }}" +
                    (from?.let { " from ${it.name}" } ?: "") + ". Starts at ${clock(ctx, s.time!!)}.")
                .setCategory(Notification.CATEGORY_EVENT)
                .addAction(directions(ctx, s))
            if (s.ref.isNotBlank()) n.setSubText("Booking ${s.ref}")
            ctx.getSystemService(NotificationManager::class.java).notify(s.id, 1, n.build())
        }

        private fun pack(ctx: Context, trip: Trip) {
            channels(ctx)
            val left = trip.packing.filter { !it.done }
            if (left.isEmpty()) return
            val style = Notification.InboxStyle()
            for (p in left.take(6)) style.addLine(p.text)
            if (left.size > 6) style.setSummaryText("and ${left.size - 6} more")
            val n = Notification.Builder(ctx, MORNING)
                .setSmallIcon(R.drawable.ic_notify).setColor(0xFF00703C.toInt()).setAutoCancel(true)
                .setContentTitle("Packing for ${trip.name}")
                .setContentText(if (left.size == 1) "1 thing still to pack: ${left[0].text}" else "${left.size} things still to pack")
                .setStyle(style)
                .setContentIntent(PendingIntent.getActivity(ctx, trip.id.hashCode() + 7,
                    Intent(ctx, PackingActivity::class.java).putExtra("trip", trip.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS))
            ctx.getSystemService(NotificationManager::class.java).notify(trip.id, 3, n.build())
        }

        private fun morning(ctx: Context, trip: Trip) {
            channels(ctx)
            val today = LocalDate.now()
            val stops = trip.on(today)
            val style = Notification.InboxStyle()
            for (s in stops.take(6)) style.addLine((s.time?.let { clock(ctx, it) } ?: "Any time") + "  " + s.name)
            if (stops.size > 6) style.setSummaryText("and ${stops.size - 6} more")
            val n = builder(ctx, MORNING, trip, today, trip.id.hashCode())
                .setContentTitle("${trip.name}, day ${trip.dayNumber(today)} of ${trip.length}")
                .setContentText(Plan.summary(stops) { clock(ctx, it) })
            if (stops.isNotEmpty()) n.setStyle(style)
            stops.firstOrNull { it.time != null && !it.done }?.let { n.addAction(directions(ctx, it)) }
            ctx.getSystemService(NotificationManager::class.java).notify(trip.id, 2, n.build())
        }
    }
}
