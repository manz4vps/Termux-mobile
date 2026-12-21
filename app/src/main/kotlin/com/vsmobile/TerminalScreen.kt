package com.vsmobile

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/** Layar terminal: shell bash di dalam rootfs lewat proot, tanpa code-server. */
class TerminalScreen(private val act: Activity, private val onMenu: () -> Unit) {

    companion object {
        @Volatile private var session: TerminalSession? = null
        fun kill() { session?.finishIfRunning(); session = null }
    }

    private val prefs = act.getSharedPreferences("vs", Context.MODE_PRIVATE)
    private val density = act.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private lateinit var tv: TerminalView
    private var ctrl = false
    private var alt = false
    private var ctrlBtn: Button? = null
    private var altBtn: Button? = null
    private var lastStart = 0L
    private var fontSp = prefs.getInt("termFont", 13)

    // ---------- Session ----------
    private val sessionClient = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) { tv.onScreenUpdated() }
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {
            act.runOnUiThread {
                if (session !== finishedSession) return@runOnUiThread
                session = null
                if (System.currentTimeMillis() - lastStart < 3000) {
                    Toast.makeText(act, "Shell langsung berhenti. Buka menu ⋮ lalu pilih Sesi baru.", Toast.LENGTH_LONG).show()
                } else {
                    attach(newSession())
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
            if (!t.isNullOrEmpty()) session?.emulator?.paste(t)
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
        session = s
        lastStart = System.currentTimeMillis()
        return s
    }

    private fun attach(s: TerminalSession) {
        tv.attachSession(s)
        tv.onScreenUpdated()
    }

    fun restart() {
        kill()
        attach(newSession())
    }

    // ---------- Input ----------
    private fun setCtrl(on: Boolean) { ctrl = on; paint(ctrlBtn, on) }
    private fun setAlt(on: Boolean) { alt = on; paint(altBtn, on) }
    private fun paint(b: Button?, on: Boolean) {
        (b?.background as? GradientDrawable)?.setColor(Color.parseColor(if (on) "#0e639c" else "#2d2d2d"))
    }

    private fun send(s: String) {
        val b = s.toByteArray()
        session?.write(b, 0, b.size)
    }

    private fun arrow(c: Char) {
        val app = session?.emulator?.isCursorKeysApplicationMode ?: false
        send(if (app) "\u001bO$c" else "\u001b[$c")
    }

    private fun showKeyboard() {
        tv.requestFocus()
        act.getSystemService(InputMethodManager::class.java).showSoftInput(tv, 0)
    }

    private fun changeFont(bigger: Boolean) {
        fontSp = (fontSp + if (bigger) 1 else -1).coerceIn(8, 28)
        applyFont()
    }

    private fun applyFont() {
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
        override fun readControlKey(): Boolean { val v = ctrl; if (v) setCtrl(false); return v }
        override fun readAltKey(): Boolean { val v = alt; if (v) setAlt(false); return v }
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
    private fun key(label: String, onClick: () -> Unit) = Button(act).apply {
        text = label; isAllCaps = false; textSize = 13f; setTextColor(Color.WHITE)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply { setColor(Color.parseColor("#2d2d2d")); cornerRadius = dp(6).toFloat() }
        setOnClickListener { onClick() }
    }

    fun build(): View {
        tv = TerminalView(act, null)
        tv.setTerminalViewClient(viewClient)
        tv.isFocusable = true
        tv.isFocusableInTouchMode = true
        tv.setBackgroundColor(Color.BLACK)
        tv.setTextSize((fontSp * density).toInt())

        val existing = session
        val s = if (existing != null && existing.isRunning) {
            existing.updateTerminalSessionClient(sessionClient); existing
        } else newSession()
        attach(s)

        val keys = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        fun add(b: Button) = keys.addView(b, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(3), 0, dp(3), 0) })
        add(key("⋮") { onMenu() })
        add(key("ESC") { send("\u001b") })
        add(key("TAB") { send("\t") })
        ctrlBtn = key("CTRL") { setCtrl(!ctrl) }; add(ctrlBtn!!)
        altBtn = key("ALT") { setAlt(!alt) }; add(altBtn!!)
        add(key("←") { arrow('D') })
        add(key("↓") { arrow('B') })
        add(key("↑") { arrow('A') })
        add(key("→") { arrow('C') })
        for (c in listOf("-", "/", "|", "~", ":", "_")) add(key(c) { send(c) })

        val scroll = HorizontalScrollView(act).apply {
            addView(keys); isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#1a1a1a"))
        }
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            fitsSystemWindows = true
            addView(tv, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(scroll, LinearLayout.LayoutParams(-1, -2))
        }
        tv.post { showKeyboard() }
        return root
    }

    fun showFontDialog() {
        val label = TextView(act).apply { textSize = 20f; gravity = Gravity.CENTER; text = "$fontSp" }
        val bar = SeekBar(act).apply {
            max = 20; progress = fontSp - 8
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    label.text = "${8 + p}"
                    if (fromUser) { fontSp = 8 + p; applyFont() }
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(8))
            addView(label); addView(bar)
            addView(TextView(act).apply {
                text = "Kamu juga bisa cubit layar (pinch) untuk zoom."
                textSize = 12f; setPadding(0, dp(8), 0, 0)
            })
        }
        AlertDialog.Builder(act).setTitle("Ukuran font").setView(box)
            .setPositiveButton("OK", null).show()
    }
}
