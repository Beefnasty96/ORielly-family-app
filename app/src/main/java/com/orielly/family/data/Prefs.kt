package com.orielly.family.data

import android.content.Context

/** Small on-device settings the background service also needs. */
object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("family", Context.MODE_PRIVATE)

    fun familyId(ctx: Context): String? = p(ctx).getString("fid", null)
    fun setFamilyId(ctx: Context, v: String?) = p(ctx).edit().putString("fid", v).apply()

    fun sharing(ctx: Context): Boolean = p(ctx).getBoolean("sharing", false)
    fun setSharing(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("sharing", v).apply()

    fun lastSeenChat(ctx: Context): Long = p(ctx).getLong("seen", 0L)
    fun setLastSeenChat(ctx: Context, v: Long) = p(ctx).edit().putLong("seen", v).apply()

    fun clear(ctx: Context) = p(ctx).edit().clear().apply()
}

/** Whether the app is on screen, and which tab, so we don't notify for messages you're already reading. */
object AppState {
    @Volatile var foreground = false
    @Volatile var chatVisible = false
    @Volatile var gamesVisible = false
}
