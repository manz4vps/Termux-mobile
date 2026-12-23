package com.vsmobile

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths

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

    /** Seperti termux-setup-storage di Termux, di sini namanya vscode-setup-storage: ~/storage berisi shortcut ke folder di /sdcard + perintah termux-setup-storage. */
    fun setupStorage(ctx: Context) {
        try {
            val rootfs = File(ctx.filesDir, "rootfs")
            val dir = File(rootfs, "root/storage").apply { mkdirs() }
            val links = mapOf(
                "shared" to "/sdcard", "downloads" to "/sdcard/Download", "dcim" to "/sdcard/DCIM",
                "documents" to "/sdcard/Documents", "pictures" to "/sdcard/Pictures",
                "music" to "/sdcard/Music", "movies" to "/sdcard/Movies"
            )
            for ((name, target) in links) {
                val p = File(dir, name).toPath()
                if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) Files.createSymbolicLink(p, Paths.get(target))
            }
            val script = listOf(
                "#!/bin/sh",
                "if [ -z \"\$(ls -A /sdcard 2>/dev/null)\" ]; then",
                "  echo 'Penyimpanan HP belum bisa diakses.'",
                "  echo \"Buka tab Setelan di app, aktifkan 'Akses semua file', lalu buka terminal baru.\"",
                "  exit 1",
                "fi",
                "mkdir -p ~/storage",
                "for p in shared:/sdcard downloads:/sdcard/Download dcim:/sdcard/DCIM documents:/sdcard/Documents pictures:/sdcard/Pictures music:/sdcard/Music movies:/sdcard/Movies; do",
                "  ln -sfn \"\${p#*:}\" ~/storage/\"\${p%%:*}\"",
                "done",
                "echo 'Selesai. Lihat isinya dengan: ls ~/storage'"
            ).joinToString("\n") + "\n"
            val sh = File(rootfs, "usr/local/bin/shell-setup-storage")
            sh.parentFile?.mkdirs()
            sh.writeText(script)
            sh.setExecutable(true, false)
            File(rootfs, "usr/local/bin/vscode-setup-storage").delete()
        } catch (_: Exception) {}
    }

    /** Elemen pertama = path libproot.so (juga dipakai sebagai argv[0]). */
    fun shellCommand(ctx: Context): List<String> {
        val nlib = ctx.applicationInfo.nativeLibraryDir
        val rootfs = File(ctx.filesDir, "rootfs")
        val fake = File(ctx.filesDir, "fake").apply { mkdirs() }; writeFake(fake)
        val shm = File(ctx.filesDir, "shm").apply { mkdirs() }
        val ws = workspace(ctx)
        setupStorage(ctx)
        writeRc(ctx)
        writeSshKeepalive(ctx)
        // HP 32-bit: tiru cara proot-distro (kernel-release palsu + bind /dev tambahan).
        val is32 = !android.os.Process.is64Bit()
        val a = mutableListOf("$nlib/libproot.so", "-0", "--link2symlink", "--kill-on-exit")
        if (is32) a += "--kernel-release=6.2.1-PRoot-Distro"
        a += listOf("-r", rootfs.path, "-w", "/root", "-b", "/dev", "-b", "/proc", "-b", "/sys")
        if (is32) a += listOf(
            "-b", "/dev/urandom:/dev/random",
            "-b", "/proc/self/fd:/dev/fd",
            "-b", "/proc/self/fd/0:/dev/stdin",
            "-b", "/proc/self/fd/1:/dev/stdout",
            "-b", "/proc/self/fd/2:/dev/stderr"
        )
        a += listOf(
            "-b", "${shm.path}:/dev/shm",
            "-b", "${fake.path}/stat:/proc/stat",
            "-b", "${fake.path}/loadavg:/proc/loadavg",
            "-b", "${fake.path}/uptime:/proc/uptime",
            "-b", "/storage/emulated/0:/sdcard",
            "-b", "${ws.path}:/root/workspace",
            "/usr/bin/env", "-i",
            "HOME=/root", "TERM=xterm-256color", "COLORTERM=truecolor", "LANG=C.UTF-8",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "MANZ_IP=${NetInfo.localIp() ?: ""}",
            "/bin/bash", "--rcfile", "/etc/manzshell.bashrc", "-i"
        )
        return a
    }

    /** Kirim keepalive SSH tiap 30 detik supaya koneksi tidak diputus NAT/operator saat HP di background. */
    private fun writeSshKeepalive(ctx: Context) {
        try {
            val dir = File(ctx.filesDir, "rootfs/etc/ssh/ssh_config.d").apply { mkdirs() }
            File(dir, "99-manzshell.conf").writeText(
                "Host *\n  ServerAliveInterval 30\n  ServerAliveCountMax 10\n  TCPKeepAlive yes\n"
            )
        } catch (_: Exception) {}
    }

    /** Tulis rcfile berisi sambutan ala VPS ke dalam rootfs. */
    private fun writeRc(ctx: Context) {
        try {
            val out = File(ctx.filesDir, "rootfs/etc/manzshell.bashrc")
            ctx.resources.openRawResource(R.raw.manzshell_rc).use { i -> out.outputStream().use { i.copyTo(it) } }
        } catch (_: Exception) {}
    }

    fun env(ctx: Context): List<String> {
        val nlib = ctx.applicationInfo.nativeLibraryDir
        val tmp = File(ctx.filesDir, "tmp").apply { mkdirs() }
        val e = mutableListOf(
            "PROOT_LOADER=$nlib/libproot-loader.so",
            "PROOT_TMP_DIR=${tmp.path}",
            "LD_LIBRARY_PATH=$nlib"
        )
        // 64-bit: seccomp dimatikan (stabil). 32-bit: biarkan default seperti Termux.
        if (android.os.Process.is64Bit()) e += "PROOT_NO_SECCOMP=1"
        return e
    }
}
