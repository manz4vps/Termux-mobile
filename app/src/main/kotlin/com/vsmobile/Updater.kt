package com.vsmobile

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    data class Info(val tag: String, val code: Int, val url: String)

    /**
     * null = sudah versi terbaru. Melempar exception kalau gagal mengecek.
     * Pakai redirect halaman releases/latest (bukan API) supaya tidak kena limit GitHub.
     */
    fun check(): Info? {
        if (BuildConfig.GH_REPO.isEmpty()) return null
        var url = "https://github.com/${BuildConfig.GH_REPO}/releases/latest"
        repeat(5) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.connectTimeout = 10000; c.readTimeout = 10000
            val status = c.responseCode
            val location = c.getHeaderField("Location")
            c.disconnect()
            if (status !in 300..399 || location == null) throw IOException("HTTP $status")
            val next = URL(URL(url), location).toString()
            if (next.contains("/releases/tag/")) {
                val tag = next.substringAfterLast('/')
                val code = tag.removePrefix("b").toIntOrNull() ?: throw IOException("Tag $tag tidak dikenali")
                if (code <= BuildConfig.VERSION_CODE) return null
                val repo = next.substringBefore("/releases/tag/")
                return Info(tag, code, "$repo/releases/download/$tag/$tag.apk")
            }
            url = next   // repo pernah di-rename
        }
        throw IOException("Terlalu banyak redirect")
    }

    fun download(ctx: Context, info: Info, onPct: (Int) -> Unit): File {
        val dir = File(ctx.cacheDir, "update")
        dir.deleteRecursively(); dir.mkdirs()
        val out = File(dir, "update.apk")
        val c = URL(info.url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        val total = c.contentLengthLong
        c.inputStream.use { i ->
            out.outputStream().use { o ->
                val buf = ByteArray(65536)
                var n = 0L; var last = -1
                while (true) {
                    val r = i.read(buf); if (r < 0) break
                    o.write(buf, 0, r); n += r
                    if (total > 0) { val p = (n * 100 / total).toInt(); if (p != last) { last = p; onPct(p) } }
                }
            }
        }
        return out
    }

    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fp", apk)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }
}
