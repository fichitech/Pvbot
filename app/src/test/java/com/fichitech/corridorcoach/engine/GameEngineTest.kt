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


    @Test fun playerCanJumpStraightOverAdjacentOpponent() {
        val state = GameState(me = Cell(4, 4), opponent = Cell(3, 4))
        val moves = GameEngine.legalMoves(state, state.me, state.opponent)
        assertTrue(moves.contains(Cell(2, 4)))
        assertFalse(moves.contains(state.opponent))
        assertFalse(moves.contains(Cell(3, 5)))
    }

    @Test fun playerCanJumpSidewaysWhenStraightJumpIsBlockedByWall() {
        val state = GameState(
            me = Cell(4, 4),
            opponent = Cell(3, 4),
            walls = setOf(Wall(2, 3, WallOrientation.HORIZONTAL))
        )
        val moves = GameEngine.legalMoves(state, state.me, state.opponent)
        assertFalse(moves.contains(Cell(2, 4)))
        assertTrue(moves.contains(Cell(3, 3)))
        assertTrue(moves.contains(Cell(3, 5)))
    }

    @Test fun playerCannotMoveDiagonallyWithoutOpponentJump() {
        val state = GameState(me = Cell(4, 4), opponent = Cell(0, 0))
        val moves = GameEngine.legalMoves(state, state.me, state.opponent)
        assertEquals(4, moves.size)
        assertFalse(moves.contains(Cell(3, 3)))
        assertFalse(moves.contains(Cell(5, 5)))
    }


    @Test fun blockedStraightJumpOffersOnlyUnblockedSide() {
        val state = GameState(
            me = Cell(4, 4),
            opponent = Cell(3, 4),
            walls = setOf(
                Wall(2, 3, WallOrientation.HORIZONTAL),
                Wall(3, 3, WallOrientation.VERTICAL)
            )
        )
        val moves = GameEngine.legalMoves(state, state.me, state.opponent)
        assertFalse(moves.contains(Cell(2, 4)))
        assertFalse(moves.contains(Cell(3, 3)))
        assertTrue(moves.contains(Cell(3, 5)))
    }

    @Test fun blockedStraightJumpAtBoardEdgeAllowsSideStep() {
        val state = GameState(me = Cell(1, 4), opponent = Cell(0, 4))
        val moves = GameEngine.legalMoves(state, state.me, state.opponent)
        assertFalse(moves.contains(Cell(-1, 4)))
        assertTrue(moves.contains(Cell(0, 3)))
        assertTrue(moves.contains(Cell(0, 5)))
    }

    @Test fun bothPlayersRoutesReachTheirOwnGoalsWithSharedWalls() {
        val state = GameState(
            me = Cell(7, 4),
            opponent = Cell(1, 4),
            walls = setOf(
                Wall(4, 3, WallOrientation.HORIZONTAL),
                Wall(2, 5, WallOrientation.VERTICAL)
            )
        )
        val myPath = GameEngine.shortestPath(state, state.me, state.myGoalRow, state.opponent)
        val opponentPath = GameEngine.shortestPath(state, state.opponent, state.opponentGoalRow, state.me)

        assertTrue(myPath.isNotEmpty())
        assertTrue(opponentPath.isNotEmpty())
        assertEquals(state.myGoalRow, myPath.last().row)
        assertEquals(state.opponentGoalRow, opponentPath.last().row)
        assertEquals(myPath.size - 1, GameEngine.distance(state, state.me, state.myGoalRow, state.opponent))
        assertEquals(opponentPath.size - 1, GameEngine.distance(state, state.opponent, state.opponentGoalRow, state.me))
    }

    @Test fun shortestRouteDetoursAroundWallsOneOrthogonalCellAtATime() {
        val state = GameState(
            me = Cell(4, 4),
            opponent = Cell(0, 0),
            walls = setOf(Wall(3, 3, WallOrientation.HORIZONTAL))
        )
        val path = GameEngine.shortestPath(state, state.me, state.myGoalRow, state.opponent)
        assertTrue(path.isNotEmpty())
        assertEquals(0, path.last().row)
        assertTrue("route must go around the two blocked vertical edges", path.any { it.col != 4 })
        for ((a, b) in path.zipWithNext()) {
            assertEquals(1, kotlin.math.abs(a.row - b.row) + kotlin.math.abs(a.col - b.col))
            assertFalse(
                a.col == b.col && a.col in 3..4 &&
                    minOf(a.row, b.row) == 3
            )
        }
    }

    @Test fun recommendationAlwaysHasAnAction() {
        val r = GameEngine.recommend(GameState())
        assertTrue(r.move != null || r.wall != null)
    }
}
