package com.orielly.family

import android.app.Application
import com.orielly.family.service.Notifs
import org.osmdroid.config.Configuration

class FamilyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName
        Notifs.createChannels(this)
    }
}
