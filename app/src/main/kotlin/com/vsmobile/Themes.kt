package com.vsmobile

import android.content.Context
import android.graphics.Color
import com.termux.terminal.TerminalColors
import java.util.Properties

class TermTheme(val name: String, private val bgHex: String, val fgHex: String, val palette: String) {
    val bg: Int get() = Color.parseColor("#$bgHex")
    fun properties() = Properties().also { p ->
        p.setProperty("background", "#$bgHex")
        p.setProperty("foreground", "#$fgHex")
        p.setProperty("cursor", "#$fgHex")
        palette.split(" ").forEachIndexed { i, c -> p.setProperty("color$i", "#$c") }
    }
}

object Themes {
    val all = listOf(
        TermTheme("VS Code Dark", "181818", "d4d4d4", "000000 cd3131 0dbc79 e5e510 2472c8 bc3fbc 11a8cd e5e5e5 666666 f14c4c 23d18b f5f543 3b8eea d670d6 29b8db ffffff"),
        TermTheme("Hybrid", "1d1f21", "c5c8c6", "282a2e a54242 8c9440 de935f 5f819d 85678f 5e8d87 707880 373b41 cc6666 b5bd68 f0c674 81a2be b294bb 8abeb7 c5c8c6"),
        TermTheme("Rosé Pine", "191724", "e0def4", "26233a eb6f92 31748f f6c177 9ccfd8 c4a7e7 ebbcba e0def4 6e6a86 eb6f92 31748f f6c177 9ccfd8 c4a7e7 ebbcba e0def4"),
        TermTheme("Ubuntu", "300a24", "eeeeec", "2e3436 cc0000 4e9a06 c4a000 3465a4 75507b 06989a d3d7cf 555753 ef2929 8ae234 fce94f 729fcf ad7fa8 34e2e2 eeeeec"),
        TermTheme("Dracula", "282a36", "f8f8f2", "21222c ff5555 50fa7b f1fa8c bd93f9 ff79c6 8be9fd f8f8f2 6272a4 ff6e6e 69ff94 ffffa5 d6acff ff92df a4ffff ffffff"),
        TermTheme("GitHub Dark", "0d1117", "c9d1d9", "484f58 ff7b72 3fb950 d29922 58a6ff bc8cff 39c5cf b1bac4 6e7681 ffa198 56d364 e3b341 79c0ff d2a8ff 56d4dd f0f6fc"),
        TermTheme("Gruvbox Dark", "282828", "ebdbb2", "282828 cc241d 98971a d79921 458588 b16286 689d6a a89984 928374 fb4934 b8bb26 fabd2f 83a598 d3869b 8ec07c ebdbb2"),
        TermTheme("Solarized Dark", "002b36", "839496", "073642 dc322f 859900 b58900 268bd2 d33682 2aa198 eee8d5 002b36 cb4b16 586e75 657b83 839496 6c71c4 93a1a1 fdf6e3"),
        TermTheme("Tokyo Night", "1a1b26", "c0caf5", "15161e f7768e 9ece6a e0af68 7aa2f7 bb9af7 7dcfff a9b1d6 414868 f7768e 9ece6a e0af68 7aa2f7 bb9af7 7dcfff c0caf5")
    )

    fun current(ctx: Context): TermTheme {
        val name = ctx.getSharedPreferences("vs", Context.MODE_PRIVATE).getString("theme", null)
        return all.firstOrNull { it.name == name } ?: all[0]
    }

    /** Terapkan skema warna ke emulator (sesi baru otomatis ikut). */
    fun apply(ctx: Context) {
        TerminalColors.COLOR_SCHEME.updateWith(current(ctx).properties())
    }
}
