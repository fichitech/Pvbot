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
    val reason: String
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
                    val diagonal = Cell(other.row + s.row, other.col + s.col)
                    if (inside(diagonal) && !blocked(other, diagonal, state.walls)) result += diagonal
                }
            }
        }
        return result.distinct()
    }

    // Shortest legal pawn route. The opposing pawn is part of the board state:
    // it may be jumped over, including a side-step when the straight jump is blocked.
    fun shortestPath(state: GameState, start: Cell, goalRow: Int, other: Cell? = null): List<Cell> {
        if (!inside(start)) return emptyList()
        val queue = ArrayDeque<Cell>()
        val previous = HashMap<Cell, Cell?>()
        queue.add(start); previous[start] = null
        var goal: Cell? = null
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur.row == goalRow) { goal = cur; break }
            val moves = if (other != null) legalMoves(state, cur, other) else {
                listOf(Cell(cur.row - 1, cur.col), Cell(cur.row + 1, cur.col),
                    Cell(cur.row, cur.col - 1), Cell(cur.row, cur.col + 1))
                    .filter { inside(it) && !blocked(cur, it, state.walls) }
            }
            for (next in moves) if (next !in previous) {
                previous[next] = cur
                queue.add(next)
            }
        }
        var cur = goal ?: return emptyList()
        val path = mutableListOf<Cell>()
        while (true) {
            path.add(cur)
            cur = previous[cur] ?: break
        }
        return path.asReversed()
    }

    fun distance(state: GameState, start: Cell, goalRow: Int, other: Cell? = null): Int {
        val path = shortestPath(state, start, goalRow, other)
        return if (path.isEmpty()) Int.MAX_VALUE else path.size - 1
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

    fun legalWall(state: GameState, wall: Wall): Boolean {
        if (wall.row !in 0..7 || wall.col !in 0..7) return false
        if (state.walls.any { overlaps(it, wall) }) return false
        val next = state.copy(walls = state.walls + wall)
        return distance(next, state.me, state.myGoalRow, state.opponent) < Int.MAX_VALUE &&
            distance(next, state.opponent, state.opponentGoalRow, state.me) < Int.MAX_VALUE
    }

    private fun opponentReplyPenalty(afterOurWall: GameState, myDistance: Int, opponentDistance: Int): Int {
        if (afterOurWall.opponentWallsLeft <= 0) return 0
        var worstReply = 0
        for (row in 0..7) for (col in 0..7) for (orientation in WallOrientation.values()) {
            val reply = Wall(row, col, orientation)
            if (!legalWall(afterOurWall, reply)) continue
            val response = afterOurWall.copy(walls = afterOurWall.walls + reply)
            val myAfterReply = distance(response, response.me, response.myGoalRow, response.opponent)
            val opponentAfterReply = distance(response, response.opponent, response.opponentGoalRow, response.me)
            val delayToMe = myAfterReply - myDistance
            val delayToOpponent = opponentAfterReply - opponentDistance
            val score = delayToMe * 4 - delayToOpponent * 3
            if (score > worstReply) worstReply = score
        }
        return worstReply
    }

    fun recommend(state: GameState): Recommendation {
        val myDistance = distance(state, state.me, state.myGoalRow, state.opponent)
        val opponentDistance = distance(state, state.opponent, state.opponentGoalRow, state.me)
        val moves = legalMoves(state, state.me, state.opponent)
        val bestMove = moves.minByOrNull { distance(state, it, state.myGoalRow, state.opponent) }

        data class Candidate(val wall: Wall, val immediateScore: Int, val after: GameState, val mine: Int, val theirs: Int)
        val candidates = mutableListOf<Candidate>()
        if (state.myWallsLeft > 0) {
            for (row in 0..7) for (col in 0..7) for (orientation in WallOrientation.values()) {
                val wall = Wall(row, col, orientation)
                if (!legalWall(state, wall)) continue
                val after = state.copy(walls = state.walls + wall, myWallsLeft = state.myWallsLeft - 1)
                val mine = distance(after, state.me, state.myGoalRow, state.opponent)
                val theirs = distance(after, state.opponent, state.opponentGoalRow, state.me)
                val score = (theirs - opponentDistance) * 4 - (mine - myDistance) * 5
                candidates += Candidate(wall, score, after, mine, theirs)
            }
        }

        // Examine likely wall choices more deeply: assume the rival uses their
        // next wall to increase our route while keeping their own route open.
        var bestWall: Wall? = null
        var bestWallScore = Int.MIN_VALUE
        val shortlist = candidates.sortedByDescending { it.immediateScore }.take(8)
        for (candidate in shortlist) {
            val rawReplyPenalty = opponentReplyPenalty(candidate.after, candidate.mine, candidate.theirs)
            // A possible future reply should temper a wall, not erase every
            // useful immediate block. Keep at least half of its proven value.
            val replyPenalty = rawReplyPenalty.coerceAtMost(maxOf(0, candidate.immediateScore / 2))
            val adjustedScore = candidate.immediateScore - replyPenalty
            if (adjustedScore > bestWallScore) {
                bestWallScore = adjustedScore
                bestWall = candidate.wall
            }
        }

        // Recommend a wall when it creates a real route advantage and the
        // opponent is close enough for that delay to matter. The best legal
        // move remains the fallback when no wall improves the race.
        val shouldPlaceWall = bestWall != null && bestWallScore >= 2 &&
            (opponentDistance <= myDistance + 3 || bestWallScore >= 6)
        return if (shouldPlaceWall) {
            Recommendation(null, bestWall, myDistance, opponentDistance, bestWallScore,
                "Поставь стену: проверен ответ соперника следующей стеной, твой путь остаётся открытым.")
        } else {
            Recommendation(bestMove, null, myDistance, opponentDistance, -(bestMove?.let {
                distance(state, it, state.myGoalRow)
            } ?: myDistance), "Иди по кратчайшему доступному маршруту; риск ответной стены учтён.")
        }
    }
}
