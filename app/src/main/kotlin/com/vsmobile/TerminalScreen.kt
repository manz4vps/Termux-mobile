package com.vsmobile

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/** Daftar sesi terminal. Tetap hidup selama proses app hidup (walau Activity dibuat ulang). */
object TermStore {
    class Entry(val id: Int) {
        @Volatile var session: TerminalSession? = null
        @Volatile var started = 0L
        val name get() = "Sesi $id"
    }

    // modifier dari bar tombol bawah (dipakai terminal yang sedang aktif)
    @Volatile var ctrl = false
    @Volatile var alt = false
    @Volatile var onMods: (() -> Unit)? = null

    val entries = mutableListOf<Entry>()
    private var next = 1

    fun add(): Entry { val e = Entry(next++); entries.add(e); return e }

    fun remove(e: Entry) {
        val s = e.session
        e.session = null
        s?.finishIfRunning()
        entries.remove(e)
        if (entries.isEmpty()) next = 1
    }

    fun killAll() {
        entries.forEach { val s = it.session; it.session = null; s?.finishIfRunning() }
        entries.clear()
        next = 1
    }
}

/** Satu tampilan terminal (seperti Termux) yang bisa berpindah antar sesi/tab. */
class TermHost(
    private val act: Activity,
    private val onListChanged: () -> Unit
) {
    private val prefs = act.getSharedPreferences("vs", Context.MODE_PRIVATE)
    private val density = act.resources.displayMetrics.density
    private lateinit var tv: TerminalView
    private var fontSp = prefs.getInt("termFont", 13)

    var current: TermStore.Entry? = null
        private set

    // ---------- Sesi ----------
    private fun clientFor(entry: TermStore.Entry) = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) { if (entry === current) { tv.onScreenUpdated(); tv.blink() } }
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {
            act.runOnUiThread { finished(entry, finishedSession) }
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
        override fun onColorsChanged(s: TerminalSession) { if (entry === current) tv.onScreenUpdated() }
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

    private fun finished(entry: TermStore.Entry, s: TerminalSession) {
        if (entry.session !== s) return
        entry.session = null
        val quick = System.currentTimeMillis() - entry.started < 3000
        val wasCurrent = entry === current
        TermStore.remove(entry)
        if (quick) Toast.makeText(
            act,
            "Shell langsung berhenti. Coba matikan 'Pakai termux-exec' di Setelan, atau pasang ulang sistem.",
            Toast.LENGTH_LONG
        ).show()
        if (wasCurrent) {
            val nxt = TermStore.entries.lastOrNull()
            when {
                nxt != null -> open(nxt)
                !quick -> open(TermStore.add())   // keluar dari sesi terakhir -> buka sesi baru
                else -> current = null
            }
        }
        onListChanged()
    }

    private fun createSession(entry: TermStore.Entry): TerminalSession {
        val c = Termux.shell()
        val s = TerminalSession(c.path, Termux.HOME, c.args, Termux.env(act).toTypedArray(), 4000, clientFor(entry))
        entry.session = s
        entry.started = System.currentTimeMillis()
        return s
    }

    fun open(entry: TermStore.Entry) {
        Selector.dismissAll()
        current = entry
        var s = entry.session
        if (s == null || !s.isRunning) s = createSession(entry)
        else s.updateTerminalSessionClient(clientFor(entry))
        tv.attachSession(s)
        tv.onScreenUpdated()
        tv.post { tv.blink() }
        onListChanged()
    }

    fun sync() {
        open(current?.takeIf { it in TermStore.entries } ?: TermStore.entries.lastOrNull() ?: TermStore.add())
    }

    fun newSession(): TermStore.Entry { val e = TermStore.add(); open(e); return e }

    fun close(entry: TermStore.Entry) {
        val wasCurrent = entry === current
        TermStore.remove(entry)
        if (wasCurrent) {
            val nxt = TermStore.entries.lastOrNull()
            if (nxt != null) open(nxt) else open(TermStore.add())
        }
        onListChanged()
    }

    fun restartCurrent() {
        val e = current ?: return
        val s = e.session
        e.session = null
        s?.finishIfRunning()
        open(e)
    }

    // ---------- Input ----------
    fun send(s: String) {
        val b = s.toByteArray()
        current?.session?.write(b, 0, b.size)
    }

    /** Kirim perintah + Enter ke terminal aktif. */
    fun run(cmd: String) = send(cmd + "\n")

    fun arrow(c: Char) {
        val app = current?.session?.emulator?.isCursorKeysApplicationMode ?: false
        send(if (app) "\u001bO$c" else "\u001b[$c")
    }

    private fun showKeyboard() {
        PasteInput.show(tv)
    }

    fun onShown() { tv.post { showKeyboard() } }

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
        override fun onLongPress(event: MotionEvent?): Boolean {
            if (event == null) return false
            val clipboard = act.getSystemService(android.content.ClipboardManager::class.java)
            Selector.show(tv, event, {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("terminal", it))
                android.widget.Toast.makeText(act, "Disalin", android.widget.Toast.LENGTH_SHORT).show()
            }, {
                val t = clipboard.primaryClip?.getItemAt(0)?.coerceToText(act)?.toString()
                if (!t.isNullOrEmpty()) tv.mEmulator?.paste(t)
            })
            return true
        }
        override fun readControlKey(): Boolean { val v = TermStore.ctrl; if (v) { TermStore.ctrl = false; TermStore.onMods?.invoke() }; return v }
        override fun readAltKey(): Boolean { val v = TermStore.alt; if (v) { TermStore.alt = false; TermStore.onMods?.invoke() }; return v }
        override fun readShiftKey() = false
        override fun readFnKey() = false
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?) = false
        override fun onEmulatorSet() { tv.blink() }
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
        TermStore.entries.forEach { it.session?.emulator?.mColors?.reset() }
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
        val start = TermStore.entries.lastOrNull() ?: TermStore.add()
        open(start)
        return tv
    }
}
