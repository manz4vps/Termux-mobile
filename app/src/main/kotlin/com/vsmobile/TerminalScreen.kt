package com.vsmobile

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Toast
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/** Daftar sesi terminal. Tetap hidup selama proses app hidup (walau Activity dibuat ulang). */
object TermStore {
    class Entry(val id: Int) {
        @Volatile var session: TerminalSession? = null
        // posisi/ukuran jendela (px); w == 0 berarti belum ditentukan
        var x = 0; var y = 0; var w = 0; var h = 0
        var max = false
    }

    // modifier dari bar tombol bawah (dipakai terminal yang sedang aktif)
    @Volatile var ctrl = false
    @Volatile var alt = false
    @Volatile var onMods: (() -> Unit)? = null

    val entries = mutableListOf<Entry>()
    private var next = 1

    // pandangan kanvas
    var camX = 0f
    var camY = 0f
    var zoom = 1f

    fun add(): Entry { val e = Entry(next++); entries.add(e); return e }

    fun remove(e: Entry) {
        e.session?.finishIfRunning()
        e.session = null
        entries.remove(e)
        if (entries.isEmpty()) next = 1
    }

    fun killAll() {
        entries.forEach { it.session?.finishIfRunning(); it.session = null }
        entries.clear()
        next = 1
        camX = 0f; camY = 0f; zoom = 1f
    }
}

/** Satu tab terminal: bash di dalam rootfs lewat proot. */
class TerminalScreen(
    private val act: Activity,
    val entry: TermStore.Entry,
    private val onExit: (TerminalScreen) -> Unit
) {
    private val prefs = act.getSharedPreferences("vs", Context.MODE_PRIVATE)
    private val density = act.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private lateinit var tv: TerminalView
    lateinit var root: View
        private set
    private var lastStart = 0L
    private var fontSp = prefs.getInt("termFont", 13)

    val title get() = "Terminal ${entry.id}"

    // ---------- Session ----------
    private val sessionClient = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) { tv.onScreenUpdated() }
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {
            act.runOnUiThread {
                if (entry.session !== finishedSession) return@runOnUiThread
                entry.session = null
                if (System.currentTimeMillis() - lastStart < 3000) {
                    Toast.makeText(act, "Shell langsung berhenti. Cek distro di Setelan, lalu tutup dan buat terminal baru.", Toast.LENGTH_LONG).show()
                } else {
                    onExit(this@TerminalScreen)
                }
            }
        }
        override fun onCopyTextToClipboard(s: TerminalSession, text: String?) {
            act.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("terminal", text ?: ""))
        }
        override fun onPasteTextFromClipboard(s: TerminalSession?) {
            val cm = act.getSystemService(ClipboardManager::class.java)
            val t = cm.primaryClip?.getItemAt(0)?.coerceToText(act)?.toString()
            if (!t.isNullOrEmpty()) entry.session?.emulator?.paste(t)
        }
        override fun onBell(s: TerminalSession) {}
        override fun onColorsChanged(s: TerminalSession) { tv.onScreenUpdated() }
        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    private fun newSession(): TerminalSession {
        val cmd = Proot.shellCommand(act)
        val s = TerminalSession(
            cmd[0], act.filesDir.path, cmd.toTypedArray(),
            Proot.env(act).toTypedArray(), 4000, sessionClient
        )
        entry.session = s
        lastStart = System.currentTimeMillis()
        return s
    }

    private fun attach(s: TerminalSession) {
        tv.attachSession(s)
        tv.onScreenUpdated()
    }

    fun restart() {
        entry.session?.finishIfRunning()
        entry.session = null
        attach(newSession())
    }

    // ---------- Input ----------
    fun send(s: String) {
        val b = s.toByteArray()
        entry.session?.write(b, 0, b.size)
    }

    /** Kirim perintah + Enter ke terminal ini. */
    fun run(cmd: String) = send(cmd + "\n")

    fun arrow(c: Char) {
        val app = entry.session?.emulator?.isCursorKeysApplicationMode ?: false
        send(if (app) "\u001bO$c" else "\u001b[$c")
    }

    private fun showKeyboard() {
        tv.requestFocus()
        act.getSystemService(InputMethodManager::class.java).showSoftInput(tv, 0)
    }

    fun onShown() {
        refreshFont()
        tv.post { showKeyboard() }
    }

    fun refreshFont() {
        fontSp = prefs.getInt("termFont", 13)
        tv.setTextSize((fontSp * density).toInt())
    }

    private fun changeFont(bigger: Boolean) {
        fontSp = (fontSp + if (bigger) 1 else -1).coerceIn(8, 28)
        prefs.edit().putInt("termFont", fontSp).apply()
        tv.setTextSize((fontSp * density).toInt())
    }

    private val viewClient = object : TerminalViewClient {
        override fun onScale(scale: Float): Float {
            if (scale < 0.9f || scale > 1.1f) { changeFont(scale > 1f); return 1.0f }
            return scale
        }
        override fun onSingleTapUp(e: MotionEvent?) { showKeyboard() }
        override fun shouldBackButtonBeMappedToEscape() = false
        override fun shouldEnforceCharBasedInput() = true
        override fun shouldUseCtrlSpaceWorkaround() = false
        override fun isTerminalViewSelected() = true
        override fun copyModeChanged(copyMode: Boolean) {}
        override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?) = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent?) = false
        override fun onLongPress(event: MotionEvent?) = false
        override fun readControlKey(): Boolean { val v = TermStore.ctrl; if (v) { TermStore.ctrl = false; TermStore.onMods?.invoke() }; return v }
        override fun readAltKey(): Boolean { val v = TermStore.alt; if (v) { TermStore.alt = false; TermStore.onMods?.invoke() }; return v }
        override fun readShiftKey() = false
        override fun readFnKey() = false
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?) = false
        override fun onEmulatorSet() {}
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    // ---------- UI ----------
    fun applyTheme() {
        entry.session?.emulator?.mColors?.reset()
        tv.setBackgroundColor(Themes.current(act).bg)
        tv.onScreenUpdated()
        tv.invalidate()
    }

    fun build(): View {
        tv = TerminalView(act, null)
        tv.setTerminalViewClient(viewClient)
        tv.isFocusable = true
        tv.isFocusableInTouchMode = true
        tv.setBackgroundColor(Themes.current(act).bg)
        tv.setTextSize((fontSp * density).toInt())

        val existing = entry.session
        val s = if (existing != null && existing.isRunning) {
            existing.updateTerminalSessionClient(sessionClient); existing
        } else newSession()
        attach(s)
        root = tv
        return tv
    }
}
