package com.vsmobile

import android.app.Activity
import android.app.AlertDialog
import android.os.Environment
import android.text.InputType
import android.view.View
import android.widget.*
import com.jcraft.jsch.*
import java.io.*
import java.util.concurrent.Executors

data class Entry(val name: String, val isDir: Boolean, val size: Long, val date: Long = 0)

/** File manager VPS lewat perintah shell SSH (tidak butuh SFTP). Jaringan di satu thread. */
class SftpScreen(private val act: Activity) {
    private val io = Executors.newSingleThreadExecutor()
    private var session: Session? = null
    private var dir = "/"
    private var items = listOf<Entry>()
    @Volatile var target: Pair<String, Int>? = null
        private set
    private val prefs = act.getSharedPreferences("vs", Activity.MODE_PRIVATE)
    private val path = TextView(act)
    private val zlist: ZList by lazy {
        ZList(act, { open(it) }, { actions(items[it]) }, { copy(it) }, { paste() },
            { delete(picked()) }, { rename(items[it]) })
    }
    // daftar folder yang sudah pernah diambil, supaya buka folder langsung tampil
    private val cache = java.util.concurrent.ConcurrentHashMap<String, List<Entry>>()
    private val ahead = Executors.newSingleThreadExecutor()
    private var root: View? = null

    private fun toast(t: String) = Toast.makeText(act, t, Toast.LENGTH_LONG).show()

    private fun q(v: String) = "'" + v.replace("'", "'\\''") + "'"

    /** Jalankan perintah di VPS; input dikirim ke stdin, stdout ditulis ke output. */
    private fun exec(cmd: String, input: InputStream? = null, output: OutputStream? = null): String {
        val s = session?.takeIf { it.isConnected } ?: error("Belum konek, tekan Konek")
        val ch = s.openChannel("exec") as ChannelExec
        try {
            ch.setCommand("sh -c " + q(cmd))
            val err = ByteArrayOutputStream()
            ch.setErrStream(err)
            if (input != null) ch.setInputStream(input)
            val from = ch.inputStream
            ch.connect(15000)
            val buf = ByteArrayOutputStream()
            from.copyTo(output ?: buf)
            while (!ch.isClosed) Thread.sleep(30)
            if (ch.exitStatus != 0) error(err.toString().trim().ifEmpty { "kode ${ch.exitStatus}" })
            return buf.toString("UTF-8")
        } finally { ch.disconnect() }
    }

    private fun ls(d: String = dir): List<Entry> {
        val script = "cd " + q(d) + " && ls . >/dev/null || exit 1; " +
            "stat -L -c '%F|%s|%Y|%n' -- * .[!.]* ..?* 2>/dev/null; true"
        return parse(exec(script).lineSequence())
    }

