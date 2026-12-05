package com.swipewipe.data.trash

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.swipewipe.R
import com.swipewipe.core.ui.util.formatBytes

class CleanupNotifications(private val context: Context) {
    @SuppressLint("MissingPermission") // canNotify performs the runtime API 33+ permission check.
    fun showExpiringSoon(count: Int, bytes: Long) {
        ensureChannel()
        if (!canNotify()) return
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Recycle Bin cleanup approaching")
            .setContentText("$count items (${formatBytes(bytes)}) are scheduled for permanent deletion within 36 hours.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$count items (${formatBytes(bytes)}) are scheduled for permanent deletion within 36 hours. Open SwipeWipe to restore anything you want to keep."))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(EXPIRY_NOTIFICATION_ID, notification)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Media cleanup", NotificationManager.IMPORTANCE_DEFAULT)
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun canNotify(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val CHANNEL_ID = "media_cleanup"
        const val EXPIRY_NOTIFICATION_ID = 4102
    }
}
