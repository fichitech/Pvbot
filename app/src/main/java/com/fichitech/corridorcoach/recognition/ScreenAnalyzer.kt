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

    private data class StableBoardBounds(
        val imageWidth: Int,
        val imageHeight: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )
    // The game board is fixed on screen during a capture session. Keep the
    // last geometrically validated 9x9 bounds so a brief color/animation
    // change in the goal strips does not make the board disappear.
    @Volatile private var lastStableBounds: StableBoardBounds? = null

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
        val currentStripsValid = greenBest >= threshold && orangeBest >= threshold &&
            greenY >= 0 && orangeY > greenY
        val cached = lastStableBounds?.takeIf {
            it.imageWidth == width && it.imageHeight == height
        }
        if (!currentStripsValid && cached == null) {
            return Result(false, 0, "Ожидаю подтверждения постоянных границ поля 9×9")
        }
        if (!currentStripsValid && cached != null) {
            greenY = cached.top
            orangeY = cached.bottom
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
        var left = max(gb.first, ob.first)
        var right = min(gb.second, ob.second)
        var top = greenY
        var bottom = orangeY
        val currentBoundsValid = currentStripsValid && right > left &&
            right - left >= width / 3 && bottom > top
        if (!currentBoundsValid) {
            if (cached == null) {
                return Result(false, 0, "Границы поля ещё не откалиброваны")
            }
            left = cached.left
            right = cached.right
            top = cached.top
            bottom = cached.bottom
        }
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
        if (currentBoundsValid) {
            lastStableBounds = StableBoardBounds(width, height, left, top, right, bottom)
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
        // Positive/negative visual templates for the wooden wall sprite.
        // Positive: warm orange-brown plank pixels with a clear red > green > blue
        // separation. Negative: grey-blue stone and thin dark cracks are rejected
        // by requiring a thick, continuous run across the complete two-cell span.
        fun plankPixel(c: Int): Boolean {
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val bl = c and 255
            val chroma = max(r, max(g, bl)) - min(r, min(g, bl))
            return r >= 125 && g >= 58 && bl <= 125 &&
                r - g >= 24 && g - bl >= 12 && chroma >= 48
        }
        fun nailHead(c: Int): Boolean {
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val bl = c and 255
            return r in 145..255 && g in 75..210 && bl in 0..125 &&
                r > g * 1.08f && g > bl * 1.22f && r - g > 22
        }
        fun hasNail(cx: Int, cy: Int, horizontal: Boolean): Boolean {
            val along = max(2, ((if (horizontal) cellWidth else cellHeight) * 0.075f).toInt())
            val across = max(2, ((if (horizontal) cellHeight else cellWidth) * 0.075f).toInt())
            val radius = max(2, (min(cellWidth, cellHeight) * 0.055f).toInt())
            val alongStep = max(2, along / 2)
            val acrossStep = max(2, across / 2)
            for (a in -along..along step alongStep) {
                for (b in -across..across step acrossStep) {
                    val px = if (horizontal) cx + a else cx + b
                    val py = if (horizontal) cy + b else cy + a
                    var hits = 0
                    for (dy in -radius..radius step 2) for (dx in -radius..radius step 2) {
                        if (dx * dx + dy * dy <= radius * radius &&
                            nailHead(rgb(px + dx, py + dy))) hits++
                    }
                    if (hits >= 7) return true
                }
            }
            return false
        }

        // Screenshot-derived feature-template bank. Each vector stores wood-pixel
        // density in six equal longitudinal slices of a candidate plank. Positive
        // prototypes model continuous wooden boards seen in the supplied examples;
        // negative prototypes model stone seams/cracks and isolated warm highlights.
        // Values are normalized, so the bank is independent of screenshot resolution.
        val positiveWallTemplates = listOf(
            floatArrayOf(0.82f, 0.88f, 0.91f, 0.91f, 0.88f, 0.82f),
            floatArrayOf(0.68f, 0.82f, 0.88f, 0.88f, 0.82f, 0.68f),
            floatArrayOf(0.55f, 0.70f, 0.78f, 0.78f, 0.70f, 0.55f)
        )
        val negativeStoneTemplates = listOf(
            floatArrayOf(0.04f, 0.06f, 0.08f, 0.08f, 0.06f, 0.04f),
            floatArrayOf(0.08f, 0.18f, 0.12f, 0.06f, 0.14f, 0.08f),
            floatArrayOf(0.18f, 0.08f, 0.06f, 0.18f, 0.08f, 0.06f),
            floatArrayOf(0.12f, 0.12f, 0.12f, 0.12f, 0.12f, 0.12f)
        )
        data class PlankMatch(
            val coverage: Float,
            val longestRun: Float,
            val templateScore: Float,
            val stoneScore: Float
        )
        fun templateDistance(actual: FloatArray, template: FloatArray): Float {
            var sum = 0f
            for (i in actual.indices) {
                val d = actual[i] - template[i]
                sum += d * d
            }
            return kotlin.math.sqrt(sum / actual.size)
        }
        fun bestTemplateDistance(actual: FloatArray, bank: List<FloatArray>): Float =
            bank.minOf { templateDistance(actual, it) }

        fun inspectPlank(start: Int, end: Int, center: Int, horizontal: Boolean): PlankMatch {
            val span = if (horizontal) cellWidth else cellHeight
            val band = max(4, min(10, (span * 0.09f).toInt()))
            val step = max(2, (span / 48f).toInt())
            val inset = (span * 0.13f).toInt()
            val from = start + inset
            val to = end - inset
            if (from > to) return PlankMatch(0f, 0f, 1f, 0f)
            val binHits = IntArray(6)
            val binTotals = IntArray(6)
            var total = 0
            var hits = 0
            var run = 0
            var longest = 0
            for (along in from..to step step) {
                val bin = (((along - from).toFloat() / max(1, to - from + 1)) * 6f)
                    .toInt().coerceIn(0, 5)
                total++
                binTotals[bin]++
                var thicknessHits = 0
                for (across in -band..band step 2) {
                    val px = if (horizontal) along else center + across
                    val py = if (horizontal) center + across else along
                    if (plankPixel(rgb(px, py))) thicknessHits++
                }
                // Require a thick cross-section, not a single brown crack pixel.
                if (thicknessHits >= 2) {
                    hits++
                    binHits[bin]++
                    run++
                    longest = max(longest, run)
                } else {
                    run = 0
                }
            }
            val vector = FloatArray(6) { i ->
                if (binTotals[i] > 0) binHits[i].toFloat() / binTotals[i] else 0f
            }
            val coverage = if (total > 0) hits.toFloat() / total else 0f
            val longestRatio = if (total > 0) longest.toFloat() / total else 0f
            return PlankMatch(
                coverage,
                longestRatio,
                bestTemplateDistance(vector, positiveWallTemplates),
                bestTemplateDistance(vector, negativeStoneTemplates)
            )
        }

        fun acceptPlank(match: PlankMatch, firstNail: Boolean, secondNail: Boolean): Boolean {
            val nailCount = (if (firstNail) 1 else 0) + (if (secondNail) 1 else 0)
            // A candidate must resemble a positive plank prototype more than any
            // stone/crack prototype. Nails lower the required similarity margin,
            // but never override a poor plank-shape match by themselves.
            val templateWins = match.templateScore <= 0.23f &&
                match.templateScore + 0.035f < match.stoneScore
            val geometryValid = match.coverage >= when (nailCount) {
                2 -> 0.30f
                1 -> 0.48f
                else -> 0.62f
            } && match.longestRun >= when (nailCount) {
                2 -> 0.48f
                1 -> 0.60f
                else -> 0.72f
            }
            return templateWins && geometryValid
        }

        for (row in 0..7) for (col in 0..7) {
            val boundaryY = ((centersY[row] + centersY[row + 1]) / 2f).toInt()
            val hStart = (centersX[col] - cellWidth * 0.42f).toInt()
            val hEnd = (centersX[col + 1] + cellWidth * 0.42f).toInt()
            val hFirstNail = hasNail(hStart, boundaryY, true)
            val hSecondNail = hasNail(hEnd, boundaryY, true)
            val hMatch = inspectPlank(hStart, hEnd, boundaryY, true)
            if (acceptPlank(hMatch, hFirstNail, hSecondNail)) {
                detectedWalls += Wall(row, col, WallOrientation.HORIZONTAL)
            }

            val boundaryX = ((centersX[col] + centersX[col + 1]) / 2f).toInt()
            val vStart = (centersY[row] - cellHeight * 0.42f).toInt()
            val vEnd = (centersY[row + 1] + cellHeight * 0.42f).toInt()
            val vFirstNail = hasNail(boundaryX, vStart, false)
            val vSecondNail = hasNail(boundaryX, vEnd, false)
            val vMatch = inspectPlank(vStart, vEnd, boundaryX, false)
            if (acceptPlank(vMatch, vFirstNail, vSecondNail)) {
                detectedWalls += Wall(row, col, WallOrientation.VERTICAL)
            }
        }

        // The bottom yellow start-zone border can resemble a sequence of
        // wooden wall segments. Merge touching/overlapping two-cell candidates
        // (including candidates at columns 0,2,4,6); a near-full-width run is
        // the decorative border, not four legal independent walls.
        val bottomEdgeWalls = detectedWalls
            .filter { it.row == 7 && it.orientation == WallOrientation.HORIZONTAL }
            .sortedBy { it.col }
        if (bottomEdgeWalls.size >= 3) {
            val coveredFrom = bottomEdgeWalls.first().col
            val coveredTo = bottomEdgeWalls.maxOf { it.col + 1 }
            if (coveredTo - coveredFrom >= 7) {
                detectedWalls.removeAll(bottomEdgeWalls.toSet())
            }
        }

        val confidence = min(96, 55 + min(greenBest, orangeBest) * 100 / max(1, width) / 2)
        val details = "Сетка 9×9 локализована; стен: ${detectedWalls.size}; игрок (коричневая модель): ${myMarkers.size}; соперник (светлая модель): ${opponentMarkers.size}"
        return Result(true, confidence, details, myMarkers, opponentMarkers, detectedWalls, isMyTurn, left, top, right, bottom)
    }
}
