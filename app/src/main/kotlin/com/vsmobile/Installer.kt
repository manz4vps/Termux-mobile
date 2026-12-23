package com.vsmobile

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.zip.GZIPInputStream

class Installer(private val ctx: Context) {
    val rootfs = File(ctx.filesDir, "rootfs")
    private val dl = File(ctx.filesDir, "dl")
    private val idFile = File(ctx.filesDir, "rootfs.id")

    fun installedId(): String? = if (idFile.exists()) idFile.readText().trim() else null

    fun rootfsReady() = installedId() != null

    /** Hapus sisa code-server dari versi lama (hemat storage). */
    fun cleanupLegacy() {
        for (n in listOf("code-server", "cs-data")) {
            val f = File(ctx.filesDir, n)
            if (f.exists()) try { Extractor.rmrf(f) } catch (_: Exception) {}
        }
        dl.listFiles()?.forEach { if (it.name.startsWith("code-server")) it.delete() }
    }

    /** Tahan CPU dan Wi-Fi selama download/ekstrak supaya koneksi tidak tidur. */
    @Suppress("DEPRECATION")
    private fun hold(): () -> Unit {
        var wl: PowerManager.WakeLock? = null
        var wf: WifiManager.WifiLock? = null
        try {
            wl = ctx.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vsmobile:install")
                .apply { setReferenceCounted(false); acquire(2 * 60 * 60 * 1000L) }
        } catch (_: Exception) {}
        try {
            wf = ctx.applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "vsmobile:install")
                .apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        return {
            try { wl?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
            try { wf?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        }
    }

    fun install(d: Distro, progress: (String, Int) -> Unit) {
        val release = hold()
        try { installInner(d, progress) } finally { release() }
    }

    private fun installInner(d: Distro, progress: (String, Int) -> Unit) {
        idFile.delete()
        progress("Menghapus distro lama...", 0)
        Extractor.rmrf(rootfs)

        dl.mkdirs()
        val keep = setOf(d.file, d.file + ".part")
        dl.listFiles()?.forEach { if (it.name !in keep) it.delete() }

        val need = d.sizeMb * 1048576L + 900_000_000L
        if (ctx.filesDir.usableSpace < need)
            throw IOException("Storage kurang. Butuh sekitar ${need / 1048576} MB kosong.")

        val rf = File(dl, d.file)
        fetch("Mengunduh ${d.label}", d.file, rf, progress)
        extract("Ekstrak ${d.label}", rf, rootfs, 0, true, progress)
        rf.delete()

        prepareRootfs(d)
        idFile.writeText(d.id)
        progress("Selesai", 100)
    }

    private fun mb(b: Long) = String.format(Locale.US, "%.2f MB", b / 1048576.0)

    private fun dur(sec: Long) = when {
        sec >= 3600 -> "${sec / 3600}j ${sec % 3600 / 60}m"
        sec >= 60 -> "${sec / 60}m ${sec % 60}s"
        else -> "${sec}s"
    }

    @Volatile private var lastPct = 0

    /** Download dengan coba-ulang otomatis; setiap percobaan melanjutkan dari file .part. */
    private fun fetch(title: String, file: String, dest: File, progress: (String, Int) -> Unit) {
        var attempt = 0
        while (true) {
            try {
                fetchOnce(title, file, dest, progress)
                return
            } catch (e: IOException) {
                if (e is HttpFail && e.code in 400..499) throw e
                attempt++
                if (attempt > 30)
                    throw IOException("Koneksi terus terputus (${e.message}). Coba lagi nanti atau ganti jaringan.")
                val part = File(dest.path + ".part")
                val have = if (part.exists()) part.length() else 0L
                progress("$title...\nKoneksi tersendat, mencoba lagi $attempt/30\nTersimpan ${mb(have)}", lastPct)
                try { Thread.sleep(minOf(2000L * attempt, 10000L)) } catch (_: InterruptedException) { throw e }
            }
        }
    }

    private fun fetchOnce(title: String, file: String, dest: File, progress: (String, Int) -> Unit) {
        progress("$title...", 0)
        var lastT = 0L
        var lastB = -1L
        var ema = 0.0
        Net.download(Net.baseUrl() + file, dest) { have, total ->
            val now = System.nanoTime()
            if (lastB < 0) { lastB = have; lastT = now; return@download }
            val dt = (now - lastT) / 1e9
            val finished = total > 0 && have >= total
            if (dt < 0.5 && !finished) return@download
            if (dt <= 0.0) return@download
            val inst = (have - lastB) / dt
            ema = if (ema == 0.0) inst else ema * 0.6 + inst * 0.4
            lastT = now; lastB = have
            val pct = if (total > 0) (have * 100 / total).toInt() else 0
            lastPct = pct
            val sizeLine = if (total > 0) "${mb(have)} / ${mb(total)}" else mb(have)
            val speedLine = if (ema > 1.0) {
                val sp = String.format(Locale.US, "%.1f MB/s", ema / 1048576.0)
                if (total > have) "$sp  •  ${dur(((total - have) / ema).toLong())}" else sp
            } else "menghitung kecepatan..."
            progress("$title...\n$sizeLine\n$speedLine", pct)
        }
    }

    private fun extract(title: String, src: File, dest: File, strip: Int, xz: Boolean, progress: (String, Int) -> Unit) {
        val total = src.length()
        var last = -1
        val cs = CountingStream(FileInputStream(src)) { n ->
            val pct = (n * 100 / total).toInt()
            if (pct != last) { last = pct; progress("$title... $pct%", pct) }
        }
        val buffered = BufferedInputStream(cs, 1 shl 16)
        val input = if (xz) XZCompressorInputStream(buffered) else GZIPInputStream(buffered)
        input.use { Extractor.extract(it, dest, strip) }
    }

    private fun prepareRootfs(d: Distro) {
        fun w(rel: String, text: String) {
            val f = File(rootfs, rel)
            f.parentFile?.mkdirs()
            Files.deleteIfExists(f.toPath())
            f.writeText(text)
        }
        w("etc/resolv.conf", "nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        w("etc/hosts", "127.0.0.1 localhost\n::1 localhost\n")
        w("etc/apt/apt.conf.d/99proot", "APT::Sandbox::User \"root\";\n")
        configureGroups()
        configureApt(d)
        for (dir in listOf("root", "root/workspace", "root/.local/share/code-server", "tmp", "opt/code-server", "sdcard", "dev/shm", "proc", "sys"))
            File(rootfs, dir).mkdirs()
    }

    /** Daftarkan GID Android ke /etc/group supaya tidak muncul "cannot find name for group ID". */
    private fun configureGroups() {
        val gf = File(rootfs, "etc/group")
        gf.parentFile?.mkdirs()
        var c = if (gf.exists()) gf.readText() else ""
        val have = c.lines().mapNotNull { it.split(":").getOrNull(2) }.toMutableSet()
        val ids = mutableSetOf<String>()
        try {
            File("/proc/self/status").readLines().forEach { l ->
                if (l.startsWith("Gid:") || l.startsWith("Groups:"))
                    l.substringAfter(":").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.forEach { ids.add(it) }
            }
        } catch (_: Exception) {}
        for (id in ids) if (id !in have) { c += "hostgroup$id:x:$id:\n"; have.add(id) }
        gf.writeText(c)
    }

    /** Distro yang sudah EOL: arahkan apt ke arsip. */
    private fun configureApt(d: Distro) {
        val sources = when (d.id) {
            "debian-bullseye" -> "deb http://archive.debian.org/debian bullseye main contrib non-free\n" +
                "deb http://archive.debian.org/debian-security bullseye-security main contrib non-free\n"
            "ubuntu-focal" -> "deb http://old-releases.ubuntu.com/ubuntu/ focal main restricted universe multiverse\n" +
                "deb http://old-releases.ubuntu.com/ubuntu/ focal-updates main restricted universe multiverse\n" +
                "deb http://old-releases.ubuntu.com/ubuntu/ focal-security main restricted universe multiverse\n"
            else -> return
        }
        val apt = File(rootfs, "etc/apt")
        File(apt, "sources.list.d").listFiles()?.forEach {
            if (it.name.endsWith(".sources") || it.name.endsWith(".list")) it.renameTo(File(it.path + ".disabled"))
        }
        File(apt, "sources.list").writeText(sources)
        File(apt, "apt.conf.d/98archive").writeText("Acquire::Check-Valid-Until \"false\";\n")
    }
}
