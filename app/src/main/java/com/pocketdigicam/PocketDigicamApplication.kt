package com.pocketdigicam

import android.app.Application
import com.pocketdigicam.diag.DiagLog

/** Application entry point. Installs the in-app log and crash capture before anything else runs. */
class PocketDigicamApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DiagLog.installCrashHandler(this)
    }
}
