package com.fatix.color

data class Palette(val name: String, val colors: List<Int>)

object PaletteCodec {
    fun encode(list: List<Palette>): String = list.joinToString("\n") { p ->
        p.name.replace('|', ' ').replace('\n', ' ') + "|" + p.colors.joinToString(",")
    }

    fun decode(text: String): List<Palette> = text.lines().filter { it.isNotBlank() }.mapNotNull { line ->
        val i = line.indexOf('|')
        if (i < 0) null
        else Palette(line.substring(0, i), line.substring(i + 1).split(',').mapNotNull { it.trim().toIntOrNull() })
    }

    private fun hexList(vararg v: Long): List<Int> = v.map { it.toInt() }

    fun defaults(): List<Palette> = listOf(
        Palette("Basic", hexList(0xFF000000, 0xFF4B5563, 0xFFFFFFFF, 0xFFEF4444, 0xFFF97316, 0xFFEAB308,
            0xFF22C55E, 0xFF14B8A6, 0xFF3B82F6, 0xFF8B5CF6, 0xFFEC4899, 0xFF92400E)),
        Palette("Pastel", hexList(0xFFFFB3BA, 0xFFFFDFBA, 0xFFFFFFBA, 0xFFBAFFC9, 0xFFBAE1FF, 0xFFD5BAFF)),
        Palette("Earth", hexList(0xFF3E2723, 0xFF6D4C41, 0xFFA1887F, 0xFF8D6E63, 0xFF556B2F, 0xFFC2B280)),
        Palette("My colors", emptyList())
    )
}

object ColorHistory {
    fun push(history: List<Int>, color: Int, max: Int = 24): List<Int> =
        (listOf(color) + history.filter { it != color }).take(max)
}
