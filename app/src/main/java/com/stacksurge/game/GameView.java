package com.stacksurge.game;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;

/**
 * Interactive high-FPS Android game surface handling zero-latency touch input,
 * vsync frame pacing, procedural audio cues, and tactile haptics.
 */
public final class GameView extends View implements GameEngine.EventListener {
    private final GameEngine engine;
    private final GameRenderer renderer;
    private final PrefsManager prefs;
    private final SoundSynth synth;
    private final Vibrator vibrator;
    private final float density;

    private boolean soundEnabled;
    private boolean hapticsEnabled;
    private boolean isNewBest = false;
    private boolean activeLoop = false;
    private long lastFrameNanos = 0L;

    public GameView(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.prefs = new PrefsManager(context);
        this.soundEnabled = prefs.isSoundEnabled();
        this.hapticsEnabled = prefs.isHapticsEnabled();

        this.synth = new SoundSynth();
        this.synth.setEnabled(soundEnabled);

        this.vibrator = resolveVibrator(context);
        this.engine = new GameEngine();
        this.engine.setEventListener(this);
        this.renderer = new GameRenderer();

        setFocusable(true);
        setFocusableInTouchMode(true);
        setKeepScreenOn(true);

        setOnApplyWindowInsetsListener((v, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets sys = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = sys.top;
                bottom = sys.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            renderer.setInsets(top, bottom);
            return insets;
        });
    }

    @SuppressWarnings("deprecation")
    private static Vibrator resolveVibrator(Context context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                return vm != null ? vm.getDefaultVibrator() : null;
            }
            return (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public void onResume() {
        activeLoop = true;
        lastFrameNanos = System.nanoTime();
        synth.start();
        postInvalidateOnAnimation();
    }

    public void onPause() {
        activeLoop = false;
        synth.stop();
    }

    public void onDestroy() {
        activeLoop = false;
        synth.stop();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = System.nanoTime();
        float dt = (lastFrameNanos == 0L) ? (1f / 60f) : ((now - lastFrameNanos) / 1_000_000_000f);
        lastFrameNanos = now;

        if (activeLoop) {
            engine.update(dt);
        }

        int best = prefs.getBestScore(engine.getMode());
        int bestStreak = prefs.getBestStreak();
        renderer.render(canvas, engine, density, best, bestStreak, isNewBest, soundEnabled, hapticsEnabled);

        if (activeLoop) {
            postInvalidateOnAnimation();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() != MotionEvent.ACTION_DOWN) {
            return true;
        }

        float x = event.getX();
        float y = event.getY();
        float pad = 8f * density;

        // 1. Top-right Sound & Haptics icon toggles (always available)
        if (hitTest(renderer.soundBtnRect, x, y, pad)) {
            soundEnabled = !soundEnabled;
            prefs.setSoundEnabled(soundEnabled);
            synth.setEnabled(soundEnabled);
            if (soundEnabled) synth.playClick();
            vibrate(10, 70);
            return true;
        }

        if (hitTest(renderer.hapticsBtnRect, x, y, pad)) {
            hapticsEnabled = !hapticsEnabled;
            prefs.setHapticsEnabled(hapticsEnabled);
            synth.playClick();
            if (hapticsEnabled) vibrate(14, 110);
            return true;
        }

        // 2. Mode selector on Title or Game Over screen
        if (engine.getState() == GameEngine.State.TITLE || engine.getState() == GameEngine.State.GAME_OVER) {
            if (hitTest(renderer.modeClassicRect, x, y, pad)) {
                if (engine.getMode() != GameEngine.Mode.CLASSIC) {
                    engine.setMode(GameEngine.Mode.CLASSIC);
                    isNewBest = false;
                    synth.playClick();
                    vibrate(10, 75);
                }
                return true;
            }
            if (hitTest(renderer.modeTurboRect, x, y, pad)) {
                if (engine.getMode() != GameEngine.Mode.TURBO) {
                    engine.setMode(GameEngine.Mode.TURBO);
                    isNewBest = false;
                    synth.playClick();
                    vibrate(12, 95);
                }
                return true;
            }
        }

        // 3. Primary gameplay tap / start / restart
        engine.onTap();
        return true;
    }

    private static boolean hitTest(android.graphics.RectF rect, float x, float y, float pad) {
        return x >= rect.left - pad && x <= rect.right + pad && y >= rect.top - pad && y <= rect.bottom + pad;
    }

    @SuppressWarnings("deprecation")
    private void vibrate(long ms, int amplitude) {
        if (!hapticsEnabled || vibrator == null) return;
        try {
            if (!vibrator.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(ms, Math.max(1, Math.min(255, amplitude))));
            } else {
                vibrator.vibrate(ms);
            }
        } catch (Throwable ignored) {
        }
    }

    // ---- GameEngine.EventListener ----

    @Override
    public void onGameStart(GameEngine.Mode mode) {
        isNewBest = false;
        synth.playClick();
        vibrate(12, 85);
    }

    @Override
    public void onBlockPlaced(int layer, int score) {
        synth.playPlace(layer);
        vibrate(10, 68);
    }

    @Override
    public void onBlockSliced(int layer) {
        synth.playSlice();
    }

    @Override
    public void onPerfectHit(int streak, boolean fever) {
        synth.playPerfect(streak);
        vibrate(fever ? 20 : 15, fever ? 185 : 135);
    }

    @Override
    public void onStreakExpand(int streak) {
        synth.playExpand();
        vibrate(28, 220);
    }

    @Override
    public void onMilestone(int layer) {
        synth.playMilestone();
    }

    @Override
    public void onGameOver(int score, int maxStreak, int blocksPlaced, GameEngine.Mode mode) {
        isNewBest = prefs.saveScore(mode, score, maxStreak, blocksPlaced);
        synth.playGameOver();
        vibrate(48, 175);
    }
}
