package com.vsmobile

import android.content.Context
import android.content.res.AssetManager
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.GZIPInputStream

class Installer(private val ctx: Context) {
    val rootfs = File(ctx.filesDir, "rootfs")
    val codeServer = File(ctx.filesDir, "code-server")
    private val idFile = File(ctx.filesDir, "rootfs.id")
    private val csMarker = File(codeServer, ".ver")

    fun installedId(): String? = if (idFile.exists()) idFile.readText().trim() else null

    private fun codeServerReady() =
        csMarker.exists() && csMarker.readText() == BuildConfig.VERSION_CODE.toString() &&
            File(codeServer, "bin/code-server").exists()

    fun ready() = installedId() != null && codeServerReady()

    fun install(d: Distro, progress: (String, Int) -> Unit) {
        idFile.delete()
        progress("Menghapus distro lama…", 0)
        Extractor.rmrf(rootfs)
        if (ctx.filesDir.usableSpace < 1_000_000_000L)
            throw IOException("Storage kurang. Butuh sekitar 1 GB kosong.")
        if (!codeServerReady()) extractCodeServer(progress)

        progress("Ekstrak ${d.label}…", 0)
        val total = ctx.assets.openFd(d.file).use { it.length }
        var last = -1
        val cs = CountingStream(ctx.assets.open(d.file, AssetManager.ACCESS_STREAMING)) { n ->
            val pct = (n * 100 / total).toInt()
            if (pct != last) { last = pct; progress("Ekstrak ${d.label}… $pct%", pct) }
        }
        XZCompressorInputStream(BufferedInputStream(cs, 1 shl 16)).use { Extractor.extract(it, rootfs, 0) }

        prepareRootfs()
        idFile.writeText(d.id)
        progress("Selesai", 100)
    }

    private fun extractCodeServer(progress: (String, Int) -> Unit) {
        Extractor.rmrf(codeServer)
        val name = "code-server.tar.gz"
        val total = ctx.assets.openFd(name).use { it.length }
        var last = -1
        val cs = CountingStream(ctx.assets.open(name, AssetManager.ACCESS_STREAMING)) { n ->
            val pct = (n * 100 / total).toInt()
            if (pct != last) { last = pct; progress("Ekstrak code-server… $pct%", pct) }
        }
        GZIPInputStream(BufferedInputStream(cs, 1 shl 16)).use { Extractor.extract(it, codeServer, 1) }
        csMarker.writeText(BuildConfig.VERSION_CODE.toString())
    }

    private fun prepareRootfs() {
        fun w(rel: String, text: String) {
            val f = File(rootfs, rel)
            f.parentFile?.mkdirs()
            Files.deleteIfExists(f.toPath())
            f.writeText(text)
        }
        w("etc/resolv.conf", "nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        w("etc/hosts", "127.0.0.1 localhost\n::1 localhost\n")
        w("etc/apt/apt.conf.d/99proot", "APT::Sandbox::User \"root\";\n")
        for (dir in listOf("root", "root/workspace", "root/.local/share/code-server", "tmp", "opt/code-server", "sdcard", "dev/shm", "proc", "sys"))
            File(rootfs, dir).mkdirs()
    }
}
