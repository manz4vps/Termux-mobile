package com.vsmobile

import android.content.Context
import android.os.Environment
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths

/** Lokasi dan lingkungan shell ala Termux. Path HARUS persis ini karena binary bootstrap menanamkannya. */
object Termux {
    const val PACKAGE = "com.termux"
    const val FILES = "/data/data/com.termux/files"
    const val PREFIX = "$FILES/usr"
    const val HOME = "$FILES/home"

    fun isInstalled() = File("$PREFIX/bin/bash").exists()

    class Cmd(val path: String, val args: Array<String>)

    fun shell(): Cmd {
        val login = File("$PREFIX/bin/login")
        val bash = File("$PREFIX/bin/bash")
        return when {
            login.exists() -> Cmd(login.path, arrayOf(login.path))
            bash.exists() -> Cmd(bash.path, arrayOf("-bash"))
            else -> Cmd("/system/bin/sh", arrayOf("-sh"))
        }
    }

    fun env(ctx: Context): List<String> {
        val prefs = ctx.getSharedPreferences("vs", Context.MODE_PRIVATE)
        val e = mutableListOf(
            "TERM=xterm-256color", "COLORTERM=truecolor",
            "HOME=$HOME", "PREFIX=$PREFIX", "TMPDIR=$PREFIX/tmp",
            "PATH=$PREFIX/bin", "LANG=en_US.UTF-8", "SHELL=$PREFIX/bin/bash",
            "TERMUX_VERSION=0.118.3",
            "TERMUX_APP_PACKAGE_MANAGER=apt", "TERMUX_APP_PACKAGE_VARIANT=apt-android-7",
            "TERMUX__ROOTFS=$FILES", "TERMUX__PREFIX=$PREFIX", "TERMUX__HOME=$HOME",
            "TERMUX_APP__PACKAGE_NAME=$PACKAGE", "TERMUX_APP__DATA_DIR=/data/data/$PACKAGE"
        )
        for (n in listOf(
            "ANDROID_ROOT", "ANDROID_DATA", "EXTERNAL_STORAGE", "BOOTCLASSPATH", "ANDROID_RUNTIME_ROOT",
            "ANDROID_ART_ROOT", "ANDROID_I18N_ROOT", "ANDROID_TZDATA_ROOT", "ANDROID_STORAGE",
            "DEX2OATBOOTCLASSPATH", "ANDROID_ASSETS"
        )) System.getenv(n)?.let { e.add("$n=$it") }
        if (prefs.getBoolean("ldpreload", true)) {
            val pre = listOf("libtermux-exec-ld-preload.so", "libtermux-exec.so")
                .map { File("$PREFIX/lib/$it") }.firstOrNull { it.exists() }
            if (pre != null) e.add("LD_PRELOAD=${pre.path}")
        }
        return e
    }

    /** Menimpa skrip bawaan yang memanggil komponen app Termux asli (tidak ada di app ini). */
    fun installShims() {
        try {
            val f = File("$PREFIX/bin/termux-setup-storage")
            if (!File("$PREFIX/bin").isDirectory) return
            val script = """#!$PREFIX/bin/sh
# Pengganti termux-setup-storage untuk ManzShell
am start --user 0 -n $PACKAGE/com.vsmobile.MainActivity --ez setup_storage true >/dev/null 2>&1 || echo "Gagal membuka ManzShell lewat am"
i=0
while [ ${'$'}i -lt 40 ]; do
  if [ -n "${'$'}(ls -A /sdcard 2>/dev/null)" ] && [ -e "${'$'}HOME/storage/shared" ]; then
    echo "Selesai. Lihat isinya dengan: ls ~/storage"
    exit 0
  fi
  i=${'$'}((i+1)); sleep 1
done
echo "Izin penyimpanan belum aktif. Buka Setelan Android > Aplikasi > ManzShell > Izin > Penyimpanan."
exit 1
"""
            if (!f.exists() || f.readText() != script) {
                f.delete()
                f.writeText(script)
            }
            android.system.Os.chmod(f.path, 448)
        } catch (_: Exception) {}
    }

    /** Izin penyimpanan sudah aktif dan folder HP bisa dibaca? */
    fun storageOk(): Boolean = try {
        Environment.getExternalStorageDirectory().list()?.isNotEmpty() == true
    } catch (_: Exception) { false }

    /** Seperti termux-setup-storage: ~/storage berisi shortcut ke folder penyimpanan HP. */
    fun setupStorage() {
        try {
            val dir = File(HOME, "storage").apply { mkdirs() }
            fun pub(t: String) = Environment.getExternalStoragePublicDirectory(t).absolutePath
            val links = linkedMapOf(
                "shared" to Environment.getExternalStorageDirectory().absolutePath,
                "downloads" to pub(Environment.DIRECTORY_DOWNLOADS),
                "dcim" to pub(Environment.DIRECTORY_DCIM),
                "documents" to pub(Environment.DIRECTORY_DOCUMENTS),
                "pictures" to pub(Environment.DIRECTORY_PICTURES),
                "music" to pub(Environment.DIRECTORY_MUSIC),
                "movies" to pub(Environment.DIRECTORY_MOVIES)
            )
            for ((name, target) in links) {
                val p = File(dir, name).toPath()
                if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) Files.createSymbolicLink(p, Paths.get(target))
            }
        } catch (_: Exception) {}
    }
}
