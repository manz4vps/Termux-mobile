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

/** Clipboard bersama: Salin di File HP, Tempel di File VPS. */
object FileClip { var file: File? = null }

class Entry(val name: String, val isDir: Boolean, val size: Long)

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
    private val list = ListView(act)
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

    private fun ls(): List<Entry> {
        val script = "cd " + q(dir) + " && ls . >/dev/null || exit 1; for f in * .[!.]* ..?*; do " +
            "[ -e \"\$f\" ] || [ -L \"\$f\" ] || continue; t=f; n=0; " +
            "if [ -d \"\$f\" ]; then t=d; else n=$(stat -L -c %s \"./\$f\" 2>/dev/null || echo 0); fi; " +
            "printf '%s\\0%s\\0%s\\0' \$t \"\$n\" \"\$f\"; done"
        return exec(script).split('\u0000').chunked(3).filter { it.size == 3 }
            .map { Entry(it[2], it[0] == "d", it[1].trim().toLongOrNull() ?: 0) }
            .sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
    }

    private fun run(work: () -> Unit) {
        io.execute {
            try {
                work()
                val all = ls()
                act.runOnUiThread { show(all) }
            } catch (e: Exception) {
                act.runOnUiThread { path.text = dir; toast("Gagal: ${e.message}") }
            }
        }
    }

    private fun show(all: List<Entry>) {
        items = all
        path.text = dir
        list.adapter = ArrayAdapter(act, android.R.layout.simple_list_item_1,
            all.map { if (it.isDir) "📁  ${it.name}" else "📄  ${it.name}  (${it.size / 1024} KB)" })
    }

    fun view(): View = root ?: LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        val bar = LinearLayout(act)
        bar.addView(Ui.chip(act, "Konek") { login() })
        bar.addView(Ui.chip(act, "⬆ Naik") { goUp() })
        bar.addView(Ui.chip(act, "📋 Tempel") { paste() })
        bar.addView(Ui.chip(act, "↻") { run {} })
        addView(bar)
        val places = LinearLayout(act)
        places.addView(Ui.chip(act, "Home") { run { dir = exec("cd && pwd").trimEnd('\n') } })
        places.addView(Ui.chip(act, "Penyimpanan HP") { run { dir = exec("cd /storage/emulated/0 && ls . >/dev/null && pwd").trimEnd('\n') } })
        addView(places)
        path.setPadding(Ui.dp(act, 12), Ui.dp(act, 8), Ui.dp(act, 12), Ui.dp(act, 8))
        addView(path)
        addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        list.setOnItemClickListener { _, _, i, _ ->
            val e = items[i]
            if (e.isDir) open(e.name) else actions(e)
        }
        list.setOnItemLongClickListener { _, _, i, _ -> actions(items[i]); true }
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
            if (session?.isConnected == true) run {} else login()
            return
        }
        val (u, h, sshPort) = t
        val p = if (sshPort == 22) prefs.getInt("port_$h", 22) else sshPort
        val user = u.ifEmpty { prefs.getString("sftpUser", "root")!! }
        val key = "$user@$h:$p"
        if (key == current && session?.isConnected == true) run {}
        else connect(h, p, user, passwords[key] ?: "")
    }

    private fun full(name: String) = dir.trimEnd('/') + "/" + name

    private fun open(name: String) {
        val next = full(name)
        run { dir = exec("cd " + q(next) + " && pwd").trimEnd('\n') }
    }

    fun goUp(): Boolean {
        if (session == null || dir == "/") return false
        dir = dir.substringBeforeLast('/').ifEmpty { "/" }
        run {}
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
                        session?.disconnect(); session = null; target = null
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
                        run {}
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

    private fun paste() {
        val f = FileClip.file ?: return toast("Salin dulu file di File HP")
        val go = {
            val dst = full(f.name)
            path.text = "Mengupload ${f.name}…"
            run { upload(f, dst); act.runOnUiThread { toast("Upload selesai") } }
        }
        if (items.none { it.name == f.name }) go()
        else AlertDialog.Builder(act).setTitle("Timpa ${f.name}?")
            .setPositiveButton("Timpa") { _, _ -> go() }.setNegativeButton("Batal", null).show()
    }

    private fun actions(e: Entry) {
        val remote = q(full(e.name))
        val menu = if (e.isDir) arrayOf("Hapus (folder kosong)") else arrayOf("Download ke HP", "Hapus")
        AlertDialog.Builder(act).setTitle(e.name).setItems(menu) { _, i ->
            if (menu[i] == "Download ke HP") {
                path.text = "Mengunduh ${e.name}…"
                run {
                    val out = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    out.mkdirs()
                    var f = File(out, e.name)
                    var n = 1
                    while (f.exists()) f = File(out, "${n++}_${e.name}")
                    try { f.outputStream().use { exec("cat < $remote", output = it) } }
                    catch (x: Exception) { f.delete(); throw x }
                    act.runOnUiThread { toast("Tersimpan: ${f.path}") }
                }
            } else AlertDialog.Builder(act).setTitle("Hapus ${e.name} dari VPS?")
                .setPositiveButton("Hapus") { _, _ -> run {
                    exec("if [ -d $remote ] && [ ! -L $remote ]; then rmdir $remote; else rm -f $remote; fi")
                } }
                .setNegativeButton("Batal", null).show()
        }.show()
    }

    fun close() {
        session?.disconnect()
        io.shutdown()
    }
}
