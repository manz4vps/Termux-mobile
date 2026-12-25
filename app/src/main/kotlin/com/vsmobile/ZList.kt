package com.vsmobile

import android.app.Activity
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.*
import android.widget.*
import java.io.File

class ZItem(val name: String, val isDir: Boolean, val info: String, val date: String)

/** Clipboard bersama File HP dan File VPS. */
object FileClip {
    var files: List<File> = emptyList()
    var remote: List<Pair<String, Boolean>> = emptyList()
    var owner = ""
    var cut = false
    var pull: ((File, () -> Unit) -> Unit)? = null
    val empty get() = files.isEmpty() && remote.isEmpty()
    fun clear() { files = emptyList(); remote = emptyList(); pull = null }
}

/** Ikon folder / file yang digambar sendiri. */
class FileIcon(private val folder: Boolean) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        c.save()
        c.translate(bounds.left.toFloat(), bounds.top.toFloat())
        c.scale(bounds.width() / 48f, bounds.height() / 48f)
        fun box(color: String, l: Int, t: Int, r: Int, b: Int) {
            p.color = Color.parseColor(color)
            c.drawRoundRect(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), 4f, 4f, p)
        }
        if (folder) {
            box("#c98f4a", 3, 7, 24, 18); box("#f4f4f5", 8, 10, 41, 24); box("#e5ab62", 3, 15, 45, 42)
        } else {
            box("#4f6d9e", 9, 4, 41, 44); box("#f4f4f5", 3, 17, 30, 38)
            for (y in listOf(22, 27, 32)) box("#4f6d9e", 7, y, 26, y + 2)
        }
        c.restore()
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Daftar ala ZArchiver: ketuk ikon untuk memilih, bar aksi muncul saat perlu. */
class ZList(
    private val act: Activity, onOpen: (Int) -> Unit, private val onMore: (Int) -> Unit,
    private val onCopy: (Boolean) -> Unit, private val onPaste: () -> Unit,
    private val onDelete: () -> Unit, private val onRename: (Int) -> Unit
) : LinearLayout(act) {
    private var items = listOf<ZItem>()
    val selected = sortedSetOf<Int>()
    private val top = LinearLayout(act)
    private val bar = LinearLayout(act)
    private fun dp(v: Int) = Ui.dp(act, v)
    private fun label(size: Float, color: String = Ui.TEXT) = TextView(act).apply {
        textSize = size; setTextColor(Color.parseColor(color))
    }

    private class Holder(val icon: ImageView, val name: TextView, val info: TextView, val date: TextView)

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, c: View?, parent: ViewGroup?): View {
            val row = c ?: newRow()
            val h = row.tag as Holder
            val item = items[p]
            row.setBackgroundColor(Color.parseColor(if (p in selected) "#1f5f59" else Ui.BG))
            h.icon.setImageDrawable(FileIcon(item.isDir))
            h.icon.setOnClickListener { toggle(p) }
            h.name.text = item.name
            h.info.text = item.info
            h.date.text = item.date
            return row
        }
    }

    private fun newRow(): View {
        val icon = ImageView(act)
        val name = label(15f).apply { maxLines = 2 }
        val info = label(12f, Ui.MUTED)
        val date = label(12f, Ui.MUTED)
        return LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(12), dp(6))
            addView(icon, LinearLayout.LayoutParams(dp(46), dp(46)))
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
                addView(name)
                addView(LinearLayout(act).apply {
                    addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(date)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            tag = Holder(icon, name, info, date)
        }
    }

    init {
        orientation = LinearLayout.VERTICAL
        top.setBackgroundColor(Color.parseColor("#0b2a33"))
        bar.setBackgroundColor(Color.parseColor("#0b2a33"))
        val list = ListView(act)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, p, _ -> if (selected.isEmpty()) onOpen(p) else toggle(p) }
        list.setOnItemLongClickListener { _, _, p, _ -> toggle(p); true }
        addView(top, LinearLayout.LayoutParams(-1, dp(46)))
        addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(bar, LinearLayout.LayoutParams(-1, dp(56)))
        update()
    }

    private fun button(to: LinearLayout, text: String, onClick: () -> Unit) {
        to.addView(label(12f).apply {
            this.text = text; gravity = Gravity.CENTER
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(0, -1, 1f))
    }

    private fun single(action: (Int) -> Unit) {
        if (selected.size == 1) action(selected.first())
        else Toast.makeText(act, "Pilih satu item saja", Toast.LENGTH_SHORT).show()
    }

    private fun update() {
        adapter.notifyDataSetChanged()
        top.removeAllViews()
        bar.removeAllViews()
        val picking = selected.isNotEmpty()
        top.visibility = if (picking) View.VISIBLE else View.GONE
        bar.visibility = if (picking || !FileClip.empty) View.VISIBLE else View.GONE
        if (picking) {
            button(top, "✕  Batal") { selected.clear(); update() }
            button(top, "${selected.size}/${items.size}") {}
            button(top, "▣  Semua") { selected.addAll(items.indices); update() }
            button(bar, "⧉\nSalin") { onCopy(false) }
            button(bar, "➜\nPindahkan") { onCopy(true) }
            button(bar, "Ｉ\nGanti nama") { single(onRename) }
            button(bar, "🗑\nHapus") { onDelete() }
            button(bar, "⋮\nLainnya") { single(onMore) }
        } else {
            button(bar, "📋\nTempel") { onPaste() }
            button(bar, "✕\nBatal") { FileClip.clear(); update() }
        }
    }

    private fun toggle(p: Int) {
        if (!selected.remove(p)) selected.add(p)
        update()
    }

    fun set(new: List<ZItem>) { items = new; selected.clear(); update() }
}
