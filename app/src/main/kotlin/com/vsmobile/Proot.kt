package com.vsmobile

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File

/** Perintah proot untuk membuka shell di dalam rootfs (dipakai mode Terminal). */
object Proot {
    private fun writeFake(dir: File) {
        val cores = Runtime.getRuntime().availableProcessors()
        val sb = StringBuilder("cpu  1000 0 1000 100000 0 0 0 0 0 0\n")
        for (c in 0 until cores) sb.append("cpu$c 1000 0 1000 100000 0 0 0 0 0 0\n")
        sb.append("intr 0\nctxt 0\nbtime 1700000000\nprocesses 1\nprocs_running 1\nprocs_blocked 0\n")
        File(dir, "stat").writeText(sb.toString())
        File(dir, "loadavg").writeText("0.00 0.00 0.00 1/100 1\n")
        File(dir, "uptime").writeText("10000.00 10000.00\n")
    }

    fun workspace(ctx: Context): File {
        val canShared = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
            else ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        val ws = if (canShared) File(Environment.getExternalStorageDirectory(), "VSMobile") else File(ctx.filesDir, "workspace")
        ws.mkdirs()
        return ws
    }

    /** Elemen pertama = path libproot.so (juga dipakai sebagai argv[0]). */
    fun shellCommand(ctx: Context): List<String> {
        val nlib = ctx.applicationInfo.nativeLibraryDir
        val rootfs = File(ctx.filesDir, "rootfs")
        val fake = File(ctx.filesDir, "fake").apply { mkdirs() }; writeFake(fake)
        val shm = File(ctx.filesDir, "shm").apply { mkdirs() }
        val ws = workspace(ctx)
        return listOf(
            "$nlib/libproot.so", "-0", "--link2symlink", "--kill-on-exit",
            "-r", rootfs.path, "-w", "/root",
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-b", "${shm.path}:/dev/shm",
            "-b", "${fake.path}/stat:/proc/stat",
            "-b", "${fake.path}/loadavg:/proc/loadavg",
            "-b", "${fake.path}/uptime:/proc/uptime",
            "-b", "/storage/emulated/0:/sdcard",
            "-b", "${ws.path}:/root/workspace",
            "/usr/bin/env", "-i",
            "HOME=/root", "TERM=xterm-256color", "COLORTERM=truecolor", "LANG=C.UTF-8",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "/bin/bash", "-l"
        )
    }

    fun env(ctx: Context): List<String> {
        val nlib = ctx.applicationInfo.nativeLibraryDir
        val tmp = File(ctx.filesDir, "tmp").apply { mkdirs() }
        return listOf(
            "PROOT_LOADER=$nlib/libproot-loader.so",
            "PROOT_TMP_DIR=${tmp.path}",
            "PROOT_NO_SECCOMP=1",
            "LD_LIBRARY_PATH=$nlib"
        )
    }
}
