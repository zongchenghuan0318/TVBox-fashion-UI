package com.github.tvbox.osc.player.controller;

import com.github.tvbox.osc.player.controller.SpeedGestureState.Change;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SpeedGestureStateTest {
    private static SpeedGestureState start(float originalSpeed) {
        SpeedGestureState state = new SpeedGestureState();
        state.pointerDown(100, 100);
        assertTrue("long press must begin acceleration", state.begin(originalSpeed));
        assertTrue("initial 2x state", state.isActive() && !state.isLocked() && state.getSpeed() == 2f);
        return state;
    }

    @Test
    public void switchesSpeedWithHysteresisAndRestoresOriginalOnRelease() {
        SpeedGestureState state = start(1.5f);
        assertEquals(Change.NONE, state.move(119, 100, 20, 30));
        assertEquals(Change.NONE, state.move(120, 100, 20, 30));
        assertEquals(Change.SPEED, state.move(121, 100, 20, 30));
        assertEquals(3f, state.getSpeed(), 0f);
        assertEquals(Change.NONE, state.move(120, 100, 20, 30));
        assertEquals(Change.NONE, state.move(101, 100, 20, 30));
        assertEquals(Change.SPEED, state.move(100, 100, 20, 30));
        assertEquals(2f, state.getSpeed(), 0f);
        assertTrue(state.pointerUp());
        assertFalse(state.isActive());
        assertEquals(1.5f, state.getSpeed(), 0f);
    }

    @Test
    public void tracksContinuedDragExtremesForReversals() {
        SpeedGestureState state = start(1f);
        assertEquals(Change.SPEED, state.move(130, 100, 20, 30));
        assertEquals(Change.NONE, state.move(250, 100, 20, 30));
        assertEquals(Change.NONE, state.move(230, 100, 20, 30));
        assertEquals(Change.SPEED, state.move(220, 100, 20, 30));
        assertEquals(2f, state.getSpeed(), 0f);
        assertEquals(Change.NONE, state.move(50, 100, 20, 30));
        assertEquals(Change.NONE, state.move(70, 100, 20, 30));
        assertEquals(Change.SPEED, state.move(71, 100, 20, 30));
        assertEquals(3f, state.getSpeed(), 0f);
    }

    @Test
    public void locksOnDownwardDragAndUnlocksOnFreshTouch() {
        SpeedGestureState state = start(1.5f);
        assertEquals(Change.LOCKED, state.move(102, 131, 20, 30));
        assertTrue(state.isLocked());
        assertFalse(state.pointerUp());
        assertTrue(state.isActive());
        assertEquals(2f, state.getSpeed(), 0f);
        assertEquals(Change.NONE, state.move(103, 170, 20, 30));
        assertTrue(state.isLocked());
        state.pointerDown(200, 200);
        assertFalse(state.begin(2f));
        assertEquals(Change.UNLOCKED, state.move(201, 231, 20, 30));
        assertFalse(state.isActive());
        assertFalse(state.isLocked());
        assertEquals(1.5f, state.getSpeed(), 0f);
        assertEquals(Change.NONE, state.move(500, 500, 20, 30));
        assertFalse(state.begin(1f));
    }

    @Test
    public void preservesLocked3xSupportsIdempotentCancelAndDiagonalIntent() {
        SpeedGestureState state = start(1.5f);
        assertEquals(Change.SPEED, state.move(130, 100, 20, 30));
        assertEquals(Change.LOCKED, state.move(131, 150, 20, 30));
        assertEquals(3f, state.getSpeed(), 0f);
        state.pointerUp();
        state.pointerDown(0, 0);
        assertTrue(state.isLocked());
        assertEquals(3f, state.getSpeed(), 0f);
        assertEquals(1.5f, state.getOriginalSpeed(), 0f);
        assertTrue(state.cancel());
        assertFalse(state.isActive());
        assertFalse(state.isLocked());
        assertEquals(1.5f, state.getSpeed(), 0f);
        assertFalse(state.cancel());
        state.pointerDown(0, 0);
        assertTrue(state.begin(1f));
        assertEquals(1f, state.getOriginalSpeed(), 0f);

        state = start(1f);
        assertEquals(Change.SPEED, state.move(150, 140, 20, 30));
        assertFalse(state.isLocked());
        assertEquals(Change.LOCKED, state.move(151, 170, 20, 30));
        assertEquals(3f, state.getSpeed(), 0f);
        assertEquals(Change.NONE, state.move(152, 200, 20, 30));
    }
}