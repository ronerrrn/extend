package io.extend.android

import android.app.Application
import io.extend.android.core.storage.LocalDiagnosticLog

class ExtendApplication : Application() {
    lateinit var diagnosticLog: LocalDiagnosticLog
        private set

    override fun onCreate() {
        super.onCreate()
        diagnosticLog = LocalDiagnosticLog(this)
        diagnosticLog.recordStartup(BuildConfig.VERSION_NAME)

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { diagnosticLog.recordUncaughtException(thread.name, throwable) }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }
}
