package com.fichitech.corridorcoach.recognition

import android.media.Image
import com.fichitech.corridorcoach.engine.Cell
import com.fichitech.corridorcoach.engine.Wall
import com.fichitech.corridorcoach.engine.WallOrientation
import kotlin.math.max
import kotlin.math.min

object ScreenAnalyzer {
    data class Marker(val cell: Cell, val score: Int)
    data class Result(
        val found: Boolean,
        val confidence: Int,
        val details: String,
        val myMarkers: List<Marker> = emptyList(),
        val opponentMarkers: List<Marker> = emptyList(),
        val walls: Set<Wall> = emptySet(),
        val isMyTurn: Boolean? = null,
        val boardLeft: Int = 0,
        val boardTop: Int = 0,
        val boardRight: Int = 0,
        val boardBottom: Int = 0
    )

    fun analyze(image: Image): Result {
        val plane = image.planes.firstOrNull() ?: return Result(false, 0, "Нет изображения")
        val width = image.width
        val height = image.height
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val buffer = plane.buffer

        fun rgb(x: Int, y: Int): Int {
            val index = y * rowStride + x * pixelStride
            if (x !in 0 until width || y !in 0 until height || index + 2 >= buffer.limit()) return 0
            return ((buffer.get(index).toInt() and 255) shl 16) or
                ((buffer.get(index + 1).toInt() and 255) shl 8) or
                (buffer.get(index + 2).toInt() and 255)
        }
        fun green(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return g > 115 && g > r * 1.32 && g > b * 1.10
        }
        fun orange(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return r > 155 && g > 75 && r > g * 1.18 && g > b * 1.08
        }
        fun wood(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return r > 105 && g > 45 && r > g * 1.14 && g > b * 1.12
        }
        fun teal(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return g > 105 && b > 105 && g > r * 1.20 && b > r * 1.15
        }
        fun gold(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return r > 145 && g > 95 && r > b * 1.35 && g > b * 1.18
        }

        var greenY = -1; var orangeY = -1
        var greenBest = 0; var orangeBest = 0
        for (y in 0 until height step 3) {
            var greenCount = 0; var orangeCount = 0
            for (x in 0 until width step 3) {
                val c = rgb(x, y)
                if (green(c)) greenCount++
                if (orange(c)) orangeCount++
            }
            if (greenCount > greenBest) { greenBest = greenCount; greenY = y }
            if (orangeCount > orangeBest) { orangeBest = orangeCount; orangeY = y }
        }
        val threshold = max(18, width / 65)
        if (greenBest < threshold || orangeBest < threshold || greenY < 0 || orangeY <= greenY) {
            return Result(false, 0, "Не удалось уверенно найти обе целевые полосы поля")
        }

        fun horizontalBounds(centerY: Int, predicate: (Int) -> Boolean): Pair<Int, Int> {
            var left = width; var right = -1
            for (y in max(0, centerY - 6)..min(height - 1, centerY + 6)) {
                for (x in 0 until width step 2) if (predicate(rgb(x, y))) {
                    left = min(left, x); right = max(right, x)
                }
            }
            return left to right
        }
        val gb = horizontalBounds(greenY) { green(it) }
        val ob = horizontalBounds(orangeY) { orange(it) }
        val left = max(gb.first, ob.first)
        val right = min(gb.second, ob.second)
        if (right <= left || right - left < width / 3) {
            return Result(false, 0, "Цветные полосы найдены, но границы поля не подтверждены")
        }
        val top = greenY
        val bottom = orangeY
        val cellWidth = (right - left).toFloat() / 9f
        // The colored goal bands run through the centers of rows 0 and 8,
        // so their distance contains EIGHT cell-to-cell intervals, not nine.
        val cellHeight = (bottom - top).toFloat() / 8f
        val cellAspect = cellHeight / cellWidth
        // Screen captures can be scaled or letterboxed by Android/game layout.
        // Reject only degenerate measurements; a strict near-square ratio here
        // caused valid 9x9 boards to be discarded on some display aspect ratios.
        if (cellHeight < 12f || cellWidth < 12f || cellAspect !in 0.35f..2.8f) {
            val aspectText = String.format(java.util.Locale.US, "%.2f", cellAspect)
            return Result(false, 0, "Геометрия 9×9 не подтверждена: шаг X=${cellWidth.toInt()}px, Y=${cellHeight.toInt()}px, Y/X=$aspectText")
        }
        val centersX = (0..8).map { (left + (it + 0.5f) * cellWidth).toInt() }
        val centersY = (0..8).map { (top + it * cellHeight).toInt() }

        val myMarkers = mutableListOf<Marker>()
        val opponentMarkers = mutableListOf<Marker>()
        for (row in 0..8) for (col in 0..8) {
            var tealCount = 0; var goldCount = 0
            val radiusX = max(5, (cellWidth * 0.28f).toInt())
            val radiusY = max(5, (cellHeight * 0.28f).toInt())
            for (dy in -4..4) for (dx in -4..4) {
                if (dx * dx + dy * dy !in 5..16) continue
                val x = centersX[col] + dx * radiusX / 4
                val y = centersY[row] + dy * radiusY / 4
                val c = rgb(x, y)
                if (teal(c)) tealCount++
                if (gold(c)) goldCount++
            }
            if (tealCount >= 7 && tealCount > goldCount * 1.25) myMarkers += Marker(Cell(row, col), tealCount)
            if (goldCount >= 7 && goldCount > tealCount * 1.25) opponentMarkers += Marker(Cell(row, col), goldCount)
        }

        // Glowing player halos can spill into neighbouring cells and produce
        // several colour candidates. Keep the strongest spatial candidate for
        // each player instead of refusing all advice whenever the halo touches
        // more than one sampled cell.
        fun keepStrongest(markers: MutableList<Marker>) {
            val strongest = markers.maxByOrNull { it.score }
            markers.clear()
            if (strongest != null && strongest.score >= 7) markers.add(strongest)
        }
        keepStrongest(myMarkers)
        keepStrongest(opponentMarkers)

        // The active player's panel has a bright turquoise outline. Compare
        // the two player-card regions above the board to avoid advising on
        // the opponent's turn.
        var leftActivePixels = 0
        var rightActivePixels = 0
        // The player cards sit immediately above the green goal band. Sample
        // the card-border strip itself; the previous range was shifted too low
        // and often missed the active turquoise outline.
        val panelTop = max(0, (top - cellHeight * 3.2f).toInt())
        val panelBottom = max(panelTop, (top - cellHeight * 2.25f).toInt())
        for (y in panelTop..panelBottom step 2) for (x in 0 until width step 2) {
            if (teal(rgb(x, y))) {
                if (x < width / 2) leftActivePixels++ else rightActivePixels++
            }
        }
        val isMyTurn = when {
            leftActivePixels > 35 && leftActivePixels > rightActivePixels * 1.35 -> true
            rightActivePixels > 35 && rightActivePixels > leftActivePixels * 1.35 -> false
            else -> null
        }

        val detectedWalls = mutableSetOf<Wall>()
        // Detect the wooden body of a wall by its coverage along the full
        // two-cell span. Counting every pixel in a square diluted the signal
        // with stone texture and made the same wall appear/disappear between frames.
        val hBand = max(5, min(14, (cellHeight * 0.14f).toInt()))
        val vBand = max(5, min(14, (cellWidth * 0.14f).toInt()))
        val xStep = max(2, (cellWidth / 48f).toInt())
        val yStep = max(2, (cellHeight / 48f).toInt())
        for (row in 0..7) for (col in 0..7) {
            val boundaryY = ((centersY[row] + centersY[row + 1]) / 2f).toInt()
            val horizontalStart = max(0, (centersX[col] - cellWidth * 0.42f).toInt())
            val horizontalEnd = min(width - 1, (centersX[col + 1] + cellWidth * 0.42f).toInt())
            var horizontalCovered = 0
            var horizontalTotal = 0
            for (x in horizontalStart..horizontalEnd step xStep) {
                horizontalTotal++
                var hit = false
                for (dy in -hBand..hBand step 2) {
                    if (wood(rgb(x, boundaryY + dy))) { hit = true; break }
                }
                if (hit) horizontalCovered++
            }
            if (horizontalTotal > 0 && horizontalCovered.toFloat() / horizontalTotal >= 0.56f) {
                detectedWalls += Wall(row, col, WallOrientation.HORIZONTAL)
            }

            val boundaryX = ((centersX[col] + centersX[col + 1]) / 2f).toInt()
            val verticalStart = max(0, (centersY[row] - cellHeight * 0.42f).toInt())
            val verticalEnd = min(height - 1, (centersY[row + 1] + cellHeight * 0.42f).toInt())
            var verticalCovered = 0
            var verticalTotal = 0
            for (y in verticalStart..verticalEnd step yStep) {
                verticalTotal++
                var hit = false
                for (dx in -vBand..vBand step 2) {
                    if (wood(rgb(boundaryX + dx, y))) { hit = true; break }
                }
                if (hit) verticalCovered++
            }
            if (verticalTotal > 0 && verticalCovered.toFloat() / verticalTotal >= 0.56f) {
                detectedWalls += Wall(row, col, WallOrientation.VERTICAL)
            }
        }

        val confidence = min(96, 55 + min(greenBest, orangeBest) * 100 / max(1, width) / 2)
        val details = "Сетка 9×9 локализована; найдено стен: ${detectedWalls.size}; бирюзовых маркеров: ${myMarkers.size}; золотых: ${opponentMarkers.size}"
        return Result(true, confidence, details, myMarkers, opponentMarkers, detectedWalls, isMyTurn, left, top, right, bottom)
    }
}
