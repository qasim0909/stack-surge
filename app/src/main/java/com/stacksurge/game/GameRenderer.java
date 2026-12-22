package com.stacksurge.game;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.List;

/**
 * Crisp 2.5D isometric Canvas renderer for Stack Surge.
 * Pre-allocates Paint/Path/RectF instances to keep per-frame GC pressure near zero.
 */
public final class GameRenderer {
    private static final float ISO_COS = 0.8660254f;
    private static final float ISO_SIN = 0.5f;

    // Pre-allocated drawing primitives
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint facePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cloudPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint particlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint uiFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint uiStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path topPath = new Path();
    private final Path leftPath = new Path();
    private final Path rightPath = new Path();
    private final Path bevelPath = new Path();
    private final Path iconPath = new Path();

    // Cached sky shader state
    private int lastSkyTop = 0;
    private int lastSkyBot = 0;
    private int lastWidth = 0;
    private int lastHeight = 0;

    // Interactive HUD hitboxes (computed during render, read by GameView touch handler)
    public final RectF soundBtnRect = new RectF();
    public final RectF hapticsBtnRect = new RectF();
    public final RectF modeClassicRect = new RectF();
    public final RectF modeTurboRect = new RectF();
    public final RectF playAgainRect = new RectF();

    // Safe area insets (pixels)
    private int insetTop = 0;
    private int insetBottom = 0;

    // Frame transform state
    private float viewW;
    private float viewH;
    private float dp;
    private float originX;
    private float originY;
    private float unitPx;
    private float camY;

    public GameRenderer() {
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeCap(Paint.Cap.ROUND);
        edgePaint.setStrokeJoin(Paint.Join.ROUND);

        ripplePaint.setStyle(Paint.Style.STROKE);
        ripplePaint.setStrokeJoin(Paint.Join.ROUND);

        uiStrokePaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
    }

    public void setInsets(int top, int bottom) {
        this.insetTop = top;
        this.insetBottom = bottom;
    }

