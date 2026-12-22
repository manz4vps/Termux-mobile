package com.vsmobile

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** Latar gelap bertitik-titik seperti kanvas sshx, ikut bergeser dan zoom. */
class DotGridDrawable(ctx: Context) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2a2a30") }
    private val base = Ui.dp(ctx, 22).toFloat()
    private val r = maxOf(1f, Ui.dp(ctx, 1).toFloat())
    private var camX = 0f
    private var camY = 0f
    private var zoom = 1f

    fun setCamera(x: Float, y: Float, z: Float) {
        camX = x; camY = y; zoom = z
        invalidateSelf()
    }

    override fun draw(c: Canvas) {
        c.drawColor(Color.parseColor(Ui.BG))
        var step = base * zoom
        while (step < base * 0.7f) step *= 2
        val b = bounds
        var y = camY.mod(step)
        while (y < b.height()) {
            var x = camX.mod(step)
            while (x < b.width()) { c.drawCircle(x, y, r, paint); x += step }
            y += step
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
