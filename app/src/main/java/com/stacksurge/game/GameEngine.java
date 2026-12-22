package com.stacksurge.game;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Pure-Java 2.5D isometric tower stacking engine.
 * Contains zero Android dependencies so all physics and slicing math are directly unit-testable.
 */
public final class GameEngine {

    public enum Mode {
        CLASSIC,
        TURBO
    }

    public enum State {
        TITLE,
        PLAYING,
        GAME_OVER
    }

    public interface EventListener {
        void onGameStart(Mode mode);
        void onBlockPlaced(int layer, int score);
        void onBlockSliced(int layer);
        void onPerfectHit(int streak, boolean fever);
        void onStreakExpand(int streak);
        void onMilestone(int layer);
        void onGameOver(int score, int maxStreak, int blocksPlaced, Mode mode);
    }

    public static final class Slab {
        public float x;      // center X
        public float z;      // center Z
        public float width;  // size along X
        public float depth;  // size along Z
        public float y;      // bottom elevation
        public float height; // vertical thickness
        public int color;    // ARGB base color
        public boolean milestone;
        public float popAnim; // 1 -> 0 squash/flash animation on placement

        public Slab(float x, float z, float width, float depth, float y, float height, int color, boolean milestone) {
            this.x = x;
            this.z = z;
            this.width = width;
            this.depth = depth;
            this.y = y;
            this.height = height;
            this.color = color;
            this.milestone = milestone;
            this.popAnim = 0f;
        }
    }

    public static final class FallingPiece {
        public float x, z, width, depth, y, height;
        public float vx, vy, vz;
        public float alpha;
        public int color;

        public FallingPiece(float x, float z, float width, float depth, float y, float height,
                            float vx, float vy, float vz, int color) {
            this.x = x;
            this.z = z;
            this.width = width;
            this.depth = depth;
            this.y = y;
            this.height = height;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.alpha = 1f;
            this.color = color;
        }
    }

    public static final class Ripple {
        public float x, z, width, depth, y;
        public float progress; // 0 -> 1
        public int color;
        public boolean golden;

        public Ripple(float x, float z, float width, float depth, float y, int color, boolean golden) {
            this.x = x;
            this.z = z;
            this.width = width;
            this.depth = depth;
            this.y = y;
            this.progress = 0f;
            this.color = color;
            this.golden = golden;
        }
    }

    public static final class Particle {
        public float x, y, z;
        public float vx, vy, vz;
        public float size;
        public float life, maxLife;
        public int color;
    }

    public static final class FloatingText {
        public String text;
        public float worldY;
        public float life, maxLife;
        public float scale;
        public int color;

        public FloatingText(String text, float worldY, float maxLife, float scale, int color) {
            this.text = text;
            this.worldY = worldY;
            this.life = 0f;
            this.maxLife = maxLife;
            this.scale = scale;
            this.color = color;
        }
    }

    // Core geometry constants (world units)
    public static final float INITIAL_SIZE = 3.0f;
    public static final float SLAB_HEIGHT = 0.48f;
    public static final float SWING_LIMIT = 4.35f;
    public static final float PERFECT_TOLERANCE = 0.125f;
    public static final float MIN_SLAB_SIZE = 0.06f;
    public static final float EXPAND_AMOUNT = 0.26f;
    public static final int STREAK_FOR_FEVER = 5;
    public static final float GAME_OVER_TAP_DELAY = 0.45f;

    // Curated warm sunlit & architectural palette stops (HSL: hue [0..360], sat [0..1], light [0..1])
    // Deliberately warm, crisp, high-craft colors — no dark-purple neon cliché.
    private static final float[][] PALETTE_STOPS = {
        {  12f, 0.78f, 0.62f }, // Warm Coral Terracotta
        {  32f, 0.85f, 0.60f }, // Apricot Sun
        {  46f, 0.84f, 0.56f }, // Honey Gold
        { 148f, 0.46f, 0.54f }, // Sunlit Sage
        { 174f, 0.58f, 0.46f }, // Coastal Teal
        { 199f, 0.72f, 0.52f }, // Sky Cerulean
        { 218f, 0.56f, 0.54f }, // Slate Horizon Blue
        { 345f, 0.68f, 0.62f }, // Rose Blossom
    };

