package com.vsmobile

import android.app.Activity
import android.graphics.Color
import android.view.*
import android.widget.*
import java.io.File

class ZItem(val name: String, val isDir: Boolean, val info: String)

/** Clipboard bersama File HP dan File VPS. */
object FileClip {
    var files: List<File> = emptyList()
    var remote: List<Pair<String, Boolean>> = emptyList() // path, folder?
    var owner = ""
    var cut = false
    var pull: ((File, () -> Unit) -> Unit)? = null // unduh isi clipboard VPS ke folder HP
    fun clear() { files = emptyList(); remote = emptyList(); pull = null }
}

/** Daftar ala ZArchiver: ketuk ikon untuk memilih, tombol aksi di bawah. */
class ZList(private val act: Activity, onOpen: (Int) -> Unit, onMore: (Int) -> Unit,
            actions: List<Pair<String, () -> Unit>>) : LinearLayout(act) {
    private var items = listOf<ZItem>()
    val selected = sortedSetOf<Int>()
    private fun dp(v: Int) = Ui.dp(act, v)
    private fun label(size: Float, color: String) = TextView(act).apply {
        textSize = size; setTextColor(Color.parseColor(color)); maxLines = 1
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, c: View?, parent: ViewGroup?): View {
            val item = items[p]
            val on = p in selected
            return LinearLayout(act).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(7), dp(10), dp(7))
                if (on) setBackgroundColor(Color.parseColor("#2e2545"))
                addView(label(20f, Ui.TEXT).apply {
                    text = if (on) "✓" else if (item.isDir) "📁" else "📄"
                    gravity = Gravity.CENTER
                    background = Ui.rounded(act, if (on) Ui.ACCENT else Ui.CHIP, 8)
                    setOnClickListener { toggle(p) }
                }, LinearLayout.LayoutParams(dp(44), dp(44)))
                addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, 0, 0)
                    addView(label(15f, Ui.TEXT).apply { text = item.name })
                    addView(label(11f, Ui.MUTED).apply { text = item.info })
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
    }

    init {
        orientation = LinearLayout.VERTICAL
        val list = ListView(act)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, p, _ -> if (selected.isEmpty()) onOpen(p) else toggle(p) }
        list.setOnItemLongClickListener { _, _, p, _ -> onMore(p); true }
        addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = LinearLayout(act)
        bar.setBackgroundColor(Color.parseColor(Ui.PANEL))
        val all: Pair<String, () -> Unit> = "Semua" to {
            if (selected.size == items.size) selected.clear() else selected.addAll(items.indices)
            adapter.notifyDataSetChanged()
        }
        for ((name, onTap) in listOf(all) + actions) bar.addView(label(13f, Ui.TEXT).apply {
            text = name; gravity = Gravity.CENTER
            setOnClickListener { onTap() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        addView(bar)
    }

    private fun toggle(p: Int) {
        if (!selected.remove(p)) selected.add(p)
        adapter.notifyDataSetChanged()
    }

    fun set(new: List<ZItem>) { items = new; selected.clear(); adapter.notifyDataSetChanged() }
}
