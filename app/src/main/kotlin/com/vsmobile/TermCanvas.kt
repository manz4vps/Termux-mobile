package com.vsmobile

import android.content.Context
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout

/** Kanvas ala sshx: cubit untuk zoom, geser area kosong untuk pindah pandangan. */
class TermCanvas(ctx: Context) : FrameLayout(ctx) {
    var onCameraChanged: (() -> Unit)? = null
    var active: TermWindow? = null
    /** Tinggi kanvas saat keyboard tertutup. */
    var fullHeight = 0
        private set

    private val grid = DotGridDrawable(ctx)
    private var lastX = 0f
    private var lastY = 0f
    private var focusX = 0f
    private var focusY = 0f
    private var pinched = false
    private var savedCamY = 0f
    private var panned = false

    private val windows get() = (0 until childCount).mapNotNull { getChildAt(it) as? TermWindow }
    private val hasMax get() = windows.any { it.screen.entry.max }
    val keyboardOpen get() = height < fullHeight - Ui.dp(context, 120)

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
            focusX = d.focusX; focusY = d.focusY
            return true
        }

        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (hasMax) return true
            panned = true
            TermStore.camX += d.focusX - focusX
            TermStore.camY += d.focusY - focusY
            focusX = d.focusX; focusY = d.focusY
            zoomBy(d.scaleFactor, d.focusX, d.focusY)
            return true
        }
    })

    init { background = grid }

    fun zoomBy(factor: Float, fx: Float, fy: Float) {
        val old = TermStore.zoom
        val z = (old * factor).coerceIn(0.3f, 2f)
        TermStore.camX = fx - (fx - TermStore.camX) * z / old
        TermStore.camY = fy - (fy - TermStore.camY) * z / old
        TermStore.zoom = z
        relayout()
    }

    fun centerOn(w: TermWindow) {
        val e = w.screen.entry
        if (e.w == 0) w.applyGeometry()
        val z = TermStore.zoom
        TermStore.camX = width / 2f - (e.x + e.w / 2f) * z
        TermStore.camY = Ui.dp(context, 92) - e.y * z
        relayout()
    }

    /** Kembali ke 100% dan pusatkan jendela aktif. */
    fun resetView() {
        TermStore.zoom = 1f
        val a = active
        if (a != null) centerOn(a) else { TermStore.camX = 0f; TermStore.camY = 0f; relayout() }
    }

    fun relayout() {
        windows.forEach { it.applyGeometry() }
        grid.setCamera(TermStore.camX, TermStore.camY, TermStore.zoom)
        onCameraChanged?.invoke()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val wasOpen = oldh > 0 && oldh < fullHeight - Ui.dp(context, 120)
        fullHeight = if (w != oldw) h else maxOf(fullHeight, h)
        val isOpen = keyboardOpen
        post {
            if (isOpen && !wasOpen) {
                savedCamY = TermStore.camY
                panned = false
                active?.showCursor()
            } else if (!isOpen && wasOpen && !panned) {
                TermStore.camY = savedCamY
            }
            relayout()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pinched = false; lastX = ev.x; lastY = ev.y }
            MotionEvent.ACTION_POINTER_DOWN -> pinched = true
        }
        scaler.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    // dua jari = gerakan kanvas, kecuali ada jendela layar penuh (cubit = zoom font)
    override fun onInterceptTouchEvent(ev: MotionEvent) = ev.pointerCount >= 2 && !hasMax

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_MOVE && ev.pointerCount == 1 && !pinched && !hasMax) {
            panned = true
            TermStore.camX += ev.x - lastX
            TermStore.camY += ev.y - lastY
            lastX = ev.x; lastY = ev.y
            relayout()
        }
        return true
    }
}
