package com.nhavo.govia.android.nav

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.nhavo.govia.android.MainActivity
import com.nhavo.govia.android.L

/** The ongoing "navigating" notification (also the foreground-service notification) and turn updates. */
object NavNotifications {
    const val ID = 1001
    private const val CHANNEL = "govia-nav"

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val m = context.getSystemService(NotificationManager::class.java)
        if (m.getNotificationChannel(CHANNEL) != null) return
        m.createNotificationChannel(
            NotificationChannel(CHANNEL, L("Dẫn đường", "Navigation"), NotificationManager.IMPORTANCE_LOW),
        )
    }

    fun build(context: Context, title: String, text: String): Notification {
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(open)
            .build()
    }

    /** Replaces the ongoing notification text. Silently does nothing without the notification permission. */
    fun update(context: Context, title: String, text: String) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        runCatching { manager.notify(ID, build(context, title, text)) }
    }

    fun cancel(context: Context) = NotificationManagerCompat.from(context).cancel(ID)
}
