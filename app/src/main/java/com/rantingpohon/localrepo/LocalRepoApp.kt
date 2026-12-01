package com.rantingpohon.localrepo

import android.app.Application
import com.rantingpohon.localrepo.util.AppLogger

class LocalRepoApp : Application() {

    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
        installGlobalCrashHandler()
    }

    private fun installGlobalCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                AppLogger.logCrash(thread.name, throwable)
            } finally {
                defaultHandler?.uncaughtException(thread, throwable)
            }
        }
    }
}
