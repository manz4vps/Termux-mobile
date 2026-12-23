package com.vsmobile

import android.os.Build
import org.json.JSONObject
import java.io.IOException

data class Distro(val id: String, val label: String, val file: String, val sizeMb: Long)

data class Manifest(
    val csVersion: String,
    val csFile: String,
    val csSizeMb: Long,
    val distros: List<Distro>
)

/** arm64 untuk HP 64-bit, armhf untuk HP 32-bit, null kalau CPU tidak didukung. */
fun deviceArch(): String? {
    val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: return null
    return when {
        abi.startsWith("arm64") -> "arm64"
        abi.startsWith("armeabi") -> "armhf"
        else -> null
    }
}

fun fetchManifest(): Manifest {
    if (BuildConfig.GH_REPO.isEmpty()) throw IOException("Repo GitHub tidak diset di build")
    val arch = deviceArch()
        ?: throw IOException("CPU tidak didukung: ${Build.SUPPORTED_ABIS.joinToString()}")
    val text = try {
        Net.fetchText(Net.baseUrl() + "manifest-$arch.json")
    } catch (e: IOException) {
        if (arch == "arm64") Net.fetchText(Net.baseUrl() + "manifest.json")
        else throw IOException("Paket untuk HP $arch belum ada di release assets (${e.message}). Jalankan workflow Build Assets; kalau tetap gagal berarti distro 32-bit belum tersedia.")
    }
    val j = JSONObject(text)
    val cs = j.getJSONObject("codeServer")
    val a = j.getJSONArray("distros")
    val list = (0 until a.length()).map {
        val o = a.getJSONObject(it)
        Distro(o.getString("id"), o.getString("label"), o.getString("file"), o.optLong("sizeMb"))
    }
    return Manifest(cs.getString("version"), cs.getString("file"), cs.optLong("sizeMb"), list)
}
