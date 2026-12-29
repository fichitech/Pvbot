package com.fichitech.corridorcoach.engine

import org.junit.Assert.*
import org.junit.Test

class GameEngineTest {
    @Test fun emptyBoardHasEightMovesToGoal() {
        assertEquals(8,GameEngine.distance(GameState(),Cell(8,4),0))
    }
    @Test fun legalWallCannotBlockEveryRoute() {
        val s=GameState()
        assertTrue(GameEngine.legalWall(s,Wall(3,3,WallOrientation.HORIZONTAL)))
    }
    @Test fun recommendationAlwaysHasProgressAction() {
        val r=GameEngine.recommend(GameState())
        assertTrue(r.move!=null || r.wall!=null)
    }
}
