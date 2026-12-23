package com.vsmobile

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

class SettingsScreen(
    private val act: Activity,
    private val installer: Installer,
    private val onFont: (Int) -> Unit,
    private val onRestartTerminal: () -> Unit,
    private val onWakelock: () -> Unit,
    private val onBattery: () -> Unit,
    private val onChangeDistro: () -> Unit,
    private val onUpdate: () -> Unit,
    private val onTheme: (String) -> Unit,
    private val onQuit: () -> Unit
) {
    private val prefs = act.getSharedPreferences("vs", Activity.MODE_PRIVATE)
    private fun d(v: Int) = Ui.dp(act, v)

    private fun section(t: String) = TextView(act).apply {
        text = t; textSize = 13f; setTextColor(Color.parseColor(Ui.ACCENT))
        setPadding(d(4), d(18), 0, d(6))
    }

    private fun texts(title: String, sub: String) = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(act).apply { text = title; textSize = 15f; setTextColor(Color.parseColor(Ui.TEXT)) })
        if (sub.isNotEmpty()) addView(TextView(act).apply { text = sub; textSize = 12f; setTextColor(Color.parseColor(Ui.MUTED)) })
    }

    private fun card(vararg v: View) = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.rounded(act, Ui.PANEL, 12)
        setPadding(d(14), d(12), d(14), d(12))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, d(4), 0, d(4)) }
        v.forEach { addView(it) }
    }

    private fun action(title: String, sub: String, onClick: () -> Unit) =
        card(texts(title, sub)).apply { setOnClickListener { onClick() } }

    private fun toggle(title: String, sub: String, key: String, def: Boolean, onChange: (Boolean) -> Unit) = card(
        LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(texts(title, sub), LinearLayout.LayoutParams(0, -2, 1f))
            addView(Switch(act).apply {
                isChecked = prefs.getBoolean(key, def)
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply(); onChange(on) }
            })
        }
    )

    private fun storageOk() = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else act.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun openStorageSettings() {
        try {
            if (Build.VERSION.SDK_INT >= 30)
                act.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${act.packageName}")))
            else act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${act.packageName}")))
        } catch (_: Exception) {
            act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${act.packageName}")))
        }
    }

    fun build(): View {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(12), d(4), d(12), d(32))
        }

        // --- Terminal ---
        box.addView(section("TERMINAL"))
        box.addView(action("Tema: ${Themes.current(act).name}", "Ketuk untuk ganti warna terminal") {
            val names = Themes.all.map { it.name }.toTypedArray()
            android.app.AlertDialog.Builder(act).setTitle("Tema terminal")
                .setSingleChoiceItems(names, names.indexOf(Themes.current(act).name)) { dlg, i ->
                    dlg.dismiss()
                    onTheme(names[i])
                }.show()
        })
        val fontLabel = TextView(act).apply {
            textSize = 15f; setTextColor(Color.parseColor(Ui.TEXT)); text = "Ukuran font: ${prefs.getInt("termFont", 13)}"
        }
        val bar = SeekBar(act).apply {
            max = 20; progress = prefs.getInt("termFont", 13) - 8
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    fontLabel.text = "Ukuran font: ${8 + p}"
                    if (fromUser) onFont(8 + p)
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        box.addView(card(fontLabel, bar))
        box.addView(action("Mulai ulang terminal aktif", "Menutup shell yang sedang tampil dan membuka yang baru", onRestartTerminal))

        // --- Background ---
        box.addView(section("BACKGROUND & BATERAI"))
        box.addView(toggle("Tetap jalan di background", "Menahan CPU dan Wi-Fi saat terminal aktif supaya proses & sesi SSH tidak putus. Lebih boros baterai.", "wakelock", true) { onWakelock() })
        box.addView(toggle("Layar tetap menyala", "Layar tidak mati selama app dibuka.", "keepscreen", false) { on ->
            if (on) act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        })
        box.addView(action("Pengecualian penghemat baterai", "Buka pengaturan supaya ManzShell tidak dimatikan Android", onBattery))

        // --- Penyimpanan ---
        box.addView(section("PENYIMPANAN"))
        box.addView(action(
            if (storageOk()) "Akses semua file: aktif" else "Akses semua file: belum aktif",
            if (storageOk()) "Penyimpanan HP ada di /sdcard dan ~/storage. Perintah shell-setup-storage juga tersedia." else "Ketuk untuk mengaktifkan, lalu mulai ulang terminal"
        ) { openStorageSettings() })
        box.addView(card(texts("Folder project", "/root/workspace di Linux = folder ${Proot.workspace(act).absolutePath} di HP")))

        // --- Distro ---
        box.addView(section("DISTRO"))
        box.addView(card(texts("Terpasang: ${installer.installedId() ?: "-"}", "")))
        box.addView(action("Ganti distro", "Mengunduh distro baru. Distro lama dan isinya (/root, paket) dihapus.", onChangeDistro))

        // --- Tentang ---
        box.addView(section("TENTANG"))
        box.addView(action("Versi b${BuildConfig.VERSION_CODE}", "Ketuk untuk cek update", onUpdate))

        // --- Keluar ---
        box.addView(section("KELUAR"))
        box.addView(action("Keluar dari ManzShell", "Mematikan semua terminal dan menutup app sepenuhnya", onQuit))

        return ScrollView(act).apply {
            setBackgroundColor(Color.parseColor(Ui.BG))
            addView(box)
        }
    }
}
