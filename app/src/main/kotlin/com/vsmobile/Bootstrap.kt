package com.vsmobile

import android.content.Context
import android.os.Build
import android.system.Os
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipInputStream

data class BootInfo(val tag: String, val file: String, val sizeMb: Long)

/** arm64 untuk HP 64-bit, armhf untuk HP 32-bit, null kalau CPU tidak didukung. */
fun deviceArch(): String? {
    val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: return null
    return when {
        abi.startsWith("arm64") -> "arm64"
        abi.startsWith("armeabi") -> "armhf"
        else -> null
    }
}

class CountingStream(s: InputStream, private val onBytes: (Long) -> Unit) : FilterInputStream(s) {
    private var total = 0L
    override fun read(): Int { val r = super.read(); if (r >= 0) bump(1); return r }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val r = super.read(b, off, len); if (r > 0) bump(r.toLong()); return r
    }
    private fun bump(n: Long) { total += n; onBytes(total) }
}

/** Memasang bootstrap Termux (apt, bash, coreutils, dst.) ke /data/data/com.termux/files/usr. */
object Bootstrap {
    fun fetchInfo(): BootInfo {
        if (BuildConfig.GH_REPO.isEmpty()) throw IOException("Repo GitHub tidak diset di build")
        val arch = deviceArch()
            ?: throw IOException("CPU tidak didukung: ${Build.SUPPORTED_ABIS.joinToString()}")
        val text = try {
            Net.fetchText(Net.baseUrl() + "termux-$arch.json")
        } catch (e: IOException) {
            throw IOException("Paket Termux untuk $arch belum ada di release assets (${e.message}). Jalankan workflow Build Assets dulu.")
        }
        val j = JSONObject(text)
        return BootInfo(j.getString("tag"), j.getString("file"), j.optLong("sizeMb"))
    }

    fun rmrf(dir: File) {
        val path = dir.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(d: Path, a: BasicFileAttributes): FileVisitResult {
                val f = d.toFile(); f.setReadable(true); f.setWritable(true); f.setExecutable(true)
                return FileVisitResult.CONTINUE
            }
            override fun visitFile(f: Path, a: BasicFileAttributes): FileVisitResult {
                Files.delete(f); return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(d: Path, e: IOException?): FileVisitResult {
                Files.delete(d); return FileVisitResult.CONTINUE
            }
        })
    }

    fun removePrefix() = rmrf(File(Termux.PREFIX))

    fun install(ctx: Context, info: BootInfo, progress: (String, Int) -> Unit) {
        if (ctx.packageName != Termux.PACKAGE)
            throw IOException("Paket app harus ${Termux.PACKAGE} (sekarang ${ctx.packageName})")
        val base = File(Termux.FILES)
        base.mkdirs()
        if (base.usableSpace < 400_000_000L) throw IOException("Storage kurang. Butuh sekitar 400 MB kosong.")
        val dl = File(ctx.filesDir, "dl").apply { mkdirs() }
        val zip = File(dl, info.file)
        fetch("Mengunduh sistem Termux", info.file, zip, progress)
        extract(zip, progress)
        zip.delete()
        File(Termux.HOME).mkdirs()
        File(Termux.PREFIX, "tmp").mkdirs()
        writeFirstRunUpgrade()
        progress("Selesai", 100)
    }

    /** Upgrade semua paket di terminal pertama, supaya library (mis. OpenSSL) tidak tertinggal. */
    private fun writeFirstRunUpgrade() {
        val dir = File(Termux.PREFIX, "etc/profile.d").apply { mkdirs() }
        val script = File(dir, "zz-manzshell-upgrade.sh")
        script.writeText(
            """
            echo "Memperbarui paket (sekali saja, butuh internet)..."
            if pkg update -y && pkg upgrade -y -o Dpkg::Options::=--force-confold; then
                rm -f "${script.path}"
                echo "Paket sudah terbaru."
            else
                echo "Update gagal, dicoba lagi saat buka terminal berikutnya."
            fi
            """.trimIndent() + "\n"
        )
    }

    // ---------- download (resume + coba ulang) ----------
    @Volatile private var lastPct = 0
    private fun mb(b: Long) = "${b / 1048576} MB"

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
        var last = -1
        progress("$title...", lastPct)
        Net.download(Net.baseUrl() + file, dest) { have, total ->
            if (total > 0) {
                val pct = (have * 100 / total).toInt()
                lastPct = pct
                if (pct != last) { last = pct; progress("$title... ${mb(have)} / ${mb(total)}", pct) }
            }
        }
    }

    // ---------- ekstrak (sama seperti TermuxInstaller) ----------
    private fun extract(zip: File, progress: (String, Int) -> Unit) {
        val staging = File(Termux.FILES, "usr-staging")
        rmrf(staging)
        staging.mkdirs()
        val root = staging.toPath().toAbsolutePath().normalize()
        val symlinks = mutableListOf<Pair<String, String>>()
        val total = zip.length()
        var last = -1
        progress("Ekstrak sistem...", 0)
        val counting = CountingStream(FileInputStream(zip)) { n ->
            val pct = if (total > 0) (n * 100 / total).toInt() else 0
            if (pct != last) { last = pct; progress("Ekstrak sistem... $pct%", pct) }
        }
        ZipInputStream(BufferedInputStream(counting, 1 shl 16)).use { zin ->
            var e = zin.nextEntry
            while (e != null) {
                val name = e.name
                if (name == "SYMLINKS.txt") {
                    val text = zin.readBytes().toString(Charsets.UTF_8)
                    for (line in text.lines()) {
                        if (line.isBlank()) continue
                        val parts = line.split("←")
                        if (parts.size != 2) throw IOException("SYMLINKS.txt rusak: $line")
                        symlinks.add(parts[0] to parts[1])
                    }
                } else {
                    val p = root.resolve(name).normalize()
                    if (p.startsWith(root)) {
                        val out = p.toFile()
                        if (e.isDirectory) out.mkdirs()
                        else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { zin.copyTo(it) }
                            if (name.startsWith("bin/") || name.startsWith("libexec") ||
                                name.startsWith("lib/apt/apt-helper") || name.startsWith("lib/apt/methods"))
                                Os.chmod(out.path, 448)
                        }
                    }
                }
                zin.closeEntry()
                e = zin.nextEntry
            }
        }
        for ((target, path) in symlinks) {
            val link = File(staging, path)
            link.parentFile?.mkdirs()
            Os.symlink(target, link.path)
        }
        progress("Merapikan...", 100)
        val prefix = File(Termux.PREFIX)
        rmrf(prefix)
        if (!staging.renameTo(prefix)) throw IOException("Gagal memindahkan hasil ekstrak ke ${Termux.PREFIX}")
    }
}
