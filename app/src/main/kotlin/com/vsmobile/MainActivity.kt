package com.vsmobile

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private lateinit var installer: Installer
    private val ui = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var term: TerminalScreen? = null
    private var storagePromptShown = false
    private var loginTries = 0

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        installer = Installer(this)
        askPermissions()
        start()
        Thread { Updater.check()?.let { info -> ui.post { offerUpdate(info) } } }.start()
    }

    private fun askPermissions() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        val sp = getSharedPreferences("vs", MODE_PRIVATE)
        if (sp.getBoolean("askedStorage", false)) return
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) {
                sp.edit().putBoolean("askedStorage", true).apply()
                storagePromptShown = true
                Toast.makeText(this, "Aktifkan 'Izinkan akses semua file' supaya bisa buka file lokal", Toast.LENGTH_LONG).show()
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
                } catch (_: Exception) {}
            }
        } else {
            sp.edit().putBoolean("askedStorage", true).apply()
            storagePromptShown = true
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 2)
        }
    }

    // ---------- Background / baterai ----------
    override fun onResume() {
        super.onResume()
        if (storagePromptShown) { storagePromptShown = false; return }   // tunggu layar izin file selesai dulu
        val sp = getSharedPreferences("vs", MODE_PRIVATE)
        if (sp.getBoolean("askedBattery", false)) return
        sp.edit().putBoolean("askedBattery", true).apply()
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) openBatterySettings()
    }

    private fun openBatterySettings() {
        val pm = getSystemService(PowerManager::class.java)
        try {
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                Toast.makeText(this, "Sudah dikecualikan dari penghemat baterai", Toast.LENGTH_SHORT).show()
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } else {
                Toast.makeText(this, "Pilih 'Izinkan' supaya VS Mobile tidak dimatikan di background", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
        }
    }

    // ---------- Mode ----------
    private fun mode(): String? = getSharedPreferences("vs", MODE_PRIVATE).getString("mode", null)
    private fun setMode(m: String) { getSharedPreferences("vs", MODE_PRIVATE).edit().putString("mode", m).apply() }
    private fun withCs() = mode() == "vscode"

    private fun start() {
        if (mode() == null && installer.ready()) setMode("vscode")   // pengguna lama
        if (!android.os.Process.is64Bit()) setMode("terminal")       // VS Code hanya untuk 64-bit
        when (mode()) {
            null -> showModePicker()
            "terminal" -> if (installer.rootfsReady()) startTerminal() else showPicker()
            else -> when {
                installer.ready() -> startServer()
                installer.rootfsReady() -> ensureCodeServer()
                else -> showPicker()
            }
        }
    }

    private fun showModePicker() {
        releaseWeb(); term = null
        val col = pickerColumn()
        col.addView(TextView(this).apply { text = "Mau pakai apa?"; textSize = 24f })
        col.addView(TextView(this).apply {
            text = "Terminal: Linux (bash) langsung, ringan di RAM. VS Code: editor lengkap lewat code-server, jauh lebih berat."
            setPadding(0, dp(8), 0, dp(16))
        })
        col.addView(Button(this).apply {
            text = "Terminal saja (ringan)"
            setOnClickListener { setMode("terminal"); start() }
        })
        if (android.os.Process.is64Bit()) col.addView(Button(this).apply {
            text = "VS Code (code-server, berat)"
            setOnClickListener { setMode("vscode"); start() }
        }) else col.addView(TextView(this).apply {
            text = "VS Code hanya tersedia di HP 64-bit."
            setPadding(0, dp(8), 0, 0)
        })
        if (mode() != null) col.addView(Button(this).apply { text = "Kembali"; setOnClickListener { start() } })
        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun startTerminal() {
        releaseWeb()
        startForegroundService(Intent(this, ProotService::class.java).putExtra("terminal", true))
        val t = TerminalScreen(this) { showMenu() }
        term = t
        setContentView(t.build())
    }

    /** Hentikan tampilan sekarang (server/terminal) sebelum ganti distro atau mode. */
    private fun leaveCurrent() {
        releaseWeb()
        term = null
        TerminalScreen.kill()
        stopService(Intent(this, ProotService::class.java))
    }

    private fun showProgress(): Pair<TextView, ProgressBar> {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val tv = TextView(this).apply { textSize = 16f; text = "Menyiapkan..." }
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(96), dp(24), dp(24))
            addView(tv); addView(pb)
        })
        return tv to pb
    }

    private fun ensureCodeServer() {
        releaseWeb(); term = null
        val (tv, pb) = showProgress()
        Thread {
            try {
                val m = fetchManifest()
                if (!installer.codeServerUpToDate(m))
                    installer.installCodeServer(m) { msg, pct -> ui.post { tv.text = msg; pb.progress = pct } }
                ui.post { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); start() }
            } catch (e: Throwable) {
                ui.post { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); renderPickerError(e) }
            }
        }.start()
    }

    // ---------- Pilih distro ----------
    private fun showPicker() {
        releaseWeb(); term = null
        setContentView(TextView(this).apply {
            text = "Memuat daftar distro..."; textSize = 16f
            setPadding(dp(24), dp(96), dp(24), dp(24))
        })
        Thread {
            try {
                val m = fetchManifest()
                ui.post { renderPicker(m) }
            } catch (e: Throwable) {
                ui.post { renderPickerError(e) }
            }
        }.start()
    }

    private fun pickerColumn() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(56), dp(20), dp(20))
    }

    private fun renderPickerError(e: Throwable) {
        val col = pickerColumn()
        col.addView(TextView(this).apply { text = "Gagal memuat daftar distro"; textSize = 22f })
        col.addView(TextView(this).apply {
            text = "$e\n\nPastikan internet aktif dan workflow \"Build Assets\" di GitHub sudah dijalankan."
            setPadding(0, dp(8), 0, dp(16))
        })
        col.addView(Button(this).apply { text = "Coba lagi"; setOnClickListener { showPicker() } })
        if (installer.rootfsReady()) col.addView(Button(this).apply { text = "Kembali"; setOnClickListener { start() } })
        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun renderPicker(m: AssetManifest) {
        val col = pickerColumn()
        col.addView(TextView(this).apply { text = "Pilih distro Linux"; textSize = 24f })
        val csNote = if (!withCs() || installer.codeServerUpToDate(m)) "" else " Download pertama juga mengambil code-server (~${m.csSizeMb} MB)."
        col.addView(TextView(this).apply {
            text = "Distro diunduh dari internet saat dipilih, lalu otomatis diekstrak dan arsipnya dihapus.$csNote Project, /sdcard, settings & extension tidak ikut terhapus saat ganti distro."
            setPadding(0, dp(8), 0, dp(16))
        })
        for (d in m.distros) {
            col.addView(Button(this).apply {
                text = "${d.label}   (~${d.sizeMb} MB)"
                setOnClickListener { confirmInstall(m, d) }
            })
        }
        if (installer.rootfsReady()) col.addView(Button(this).apply {
            text = "Kembali"
            setOnClickListener { start() }
        })
        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun confirmInstall(m: AssetManifest, d: Distro) {
        val cm = getSystemService(ConnectivityManager::class.java)
        val metered = try { cm.isActiveNetworkMetered } catch (_: Exception) { false }
        val sb = StringBuilder("Download sekitar ${d.sizeMb} MB")
        if (withCs() && !installer.codeServerUpToDate(m)) sb.append(" + code-server ${m.csSizeMb} MB")
        sb.append(".")
        if (metered) sb.append("\n\nKamu sedang pakai data seluler.")
        if (installer.installedId() != null)
            sb.append("\n\nDistro lama (paket yang kamu install di dalamnya) akan dihapus. Project, /sdcard, settings & extension tetap aman.")
        AlertDialog.Builder(this)
            .setTitle("Pasang ${d.label}?")
            .setMessage(sb.toString())
            .setPositiveButton("Download") { _, _ -> doInstall(m, d) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun doInstall(m: AssetManifest, d: Distro) {
        stopService(Intent(this, ProotService::class.java))
        TerminalScreen.kill()
        releaseWeb(); term = null
        val (tv, pb) = showProgress()
        Thread {
            try {
                installer.install(m, d, withCs()) { msg, pct -> ui.post { tv.text = msg; pb.progress = pct } }
                ui.post { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); start() }
            } catch (e: Throwable) {
                ui.post {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    AlertDialog.Builder(this).setTitle("Gagal")
                        .setMessage("$e\n\nUnduhan yang sudah masuk disimpan, pilih distro lagi untuk melanjutkan.")
                        .setPositiveButton("OK", null).show()
                    showPicker()
                }
            }
        }.start()
    }

    // ---------- Server + WebView ----------
    private fun startServer() {
        startForegroundService(Intent(this, ProotService::class.java))
        showWeb()
    }

    private fun releaseWeb() {
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        web = null
    }

    private fun showWeb() {
        releaseWeb()
        loginTries = 0
        val pw = ProotService.password(this)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#1e1e1e")) }
        val loading = TextView(this).apply {
            text = "Menyalakan code-server…\n(pertama kali bisa 10-30 detik)"
            setTextColor(Color.WHITE); gravity = Gravity.CENTER
        }
        val w = WebView(this)
        web = w
        w.setBackgroundColor(Color.parseColor("#1e1e1e"))
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.settings.allowFileAccess = false
        w.settings.useWideViewPort = true
        w.webChromeClient = WebChromeClient()
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String) {
                if (loading.parent != null) root.removeView(loading)
                applyZoom(v)
                if (url.contains("/login")) {
                    if (loginTries++ < 3) v.evaluateJavascript(
                        "(function(){var p=document.querySelector('input[type=password]');" +
                            "if(p&&p.form){p.value='$pw';p.form.submit();}})()", null)
                } else loginTries = 0
            }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (r.url.host == "127.0.0.1" || r.url.host == "localhost") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, r.url)) } catch (_: Exception) {}
                return true
            }
        }
        root.addView(w, FrameLayout.LayoutParams(-1, -1))
        root.addView(loading, FrameLayout.LayoutParams(-1, -1))
        val menu = TextView(this).apply {
            text = "⋮"; textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#66000000")) }
            setOnClickListener { showMenu() }
        }
        root.addView(menu, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(40), dp(6), 0)
        })
        setContentView(root)

        Thread {
            var ok = false
            for (i in 1..180) {
                try {
                    val c = URL("http://127.0.0.1:8080/healthz").openConnection() as HttpURLConnection
                    c.connectTimeout = 1000; c.readTimeout = 1000
                    if (c.responseCode == 200) { ok = true; break }
                } catch (_: Exception) {}
                if (i > 8 && !ProotService.isAlive()) break
                Thread.sleep(1000)
            }
            ui.post { if (ok) w.loadUrl("http://127.0.0.1:8080/") else showLog("Server gagal jalan") }
        }.start()
    }

    private fun showMenu() {
        val acts = mutableListOf<Pair<String, () -> Unit>>()
        if (mode() == "terminal") {
            acts += "Sesi baru" to { term?.restart(); Unit }
            acts += "Ukuran font" to { term?.showFontDialog(); Unit }
        } else {
            acts += "Restart server" to {
                releaseWeb()
                stopService(Intent(this, ProotService::class.java))
                ui.postDelayed({ startServer() }, 2000)
                Unit
            }
            acts += "Zoom tampilan" to { showZoomDialog() }
            acts += "Lihat log" to { showLog("Log server") }
        }
        acts += "Ganti distro" to { leaveCurrent(); showPicker() }
        acts += "Ganti mode" to { leaveCurrent(); showModePicker() }
        acts += "Baterai & background" to { openBatterySettings() }
        acts += "Cek update" to {
            Thread {
                val info = Updater.check()
                ui.post {
                    if (info != null) offerUpdate(info)
                    else Toast.makeText(this, "Sudah versi terbaru (b${BuildConfig.VERSION_CODE})", Toast.LENGTH_SHORT).show()
                }
            }.start()
            Unit
        }
        AlertDialog.Builder(this)
            .setItems(acts.map { it.first }.toTypedArray()) { _, i -> acts[i].second() }
            .show()
    }

    // ---------- Zoom ----------
    private fun zoomPct() = getSharedPreferences("vs", MODE_PRIVATE).getInt("zoom", 100)

    /** Zoom lewat meta viewport: <100% = tampilan lebih kecil (layout lebih lebar), >100% = lebih besar. */
    private fun applyZoom(v: WebView? = web) {
        val w = v ?: return
        val s = zoomPct() / 100.0
        val widthDp = Math.round(resources.displayMetrics.widthPixels / resources.displayMetrics.density / s)
        val content = "width=$widthDp,initial-scale=$s,minimum-scale=$s,maximum-scale=$s,user-scalable=no"
        w.evaluateJavascript(
            "(function(){var m=document.querySelector('meta[name=viewport]');" +
                "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}" +
                "m.setAttribute('content','$content');" +
                "window.dispatchEvent(new Event('resize'));})()", null)
    }

    private fun showZoomDialog() {
        val minPct = 40; val stepPct = 5
        val label = TextView(this).apply { textSize = 20f; gravity = Gravity.CENTER; text = "${zoomPct()}%" }
        val bar = SeekBar(this).apply {
            max = (150 - minPct) / stepPct
            progress = (zoomPct() - minPct) / stepPct
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    val pct = minPct + p * stepPct
                    label.text = "$pct%"
                    if (fromUser) {
                        getSharedPreferences("vs", MODE_PRIVATE).edit().putInt("zoom", pct).apply()
                        applyZoom()
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(8))
            addView(label); addView(bar)
            addView(TextView(this@MainActivity).apply {
                text = "Geser ke kiri = tampilan lebih kecil, ke kanan = lebih besar."
                textSize = 12f; setPadding(0, dp(8), 0, 0)
            })
        }
        AlertDialog.Builder(this).setTitle("Zoom tampilan").setView(box)
            .setNeutralButton("Reset 100%") { _, _ ->
                getSharedPreferences("vs", MODE_PRIVATE).edit().putInt("zoom", 100).apply()
                applyZoom()
            }
            .setPositiveButton("OK", null).show()
    }

    private fun showLog(title: String) {
        val f = ProotService.logFile(this)
        val t = if (f.exists()) f.readText().takeLast(6000) else "(kosong)"
        val tv = TextView(this).apply { text = t; setTextIsSelectable(true); setPadding(dp(16), dp(8), dp(16), dp(8)); textSize = 11f }
        AlertDialog.Builder(this).setTitle(title).setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("OK", null).show()
    }

    // ---------- Update ----------
    private fun offerUpdate(info: Updater.Info) {
        AlertDialog.Builder(this)
            .setTitle("Update ${info.tag} tersedia")
            .setMessage("Versi sekarang: b${BuildConfig.VERSION_CODE}. Ukuran besar, sebaiknya pakai WiFi atau sinyal bagus.")
            .setPositiveButton("Download & install") { _, _ -> downloadUpdate(info) }
            .setNegativeButton("Nanti", null)
            .show()
    }

    private fun downloadUpdate(info: Updater.Info) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Izinkan 'install app tidak dikenal' untuk VS Mobile, lalu coba lagi", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val tv = TextView(this).apply { text = "Mengunduh… 0%"; setPadding(dp(24), dp(16), dp(24), dp(16)) }
        val dlg = AlertDialog.Builder(this).setTitle("Update ${info.tag}").setView(tv).setCancelable(false).show()
        Thread {
            try {
                val f = Updater.download(this, info) { p -> ui.post { tv.text = "Mengunduh… $p%" } }
                ui.post { dlg.dismiss(); Updater.install(this, f) }
            } catch (e: Throwable) {
                ui.post { dlg.dismiss(); Toast.makeText(this, "Gagal: $e", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { moveTaskToBack(true) }
}
