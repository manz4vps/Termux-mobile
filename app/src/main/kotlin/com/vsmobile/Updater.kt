package com.vsmobile

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    data class Info(val tag: String, val code: Int, val url: String)

    fun check(): Info? = try {
        if (BuildConfig.GH_REPO.isEmpty()) null else {
            val c = URL("https://api.github.com/repos/${BuildConfig.GH_REPO}/releases/latest")
                .openConnection() as HttpURLConnection
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.connectTimeout = 10000; c.readTimeout = 10000
            if (c.responseCode != 200) null else {
                val j = JSONObject(c.inputStream.bufferedReader().readText())
                val tag = j.getString("tag_name")
                val code = tag.removePrefix("b").toIntOrNull()
                val assets = j.getJSONArray("assets")
                var url: String? = null
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.getString("name").endsWith(".apk")) url = a.getString("browser_download_url")
                }
                if (code != null && url != null && code > BuildConfig.VERSION_CODE) Info(tag, code, url) else null
            }
        }
    } catch (e: Exception) { null }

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
