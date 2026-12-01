package com.orielly.family.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.orielly.family.data.Prefs
import com.orielly.family.util.Perms
import com.orielly.family.util.Sharing

/** Restores event alarms and location sharing after the phone reboots or the app updates. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.restore(context)
        if (Prefs.sharing(context) && Perms.fine(context) && Perms.background(context)) {
            Sharing.start(context)
        }
    }
}
