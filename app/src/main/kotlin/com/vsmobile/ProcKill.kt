package com.vsmobile

import android.system.Os
import java.io.File

/** Mematikan semua proses lain milik app ini (sisa proot/bash/ssh) saat Keluar. */
object ProcKill {
    fun others() {
        val me = android.os.Process.myPid()
        val uid = android.os.Process.myUid()
        File("/proc").listFiles()?.forEach { f ->
            val pid = f.name.toIntOrNull() ?: return@forEach
            if (pid == me) return@forEach
            try {
                if (Os.stat(f.path).st_uid == uid) android.os.Process.killProcess(pid)
            } catch (_: Exception) {}
        }
    }
}
