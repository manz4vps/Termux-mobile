package com.vsmobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import kotlin.math.abs

/** Kursor kedip saat diam; diulang dari awal (tampak) setiap ada ketikan/output. */
fun TerminalView.blink() {
    setTerminalCursorBlinkerRate(500)
    setTerminalCursorBlinkerState(true, true)
}

/** Bulatan mengambang + jendela terminal di atas aplikasi lain. */
object Floating {
    private const val PASSIVE = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
    private var winLp: WindowManager.LayoutParams? = null
    private var bubble: View? = null
    private var window: View? = null
    private var tv: TerminalView? = null
    private var title: TextView? = null
    private var current: TermStore.Entry? = null

    private fun wm(c: Context) = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private fun params(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    /** Geser untuk memindahkan, ketuk untuk onTap. */
    private fun drag(handle: View, root: View, lp: WindowManager.LayoutParams, onTap: () -> Unit) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    if (moved && root.isAttachedToWindow) {
                        lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt()
                        wm(root.context).updateViewLayout(root, lp)
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) onTap()
            }
            true
        }
    }

    fun showBubble(c: Context) {
        if (bubble != null || window != null) return
        val v = TextView(c).apply {
            text = ">_"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = Ui.rounded(c, Ui.ACCENT, 28)
        }
        val size = Ui.dp(c, 56)
        val lp = params(size, size, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply { x = 0; y = Ui.dp(c, 180) }
        drag(v, v, lp) { openWindow(c) }
        wm(c).addView(v, lp)
        bubble = v
    }

    private fun attach(e: TermStore.Entry) {
        val view = tv ?: return
        current = e
        var s = e.session
        if (s == null || !s.isRunning) {
            val sh = Termux.shell()
            s = TerminalSession(sh.path, Termux.HOME, sh.args, Termux.env(view.context).toTypedArray(), 4000, sessionClient)
            e.session = s
            e.started = System.currentTimeMillis()
        } else s.updateTerminalSessionClient(sessionClient)
        view.attachSession(s)
        view.onScreenUpdated()
        view.post { view.blink() }
        title?.text = e.name
    }

    private fun nextSession() {
        val l = TermStore.entries
        if (l.isNotEmpty()) attach(l[(l.indexOf(current) + 1) % l.size])
    }

    private fun openWindow(c: Context) {
        bubble?.let { wm(c).removeView(it) }
        bubble = null
        val screen = c.resources.displayMetrics
        val lp = params((screen.widthPixels * 0.92f).toInt(), (screen.heightPixels * 0.45f).toInt(),
            PASSIVE).apply {
            x = (screen.widthPixels * 0.04f).toInt(); y = Ui.dp(c, 60)
        }
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(c, Ui.PANEL, 14)
            setPadding(Ui.dp(c, 4), 0, Ui.dp(c, 4), Ui.dp(c, 4))
        }
        fun button(row: LinearLayout, label: String, weight: Float, onClick: () -> Unit) {
            row.addView(TextView(c).apply {
                text = label; gravity = Gravity.CENTER; textSize = 14f; setTextColor(Color.parseColor(Ui.TEXT))
                setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(0, Ui.dp(c, 36), weight))
        }
        val head = LinearLayout(c)
        val name = TextView(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setTextColor(Color.parseColor(Ui.TEXT)); setPadding(Ui.dp(c, 10), 0, 0, 0)
        }
        head.addView(name, LinearLayout.LayoutParams(0, Ui.dp(c, 36), 3f))
        button(head, "⇄", 1f) { nextSession() }
        button(head, "—", 1f) { hide(); showBubble(c) }
        button(head, "✕", 1f) { hide() }
        drag(name, root, lp) {}
        winLp = lp
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) release(); false }
        val view = TerminalView(c, null)
        view.setTerminalViewClient(viewClient)
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setBackgroundColor(Themes.current(c).bg)
        view.setTextSize((11 * screen.density).toInt())
        val keys = LinearLayout(c)
        for ((label, code) in listOf("ESC" to "\u001b", "TAB" to "\t", "^C" to "\u0003", "↑" to "\u001b[A", "↓" to "\u001b[B"))
            button(keys, label, 1f) { current?.session?.write(code) }
        button(keys, "⌨", 1f) { keyboard() }
        val body = FrameLayout(c)
        button(keys, "Salin", 1.4f) { copyPanel(body) }
        button(keys, "Tempel", 1.6f) { paste() }
        button(keys, "◢", 1f) {}
        resize(keys.getChildAt(keys.childCount - 1), root, lp)
        root.addView(head)
        body.addView(view, FrameLayout.LayoutParams(-1, -1))
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(keys)
        tv = view
        title = name
        window = root
        wm(c).addView(root, lp)
        attach(current?.takeIf { it in TermStore.entries } ?: TermStore.entries.lastOrNull() ?: TermStore.add())
    }

    /** Tarik ◢ untuk mengubah ukuran jendela. */
    private fun resize(handle: View, root: View, lp: WindowManager.LayoutParams) {
        var downX = 0f
        var downY = 0f
        var w = 0
        var h = 0
        handle.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; w = lp.width; h = lp.height }
                MotionEvent.ACTION_MOVE -> if (root.isAttachedToWindow) {
                    val screen = v.resources.displayMetrics
                    val minW = Ui.dp(v.context, 260)
                    val minH = Ui.dp(v.context, 180)
                    lp.width = (w + (e.rawX - downX).toInt()).coerceIn(minW, maxOf(minW, screen.widthPixels))
                    lp.height = (h + (e.rawY - downY).toInt()).coerceIn(minH, maxOf(minH, screen.heightPixels * 9 / 10))
                    wm(root.context).updateViewLayout(root, lp)
                }
            }
            true
        }
    }

    /** Pilih baris dengan diketuk, lalu salin (menu seleksi bawaan tidak muncul di jendela mengambang). */
    private fun copyPanel(body: FrameLayout) {
        val c = body.context
        val text = current?.session?.emulator?.screen?.transcriptText ?: return
        val lines = text.trimEnd().split('\n').takeLast(300)
        val picked = sortedSetOf<Int>()
        val adapter = object : BaseAdapter() {
            override fun getCount() = lines.size
            override fun getItem(p: Int) = lines[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, old: View?, parent: ViewGroup?): View {
                val row = old as? TextView ?: TextView(c).apply {
                    textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE
                    setTextColor(Color.parseColor(Ui.TEXT)); setPadding(8, 8, 8, 8)
                }
                row.text = lines[p]
                row.setBackgroundColor(if (p in picked) Color.parseColor("#4c2f91") else 0)
                return row
            }
        }
        val panel = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(Ui.BG))
        }
        val list = ListView(c)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, p, _ ->
            if (!picked.remove(p)) picked.add(p)
            adapter.notifyDataSetChanged()
        }
        list.setSelection(lines.size - 1)
        val bar = LinearLayout(c)
        fun action(label: String, onClick: () -> Unit) {
            bar.addView(TextView(c).apply {
                this.text = label; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(0, Ui.dp(c, 40), 1f))
        }
        fun copy(value: String) {
            c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("terminal", value))
            Toast.makeText(c, "Disalin", Toast.LENGTH_SHORT).show()
            body.removeView(panel)
        }
        action("Salin pilihan") {
            if (picked.isEmpty()) Toast.makeText(c, "Ketuk baris dulu", Toast.LENGTH_SHORT).show()
            else copy(picked.joinToString("\n") { lines[it] })
        }
        action("Salin semua") { copy(lines.joinToString("\n")) }
        action("Batal") { body.removeView(panel) }
        panel.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        panel.addView(bar)
        body.addView(panel, FrameLayout.LayoutParams(-1, -1))
    }

    /** Android hanya mengizinkan baca clipboard saat jendela sedang fokus. */
    private fun paste() {
        val view = tv ?: return
        focusable(true)
        view.postDelayed({
            val clip = view.context.getSystemService(ClipboardManager::class.java).primaryClip
            val value = clip?.getItemAt(0)?.coerceToText(view.context)?.toString()
            if (!value.isNullOrEmpty()) current?.session?.emulator?.paste(value)
        }, 250)
    }

    private fun keyboard() {
        val view = tv ?: return
        focusable(true)
        view.postDelayed({
            view.requestFocus()
            view.context.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0)
        }, 100)
    }

    private fun focusable(on: Boolean) {
        val root = window ?: return
        val lp = winLp ?: return
        lp.flags = if (on) WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH else PASSIVE
        wm(root.context).updateViewLayout(root, lp)
    }

    /** Ketuk di luar jendela: kembalikan keyboard ke aplikasi lain. */
    private fun release() {
        val view = tv ?: return
        view.context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.windowToken, 0)
        focusable(false)
    }

    /** Lepas semua tampilan mengambang. true kalau jendela terminal tadi terbuka. */
    fun hide(): Boolean {
        val wasOpen = window != null
        listOfNotNull(bubble, window).forEach { wm(it.context).removeView(it) }
        bubble = null; window = null; tv = null; title = null
        return wasOpen
    }

    private val sessionClient = object : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) { if (changedSession === current?.session) { tv?.onScreenUpdated(); tv?.blink() } }
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {
            tv?.post {
                val e = current
                if (e != null && e.session === finishedSession) {
                    TermStore.remove(e); current = null
                    val c = window?.context
                    hide()
                    if (c != null) showBubble(c)
                }
            }
        }
        override fun onCopyTextToClipboard(s: TerminalSession, text: String?) {}
        override fun onPasteTextFromClipboard(s: TerminalSession?) {}
        override fun onBell(s: TerminalSession) {}
        override fun onColorsChanged(s: TerminalSession) { tv?.onScreenUpdated() }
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

    private val viewClient = object : TerminalViewClient {
        override fun onScale(scale: Float) = 1.0f
        override fun onSingleTapUp(e: MotionEvent?) { keyboard() }
        override fun shouldBackButtonBeMappedToEscape() = false
        override fun shouldEnforceCharBasedInput() = true
        override fun shouldUseCtrlSpaceWorkaround() = false
        override fun isTerminalViewSelected() = true
        override fun copyModeChanged(copyMode: Boolean) {}
        override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?) = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent?) = false
        override fun onLongPress(event: MotionEvent?) = true // mode seleksi dimatikan di jendela ini
        override fun readControlKey() = false
        override fun readAltKey() = false
        override fun readShiftKey() = false
        override fun readFnKey() = false
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?) = false
        override fun onEmulatorSet() { tv?.blink() }
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }
}
