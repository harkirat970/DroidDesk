package dev.androix.app.runtime

data class DesktopResolution(val width: Int, val height: Int) {
    companion object {
        val scales = listOf(100, 125, 150, 175, 200, 250, 300, 350)
        fun refreshRates(width: Int, height: Int, modes: List<Triple<Int, Int, Float>>) =
            modes.filter { it.first == width && it.second == height && it.third in 59f..240f }
                .map { Math.round(it.third) }.distinct().sorted()

        fun viewport(width: Int, height: Int, desktopWidth: Int, desktopHeight: Int): IntArray {
            val fit = minOf(width.toDouble() / desktopWidth, height.toDouble() / desktopHeight)
            val w = Math.round(desktopWidth * fit).toInt()
            val h = Math.round(desktopHeight * fit).toInt()
            return intArrayOf((width - w) / 2, (height - h) / 2, w, h)
        }
        fun landscape(width: Int, height: Int, balanced: Boolean = false): DesktopResolution {
            if (balanced && minOf(width, height) > 720) {
                val ratio = minOf(720.0 / minOf(width, height), 2048.0 / maxOf(width, height))
                return landscape((width * ratio).toInt() and -2, (height * ratio).toInt() and -2)
            }
            val w = maxOf(width, height).coerceIn(320, 4096)
            val h = minOf(width, height).coerceIn(240, minOf(4096, 8388608 / w))
            return DesktopResolution(w, h)
        }
        fun parse(value: String): DesktopResolution? {
            val parts = value.split('x')
            if (parts.size != 2) return null
            val w = parts[0].toIntOrNull() ?: return null
            val h = parts[1].toIntOrNull() ?: return null
            return if (w in 320..4096 && h in 240..4096 && w.toLong() * h <= 8388608) DesktopResolution(w, h) else null
        }
        fun valid(value: String) = value == "native" || value == "balanced" || parse(value) != null
    }
}
