package com.forgegrid.cliptag

import android.app.Application
import com.forgegrid.cliptag.data.CrashLogManager

class ClipTagApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLogManager.install(this)
    }
}
