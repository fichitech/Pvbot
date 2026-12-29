package com.fichitech.corridorcoach.engine

import kotlin.math.abs

enum class WallOrientation { HORIZONTAL, VERTICAL }
data class Cell(val row: Int, val col: Int)
data class Wall(val row: Int, val col: Int, val orientation: WallOrientation)
data class GameState(
    val me: Cell = Cell(8, 4),
    val opponent: Cell = Cell(0, 4),
    val walls: Set<Wall> = emptySet(),
    val myWallsLeft: Int = 10,
    val opponentWallsLeft: Int = 10,
    val myGoalRow: Int = 0,
    val opponentGoalRow: Int = 8
)
data class Recommendation(
    val move: Cell?,
    val wall: Wall?,
    val myDistance: Int,
    val opponentDistance: Int,
    val score: Int,
    val reason: String,
    val myPath: List<Cell> = emptyList(),
    val opponentPath: List<Cell> = emptyList()
)

object GameEngine {
    const val SIZE = 9
    private fun inside(c: Cell) = c.row in 0 until SIZE && c.col in 0 until SIZE

    // A wall occupies TWO adjacent edges. HORIZONTAL blocks vertical movement
    // across row/row+1 in columns col and col+1. VERTICAL is the transpose.
    private fun blocked(a: Cell, b: Cell, walls: Set<Wall>): Boolean {
        if (!inside(a) || !inside(b)) return true
        if (abs(a.row - b.row) + abs(a.col - b.col) != 1) return true
        for (w in walls) {
            if (w.orientation == WallOrientation.HORIZONTAL &&
                a.col == b.col && abs(a.row - b.row) == 1 &&
                minOf(a.row, b.row) == w.row &&
                a.col in w.col..(w.col + 1)) return true

            if (w.orientation == WallOrientation.VERTICAL &&
                a.row == b.row && abs(a.col - b.col) == 1 &&
                minOf(a.col, b.col) == w.col &&
                a.row in w.row..(w.row + 1)) return true
        }
        return false
    }

    fun legalMoves(state: GameState, from: Cell, other: Cell): List<Cell> {
        val result = mutableListOf<Cell>()
        val dirs = listOf(Cell(-1, 0), Cell(1, 0), Cell(0, -1), Cell(0, 1))
        for (d in dirs) {
            val next = Cell(from.row + d.row, from.col + d.col)
            if (!inside(next) || blocked(from, next, state.walls)) continue
            if (next != other) {
                result += next
                continue
            }
            val jump = Cell(other.row + d.row, other.col + d.col)
            if (inside(jump) && !blocked(other, jump, state.walls)) {
                result += jump
            } else {
                val sides = if (d.row != 0) listOf(Cell(0, -1), Cell(0, 1))
                            else listOf(Cell(-1, 0), Cell(1, 0))
                for (s in sides) {
                    // Side-step is one orthogonal cell from the moving pawn,
                    // alongside the opponent; it is not a diagonal jump beyond it.
                    val sideStep = Cell(from.row + s.row, from.col + s.col)
                    if (inside(sideStep) && !blocked(from, sideStep, state.walls) &&
                        !blocked(other, sideStep, state.walls)) result += sideStep
                }
            }
        }
        return result.distinct()
    }

    fun distance(state: GameState, start: Cell, goalRow: Int): Int {
        if (!inside(start)) return Int.MAX_VALUE
        val queue = ArrayDeque<Pair<Cell, Int>>()
        val seen = HashSet<Cell>()
        queue.add(start to 0); seen.add(start)
        while (queue.isNotEmpty()) {
            val (cur, dist) = queue.removeFirst()
            if (cur.row == goalRow) return dist
            for (next in listOf(
                Cell(cur.row - 1, cur.col), Cell(cur.row + 1, cur.col),
                Cell(cur.row, cur.col - 1), Cell(cur.row, cur.col + 1)
            )) {
                if (inside(next) && next !in seen && !blocked(cur, next, state.walls)) {
                    seen.add(next); queue.add(next to dist + 1)
                }
            }
        }
        return Int.MAX_VALUE
    }

    private fun overlaps(a: Wall, b: Wall): Boolean {
        if (a == b) return true
        if (a.orientation == b.orientation) {
            return if (a.orientation == WallOrientation.HORIZONTAL)
                a.row == b.row && abs(a.col - b.col) <= 1
            else a.col == b.col && abs(a.row - b.row) <= 1
        }
        // Perpendicular walls crossing at the same grid intersection are illegal.
        return a.row == b.row && a.col == b.col
    }

