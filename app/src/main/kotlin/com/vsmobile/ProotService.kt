package com.vsmobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

class ProotService : Service() {

    companion object {
        @Volatile var proc: Process? = null
        fun isAlive() = proc?.isAlive == true
        fun logFile(ctx: Context) = File(ctx.filesDir, "server.log")

        /** Matikan proot + code-server dan tunggu sampai benar-benar berhenti. */
        fun shutdown() {
            val p = proc
            proc = null
            if (p != null) {
                p.destroy()
                try { if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly() } catch (_: Exception) {}
            }
        }

        /** Bunuh semua proses lain milik app ini (sisa anak proot/node). */
        fun killOthers() {
            val me = android.os.Process.myPid()
            val uid = android.os.Process.myUid()
            File("/proc").listFiles()?.forEach { f ->
                val pid = f.name.toIntOrNull() ?: return@forEach
                if (pid == me) return@forEach
                try {
                    if (android.system.Os.stat(f.path).st_uid == uid) android.os.Process.killProcess(pid)
                } catch (_: Exception) {}
            }
        }

        fun password(ctx: Context): String {
            val sp = ctx.getSharedPreferences("vs", Context.MODE_PRIVATE)
            sp.getString("pw", null)?.let { return it }
            val chars = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
            val r = SecureRandom()
            val pw = (1..24).map { chars[r.nextInt(chars.length)] }.joinToString("")
            sp.edit().putString("pw", pw).apply()
            return pw
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vsmobile:server")
                    .apply { setReferenceCounted(false); acquire() }
            }
            if (wifiLock == null) {
                wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                    .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "vsmobile:wifi")
                    .apply { setReferenceCounted(false); acquire() }
            }
        } catch (_: Exception) {}
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("vs", "Server", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "vs")
            .setContentTitle("VS Mobile")
            .setContentText("code-server jalan di localhost:8080")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)

        acquireLocks()
        if (!isAlive()) Thread { launch() }.start()
        return START_STICKY
    }

    private fun writeFake(dir: File) {
        val cores = Runtime.getRuntime().availableProcessors()
        val sb = StringBuilder("cpu  1000 0 1000 100000 0 0 0 0 0 0\n")
        for (c in 0 until cores) sb.append("cpu$c 1000 0 1000 100000 0 0 0 0 0 0\n")
        sb.append("intr 0\nctxt 0\nbtime 1700000000\nprocesses 1\nprocs_running 1\nprocs_blocked 0\n")
        File(dir, "stat").writeText(sb.toString())
        File(dir, "loadavg").writeText("0.00 0.00 0.00 1/100 1\n")
        File(dir, "uptime").writeText("10000.00 10000.00\n")
    }

    private fun launch() {
        val log = logFile(this)
        try {
            val nlib = applicationInfo.nativeLibraryDir
            val rootfs = File(filesDir, "rootfs")
            val cs = File(filesDir, "code-server")
            if (!File(rootfs, "usr").exists()) { log.writeText("rootfs belum terpasang\n"); return }
            val fake = File(filesDir, "fake").apply { mkdirs() }; writeFake(fake)
            val tmp = File(filesDir, "tmp").apply { mkdirs() }
            val shm = File(filesDir, "shm").apply { mkdirs() }
            log.writeText("")
            val canShared = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
                else checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val ws = if (canShared) File(Environment.getExternalStorageDirectory(), "VSMobile") else File(filesDir, "workspace")
            ws.mkdirs()
            val csData = File(filesDir, "cs-data").apply { mkdirs() }

            val cmd = listOf(
                "$nlib/libproot.so", "-0", "--link2symlink", "--kill-on-exit",
                "-r", rootfs.path, "-w", "/root",
                "-b", "/dev", "-b", "/proc", "-b", "/sys",
                "-b", "${shm.path}:/dev/shm",
                "-b", "${fake.path}/stat:/proc/stat",
                "-b", "${fake.path}/loadavg:/proc/loadavg",
                "-b", "${fake.path}/uptime:/proc/uptime",
                "-b", "${cs.path}:/opt/code-server",
                "-b", "/storage/emulated/0:/sdcard",
                "-b", "${ws.path}:/root/workspace",
                "-b", "${csData.path}:/root/.local/share/code-server",
                "/usr/bin/env", "-i",
                "HOME=/root", "TERM=xterm-256color", "LANG=C.UTF-8",
                "PATH=/opt/code-server/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "PASSWORD=${password(this)}",
                "/opt/code-server/bin/code-server",
                "--bind-addr", "127.0.0.1:8080",
                "--auth", "password",
                "--disable-telemetry", "--disable-update-check",
                "/root/workspace"
            )
            val pb = ProcessBuilder(cmd).redirectErrorStream(true)
            pb.environment().apply {
                put("PROOT_LOADER", "$nlib/libproot-loader.so")
                put("PROOT_TMP_DIR", tmp.path)
                put("PROOT_NO_SECCOMP", "1")
                put("LD_LIBRARY_PATH", nlib)
            }
            val p = pb.start()
            proc = p
            var written = 0
            p.inputStream.bufferedReader().useLines { lines ->
                for (l in lines) {
                    if (written < 512_000) { log.appendText(l + "\n"); written += l.length + 1 }
                }
            }
            log.appendText("\n[proses berhenti, kode ${p.waitFor()}]\n")
        } catch (e: Throwable) {
            log.appendText("\n[error] $e\n")
        }
    }

    override fun onDestroy() {
        try { wakeLock?.release() } catch (_: Exception) {}
        try { wifiLock?.release() } catch (_: Exception) {}
        wakeLock = null; wifiLock = null
        val p = proc
        proc = null
        if (p != null) Thread {
            p.destroy()
            if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly()
        }.start()
        super.onDestroy()
    }
}
