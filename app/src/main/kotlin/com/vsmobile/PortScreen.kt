package com.vsmobile

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Port manager: port yang terbuka di HP (server dari terminal) + daftar proses beserta pemakaian RAM. */
class PortScreen(private val act: Activity) {
    private class P(val port: Int, val lan: Boolean)
    private class Proc(val pid: Int, val name: String, val cmd: String, val rssKb: Long)

    private fun d(v: Int) = Ui.dp(act, v)

    private var ports = listOf<P>()
    private var lanIp: String? = null
    private var scanning = false
    private var scanned = false
    private var rootView: View? = null
    private val box = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(d(12), d(8), d(12), d(24))
    }

    fun view(): View = rootView ?: ScrollView(act).apply {
        setBackgroundColor(Color.parseColor(Ui.BG))
        addView(box)
    }.also { rootView = it; render() }

    fun onShown() { if (!scanned && !scanning) scan() else render() }

    private fun toast(t: String) = Toast.makeText(act, t, Toast.LENGTH_SHORT).show()

    private fun text(t: String, size: Float, color: String, bold: Boolean = false) = TextView(act).apply {
        text = t; textSize = size; setTextColor(Color.parseColor(color))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun header(title: String, btn: String, onClick: () -> Unit) = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        setPadding(0, d(14), 0, d(6))
        addView(text(title, 16f, Ui.TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
        addView(Ui.chip(act, btn, onClick))
    }

    private fun card() = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.rounded(act, Ui.PANEL, 12)
        setPadding(d(14), d(10), d(14), d(10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, d(5), 0, d(5)) }
    }

    private fun copy(t: String) {
        act.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("url", t))
        toast("Disalin: $t")
    }

    private fun open(url: String) {
        try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: Exception) { toast("Tidak ada browser yang bisa membuka $url") }
    }

    // ---------- Render ----------
    private fun render() {
        box.removeAllViews()
        box.addView(header("Port terbuka", if (scanning) "Memindai…" else "Pindai ulang") { scan() })

        val status = when {
            scanning -> "Memindai port 1024–65535…"
            !scanned -> ""
            ports.isEmpty() -> "Belum ada server yang jalan. Coba di terminal: python3 -m http.server 8080"
            else -> "${ports.size} port terbuka" + (lanIp?.let { "  •  IP HP: $it" } ?: "")
        }
        if (status.isNotEmpty()) box.addView(text(status, 12f, Ui.MUTED))
        ports.forEach { box.addView(portCard(it)) }

        box.addView(header("Proses di terminal", "Muat ulang") { render() })
        val procs = listProcs()
        val total = procs.sumOf { it.rssKb } / 1024
        box.addView(text(if (procs.isEmpty()) "Tidak ada proses." else "${procs.size} proses  •  RAM terpakai ±$total MB", 12f, Ui.MUTED))
        procs.forEach { box.addView(procCard(it)) }
    }

    private fun portCard(p: P): View {
        val local = "http://127.0.0.1:${p.port}"
        val c = card()
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(text(":${p.port}", 20f, Ui.TEXT, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(Ui.chip(act, "Buka") { open(local) }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, d(6), 0) })
            addView(Ui.chip(act, "Salin") { copy(local) })
        }
        c.addView(top)
        c.addView(text(local, 12f, Ui.MUTED))
        val ip = lanIp
        when {
            ip == null -> c.addView(text("Tidak ada Wi-Fi/LAN aktif", 12f, Ui.MUTED))
            p.lan -> {
                c.addView(text("✓ Bisa diakses perangkat lain: http://$ip:${p.port}", 12f, Ui.GREEN))
                c.addView(Ui.chip(act, "Salin URL LAN") { copy("http://$ip:${p.port}") },
                    LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, d(6), 0, 0) })
            }
            else -> c.addView(text("Hanya di HP ini. Jalankan server dengan host 0.0.0.0 supaya bisa diakses dari perangkat lain.", 12f, Ui.YELLOW))
        }
        return c
    }

    private fun procCard(p: Proc): View {
        val c = card()
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val left = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(p.name, 15f, Ui.TEXT, true))
            addView(text("PID ${p.pid}  •  ${String.format(Locale.US, "%.1f", p.rssKb / 1024.0)} MB", 12f, Ui.MUTED))
            if (p.cmd.isNotEmpty() && p.cmd != p.name) addView(text(p.cmd, 11f, Ui.MUTED).apply { maxLines = 1 })
        }
        row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Ui.chip(act, "Stop") { stopProc(p) })
        c.addView(row)
        return c
    }

    private fun stopProc(p: Proc) {
        val items = arrayOf("Hentikan (SIGTERM)", "Paksa berhenti (SIGKILL)")
        AlertDialog.Builder(act).setTitle("${p.name} (PID ${p.pid})")
            .setItems(items) { _, i ->
                try { android.os.Process.sendSignal(p.pid, if (i == 0) 15 else 9) } catch (_: Exception) {}
                view().postDelayed({ render() }, 600)
            }.show()
    }

    // ---------- Pindai port ----------
    private fun scan() {
        if (scanning) return
        scanning = true
        render()
        Thread {
            val found = ConcurrentLinkedQueue<Int>()
            val pool = Executors.newFixedThreadPool(96)
            for (port in 1024..65535) pool.execute {
                try { Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", port), 150); found.add(port) } }
                catch (_: Exception) {}
            }
            pool.shutdown()
            pool.awaitTermination(180, TimeUnit.SECONDS)
            val ip = NetInfo.localIp()
            val list = found.sorted().map { port -> P(port, ip != null && reachable(ip, port)) }
            act.runOnUiThread { ports = list; lanIp = ip; scanning = false; scanned = true; render() }
        }.start()
    }

    private fun reachable(ip: String, port: Int) = try {
        Socket().use { it.connect(InetSocketAddress(ip, port), 250); true }
    } catch (_: Exception) { false }

    // ---------- Proses milik app ----------
    private fun listProcs(): List<Proc> {
        val me = android.os.Process.myUid()
        val self = android.os.Process.myPid()
        val out = mutableListOf<Proc>()
        File("/proc").listFiles()?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            if (pid == self) return@forEach
            try {
                val st = File(dir, "status").readLines()
                val uid = st.firstOrNull { it.startsWith("Uid:") }
                    ?.substringAfter(":")?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull()
                if (uid != me) return@forEach
                val name = st.firstOrNull { it.startsWith("Name:") }?.substringAfter(":")?.trim() ?: "?"
                val rss = st.firstOrNull { it.startsWith("VmRSS:") }
                    ?.substringAfter(":")?.trim()?.split(" ")?.firstOrNull()?.toLongOrNull() ?: 0L
                val cmd = try { File(dir, "cmdline").readText().replace('\u0000', ' ').trim().take(80) } catch (_: Exception) { "" }
                out.add(Proc(pid, name, cmd, rss))
            } catch (_: Exception) {}
        }
        return out.sortedByDescending { it.rssKb }
    }
}
