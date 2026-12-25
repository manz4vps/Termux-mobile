package com.vsmobile

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

object NetInfo {
    /** IP router (default gateway) dari jaringan aktif, atau null kalau tidak ada. */
    fun gateway(ctx: Context): String? {
        return try {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val net = cm.activeNetwork ?: return null
            val lp = cm.getLinkProperties(net) ?: return null
            val routes = lp.routes.filter { it.isDefaultRoute && it.gateway != null }
            val r = routes.firstOrNull { it.gateway is Inet4Address } ?: routes.firstOrNull()
            r?.gateway?.hostAddress?.substringBefore('%')
        } catch (_: Exception) { null }
    }

    /** IP HP di Wi-Fi/LAN (IPv4). */
    fun localIp(): String? = try {
        val addrs = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<Inet4Address>().map { ni.name to it.hostAddress } }
        (addrs.firstOrNull { it.first.startsWith("wlan") || it.first.startsWith("ap") || it.first.startsWith("eth") }
            ?: addrs.firstOrNull())?.second
    } catch (_: Exception) { null }

    /** Host & port dari proses ssh terbaru milik app ini, atau null. */
    fun sshTarget(): Pair<String, Int>? = sshLogin()?.let { it.second to it.third }

    /** (user, host, port) dari proses ssh terbaru; user kosong kalau tidak ditulis. */
    fun sshLogin(): Triple<String, String, Int>? {
        val procs = File("/proc").listFiles()?.filter { it.name.toIntOrNull() != null }
            ?.sortedByDescending { it.name.toInt() } ?: return null
        for (p in procs) {
            val a = try { File(p, "cmdline").readText().split('\u0000').filter { it.isNotEmpty() } } catch (_: Exception) { continue }
            if (a.firstOrNull()?.substringAfterLast('/') !in listOf("ssh", "dbclient")) continue
            var port = 22
            var user = ""
            var dest: String? = null
            var i = 1
            while (i < a.size) {
                val s = a[i]
                if (s.startsWith("-")) {
                    if (s.length >= 2 && s[1] in "BbcDEeFIiJLlmOoPpQRSWw") {
                        val v = if (s.length > 2) s.substring(2) else a.getOrNull(++i)
                        if (s[1] == 'l') user = v ?: ""
                        if (s[1] == 'o' && v != null && v.startsWith("Port=", true)) port = v.substring(5).toIntOrNull() ?: port
                        if (s[1] == 'p') port = v?.toIntOrNull() ?: 22
                    }
                } else if (dest == null) dest = s // opsi masih boleh ditulis setelah tujuan
                else break // selebihnya perintah remote
                i++
            }
            val d = dest ?: continue
            if (d.startsWith("ssh://")) {
                val u = try { java.net.URI(d) } catch (_: Exception) { continue }
                val h = u.host ?: continue
                return Triple(u.userInfo ?: user, h, if (u.port > 0) u.port else port)
            }
            return Triple(d.substringBeforeLast('@', user), d.substringAfterLast('@'), port)
        }
        return null
    }

    /** Waktu sambung TCP ke port SSH (tetap jalan walau VPS memblokir ICMP). */
    fun tcpPing(host: String, port: Int): Int? = try {
        java.net.Socket().use {
            val addr = java.net.InetSocketAddress(host, port)
            val t0 = System.nanoTime()
            it.connect(addr, 2000)
            maxOf(1, ((System.nanoTime() - t0) / 1_000_000).toInt())
        }
    } catch (_: Exception) { null }

    /** Ping 1x, hasil dalam ms atau null kalau timeout. */
    fun ping(host: String): Int? {
        try {
            if (File("/system/bin/ping").exists()) {
                val p = ProcessBuilder("/system/bin/ping", "-c", "1", "-W", "1", host).redirectErrorStream(true).start()
                val finished = p.waitFor(3, TimeUnit.SECONDS)
                val out = p.inputStream.bufferedReader().readText()
                if (!finished) p.destroy()
                val m = Regex("time[=<]([0-9.]+)").find(out)
                if (m != null) return maxOf(1, m.groupValues[1].toDouble().roundToInt())
                if (finished && p.exitValue() == 0) return 1
            }
        } catch (_: Exception) {}
        return try {
            val t0 = System.nanoTime()
            if (InetAddress.getByName(host).isReachable(1500)) maxOf(1, ((System.nanoTime() - t0) / 1_000_000).toInt()) else null
        } catch (_: Exception) { null }
    }
}
