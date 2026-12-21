package com.vsmobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** Menjaga proses terminal tetap hidup di background (notifikasi + wake lock). */
class ProotService : Service() {
    private var wl: PowerManager.WakeLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("run", "Terminal", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "run")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("VS Mobile")
            .setContentText("Terminal aktif")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
        applyWakeLock()
        return START_NOT_STICKY
    }

    private fun applyWakeLock() {
        val want = getSharedPreferences("vs", MODE_PRIVATE).getBoolean("wakelock", true)
        if (want && wl == null) {
            wl = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vsmobile:run")
                .apply { setReferenceCounted(false); acquire() }
        } else if (!want) {
            wl?.let { if (it.isHeld) it.release() }
            wl = null
        }
    }

    override fun onDestroy() {
        wl?.let { if (it.isHeld) it.release() }
        wl = null
        super.onDestroy()
    }
}
