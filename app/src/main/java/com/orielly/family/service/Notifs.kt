package com.orielly.family.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.orielly.family.MainActivity
import com.orielly.family.R
import com.orielly.family.util.Perms

object Notifs {
    const val CH_SHARING = "sharing"
    const val CH_MESSAGES = "messages"
    const val CH_CALENDAR = "calendar"
    const val CH_REMINDERS = "reminders"
    const val CH_GAMES = "games"
    const val GAME_ID = 3
    const val ONGOING_ID = 1
    const val MESSAGE_ID = 2

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_SHARING, "Location sharing", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while your location is being shared"
                    setShowBadge(false)
                },
                NotificationChannel(CH_MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CH_CALENDAR, "Calendar", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When something new is added to the shared calendar"
                },
                NotificationChannel(CH_GAMES, "Games", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "When it's your turn"
                },
                NotificationChannel(CH_REMINDERS, "Event reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Alarms you set on calendar events"
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
                },
            )
        )
    }

    fun game(ctx: Context, title: String, text: String, game: String) =
        post(ctx, GAME_ID + game.hashCode() % 1000, CH_GAMES, title, text, "games:$game", NotificationCompat.CATEGORY_SOCIAL)

    fun reminder(ctx: Context, id: Int, title: String, text: String) =
        post(ctx, id, CH_REMINDERS, title, text, "calendar", NotificationCompat.CATEGORY_REMINDER)

    private fun openApp(ctx: Context, tab: String): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("tab", tab)
        return PendingIntent.getActivity(
            ctx, tab.hashCode(), i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    fun ongoing(ctx: Context): Notification =
        NotificationCompat.Builder(ctx, CH_SHARING)
            .setSmallIcon(R.drawable.ic_stat_family)
            .setContentTitle("Sharing your location")
            .setContentText("Your family can see where you are")
            .setOngoing(true)
            .setContentIntent(openApp(ctx, "map"))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    fun message(ctx: Context, from: String, text: String) =
        post(ctx, MESSAGE_ID, CH_MESSAGES, from, text, "chat", NotificationCompat.CATEGORY_MESSAGE)

    fun calendar(ctx: Context, title: String, text: String) =
        post(ctx, (System.currentTimeMillis() % 100000).toInt() + 100, CH_CALENDAR, title, text, "calendar", NotificationCompat.CATEGORY_EVENT)

    private fun post(ctx: Context, id: Int, channel: String, title: String, text: String, tab: String, category: String) {
        if (!Perms.notifications(ctx)) return
        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_family)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(category)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx, tab))
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (e: SecurityException) {
            // notification permission was revoked
        }
    }
}
