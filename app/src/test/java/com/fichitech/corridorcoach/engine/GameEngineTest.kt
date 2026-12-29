package com.fichitech.corridorcoach.engine

import org.junit.Assert.*
import org.junit.Test

class GameEngineTest {
    @Test fun emptyBoardHasEightMovesToGoal() {
        assertEquals(8, GameEngine.distance(GameState(), Cell(8, 4), 0))
    }

    @Test fun horizontalWallBlocksBothCoveredEdgesOnly() {
        val s = GameState(walls = setOf(Wall(3, 3, WallOrientation.HORIZONTAL)))
        assertEquals(9, GameEngine.distance(s, Cell(8, 3), 0))
        assertEquals(9, GameEngine.distance(s, Cell(8, 4), 0))
        assertEquals(8, GameEngine.distance(s, Cell(8, 5), 0))
    }

    @Test fun verticalWallBlocksBothCoveredHorizontalMoves() {
        val s = GameState(walls = setOf(Wall(3, 3, WallOrientation.VERTICAL)))
        val moves = GameEngine.legalMoves(s, Cell(4, 3), Cell(0, 0))
        assertFalse(moves.contains(Cell(4, 4)))
        assertTrue(moves.contains(Cell(4, 2)))
    }

    @Test fun wallPlacementMustPreserveBothPathsAndRejectDuplicate() {
        val s = GameState()
        val wall = Wall(3, 3, WallOrientation.HORIZONTAL)
        assertTrue(GameEngine.legalWall(s, wall))
        assertFalse(GameEngine.legalWall(s.copy(walls = setOf(wall)), wall))
    }

    @Test fun recommendationAlwaysHasAnAction() {
        val r = GameEngine.recommend(GameState())
        assertTrue(r.move != null || r.wall != null)
    }
    @Test fun shortestPathAccountsForOpponentJump() {
        val state = GameState(me = Cell(8, 4), opponent = Cell(7, 4))
        val path = GameEngine.shortestPath(state, state.me, 0, state.opponent)
        assertEquals(Cell(8, 4), path.first())
        assertEquals(Cell(6, 4), path[1])
        assertEquals(7, path.size - 1)
    }

    @Test fun routeAvoidsWallsAndNeverMovesDiagonallyExceptLegalSideJump() {
        val state = GameState(
            me = Cell(8, 4),
            opponent = Cell(6, 4),
            walls = setOf(Wall(6, 4, WallOrientation.HORIZONTAL))
        )
        val path = GameEngine.shortestPath(state, state.me, 0, state.opponent)
        assertTrue(path.isNotEmpty())
        assertEquals(state.me, path.first())
        assertEquals(0, path.last().row)
        assertFalse(path.contains(state.opponent))
        for (i in 1 until path.size) {
            val a = path[i - 1]
            val b = path[i]
            assertTrue(kotlin.math.abs(a.row - b.row) + kotlin.math.abs(a.col - b.col) == 1 ||
                (a.row == state.opponent.row && kotlin.math.abs(a.col - b.col) == 1) ||
                (a.col == state.opponent.col && kotlin.math.abs(a.row - b.row) == 1))
        }
    }

    @Test fun recommendationUsesOpponentAwareDistanceAndKeepsAValidMove() {
        val state = GameState(me = Cell(8, 4), opponent = Cell(7, 4))
        val recommendation = GameEngine.recommend(state)
        assertTrue(recommendation.move != null || recommendation.wall != null)
        assertEquals(7, recommendation.myDistance)
        assertEquals(7, recommendation.opponentDistance)
    }

}