    public void render(Canvas canvas, GameEngine engine, float density,
                       int bestScore, int bestStreak, boolean isNewBest,
                       boolean soundEnabled, boolean hapticsEnabled) {
        viewW = canvas.getWidth();
        viewH = canvas.getHeight();
        if (viewW <= 0 || viewH <= 0) return;
        dp = density;

        // 1. Dynamic sunlit sky gradient
        int skyTop = engine.getSkyTopColor();
        int skyBot = engine.getSkyBottomColor();
        // Slight warm golden glow tint during Fever
        if (engine.getFeverPulse() > 0.01f) {
            skyTop = GameEngine.mixColor(skyTop, 0xFFFFD166, engine.getFeverPulse() * 0.16f);
            skyBot = GameEngine.mixColor(skyBot, 0xFFFFF3D6, engine.getFeverPulse() * 0.22f);
        }
        if (skyTop != lastSkyTop || skyBot != lastSkyBot || (int) viewW != lastWidth || (int) viewH != lastHeight) {
            bgPaint.setShader(new LinearGradient(0, 0, 0, viewH, skyTop, skyBot, Shader.TileMode.CLAMP));
            lastSkyTop = skyTop;
            lastSkyBot = skyBot;
            lastWidth = (int) viewW;
            lastHeight = (int) viewH;
        }
        canvas.drawRect(0, 0, viewW, viewH, bgPaint);

        // 2. Subtle drifting atmospheric clouds for vertical altitude sensation
        drawAtmosphereClouds(canvas, engine);

        // 3. Isometric camera projection setup
        camY = engine.getCameraY();
        float zoom = engine.getCameraZoom();
        float baseScale = Math.min(viewW, viewH * 0.62f) * 0.125f;
        unitPx = baseScale * zoom;
        originX = viewW * 0.5f + engine.getShakeOffsetX() * dp * 0.5f;
        float verticalAnchor = (engine.getState() == GameEngine.State.GAME_OVER) ? 0.54f : 0.60f;
        originY = viewH * verticalAnchor + engine.getShakeOffsetY() * dp * 0.5f;

        // 4. Draw architectural base pedestal beneath layer 0
        drawBasePedestal(canvas, engine);

        // 5. Draw falling pieces behind the tower
        List<GameEngine.FallingPiece> falling = engine.getFallingPieces();
        for (int i = 0; i < falling.size(); i++) {
            GameEngine.FallingPiece p = falling.get(i);
            if (p.x + p.z < 0f) {
                drawPrism(canvas, p.x, p.z, p.width, p.depth, p.y, p.height, p.color, p.alpha, false, 0f);
            }
        }

        // 6. Draw stacked tower blocks (bottom to top, culling far-below blocks)
        List<GameEngine.Slab> stack = engine.getStack();
        float cullMinY = camY - (viewH * 0.85f) / Math.max(1f, unitPx);
        for (int i = 0; i < stack.size(); i++) {
            GameEngine.Slab s = stack.get(i);
            if (s.y + s.height < cullMinY) continue;
            drawPrism(canvas, s.x, s.z, s.width, s.depth, s.y, s.height, s.color, 1f, s.milestone, s.popAnim);
        }

        // 7. Draw expanding perfect-hit ripples on top of placed slabs
        drawRipples(canvas, engine.getRipples());

        // 8. Draw subtle alignment shadow + active moving slab
        GameEngine.Slab active = engine.getActiveSlab();
        if (active != null && !stack.isEmpty()) {
            drawAlignmentShadow(canvas, stack.get(stack.size() - 1), active);
            drawPrism(canvas, active.x, active.z, active.width, active.depth,
                active.y, active.height, active.color, 1f, active.milestone, 0f);
        }

        // 9. Draw falling pieces in front of the tower
        for (int i = 0; i < falling.size(); i++) {
            GameEngine.FallingPiece p = falling.get(i);
            if (p.x + p.z >= 0f) {
                drawPrism(canvas, p.x, p.z, p.width, p.depth, p.y, p.height, p.color, p.alpha, false, 0f);
            }
        }

        // 10. Draw spark particles & floating world callouts
        drawParticles(canvas, engine.getParticles());
        drawFloatingTexts(canvas, engine.getFloatingTexts());

        // 11. Draw HUD & state-specific overlays
        drawTopRightControls(canvas, soundEnabled, hapticsEnabled);

        if (engine.getState() == GameEngine.State.PLAYING) {
            drawPlayingHud(canvas, engine, bestScore);
        } else if (engine.getState() == GameEngine.State.TITLE) {
            drawTitleOverlay(canvas, engine, bestScore, bestStreak);
        } else {
            drawGameOverOverlay(canvas, engine, bestScore, isNewBest);
        }
    }

    private float isoX(float x, float z) {
        return originX + (x - z) * ISO_COS * unitPx;
    }

    private float isoY(float x, float y, float z) {
        return originY + (x + z) * ISO_SIN * unitPx - (y - camY) * unitPx;
    }

    private void drawAtmosphereClouds(Canvas canvas, GameEngine engine) {
        float t = engine.getElapsed();
        float parallaxY = engine.getCameraY() * 14f * dp;
        cloudPaint.setStyle(Paint.Style.FILL);

        for (int i = 0; i < 6; i++) {
            float speed = (7f + (i % 3) * 4.5f) * dp;
            float span = viewW + 240f * dp;
            float cx = ((i * 197f * dp + t * speed) % span) - 120f * dp;
            float baseBandY = ((i * 173f * dp + parallaxY * (0.25f + (i % 3) * 0.12f)) % (viewH + 160f * dp)) - 80f * dp;
            float rx = (58f + (i % 3) * 28f) * dp;
            float ry = (16f + (i % 2) * 7f) * dp;

            cloudPaint.setColor(Color.argb(38, 255, 255, 255));
            canvas.drawOval(cx - rx, baseBandY - ry, cx + rx, baseBandY + ry, cloudPaint);
            cloudPaint.setColor(Color.argb(28, 255, 255, 255));
            canvas.drawOval(cx - rx * 0.55f, baseBandY - ry * 1.45f, cx + rx * 0.45f, baseBandY + ry * 0.65f, cloudPaint);
        }
    }

