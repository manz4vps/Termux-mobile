package com.vsmobile

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.customview.widget.ViewDragHelper
import androidx.drawerlayout.widget.DrawerLayout

class MainActivity : Activity() {
    private enum class Page { TERM, FILES, VPS, PORTS, SETTINGS }

    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("vs", MODE_PRIVATE) }
    private var storagePromptShown = false

    private var host: TermHost? = null
    private var files: FileManagerScreen? = null
    private var ports: PortScreen? = null
    private var vps: SftpScreen? = null
    private var page = Page.TERM
    private var drawer: DrawerLayout? = null
    private var termColumn: View? = null
    private var pageHost: View? = null
    private var pageContent: FrameLayout? = null
    private var pageTitle: TextView? = null
    private var sessionBox: LinearLayout? = null
    private var placesBox: LinearLayout? = null
    private var pingText: TextView? = null
    private var ctrlBtn: Button? = null
    private var altBtn: Button? = null
    @Volatile private var pingOn = false
    private var pingThread: Thread? = null
    private var inMain = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun col(hex: String) = Color.parseColor(hex)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (prefs.getBoolean("keepscreen", false)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Themes.apply(this)
        window.statusBarColor = Themes.current(this).bg
        window.navigationBarColor = Themes.current(this).bg
        if (packageName != Termux.PACKAGE) {
            setContentView(TextView(this).apply {
                text = "Paket app harus ${Termux.PACKAGE}, sekarang $packageName.\nBuild ulang dengan applicationId yang benar."
                setTextColor(Color.WHITE); setPadding(dp(24), dp(80), dp(24), dp(24))
            })
            return
        }
        askStoragePermission()
        handleIntent(intent)
        if (Termux.isInstalled()) showMain() else showInstaller(false)
        Thread {
            try { Updater.check()?.let { info -> ui.post { offerUpdate(info) } } } catch (_: Exception) {}
        }.start()
    }

    // ---------- Perintah dari shell (termux-setup-storage) ----------
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        val it = i ?: return
        if (!it.getBooleanExtra("setup_storage", false)) return
        it.removeExtra("setup_storage")
        if (Build.VERSION.SDK_INT < 23 ||
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            Termux.setupStorage()
            files?.reloadIfShown()
        } else {
            storagePromptShown = true
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 2)
        }
    }

    // ---------- Izin ----------
    private fun askStoragePermission() {
        if (Build.VERSION.SDK_INT < 23) { Termux.setupStorage(); return }
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            Termux.setupStorage(); return
        }
        if (prefs.getBoolean("askedStorage", false)) return
        prefs.edit().putBoolean("askedStorage", true).apply()
        storagePromptShown = true
        requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 2)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 2 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            Termux.setupStorage()
            files?.reloadIfShown()
        }
    }

    private fun toggleFloating() {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            prefs.edit().putBoolean("floating", true).apply()
            Toast.makeText(this, "Izinkan 'Tampil di atas aplikasi lain', lalu kembali", Toast.LENGTH_LONG).show()
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:$packageName")))
            return
        }
        val on = !prefs.getBoolean("floating", false)
        prefs.edit().putBoolean("floating", on).apply()
        Toast.makeText(this, if (on) "Aktif: bulatan muncul saat aplikasi diminimize" else "Jendela mengambang dimatikan", Toast.LENGTH_LONG).show()
        if (on) moveTaskToBack(true)
    }

    override fun onStop() {
        super.onStop()
        if (inMain && !isFinishing && prefs.getBoolean("floating", false) &&
            android.provider.Settings.canDrawOverlays(this)) Floating.showBubble(applicationContext)
    }

    override fun onResume() {
        super.onResume()
        Floating.hide()
        host?.sync() // ambil lagi sesi dari jendela mengambang
        files?.reloadIfShown()
        if (storagePromptShown) { storagePromptShown = false; return }
        if (inMain) startPing()
        if (!inMain || prefs.getBoolean("askedBattery", false)) return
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
                Toast.makeText(this, "Pilih 'Izinkan' supaya ManzShell tidak dimatikan di background", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        } catch (_: Exception) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
        }
    }

    // ---------- Pasang sistem Termux ----------
    private fun leaveMain() {
        stopPing()
        inMain = false
        host = null; files = null; ports = null
        drawer = null; termColumn = null; pageHost = null; pageContent = null; pageTitle = null
        sessionBox = null; pingText = null; ctrlBtn = null; altBtn = null
        TermStore.onMods = null
    }

    private fun showInstaller(wipe: Boolean) {
        leaveMain()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val tv = TextView(this).apply { textSize = 15f; text = "Menyiapkan..."; setTextColor(col(Ui.TEXT)) }
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(col(Ui.BG))
            setPadding(dp(24), dp(96), dp(24), dp(24))
            addView(TextView(this@MainActivity).apply { text = "ManzShell"; textSize = 26f; setTextColor(Color.WHITE) })
            addView(TextView(this@MainActivity).apply {
                text = "Memasang sistem Termux (sekali saja, butuh internet)."
                setTextColor(col(Ui.MUTED)); setPadding(0, dp(6), 0, dp(24))
            })
            addView(tv); addView(pb)
        })
        Thread {
            try {
                if (wipe) { ui.post { tv.text = "Menghapus sistem lama..." }; Bootstrap.removePrefix() }
                val info = Bootstrap.fetchInfo()
                ui.post { tv.text = "Mengunduh sistem Termux (${info.sizeMb} MB)..." }
                Bootstrap.install(this, info) { msg, pct -> ui.post { tv.text = msg; pb.progress = pct } }
                ui.post { keepScreenPerPref(); showMain() }
            } catch (e: Throwable) {
                ui.post { keepScreenPerPref(); showInstallError(e) }
            }
        }.start()
    }

    private fun showInstallError(e: Throwable) {
        setContentView(ScrollView(this).apply {
            setBackgroundColor(col(Ui.BG))
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(80), dp(24), dp(24))
                addView(TextView(this@MainActivity).apply { text = "Gagal memasang sistem"; textSize = 22f; setTextColor(Color.WHITE) })
                addView(TextView(this@MainActivity).apply {
                    text = e.toString() + "\n\nUnduhan yang sudah masuk disimpan dan akan dilanjutkan."
                    setTextColor(col(Ui.MUTED)); setPadding(0, dp(10), 0, dp(20))
                })
                addView(Button(this@MainActivity).apply { text = "Coba lagi"; setOnClickListener { showInstaller(false) } })
            })
        })
    }

    private fun keepScreenPerPref() {
        if (prefs.getBoolean("keepscreen", false)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // ---------- Layar utama ----------
    private fun showMain() {
        leaveMain()
        inMain = true
        startForegroundService(Intent(this, TermService::class.java))
        Termux.setupStorage()
        Termux.installShims()

        val h = TermHost(this) { runOnUiThread { refreshSessions() } }
        host = h
        val termView = h.build()
        TermStore.onMods = { runOnUiThread { repaintMods() } }
        files = FileManagerScreen(this) { path ->
            h.run("cd '" + path.replace("'", "'\\''") + "'")
            showPage(Page.TERM)
        }
        ports = PortScreen(this)
        vps?.close(); vps = SftpScreen(this)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(termView, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(buildKeysBar())
        }
        termColumn = column

        // halaman File / Port / Setelan (muncul di atas terminal)
        val title = TextView(this).apply {
            textSize = 16f; setTextColor(Color.WHITE); setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        pageTitle = title
        val content = FrameLayout(this)
        pageContent = content
        val pageView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(col(Ui.BG))
            visibility = View.GONE
            isClickable = true
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(col(Ui.PANEL))
                addView(TextView(this@MainActivity).apply {
                    text = "‹"; textSize = 28f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                    setPadding(dp(16), 0, dp(12), dp(3))
                    setOnClickListener { showPage(Page.TERM) }
                })
                addView(title)
            }, LinearLayout.LayoutParams(-1, dp(48)))
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        pageHost = pageView

        // ping di pojok kanan atas: angkanya saja
        val ping = TextView(this).apply {
            textSize = 11f; text = "…ms"; setTextColor(col(Ui.MUTED)); alpha = 0.85f
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setShadowLayer(3f, 0f, 0f, Color.BLACK)
        }
        pingText = ping

        val contentFrame = FrameLayout(this).apply {
            addView(column, FrameLayout.LayoutParams(-1, -1))
            addView(pageView, FrameLayout.LayoutParams(-1, -1))
            addView(ping, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(2), dp(6), 0) })
        }

        val dl = DrawerLayout(this)
        drawer = dl
        dl.setScrimColor(0x99000000.toInt())
        dl.addView(contentFrame, DrawerLayout.LayoutParams(-1, -1))
        dl.addView(buildDrawerPanel(), DrawerLayout.LayoutParams(dp(280), -1, Gravity.START))
        dl.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(v: View) {
                getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(window.decorView.windowToken, 0)
                refreshSessions()
            }
            override fun onDrawerClosed(v: View) { if (page == Page.TERM) host?.onShown() }
        })
        enlargeEdge(dl)

        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Themes.current(this@MainActivity).bg)
            fitsSystemWindows = true
            addView(dl, FrameLayout.LayoutParams(-1, -1))
        })
        refreshSessions()
        showPage(Page.TERM)
        startPing()
        // panaskan WebView sekali supaya buka editor pertama tidak patah-patah
        ui.postDelayed({ try { android.webkit.WebView(applicationContext).destroy() } catch (_: Exception) {} }, 1500)
    }

    /** Perlebar area geser dari tepi kiri supaya gampang ditarik (dan tidak bentrok dengan gestur Back). */
    private fun enlargeEdge(dl: DrawerLayout) {
        try {
            val f = DrawerLayout::class.java.getDeclaredField("mLeftDragger")
            f.isAccessible = true
            val dragger = f.get(dl) as ViewDragHelper
            val e = ViewDragHelper::class.java.getDeclaredField("mEdgeSize")
            e.isAccessible = true
            e.setInt(dragger, (resources.displayMetrics.widthPixels * 0.18f).toInt())
        } catch (_: Throwable) {}
        if (Build.VERSION.SDK_INT >= 29) {
            dl.addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
                val h = b - t
                val half = dp(100)
                v.systemGestureExclusionRects = listOf(Rect(0, maxOf(0, h / 2 - half), dp(30), minOf(h, h / 2 + half)))
            }
        }
    }

    // ---------- Menu samping ----------
    private fun menuRow(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 15f; setTextColor(col(Ui.TEXT))
        setPadding(dp(20), dp(14), dp(20), dp(14))
        setOnClickListener { drawer?.closeDrawer(Gravity.START); onClick() }
    }

    private fun sectionLabel(t: String) = TextView(this).apply {
        text = t; textSize = 12f; setTextColor(col(Ui.ACCENT))
        setPadding(dp(20), dp(16), dp(20), dp(6))
    }

    private fun buildDrawerPanel(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(10))
            addView(ImageView(this@MainActivity).apply { setImageResource(R.drawable.ic_logo) }, LinearLayout.LayoutParams(dp(34), dp(34)))
            addView(TextView(this@MainActivity).apply {
                text = "ManzShell"; textSize = 18f; setTextColor(Color.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD); setPadding(dp(10), 0, 0, 0)
            })
        })
        val places = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        placesBox = places
        box.addView(places)
        box.addView(menuRow("⌨   Terminal") { showPage(Page.TERM) })
        val sessions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sessionBox = sessions
        box.addView(sessions, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(8), 0, dp(8), 0) })
        box.addView(Ui.chip(this, "＋  Sesi baru") {
            host?.newSession()
            showPage(Page.TERM)
            drawer?.closeDrawer(Gravity.START)
        }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(10), dp(16), dp(6)) })

        box.addView(menuRow("⭕   Jendela mengambang") { toggleFloating() })
        box.addView(menuRow("🔌   Port & proses") { showPage(Page.PORTS) })
        box.addView(menuRow("⚙   Pengaturan") { showPage(Page.SETTINGS) })
        box.addView(menuRow("🚪   Keluar") { confirmQuit() })

        return ScrollView(this).apply {
            setBackgroundColor(col(Ui.PANEL))
            isClickable = true
            addView(box)
        }
    }

    private fun placeRow(folder: Boolean, title: String, sub: String, onClick: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(9), dp(14), dp(9))
        addView(ImageView(this@MainActivity).apply { setImageDrawable(FileIcon(folder)) }, LinearLayout.LayoutParams(dp(40), dp(40)))
        addView(TextView(this@MainActivity).apply {
            text = if (sub.isEmpty()) title else "$title\n$sub"
            textSize = 14f; maxLines = 2; setTextColor(col(Ui.TEXT)); setPadding(dp(12), 0, 0, 0)
        })
        setOnClickListener { drawer?.closeDrawer(Gravity.START); onClick() }
    }

    private fun refreshPlaces() {
        val box = placesBox ?: return
        val fm = files ?: return
        box.removeAllViews()
        fun go(f: java.io.File) { fm.setDir(f); showPage(Page.FILES) }
        val sd = android.os.Environment.getExternalStorageDirectory()
        val used = try {
            android.os.StatFs(sd.path).let { "${100 - it.availableBytes * 100 / it.totalBytes}% digunakan" }
        } catch (_: Exception) { "" }
        box.addView(placeRow(true, "Penyimpanan Utama", used) { go(sd) })
        val server = vps?.target ?: NetInfo.sshTarget()
        box.addView(placeRow(false, server?.first ?: "Server SSH", server?.let { "port ${it.second}" } ?: "File VPS") { showPage(Page.VPS) })
    }

    private fun refreshSessions() {
        refreshPlaces()
        val b = sessionBox ?: return
        b.removeAllViews()
        val cur = host?.current
        for (e in TermStore.entries.toList()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                if (e === cur) background = Ui.rounded(this@MainActivity, Ui.CHIP, 10)
                setOnClickListener {
                    host?.open(e)
                    showPage(Page.TERM)
                    drawer?.closeDrawer(Gravity.START)
                }
            }
            row.addView(TextView(this).apply {
                text = (if (e === cur) "●  " else "○  ") + e.name
                textSize = 15f; gravity = Gravity.CENTER_VERTICAL
                setTextColor(col(if (e === cur) Ui.TEXT else Ui.MUTED))
                setPadding(dp(12), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, dp(46), 1f))
            row.addView(TextView(this).apply {
                text = "✕"; textSize = 15f; gravity = Gravity.CENTER; setTextColor(col(Ui.MUTED))
                setOnClickListener { confirmClose(e) }
            }, LinearLayout.LayoutParams(dp(46), dp(46)))
            b.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun confirmClose(e: TermStore.Entry) {
        AlertDialog.Builder(this).setTitle("Tutup ${e.name}?")
            .setMessage("Proses yang sedang jalan di sesi ini akan berhenti.")
            .setPositiveButton("Tutup") { _, _ -> host?.close(e); refreshSessions() }
            .setNegativeButton("Batal", null).show()
    }

    // ---------- Halaman ----------
    private fun showPage(p: Page) {
        page = p
        val tc = termColumn ?: return
        val ph = pageHost ?: return
        if (p == Page.TERM) {
            ph.visibility = View.GONE
            tc.visibility = View.VISIBLE
            host?.onShown()
            return
        }
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(window.decorView.windowToken, 0)
        tc.visibility = View.INVISIBLE
        ph.visibility = View.VISIBLE
        pageTitle?.text = when (p) { Page.FILES -> "File HP"; Page.VPS -> "File VPS"; Page.PORTS -> "Port & proses"; else -> "Setelan" }
        val c = pageContent ?: return
        c.removeAllViews()
        val v: View = when (p) {
            Page.FILES -> files!!.view()
            Page.VPS -> vps!!.view()
            Page.PORTS -> ports!!.view()
            else -> makeSettings()
        }
        (v.parent as? ViewGroup)?.removeView(v)
        c.addView(v, FrameLayout.LayoutParams(-1, -1))
        when (p) { Page.FILES -> files!!.refresh(); Page.PORTS -> ports!!.onShown(); else -> {} }
    }

    private fun makeSettings(): View = SettingsScreen(
        this,
        onFont = { sp -> prefs.edit().putInt("termFont", sp).apply(); host?.refreshFont() },
        onRestartTerminal = { host?.restartCurrent(); showPage(Page.TERM) },
        onWakelock = { startForegroundService(Intent(this, TermService::class.java)) },
        onBattery = { openBatterySettings() },
        onReinstall = { confirmReinstall() },
        onUpdate = {
            Toast.makeText(this, "Mengecek update...", Toast.LENGTH_SHORT).show()
            Thread {
                try {
                    val info = Updater.check()
                    ui.post {
                        if (info != null) offerUpdate(info)
                        else Toast.makeText(this, "Sudah versi terbaru (b${BuildConfig.VERSION_CODE})", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    ui.post { Toast.makeText(this, "Gagal cek update: ${e.message}", Toast.LENGTH_LONG).show() }
                }
            }.start()
        },
        onQuit = { confirmQuit() },
        onTheme = { name ->
            prefs.edit().putString("theme", name).apply()
            Themes.apply(this)
            host?.applyTheme()
            window.statusBarColor = Themes.current(this).bg
            window.navigationBarColor = Themes.current(this).bg
            showPage(Page.SETTINGS)
        }
    ).build()

    // ---------- Tombol bawah ----------
    private fun repaintMods() {
        ctrlBtn?.background = Ui.rounded(this, if (TermStore.ctrl) Ui.ACCENT else Ui.CHIP, 8)
        altBtn?.background = Ui.rounded(this, if (TermStore.alt) Ui.ACCENT else Ui.CHIP, 8)
    }

    /** Tombol yang mengulang terus selama ditahan. */
    private fun repeatKey(label: String, action: () -> Unit): Button {
        val button = Ui.chip(this, label) {}
        val task = object : Runnable {
            override fun run() { action(); ui.postDelayed(this, 60) }
        }
        button.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.isPressed = true; action(); ui.postDelayed(task, 350) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; ui.removeCallbacks(task) }
            }
            true
        }
        return button
    }

    private fun buildKeysBar(): View {
        fun cell() = LinearLayout.LayoutParams(-2, dp(36)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
        fun fixed() = LinearLayout.LayoutParams(dp(44), dp(36)).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
        fun line() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val top = line()
        val bottom = line()
        top.addView(Ui.chip(this, "ESC") { host?.send("\u001b") }, cell())
        val ctrl = Ui.chip(this, "CTRL") { TermStore.ctrl = !TermStore.ctrl; repaintMods() }
        val alt = Ui.chip(this, "ALT") { TermStore.alt = !TermStore.alt; repaintMods() }
        ctrlBtn = ctrl; altBtn = alt
        top.addView(ctrl, cell())
        top.addView(Ui.chip(this, "TAB") { host?.send("\t") }, cell())
        top.addView(alt, cell())
        for (c in listOf("-", "/", "|", "~", ":", "_")) bottom.addView(Ui.chip(this, c) { host?.send(c) }, fixed())

        val others = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(top); addView(bottom)
            })
        }

        val arrowsTop = line().apply {
            addView(View(this@MainActivity), fixed())
            addView(repeatKey("↑") { host?.arrow('A') }, fixed())
            addView(View(this@MainActivity), fixed())
        }
        val arrowsBottom = line().apply {
            addView(repeatKey("←") { host?.arrow('D') }, fixed())
            addView(repeatKey("↓") { host?.arrow('B') }, fixed())
            addView(repeatKey("→") { host?.arrow('C') }, fixed())
        }
        val arrows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(arrowsTop); addView(arrowsBottom)
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(col(Ui.PANEL))
            setPadding(dp(4), dp(3), dp(4), dp(3))
            addView(others, LinearLayout.LayoutParams(0, -2, 1f))
            addView(arrows)
        }
    }

    // ---------- Ping ----------
    private fun startPing() {
        if (pingOn || pingText == null) return
        pingOn = true
        pingThread = Thread {
            while (pingOn) {
                val ssh = NetInfo.sshTarget() ?: vps?.target
                val ms = if (ssh != null) NetInfo.ping(ssh.first) ?: NetInfo.tcpPing(ssh.first, ssh.second)
                    else NetInfo.ping(NetInfo.gateway(this) ?: "1.1.1.1")
                ui.post {
                    pingText?.let {
                        it.text = (if (ssh != null) "SSH PING " else "") + (if (ms == null) "timeout" else "${ms}ms")
                        it.setTextColor(col(when {
                            ms == null || ms > 300 -> Ui.RED
                            ssh == null -> Ui.MUTED
                            ms > 120 -> Ui.YELLOW
                            else -> Ui.GREEN
                        }))
                    }
                }
                try { Thread.sleep(3000) } catch (_: InterruptedException) { break }
            }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun stopPing() {
        pingOn = false
        pingThread?.interrupt()
        pingThread = null
    }

    // ---------- Pasang ulang / Keluar ----------
    private fun confirmReinstall() {
        AlertDialog.Builder(this).setTitle("Pasang ulang sistem?")
            .setMessage("Folder sistem (usr) dihapus lalu diunduh ulang. Paket yang kamu pasang dengan pkg ikut hilang. Home dan file-filemu tidak dihapus.")
            .setPositiveButton("Pasang ulang") { _, _ ->
                TermStore.killAll()
                stopService(Intent(this, TermService::class.java))
                showInstaller(true)
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun confirmQuit() {
        AlertDialog.Builder(this).setTitle("Keluar dari ManzShell?")
            .setMessage("Semua sesi dan proses di dalamnya (termasuk SSH) akan dimatikan, lalu app ditutup sepenuhnya.")
            .setPositiveButton("Keluar") { _, _ -> quitApp() }
            .setNegativeButton("Batal", null).show()
    }

    private fun quitApp() {
        stopPing()
        TermStore.killAll()
        startService(Intent(this, TermService::class.java).setAction(TermService.ACTION_QUIT))
        finishAndRemoveTask()
    }

    // ---------- Update ----------
    private fun offerUpdate(info: Updater.Info) {
        AlertDialog.Builder(this)
            .setTitle("Update ${info.tag} tersedia")
            .setMessage("Versi sekarang: b${BuildConfig.VERSION_CODE}.")
            .setPositiveButton("Download & install") { _, _ -> downloadUpdate(info) }
            .setNegativeButton("Nanti", null)
            .show()
    }

    private fun downloadUpdate(info: Updater.Info) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Izinkan 'install app tidak dikenal' untuk ManzShell, lalu coba lagi", Toast.LENGTH_LONG).show()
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
        val dl = drawer
        if (dl != null && dl.isDrawerOpen(Gravity.START)) { dl.closeDrawer(Gravity.START); return }
        if (inMain && page != Page.TERM) {
            if (page == Page.FILES && files?.goUp() == true) return
            if (page == Page.VPS && vps?.goUp() == true) return
            showPage(Page.TERM)
            return
        }
        moveTaskToBack(true)
    }
}
