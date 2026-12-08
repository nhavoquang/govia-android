package com.nhavo.govia.android.nav

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.nhavo.govia.android.L

/**
 * Foreground service that keeps the process (GPS, voice) alive while navigating with the screen off.
 * All the work happens in [NavEngine]; this only owns the notification.
 */
class NavService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = NavNotifications.build(this, L("GoVia đang dẫn đường", "GoVia is navigating"), "")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NavNotifications.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NavNotifications.ID, n)
        }
        return START_NOT_STICKY
    }
}