    private void drawBasePedestal(Canvas canvas, GameEngine engine) {
        int baseColor = engine.getStack().isEmpty()
            ? 0xFFD2C7BE
            : GameEngine.mixColor(engine.getStack().get(0).color, 0xFF6B707B, 0.48f);
        float pedestalHeight = 9.0f;
        drawPrism(canvas, 0f, 0f, GameEngine.INITIAL_SIZE, GameEngine.INITIAL_SIZE,
            -pedestalHeight, pedestalHeight, baseColor, 0.92f, false, 0f);
    }

    private void drawAlignmentShadow(Canvas canvas, GameEngine.Slab top, GameEngine.Slab active) {
        // Compute intersection footprint of active slab over top slab to cast a crisp subtle shadow
        float minX = Math.max(top.x - top.width * 0.5f, active.x - active.width * 0.5f);
        float maxX = Math.min(top.x + top.width * 0.5f, active.x + active.width * 0.5f);
        float minZ = Math.max(top.z - top.depth * 0.5f, active.z - active.depth * 0.5f);
        float maxZ = Math.min(top.z + top.depth * 0.5f, active.z + active.depth * 0.5f);
        if (minX >= maxX || minZ >= maxZ) return;

        float sy = top.y + top.height + 0.004f;
        topPath.reset();
        topPath.moveTo(isoX(minX, minZ), isoY(minX, sy, minZ));
        topPath.lineTo(isoX(maxX, minZ), isoY(maxX, sy, minZ));
        topPath.lineTo(isoX(maxX, maxZ), isoY(maxX, sy, maxZ));
        topPath.lineTo(isoX(minX, maxZ), isoY(minX, sy, maxZ));
        topPath.close();

        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(Color.argb(38, 22, 28, 38));
        canvas.drawPath(topPath, shadowPaint);
    }

