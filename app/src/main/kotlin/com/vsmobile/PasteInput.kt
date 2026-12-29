package com.vsmobile

import android.content.ClipboardManager
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import com.termux.view.TerminalView

/** Penerima keyboard untuk TerminalView, supaya tombol "Tempel" di keyboard HP jalan. */
class PasteInput(private val term: TerminalView) : View(term.context) {
    init { isFocusable = true; isFocusableInTouchMode = true }

    private fun paste() {
        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
        val text = clip?.getItemAt(0)?.coerceToText(context)?.toString()
        if (!text.isNullOrEmpty()) term.mEmulator?.paste(text)
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(attrs: EditorInfo): InputConnection? {
        val inner = term.onCreateInputConnection(attrs) ?: return null
        return object : InputConnectionWrapper(inner, true) {
            override fun performContextMenuAction(id: Int): Boolean {
                if (id != android.R.id.paste && id != android.R.id.pasteAsPlainText) return super.performContextMenuAction(id)
                paste()
                return true
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_PASTE) { paste(); return true }
        return term.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        term.onKeyUp(keyCode, event) || super.onKeyUp(keyCode, event)

    companion object {
        /** Munculkan keyboard; penerimanya dipasang di sebelah terminal. */
        fun show(term: TerminalView) {
            val parent = term.parent as? ViewGroup
            var target: View = term
            if (parent != null) {
                target = (0 until parent.childCount).map { parent.getChildAt(it) }.firstOrNull { it is PasteInput }
                    ?: PasteInput(term).also { parent.addView(it, 1, 1) }
            }
            target.requestFocus()
            term.context.getSystemService(InputMethodManager::class.java).showSoftInput(target, 0)
        }
    }
}
