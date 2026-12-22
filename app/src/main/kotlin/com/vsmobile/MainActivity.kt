package com.vsmobile

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private enum class Page { TERM, FILES, PORTS, SETTINGS }

    private lateinit var installer: Installer
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("vs", MODE_PRIVATE) }
    private var storagePromptShown = false

    private val screens = mutableListOf<TerminalScreen>()
    private var activeTerm: TerminalScreen? = null
    private var files: FileManagerScreen? = null
    private var ports: PortScreen? = null
    private var page = Page.TERM
    private var content: FrameLayout? = null
    private var tabsRow: LinearLayout? = null
    private var pageBtns = mapOf<Page, TextView>()
    private var pingBadge: TextView? = null
    @Volatile private var pingOn = false
    private var pingThread: Thread? = null
    private val windows = mutableListOf<TermWindow>()
    private var canvas: TermCanvas? = null
    private var termPage: LinearLayout? = null
    private var ctrlBtn: Button? = null
    private var altBtn: Button? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (prefs.getBoolean("keepscreen", false)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        installer = Installer(this)
        askPermissions()
        start()
        Thread {
            installer.cleanupLegacy()
            Updater.check()?.let { info -> ui.post { offerUpdate(info) } }
        }.start()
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

    override fun onResume() {
        super.onResume()
        if (storagePromptShown) { storagePromptShown = false; return }   // tunggu layar izin file selesai dulu
        if (pingBadge != null) startPing()
        if (prefs.getBoolean("askedBattery", false)) return
        prefs.edit().putBoolean("askedBattery", true).apply()
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) openBatterySettings()
    }

    override fun onPause() {
        stopPing()
        super.onPause()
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

    // ---------- Alur utama ----------
    private fun start() {
        if (installer.rootfsReady()) showMain() else showPicker()
    }

    private fun toolBtn(label: String, bg: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(dp(13), dp(8), dp(13), dp(8))
        background = Ui.rounded(this@MainActivity, bg, 10)
        setOnClickListener { onClick() }
    }

    private fun showMain() {
        stopPing()
        startForegroundService(Intent(this, ProotService::class.java))

        screens.clear(); windows.clear()
        val cv = TermCanvas(this)
        canvas = cv
        for (e in TermStore.entries.toList()) addWindow(makeScreen(e))
        if (screens.isEmpty()) addWindow(makeScreen(TermStore.add()))
        activeTerm = screens.last()
        files = FileManagerScreen(this, installer.rootfs) { path ->
            activeTerm?.run("cd '" + path.replace("'", "'\\''") + "'")
            showPage(Page.TERM)
        }
        ports = PortScreen(this)
        TermStore.onMods = { runOnUiThread { repaintMods() } }
        termPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(FrameLayout(this@MainActivity).apply {
                addView(cv, FrameLayout.LayoutParams(-1, -1))
                addView(buildZoomBar(cv), FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                    setMargins(0, dp(6), dp(6), 0)
                })
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(buildKeysBar())
        }

        val gap = { LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dp(6), 0) } }
        val addBtn = toolBtn("＋", Ui.ACCENT) { addTerminal() }
        val filesBtn = toolBtn("📁 File", Ui.CHIP) { showPage(Page.FILES) }
        val portsBtn = toolBtn("🔌 Port", Ui.CHIP) { showPage(Page.PORTS) }
        val setBtn = toolBtn("⚙", Ui.CHIP) { showPage(Page.SETTINGS) }
        pageBtns = mapOf(Page.FILES to filesBtn, Page.PORTS to portsBtn, Page.SETTINGS to setBtn)
        val badge = TextView(this).apply {
            text = "● …"; textSize = 13f; setTextColor(Color.parseColor(Ui.MUTED))
            setPadding(dp(10), dp(8), dp(6), dp(8))
            setOnClickListener { showPingDetail() }
        }
        pingBadge = badge

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            addView(addBtn, gap()); addView(filesBtn, gap()); addView(portsBtn, gap()); addView(setBtn, gap())
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(badge)
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), 0, dp(8), dp(6))
        }
        tabsRow = row
        val strip = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }

        val c = FrameLayout(this)
        content = c

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(Ui.BG))
            fitsSystemWindows = true
            addView(bar)
            addView(strip)
            addView(c, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        showPage(Page.TERM)
        startPing()
    }

    // ---------- Jendela terminal ----------
    private fun addWindow(s: TerminalScreen) {
        screens.add(s)
        val cv = canvas ?: return
        val w = TermWindow(this, s, cv, { focusWindow(it) }, { confirmClose(it.screen) })
        windows.add(w)
        cv.addView(w, FrameLayout.LayoutParams(-2, -2))
        w.applyGeometry()
    }

    private fun focusWindow(w: TermWindow) {
        activeTerm = w.screen
        w.bringToFront()
        windows.forEach { it.setActive(it === w) }
        canvas?.active = w
        canvas?.relayout()
        rebuildTabs()
    }

    private fun centerWindow(s: TerminalScreen) {
        val cv = canvas ?: return
        cv.post { windows.firstOrNull { it.screen === s }?.let { cv.centerOn(it) } }
    }

    private fun buildZoomBar(cv: TermCanvas): View {
        val percent = Ui.chip(this, "${(TermStore.zoom * 100).toInt()}%") { cv.resetView() }
        cv.onCameraChanged = { percent.text = "${(TermStore.zoom * 100).toInt()}%" }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(Ui.chip(this@MainActivity, "−") { cv.zoomBy(0.8f, cv.width / 2f, cv.height / 2f) })
            addView(percent, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(4), 0, dp(4), 0) })
            addView(Ui.chip(this@MainActivity, "+") { cv.zoomBy(1.25f, cv.width / 2f, cv.height / 2f) })
        }
    }

    private fun repaintMods() {
        ctrlBtn?.background = Ui.rounded(this, if (TermStore.ctrl) Ui.ACCENT else Ui.CHIP, 8)
        altBtn?.background = Ui.rounded(this, if (TermStore.alt) Ui.ACCENT else Ui.CHIP, 8)
    }

    private fun buildKeysBar(): View {
        val keys = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        fun add(b: Button) = keys.addView(b, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(3), 0, dp(3), 0) })
        add(Ui.chip(this, "ESC") { activeTerm?.send("\u001b") })
        add(Ui.chip(this, "TAB") { activeTerm?.send("\t") })
        ctrlBtn = Ui.chip(this, "CTRL") { TermStore.ctrl = !TermStore.ctrl; repaintMods() }; add(ctrlBtn!!)
        altBtn = Ui.chip(this, "ALT") { TermStore.alt = !TermStore.alt; repaintMods() }; add(altBtn!!)
        add(Ui.chip(this, "←") { activeTerm?.arrow('D') })
        add(Ui.chip(this, "↓") { activeTerm?.arrow('B') })
        add(Ui.chip(this, "↑") { activeTerm?.arrow('A') })
        add(Ui.chip(this, "→") { activeTerm?.arrow('C') })
        for (c in listOf("-", "/", "|", "~", ":", "_")) add(Ui.chip(this, c) { activeTerm?.send(c) })
        return HorizontalScrollView(this).apply {
            addView(keys); isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor(Ui.PANEL))
        }
    }

    private fun makeScreen(e: TermStore.Entry): TerminalScreen {
        val s = TerminalScreen(this, e) { done -> onTerminalExit(done) }
        s.build()
        return s
    }

    private fun addTerminal() {
        val s = makeScreen(TermStore.add())
        addWindow(s)
        activeTerm = s
        showPage(Page.TERM)
        centerWindow(s)
    }

    private fun onTerminalExit(s: TerminalScreen) {
        windows.firstOrNull { it.screen === s }?.let { canvas?.removeView(it); windows.remove(it) }
        TermStore.remove(s.entry)
        screens.remove(s)
        if (screens.isEmpty()) addWindow(makeScreen(TermStore.add()))
        if (activeTerm === s || activeTerm == null) activeTerm = screens.last()
        if (content != null) showPage(page)
    }

    private fun confirmClose(s: TerminalScreen) {
        AlertDialog.Builder(this).setTitle("Tutup ${s.title}?")
            .setMessage("Proses yang sedang jalan di terminal ini akan berhenti.")
            .setPositiveButton("Tutup") { _, _ -> onTerminalExit(s) }
            .setNegativeButton("Batal", null).show()
    }

    private fun showPage(p: Page) {
        page = p
        val c = content ?: return
        if (p != Page.TERM) getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(c.windowToken, 0)
        c.removeAllViews()
        val term = activeTerm ?: screens.first().also { activeTerm = it }
        val v: View = when (p) {
            Page.TERM -> termPage!!
            Page.FILES -> files!!.view()
            Page.PORTS -> ports!!.view()
            Page.SETTINGS -> makeSettings()
        }
        c.addView(v, FrameLayout.LayoutParams(-1, -1))
        when (p) {
            Page.TERM -> { windows.firstOrNull { it.screen === term }?.let { focusWindow(it) }; term.onShown() }
            Page.FILES -> files!!.refresh()
            Page.PORTS -> ports!!.onShown()
            else -> {}
        }
        pageBtns.forEach { (pg, btn) -> btn.background = Ui.rounded(this, if (pg == p) Ui.ACCENT else Ui.CHIP, 10) }
        rebuildTabs()
    }

    private fun rebuildTabs() {
        val row = tabsRow ?: return
        row.removeAllViews()
        for (s in screens) {
            val active = page == Page.TERM && s === activeTerm
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.rounded(this@MainActivity, if (active) Ui.ACCENT else Ui.CHIP, 14)
                setPadding(dp(14), dp(6), dp(4), dp(6))
            }
            chip.addView(TextView(this).apply {
                text = s.title; textSize = 13f; setTextColor(Color.WHITE)
                setOnClickListener { activeTerm = s; showPage(Page.TERM); centerWindow(s) }
            })
            chip.addView(TextView(this).apply {
                text = "✕"; textSize = 13f
                setTextColor(Color.parseColor(if (active) "#e9ddff" else Ui.MUTED))
                setPadding(dp(10), dp(2), dp(10), dp(2))
                setOnClickListener { confirmClose(s) }
            })
            row.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dp(6), 0) })
        }
    }

    private fun makeSettings(): View = SettingsScreen(
        this, installer,
        onFont = { sp -> prefs.edit().putInt("termFont", sp).apply(); screens.forEach { it.refreshFont() } },
        onRestartTerminal = { activeTerm?.restart(); showPage(Page.TERM) },
        onWakelock = { startForegroundService(Intent(this, ProotService::class.java)) },
        onBattery = { openBatterySettings() },
        onChangeDistro = { showPicker() },
        onUpdate = {
            Thread {
                val info = Updater.check()
                ui.post {
                    if (info != null) offerUpdate(info)
                    else Toast.makeText(this, "Sudah versi terbaru (b${BuildConfig.VERSION_CODE})", Toast.LENGTH_SHORT).show()
                }
            }.start()
        }
    ).build()

    private fun leaveMain() {
        stopPing()
        pingBadge = null; content = null; tabsRow = null
        screens.clear(); windows.clear(); activeTerm = null; files = null; ports = null
        canvas = null; termPage = null; ctrlBtn = null; altBtn = null
        TermStore.onMods = null
    }

    // ---------- Ping ke router ----------
    private fun startPing() {
        if (pingOn) return
        pingOn = true
        pingThread = Thread {
            while (pingOn) {
                val gw = NetInfo.gateway(this)
                val ms = NetInfo.ping(gw ?: "1.1.1.1")
                ui.post { updateBadge(ms, gw == null) }
                try { Thread.sleep(3000) } catch (_: InterruptedException) { break }
            }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun stopPing() {
        pingOn = false
        pingThread?.interrupt()
        pingThread = null
    }

    private fun updateBadge(ms: Int?, internetFallback: Boolean) {
        val b = pingBadge ?: return
        val color = when {
            ms == null -> Ui.RED
            ms < 50 -> Ui.GREEN
            ms < 150 -> Ui.YELLOW
            else -> Ui.RED
        }
        b.text = (if (ms == null) "● timeout" else "● $ms ms") + (if (internetFallback) " (net)" else "")
        b.setTextColor(Color.parseColor(color))
    }

    private fun showPingDetail() {
        Toast.makeText(this, "Mengukur...", Toast.LENGTH_SHORT).show()
        Thread {
            val gw = NetInfo.gateway(this)
            val r = gw?.let { NetInfo.ping(it) }
            val n = NetInfo.ping("1.1.1.1")
            val ip = NetInfo.localIp()
            fun f(v: Int?) = if (v == null) "timeout" else "$v ms"
            val msg = (if (gw != null) "Router ($gw): ${f(r)}" else "Router: tidak ada Wi-Fi aktif") +
                "\nInternet (1.1.1.1): ${f(n)}\nIP HP: ${ip ?: "-"}"
            ui.post { AlertDialog.Builder(this).setTitle("Koneksi").setMessage(msg).setPositiveButton("OK", null).show() }
        }.start()
    }

    // ---------- Pilih & pasang distro ----------
    private fun pickerColumn() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(56), dp(24), dp(24))
    }

    private fun showPicker() {
        leaveMain()
        setContentView(pickerColumn().apply {
            addView(TextView(this@MainActivity).apply { text = "Memuat daftar distro..."; textSize = 16f })
        })
        Thread {
            try { val m = fetchManifest(); ui.post { renderPicker(m) } }
            catch (e: Throwable) { ui.post { renderPickerError(e) } }
        }.start()
    }

    private fun renderPickerError(e: Throwable) {
        val col = pickerColumn()
        col.addView(TextView(this).apply { text = "Gagal memuat daftar distro"; textSize = 20f })
        col.addView(TextView(this).apply { text = e.toString(); setPadding(0, dp(8), 0, dp(8)) })
        col.addView(TextView(this).apply {
            text = "Pastikan internet aktif dan workflow \"Build Assets\" di GitHub sudah dijalankan."
            setPadding(0, 0, 0, dp(16))
        })
        col.addView(Button(this).apply { text = "Coba lagi"; setOnClickListener { showPicker() } })
        if (installer.rootfsReady()) col.addView(Button(this).apply { text = "Kembali"; setOnClickListener { start() } })
        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun renderPicker(m: AssetManifest) {
        val col = pickerColumn()
        col.addView(TextView(this).apply { text = "Pilih distro"; textSize = 24f })
        col.addView(TextView(this).apply {
            text = "Linux lengkap dengan apt. Diunduh sekali, setelah itu bisa dipakai offline."
            setPadding(0, dp(8), 0, dp(16))
        })
        m.distros.forEach { d ->
            col.addView(Button(this).apply {
                text = "${d.label}  (${d.sizeMb} MB)"
                setOnClickListener { confirmInstall(m, d) }
            })
        }
        if (installer.rootfsReady()) col.addView(Button(this).apply { text = "Kembali"; setOnClickListener { start() } })
        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun confirmInstall(m: AssetManifest, d: Distro) {
        val old = if (installer.rootfsReady()) "\n\nDistro lama dan isinya (/root, paket yang terpasang) akan dihapus. Folder workspace tidak ikut terhapus." else ""
        AlertDialog.Builder(this).setTitle("Pasang ${d.label}?")
            .setMessage("Unduh sekitar ${d.sizeMb} MB." + old)
            .setPositiveButton("Pasang") { _, _ -> doInstall(m, d) }
            .setNegativeButton("Batal", null).show()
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

    private fun doInstall(m: AssetManifest, d: Distro) {
        stopService(Intent(this, ProotService::class.java))
        TermStore.killAll()
        leaveMain()
        val (tv, pb) = showProgress()
        Thread {
            try {
                installer.install(d) { msg, pct -> ui.post { tv.text = msg; pb.progress = pct } }
                ui.post { keepScreenPerPref(); start() }
            } catch (e: Throwable) {
                ui.post {
                    keepScreenPerPref()
                    AlertDialog.Builder(this).setTitle("Gagal")
                        .setMessage("$e\n\nUnduhan yang sudah masuk disimpan, pilih distro lagi untuk melanjutkan.")
                        .setPositiveButton("OK", null).show()
                    showPicker()
                }
            }
        }.start()
    }

    private fun keepScreenPerPref() {
        if (prefs.getBoolean("keepscreen", false)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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

    override fun onBackPressed() {
        if (content != null) {
            if (page == Page.FILES && files?.goUp() == true) return
            if (page != Page.TERM) { showPage(Page.TERM); return }
        }
        moveTaskToBack(true)
    }
}