    private static final float[][] SKY_TOP_STOPS = {
        { 208f, 0.48f, 0.84f },
        { 200f, 0.44f, 0.86f },
        { 188f, 0.38f, 0.87f },
        { 196f, 0.46f, 0.83f },
        { 212f, 0.50f, 0.80f },
        { 222f, 0.42f, 0.78f },
        {  24f, 0.52f, 0.86f },
        {  14f, 0.56f, 0.87f },
    };

    private static final float[][] SKY_BOT_STOPS = {
        {  28f, 0.64f, 0.94f },
        {  38f, 0.68f, 0.94f },
        {  52f, 0.52f, 0.94f },
        { 168f, 0.36f, 0.93f },
        { 192f, 0.44f, 0.93f },
        { 206f, 0.44f, 0.92f },
        {  32f, 0.68f, 0.93f },
        { 352f, 0.58f, 0.94f },
    };

    private final List<Slab> stack = new ArrayList<>();
    private final List<FallingPiece> fallingPieces = new ArrayList<>();
    private final List<Ripple> ripples = new ArrayList<>();
    private final List<Particle> particles = new ArrayList<>();
    private final List<FloatingText> floatingTexts = new ArrayList<>();
    private final Random random;

    private EventListener listener;
    private Mode mode = Mode.CLASSIC;
    private State state = State.TITLE;

    private Slab activeSlab;
    private boolean movingAlongX = true;
    private float moveDir = 1f;
    private float moveSpeed = 2.3f;

    private int score = 0;
    private int blocksPlaced = 0;
    private int perfectStreak = 0;
    private int maxStreak = 0;
    private int paletteOffset = 0;

    private float cameraY = 0f;
    private float cameraZoom = 1f;
    private float elapsed = 0f;
    private float gameOverTimer = 0f;
    private float shakeTime = 0f;
    private float shakeIntensity = 0f;
    private float feverPulse = 0f;

    public GameEngine() {
        this(new Random());
    }

    public GameEngine(Random random) {
        this.random = random;
        resetToTitle();
    }

