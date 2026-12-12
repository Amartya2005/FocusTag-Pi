package com.focustag.dpc.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.focustag.dpc.FocusTagApp
import com.focustag.dpc.R
import com.focustag.dpc.ui.MainActivity

/**
 * Foreground service hosting the Pi command channel when the Accessibility
 * service is not the host (Device Owner mode). Uses the specialUse FGS type
 * declared in the manifest (PRD 11.3, 11.6).
 */
class ConnectionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
        (application as FocusTagApp).channel.acquire(HOST)
        return START_STICKY
    }

    override fun onDestroy() {
        (application as FocusTagApp).channel.release(HOST)
        super.onDestroy()
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, FocusTagApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_focustag)
            .setContentTitle("FocusTag is connected")
            .setContentText("Room app policies update when you tap your card.")
            .setOngoing(true)
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private companion object {
        const val HOST = "foreground_service"
        const val NOTIFICATION_ID = 42
    }
}
