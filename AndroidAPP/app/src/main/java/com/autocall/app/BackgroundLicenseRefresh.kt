package com.autocall.app

import android.content.Context
import android.os.Handler
import android.os.Looper

/** Refresh while the accessibility service is active; never extend offline grace on failure. */
internal class BackgroundLicenseRefresh(context: Context) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private val task = object : Runnable {
        override fun run() {
            if (!running) return
            LicenseAccess.check(appContext) { }
            handler.postDelayed(this, REFRESH_INTERVAL_MILLIS)
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.post(task)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(task)
    }

    private companion object {
        const val REFRESH_INTERVAL_MILLIS = 30 * 60 * 1000L
    }
}
