package com.vsmobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager

/** Menjaga proses terminal tetap hidup di background (notifikasi + wake lock + Wi-Fi lock). */
class TermService : Service() {
    companion object {
        const val ACTION_QUIT = "com.vsmobile.QUIT"
    }

    private var wl: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == ACTION_QUIT) { quitProcess(); return START_NOT_STICKY }

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("run", "Terminal", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val quit = PendingIntent.getService(
            this, 1, Intent(this, TermService::class.java).setAction(ACTION_QUIT), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "run")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("ManzShell")
            .setContentText("Terminal aktif")
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Keluar", quit
                ).build()
            )
            .setOngoing(true)
            .build()
        startForeground(1, n)
        applyLocks()
        keepSshAlive()
        return START_NOT_STICKY
    }

    /** Kirim sinyal tiap 5 detik supaya koneksi SSH yang diam tidak diputus jaringan. */
    private fun keepSshAlive() {
        try {
            val f = java.io.File(Termux.HOME, ".ssh/config")
            f.parentFile?.mkdirs()
            // ganti blok lama buatan app (mis. 30 detik) dengan yang 5 detik
            val block = Regex("\\n?Host \\*\\n\\s*ServerAliveInterval \\d+\\n\\s*ServerAliveCountMax \\d+\\n")
            val rest = if (f.exists()) f.readText().replace(block, "") else ""
            // kalau kamu menulis pengaturan ServerAlive sendiri, itu tidak diubah
            f.writeText(if (rest.contains("ServerAliveInterval")) rest
                else rest + "\nHost *\n    ServerAliveInterval 5\n    ServerAliveCountMax 60\n")
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun applyLocks() {
        val want = getSharedPreferences("vs", MODE_PRIVATE).getBoolean("wakelock", true)
        if (!want) { releaseLocks(); return }
        if (wl == null) {
            wl = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "manzshell:run")
                .apply { setReferenceCounted(false); acquire() }
        }
        if (wifi == null) {
            try {
                wifi = applicationContext.getSystemService(WifiManager::class.java)
                    .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "manzshell:wifi")
                    .apply { setReferenceCounted(false); acquire() }
            } catch (_: Exception) {}
        }
    }

    private fun releaseLocks() {
        wl?.let { if (it.isHeld) it.release() }
        wl = null
        wifi?.let { if (it.isHeld) it.release() }
        wifi = null
    }

    /** Keluar total: matikan semua terminal, lepas lock, lalu hentikan proses app. */
    private fun quitProcess() {
        TermStore.killAll()
        releaseLocks()
        stopForeground(true)
        stopSelf()
        Thread {
            try { Thread.sleep(400) } catch (_: InterruptedException) {}
            ProcKill.others()
            android.os.Process.killProcess(android.os.Process.myPid())
        }.start()
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }
}
