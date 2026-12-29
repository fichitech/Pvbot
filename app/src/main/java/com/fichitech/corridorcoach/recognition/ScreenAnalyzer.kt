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
        // Wooden wall bodies are dark warm-brown; avoid treating general board
        // texture or orange route accents as wood.
        fun wood(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return r > 105 && g > 45 && r > g * 1.14 && g > b * 1.12
        }
        // Character identity is read from the sprite, never from the colored ground halo.
        // In the supplied board screenshot the opponent has a light face/light hat,
        // while the user has a warm brown face and a dark hat.
        fun lightFace(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            val brightest = max(r, max(g, b))
            val darkest = min(r, min(g, b))
            return darkest > 150 && brightest - darkest < 62
        }
        fun brownFace(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return r in 85..220 && g in 45..175 && b < 145 &&
                r > g * 1.14 && g > b * 1.10 && r - g > 16
        }
        fun darkHat(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return max(r, max(g, b)) < 100
        }
        // Keep teal available only for turn-panel recognition; it is no longer
        // used to identify either pawn.
        fun teal(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return g > 105 && b > 105 && g > r * 1.20 && b > r * 1.15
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
            var lightFacePixels = 0
            var brownFacePixels = 0
            var darkHatPixels = 0
            // Tight sprite window: above the pawn's ground contact point and
            // centered in its cell. The lower halo area is intentionally omitted.
            val radiusX = max(5, (cellWidth * 0.17f).toInt())
            val modelTop = centersY[row] - (cellHeight * 0.30f).toInt()
            val modelBottom = centersY[row] + (cellHeight * 0.08f).toInt()
            val sampleCols = 17
            val sampleRows = 21
            for (iy in 0 until sampleRows) for (ix in 0 until sampleCols) {
                val x = centersX[col] - radiusX + (2 * radiusX * ix / (sampleCols - 1))
                val y = modelTop + ((modelBottom - modelTop) * iy / (sampleRows - 1))
                val c = rgb(x, y)
                val relativeY = (y - centersY[row]) / cellHeight
                if (relativeY >= -0.10f && relativeY <= 0.08f && lightFace(c)) lightFacePixels++
                if (relativeY >= -0.10f && relativeY <= 0.08f && brownFace(c)) brownFacePixels++
                if (relativeY < -0.10f && darkHat(c)) darkHatPixels++
            }
            // White/light face = opponent. Brown face + dark upper hat = user.
            // A yellow hat alone cannot classify a pawn as the user.
            val opponentScore = lightFacePixels * 2
            val myScore = brownFacePixels * 2 + darkHatPixels
            if (lightFacePixels >= 7 && lightFacePixels > brownFacePixels * 1.45f &&
                opponentScore >= 18) {
                opponentMarkers += Marker(Cell(row, col), opponentScore)
            }
            if (brownFacePixels >= 6 && darkHatPixels >= 3 &&
                brownFacePixels > lightFacePixels * 1.15f && myScore >= 18) {
                myMarkers += Marker(Cell(row, col), myScore)
            }
        }

        // Require one clearly dominant sprite candidate. If the image is
        // ambiguous, show no marker rather than placing one on a random cell.
        fun keepStrongest(markers: MutableList<Marker>) {
            val ranked = markers.sortedByDescending { it.score }
            markers.clear()
            val strongest = ranked.firstOrNull() ?: return
            val runnerUp = ranked.getOrNull(1)?.score ?: 0
            if (strongest.score >= 18 && (runnerUp == 0 || strongest.score >= runnerUp * 1.25f)) {
                markers.add(strongest)
            }
        }
        keepStrongest(myMarkers)
        keepStrongest(opponentMarkers)
        if (myMarkers.singleOrNull()?.cell == opponentMarkers.singleOrNull()?.cell) {
            myMarkers.clear()
            opponentMarkers.clear()
        }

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
        // Wall anchors are defined by the board grid. A horizontal wall runs
        // exactly two cell widths along a row boundary; a vertical wall runs
        // exactly two cell heights along a column boundary.
        val sampleStepX = max(2, (cellWidth / 36f).toInt())
        val sampleStepY = max(2, (cellHeight / 36f).toInt())
        val endpointRadiusX = max(3, (cellWidth * 0.13f).toInt())
        val endpointRadiusY = max(3, (cellHeight * 0.13f).toInt())

        fun endpointHasNail(cx: Int, cy: Int): Boolean {
            var hits = 0
            for (dy in -endpointRadiusY..endpointRadiusY step 2) {
                for (dx in -endpointRadiusX..endpointRadiusX step 2) {
                    if (nailHead(rgb(cx + dx, cy + dy))) hits++
                }
            }
            return hits >= 3
        }

        fun horizontalBodyConfirmed(y: Int, x1: Int, x2: Int): Boolean {
            var samples = 0
            var hits = 0
            var longestRun = 0
            var run = 0
            val innerStart = x1 + (cellWidth * 0.16f).toInt()
            val innerEnd = x2 - (cellWidth * 0.16f).toInt()
            for (x in innerStart..innerEnd step sampleStepX) {
                samples++
                var hit = false
                for (dy in -max(2, (cellHeight * 0.055f).toInt())..max(2, (cellHeight * 0.055f).toInt()) step 2) {
                    if (wood(rgb(x, y + dy))) { hit = true; break }
                }
                if (hit) { hits++; run++; longestRun = max(longestRun, run) } else run = 0
            }
            return samples >= 8 && hits.toFloat() / samples >= 0.52f &&
                longestRun.toFloat() / samples >= 0.30f
        }

        fun verticalBodyConfirmed(x: Int, y1: Int, y2: Int): Boolean {
            var samples = 0
            var hits = 0
            var longestRun = 0
            var run = 0
            val innerStart = y1 + (cellHeight * 0.16f).toInt()
            val innerEnd = y2 - (cellHeight * 0.16f).toInt()
            for (y in innerStart..innerEnd step sampleStepY) {
                samples++
                var hit = false
                for (dx in -max(2, (cellWidth * 0.055f).toInt())..max(2, (cellWidth * 0.055f).toInt()) step 2) {
                    if (wood(rgb(x + dx, y))) { hit = true; break }
                }
                if (hit) { hits++; run++; longestRun = max(longestRun, run) } else run = 0
            }
            return samples >= 8 && hits.toFloat() / samples >= 0.52f &&
                longestRun.toFloat() / samples >= 0.30f
        }

        for (row in 0..7) for (col in 0..7) {
            // Horizontal: two nail heads at the ends, with one continuous
            // wooden body along the grid line between them.
            val horizontalY = ((centersY[row] + centersY[row + 1]) / 2f).toInt()
            val horizontalX1 = (centersX[col] - cellWidth * 0.5f).toInt()
            val horizontalX2 = (centersX[col] + cellWidth * 1.5f).toInt()
            if (endpointHasNail(horizontalX1, horizontalY) &&
                endpointHasNail(horizontalX2, horizontalY) &&
                horizontalBodyConfirmed(horizontalY, horizontalX1, horizontalX2)) {
                detectedWalls += Wall(row, col, WallOrientation.HORIZONTAL)
            }

            // Vertical: same test rotated by 90 degrees.
            val verticalX = ((centersX[col] + centersX[col + 1]) / 2f).toInt()
            val verticalY1 = (centersY[row] - cellHeight * 0.5f).toInt()
            val verticalY2 = (centersY[row] + cellHeight * 1.5f).toInt()
            if (endpointHasNail(verticalX, verticalY1) &&
                endpointHasNail(verticalX, verticalY2) &&
                verticalBodyConfirmed(verticalX, verticalY1, verticalY2)) {
                detectedWalls += Wall(row, col, WallOrientation.VERTICAL)
            }
        }

        val confidence = min(96, 55 + min(greenBest, orangeBest) * 100 / max(1, width) / 2)
        val details = "Сетка 9×9 локализована; стен: ${detectedWalls.size}; игрок (коричневая модель): ${myMarkers.size}; соперник (светлая модель): ${opponentMarkers.size}"
        return Result(true, confidence, details, myMarkers, opponentMarkers, detectedWalls, isMyTurn, left, top, right, bottom)
    }
}        val detectedWalls = mutableSetOf<Wall>()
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
        // Wooden wall bodies are dark warm-brown; avoid treating general board
        // texture or orange route accents as wood.
        fun wood(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return r > 105 && g > 45 && r > g * 1.14 && g > b * 1.12
        }
        // Character identity is read from the sprite, never from the colored ground halo.
        // In the supplied board screenshot the opponent has a light face/light hat,
        // while the user has a warm brown face and a dark hat.
        fun lightFace(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            val brightest = max(r, max(g, b))
            val darkest = min(r, min(g, b))
            return darkest > 150 && brightest - darkest < 62
        }
        fun brownFace(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return r in 85..220 && g in 45..175 && b < 145 &&
                r > g * 1.14 && g > b * 1.10 && r - g > 16
        }
        fun darkHat(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return max(r, max(g, b)) < 100
        }
        // Keep teal available only for turn-panel recognition; it is no longer
        // used to identify either pawn.
        fun teal(c: Int): Boolean {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            return g > 105 && b > 105 && g > r * 1.20 && b > r * 1.15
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
            var lightFacePixels = 0
            var brownFacePixels = 0
            var darkHatPixels = 0
            // Tight sprite window: above the pawn's ground contact point and
            // centered in its cell. The lower halo area is intentionally omitted.
            val radiusX = max(5, (cellWidth * 0.17f).toInt())
            val modelTop = centersY[row] - (cellHeight * 0.30f).toInt()
            val modelBottom = centersY[row] + (cellHeight * 0.08f).toInt()
            val sampleCols = 17
            val sampleRows = 21
            for (iy in 0 until sampleRows) for (ix in 0 until sampleCols) {
                val x = centersX[col] - radiusX + (2 * radiusX * ix / (sampleCols - 1))
                val y = modelTop + ((modelBottom - modelTop) * iy / (sampleRows - 1))
                val c = rgb(x, y)
                val relativeY = (y - centersY[row]) / cellHeight
                if (relativeY >= -0.10f && relativeY <= 0.08f && lightFace(c)) lightFacePixels++
                if (relativeY >= -0.10f && relativeY <= 0.08f && brownFace(c)) brownFacePixels++
                if (relativeY < -0.10f && darkHat(c)) darkHatPixels++
            }
            // White/light face = opponent. Brown face + dark upper hat = user.
            // A yellow hat alone cannot classify a pawn as the user.
            val opponentScore = lightFacePixels * 2
            val myScore = brownFacePixels * 2 + darkHatPixels
            if (lightFacePixels >= 7 && lightFacePixels > brownFacePixels * 1.45f &&
                opponentScore >= 18) {
                opponentMarkers += Marker(Cell(row, col), opponentScore)
            }
            if (brownFacePixels >= 6 && darkHatPixels >= 3 &&
                brownFacePixels > lightFacePixels * 1.15f && myScore >= 18) {
                myMarkers += Marker(Cell(row, col), myScore)
            }
        }

        // Require one clearly dominant sprite candidate. If the image is
        // ambiguous, show no marker rather than placing one on a random cell.
        fun keepStrongest(markers: MutableList<Marker>) {
            val ranked = markers.sortedByDescending { it.score }
            markers.clear()
            val strongest = ranked.firstOrNull() ?: return
            val runnerUp = ranked.getOrNull(1)?.score ?: 0
            if (strongest.score >= 18 && (runnerUp == 0 || strongest.score >= runnerUp * 1.25f)) {
                markers.add(strongest)
            }
        }
        keepStrongest(myMarkers)
        keepStrongest(opponentMarkers)
        if (myMarkers.singleOrNull()?.cell == opponentMarkers.singleOrNull()?.cell) {
            myMarkers.clear()
            opponentMarkers.clear()
        }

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
        // Wall anchors are defined by the board grid. A horizontal wall runs
        // exactly two cell widths along a row boundary; a vertical wall runs
        // exactly two cell heights along a column boundary.
        val sampleStepX = max(2, (cellWidth / 36f).toInt())
        val sampleStepY = max(2, (cellHeight / 36f).toInt())
        val endpointRadiusX = max(3, (cellWidth * 0.13f).toInt())
        val endpointRadiusY = max(3, (cellHeight * 0.13f).toInt())

        fun endpointHasNail(cx: Int, cy: Int): Boolean {
            var hits = 0
            for (dy in -endpointRadiusY..endpointRadiusY step 2) {
                for (dx in -endpointRadiusX..endpointRadiusX step 2) {
                    if (nailHead(rgb(cx + dx, cy + dy))) hits++
                }
            }
            return hits >= 3
        }

        fun horizontalBodyConfirmed(y: Int, x1: Int, x2: Int): Boolean {
            var samples = 0
            var hits = 0
            var longestRun = 0
            var run = 0
            val innerStart = x1 + (cellWidth * 0.16f).toInt()
            val innerEnd = x2 - (cellWidth * 0.16f).toInt()
            for (x in innerStart..innerEnd step sampleStepX) {
                samples++
                var hit = false
                for (dy in -max(2, (cellHeight * 0.055f).toInt())..max(2, (cellHeight * 0.055f).toInt()) step 2) {
                    if (wood(rgb(x, y + dy))) { hit = true; break }
                }
                if (hit) { hits++; run++; longestRun = max(longestRun, run) } else run = 0
            }
            return samples >= 8 && hits.toFloat() / samples >= 0.52f &&
                longestRun.toFloat() / samples >= 0.30f
        }

        fun verticalBodyConfirmed(x: Int, y1: Int, y2: Int): Boolean {
            var samples = 0
            var hits = 0
            var longestRun = 0
            var run = 0
            val innerStart = y1 + (cellHeight * 0.16f).toInt()
            val innerEnd = y2 - (cellHeight * 0.16f).toInt()
            for (y in innerStart..innerEnd step sampleStepY) {
                samples++
                var hit = false
                for (dx in -max(2, (cellWidth * 0.055f).toInt())..max(2, (cellWidth * 0.055f).toInt()) step 2) {
                    if (wood(rgb(x + dx, y))) { hit = true; break }
                }
                if (hit) { hits++; run++; longestRun = max(longestRun, run) } else run = 0
            }
            return samples >= 8 && hits.toFloat() / samples >= 0.52f &&
                longestRun.toFloat() / samples >= 0.30f
        }

        for (row in 0..7) for (col in 0..7) {
            // Horizontal: two nail heads at the ends, with one continuous
            // wooden body along the grid line between them.
            val horizontalY = ((centersY[row] + centersY[row + 1]) / 2f).toInt()
            val horizontalX1 = (centersX[col] - cellWidth * 0.5f).toInt()
            val horizontalX2 = (centersX[col] + cellWidth * 1.5f).toInt()
            if (endpointHasNail(horizontalX1, horizontalY) &&
                endpointHasNail(horizontalX2, horizontalY) &&
                horizontalBodyConfirmed(horizontalY, horizontalX1, horizontalX2)) {
                detectedWalls += Wall(row, col, WallOrientation.HORIZONTAL)
            }

            // Vertical: same test rotated by 90 degrees.
            val verticalX = ((centersX[col] + centersX[col + 1]) / 2f).toInt()
            val verticalY1 = (centersY[row] - cellHeight * 0.5f).toInt()
            val verticalY2 = (centersY[row] + cellHeight * 1.5f).toInt()
            if (endpointHasNail(verticalX, verticalY1) &&
                endpointHasNail(verticalX, verticalY2) &&
                verticalBodyConfirmed(verticalX, verticalY1, verticalY2)) {
                detectedWalls += Wall(row, col, WallOrientation.VERTICAL)
            }
        }

        val confidence = min(96, 55 + min(greenBest, orangeBest) * 100 / max(1, width) / 2)
        val details = "Сетка 9×9 локализована; стен: ${detectedWalls.size}; игрок (коричневая модель): ${myMarkers.size}; соперник (светлая модель): ${opponentMarkers.size}"
        return Result(true, confidence, details, myMarkers, opponentMarkers, detectedWalls, isMyTurn, left, top, right, bottom)
    }
}
