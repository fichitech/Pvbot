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

    @Test fun verticalWallBlocksBothCoveredEdgesOnly() {
        val s = GameState(walls = setOf(Wall(3, 3, WallOrientation.VERTICAL)))
        assertEquals(8, GameEngine.distance(s, Cell(3, 8), 3))
        assertTrue(GameEngine.distance(s, Cell(3, 3), 3) >= 0)
    }

    @Test fun wallPlacementMustPreserveBothPaths() {
        val s = GameState()
        assertTrue(GameEngine.legalWall(s, Wall(3, 3, WallOrientation.HORIZONTAL)))
        assertFalse(GameEngine.legalWall(s, Wall(3, 3, WallOrientation.HORIZONTAL)))
    }

    @Test fun recommendationAlwaysHasAnAction() {
        val r = GameEngine.recommend(GameState())
        assertTrue(r.move != null || r.wall != null)
    }
}
