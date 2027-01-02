package app.aurora.gallery.core

import java.io.OutputStream

/** A small animated GIF writer. Each frame gets its own palette of up to 256 colours. */
class GifEncoder(private val out: OutputStream, private val width: Int, private val height: Int) {
    private var finished = false

    init {
        require(width in 1..65535 && height in 1..65535)
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        short(width)
        short(height)
        out.write(0) // no global colour table
        out.write(0)
        out.write(0)
        // Repeat forever.
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11))
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(3, 1, 0, 0, 0))
    }

    /** [pixels] are ARGB, row by row. [delayMs] is how long the frame stays. */
    fun frame(pixels: IntArray, delayMs: Int) {
        check(!finished)
        require(pixels.size == width * height)
        val palette = palette(pixels)
        var bits = 1
        while (1 shl bits < palette.size) bits++
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0x04))
        short((delayMs / 10).coerceIn(2, 65535))
        out.write(0)
        out.write(0)
        out.write(0x2C)
        short(0)
        short(0)
        short(width)
        short(height)
        out.write(0x80 or (bits - 1))
        for (i in 0 until (1 shl bits)) {
            val c = palette.getOrElse(i) { 0 }
            out.write(c shr 16 and 255)
            out.write(c shr 8 and 255)
            out.write(c and 255)
        }
        compress(dither(pixels, palette), maxOf(2, bits))
    }

    fun finish() {
        if (finished) return
        finished = true
        out.write(0x3B)
        out.flush()
    }

    private fun short(v: Int) {
        out.write(v and 255)
        out.write(v shr 8 and 255)
    }

    /** Median cut over a 15-bit histogram. */
    private fun palette(pixels: IntArray): IntArray {
        val count = IntArray(32768)
        for (p in pixels) count[key(p)]++
        val used = (0 until 32768).filter { count[it] > 0 }.toIntArray()
        class Box(val colors: IntArray) {
            val total = colors.sumOf { count[it].toLong() }
            var channel = 0
            var spread = 0
            init {
                for (c in 0..2) {
                    var low = 31
                    var high = 0
                    for (k in colors) {
                        val v = k shr (10 - c * 5) and 31
                        if (v < low) low = v
                        if (v > high) high = v
                    }
                    if (high - low > spread) {
                        spread = high - low
                        channel = c
                    }
                }
            }
        }
        val boxes = mutableListOf(Box(used))
        while (boxes.size < 256) {
            val box = boxes.filter { it.colors.size > 1 }.maxByOrNull { it.total * it.spread } ?: break
            val shift = 10 - box.channel * 5
            val sorted = box.colors.sortedBy { it shr shift and 31 }.toIntArray()
            var seen = 0L
            var cut = 0
            while (cut < sorted.size - 1 && seen + count[sorted[cut]] <= box.total / 2) seen += count[sorted[cut++]]
            cut = cut.coerceIn(1, sorted.size - 1)
            boxes.remove(box)
            boxes.add(Box(sorted.copyOfRange(0, cut)))
            boxes.add(Box(sorted.copyOfRange(cut, sorted.size)))
        }
        return IntArray(boxes.size) { i ->
            var r = 0L
            var g = 0L
            var b = 0L
            for (k in boxes[i].colors) {
                val n = count[k]
                r += (k shr 10 and 31).toLong() * n
                g += (k shr 5 and 31).toLong() * n
                b += (k and 31).toLong() * n
            }
            val n = boxes[i].total.coerceAtLeast(1)
            fun wide(v: Long) = (v * 255 / (31 * n)).toInt()
            (wide(r) shl 16) or (wide(g) shl 8) or wide(b)
        }
    }

    private fun key(p: Int) = (p shr 19 and 31 shl 10) or (p shr 11 and 31 shl 5) or (p shr 3 and 31)

    /** Nearest palette colour with light ordered dithering, which stays steady between frames. */
    private fun dither(pixels: IntArray, palette: IntArray): ByteArray {
        val cache = IntArray(32768) { -1 }
        val pattern = intArrayOf(-6, 2, -4, 4, 6, -2, 4, -4, -3, 5, -5, 3, 7, -1, 5, -3)
        val result = ByteArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            val d = pattern[(i / width and 3) * 4 + (i % width and 3)]
            val r = ((p shr 16 and 255) + d).coerceIn(0, 255)
            val g = ((p shr 8 and 255) + d).coerceIn(0, 255)
            val b = ((p and 255) + d).coerceIn(0, 255)
            val k = (r shr 3 shl 10) or (g shr 3 shl 5) or (b shr 3)
            var best = cache[k]
            if (best < 0) {
                var bestDistance = Int.MAX_VALUE
                for (j in palette.indices) {
                    val c = palette[j]
                    val dr = (c shr 16 and 255) - r
                    val dg = (c shr 8 and 255) - g
                    val db = (c and 255) - b
                    val distance = dr * dr * 3 + dg * dg * 4 + db * db * 2
                    if (distance < bestDistance) {
                        bestDistance = distance
                        best = j
                    }
                }
                cache[k] = best
            }
            result[i] = best.toByte()
        }
        return result
    }

    /** Variable-width LZW as the GIF format defines it. */
    private fun compress(indices: ByteArray, minSize: Int) {
        out.write(minSize)
        val block = ByteArray(255)
        var used = 0
        var bits = 0
        var pending = 0
        fun byte(v: Int) {
            block[used++] = v.toByte()
            if (used == 255) {
                out.write(255)
                out.write(block, 0, 255)
                used = 0
            }
        }
        val clear = 1 shl minSize
        var size = minSize + 1
        var next = clear + 2
        val table = HashMap<Int, Int>(8192)
        fun emit(code: Int) {
            bits = bits or (code shl pending)
            pending += size
            while (pending >= 8) {
                byte(bits and 255)
                bits = bits ushr 8
                pending -= 8
            }
        }
        emit(clear)
        var prefix = indices[0].toInt() and 255
        for (i in 1 until indices.size) {
            val symbol = indices[i].toInt() and 255
            val known = table[prefix shl 8 or symbol]
            if (known != null) {
                prefix = known
                continue
            }
            emit(prefix)
            table[prefix shl 8 or symbol] = next
            // The reader is one entry behind, so the width grows after the code that fills it.
            if (next == 1 shl size && size < 12) size++
            next++
            if (next == 4096) {
                emit(clear)
                table.clear()
                size = minSize + 1
                next = clear + 2
            }
            prefix = symbol
        }
        emit(prefix)
        emit(clear + 1)
        if (pending > 0) byte(bits and 255)
        if (used > 0) {
            out.write(used)
            out.write(block, 0, used)
        }
        out.write(0)
    }
}
