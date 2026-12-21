package com.vsmobile

import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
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

class CountingStream(s: InputStream, private val onBytes: (Long) -> Unit) : FilterInputStream(s) {
    private var total = 0L
    override fun read(): Int {
        val r = super.read(); if (r >= 0) bump(1); return r
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val r = super.read(b, off, len); if (r > 0) bump(r.toLong()); return r
    }
    private fun bump(n: Long) { total += n; onBytes(total) }
}

object Extractor {

    fun extract(input: InputStream, dest: File, strip: Int) {
        val root = dest.toPath().toAbsolutePath().normalize()
        dest.mkdirs()
        TarArchiveInputStream(input).use { tar ->
            var e = tar.nextTarEntry
            while (e != null) {
                var name = e.name.removePrefix("./").trimEnd('/')
                if (strip > 0) name = name.split("/").drop(strip).joinToString("/")
                if (name.isNotEmpty() && name != ".") handle(tar, e, root, name, strip)
                e = tar.nextTarEntry
            }
        }
    }

    private fun handle(tar: TarArchiveInputStream, e: TarArchiveEntry, root: Path, name: String, strip: Int) {
        val p = root.resolve(name).normalize()
        if (!p.startsWith(root)) return
        val f = p.toFile()
        val mode = e.mode and 511
        when {
            e.isDirectory -> {
                if (Files.isSymbolicLink(p)) Files.delete(p)
                f.mkdirs()
                Os.chmod(f.path, mode or 448)
            }
            e.isSymbolicLink -> {
                f.parentFile?.mkdirs()
                Files.deleteIfExists(p)
                Os.symlink(e.linkName, f.path)
            }
            e.isLink -> {
                f.parentFile?.mkdirs()
                Files.deleteIfExists(p)
                var t = e.linkName.removePrefix("./")
                if (strip > 0) t = t.split("/").drop(strip).joinToString("/")
                val src = root.resolve(t).normalize()
                try { Os.link(src.toString(), f.path) } catch (x: Exception) { Files.copy(src, p) }
            }
            e.isFile -> {
                f.parentFile?.mkdirs()
                Files.deleteIfExists(p)
                FileOutputStream(f).use { o -> tar.copyTo(o) }
                Os.chmod(f.path, mode or 384)
            }
            else -> { /* device/fifo: lewati */ }
        }
    }

    /** Hapus rekursif tanpa mengikuti symlink. */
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
}
