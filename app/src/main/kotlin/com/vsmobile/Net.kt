package com.vsmobile

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Error HTTP dengan kode status, supaya 404 dst. tidak dicoba ulang terus-menerus. */
class HttpFail(val code: Int, msg: String) : IOException(msg)

object Net {
    fun baseUrl() = "https://github.com/${BuildConfig.GH_REPO}/releases/download/assets/"

    /** Buka URL, ikuti redirect manual supaya header Range ikut terkirim. */
    private fun open(url: String, from: Long): HttpURLConnection {
        var u = url
        for (i in 0 until 6) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20000
            c.readTimeout = 60000
            if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
            val code = c.responseCode
            if (code in 300..399) {
                u = URL(URL(u), c.getHeaderField("Location")).toString()
                c.disconnect()
                continue
            }
            return c
        }
        throw IOException("Terlalu banyak redirect")
    }

    fun fetchText(url: String): String {
        val c = open(url, 0)
        if (c.responseCode != 200) throw HttpFail(c.responseCode, "HTTP ${c.responseCode} untuk ${url.substringAfterLast('/')}")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** Download dengan resume. File sementara .part dipertahankan kalau sinyal putus. */
    fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
        dest.parentFile?.mkdirs()
        val part = File(dest.path + ".part")
        var have = if (part.exists()) part.length() else 0L
        var c = open(url, have)
        var code = c.responseCode
        if (code == 416) {
            part.delete(); have = 0; c.disconnect()
            c = open(url, 0); code = c.responseCode
        }
        if (code != 200 && code != 206) throw HttpFail(code, "HTTP $code saat mengunduh ${dest.name}")
        val append = code == 206
        if (!append) have = 0
        val total = (if (append) have else 0L) + c.contentLengthLong
        FileOutputStream(part, append).use { o ->
            c.inputStream.use { i ->
                val buf = ByteArray(65536)
                while (true) {
                    val r = i.read(buf)
                    if (r < 0) break
                    o.write(buf, 0, r)
                    have += r
                    onProgress(have, total)
                }
            }
        }
        if (total > 0 && part.length() != total) throw IOException("Unduhan terputus, tap lagi untuk melanjutkan")
        dest.delete()
        if (!part.renameTo(dest)) throw IOException("Gagal menyimpan ${dest.name}")
    }
}
