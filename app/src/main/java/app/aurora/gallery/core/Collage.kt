package app.aurora.gallery.core

/** Where each picture of a collage goes, as fractions of the canvas: left, top, right, bottom. */
object Collage {
    enum class Style(val label: String) { GRID("Grid"), COLUMN("One column"), ROW("One row") }

    fun cells(count: Int, style: Style): List<FloatArray> {
        require(count >= 1)
        val columns = when (style) {
            Style.COLUMN -> 1
            Style.ROW -> count
            Style.GRID -> generateSequence(1) { it + 1 }.first { it * it >= count }
        }
        val rows = (count + columns - 1) / columns
        return (0 until count).map { i ->
            val row = i / columns
            // A short last row stretches so there is no empty square.
            val inRow = if (row == rows - 1) count - row * columns else columns
            val column = i % columns
            floatArrayOf(column.toFloat() / inRow, row.toFloat() / rows, (column + 1f) / inRow, (row + 1f) / rows)
        }
    }

    /** Canvas size in pixels. */
    fun size(count: Int, style: Style): Pair<Int, Int> = when (style) {
        Style.GRID -> 2048 to 2048
        Style.COLUMN -> 1080 to minOf(1080 * count, 6480)
        Style.ROW -> minOf(1080 * count, 6480) to 1080
    }
}
