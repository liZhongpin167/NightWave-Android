package io.github.lizhongpin167.nightwave.ui

/** Sliding, edge-clamped ARGB window. Each pass also transposes for contiguous reads. */
internal fun blurPixels(pixels: IntArray, width: Int, height: Int, radius: Int, checkActive: () -> Unit = {}) {
    require(width > 0 && height > 0 && pixels.size == width * height && radius in 1..52)
    val temp = IntArray(pixels.size)
    val count = 2 * radius + 1
    fun pass(src: IntArray, dest: IntArray, w: Int, h: Int) {
        for (y in 0 until h) {
            if (y % 32 == 0) checkActive()
            val base = y * w
            var a = 0; var r = 0; var g = 0; var b = 0
            for (x in -radius..radius) {
                val c = src[base + x.coerceIn(0, w - 1)]
                a += c ushr 24; r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255
            }
            for (x in 0 until w) {
                dest[x * h + y] = (a/count shl 24) or (r/count shl 16) or (g/count shl 8) or (b/count)
                val add = src[base + minOf(w - 1, x + radius + 1)]
                val sub = src[base + maxOf(0, x - radius)]
                a += (add ushr 24) - (sub ushr 24)
                r += (add shr 16 and 255) - (sub shr 16 and 255)
                g += (add shr 8 and 255) - (sub shr 8 and 255)
                b += (add and 255) - (sub and 255)
            }
        }
    }
    repeat(3) {
        pass(pixels, temp, width, height)
        pass(temp, pixels, height, width)
    }
}
