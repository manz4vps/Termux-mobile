package com.vsmobile

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.Button

object Ui {
    const val BG = "#0f0f10"
    const val PANEL = "#18181b"
    const val CHIP = "#26262b"
    const val ACCENT = "#8b5cf6"
    const val TEXT = "#e4e4e7"
    const val MUTED = "#9d9da6"
    const val GREEN = "#22c55e"
    const val YELLOW = "#eab308"
    const val RED = "#ef4444"

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun rounded(ctx: Context, color: String, radius: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(color)); cornerRadius = dp(ctx, radius).toFloat()
    }

    fun chip(ctx: Context, label: String, onClick: () -> Unit) = Button(ctx).apply {
        text = label; isAllCaps = false; textSize = 13f; setTextColor(Color.parseColor(TEXT))
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(dp(ctx, 12), dp(ctx, 7), dp(ctx, 12), dp(ctx, 7))
        background = rounded(ctx, CHIP, 8)
        setOnClickListener { onClick() }
    }
}
