package com.vsmobile

import android.content.Context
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
    val codeServer = File(ctx.filesDir, "code-server")
    private val dl = File(ctx.filesDir, "dl")
    private val idFile = File(ctx.filesDir, "rootfs.id")
    private val csMarker = File(codeServer, ".ver")

    fun installedId(): String? = if (idFile.exists()) idFile.readText().trim() else null

    private fun codeServerPresent() = csMarker.exists() && File(codeServer, "bin/code-server").exists()

    fun codeServerUpToDate(m: AssetManifest) = codeServerPresent() && csMarker.readText() == m.csVersion

    fun ready() = installedId() != null && codeServerPresent()

    fun rootfsReady() = installedId() != null

    fun install(m: AssetManifest, d: Distro, withCs: Boolean, progress: (String, Int) -> Unit) {
        idFile.delete()
        progress("Menghapus distro lama...", 0)
        Extractor.rmrf(rootfs)

        dl.mkdirs()
        val keep = setOf(d.file, d.file + ".part", m.csFile, m.csFile + ".part")
        dl.listFiles()?.forEach { if (it.name !in keep) it.delete() }

        val needCs = withCs && !codeServerUpToDate(m)
        val need = d.sizeMb * 1048576L + 900_000_000L + (if (needCs) m.csSizeMb * 2 * 1048576L else 0L)
        if (ctx.filesDir.usableSpace < need)
            throw IOException("Storage kurang. Butuh sekitar ${need / 1048576} MB kosong.")

        if (needCs) fetchCodeServer(m, progress)

        val rf = File(dl, d.file)
        fetch("Mengunduh ${d.label}", d.file, rf, progress)
        extract("Ekstrak ${d.label}", rf, rootfs, 0, true, progress)
        rf.delete()

        prepareRootfs(d)
        idFile.writeText(d.id)
        progress("Selesai", 100)
    }

    /** Pasang code-server saja (rootfs sudah ada), dipakai saat pindah dari mode Terminal ke VS Code. */
    fun installCodeServer(m: AssetManifest, progress: (String, Int) -> Unit) {
        dl.mkdirs()
        val need = m.csSizeMb * 2 * 1048576L + 300_000_000L
        if (ctx.filesDir.usableSpace < need)
            throw IOException("Storage kurang. Butuh sekitar ${need / 1048576} MB kosong.")
        fetchCodeServer(m, progress)
        progress("Selesai", 100)
    }

    private fun fetchCodeServer(m: AssetManifest, progress: (String, Int) -> Unit) {
        val f = File(dl, m.csFile)
        fetch("Mengunduh code-server", m.csFile, f, progress)
        Extractor.rmrf(codeServer)
        extract("Ekstrak code-server", f, codeServer, 1, false, progress)
        csMarker.writeText(m.csVersion)
        f.delete()
    }

    private fun mb(b: Long) = String.format(Locale.US, "%.2f MB", b / 1048576.0)

    private fun dur(sec: Long) = when {
        sec >= 3600 -> "${sec / 3600}j ${sec % 3600 / 60}m"
        sec >= 60 -> "${sec / 60}m ${sec % 60}s"
        else -> "${sec}s"
    }

    private fun fetch(title: String, file: String, dest: File, progress: (String, Int) -> Unit) {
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
