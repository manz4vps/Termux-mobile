package com.vsmobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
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
    private var fontSize = 0
    private var ctrlView: TextView? = null
    private var winLp: WindowManager.LayoutParams? = null
    private val added = mutableListOf<View>() // semua yang menempel di layar
    private var ctrl = false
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
    private fun drag(handle: View, root: View, lp: WindowManager.LayoutParams, onTap: () -> Unit, snap: Boolean = false) {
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
                MotionEvent.ACTION_UP -> if (!moved) onTap() else if (snap && root.isAttachedToWindow) {
                    val screenW = root.resources.displayMetrics.widthPixels
                    lp.x = if (lp.x + root.width / 2 < screenW / 2) 0 else screenW - root.width
                    wm(root.context).updateViewLayout(root, lp)
                }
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
        drag(v, v, lp, { openWindow(c) }, snap = true)
        wm(c).addView(v, lp)
        added.add(v)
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
        if (window != null) return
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
        drag(name, root, lp, {})
        winLp = lp
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) release(); false }
        val view = TerminalView(c, null)
        view.setTerminalViewClient(viewClient)
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.setBackgroundColor(Themes.current(c).bg)
        if (fontSize == 0) fontSize = (11 * screen.density).toInt()
        view.setTextSize(fontSize)
        val keys = LinearLayout(c)
        fun send(label: String, code: String) = button(keys, label, 1f) { current?.session?.write(code) }
        send("ESC", "\u001b")
        ctrl = false
        button(keys, "CTRL", 1.3f) {}
        val ctrlKey = keys.getChildAt(keys.childCount - 1) as TextView
        ctrlKey.setOnClickListener { setCtrl(!ctrl, ctrlKey) }
        ctrlView = ctrlKey
        send("TAB", "\t")
        send("←", "\u001b[D")
        send("↑", "\u001b[A")
        send("↓", "\u001b[B")
        send("→", "\u001b[C")
        val body = FrameLayout(c)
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
        added.add(root)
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

    /** Fokuskan jendela sebentar, tulis clipboard, lalu kembalikan. */
    private fun setClip(value: String) {
        val view = tv ?: return
        val wasPassive = winLp?.flags == PASSIVE
        if (wasPassive) focusable(true)
        view.postDelayed({
            try {
                view.context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("terminal", value))
                Toast.makeText(view.context, "Disalin", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(view.context, "Gagal menyalin: ${e.message}", Toast.LENGTH_LONG).show()
            }
            if (wasPassive) focusable(false)
        }, 250)
    }

    /** Tekan lama: kata terpilih. Geser ujungnya untuk memperluas, lalu Salin. */
    private fun select(press: MotionEvent) {
        val view = tv ?: return
        val body = view.parent as? FrameLayout ?: return
        val emu = current?.session?.emulator ?: return
        val c = view.context
        val cols = emu.mColumns
        val at = view.getColumnAndRow(press, true)
        val col = at[0].coerceIn(0, cols - 1)
        val line = emu.screen.getSelectedText(0, at[1], cols - 1, at[1])
        var from = col
        var to = col
        while (from > 0 && from - 1 < line.length && line[from - 1] != ' ') from--
        while (to + 1 < line.length && line[to + 1] != ' ') to++
        // posisi = baris * kolom + kolom, supaya mudah diurutkan
        var a = at[1] * cols + from
        var b = at[1] * cols + to

        val bar = LinearLayout(c).apply { background = Ui.rounded(c, Ui.CHIP, 10) }
        val mark = object : View(c) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private var movingA = false
            override fun onDraw(canvas: Canvas) {
                val first = minOf(a, b)
                val last = maxOf(a, b)
                val r1 = Math.floorDiv(first, cols)
                val r2 = Math.floorDiv(last, cols)
                val c1 = Math.floorMod(first, cols)
                val c2 = Math.floorMod(last, cols)
                paint.color = Color.parseColor("#668b5cf6")
                for (r in r1..r2) {
                    val left = view.getPointX(if (r == r1) c1 else 0)
                    val right = view.getPointX(if (r == r2) c2 + 1 else cols)
                    canvas.drawRect(left.toFloat(), view.getPointY(r).toFloat(), right.toFloat(), view.getPointY(r + 1).toFloat(), paint)
                }
                paint.color = Color.parseColor(Ui.ACCENT)
                val r = Ui.dp(c, 11).toFloat()
                fun handle(x: Float, y: Float, side: Int) { // side -1 = kiri, 1 = kanan
                    canvas.drawCircle(x + side * r, y + r, r, paint)
                    canvas.drawRect(minOf(x, x + side * r), y, maxOf(x, x + side * r), y + r, paint)
                }
                handle(view.getPointX(c1).toFloat(), view.getPointY(r1 + 1).toFloat(), -1)
                handle(view.getPointX(c2 + 1).toFloat(), view.getPointY(r2 + 1).toFloat(), 1)
            }
            /** Menu menempel di atas pilihan, atau di bawahnya kalau tidak muat. */
            fun placeMenu() {
                val top = view.getPointY(Math.floorDiv(minOf(a, b), cols))
                val bottom = view.getPointY(Math.floorDiv(maxOf(a, b), cols) + 1) + Ui.dp(c, 26)
                val y = if (top - bar.height >= 0) top - bar.height else bottom
                bar.translationY = y.coerceIn(0, maxOf(0, height - bar.height)).toFloat()
                bar.visibility = View.VISIBLE
            }
            private var fingerX = 0f
            private var fingerY = 0f
            private var dragging = false
            private var scrolling = false
            private var lastY = 0f
            private fun near(x: Float, y: Float, pos: Int, after: Int): Float {
                val r = Math.floorDiv(pos, cols)
                val dx = x - view.getPointX(Math.floorMod(pos, cols) + after) - Ui.dp(c, if (after == 0) -11 else 11)
                val dy = y - (view.getPointY(r + 1) + Ui.dp(c, 11))
                return dx * dx + dy * dy
            }
            private fun rowsAbove() = emu.screen.activeTranscriptRows
            private fun posAt(x: Float, y: Float): Int {
                // geser sedikit ke atas karena bulatan ada di bawah teks
                val start = if (movingA) a <= b else b < a
                val dx = if (start) Ui.dp(c, 11) else -Ui.dp(c, 11)
                val ev = MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, x + dx, y - Ui.dp(c, 16), 0)
                val p = view.getColumnAndRow(ev, true)
                ev.recycle()
                return p[1].coerceIn(-rowsAbove(), emu.mRows - 1) * cols + p[0].coerceIn(0, cols - 1)
            }
            private fun move() {
                val pos = posAt(fingerX, fingerY)
                if (movingA) a = pos else b = pos
                invalidate()
            }
            // jari di tepi atas / bawah: layar ikut bergulir
            private val scroller = object : Runnable {
                override fun run() {
                    if (!dragging || !isAttachedToWindow) return
                    val edge = Ui.dp(c, 36)
                    val step = if (fingerY < edge) -1 else if (fingerY > height - edge) 1 else 0
                    if (step != 0) {
                        view.topRow = (view.topRow + step).coerceIn(-rowsAbove(), 0)
                        view.invalidate()
                        move()
                    }
                    postDelayed(this, 60)
                }
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                fingerX = e.x
                fingerY = e.y
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        val first = near(e.x, e.y, minOf(a, b), 0)
                        val last = near(e.x, e.y, maxOf(a, b), 1)
                        val reach = Ui.dp(c, 36).toFloat()
                        scrolling = minOf(first, last) > reach * reach
                        if (scrolling) { lastY = e.y; return true }
                        movingA = (first < last) == (a <= b)
                        dragging = true
                        bar.visibility = View.GONE
                        post(scroller)
                    }
                    MotionEvent.ACTION_MOVE -> if (!scrolling) move() else {
                        val line = view.getPointY(1) - view.getPointY(0)
                        val rows = ((e.y - lastY) / line).toInt()
                        if (rows != 0) {
                            view.topRow = (view.topRow - rows).coerceIn(-rowsAbove(), 0)
                            lastY += rows * line
                            view.invalidate()
                            invalidate()
                        }
                    }
                    else -> {
                        if (!scrolling) {
                            dragging = false
                            removeCallbacks(scroller)
                        }
                        placeMenu()
                    }
                }
                return true
            }
        }
        val layer = FrameLayout(c)
        fun action(label: String, onClick: () -> Unit) {
            bar.addView(TextView(c).apply {
                text = label; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(Ui.dp(c, 66), Ui.dp(c, 42)))
        }
        fun copy(value: String) {
            setClip(value)
            body.removeView(layer)
        }
        action("Salin") {
            val first = minOf(a, b)
            val last = maxOf(a, b)
            copy(emu.screen.getSelectedText(Math.floorMod(first, cols), Math.floorDiv(first, cols),
                Math.floorMod(last, cols), Math.floorDiv(last, cols)))
        }
        action("Tempel") { body.removeView(layer); paste() }
        action("Semua") { copy(emu.screen.transcriptText.trimEnd()) }
        action("Batal") { body.removeView(layer) }
        layer.addView(mark, FrameLayout.LayoutParams(-1, -1))
        layer.addView(bar, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        bar.visibility = View.INVISIBLE
        bar.post { mark.placeMenu() }
        body.addView(layer, FrameLayout.LayoutParams(-1, -1))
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

    private fun setCtrl(on: Boolean, key: TextView) {
        ctrl = on
        key.setBackgroundColor(if (on) Color.parseColor(Ui.ACCENT) else 0)
        if (on) keyboard()
    }

    private fun keyboard() {
        val view = tv ?: return
        focusable(true)
        view.postDelayed({
            PasteInput.show(view)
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
        added.forEach { if (it.isAttachedToWindow) wm(it.context).removeViewImmediate(it) }
        added.clear()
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
        override fun onCopyTextToClipboard(s: TerminalSession, text: String?) { if (text != null) setClip(text) }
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
        override fun onScale(scale: Float): Float {
            val view = tv ?: return 1.0f
            if (scale > 0.9f && scale < 1.1f) return scale
            val d = view.resources.displayMetrics.density
            fontSize = (fontSize + if (scale > 1f) 2 else -2).coerceIn((6 * d).toInt(), (26 * d).toInt())
            view.setTextSize(fontSize)
            return 1.0f
        }
        override fun onSingleTapUp(e: MotionEvent?) { keyboard() }
        override fun shouldBackButtonBeMappedToEscape() = false
        override fun shouldEnforceCharBasedInput() = true
        override fun shouldUseCtrlSpaceWorkaround() = false
        override fun isTerminalViewSelected() = true
        override fun copyModeChanged(copyMode: Boolean) {}
        override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?) = false
        override fun onKeyUp(keyCode: Int, e: KeyEvent?) = false
        override fun onLongPress(event: MotionEvent?): Boolean {
            if (event != null) select(event)
            return true // menu seleksi bawaan tidak muncul di jendela mengambang
        }
        override fun readControlKey() = ctrl
        override fun readAltKey() = false
        override fun readShiftKey() = false
        override fun readFnKey() = false
        override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean {
            if (ctrl) ctrlView?.let { setCtrl(false, it) } // CTRL berlaku sekali
            return false
        }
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
