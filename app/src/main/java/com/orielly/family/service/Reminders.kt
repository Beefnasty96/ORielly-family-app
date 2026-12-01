package com.orielly.family.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.orielly.family.data.CalEvent
import com.orielly.family.util.Fmt
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The reminder choices offered when adding an event. Stored on the event as their keys. */
enum class ReminderOption(val key: String, val label: String, val phrase: String) {
    MONTH("1m", "1 month before", "in 1 month"),
    WEEK("1w", "1 week before", "in 1 week"),
    DAY("1d", "1 day before", "tomorrow");

    fun subtractFrom(t: LocalDateTime): LocalDateTime = when (this) {
        MONTH -> t.minusMonths(1)
        WEEK -> t.minusWeeks(1)
        DAY -> t.minusDays(1)
    }

    companion object {
        fun fromKey(k: String) = entries.firstOrNull { it.key == k }
    }
}

/**
 * Keeps this phone's alarms in step with the shared calendar. Called whenever the
 * event list changes (in the app and in the background service), and after a reboot.
 */
object Reminders {
    /** Time used for reminders of all-day events. */
    private val ALL_DAY_TIME: LocalTime = LocalTime.of(9, 0)
    private const val PREFS = "reminders"
    private const val KEY = "scheduled"
    private const val ACTION = "com.orielly.family.REMINDER"

    private data class Alarm(val id: String, val at: Long, val title: String, val text: String) {
        fun toJson() = JSONObject().put("id", id).put("at", at).put("title", title).put("text", text)
    }

    fun sync(ctx: Context, events: List<CalEvent>) {
        val now = System.currentTimeMillis()
        val wanted = events.flatMap { alarmsFor(it) }.filter { it.at > now }.associateBy { it.id }
        val previous = load(ctx).associateBy { it.id }

        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        (previous.keys - wanted.keys).forEach { id -> cancel(ctx, am, id) }
        wanted.values.forEach { a ->
            if (previous[a.id] != a) schedule(ctx, am, a)
        }
        save(ctx, wanted.values.toList())
    }

    /** After a reboot alarms are gone; put back the ones we saved. */
    fun restore(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val keep = load(ctx).filter { it.at > now }
        keep.forEach { schedule(ctx, am, it) }
        save(ctx, keep)
    }

    fun cancelAll(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        load(ctx).forEach { cancel(ctx, am, it.id) }
        save(ctx, emptyList())
    }

    private fun alarmsFor(e: CalEvent): List<Alarm> {
        val date = runCatching { LocalDate.parse(e.date) }.getOrNull() ?: return emptyList()
        val time = e.time?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        val eventAt = LocalDateTime.of(date, time ?: ALL_DAY_TIME)
        val whenText = Fmt.day(date) + (time?.let { " at ${Fmt.time(it)}" } ?: "")
        return e.reminders.mapNotNull { ReminderOption.fromKey(it) }.map { opt ->
            Alarm(
                id = "${e.id}:${opt.key}",
                at = opt.subtractFrom(eventAt).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                title = "${e.title} ${opt.phrase}",
                text = whenText,
            )
        }
    }

    private fun intent(ctx: Context, id: String) = Intent(ctx, ReminderReceiver::class.java)
        .setAction(ACTION)
        .setData(Uri.parse("reminder://alarm/" + Uri.encode(id)))

    private fun schedule(ctx: Context, am: AlarmManager, a: Alarm) {
        val pi = PendingIntent.getBroadcast(
            ctx, 0,
            intent(ctx, a.id).putExtra("title", a.title).putExtra("text", a.text),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val exactOk = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (exactOk) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, a.at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, a.at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, a.at, pi)
        }
    }

    private fun cancel(ctx: Context, am: AlarmManager, id: String) {
        val pi = PendingIntent.getBroadcast(
            ctx, 0, intent(ctx, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        ) ?: return
        am.cancel(pi)
        pi.cancel()
    }

    private fun load(ctx: Context): List<Alarm> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Alarm(o.getString("id"), o.getLong("at"), o.getString("title"), o.getString("text"))
            }
        }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, alarms: List<Alarm>) {
        val arr = JSONArray().apply { alarms.forEach { put(it.toJson()) } }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Notifs.reminder(
            context,
            intent.data?.toString()?.hashCode() ?: 0,
            intent.getStringExtra("title") ?: "Reminder",
            intent.getStringExtra("text") ?: ""
        )
    }
}
