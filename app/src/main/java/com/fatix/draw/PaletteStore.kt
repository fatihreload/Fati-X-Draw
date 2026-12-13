package com.fatix.draw

import android.content.Context
import com.fatix.color.Palette
import com.fatix.color.PaletteCodec

class PaletteStore(context: Context) {
    private val prefs = context.getSharedPreferences("fatix_colors", Context.MODE_PRIVATE)

    fun loadPalettes(): List<Palette> {
        val s = prefs.getString("palettes", null)
        val d = if (s != null) PaletteCodec.decode(s) else emptyList()
        return if (d.isEmpty()) PaletteCodec.defaults() else d
    }

    fun savePalettes(l: List<Palette>) { prefs.edit().putString("palettes", PaletteCodec.encode(l)).apply() }

    fun loadHistory(): List<Int> =
        (prefs.getString("history", "") ?: "").split(',').mapNotNull { it.toIntOrNull() }

    fun saveHistory(h: List<Int>) { prefs.edit().putString("history", h.joinToString(",")).apply() }
}
