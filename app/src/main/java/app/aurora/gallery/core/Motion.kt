package app.aurora.gallery.core

/** Recognises "motion photos": a still picture with a short MP4 clip stored after it in the same file. */
object Motion {
    private val stillBrands = setOf("heic", "heix", "heim", "heis", "mif1", "msf1", "avif", "avis")

    private fun ByteArray.indexOf(text: String, from: Int = 0): Int {
        var i = from
        while (i <= size - text.length) {
            var j = 0
            while (j < text.length && this[i + j] == text[j].code.toByte()) j++
            if (j == text.length) return i
            i++
        }
        return -1
    }

    /** A cheap check of the start and end of a file, before reading all of it. */
    fun looksLikeMotion(head: ByteArray, tail: ByteArray): Boolean =
        head.indexOf("MotionPhoto") >= 0 || head.indexOf("MicroVideo") >= 0 || tail.indexOf("SEFT") >= 0

    /** Where the embedded clip starts, or -1 if there is none. */
    fun videoStart(data: ByteArray): Int {
        var at = data.indexOf("ftyp", 20)
        while (at >= 0 && at + 8 <= data.size) {
            val length = (0..3).fold(0L) { sum, i -> (sum shl 8) or (data[at - 4 + i].toLong() and 0xff) }
            val brand = String(data, at + 4, 4, Charsets.ISO_8859_1)
            if (length in 12..256 && brand !in stillBrands && brand.all { it.code in 32..126 }) return at - 4
            at = data.indexOf("ftyp", at + 4)
        }
        return -1
    }

    fun isPanorama(width: Int, height: Int) = width > 0 && height > 0 && maxOf(width, height) >= 2.2 * minOf(width, height)

    /** A full 360° picture is twice as wide as it is tall. */
    fun couldBeSphere(width: Int, height: Int) = height > 0 && width >= 2000 && width.toDouble() / height in 1.95..2.05

    fun saysSphere(head: ByteArray) = head.indexOf("equirectangular") >= 0
}