    public void setEventListener(EventListener listener) {
        this.listener = listener;
    }

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode newMode) {
        if (newMode != null) {
            this.mode = newMode;
        }
    }

    public State getState() {
        return state;
    }

    public List<Slab> getStack() {
        return stack;
    }

    public Slab getActiveSlab() {
        return activeSlab;
    }

    public List<FallingPiece> getFallingPieces() {
        return fallingPieces;
    }

    public List<Ripple> getRipples() {
        return ripples;
    }

    public List<Particle> getParticles() {
        return particles;
    }

    public List<FloatingText> getFloatingTexts() {
        return floatingTexts;
    }

    public int getScore() {
        return score;
    }

    public int getBlocksPlaced() {
        return blocksPlaced;
    }

    public int getPerfectStreak() {
        return perfectStreak;
    }

    public int getMaxStreak() {
        return maxStreak;
    }

    public boolean isFever() {
        return perfectStreak >= STREAK_FOR_FEVER;
    }

    public float getCameraY() {
        return cameraY;
    }

    public float getCameraZoom() {
        return cameraZoom;
    }

    public float getElapsed() {
        return elapsed;
    }

    public float getGameOverTimer() {
        return gameOverTimer;
    }

    public float getShakeOffsetX() {
        if (shakeTime <= 0f) return 0f;
        return (float) (Math.sin(elapsed * 90.0) * shakeIntensity * shakeTime);
    }

    public float getShakeOffsetY() {
        if (shakeTime <= 0f) return 0f;
        return (float) (Math.cos(elapsed * 75.0) * shakeIntensity * shakeTime);
    }

    public float getFeverPulse() {
        return feverPulse;
    }

    public void resetToTitle() {
        stack.clear();
        fallingPieces.clear();
        ripples.clear();
        particles.clear();
        floatingTexts.clear();

        paletteOffset = random.nextInt(PALETTE_STOPS.length);
        score = 0;
        blocksPlaced = 0;
        perfectStreak = 0;
        maxStreak = 0;
        gameOverTimer = 0f;
        shakeTime = 0f;
        feverPulse = 0f;

        // Build an attractive 3-layer starter showcase pedestal on title screen
        for (int i = 0; i < 3; i++) {
            Slab base = new Slab(
                0f, 0f,
                INITIAL_SIZE, INITIAL_SIZE,
                i * SLAB_HEIGHT, SLAB_HEIGHT,
                getLayerColor(i),
                false
            );
            stack.add(base);
        }

        activeSlab = null;
        cameraY = 2 * SLAB_HEIGHT;
        cameraZoom = 1f;
        state = State.TITLE;
    }

    public void startGame() {
        stack.clear();
        fallingPieces.clear();
        ripples.clear();
        particles.clear();
        floatingTexts.clear();

        paletteOffset = random.nextInt(PALETTE_STOPS.length);
        score = 0;
        blocksPlaced = 0;
        perfectStreak = 0;
        maxStreak = 0;
        gameOverTimer = 0f;
        shakeTime = 0f;
        feverPulse = 0f;

        // Base anchor slab at layer 0
        Slab base = new Slab(
            0f, 0f,
            INITIAL_SIZE, INITIAL_SIZE,
            0f, SLAB_HEIGHT,
            getLayerColor(0),
            false
        );
        stack.add(base);

        cameraY = SLAB_HEIGHT;
        cameraZoom = 1f;
        state = State.PLAYING;

        spawnNextSlab();
        if (listener != null) {
            listener.onGameStart(mode);
        }
    }

    private void spawnNextSlab() {
        Slab top = stack.get(stack.size() - 1);
        int nextLayer = stack.size();
        movingAlongX = (nextLayer % 2 == 1);
        moveDir = (nextLayer % 4 < 2) ? 1f : -1f;

        float startOffset = -moveDir * SWING_LIMIT;
        float sx = movingAlongX ? top.x + startOffset : top.x;
        float sz = movingAlongX ? top.z : top.z + startOffset;

        boolean milestone = (nextLayer % 10 == 0);
        int color = getLayerColor(nextLayer);
        activeSlab = new Slab(sx, sz, top.width, top.depth, top.y + SLAB_HEIGHT, SLAB_HEIGHT, color, milestone);

        // Smooth skill-based linear speed ramp
        float progress = Math.min(1f, blocksPlaced / 55f);
        if (mode == Mode.TURBO) {
            moveSpeed = 3.45f + progress * 3.25f;
        } else {
            moveSpeed = 2.35f + progress * 2.85f;
        }
    }

    public void onTap() {
        if (state == State.TITLE) {
            startGame();
            return;
        }
        if (state == State.GAME_OVER) {
            if (gameOverTimer >= GAME_OVER_TAP_DELAY) {
                startGame();
            }
            return;
        }
        if (state == State.PLAYING && activeSlab != null) {
            placeActiveSlab();
        }
    }

    private void placeActiveSlab() {
        Slab top = stack.get(stack.size() - 1);
        Slab cur = activeSlab;

        float delta = movingAlongX ? (cur.x - top.x) : (cur.z - top.z);
        float absDelta = Math.abs(delta);
        float refSize = movingAlongX ? top.width : top.depth;

        // 1. Check complete miss
        if (absDelta >= refSize) {
            triggerGameOver(cur, delta);
            return;
        }

        boolean isPerfect = absDelta <= PERFECT_TOLERANCE;
        int placedLayer = stack.size();

        if (isPerfect) {
            // Snap cleanly onto the tower
            cur.x = top.x;
            cur.z = top.z;
            cur.popAnim = 1f;
            perfectStreak++;
            if (perfectStreak > maxStreak) {
                maxStreak = perfectStreak;
            }

            boolean expanded = false;
            if (perfectStreak >= STREAK_FOR_FEVER && (cur.width < INITIAL_SIZE - 0.001f || cur.depth < INITIAL_SIZE - 0.001f)) {
                // Clutch comeback mechanic: expand block back toward full size!
                cur.width = Math.min(INITIAL_SIZE, cur.width + EXPAND_AMOUNT);
                cur.depth = Math.min(INITIAL_SIZE, cur.depth + EXPAND_AMOUNT);
                // Gently recenter toward origin so tower stays balanced
                cur.x *= 0.82f;
                cur.z *= 0.82f;
                expanded = true;
            }

            stack.add(cur);
            blocksPlaced++;

            int basePoints = (mode == Mode.TURBO) ? 2 : 1;
            int feverBonus = (perfectStreak >= STREAK_FOR_FEVER) ? 1 : 0;
            score += basePoints + feverBonus;

            // Visual juice: expanding luminous ring + sparks + callout
            boolean golden = expanded || cur.milestone || perfectStreak >= STREAK_FOR_FEVER;
            ripples.add(new Ripple(cur.x, cur.z, cur.width, cur.depth, cur.y + cur.height,
                golden ? 0xFFFFD166 : 0xFFFFFFFF, golden));
            spawnParticles(cur.x, cur.y + cur.height, cur.z, cur.width, cur.depth,
                golden ? 0xFFFFD166 : 0xFFFFFFFF, expanded ? 24 : 14);

            if (expanded) {
                triggerShake(0.16f, 8f);
                floatingTexts.add(new FloatingText("EXPAND!  x" + perfectStreak, cur.y + cur.height + 0.55f, 1.05f, 1.18f, 0xFFFFB703));
                if (listener != null) listener.onStreakExpand(perfectStreak);
            } else if (perfectStreak >= STREAK_FOR_FEVER) {
                floatingTexts.add(new FloatingText("FEVER  x" + perfectStreak + "  +" + (basePoints + feverBonus),
                    cur.y + cur.height + 0.50f, 0.95f, 1.10f, 0xFFFF9F1C));
                if (listener != null) listener.onPerfectHit(perfectStreak, true);
            } else if (perfectStreak >= 2) {
                floatingTexts.add(new FloatingText("PERFECT  x" + perfectStreak, cur.y + cur.height + 0.45f, 0.85f, 1.02f, 0xFFFFFFFF));
                if (listener != null) listener.onPerfectHit(perfectStreak, false);
            } else {
                floatingTexts.add(new FloatingText("PERFECT!", cur.y + cur.height + 0.42f, 0.78f, 0.96f, 0xFFFFFFFF));
                if (listener != null) listener.onPerfectHit(perfectStreak, false);
            }

            if (cur.milestone) {
                floatingTexts.add(new FloatingText(placedLayer + " BLOCKS!", cur.y + cur.height + 1.05f, 1.15f, 1.14f, 0xFFFFD166));
                if (listener != null) listener.onMilestone(placedLayer);
            }
        } else {
            // Partial overlap -> slice off overhang!
            float overlap = refSize - absDelta;
            if (overlap < MIN_SLAB_SIZE) {
                triggerGameOver(cur, delta);
                return;
            }

            perfectStreak = 0;

            float cutSize = absDelta;
            float sign = delta > 0f ? 1f : -1f;

            if (movingAlongX) {
                float keptCenterX = top.x + delta * 0.5f;
                float cutCenterX = keptCenterX + sign * (overlap * 0.5f + cutSize * 0.5f);

                FallingPiece piece = new FallingPiece(
                    cutCenterX, cur.z,
                    cutSize, cur.depth,
                    cur.y, cur.height,
                    sign * (1.25f + random.nextFloat() * 0.45f),
                    0.85f,
                    (random.nextFloat() - 0.5f) * 0.25f,
                    cur.color
                );
                fallingPieces.add(piece);

                cur.x = keptCenterX;
                cur.width = overlap;
            } else {
                float keptCenterZ = top.z + delta * 0.5f;
                float cutCenterZ = keptCenterZ + sign * (overlap * 0.5f + cutSize * 0.5f);

                FallingPiece piece = new FallingPiece(
                    cur.x, cutCenterZ,
                    cur.width, cutSize,
                    cur.y, cur.height,
                    (random.nextFloat() - 0.5f) * 0.25f,
                    0.85f,
                    sign * (1.25f + random.nextFloat() * 0.45f),
                    cur.color
                );
                fallingPieces.add(piece);

                cur.z = keptCenterZ;
                cur.depth = overlap;
            }

            cur.popAnim = 0.65f;
            stack.add(cur);
            blocksPlaced++;

            int points = (mode == Mode.TURBO) ? 2 : 1;
            score += points;

            if (listener != null) {
                listener.onBlockPlaced(placedLayer, score);
                listener.onBlockSliced(placedLayer);
            }

            if (cur.milestone) {
                ripples.add(new Ripple(cur.x, cur.z, cur.width, cur.depth, cur.y + cur.height, 0xFFFFD166, true));
                floatingTexts.add(new FloatingText(placedLayer + " BLOCKS!", cur.y + cur.height + 0.6f, 1.1f, 1.1f, 0xFFFFD166));
                if (listener != null) listener.onMilestone(placedLayer);
            }
        }

        spawnNextSlab();
    }

    private void triggerGameOver(Slab missedSlab, float delta) {
        float sign = delta >= 0f ? 1f : -1f;
        float vx = movingAlongX ? sign * 1.4f : 0f;
        float vz = movingAlongX ? 0f : sign * 1.4f;
        fallingPieces.add(new FallingPiece(
            missedSlab.x, missedSlab.z,
            missedSlab.width, missedSlab.depth,
            missedSlab.y, missedSlab.height,
            vx, 0.5f, vz,
            missedSlab.color
        ));

        activeSlab = null;
        perfectStreak = 0;
        gameOverTimer = 0f;
        state = State.GAME_OVER;
        triggerShake(0.24f, 11f);

        if (listener != null) {
            listener.onGameOver(score, maxStreak, blocksPlaced, mode);
        }
    }

    private void triggerShake(float duration, float intensity) {
        shakeTime = Math.max(shakeTime, duration);
        shakeIntensity = Math.max(shakeIntensity, intensity);
    }

    private void spawnParticles(float cx, float cy, float cz, float w, float d, int color, int count) {
        for (int i = 0; i < count; i++) {
            Particle p = new Particle();
            float angle = (float) (random.nextDouble() * Math.PI * 2.0);
            float edge = (i % 2 == 0) ? 0.5f : 0.35f;
            p.x = cx + (float) Math.cos(angle) * w * edge;
            p.z = cz + (float) Math.sin(angle) * d * edge;
            p.y = cy;
            float speed = 1.1f + random.nextFloat() * 1.9f;
            p.vx = (float) Math.cos(angle) * speed;
            p.vz = (float) Math.sin(angle) * speed;
            p.vy = 1.6f + random.nextFloat() * 2.4f;
            p.size = 0.08f + random.nextFloat() * 0.09f;
            p.life = 0f;
            p.maxLife = 0.42f + random.nextFloat() * 0.35f;
            p.color = color;
            particles.add(p);
        }
    }

    public void update(float rawDt) {
        float dt = Math.max(0f, Math.min(rawDt, 0.05f));
        elapsed += dt;

        if (shakeTime > 0f) {
            shakeTime = Math.max(0f, shakeTime - dt);
        }

        // Fever visual pulse smoothing
        float feverTarget = isFever() ? 1f : 0f;
        feverPulse += (feverTarget - feverPulse) * (1f - (float) Math.exp(-5f * dt));

        // Move active slab smoothly with crisp boundary turnaround
        if (state == State.PLAYING && activeSlab != null) {
            Slab top = stack.get(stack.size() - 1);
            if (movingAlongX) {
                activeSlab.x += moveDir * moveSpeed * dt;
                float rel = activeSlab.x - top.x;
                if (rel > SWING_LIMIT) {
                    activeSlab.x = top.x + SWING_LIMIT - (rel - SWING_LIMIT);
                    moveDir = -1f;
                } else if (rel < -SWING_LIMIT) {
                    activeSlab.x = top.x - SWING_LIMIT - (rel + SWING_LIMIT);
                    moveDir = 1f;
                }
            } else {
                activeSlab.z += moveDir * moveSpeed * dt;
                float rel = activeSlab.z - top.z;
                if (rel > SWING_LIMIT) {
                    activeSlab.z = top.z + SWING_LIMIT - (rel - SWING_LIMIT);
                    moveDir = -1f;
                } else if (rel < -SWING_LIMIT) {
                    activeSlab.z = top.z - SWING_LIMIT - (rel + SWING_LIMIT);
                    moveDir = 1f;
                }
            }
        }

        // Update placement pop animations
        int startIdx = Math.max(0, stack.size() - 8);
        for (int i = startIdx; i < stack.size(); i++) {
            Slab s = stack.get(i);
            if (s.popAnim > 0f) {
                s.popAnim = Math.max(0f, s.popAnim - dt * 4.5f);
            }
        }

        // Update falling overhang pieces
        for (int i = fallingPieces.size() - 1; i >= 0; i--) {
            FallingPiece p = fallingPieces.get(i);
            p.vy -= 14.5f * dt;
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.z += p.vz * dt;
            p.alpha -= dt * 1.15f;
            if (p.alpha <= 0f || p.y < cameraY - 12f) {
                fallingPieces.remove(i);
            }
        }

        // Update perfect shockwave ripples
        for (int i = ripples.size() - 1; i >= 0; i--) {
            Ripple r = ripples.get(i);
            r.progress += dt * 1.9f;
            if (r.progress >= 1f) {
                ripples.remove(i);
            }
        }

        // Update particles
        for (int i = particles.size() - 1; i >= 0; i--) {
            Particle p = particles.get(i);
            p.life += dt;
            if (p.life >= p.maxLife) {
                particles.remove(i);
                continue;
            }
            p.vy -= 7.5f * dt;
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.z += p.vz * dt;
        }

        // Update floating callouts
        for (int i = floatingTexts.size() - 1; i >= 0; i--) {
            FloatingText ft = floatingTexts.get(i);
            ft.life += dt;
            ft.worldY += dt * 1.15f;
            if (ft.life >= ft.maxLife) {
                floatingTexts.remove(i);
            }
        }

        // Smooth camera tracking & Game Over tower showcase zoom-out
        float topY = stack.isEmpty() ? 0f : stack.get(stack.size() - 1).y + SLAB_HEIGHT;
        float targetCamY;
        float targetZoom;

        if (state == State.GAME_OVER) {
            gameOverTimer += dt;
            float towerHeight = Math.max(SLAB_HEIGHT * 4f, topY);
            targetCamY = towerHeight * 0.52f;
            // Zoom out gracefully so the full monument tower fits nicely on screen
            float desiredSpan = Math.max(5.5f, towerHeight + 3.2f);
            targetZoom = Math.max(0.36f, Math.min(0.95f, 6.2f / desiredSpan));
        } else if (state == State.TITLE) {
            targetCamY = topY + (float) Math.sin(elapsed * 1.4) * 0.08f;
            targetZoom = 1.0f;
        } else {
            targetCamY = topY;
            targetZoom = isFever() ? 1.03f : 1.0f;
        }

        float camEase = 1f - (float) Math.exp(-6.5f * dt);
        float zoomEase = 1f - (float) Math.exp(-3.8f * dt);
        cameraY += (targetCamY - cameraY) * camEase;
        cameraZoom += (targetZoom - cameraZoom) * zoomEase;
    }

    public int getLayerColor(int layerIndex) {
        return samplePalette(PALETTE_STOPS, paletteOffset + layerIndex / 9.0f);
    }

    public int getSkyTopColor() {
        float progress = paletteOffset + (blocksPlaced / 14.0f);
        return samplePalette(SKY_TOP_STOPS, progress);
    }

    public int getSkyBottomColor() {
        float progress = paletteOffset + (blocksPlaced / 14.0f);
        return samplePalette(SKY_BOT_STOPS, progress);
    }

    private static int samplePalette(float[][] stops, float pos) {
        int n = stops.length;
        float wrapped = ((pos % n) + n) % n;
        int i0 = (int) Math.floor(wrapped) % n;
        int i1 = (i0 + 1) % n;
        float f = wrapped - (float) Math.floor(wrapped);
        // Smoothstep interpolation
        f = f * f * (3f - 2f * f);

        float h0 = stops[i0][0];
        float h1 = stops[i1][0];
        float dh = h1 - h0;
        if (dh > 180f) dh -= 360f;
        if (dh < -180f) dh += 360f;
        float h = (h0 + dh * f + 360f) % 360f;
        float s = stops[i0][1] + (stops[i1][1] - stops[i0][1]) * f;
        float l = stops[i0][2] + (stops[i1][2] - stops[i0][2]) * f;
        return hslToArgb(h, s, l);
    }

    public static int hslToArgb(float h, float s, float l) {
        float c = (1f - Math.abs(2f * l - 1f)) * s;
        float x = c * (1f - Math.abs((h / 60f) % 2f - 1f));
        float m = l - c * 0.5f;
        float r, g, b;
        if (h < 60f)      { r = c; g = x; b = 0; }
        else if (h < 120f){ r = x; g = c; b = 0; }
        else if (h < 180f){ r = 0; g = c; b = x; }
        else if (h < 240f){ r = 0; g = x; b = c; }
        else if (h < 300f){ r = x; g = 0; b = c; }
        else              { r = c; g = 0; b = x; }

        int ri = clampByte(Math.round((r + m) * 255f));
        int gi = clampByte(Math.round((g + m) * 255f));
        int bi = clampByte(Math.round((b + m) * 255f));
        return (0xFF << 24) | (ri << 16) | (gi << 8) | bi;
    }

    public static int shadeColor(int argb, float factor) {
        int a = (argb >>> 24) & 0xFF;
        int r = clampByte(Math.round(((argb >>> 16) & 0xFF) * factor));
        int g = clampByte(Math.round(((argb >>> 8) & 0xFF) * factor));
        int b = clampByte(Math.round((argb & 0xFF) * factor));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    public static int mixColor(int argbA, int argbB, float t) {
        float inv = 1f - t;
        int a = clampByte(Math.round(((argbA >>> 24) & 0xFF) * inv + ((argbB >>> 24) & 0xFF) * t));
        int r = clampByte(Math.round(((argbA >>> 16) & 0xFF) * inv + ((argbB >>> 16) & 0xFF) * t));
        int g = clampByte(Math.round(((argbA >>> 8) & 0xFF) * inv + ((argbB >>> 8) & 0xFF) * t));
        int b = clampByte(Math.round((argbA & 0xFF) * inv + (argbB & 0xFF) * t));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int clampByte(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
