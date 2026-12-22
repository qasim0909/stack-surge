package com.stacksurge.game;

import java.util.Random;

/**
 * Pure-JVM unit tests verifying GameEngine physics, slicing math,
 * perfect streak expansion, Fever bonus, Turbo mode, and Game Over behavior.
 */
public final class GameEngineTest {
    private static int passed = 0;

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
        passed++;
    }

    private static void assertClose(float a, float b, float eps, String msg) {
        if (Math.abs(a - b) > eps) {
            throw new AssertionError("FAILED: " + msg + " (expected " + b + ", got " + a + ")");
        }
        passed++;
    }

    public static void main(String[] args) {
        testStartAndSlice();
        testPerfectStreakAndExpand();
        testCompleteMissAndGameOverCooldown();
        testTurboScoring();
        System.out.println("ALL " + passed + " GAME ENGINE ASSERTIONS PASSED!");
    }

    private static void testStartAndSlice() {
        GameEngine engine = new GameEngine(new Random(42));
        assertTrue(engine.getState() == GameEngine.State.TITLE, "starts in TITLE");
        engine.onTap();
        assertTrue(engine.getState() == GameEngine.State.PLAYING, "tap enters PLAYING");
        assertTrue(engine.getStack().size() == 1, "base anchor slab exists");
        assertTrue(engine.getActiveSlab() != null, "active slab spawned");

        // Advance active slab until it's offset by +0.60 along X from center (0.0)
        GameEngine.Slab active = engine.getActiveSlab();
        active.x = 0.60f;
        engine.onTap();

        assertTrue(engine.getState() == GameEngine.State.PLAYING, "partial overlap stays playing");
        assertTrue(engine.getScore() == 1, "classic slice awards 1 point");
        assertTrue(engine.getPerfectStreak() == 0, "slice resets streak");
        assertTrue(engine.getFallingPieces().size() == 1, "cut overhang spawned as falling piece");

        GameEngine.Slab placed = engine.getStack().get(engine.getStack().size() - 1);
        assertClose(placed.width, 2.40f, 0.001f, "remaining slab width equals overlap");
        assertClose(placed.x, 0.30f, 0.001f, "remaining slab center shifted by delta/2");

        GameEngine.FallingPiece cut = engine.getFallingPieces().get(0);
        assertClose(cut.width, 0.60f, 0.001f, "cut piece width equals absDelta");
        assertClose(cut.x, 1.80f, 0.001f, "cut piece sits flush on cut edge");
    }

    private static void testPerfectStreakAndExpand() {
        GameEngine engine = new GameEngine(new Random(7));
        engine.startGame();

        // First slice block down so we can verify streak-5 expansion!
        engine.getActiveSlab().x = 0.80f;
        engine.onTap();
        float narrowedWidth = engine.getStack().get(engine.getStack().size() - 1).width;
        assertClose(narrowedWidth, 2.20f, 0.001f, "narrowed to 2.20");

        // Land 5 perfect hits in a row
        for (int i = 1; i <= 5; i++) {
            GameEngine.Slab top = engine.getStack().get(engine.getStack().size() - 1);
            GameEngine.Slab cur = engine.getActiveSlab();
            cur.x = top.x + 0.04f; // within PERFECT_TOLERANCE (0.125)
            cur.z = top.z;
            engine.onTap();
            assertTrue(engine.getPerfectStreak() == i, "streak increments to " + i);
        }

        assertTrue(engine.isFever(), "5 streak triggers Fever");
        GameEngine.Slab expanded = engine.getStack().get(engine.getStack().size() - 1);
        assertClose(expanded.width, narrowedWidth + GameEngine.EXPAND_AMOUNT, 0.001f, "5-streak expands block width");
        assertTrue(engine.getScore() == 1 + 4 + 2, "5th perfect in fever awards +1 bonus point");
    }

    private static void testCompleteMissAndGameOverCooldown() {
        GameEngine engine = new GameEngine(new Random(99));
        engine.startGame();
        engine.getActiveSlab().x = 3.50f; // completely off base (width 3.0)
        engine.onTap();

        assertTrue(engine.getState() == GameEngine.State.GAME_OVER, "complete miss ends game");
        assertTrue(engine.getActiveSlab() == null, "no active slab on game over");
        assertTrue(engine.getFallingPieces().size() == 1, "missed slab falls");

        // Immediate tap should be ignored during cooldown
        engine.onTap();
        assertTrue(engine.getState() == GameEngine.State.GAME_OVER, "accidental instant tap ignored");

        // Advance past cooldown and verify tap restarts cleanly
        for (int i = 0; i < 15; i++) {
            engine.update(0.04f);
        }
        engine.onTap();
        assertTrue(engine.getState() == GameEngine.State.PLAYING, "tap after cooldown starts new game");
        assertTrue(engine.getScore() == 0, "new game resets score");
    }

    private static void testTurboScoring() {
        GameEngine engine = new GameEngine(new Random(11));
        engine.setMode(GameEngine.Mode.TURBO);
        engine.startGame();
        GameEngine.Slab top = engine.getStack().get(0);
        engine.getActiveSlab().x = top.x;
        engine.onTap();
        assertTrue(engine.getScore() == 2, "turbo awards 2 points per block");
    }
}
