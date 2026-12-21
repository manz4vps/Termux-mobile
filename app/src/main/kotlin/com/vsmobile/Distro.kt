package com.vsmobile

import org.json.JSONObject

data class Distro(val id: String, val label: String, val file: String, val sizeMb: Long)

data class AssetManifest(val distros: List<Distro>)

fun fetchManifest(): AssetManifest {
    if (BuildConfig.GH_REPO.isEmpty()) throw java.io.IOException("Repo GitHub tidak diset di build")
    val j = JSONObject(Net.fetchText(Net.baseUrl() + (if (android.os.Process.is64Bit()) "manifest.json" else "manifest-armhf.json")))
    val a = j.getJSONArray("distros")
    val list = (0 until a.length()).map {
        val o = a.getJSONObject(it)
        Distro(o.getString("id"), o.getString("label"), o.getString("file"), o.optLong("sizeMb"))
    }
    return AssetManifest(list)
}