    private void drawPrism(Canvas canvas, float cx, float cz, float w, float d,
                           float yBot, float h, int baseColor, float alpha,
                           boolean milestone, float popAnim) {
        if (alpha <= 0.01f || w <= 0.001f || d <= 0.001f) return;

        // Subtle tactile expand-pop pulse right on placement
        float pulse = 1f + popAnim * 0.025f;
        float hw = w * 0.5f * pulse;
        float hd = d * 0.5f * pulse;
        float x0 = cx - hw;
        float x1 = cx + hw;
        float z0 = cz - hd;
        float z1 = cz + hd;
        float yTop = yBot + h;

        // Project 4 top vertices + 3 visible bottom vertices
        float bX = isoX(x0, z0), bY = isoY(x0, yTop, z0); // Back
        float rX = isoX(x1, z0), rY = isoY(x1, yTop, z0); // Right
        float fX = isoX(x1, z1), fY = isoY(x1, yTop, z1); // Front
        float lX = isoX(x0, z1), lY = isoY(x0, yTop, z1); // Left

        float rBotX = isoX(x1, z0), rBotY = isoY(x1, yBot, z0);
        float fBotX = isoX(x1, z1), fBotY = isoY(x1, yBot, z1);
        float lBotX = isoX(x0, z1), lBotY = isoY(x0, yBot, z1);

        int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));

        // Flash bright slightly during popAnim or golden tint on milestone blocks
        int cTop = baseColor;
        if (milestone) {
            cTop = GameEngine.mixColor(cTop, 0xFFFFD166, 0.34f);
        }
        if (popAnim > 0.01f) {
            cTop = GameEngine.mixColor(cTop, 0xFFFFFFFF, popAnim * 0.32f);
        }
        int cLeft = GameEngine.shadeColor(cTop, 0.84f);
        int cRight = GameEngine.shadeColor(cTop, 0.67f);

        // Left-front face (z = z1)
        leftPath.reset();
        leftPath.moveTo(lX, lY);
        leftPath.lineTo(fX, fY);
        leftPath.lineTo(fBotX, fBotY);
        leftPath.lineTo(lBotX, lBotY);
        leftPath.close();
        facePaint.setStyle(Paint.Style.FILL);
        facePaint.setColor(withAlpha(cLeft, a));
        canvas.drawPath(leftPath, facePaint);

        // Right-front face (x = x1)
        rightPath.reset();
        rightPath.moveTo(fX, fY);
        rightPath.lineTo(rX, rY);
        rightPath.lineTo(rBotX, rBotY);
        rightPath.lineTo(fBotX, fBotY);
        rightPath.close();
        facePaint.setColor(withAlpha(cRight, a));
        canvas.drawPath(rightPath, facePaint);

        // Top face
        topPath.reset();
        topPath.moveTo(bX, bY);
        topPath.lineTo(rX, rY);
        topPath.lineTo(fX, fY);
        topPath.lineTo(lX, lY);
        topPath.close();
        facePaint.setColor(withAlpha(GameEngine.mixColor(cTop, 0xFFFFFFFF, 0.12f), a));
        canvas.drawPath(topPath, facePaint);

        // Crisp specular top-front bevel highlight for tactile physical quality
        bevelPath.reset();
        bevelPath.moveTo(lX, lY);
        bevelPath.lineTo(fX, fY);
        bevelPath.lineTo(rX, rY);
        edgePaint.setStrokeWidth(Math.max(1f, 1.3f * dp));
        int bevelAlpha = Math.round(a * (milestone ? 0.68f : 0.36f));
        edgePaint.setColor(milestone ? Color.argb(bevelAlpha, 255, 245, 196) : Color.argb(bevelAlpha, 255, 255, 255));
        canvas.drawPath(bevelPath, edgePaint);

        // Subtle dark ambient seam at bottom edge for crisp layer separation
        bevelPath.reset();
        bevelPath.moveTo(lBotX, lBotY);
        bevelPath.lineTo(fBotX, fBotY);
        bevelPath.lineTo(rBotX, rBotY);
        edgePaint.setStrokeWidth(Math.max(0.9f, 1.0f * dp));
        edgePaint.setColor(Color.argb(Math.round(a * 0.18f), 20, 26, 36));
        canvas.drawPath(bevelPath, edgePaint);
    }

    private void drawRipples(Canvas canvas, List<GameEngine.Ripple> ripples) {
        for (int i = 0; i < ripples.size(); i++) {
            GameEngine.Ripple r = ripples.get(i);
            float ease = 1f - (1f - r.progress) * (1f - r.progress);
            float expand = 0.08f + ease * (r.golden ? 1.05f : 0.72f);
            float hw = r.width * 0.5f + expand;
            float hd = r.depth * 0.5f + expand;
            float x0 = r.x - hw, x1 = r.x + hw;
            float z0 = r.z - hd, z1 = r.z + hd;

            topPath.reset();
            topPath.moveTo(isoX(x0, z0), isoY(x0, r.y, z0));
            topPath.lineTo(isoX(x1, z0), isoY(x1, r.y, z0));
            topPath.lineTo(isoX(x1, z1), isoY(x1, r.y, z1));
            topPath.lineTo(isoX(x0, z1), isoY(x0, r.y, z1));
            topPath.close();

            int a = Math.max(0, Math.min(255, Math.round((1f - r.progress) * 230f)));
            ripplePaint.setStrokeWidth((r.golden ? 3.8f : 2.6f) * dp * (1f - r.progress * 0.5f));
            ripplePaint.setColor(withAlpha(r.color, a));
            canvas.drawPath(topPath, ripplePaint);
        }
    }

    private void drawParticles(Canvas canvas, List<GameEngine.Particle> particles) {
        particlePaint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < particles.size(); i++) {
            GameEngine.Particle p = particles.get(i);
            float t = p.life / p.maxLife;
            int a = Math.max(0, Math.min(255, Math.round((1f - t) * 240f)));
            float px = isoX(p.x, p.z);
            float py = isoY(p.x, p.y, p.z);
            float rad = p.size * unitPx * (1f - t * 0.45f);
            particlePaint.setColor(withAlpha(p.color, a));
            canvas.drawCircle(px, py, Math.max(1.5f * dp, rad), particlePaint);
        }
    }

    private void drawFloatingTexts(Canvas canvas, List<GameEngine.FloatingText> texts) {
        for (int i = 0; i < texts.size(); i++) {
            GameEngine.FloatingText ft = texts.get(i);
            float t = ft.life / ft.maxLife;
            float alpha = (t < 0.2f) ? (t / 0.2f) : Math.max(0f, 1f - (t - 0.2f) / 0.8f);
            float pop = (t < 0.18f) ? (0.85f + (t / 0.18f) * 0.22f) : 1.07f - (t - 0.18f) * 0.12f;

            float sx = originX;
            float sy = isoY(0f, ft.worldY, 0f);
            int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));

            textPaint.setTextSize(18f * dp * ft.scale * pop);
            textPaint.setLetterSpacing(0.08f);
            textPaint.setColor(Color.argb(Math.round(a * 0.28f), 20, 28, 38));
            canvas.drawText(ft.text, sx, sy + 1.5f * dp, textPaint);

            textPaint.setColor(withAlpha(ft.color, a));
            canvas.drawText(ft.text, sx, sy, textPaint);
        }
        textPaint.setLetterSpacing(0f);
    }

    private void drawTopRightControls(Canvas canvas, boolean soundEnabled, boolean hapticsEnabled) {
        float btnSize = 42f * dp;
        float margin = 16f * dp;
        float topY = insetTop + 14f * dp;
        float gap = 10f * dp;

        soundBtnRect.set(viewW - margin - btnSize, topY, viewW - margin, topY + btnSize);
        hapticsBtnRect.set(soundBtnRect.left - gap - btnSize, topY, soundBtnRect.left - gap, topY + btnSize);

        drawCircleButton(canvas, soundBtnRect, soundEnabled);
        drawSpeakerIcon(canvas, soundBtnRect.centerX(), soundBtnRect.centerY(), soundEnabled);

        drawCircleButton(canvas, hapticsBtnRect, hapticsEnabled);
        drawVibrateIcon(canvas, hapticsBtnRect.centerX(), hapticsBtnRect.centerY(), hapticsEnabled);
    }

    private void drawCircleButton(Canvas canvas, RectF rect, boolean active) {
        uiFillPaint.setStyle(Paint.Style.FILL);
        uiFillPaint.setColor(active ? Color.argb(195, 255, 255, 255) : Color.argb(120, 255, 255, 255));
        canvas.drawOval(rect, uiFillPaint);

        uiStrokePaint.setStrokeWidth(1.2f * dp);
        uiStrokePaint.setColor(Color.argb(45, 28, 38, 52));
        canvas.drawOval(rect, uiStrokePaint);
    }

    private void drawSpeakerIcon(Canvas canvas, float cx, float cy, boolean enabled) {
        float s = 7.5f * dp;
        iconPaint.setStrokeWidth(1.8f * dp);
        iconPaint.setColor(enabled ? 0xFF1F2937 : 0x88475569);

        iconPath.reset();
        iconPath.moveTo(cx - s * 0.9f, cy - s * 0.35f);
        iconPath.lineTo(cx - s * 0.35f, cy - s * 0.35f);
        iconPath.lineTo(cx + s * 0.25f, cy - s * 0.85f);
        iconPath.lineTo(cx + s * 0.25f, cy + s * 0.85f);
        iconPath.lineTo(cx - s * 0.35f, cy + s * 0.35f);
        iconPath.lineTo(cx - s * 0.9f, cy + s * 0.35f);
        iconPath.close();
        canvas.drawPath(iconPath, iconPaint);

        if (enabled) {
            RectF arc1 = new RectF(cx + s * 0.1f, cy - s * 0.5f, cx + s * 0.85f, cy + s * 0.5f);
            canvas.drawArc(arc1, -42, 84, false, iconPaint);
            RectF arc2 = new RectF(cx + s * 0.2f, cy - s * 0.85f, cx + s * 1.25f, cy + s * 0.85f);
            canvas.drawArc(arc2, -45, 90, false, iconPaint);
        } else {
            canvas.drawLine(cx + s * 0.55f, cy - s * 0.4f, cx + s * 1.15f, cy + s * 0.4f, iconPaint);
            canvas.drawLine(cx + s * 1.15f, cy - s * 0.4f, cx + s * 0.55f, cy + s * 0.4f, iconPaint);
        }
    }

    private void drawVibrateIcon(Canvas canvas, float cx, float cy, boolean enabled) {
        float w = 5.2f * dp;
        float h = 8.2f * dp;
        iconPaint.setStrokeWidth(1.8f * dp);
        iconPaint.setColor(enabled ? 0xFF1F2937 : 0x88475569);

        RectF phone = new RectF(cx - w, cy - h, cx + w, cy + h);
        canvas.drawRoundRect(phone, 2.2f * dp, 2.2f * dp, iconPaint);

        if (enabled) {
            canvas.drawLine(cx - w - 3.2f * dp, cy - h * 0.55f, cx - w - 3.2f * dp, cy + h * 0.55f, iconPaint);
            canvas.drawLine(cx + w + 3.2f * dp, cy - h * 0.55f, cx + w + 3.2f * dp, cy + h * 0.55f, iconPaint);
        } else {
            canvas.drawLine(cx - w - 3.5f * dp, cy - h * 0.7f, cx + w + 3.5f * dp, cy + h * 0.7f, iconPaint);
        }
    }

    private void drawPlayingHud(Canvas canvas, GameEngine engine, int bestScore) {
        float topY = insetTop + 76f * dp;

        // Big crisp score number
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setTextSize(64f * dp);
        textPaint.setLetterSpacing(-0.02f);
        String scoreStr = String.valueOf(engine.getScore());

        textPaint.setColor(Color.argb(34, 15, 23, 42));
        canvas.drawText(scoreStr, viewW * 0.5f, topY + 3f * dp, textPaint);
        textPaint.setColor(0xFF1E293B);
        canvas.drawText(scoreStr, viewW * 0.5f, topY, textPaint);

        // Mode badge on top-left (left-anchored so it never clips)
        float leftMargin = 16f * dp;
        float badgeTop = insetTop + 18f * dp;
        String modeLabel = (engine.getMode() == GameEngine.Mode.TURBO) ? "TURBO 2×" : "CLASSIC";
        int badgeBg = (engine.getMode() == GameEngine.Mode.TURBO)
            ? Color.argb(225, 234, 88, 12) : Color.argb(195, 255, 255, 255);
        int badgeFg = (engine.getMode() == GameEngine.Mode.TURBO) ? 0xFFFFFFFF : 0xFF334155;
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setTextSize(11.5f * dp);
        textPaint.setLetterSpacing(0.08f);
        float badgeW = textPaint.measureText(modeLabel) + 24f * dp;
        drawPillTag(canvas, leftMargin + badgeW * 0.5f, badgeTop + 14f * dp, modeLabel, badgeBg, badgeFg, 11.5f * dp);

        // Best score subtle tracker underneath mode badge
        if (bestScore > 0) {
            textPaint.setTextSize(11.5f * dp);
            textPaint.setLetterSpacing(0.06f);
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setColor(Color.argb(170, 30, 41, 59));
            canvas.drawText("BEST " + Math.max(bestScore, engine.getScore()), leftMargin + 4f * dp, badgeTop + 44f * dp, textPaint);
            textPaint.setTextAlign(Paint.Align.CENTER);
        }

        // Active Streak / Fever badge beneath score
        int streak = engine.getPerfectStreak();
        if (streak >= 2) {
            boolean fever = engine.isFever();
            String label = fever ? ("FEVER  ×" + streak + "  +1 BONUS") : ("PERFECT STREAK  ×" + streak);
            int bg = fever ? Color.argb(235, 245, 158, 11) : Color.argb(200, 255, 255, 255);
            int fg = fever ? 0xFFFFFFFF : 0xFF1E293B;
            drawPillTag(canvas, viewW * 0.5f, topY + 28f * dp, label, bg, fg, 12.5f * dp);
        }
        textPaint.setLetterSpacing(0f);
    }

    private void drawTitleOverlay(Canvas canvas, GameEngine engine, int bestScore, int bestStreak) {
        float cx = viewW * 0.5f;
        float titleY = insetTop + Math.min(138f * dp, viewH * 0.17f);

        // Crisp tracked wordmark
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setTextSize(42f * dp);
        textPaint.setLetterSpacing(0.10f);
        textPaint.setColor(Color.argb(30, 15, 23, 42));
        canvas.drawText("STACK SURGE", cx, titleY + 2.5f * dp, textPaint);
        textPaint.setColor(0xFF1E293B);
        canvas.drawText("STACK SURGE", cx, titleY, textPaint);

        // Subtitle
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        textPaint.setTextSize(13f * dp);
        textPaint.setLetterSpacing(0.22f);
        textPaint.setColor(Color.argb(175, 30, 41, 59));
        canvas.drawText("PRECISION TOWER", cx, titleY + 24f * dp, textPaint);

        // Personal records pill if user has played
        if (bestScore > 0) {
            String stats = "BEST  " + bestScore + (bestStreak > 0 ? "   •   STREAK  ×" + bestStreak : "");
            drawPillTag(canvas, cx, titleY + 56f * dp, stats, Color.argb(195, 255, 255, 255), 0xFF1E293B, 12.5f * dp);
        }

        // Bottom controls above safe inset
        float bottomAnchor = viewH - insetBottom - 36f * dp;

        // Pulsing tap prompt
        float pulse = 0.55f + 0.45f * (float) Math.sin(engine.getElapsed() * 3.8);
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setTextSize(15f * dp);
        textPaint.setLetterSpacing(0.16f);
        textPaint.setColor(Color.argb(Math.round(pulse * 225f), 30, 41, 59));
        canvas.drawText("TAP ANYWHERE TO PLAY", cx, bottomAnchor - 72f * dp, textPaint);

        // Mode toggle segmented pill
        drawModeSelector(canvas, cx, bottomAnchor - 20f * dp, engine.getMode());

        // Tip line
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        textPaint.setTextSize(11.5f * dp);
        textPaint.setLetterSpacing(0.03f);
        textPaint.setColor(Color.argb(145, 30, 41, 59));
        canvas.drawText("5 perfect hits in a row expands your block", cx, bottomAnchor + 16f * dp, textPaint);
        textPaint.setLetterSpacing(0f);
    }

    private void drawGameOverOverlay(Canvas canvas, GameEngine engine, int bestScore, boolean isNewBest) {
        float cx = viewW * 0.5f;
        float fade = Math.min(1f, engine.getGameOverTimer() / 0.28f);
        int fadeA = Math.round(fade * 255f);

        // Top score summary (keeps center clear so the zoomed-out tower shines!)
        float topCardY = insetTop + 68f * dp;
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setTextSize(13f * dp);
        textPaint.setLetterSpacing(0.22f);
        textPaint.setColor(Color.argb(Math.round(fade * 175f), 30, 41, 59));
        canvas.drawText("TOWER COMPLETE", cx, topCardY, textPaint);

        textPaint.setTextSize(58f * dp);
        textPaint.setLetterSpacing(-0.02f);
        textPaint.setColor(Color.argb(fadeA, 30, 41, 59));
        canvas.drawText(String.valueOf(engine.getScore()), cx, topCardY + 56f * dp, textPaint);

        if (isNewBest && engine.getScore() > 0) {
            drawPillTag(canvas, cx, topCardY + 84f * dp, "★  NEW BEST SCORE!",
                Color.argb(Math.round(fade * 240f), 245, 158, 11),
                Color.argb(fadeA, 255, 255, 255), 12.5f * dp);
        } else {
            String summary = "BEST  " + Math.max(bestScore, engine.getScore())
                + "   •   HEIGHT  " + engine.getBlocksPlaced()
                + (engine.getMaxStreak() >= 2 ? "   •   STREAK  ×" + engine.getMaxStreak() : "");
            drawPillTag(canvas, cx, topCardY + 84f * dp, summary,
                Color.argb(Math.round(fade * 205f), 255, 255, 255),
                Color.argb(fadeA, 30, 41, 59), 12f * dp);
        }

        // Bottom Play Again pill + Mode Switch
        float bottomAnchor = viewH - insetBottom - 32f * dp;

        float btnW = Math.min(viewW - 48f * dp, 256f * dp);
        float btnH = 54f * dp;
        playAgainRect.set(cx - btnW * 0.5f, bottomAnchor - 104f * dp, cx + btnW * 0.5f, bottomAnchor - 104f * dp + btnH);

        // Button drop shadow
        uiFillPaint.setStyle(Paint.Style.FILL);
        uiFillPaint.setColor(Color.argb(Math.round(fade * 46f), 15, 23, 42));
        canvas.drawRoundRect(
            playAgainRect.left, playAgainRect.top + 4f * dp,
            playAgainRect.right, playAgainRect.bottom + 4f * dp,
            btnH * 0.5f, btnH * 0.5f, uiFillPaint
        );

        // Button surface
        uiFillPaint.setColor(Color.argb(Math.round(fade * 245f), 30, 41, 59));
        canvas.drawRoundRect(playAgainRect, btnH * 0.5f, btnH * 0.5f, uiFillPaint);

        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setTextSize(16f * dp);
        textPaint.setLetterSpacing(0.14f);
        textPaint.setColor(Color.argb(fadeA, 255, 255, 255));
        canvas.drawText("PLAY AGAIN", playAgainRect.centerX(), playAgainRect.centerY() + 5.5f * dp, textPaint);

        // Mode switch pill below button
        drawModeSelector(canvas, cx, bottomAnchor - 18f * dp, engine.getMode());
        textPaint.setLetterSpacing(0f);
    }

    private void drawModeSelector(Canvas canvas, float cx, float cy, GameEngine.Mode mode) {
        float pillW = 220f * dp;
        float pillH = 38f * dp;
        float pad = 3.5f * dp;
        RectF outer = new RectF(cx - pillW * 0.5f, cy - pillH * 0.5f, cx + pillW * 0.5f, cy + pillH * 0.5f);

        modeClassicRect.set(outer.left + pad, outer.top + pad, cx - 1f * dp, outer.bottom - pad);
        modeTurboRect.set(cx + 1f * dp, outer.top + pad, outer.right - pad, outer.bottom - pad);

        uiFillPaint.setStyle(Paint.Style.FILL);
        uiFillPaint.setColor(Color.argb(180, 255, 255, 255));
        canvas.drawRoundRect(outer, pillH * 0.5f, pillH * 0.5f, uiFillPaint);

        uiStrokePaint.setStrokeWidth(1.1f * dp);
        uiStrokePaint.setColor(Color.argb(42, 30, 41, 59));
        canvas.drawRoundRect(outer, pillH * 0.5f, pillH * 0.5f, uiStrokePaint);

        RectF activeRect = (mode == GameEngine.Mode.CLASSIC) ? modeClassicRect : modeTurboRect;
        uiFillPaint.setColor(mode == GameEngine.Mode.TURBO ? 0xFFEA580C : 0xFF1E293B);
        float innerR = (pillH - pad * 2f) * 0.5f;
        canvas.drawRoundRect(activeRect, innerR, innerR, uiFillPaint);

        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setTextSize(12f * dp);
        textPaint.setLetterSpacing(0.10f);

        textPaint.setColor(mode == GameEngine.Mode.CLASSIC ? 0xFFFFFFFF : 0xFF475569);
        canvas.drawText("CLASSIC", modeClassicRect.centerX(), modeClassicRect.centerY() + 4.2f * dp, textPaint);

        textPaint.setColor(mode == GameEngine.Mode.TURBO ? 0xFFFFFFFF : 0xFF475569);
        canvas.drawText("TURBO 2×", modeTurboRect.centerX(), modeTurboRect.centerY() + 4.2f * dp, textPaint);
    }

    private void drawPillTag(Canvas canvas, float cx, float cy, String text, int bgColor, int textColor, float textSizePx) {
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setTextSize(textSizePx);
        textPaint.setLetterSpacing(0.08f);
        float tw = textPaint.measureText(text);
        float ph = textSizePx + 14f * dp;
        float pw = tw + 26f * dp;
        RectF pill = new RectF(cx - pw * 0.5f, cy - ph * 0.5f, cx + pw * 0.5f, cy + ph * 0.5f);

        uiFillPaint.setStyle(Paint.Style.FILL);
        uiFillPaint.setColor(bgColor);
        canvas.drawRoundRect(pill, ph * 0.5f, ph * 0.5f, uiFillPaint);

        textPaint.setColor(textColor);
        canvas.drawText(text, cx, cy + textSizePx * 0.35f, textPaint);
    }

    private static int withAlpha(int argb, int alpha) {
        return (argb & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }
}
