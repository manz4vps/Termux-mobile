package com.vsmobile

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Jendela terminal mengambang: geser lewat judul, ubah ukuran lewat sudut kanan bawah. */
class TermWindow(
    private val act: Activity,
    val screen: TerminalScreen,
    private val canvas: TermCanvas,
    private val onFocus: (TermWindow) -> Unit,
    private val onClose: (TermWindow) -> Unit
) : FrameLayout(act) {

    private val ent get() = screen.entry
    private val bg = GradientDrawable()
    private val bar: LinearLayout
    private val body: FrameLayout

    private fun dp(v: Int) = Ui.dp(act, v)

    /** Titik bulat ala jendela sshx, dengan area sentuh yang lebih besar. */
    private fun dot(color: String, onClick: () -> Unit) = FrameLayout(act).apply {
        addView(View(act).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(color)) }
        }, FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER))
        setOnClickListener { onClick() }
    }

    init {
        bg.setColor(Themes.current(act).bg)
        bg.cornerRadius = dp(10).toFloat()
        bg.setStroke(dp(1), Color.parseColor("#2e2e33"))
        background = bg
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        elevation = dp(8).toFloat()
        setPadding(dp(1), dp(1), dp(1), dp(1))

        val title = TextView(act).apply {
            text = screen.title; textSize = 12f; setTextColor(Color.parseColor(Ui.TEXT)); maxLines = 1
            gravity = Gravity.CENTER
        }
        bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), 0, dp(5), 0)
            addView(dot("#ef4444") { onClose(this@TermWindow) }, LinearLayout.LayoutParams(dp(24), -1))
            addView(dot("#eab308") { ent.max = false; defaultSize(); applyGeometry() }, LinearLayout.LayoutParams(dp(24), -1))
            addView(dot("#22c55e") { ent.max = !ent.max; applyGeometry() }, LinearLayout.LayoutParams(dp(24), -1))
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(View(act), LinearLayout.LayoutParams(dp(72), 1))
        }

        // geser jendela lewat judul
        bar.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
            override fun onTouch(v: View, ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = ev.rawX; sy = ev.rawY; ox = ent.x; oy = ent.y
                        post { onFocus(this@TermWindow) }
                    }
                    MotionEvent.ACTION_MOVE -> if (!ent.max) {
                        ent.x = ox + ((ev.rawX - sx) / TermStore.zoom).toInt()
                        ent.y = oy + ((ev.rawY - sy) / TermStore.zoom).toInt()
                        applyGeometry()
                    }
                }
                return true
            }
        })

        body = FrameLayout(act).apply { setPadding(dp(8), dp(2), dp(8), dp(8)) }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(-1, dp(36)))
            addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        addView(col, FrameLayout.LayoutParams(-1, -1))

        // ubah ukuran lewat sudut kanan bawah
        val handle = TextView(act).apply {
            text = "◢"; textSize = 16f; setTextColor(Color.parseColor(Ui.MUTED))
            gravity = Gravity.CENTER
        }
        handle.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var ow = 0; var oh = 0
            override fun onTouch(v: View, ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = ev.rawX; sy = ev.rawY; ow = ent.w; oh = ent.h
                        post { onFocus(this@TermWindow) }
                    }
                    MotionEvent.ACTION_MOVE -> if (!ent.max) {
                        val minW = dp(180); val minH = dp(120)
                        ent.w = (ow + (ev.rawX - sx) / TermStore.zoom).toInt().coerceIn(minW, maxOf(minW, canvas.width * 3))
                        ent.h = (oh + (ev.rawY - sy) / TermStore.zoom).toInt().coerceIn(minH, maxOf(minH, canvas.fullHeight * 3))
                        applyGeometry()
                    }
                }
                return true
            }
        })
        addView(handle, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.BOTTOM or Gravity.END))

        (screen.root.parent as? ViewGroup)?.removeView(screen.root)
        body.addView(screen.root, FrameLayout.LayoutParams(-1, -1))
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) post { onFocus(this) }
        return false
    }

    fun setActive(on: Boolean) {
        bg.setStroke(dp(1), Color.parseColor(if (on) "#52525b" else "#2e2e33"))
    }

    fun applyTheme() {
        bg.setColor(Themes.current(act).bg)
        screen.applyTheme()
        invalidate()
    }

    private fun defaultSize() {
        ent.w = (canvas.width * 0.9f).toInt()
        ent.h = (canvas.fullHeight * 0.4f).toInt()
    }

    /** Cari tempat kosong (2 kolom) untuk jendela baru. */
    private fun place() {
        val en = ent
        defaultSize()
        val gap = dp(16)
        val others = TermStore.entries.filter { it !== en && it.w > 0 }
        val left = (canvas.width - en.w) / 2
        val top = dp(92)
        // dua baris ke bawah, lalu kolom berikutnya di kanan
        for (slot in 0 until 40) {
            val x = left + (slot / 2) * (en.w + gap)
            val y = top + (slot % 2) * (en.h + gap)
            val free = others.none { x < it.x + it.w && x + en.w > it.x && y < it.y + it.h && y + en.h > it.y }
            if (free) { en.x = x; en.y = y; return }
        }
        en.x = left; en.y = top
    }

    /** Geser pandangan sekali supaya baris kursor kelihatan (dipakai saat keyboard muncul). */
    fun showCursor() {
        val en = ent
        if (en.max) return
        val em = en.session?.emulator ?: return
        val z = TermStore.zoom
        val cursorY = en.y + dp(38) + (en.h - dp(48)) * (em.cursorRow + 1) / maxOf(1, em.mRows)
        val screenY = TermStore.camY + cursorY * z
        val bottom = canvas.height - dp(8)
        val top = dp(92)
        if (screenY > bottom) TermStore.camY -= screenY - bottom
        else if (screenY < top) TermStore.camY += top - screenY
    }

    /** Terapkan posisi/ukuran dunia + kamera (geser & zoom) ke tampilan jendela. */
    fun applyGeometry() {
        val cw = canvas.width; val ch = canvas.height
        if (cw <= 0 || ch <= 0) return
        val en = ent
        if (en.w == 0) place()
        val w: Int
        val h: Int
        val z: Float
        val tx: Float
        val ty: Float
        if (en.max) {
            w = cw; h = ch - dp(84); z = 1f; tx = 0f; ty = dp(84).toFloat()
        } else {
            w = en.w; h = en.h; z = TermStore.zoom
            tx = TermStore.camX + en.x * z
            ty = TermStore.camY + en.y * z
        }
        val lp = (layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(-2, -2)
        if (lp.width != w || lp.height != h) { lp.width = w; lp.height = h; layoutParams = lp }
        pivotX = 0f; pivotY = 0f
        scaleX = z; scaleY = z
        translationX = tx; translationY = ty
    }
}
