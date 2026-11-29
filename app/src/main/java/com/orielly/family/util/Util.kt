package com.orielly.family.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.orielly.family.data.Prefs
import com.orielly.family.data.Repo
import com.orielly.family.service.LocationService
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

object Perms {
    private fun granted(ctx: Context, p: String) =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun fine(ctx: Context) = granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
    fun background(ctx: Context) =
        Build.VERSION.SDK_INT < 29 || granted(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    fun notifications(ctx: Context) =
        Build.VERSION.SDK_INT < 33 || granted(ctx, Manifest.permission.POST_NOTIFICATIONS)

    fun ignoringBatteryOptimizations(ctx: Context): Boolean {
        val pm = ctx.getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }
}

object Sharing {
    fun start(ctx: Context) {
        Prefs.setSharing(ctx, true)
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, LocationService::class.java))
        } catch (e: Exception) {
            // Android can refuse when started from the background; the app retries when opened.
        }
    }

    fun stop(ctx: Context, fid: String?, uid: String?) {
        Prefs.setSharing(ctx, false)
        ctx.stopService(Intent(ctx, LocationService::class.java))
        if (fid != null && uid != null) Repo.setNotSharing(fid, uid)
    }
}

object Intents {
    fun directions(ctx: Context, lat: Double, lng: Double) {
        val uri = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lng")
        ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun shareText(ctx: Context, text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun batteryOptimization(ctx: Context) {
        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
        try {
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun appSettings(ctx: Context) {
        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

object Fmt {
    private val day = DateTimeFormatter.ofPattern("EEE, MMM d")
    private val longDay = DateTimeFormatter.ofPattern("EEEE, MMMM d")
    private val time = DateTimeFormatter.ofPattern("h:mm a")

    fun day(d: LocalDate): String = day.format(d)
    fun longDay(d: LocalDate): String = longDay.format(d)
    fun time(t: LocalTime): String = time.format(t)
    fun time(s: String?): String? = s?.let { runCatching { time(LocalTime.parse(it)) }.getOrNull() }
}
