package com.vsmobile

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.*
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.termux.view.TerminalView
import kotlin.math.abs

/** Seleksi teks: tekan lama = pilih/pindah, ketuk sekali = batal, geser pegangan = perluas. */
class Selector private constructor(
    private val term: TerminalView, copy: (String) -> Unit, paste: () -> Unit
) : FrameLayout(term.context) {
    private val emu = term.mEmulator!!
    private val cols = emu.mColumns
    private var a = 0 // posisi = baris * kolom + kolom
    private var b = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val menu = LinearLayout(context)
    private var mode = 0 // 1 = geser pegangan, 2 = sentuh biasa, 3 = menggulir
    private var movingA = false
    private var fx = 0f
    private var fy = 0f
    private var startX = 0f
    private var lastY = 0f
    private fun dp(v: Int) = Ui.dp(context, v)
    private val radius get() = dp(11).toFloat()

    init {
        setWillNotDraw(false)
        menu.background = Ui.rounded(context, Ui.CHIP, 10)
        fun action(label: String, onClick: () -> Unit) {
            menu.addView(TextView(context).apply {
                text = label; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(dp(76), dp(42)))
        }
        action("Salin") { val t = selectedText(); dismiss(); copy(t) }
        action("Tempel") { dismiss(); paste() }
        action("Batal") { dismiss() }
        addView(menu, LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        menu.visibility = View.INVISIBLE
    }

    private fun row(pos: Int) = Math.floorDiv(pos, cols)
    private fun col(pos: Int) = Math.floorMod(pos, cols)

    private fun selectedText(): String {
        val first = minOf(a, b)
        val last = maxOf(a, b)
        return emu.screen.getSelectedText(col(first), row(first), col(last), row(last))
    }

    private fun posAt(x: Float, y: Float): Int {
        val ev = MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, x, y, 0)
        val p = term.getColumnAndRow(ev, true)
        ev.recycle()
        return p[1].coerceIn(-emu.screen.activeTranscriptRows, emu.mRows - 1) * cols + p[0].coerceIn(0, cols - 1)
    }

    /** Pilih kata di titik yang ditekan. */
    private fun selectWord(x: Float, y: Float) {
        val pos = posAt(x, y)
        val line = emu.screen.getSelectedText(0, row(pos), cols - 1, row(pos))
        var from = col(pos)
        var to = from
        while (from > 0 && from - 1 < line.length && line[from - 1] != ' ') from--
        while (to + 1 < line.length && line[to + 1] != ' ') to++
        a = row(pos) * cols + from
        b = row(pos) * cols + to
        invalidate()
        post { placeMenu() }
    }

    private fun placeMenu() {
        val top = term.getPointY(row(minOf(a, b)))
        val bottom = term.getPointY(row(maxOf(a, b)) + 1) + dp(26)
        val y = if (top - menu.height >= 0) top - menu.height else bottom
        menu.translationY = y.coerceIn(0, maxOf(0, height - menu.height)).toFloat()
        menu.visibility = View.VISIBLE
    }

    // digambar ulang dengan perender terminal asli, jadi sorotannya putih seperti di app
    private fun drawTerminal(c: Canvas) {
        val first = minOf(a, b)
        val last = maxOf(a, b)
        c.drawColor(Themes.current(context).bg)
        term.mRenderer.render(emu, c, term.topRow, row(first), row(last), col(first), col(last))
    }

    override fun onDraw(c: Canvas) {
        if (!term.isShown) { post { dismiss() }; return }
        drawTerminal(c)
        paint.color = Color.parseColor("#2196F3")
        val r = radius
        fun handle(pos: Int, side: Int) {
            val x = term.getPointX(col(pos) + if (side > 0) 1 else 0).toFloat()
            val y = term.getPointY(row(pos) + 1).toFloat()
            c.drawCircle(x + side * r, y + r, r, paint)
            c.drawRect(minOf(x, x + side * r), y, maxOf(x, x + side * r), y + r, paint)
        }
        handle(minOf(a, b), -1)
        handle(maxOf(a, b), 1)
        postInvalidateDelayed(100) // output baru tetap terlihat
    }

    // kaca pembesar bawaan Android (Android 9 ke atas)
    private val magnifier by lazy {
        if (android.os.Build.VERSION.SDK_INT >= 28) android.widget.Magnifier(this) else null
    }
    private val showMagnifier = Runnable {
        if (mode == 1 && android.os.Build.VERSION.SDK_INT >= 28) {
            val moving = if (movingA) a else b
            val y = (term.getPointY(row(moving)) + term.getPointY(row(moving) + 1)) / 2f
            magnifier?.show(fx.coerceIn(0f, width.toFloat()), y)
        }
    }

    private fun hideMagnifier() {
        removeCallbacks(showMagnifier)
        if (android.os.Build.VERSION.SDK_INT >= 28) magnifier?.dismiss()
    }

    override fun onDetachedFromWindow() {
        hideMagnifier()
        super.onDetachedFromWindow()
    }

    private fun drag() {
        // bulatan ada di bawah-samping huruf, jadi titik pilih digeser
        val start = if (movingA) a <= b else b < a
        val pos = posAt(fx + if (start) radius else -radius, fy - dp(16))
        if (pos != (if (movingA) a else b)) {
            if (movingA) a = pos else b = pos
            invalidate() // gambar ulang hanya kalau pilihannya berubah, biar ringan
        }
        post(showMagnifier) // setelah layar tergambar
    }

    private val scroller = object : Runnable {
        override fun run() {
            if (mode != 1) return
            val step = if (fy < dp(36)) -1 else if (fy > height - dp(36)) 1 else 0
            if (step != 0) { scrollRows(step); drag() }
            postDelayed(this, 60)
        }
    }

    private val longPress = Runnable {
        if (mode == 2) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            mode = 0
            selectWord(fx, fy)
        }
    }

    private fun scrollRows(n: Int) {
        term.topRow = (term.topRow + n).coerceIn(-emu.screen.activeTranscriptRows, 0)
        invalidate()
    }

    private fun nearHandle(x: Float, y: Float, pos: Int, side: Int): Float {
        val dx = x - (term.getPointX(col(pos) + if (side > 0) 1 else 0) + side * radius)
        val dy = y - (term.getPointY(row(pos) + 1) + radius)
        return dx * dx + dy * dy
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        fx = e.x
        fy = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.x; lastY = e.y
                val first = nearHandle(e.x, e.y, minOf(a, b), -1)
                val last = nearHandle(e.x, e.y, maxOf(a, b), 1)
                val reach = dp(32).toFloat()
                if (minOf(first, last) <= reach * reach) {
                    mode = 1
                    movingA = (first < last) == (a <= b)
                    menu.visibility = View.INVISIBLE
                    post(scroller)
                } else {
                    mode = 2
                    postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == 1) drag()
                if (mode == 2 && (abs(e.x - startX) > dp(10) || abs(e.y - lastY) > dp(10))) {
                    mode = 3
                    removeCallbacks(longPress)
                }
                if (mode == 3) {
                    val line = term.getPointY(1) - term.getPointY(0)
                    val rows = ((e.y - lastY) / line).toInt()
                    if (rows != 0) { scrollRows(-rows); lastY += rows * line }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                removeCallbacks(scroller)
                hideMagnifier()
                val tapped = mode == 2 && e.actionMasked == MotionEvent.ACTION_UP
                mode = 0
                if (tapped) dismiss() else { invalidate(); placeMenu() }
            }
        }
        return true
    }

    fun dismiss() { (parent as? ViewGroup)?.removeView(this) }

    companion object {
        private var active: Selector? = null

        fun dismissAll() { active?.dismiss(); active = null }

        fun show(term: TerminalView, press: MotionEvent, copy: (String) -> Unit, paste: () -> Unit) {
            dismissAll()
            if (term.mEmulator == null) return
            // cari induk FrameLayout, lalu taruh lapisan tepat di atas terminal
            var x = term.left
            var y = term.top
            var p = term.parent
            while (p is ViewGroup && p !is FrameLayout) { x += p.left; y += p.top; p = p.parent }
            val host = p as? FrameLayout ?: return
            val s = Selector(term, copy, paste)
            host.addView(s, FrameLayout.LayoutParams(term.width, term.height, Gravity.TOP or Gravity.LEFT))
            s.translationX = x.toFloat()
            s.translationY = y.toFloat()
            s.selectWord(press.x, press.y)
            active = s
        }
    }
}
