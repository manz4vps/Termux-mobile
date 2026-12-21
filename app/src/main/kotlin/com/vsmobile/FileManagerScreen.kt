package com.vsmobile

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** File manager: workspace, home, seluruh isi Linux (rootfs), dan penyimpanan HP. */
class FileManagerScreen(
    private val act: Activity,
    private val rootfs: File,
    private val onOpenInTerminal: (String) -> Unit
) {
    private fun dp(v: Int) = Ui.dp(act, v)

    private val workspace = Proot.workspace(act)
    private val sdcard: File = Environment.getExternalStorageDirectory()
    private val home = File(rootfs, "root")
    private val roots = listOf(workspace, home, rootfs, sdcard)

    private var dir: File = workspace
    private var clip: File? = null
    private var clipMove = false
    private val items = mutableListOf<File>()
    private var rootView: View? = null
    private lateinit var pathView: TextView
    private lateinit var emptyView: TextView
    private lateinit var pasteBtn: Button
    private lateinit var adapter: BaseAdapter

    private val dateFmt = SimpleDateFormat("dd MMM yy HH:mm", Locale.getDefault())

    fun view(): View = rootView ?: build().also { rootView = it }

    private fun toast(t: String) = Toast.makeText(act, t, Toast.LENGTH_SHORT).show()

    private fun isDir(f: File) = try { f.isDirectory } catch (_: Exception) { false }

    private fun human(b: Long): String {
        if (b < 1024) return "$b B"
        val u = arrayOf("KB", "MB", "GB")
        var v = b.toDouble(); var i = -1
        while (v >= 1024 && i < 2) { v /= 1024; i++ }
        return String.format(Locale.US, "%.1f %s", v, u[i])
    }

    /** Path dilihat dari dalam Linux (untuk cd di terminal), atau null kalau di luar. */
    private fun linuxPath(f: File): String? {
        val p = f.absolutePath
        fun under(b: File) = p == b.absolutePath || p.startsWith(b.absolutePath + "/")
        return when {
            under(workspace) -> "/root/workspace" + p.removePrefix(workspace.absolutePath)
            under(sdcard) -> "/sdcard" + p.removePrefix(sdcard.absolutePath)
            under(rootfs) -> p.removePrefix(rootfs.absolutePath).ifEmpty { "/" }
            else -> null
        }
    }

    // ---------- UI ----------
    private fun row(views: List<View>) = HorizontalScrollView(act).apply {
        isHorizontalScrollBarEnabled = false
        addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            views.forEach { addView(it, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(3), 0, dp(3), 0) }) }
        })
    }

    private fun build(): View {
        pathView = TextView(act).apply {
            textSize = 12f; setTextColor(Color.parseColor(Ui.MUTED)); typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        emptyView = TextView(act).apply {
            textSize = 14f; setTextColor(Color.parseColor(Ui.MUTED)); gravity = Gravity.CENTER
            setPadding(dp(24), dp(32), dp(24), dp(32))
        }
        pasteBtn = Ui.chip(act, "Tempel") { paste() }.apply { visibility = View.GONE }

        val places = row(listOf(
            Ui.chip(act, "Workspace") { go(workspace) },
            Ui.chip(act, "Home") { go(home) },
            Ui.chip(act, "Linux /") { go(rootfs) },
            Ui.chip(act, "Penyimpanan HP") { go(sdcard) }
        ))
        val tools = row(listOf(
            Ui.chip(act, "↑ Naik") { if (!goUp()) toast("Sudah di paling atas") },
            Ui.chip(act, "+ Folder") { newItem(true) },
            Ui.chip(act, "+ File") { newItem(false) },
            pasteBtn,
            Ui.chip(act, "Buka di terminal") {
                val lp = linuxPath(dir)
                if (lp != null) onOpenInTerminal(lp) else toast("Folder ini tidak bisa dibuka di terminal")
            }
        ))

        adapter = object : BaseAdapter() {
            override fun getCount() = items.size
            override fun getItem(p: Int) = items[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
                val f = items[p]
                val r = (convert as? LinearLayout) ?: LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    addView(TextView(act).apply { textSize = 15f; setTextColor(Color.parseColor(Ui.TEXT)); maxLines = 1 })
                    addView(TextView(act).apply { textSize = 11f; setTextColor(Color.parseColor(Ui.MUTED)) })
                }
                val link = Files.isSymbolicLink(f.toPath())
                val d = isDir(f)
                (r.getChildAt(0) as TextView).text = (if (link) "🔗 " else if (d) "📁 " else "📄 ") + f.name
                val date = dateFmt.format(Date(f.lastModified()))
                (r.getChildAt(1) as TextView).text = if (d) date else human(f.length()) + "  •  " + date
                return r
            }
        }
        val list = ListView(act).apply {
            adapter = this@FileManagerScreen.adapter
            divider = ColorDrawable(Color.parseColor("#26262b")); dividerHeight = 1
            setOnItemClickListener { _, _, pos, _ -> onTap(items[pos]) }
            setOnItemLongClickListener { _, _, pos, _ -> actions(items[pos]); true }
        }

        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(Ui.BG))
            addView(places); addView(tools); addView(pathView)
            addView(emptyView)
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        refresh()
        return root
    }

    fun refresh() {
        val l = try { dir.listFiles() } catch (_: Exception) { null }
        items.clear()
        if (l != null) items.addAll(l.sortedWith(compareBy<File>({ !isDir(it) }, { it.name.lowercase() })))
        pathView.text = linuxPath(dir) ?: dir.absolutePath
        emptyView.text = when {
            l == null -> "Folder ini tidak bisa dibaca. Kalau ini penyimpanan HP, aktifkan izin 'akses semua file' di Setelan."
            l.isEmpty() -> "Folder kosong"
            else -> ""
        }
        emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        pasteBtn.visibility = if (clip != null) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun go(f: File) { dir = f; refresh() }

    /** true kalau berhasil naik satu folder; false kalau sudah di akar. */
    fun goUp(): Boolean {
        if (roots.any { it.absolutePath == dir.absolutePath }) return false
        val p = dir.parentFile ?: return false
        go(p)
        return true
    }

    private fun onTap(f: File) { if (isDir(f)) go(f) else actions(f) }

    // ---------- Aksi ----------
    private fun actions(f: File) {
        val d = isDir(f)
        val o = mutableListOf<Pair<String, () -> Unit>>()
        if (d) o.add("Buka" to { go(f) })
        val lp = linuxPath(f)
        if (d && lp != null) o.add("Buka di terminal" to { onOpenInTerminal(lp) })
        if (!d && f.length() <= 512 * 1024) o.add("Edit teks" to { edit(f) })
        o.add("Salin" to { clip = f; clipMove = false; refresh(); toast("Salin: ${f.name}. Buka folder tujuan lalu tekan Tempel.") })
        o.add("Pindahkan" to { clip = f; clipMove = true; refresh(); toast("Pindah: ${f.name}. Buka folder tujuan lalu tekan Tempel.") })
        o.add("Ganti nama" to { rename(f) })
        o.add("Hapus" to { delete(f) })
        o.add("Info" to { info(f) })
        AlertDialog.Builder(act).setTitle(f.name)
            .setItems(o.map { it.first }.toTypedArray()) { _, i -> o[i].second() }
            .show()
    }

    private fun ask(title: String, initial: String, onOk: (String) -> Unit) {
        val et = EditText(act).apply {
            setText(initial); setSingleLine(true); setSelectAllOnFocus(true)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        AlertDialog.Builder(act).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ ->
                val t = et.text.toString().trim()
                if (t.isNotEmpty() && !t.contains('/')) onOk(t) else toast("Nama tidak valid")
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun newItem(folder: Boolean) {
        ask(if (folder) "Folder baru" else "File baru", "") { name ->
            val f = File(dir, name)
            if (f.exists()) toast("Sudah ada")
            else try {
                if (folder) f.mkdirs() else f.createNewFile()
                refresh()
            } catch (e: Exception) { toast("Gagal: $e") }
        }
    }

    private fun rename(f: File) {
        ask("Ganti nama", f.name) { name ->
            val t = File(f.parentFile, name)
            if (t.exists()) toast("Nama itu sudah dipakai")
            else if (f.renameTo(t)) refresh() else toast("Gagal mengganti nama")
        }
    }

    private fun delete(f: File) {
        AlertDialog.Builder(act).setTitle("Hapus ${f.name}?")
            .setMessage("Ini tidak bisa dibatalkan." + if (isDir(f)) " Semua isi folder ikut terhapus." else "")
            .setPositiveButton("Hapus") { _, _ ->
                Thread {
                    val err = try { Extractor.rmrf(f); null } catch (e: Exception) { e.toString() }
                    act.runOnUiThread { if (err != null) toast("Gagal: $err"); refresh() }
                }.start()
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun info(f: File) {
        val sb = StringBuilder()
        sb.append("Nama: ").append(f.name).append('\n')
        sb.append("Path: ").append(f.absolutePath).append('\n')
        linuxPath(f)?.let { sb.append("Di Linux: ").append(it).append('\n') }
        if (Files.isSymbolicLink(f.toPath()))
            sb.append("Symlink ke: ").append(try { Files.readSymbolicLink(f.toPath()).toString() } catch (_: Exception) { "?" }).append('\n')
        if (!isDir(f)) sb.append("Ukuran: ").append(human(f.length())).append('\n')
        sb.append("Diubah: ").append(dateFmt.format(Date(f.lastModified()))).append('\n')
        sb.append("Izin: ").append(if (f.canRead()) "r" else "-").append(if (f.canWrite()) "w" else "-").append(if (f.canExecute()) "x" else "-")
        AlertDialog.Builder(act).setTitle("Info").setMessage(sb.toString()).setPositiveButton("OK", null).show()
    }

    private fun edit(f: File) {
        val text = try { f.readText() } catch (e: Exception) { toast("Tidak bisa dibaca: $e"); return }
        if (text.contains('\u0000')) { toast("File ini bukan teks"); return }
        val et = EditText(act).apply {
            setText(text); typeface = Typeface.MONOSPACE; textSize = 13f
            gravity = Gravity.TOP or Gravity.START; minLines = 12
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        AlertDialog.Builder(act).setTitle(f.name)
            .setView(ScrollView(act).apply { addView(et) })
            .setPositiveButton("Simpan") { _, _ ->
                try { f.writeText(et.text.toString()); refresh(); toast("Tersimpan") }
                catch (e: Exception) { toast("Gagal menyimpan: $e") }
            }
            .setNegativeButton("Batal", null).show()
    }

    // ---------- Salin / pindah ----------
    private fun copyRec(src: File, dst: File) {
        val sp = src.toPath()
        if (Files.isSymbolicLink(sp)) {
            Files.copy(sp, dst.toPath(), LinkOption.NOFOLLOW_LINKS, StandardCopyOption.REPLACE_EXISTING)
        } else if (src.isDirectory) {
            dst.mkdirs()
            src.listFiles()?.forEach { copyRec(it, File(dst, it.name)) }
        } else {
            Files.copy(sp, dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
            if (src.canExecute()) dst.setExecutable(true, false)
        }
    }

    private fun paste() {
        val src = clip ?: return
        val target = dir
        if (isDir(src) && (target.absolutePath == src.absolutePath || target.absolutePath.startsWith(src.absolutePath + "/"))) {
            toast("Folder tidak bisa disalin ke dalam dirinya sendiri"); return
        }
        var dst = File(target, src.name)
        if (clipMove && dst.absolutePath == src.absolutePath) { clip = null; refresh(); return }
        var n = 1
        while (dst.exists()) { dst = File(target, "${src.name} ($n)"); n++ }
        val move = clipMove
        toast(if (move) "Memindahkan..." else "Menyalin...")
        Thread {
            val err = try {
                if (move) {
                    if (!src.renameTo(dst)) { copyRec(src, dst); Extractor.rmrf(src) }
                } else copyRec(src, dst)
                null
            } catch (e: Exception) { e.toString() }
            act.runOnUiThread {
                if (err == null) { if (move) clip = null; toast("Selesai") } else toast("Gagal: $err")
                refresh()
            }
        }.start()
    }
}
