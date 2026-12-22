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
    private val maxBtn: TextView

    private fun dp(v: Int) = Ui.dp(act, v)

    private fun iconBtn(label: String, onClick: () -> Unit) = TextView(act).apply {
        text = label; textSize = 14f; setTextColor(Color.parseColor(Ui.MUTED)); gravity = Gravity.CENTER
        setPadding(dp(11), dp(8), dp(11), dp(8))
        setOnClickListener { onClick() }
    }

    init {
        bg.setColor(Color.parseColor(Ui.PANEL))
        bg.cornerRadius = dp(12).toFloat()
        bg.setStroke(dp(2), Color.parseColor("#2a2a2f"))
        background = bg
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        elevation = dp(8).toFloat()

        val title = TextView(act).apply {
            text = screen.title; textSize = 12f; setTextColor(Color.parseColor(Ui.TEXT)); maxLines = 1
        }
        maxBtn = iconBtn("⤢") { ent.max = !ent.max; applyGeometry() }
        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#202024"))
            setPadding(dp(12), 0, dp(2), 0)
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(maxBtn)
            addView(iconBtn("✕") { onClose(this@TermWindow) })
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

        val body = FrameLayout(act)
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
        bg.setStroke(dp(2), Color.parseColor(if (on) Ui.ACCENT else "#2a2a2f"))
    }

    /** Cari tempat kosong (2 kolom) untuk jendela baru. */
    private fun place() {
        val en = ent
        en.w = (canvas.width * 0.92f).toInt()
        en.h = (canvas.fullHeight * 0.7f).toInt()
        val gap = dp(16)
        val others = TermStore.entries.filter { it !== en && it.w > 0 }
        for (slot in 0 until 40) {
            val x = dp(12) + (slot % 2) * (en.w + gap)
            val y = dp(46) + (slot / 2) * (en.h + gap)
            val free = others.none { x < it.x + it.w && x + en.w > it.x && y < it.y + it.h && y + en.h > it.y }
            if (free) { en.x = x; en.y = y; return }
        }
        en.x = dp(12); en.y = dp(46)
    }

    /** Terapkan posisi/ukuran dunia + kamera (geser & zoom) ke tampilan jendela. */
    fun applyGeometry() {
        val cw = canvas.width; val ch = canvas.height
        if (cw <= 0 || ch <= 0) return
        val en = ent
        if (en.w == 0) place()
        val w: Int
        var h: Int
        val z: Float
        val tx: Float
        var ty: Float
        if (en.max) {
            w = cw; h = ch; z = 1f; tx = 0f; ty = 0f
        } else {
            w = en.w; h = en.h; z = TermStore.zoom
            tx = TermStore.camX + en.x * z
            ty = TermStore.camY + en.y * z
            // keyboard muncul: jendela aktif tetap terlihat utuh
            if (canvas.keyboardOpen && canvas.active === this) {
                h = minOf(h, maxOf(dp(120), (ch / z).toInt()))
                val room = ch - h * z
                ty = ty.coerceIn(minOf(0f, room), maxOf(0f, room))
            }
        }
        val lp = (layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(-2, -2)
        if (lp.width != w || lp.height != h) { lp.width = w; lp.height = h; layoutParams = lp }
        pivotX = 0f; pivotY = 0f
        scaleX = z; scaleY = z
        translationX = tx; translationY = ty
        maxBtn.text = if (en.max) "⤡" else "⤢"
    }
}
