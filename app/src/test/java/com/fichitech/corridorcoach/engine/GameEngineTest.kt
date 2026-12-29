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

    @Test fun recommendationAlwaysHasAnAction() {
        val r = GameEngine.recommend(GameState())
        assertTrue(r.move != null || r.wall != null)
    }
}