    /**
     * Shortest legal pawn route. Unlike the wall-only distance helper, this
     * includes the opposing pawn and Quoridor's straight/side jump rules.
     */
    fun shortestPath(state: GameState, start: Cell, goalRow: Int, other: Cell): List<Cell> {
        if (!inside(start) || !inside(other) || start == other) return emptyList()
        val queue = ArrayDeque<Cell>()
        val previous = HashMap<Cell, Cell?>()
        queue.add(start)
        previous[start] = null
        var goal: Cell? = null
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (current.row == goalRow) { goal = current; break }
            for (next in legalMoves(state, current, other)) {
                if (next !in previous) {
                    previous[next] = current
                    queue.add(next)
                }
            }
        }
        var cursor = goal ?: return emptyList()
        val path = mutableListOf<Cell>()
        while (true) {
            path += cursor
            cursor = previous[cursor] ?: break
        }
        return path.asReversed()
    }

    fun raceDistance(state: GameState, start: Cell, goalRow: Int, other: Cell): Int {
        val path = shortestPath(state, start, goalRow, other)
        return if (path.isEmpty()) Int.MAX_VALUE else path.size - 1
    }

    fun legalWall(state: GameState, wall: Wall): Boolean {
        if (wall.row !in 0..7 || wall.col !in 0..7) return false
        if (state.walls.any { overlaps(it, wall) }) return false
        val next = state.copy(walls = state.walls + wall)
        return distance(next, state.me, state.myGoalRow) < Int.MAX_VALUE &&
            distance(next, state.opponent, state.opponentGoalRow) < Int.MAX_VALUE
    }

    private fun opponentReplyPenalty(afterOurWall: GameState, myDistance: Int, opponentDistance: Int): Int {
        if (afterOurWall.opponentWallsLeft <= 0) return 0
        var worstReply = 0
        for (row in 0..7) for (col in 0..7) for (orientation in WallOrientation.values()) {
            val reply = Wall(row, col, orientation)
            if (!legalWall(afterOurWall, reply)) continue
            val response = afterOurWall.copy(walls = afterOurWall.walls + reply)
            val myAfterReply = distance(response, response.me, response.myGoalRow)
            val opponentAfterReply = distance(response, response.opponent, response.opponentGoalRow)
            val delayToMe = myAfterReply - myDistance
            val delayToOpponent = opponentAfterReply - opponentDistance
            val score = delayToMe * 4 - delayToOpponent * 3
            if (score > worstReply) worstReply = score
        }
        return worstReply
    }

    fun recommend(state: GameState): Recommendation {
        val myPath = shortestPath(state, state.me, state.myGoalRow, state.opponent)
        val opponentPath = shortestPath(state, state.opponent, state.opponentGoalRow, state.me)
        val myDistance = if (myPath.isEmpty()) Int.MAX_VALUE else myPath.size - 1
        val opponentDistance = if (opponentPath.isEmpty()) Int.MAX_VALUE else opponentPath.size - 1
        val bestMove = myPath.getOrNull(1)

        // A wall costs our current turn. Score the change in the race margin,
        // subtracting that tempo cost and our own added distance.
        var bestWall: Wall? = null
        var bestWallScore = Int.MIN_VALUE
        if (state.myWallsLeft > 0 && myDistance != Int.MAX_VALUE && opponentDistance != Int.MAX_VALUE) {
            for (row in 0..7) for (col in 0..7) for (orientation in WallOrientation.values()) {
                val wall = Wall(row, col, orientation)
                if (!legalWall(state, wall)) continue
                val after = state.copy(walls = state.walls + wall, myWallsLeft = state.myWallsLeft - 1)
                val mine = raceDistance(after, after.me, after.myGoalRow, after.opponent)
                val theirs = raceDistance(after, after.opponent, after.opponentGoalRow, after.me)
                if (mine == Int.MAX_VALUE || theirs == Int.MAX_VALUE) continue
                val myDelay = mine - myDistance
                val opponentDelay = theirs - opponentDistance
                val score = opponentDelay * 4 - myDelay * 5 - 2
                if (score > bestWallScore) {
                    bestWallScore = score
                    bestWall = wall
                }
            }
        }

        // Do not spend a turn on a wall unless it improves the win race by
        // a clear margin and doesn't make our own route materially worse.
        val shouldPlaceWall = bestWall != null && bestWallScore >= 3 &&
            opponentDistance <= myDistance + 3
        return if (shouldPlaceWall) {
            Recommendation(null, bestWall, myDistance, opponentDistance, bestWallScore,
                "Стена улучшает гонку до финиша с учётом потери хода; оба маршрута остаются открыты.", myPath, opponentPath)
        } else {
            Recommendation(bestMove, null, myDistance, opponentDistance, 0,
                "Следующий ход по кратчайшему законному маршруту с учётом позиции соперника и прыжков.", myPath, opponentPath)
        }
    }
}
