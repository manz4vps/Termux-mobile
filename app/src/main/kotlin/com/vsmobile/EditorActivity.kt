package com.vsmobile

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Toast
import org.json.JSONObject
import java.io.File

/** Editor teks: CodeMirror 5 + tema ayu-mirage (sama seperti panel), jalan offline dari assets. */
class EditorActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var file: File
    private var display = ""
    private var content = ""
    private var crlf = false

    companion object {
        var onSaved: ((File) -> Unit)? = null
        const val MAX_BYTES = 5L * 1024 * 1024
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.parseColor("#000000")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        val path = intent.getStringExtra("path")
        if (path == null) { finish(); return }
        file = File(path)
        display = intent.getStringExtra("display") ?: path

        if (file.length() > MAX_BYTES) {
            Toast.makeText(this, "File terlalu besar untuk diedit (maks 5 MB)", Toast.LENGTH_LONG).show()
            finish(); return
        }
        val raw: ByteArray
        try {
            raw = file.readBytes()
        } catch (e: Exception) {
            Toast.makeText(this, "Tidak bisa dibaca: $e", Toast.LENGTH_LONG).show()
            finish(); return
        }
        val head = raw.copyOf(minOf(raw.size, 8192))
        if (head.any { it == 0.toByte() }) {
            Toast.makeText(this, "File ini bukan teks", Toast.LENGTH_LONG).show()
            finish(); return
        }
        content = String(raw, Charsets.UTF_8)
        crlf = content.contains("\r\n")

        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#000000"))
        web.overScrollMode = WebView.OVER_SCROLL_NEVER
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.setSupportZoom(false)
        web.settings.textZoom = 100
        web.webChromeClient = WebChromeClient()
        // tampil setelah halaman siap, tanpa kedipan setengah jadi
        web.alpha = 0f
        web.webViewClient = object : android.webkit.WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                web.animate().alpha(1f).setDuration(120).start()
            }
        }
        web.addJavascriptInterface(Bridge(), "Native")
        setContentView(web)

        val html = resources.openRawResource(R.raw.editor_page).bufferedReader().use { it.readText() }
        web.loadDataWithBaseURL("file:///android_asset/editor/", html, "text/html", "utf-8", null)
    }

    inner class Bridge {
        @JavascriptInterface
        fun payload(): String = JSONObject()
            .put("name", file.name)
            .put("display", display)
            .put("content", content)
            .put("crlf", crlf)
            .toString()

        @JavascriptInterface
        fun save(text: String): String = try {
            val out = if (crlf) text.replace("\r\n", "\n").replace("\n", "\r\n") else text
            file.writeText(out)
            onSaved?.invoke(file)
            "ok"
        } catch (e: Exception) { e.toString() }

        @JavascriptInterface
        fun copy(text: String) {
            val cm = getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("ManzShell", text))
        }

        @JavascriptInterface
        fun paste(): String {
            val cm = getSystemService(ClipboardManager::class.java)
            val clip = cm.primaryClip ?: return ""
            if (clip.itemCount == 0) return ""
            return clip.getItemAt(0).coerceToText(this@EditorActivity)?.toString() ?: ""
        }

        @JavascriptInterface
        fun close() { runOnUiThread { finish() } }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("window.requestClose && window.requestClose()", null)
    }

    override fun finish() {
        // tutup keyboard dulu supaya layar di belakang tidak loncat
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(window.decorView.windowToken, 0)
        super.finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    override fun onDestroy() {
        try { web.destroy() } catch (_: Exception) {}
        super.onDestroy()
    }
}
