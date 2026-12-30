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
        // Conservative baseline detector: detect the plank along the full
        // two-cell span. Do not require synthetic template similarity; those
        // prototypes rejected real walls under lighting/compression changes.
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
        // Horizontal plank fasteners are easy to confuse with warm stone
        // highlights. Unlike the legacy detector (kept for vertical walls),
        // require a compact gold cluster very close to the expected endpoint.
        fun hasCompactHorizontalNail(cx: Int, cy: Int): Boolean {
            // Slightly wider than the previous ultra-tight window: real nail
            // heads shift by a few pixels under scaling and board highlights.
            val searchAlong = max(2, (cellWidth * 0.04f).toInt())
            val searchAcross = max(2, (cellHeight * 0.04f).toInt())
            val radius = max(2, (min(cellWidth, cellHeight) * 0.04f).toInt())
            for (oy in -searchAcross..searchAcross step 2) {
                for (ox in -searchAlong..searchAlong step 2) {
                    var hits = 0
                    var samples = 0
                    for (dy in -radius..radius) for (dx in -radius..radius) {
                        if (dx * dx + dy * dy <= radius * radius) {
                            samples++
                            if (nailHead(rgb(cx + ox + dx, cy + oy + dy))) hits++
                        }
                    }
                    // A fastener must form a dense, compact patch, not a few
                    // unrelated amber pixels scattered across a wide search area.
                    if (hits >= max(5, samples / 4)) return true
                }
            }
            return false
        }
        val hBand = max(4, min(10, (cellHeight * 0.09f).toInt()))
        // Moderate stripe: wide enough for genuine planks under scaling,
        // but still much narrower than the full stone-joint search band.
        val hStripeBand = max(3, min(7, (cellHeight * 0.06f).toInt()))
        val vBand = max(4, min(10, (cellWidth * 0.09f).toInt()))
        val xStep = max(2, (cellWidth / 48f).toInt())
        val yStep = max(2, (cellHeight / 48f).toInt())
        for (row in 0..7) for (col in 0..7) {
            val boundaryY = ((centersY[row] + centersY[row + 1]) / 2f).toInt()
            val hStart = (centersX[col] - cellWidth * 0.42f).toInt()
            val hEnd = (centersX[col + 1] + cellWidth * 0.42f).toInt()
            val hNails = hasCompactHorizontalNail(hStart, boundaryY) &&
                hasCompactHorizontalNail(hEnd, boundaryY)
            // Measure the two halves independently. A crossing plank, glare or
            // another overlay may hide one half, so a confirmed center plus
            // one visible half must be enough to reconstruct the fixed 2-cell
            // contour. Keep the two-nail/full-coverage baseline unchanged.
            var hCoveredLeft = 0
            var hCoveredRight = 0
            var hTotalLeft = 0
            var hTotalRight = 0
            val hMid = (hStart + hEnd) / 2
            val hInset = (cellWidth * 0.13f).toInt()
            for (x in (hStart + hInset)..(hEnd - hInset) step xStep) {
                var hit = false
                // Keep horizontal evidence on the plank's narrow center stripe.
                // Searching the whole cell boundary band picked up stone cracks
                // and highlights several pixels away from the actual wooden body.
                for (dy in -hStripeBand..hStripeBand step 2) {
                    if (wood(rgb(x, boundaryY + dy))) { hit = true; break }
                }
                if (x <= hMid) {
                    hTotalLeft++
                    if (hit) hCoveredLeft++
                } else {
                    hTotalRight++
                    if (hit) hCoveredRight++
                }
            }
            val hLeftCoverage = if (hTotalLeft > 0) hCoveredLeft.toFloat() / hTotalLeft else 0f
            val hRightCoverage = if (hTotalRight > 0) hCoveredRight.toFloat() / hTotalRight else 0f
            val hCoverage = (hCoveredLeft + hCoveredRight).toFloat() /
                max(1, hTotalLeft + hTotalRight)
            val hLeftNail = hasCompactHorizontalNail(hStart, boundaryY)
            val hRightNail = hasCompactHorizontalNail(hEnd, boundaryY)
            var hCenterHit = false
            for (dx in -hStripeBand..hStripeBand step 2) {
                if (wood(rgb(hMid + dx, boundaryY))) { hCenterHit = true; break }
            }
            val hOcclusionSupported = hCenterHit &&
                ((hLeftNail && hLeftCoverage >= 0.72f) ||
                 (hRightNail && hRightCoverage >= 0.72f))
            if ((hNails && hCoverage >= 0.58f) || hOcclusionSupported) {
                detectedWalls += Wall(row, col, WallOrientation.HORIZONTAL)
            }

            val boundaryX = ((centersX[col] + centersX[col + 1]) / 2f).toInt()
            val vStart = (centersY[row] - cellHeight * 0.42f).toInt()
            val vEnd = (centersY[row + 1] + cellHeight * 0.42f).toInt()
            val vNails = hasNail(boundaryX, vStart, false) &&
                hasNail(boundaryX, vEnd, false)
            var vCoveredTop = 0
            var vCoveredBottom = 0
            var vTotalTop = 0
            var vTotalBottom = 0
            val vMid = (vStart + vEnd) / 2
            val vInset = (cellHeight * 0.13f).toInt()
            for (y in (vStart + vInset)..(vEnd - vInset) step yStep) {
                var hit = false
                for (dx in -vBand..vBand step 2) {
                    if (wood(rgb(boundaryX + dx, y))) { hit = true; break }
                }
                if (y <= vMid) {
                    vTotalTop++
                    if (hit) vCoveredTop++
                } else {
                    vTotalBottom++
                    if (hit) vCoveredBottom++
                }
            }
            val vTopCoverage = if (vTotalTop > 0) vCoveredTop.toFloat() / vTotalTop else 0f
            val vBottomCoverage = if (vTotalBottom > 0) vCoveredBottom.toFloat() / vTotalBottom else 0f
            val vCoverage = (vCoveredTop + vCoveredBottom).toFloat() /
                max(1, vTotalTop + vTotalBottom)
            val vTopNail = hasNail(boundaryX, vStart, false)
            val vBottomNail = hasNail(boundaryX, vEnd, false)
            var vCenterHit = false
            for (dy in -vBand..vBand step 2) {
                if (wood(rgb(boundaryX, vMid + dy))) { vCenterHit = true; break }
            }
            val vOcclusionSupported = vCenterHit &&
                ((vTopNail && vTopCoverage >= 0.68f) ||
                 (vBottomNail && vBottomCoverage >= 0.68f))
            if ((vNails && vCoverage >= 0.48f) || vOcclusionSupported) {
                detectedWalls += Wall(row, col, WallOrientation.VERTICAL)
            }
        }

        // The yellow start-zone strip sits immediately below the last
        // horizontal wall boundary. Its warm glow can look like wood/gold.
        // Reject only row-7 candidates whose lower-side samples are dominated
        // by the orange goal strip and which lack a continuous wooden body.
        // Real wooden planks remain eligible even at the bottom boundary.
        val bottomDecorativeWalls = detectedWalls.filter { wall ->
            if (wall.row != 7 || wall.orientation != WallOrientation.HORIZONTAL) {
                false
            } else {
                val y = ((centersY[7] + centersY[8]) / 2f).toInt()
                val x0 = (centersX[wall.col] - cellWidth * 0.37f).toInt()
                val x1 = (centersX[wall.col + 1] + cellWidth * 0.37f).toInt()
                val lowerY = (y + cellHeight * 0.10f).toInt()
                var orangeHits = 0
                var woodHits = 0
                var samples = 0
                val step = max(2, (cellWidth / 32f).toInt())
                for (x in x0..x1 step step) {
                    samples++
                    if (orange(rgb(x, lowerY))) orangeHits++
                    var plankHit = false
                    for (dy in -hStripeBand..hStripeBand step 2) {
                        if (wood(rgb(x, y + dy))) { plankHit = true; break }
                    }
                    if (plankHit) woodHits++
                }
                samples > 0 &&
                    orangeHits.toFloat() / samples >= 0.35f &&
                    woodHits.toFloat() / samples < 0.25f
            }
        }
        detectedWalls.removeAll(bottomDecorativeWalls)

        // A wall always occupies two consecutive cell segments. Therefore,
        // two same-orientation candidates on the same boundary cannot have
        // centers one cell apart: their spans would overlap. A distance of
        // two cells is valid (the planks meet end-to-end). Perpendicular
        // walls are intentionally not compared here because crossings are legal.
        val spacedWalls = mutableSetOf<Wall>()
        for (candidate in detectedWalls.sortedWith(
            compareBy<Wall>({ it.orientation.ordinal }, { it.row }, { it.col })
        )) {
            val conflicts = spacedWalls.any { accepted ->
                accepted.orientation == candidate.orientation &&
                    if (candidate.orientation == WallOrientation.HORIZONTAL) {
                        accepted.row == candidate.row && kotlin.math.abs(accepted.col - candidate.col) < 2
                    } else {
                        accepted.col == candidate.col && kotlin.math.abs(accepted.row - candidate.row) < 2
                    }
            }
            if (!conflicts) spacedWalls.add(candidate)
        }
        detectedWalls.clear()
        detectedWalls.addAll(spacedWalls)

        val confidence = min(96, 55 + min(greenBest, orangeBest) * 100 / max(1, width) / 2)
        val details = "Сетка 9×9 локализована; стен: ${detectedWalls.size}; игрок (коричневая модель): ${myMarkers.size}; соперник (светлая модель): ${opponentMarkers.size}"
        return Result(true, confidence, details, myMarkers, opponentMarkers, detectedWalls, isMyTurn, left, top, right, bottom)
    }
}
