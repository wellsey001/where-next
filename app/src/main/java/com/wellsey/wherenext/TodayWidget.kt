package com.wellsey.wherenext

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.ZoneId

/** Home screen widget: today's plans, each with a button for directions. Before a trip, its first day. */
class TodayWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = refresh(ctx)

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, options: Bundle) = refresh(ctx)

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == MIDNIGHT) refresh(ctx)
    }

    companion object {
        private const val MIDNIGHT = "com.wellsey.wherenext.MIDNIGHT"
        private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, TodayWidget::class.java))
            if (ids.isEmpty()) return
            for (id in ids) mgr.updateAppWidget(id, draw(ctx, mgr.getAppWidgetOptions(id)))
            val midnight = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 5_000
            ctx.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, midnight, PendingIntent.getBroadcast(
                ctx, 0, Intent(ctx, TodayWidget::class.java).setAction(MIDNIGHT), FLAGS))
        }

        private fun draw(ctx: Context, opts: Bundle): RemoteViews {
            val today = LocalDate.now()
            val v = RemoteViews(ctx.packageName, R.layout.widget_today)
            v.removeAllViews(R.id.w_rows)
            val trip = Plan.current(Store.trips(ctx), today, Prefs(ctx).lastTrip)?.takeIf { !it.end.isBefore(today) }
            val day = if (trip == null || today in trip) today else trip.start
            v.setTextViewText(R.id.w_trip, trip?.let { "${it.name} · ${Plan.status(it, today)}" } ?: "Where Next?")
            v.setTextViewText(R.id.w_date, day.format(Plan.LONG))
            val open = PendingIntent.getActivity(ctx, 1, MainActivity.show(ctx, trip?.id, day), FLAGS)
            v.setOnClickPendingIntent(android.R.id.background, open)
            // What's left to do: about 48dp a row under a 60dp heading
            val left = trip?.on(day).orEmpty().filter { !it.done }
            val h = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).takeIf { it > 0 } ?: 180
            val room = ((h - 76) / 48).coerceIn(1, 10)
            val shown = left.take(if (left.size > room) (room - 1).coerceAtLeast(1) else room)
            for (s in shown) {
                val r = RemoteViews(ctx.packageName, R.layout.widget_row)
                r.setTextViewText(R.id.w_time, s.time?.let { clock(ctx, it) } ?: "Any")
                r.setTextViewText(R.id.w_name, s.name)
                r.setTextViewText(R.id.w_address, s.address)
                r.setViewVisibility(R.id.w_address, if (s.address.isBlank()) View.GONE else View.VISIBLE)
                r.setContentDescription(R.id.w_go, "Directions to ${s.name}")
                r.setOnClickPendingIntent(R.id.w_go, PendingIntent.getActivity(ctx, s.id.hashCode(), Places.directions(ctx, s), FLAGS))
                r.setOnClickPendingIntent(R.id.w_row, open)
                v.addView(R.id.w_rows, r)
            }
            val say = when {
                trip == null -> "No trips coming up. Tap to plan one."
                trip.on(day).isEmpty() -> "Nothing planned. Tap to add something."
                left.isEmpty() -> "All done for today."
                left.size > shown.size -> "and ${left.size - shown.size} more"
                else -> null
            }
            v.setTextViewText(R.id.w_note, say ?: "")
            v.setViewVisibility(R.id.w_note, if (say == null) View.GONE else View.VISIBLE)
            return v
        }
    }
}
