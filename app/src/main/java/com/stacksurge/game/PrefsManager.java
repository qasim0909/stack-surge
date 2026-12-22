package com.stacksurge.game;

import android.content.Context;
import android.content.SharedPreferences;

public final class PrefsManager {
    private static final String PREFS_NAME = "stack_surge_prefs";
    private static final String KEY_BEST_CLASSIC = "best_classic";
    private static final String KEY_BEST_TURBO = "best_turbo";
    private static final String KEY_BEST_STREAK = "best_streak";
    private static final String KEY_TOTAL_BLOCKS = "total_blocks";
    private static final String KEY_GAMES_PLAYED = "games_played";
    private static final String KEY_SOUND_ENABLED = "sound_enabled";
    private static final String KEY_HAPTICS_ENABLED = "haptics_enabled";

    private final SharedPreferences prefs;

    public PrefsManager(Context context) {
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public int getBestScore(GameEngine.Mode mode) {
        String key = (mode == GameEngine.Mode.TURBO) ? KEY_BEST_TURBO : KEY_BEST_CLASSIC;
        return prefs.getInt(key, 0);
    }

    public boolean saveScore(GameEngine.Mode mode, int score, int maxStreak, int blocksPlaced) {
        String key = (mode == GameEngine.Mode.TURBO) ? KEY_BEST_TURBO : KEY_BEST_CLASSIC;
        int prevBest = prefs.getInt(key, 0);
        boolean isNewBest = score > prevBest;
        int prevStreak = prefs.getInt(KEY_BEST_STREAK, 0);
        int totalBlocks = prefs.getInt(KEY_TOTAL_BLOCKS, 0) + Math.max(0, blocksPlaced);
        int gamesPlayed = prefs.getInt(KEY_GAMES_PLAYED, 0) + 1;

        SharedPreferences.Editor editor = prefs.edit();
        if (isNewBest) {
            editor.putInt(key, score);
        }
        if (maxStreak > prevStreak) {
            editor.putInt(KEY_BEST_STREAK, maxStreak);
        }
        editor.putInt(KEY_TOTAL_BLOCKS, totalBlocks);
        editor.putInt(KEY_GAMES_PLAYED, gamesPlayed);
        editor.apply();
        return isNewBest;
    }

    public int getBestStreak() {
        return prefs.getInt(KEY_BEST_STREAK, 0);
    }

    public int getTotalBlocks() {
        return prefs.getInt(KEY_TOTAL_BLOCKS, 0);
    }

    public int getGamesPlayed() {
        return prefs.getInt(KEY_GAMES_PLAYED, 0);
    }

    public boolean isSoundEnabled() {
        return prefs.getBoolean(KEY_SOUND_ENABLED, true);
    }

    public void setSoundEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SOUND_ENABLED, enabled).apply();
    }

    public boolean isHapticsEnabled() {
        return prefs.getBoolean(KEY_HAPTICS_ENABLED, true);
    }

    public void setHapticsEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_HAPTICS_ENABLED, enabled).apply();
    }
}
