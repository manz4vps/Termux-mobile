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
