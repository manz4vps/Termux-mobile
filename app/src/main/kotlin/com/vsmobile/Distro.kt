package com.vsmobile

import android.content.Context
import org.json.JSONArray

data class Distro(val id: String, val label: String, val file: String, val sizeMb: Long)

fun loadDistros(ctx: Context): List<Distro> {
    val s = ctx.assets.open("distros.json").bufferedReader().use { it.readText() }
    val a = JSONArray(s)
    return (0 until a.length()).map {
        val o = a.getJSONObject(it)
        Distro(o.getString("id"), o.getString("label"), o.getString("file"), o.optLong("sizeMb"))
    }
}