    private fun parse(lines: Sequence<String>): List<Entry> =
        lines.map { it.split('|', limit = 4) }.filter { it.size == 4 }
            .map { Entry(it[3], it[0] == "directory", it[1].toLongOrNull() ?: 0, it[2].toLongOrNull() ?: 0) }
            .toList().sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))

    /** Ambil isi semua subfolder sekaligus (satu perintah) di belakang layar. */
    private fun prefetch(parent: String, children: List<Entry>) {
        if (children.none { it.isDir }) return
        ahead.execute {
            try {
                val script = "cd " + q(parent) + " || exit 1; for d in */ .[!.]*/; do [ -r \"\$d\" ] || continue; " +
                    "echo \"@\$d\"; (cd \"./\$d\" && stat -L -c '%F|%s|%Y|%n' -- * .[!.]* ..?* 2>/dev/null); done; true"
                exec(script).split("\n@").forEach { block ->
                    val name = block.substringBefore('\n').removePrefix("@").removeSuffix("/")
                    if (name.isNotEmpty() && name != "*" && name != ".[!.]*")
                        cache[parent.trimEnd('/') + "/" + name] = parse(block.lineSequence().drop(1))
                }
            } catch (_: Exception) {} // gagal ambil duluan tidak masalah
        }
    }

    private fun job(work: () -> Unit) {
        io.execute {
            try {
                work()
                val d = dir
                val all = ls(d)
                cache[d] = all
                act.runOnUiThread { if (d == dir) { if (all != items || path.text != d) show(all); prefetch(d, all) } }
            } catch (e: Exception) {
                act.runOnUiThread { path.text = dir; toast("Gagal: ${e.message}") }
            }
        }
    }

    private fun show(all: List<Entry>) {
        items = all
        path.text = dir
        render()
    }

    private fun render() {
        val fmt = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault())
        zlist.set(items.map {
            ZItem(it.name, it.isDir, if (it.isDir) "Folder" else "${it.size / 1024} KB", fmt.format(java.util.Date(it.date * 1000)))
        })
    }

    fun view(): View = root ?: LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        val bar = LinearLayout(act)
        bar.addView(Ui.chip(act, "Konek") { login() })
        bar.addView(Ui.chip(act, "⬆ Naik") { goUp() })
        bar.addView(Ui.chip(act, "↻") { job {} })
        addView(bar)
        val places = LinearLayout(act)
        places.addView(Ui.chip(act, "Home") { job { dir = exec("cd && pwd").trimEnd('\n') } })
        places.addView(Ui.chip(act, "Penyimpanan HP") { job { dir = exec("cd /storage/emulated/0 && ls . >/dev/null && pwd").trimEnd('\n') } })
        addView(places)
        path.setPadding(Ui.dp(act, 12), Ui.dp(act, 8), Ui.dp(act, 12), Ui.dp(act, 8))
        addView(path)
        addView(zlist, LinearLayout.LayoutParams(-1, 0, 1f))
        root = this
        // dipanggil setiap halaman File VPS dibuka
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { autoConnect() }
            override fun onViewDetachedFromWindow(v: View) {}
        })
    }

    private var current = ""
    private val passwords = HashMap<String, String>() // hanya di memori

    private fun autoConnect() {
        val t = NetInfo.sshLogin()
        if (t == null) {
            if (session?.isConnected == true) job {} else login()
            return
        }
        val (u, h, sshPort) = t
        val p = if (sshPort == 22) prefs.getInt("port_$h", 22) else sshPort
        val user = u.ifEmpty { prefs.getString("sftpUser", "root")!! }
        val key = "$user@$h:$p"
        if (key == current && session?.isConnected == true) job {}
        else connect(h, p, user, passwords[key] ?: "")
    }

    private fun full(name: String) = dir.trimEnd('/') + "/" + name

    private fun open(i: Int) {
        val e = items[i]
        if (!e.isDir) return actions(e)
        go(full(e.name))
    }

    private fun go(next: String) {
        dir = next
        val saved = cache[next]
        if (saved != null) show(saved) else { show(emptyList()); path.text = "Membuka…" }
        job {} // segarkan diam-diam
    }

    fun goUp(): Boolean {
        if (session == null || dir == "/" || dir == "/storage/emulated/0") return false
        go(dir.substringBeforeLast('/').ifEmpty { "/" })
        return true
    }

    private fun login() {
        val ssh = NetInfo.sshLogin()
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        fun field(hint: String, value: String) = EditText(act).also {
            it.hint = hint; it.setText(value); it.isSingleLine = true; box.addView(it)
        }
        val host = field("IP / host VPS", ssh?.second ?: prefs.getString("sftpHost", "")!!)
        val port = field("Port", ssh?.let { prefs.getInt("port_${it.second}", it.third).toString() } ?: prefs.getString("sftpPort", "22")!!)
        val user = field("User", ssh?.first?.ifEmpty { null } ?: prefs.getString("sftpUser", "root")!!)
        val pass = field("Password (kosongkan kalau pakai SSH key)", "")
        pass.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        AlertDialog.Builder(act).setTitle("Konek VPS").setView(box)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Konek") { _, _ ->
                val h = host.text.toString().trim()
                val p = port.text.toString().toIntOrNull() ?: 22
                val u = user.text.toString().trim()
                val pw = pass.text.toString()
                connect(h, p, u, pw)
            }.show()
    }

    private fun connect(h: String, p: Int, u: String, pw: String) {
                prefs.edit().putString("sftpHost", h).putString("sftpPort", "$p").putString("sftpUser", u).apply()
                path.text = "Menyambung ke $h…"
                io.execute {
                    try {
                        session?.disconnect(); session = null; target = null; cache.clear()
                        val j = JSch()
                        val ssh = File(Termux.HOME, ".ssh").apply { mkdirs() }
                        j.setKnownHosts(File(ssh, "known_hosts_sftp").path)
                        if (pw.isEmpty()) listOf("id_ed25519", "id_ecdsa", "id_rsa").map { File(ssh, it) }
                            .filter { it.exists() }.forEach { j.addIdentity(it.path) }
                        val s = j.getSession(u, h, p)
                        if (pw.isNotEmpty()) s.setPassword(pw)
                        // host baru dipercaya sekali; kalau kuncinya berubah, ditolak
                        s.userInfo = object : UserInfo {
                            override fun getPassphrase(): String? = null
                            override fun getPassword(): String = pw
                            override fun promptPassword(m: String) = false
                            override fun promptPassphrase(m: String) = false
                            override fun promptYesNo(m: String) = !m.contains("CHANGED")
                            override fun showMessage(m: String) {}
                        }
                        s.setConfig("StrictHostKeyChecking", "ask")
                        s.serverAliveInterval = 30000
                        s.connect(15000)
                        session = s
                        // HP (Android): mulai di penyimpanan internal; VPS: di home
                        dir = exec("d=/storage/emulated/0; if ls \$d >/dev/null 2>&1; then echo \$d; else pwd; fi").trimEnd('\n'); target = h to p
                        current = "$u@$h:$p"
                        prefs.edit().putInt("port_$h", p).apply()
                        if (pw.isNotEmpty()) passwords[current] = pw
                        job {}
                    } catch (e: Exception) {
                        act.runOnUiThread {
                            path.text = "Belum konek"
                            // belum punya key / password salah: minta password
                            if (e.message?.contains("Auth") == true || e.message?.contains("ConnectException") == true) login()
                            if (pw.isNotEmpty() || e.message?.contains("Auth") != true) toast("Gagal konek: ${e.message}")
                        }
                    }
                }
    }

    private fun upload(src: File, dst: String) {
        if (src.isDirectory) {
            exec("mkdir -p " + q(dst))
            src.listFiles()?.forEach { upload(it, "$dst/${it.name}") }
        } else {
            // tulis ke file sementara, cek ukurannya, baru timpa tujuan
            val tmp = q("$dst.part")
            val cmd = "cat > $tmp && [ $(wc -c < $tmp) -eq ${src.length()} ] && cat $tmp > ${q(dst)}; r=$?; rm -f $tmp; exit \$r"
            src.inputStream().use { exec(cmd, input = it) }
        }
    }

    private fun picked(): List<Entry> = zlist.selected.map { items[it] }

    private fun copy(cut: Boolean) = setClip(picked(), cut)

    private fun setClip(l: List<Entry>, cut: Boolean) {
        if (l.isEmpty()) return toast("Ketuk ikon folder/file untuk memilih")
        val paths = l.map { full(it.name) to it.isDir }
        FileClip.clear(); FileClip.remote = paths; FileClip.cut = cut; FileClip.owner = current
        FileClip.pull = { dest, done ->
            io.execute {
                try {
                    paths.forEach { (p, d) -> download(p, d, dest) }
                    if (cut) { paths.forEach { exec("rm -rf -- " + q(it.first)) }; FileClip.clear() }
                    act.runOnUiThread { toast("Selesai diunduh"); done() }
                } catch (e: Exception) { act.runOnUiThread { toast("Gagal: ${e.message}"); done() } }
            }
        }
        render()
        toast("${l.size} item disalin. Tempel di File VPS atau File HP.")
    }

    private fun download(remote: String, isDir: Boolean, into: File) {
        val name = remote.substringAfterLast('/')
        var f = File(into, name)
        var n = 1
        while (f.exists()) f = File(into, "${n++}_$name")
        if (isDir) {
            if (!f.mkdirs()) error("Tidak bisa membuat folder ${f.path}")
            ls(remote).forEach { download("$remote/${it.name}", it.isDir, f) }
        } else try { f.outputStream().use { exec("cat < " + q(remote), output = it) } }
        catch (x: Exception) { f.delete(); throw x }
    }

    private fun paste() {
        val local = FileClip.files
        val remote = FileClip.remote
        val cut = FileClip.cut
        val names = local.map { it.name } + remote.map { it.first.substringAfterLast('/') }
        if (names.isEmpty()) return toast("Clipboard kosong")
        if (remote.isNotEmpty() && FileClip.owner != current) return toast("Itu dari server lain, tempel dulu ke File HP")
        val target = dir
        val go = {
            path.text = "Menempel ${names.size} item…"
            job {
                local.forEach { upload(it, full(it.name)); if (cut) Bootstrap.rmrf(it) }
                remote.forEach { exec((if (cut) "mv -- " else "cp -r -- ") + q(it.first) + " " + q("$target/")) }
                if (cut) FileClip.clear()
                act.runOnUiThread { toast("Selesai") }
            }
        }
        if (items.none { it.name in names }) go()
        else AlertDialog.Builder(act).setTitle("Timpa file yang namanya sama?")
            .setPositiveButton("Timpa") { _, _ -> go() }.setNegativeButton("Batal", null).show()
    }

    private fun delete(l: List<Entry>) {
        if (l.isEmpty()) return toast("Belum ada yang dipilih")
        val paths = l.map { q(full(it.name)) }
        AlertDialog.Builder(act).setTitle("Hapus ${l.size} item dari VPS beserta isinya?")
            .setPositiveButton("Hapus") { _, _ -> job { exec("rm -rf -- " + paths.joinToString(" ")) } }
            .setNegativeButton("Batal", null).show()
    }

    private fun actions(e: Entry) {
        val menu = arrayOf("Salin", "Pindahkan", "Download ke HP", "Hapus", "Edit teks")
        AlertDialog.Builder(act).setTitle(e.name).setItems(menu) { _, i ->
            when (i) {
                0 -> setClip(listOf(e), false)
                1 -> setClip(listOf(e), true)
                2 -> {
                    val remote = full(e.name)
                    path.text = "Mengunduh ${e.name}…"
                    job {
                        val out = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        out.mkdirs()
                        download(remote, e.isDir, out)
                        act.runOnUiThread { toast("Tersimpan di Download") }
                    }
                }
                3 -> delete(listOf(e))
                else -> edit(e)
            }
        }.show()
    }

    private fun edit(e: Entry) {
        if (e.isDir || e.size > EditorActivity.MAX_BYTES) return toast("Tidak bisa diedit")
        val remote = full(e.name)
        path.text = "Membuka ${e.name}…"
        job {
            val f = File(File(act.cacheDir, "edit").apply { mkdirs() }, e.name)
            f.outputStream().use { exec("cat < " + q(remote), output = it) }
            EditorActivity.onSaved = { saved ->
                io.execute {
                    try { upload(saved, remote); act.runOnUiThread { toast("Tersimpan di server") } }
                    catch (x: Exception) { act.runOnUiThread { toast("Gagal simpan ke server: ${x.message}") } }
                }
            }
            act.runOnUiThread {
                act.startActivity(android.content.Intent(act, EditorActivity::class.java)
                    .putExtra("path", f.path).putExtra("display", remote))
            }
        }
    }

    private fun rename(e: Entry) {
        val input = EditText(act).apply { setText(e.name) }
        AlertDialog.Builder(act).setTitle("Ganti nama").setView(input)
            .setPositiveButton("OK") { _, _ ->
                val n = input.text.toString().trim()
                if (n.isEmpty() || '/' in n) toast("Nama tidak valid")
                else job { exec("[ ! -e ${q(full(n))} ] && mv -- ${q(full(e.name))} ${q(full(n))}") }
            }.setNegativeButton("Batal", null).show()
    }

    fun close() {
        session?.disconnect()
        io.shutdown()
        ahead.shutdownNow()
    }
}
