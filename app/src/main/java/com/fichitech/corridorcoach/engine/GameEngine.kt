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
data class Recommendation(val move: Cell?, val wall: Wall?, val myDistance: Int, val opponentDistance: Int, val score: Int, val reason: String)

object GameEngine {
    const val SIZE = 9
    private fun inside(c: Cell) = c.row in 0 until SIZE && c.col in 0 until SIZE

    private fun blocked(a: Cell, b: Cell, walls: Set<Wall>): Boolean {
        for (w in walls) {
            if (w.orientation == WallOrientation.HORIZONTAL && abs(a.row-b.row)==1) {
                val boundary = minOf(a.row,b.row)
                if (w.row == boundary && (w.col == a.col || w.col == b.col)) return true
            }
            if (w.orientation == WallOrientation.VERTICAL && abs(a.col-b.col)==1) {
                val boundary = minOf(a.col,b.col)
                if (w.col == boundary && (w.row == a.row || w.row == b.row)) return true
            }
        }
        return false
    }

    fun legalMoves(state: GameState, from: Cell, other: Cell): List<Cell> {
        val result = mutableListOf<Cell>()
        val dirs = listOf(Cell(-1,0), Cell(1,0), Cell(0,-1), Cell(0,1))
        for (d in dirs) {
            val next = Cell(from.row+d.row, from.col+d.col)
            if (!inside(next) || blocked(from,next,state.walls)) continue
            if (next != other) result += next
            else {
                val jump = Cell(other.row+d.row, other.col+d.col)
                if (inside(jump) && !blocked(other,jump,state.walls)) result += jump
                else {
                    for (side in listOf(Cell(-1,0),Cell(1,0),Cell(0,-1),Cell(0,1))) {
                        val diag=Cell(other.row+side.row,other.col+side.col)
                        if (inside(diag) && diag != from && !blocked(other,diag,state.walls) && !result.contains(diag)) result += diag
                    }
                }
            }
        }
        return result
    }

    fun distance(state: GameState, start: Cell, goalRow: Int): Int {
        val q=ArrayDeque<Pair<Cell,Int>>()
        val seen=HashSet<Cell>()
        q.add(start to 0); seen.add(start)
        while(q.isNotEmpty()) {
            val (cur,d)=q.removeFirst()
            if(cur.row==goalRow) return d
            for(n in listOf(Cell(cur.row-1,cur.col),Cell(cur.row+1,cur.col),Cell(cur.row,cur.col-1),Cell(cur.row,cur.col+1))) {
                if(inside(n) && n !in seen && !blocked(cur,n,state.walls)) { seen.add(n); q.add(n to d+1) }
            }
        }
        return Int.MAX_VALUE
    }

    private fun overlaps(a: Wall,b: Wall): Boolean {
        if(a==b) return true
        if(a.orientation==b.orientation) {
            return a.row==b.row && abs(a.col-b.col)<=1 && a.orientation==WallOrientation.HORIZONTAL ||
                a.col==b.col && abs(a.row-b.row)<=1 && a.orientation==WallOrientation.VERTICAL
        }
        return a.row==b.row && a.col==b.col
    }

    fun legalWall(state: GameState, wall: Wall): Boolean {
        if(wall.row !in 0..7 || wall.col !in 0..7 || state.walls.any { overlaps(it,wall) }) return false
        val next=state.copy(walls=state.walls+wall)
        return distance(next,state.me,state.myGoalRow)<Int.MAX_VALUE &&
            distance(next,state.opponent,state.opponentGoalRow)<Int.MAX_VALUE
    }

    fun recommend(state: GameState): Recommendation {
        val myD=distance(state,state.me,state.myGoalRow)
        val opD=distance(state,state.opponent,state.opponentGoalRow)
        val moves=legalMoves(state,state.me,state.opponent)
        val bestMove=moves.minByOrNull { distance(state,it,state.myGoalRow) }
        var bestWall: Wall?=null
        var bestScore=Int.MIN_VALUE
        if(state.myWallsLeft>0) {
            for(r in 0..7) for(c in 0..7) for(o in WallOrientation.entries) {
                val w=Wall(r,c,o)
                if(!legalWall(state,w)) continue
                val ns=state.copy(walls=state.walls+w)
                val md=distance(ns,state.me,state.myGoalRow)
                val od=distance(ns,state.opponent,state.opponentGoalRow)
                val score=(od-opD)*3-(md-myD)*4
                if(score>bestScore) { bestScore=score; bestWall=w }
            }
        }
        val moveState=bestMove?.let { state.copy(me=it) }
        val moveDistance=moveState?.let { distance(it,it.me,it.myGoalRow) } ?: myD
        val wallScore=bestScore.takeIf { it!=Int.MIN_VALUE } ?: Int.MIN_VALUE
        val chooseWall=bestWall!=null && wallScore>0 && (opD-myD<=3 || wallScore>=3)
        return Recommendation(if(chooseWall) null else bestMove, if(chooseWall) bestWall else null,
            myD,opD,if(chooseWall) wallScore else -moveDistance,
            if(chooseWall) "Стена увеличивает путь соперника без блокировки твоего пути" else "Продвигайся по кратчайшему безопасному маршруту")
    }
}
