package com.magiii.televipnext.settings.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Random;

/**
 * Self-contained, zero-asset programmatic Christmas visuals and ambient views:
 * Santa hat overlay for the TeleVip ghost emblem, 2-layer parallax snowfall,
 * warm twinkling fairy lights garland, holly accent badge, and the festive
 * trailing charm vignette (candy cane, mini tree, gift box, twinkling snowflake)
 * for Telegram's Settings entry row.
 */
public final class ChristmasDecor {

    private ChristmasDecor() {}

    /**
     * Draws a crisp crimson Santa hat with fluffy white cuff and dangling pom-pom
     * in a 24x24 virtual canvas coordinate space, positioned to rest naturally on
     * top of the TeleVip ghost dome.
     */
    public static void drawSantaHat(Canvas c, float cx, float brimY, float scale) {
        c.save();
        c.translate(cx, brimY);
        c.scale(scale, scale);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // Subtle shadow directly under brim so white cuff separates cleanly from white ghost
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.argb(46, 0, 20, 40));
        c.drawOval(new RectF(-6.0f, -0.3f, 5.4f, 1.55f), p);

        // Main crimson cap curving jauntily to the right
        Path cap = new Path();
        cap.moveTo(-5.4f, -0.2f);
        cap.cubicTo(-4.6f, -4.6f, -1.2f, -6.9f, 2.3f, -5.6f);
        cap.cubicTo(4.6f, -4.7f, 6.2f, -3.1f, 6.9f, -1.7f);
        cap.cubicTo(5.6f, -1.3f, 4.7f, -1.8f, 3.8f, -2.5f);
        cap.cubicTo(4.3f, -1.5f, 4.7f, -0.7f, 4.8f, -0.2f);
        cap.close();
        p.setColor(Color.rgb(229, 57, 53));
        c.drawPath(cap, p);

        // Inner glossy highlight stroke along top-left fold
        Paint hi = new Paint(Paint.ANTI_ALIAS_FLAG);
        hi.setStyle(Paint.Style.STROKE);
        hi.setStrokeCap(Paint.Cap.ROUND);
        hi.setStrokeWidth(1.05f);
        hi.setColor(Color.argb(120, 255, 165, 160));
        Path shine = new Path();
        shine.moveTo(-3.4f, -1.6f);
        shine.quadTo(-1.4f, -4.7f, 1.7f, -4.4f);
        c.drawPath(shine, hi);

        // Fluffy white brim (tilted slightly for charm)
        c.save();
        c.rotate(-3.5f);
        RectF brim = new RectF(-6.0f, -1.35f, 5.3f, 1.05f);
        p.setColor(Color.WHITE);
        c.drawRoundRect(brim, 1.25f, 1.25f, p);

        Paint rimStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        rimStroke.setStyle(Paint.Style.STROKE);
        rimStroke.setStrokeWidth(0.45f);
        rimStroke.setColor(Color.argb(85, 148, 178, 210));
        c.drawRoundRect(brim, 1.25f, 1.25f, rimStroke);
        c.restore();

        // Plump white pom-pom at the drooping tail tip
        p.setColor(Color.argb(40, 0, 20, 40));
        c.drawCircle(7.15f, -0.85f, 1.75f, p);
        p.setColor(Color.WHITE);
        c.drawCircle(7.05f, -1.25f, 1.75f, p);
        Paint pomRim = new Paint(Paint.ANTI_ALIAS_FLAG);
        pomRim.setStyle(Paint.Style.STROKE);
        pomRim.setStrokeWidth(0.4f);
        pomRim.setColor(Color.argb(75, 148, 178, 210));
        c.drawCircle(7.05f, -1.25f, 1.75f, pomRim);

        c.restore();
    }

    /**
     * Draws a crisp 6-pointed symmetrical crystal snowflake centered at (cx, cy).
     */
    public static void drawSnowflake(Canvas c, float cx, float cy, float radius, Paint strokePaint) {
        float branchLen = radius * 0.38f;
        float branchPos = radius * 0.56f;
        for (int i = 0; i < 6; i++) {
            double rad = Math.toRadians(i * 60.0 - 90.0);
            float cos = (float) Math.cos(rad);
            float sin = (float) Math.sin(rad);
            c.drawLine(cx, cy, cx + cos * radius, cy + sin * radius, strokePaint);

            float bx = cx + cos * branchPos;
            float by = cy + sin * branchPos;
            double radL = rad - Math.toRadians(42.0);
            double radR = rad + Math.toRadians(42.0);
            c.drawLine(bx, by,
                    bx + (float) Math.cos(radL) * branchLen,
                    by + (float) Math.sin(radL) * branchLen,
                    strokePaint);
            c.drawLine(bx, by,
                    bx + (float) Math.cos(radR) * branchLen,
                    by + (float) Math.sin(radR) * branchLen,
                    strokePaint);
        }
    }

    /**
     * Crisp holly leaves + three glossy crimson berries on a 24x24 vector grid.
     */
    public static Drawable createHollyDrawable() {
        return new Drawable() {
            private final Paint leafDark = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint leafLight = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint berry = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint spec = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                leafDark.setStyle(Paint.Style.FILL);
                leafDark.setColor(Color.rgb(22, 138, 78));
                leafLight.setStyle(Paint.Style.FILL);
                leafLight.setColor(Color.rgb(34, 184, 108));
                berry.setStyle(Paint.Style.FILL);
                berry.setColor(Color.rgb(235, 56, 68));
                spec.setStyle(Paint.Style.FILL);
                spec.setColor(Color.argb(190, 255, 255, 255));
            }

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                if (b.width() <= 0 || b.height() <= 0) return;
                canvas.save();
                canvas.translate(b.left, b.top);
                canvas.scale(b.width() / 24f, b.height() / 24f);

                // Left holly leaf
                Path leftLeaf = new Path();
                leftLeaf.moveTo(11.6f, 12.2f);
                leftLeaf.quadTo(6.8f, 6.4f, 3.0f, 8.8f);
                leftLeaf.quadTo(4.2f, 12.6f, 3.2f, 16.0f);
                leftLeaf.quadTo(7.4f, 16.6f, 11.6f, 12.2f);
                leftLeaf.close();
                canvas.drawPath(leftLeaf, leafDark);

                // Right holly leaf
                Path rightLeaf = new Path();
                rightLeaf.moveTo(12.4f, 12.2f);
                rightLeaf.quadTo(17.2f, 6.4f, 21.0f, 8.8f);
                rightLeaf.quadTo(19.8f, 12.6f, 20.8f, 16.0f);
                rightLeaf.quadTo(16.6f, 16.6f, 12.4f, 12.2f);
                rightLeaf.close();
                canvas.drawPath(rightLeaf, leafLight);

                // Three glossy crimson berries at center
                canvas.drawCircle(10.0f, 13.8f, 2.55f, berry);
                canvas.drawCircle(14.0f, 13.8f, 2.55f, berry);
                canvas.drawCircle(12.0f, 11.2f, 2.7f, berry);

                canvas.drawCircle(9.3f, 13.0f, 0.72f, spec);
                canvas.drawCircle(13.3f, 13.0f, 0.72f, spec);
                canvas.drawCircle(11.3f, 10.3f, 0.78f, spec);

                canvas.restore();
            }

            @Override public void setAlpha(int alpha) {
                leafDark.setAlpha(alpha);
                leafLight.setAlpha(alpha);
                berry.setAlpha(alpha);
                spec.setAlpha(alpha);
            }
            @Override public void setColorFilter(ColorFilter cf) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    /**
     * Crisp 24x24 snowflake icon drawable for festive pills and badges.
     */
    public static Drawable createSnowflakeIcon(int color) {
        return new Drawable() {
            private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeCap(Paint.Cap.ROUND);
                stroke.setStrokeJoin(Paint.Join.ROUND);
                stroke.setColor(color);
            }

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                if (b.width() <= 0 || b.height() <= 0) return;
                canvas.save();
                canvas.translate(b.left, b.top);
                canvas.scale(b.width() / 24f, b.height() / 24f);
                stroke.setStrokeWidth(1.8f);
                drawSnowflake(canvas, 12f, 12f, 8.2f, stroke);
                canvas.restore();
            }

            @Override public void setAlpha(int alpha) { stroke.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter cf) { stroke.setColorFilter(cf); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    /**
     * 2-layer parallax snowfall overlay (far soft bokeh flakes + near rotating 6-point crystals).
     * Never intercepts touches, pauses cleanly when hidden or detached, and renders a static
     * winter frame when system reduced-motion is enabled.
     */
    public static final class SnowfallOverlayView extends View {
        private static final int FAR_COUNT = 26;
        private static final int NEAR_COUNT = 12;
        private static final int TOTAL = FAR_COUNT + NEAR_COUNT;

        private final boolean lightTheme;
        private final boolean reducedMotion;
        private final float density;

        private final float[] x = new float[TOTAL];
        private final float[] y = new float[TOTAL];
        private final float[] radius = new float[TOTAL];
        private final float[] speedY = new float[TOTAL];
        private final float[] driftAmp = new float[TOTAL];
        private final float[] driftSpeed = new float[TOTAL];
        private final float[] phase = new float[TOTAL];
        private final float[] rotDeg = new float[TOTAL];
        private final float[] rotSpeed = new float[TOTAL];
        private final int[] baseAlpha = new int[TOTAL];
        private final int[] color = new int[TOTAL];

        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint flakePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private int lastW = 0;
        private int lastH = 0;
        private long lastFrameMs = 0L;
        private boolean attached = false;
        private boolean visibleInWindow = true;

        public SnowfallOverlayView(Context context, boolean lightTheme) {
            super(context);
            this.lightTheme = lightTheme;
            this.reducedMotion = ChristmasTheme.isReducedMotion(context);
            this.density = context.getResources().getDisplayMetrics().density;

            setClickable(false);
            setFocusable(false);

            dotPaint.setStyle(Paint.Style.FILL);
            flakePaint.setStyle(Paint.Style.STROKE);
            flakePaint.setStrokeCap(Paint.Cap.ROUND);
            flakePaint.setStrokeJoin(Paint.Join.ROUND);

            initParticles();
        }

        private void initParticles() {
            Random rng = new Random(20261225L);
            for (int i = 0; i < TOTAL; i++) {
                boolean near = i >= FAR_COUNT;
                x[i] = rng.nextFloat();
                y[i] = rng.nextFloat();
                phase[i] = rng.nextFloat() * 6.28318f;
                rotDeg[i] = rng.nextFloat() * 60f;

                if (near) {
                    radius[i] = (3.4f + rng.nextFloat() * 2.2f) * density;
                    speedY[i] = (24f + rng.nextFloat() * 16f) * density;
                    driftAmp[i] = (10f + rng.nextFloat() * 10f) * density;
                    driftSpeed[i] = 0.7f + rng.nextFloat() * 0.55f;
                    rotSpeed[i] = (rng.nextBoolean() ? 1f : -1f) * (12f + rng.nextFloat() * 18f);
                    baseAlpha[i] = lightTheme ? (66 + rng.nextInt(38)) : (52 + rng.nextInt(40));
                    color[i] = lightTheme
                            ? (rng.nextBoolean() ? Color.rgb(74, 146, 226) : Color.rgb(104, 158, 224))
                            : (rng.nextBoolean() ? Color.WHITE : Color.rgb(214, 240, 255));
                } else {
                    radius[i] = (1.3f + rng.nextFloat() * 1.4f) * density;
                    speedY[i] = (11f + rng.nextFloat() * 12f) * density;
                    driftAmp[i] = (5f + rng.nextFloat() * 7f) * density;
                    driftSpeed[i] = 0.45f + rng.nextFloat() * 0.45f;
                    rotSpeed[i] = 0f;
                    baseAlpha[i] = lightTheme ? (48 + rng.nextInt(34)) : (30 + rng.nextInt(34));
                    color[i] = lightTheme
                            ? (rng.nextBoolean() ? Color.rgb(112, 168, 232) : Color.rgb(136, 174, 224))
                            : (rng.nextBoolean() ? Color.WHITE : Color.rgb(206, 236, 255));
                }
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return false;
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            attached = true;
            lastFrameMs = SystemClock.uptimeMillis();
            if (!reducedMotion) {
                postInvalidateOnAnimation();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            attached = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            visibleInWindow = (visibility == VISIBLE);
            if (visibleInWindow && attached && !reducedMotion) {
                lastFrameMs = SystemClock.uptimeMillis();
                postInvalidateOnAnimation();
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0 && h > 0 && lastW == 0 && lastH == 0) {
                for (int i = 0; i < TOTAL; i++) {
                    x[i] *= w;
                    y[i] *= h;
                }
            } else if (w > 0 && h > 0 && lastW > 0 && lastH > 0) {
                float sx = w / (float) lastW;
                float sy = h / (float) lastH;
                for (int i = 0; i < TOTAL; i++) {
                    x[i] *= sx;
                    y[i] *= sy;
                }
            }
            lastW = w;
            lastH = h;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            long now = SystemClock.uptimeMillis();
            float dt = lastFrameMs > 0 ? Math.min(0.05f, Math.max(0f, (now - lastFrameMs) / 1000f)) : 0f;
            lastFrameMs = now;
            float tSec = now / 1000f;

            // Layer 1: Far soft bokeh flakes
            for (int i = 0; i < FAR_COUNT; i++) {
                if (!reducedMotion && dt > 0f) {
                    y[i] += speedY[i] * dt;
                    if (y[i] > h + radius[i] * 2f) {
                        y[i] = -radius[i] * 2f;
                        x[i] = (x[i] + w * 0.37f) % w;
                    }
                }
                float drawX = x[i] + (float) Math.sin(tSec * driftSpeed[i] + phase[i]) * driftAmp[i];
                if (drawX < -radius[i]) drawX += w + radius[i] * 2f;
                else if (drawX > w + radius[i]) drawX -= w + radius[i] * 2f;

                dotPaint.setColor(color[i]);
                dotPaint.setAlpha(baseAlpha[i]);
                canvas.drawCircle(drawX, y[i], radius[i], dotPaint);
            }

            // Layer 2: Near crisp 6-point crystal snowflakes
            flakePaint.setStrokeWidth(Math.max(1f, 0.9f * density));
            for (int i = FAR_COUNT; i < TOTAL; i++) {
                if (!reducedMotion && dt > 0f) {
                    y[i] += speedY[i] * dt;
                    rotDeg[i] = (rotDeg[i] + rotSpeed[i] * dt) % 360f;
                    if (y[i] > h + radius[i] * 2f) {
                        y[i] = -radius[i] * 2f;
                        x[i] = (x[i] + w * 0.29f) % w;
                    }
                }
                float drawX = x[i] + (float) Math.sin(tSec * driftSpeed[i] + phase[i]) * driftAmp[i];
                if (drawX < -radius[i]) drawX += w + radius[i] * 2f;
                else if (drawX > w + radius[i]) drawX -= w + radius[i] * 2f;

                flakePaint.setColor(color[i]);
                flakePaint.setAlpha(baseAlpha[i]);
                canvas.save();
                canvas.translate(drawX, y[i]);
                canvas.rotate(rotDeg[i]);
                drawSnowflake(canvas, 0f, 0f, radius[i], flakePaint);
                canvas.restore();
            }

            if (attached && visibleInWindow && !reducedMotion && isShown()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /**
     * Graceful catenary string of twinkling warm holiday fairy lights draped along the top
     * header edge. Uses hardware-accelerated concentric alpha halos (zero BlurMaskFilter cost).
     */
    public static final class FairyLightsView extends View {
        private static final int BULB_COUNT = 11;
        private static final int[] BULB_COLORS = new int[]{
                Color.rgb(255, 209, 102), // Warm Gold
                Color.rgb(255, 90, 110),  // Festive Ruby
                Color.rgb(52, 211, 153),  // Pine Emerald
                Color.rgb(96, 165, 250),  // Winter Sky
                Color.rgb(251, 191, 36),  // Soft Amber
        };

        private final boolean lightTheme;
        private final boolean reducedMotion;
        private final float density;
        private final Paint wirePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint capPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bulbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint specPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wirePath = new Path();
        private final RectF bulbRect = new RectF();
        private final float[] phases = new float[BULB_COUNT];
        private final float[] speeds = new float[BULB_COUNT];
        private boolean attached = false;
        private boolean visibleInWindow = true;

        public FairyLightsView(Context context, boolean lightTheme) {
            super(context);
            this.lightTheme = lightTheme;
            this.reducedMotion = ChristmasTheme.isReducedMotion(context);
            this.density = context.getResources().getDisplayMetrics().density;

            setClickable(false);
            setFocusable(false);

            wirePaint.setStyle(Paint.Style.STROKE);
            wirePaint.setStrokeWidth(Math.max(1f, 1.05f * density));
            wirePaint.setStrokeCap(Paint.Cap.ROUND);
            wirePaint.setColor(lightTheme ? Color.argb(95, 34, 72, 56) : Color.argb(120, 115, 165, 145));

            capPaint.setStyle(Paint.Style.FILL);
            capPaint.setColor(lightTheme ? Color.rgb(52, 74, 64) : Color.rgb(86, 112, 102));

            glowPaint.setStyle(Paint.Style.FILL);
            bulbPaint.setStyle(Paint.Style.FILL);
            specPaint.setStyle(Paint.Style.FILL);
            specPaint.setColor(Color.argb(215, 255, 255, 255));

            for (int i = 0; i < BULB_COUNT; i++) {
                phases[i] = i * 1.17f;
                speeds[i] = 1.4f + (i % 3) * 0.35f;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return false;
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            attached = true;
            if (!reducedMotion) {
                postInvalidateOnAnimation();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            attached = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            visibleInWindow = (visibility == VISIBLE);
            if (visibleInWindow && attached && !reducedMotion) {
                postInvalidateOnAnimation();
            }
        }

        private float wireYAt(float xNorm) {
            // Three graceful shallow catenary swags across the screen width
            float seg = (xNorm * 3f) % 1f;
            float dip = 4f * seg * (1f - seg); // 0 at anchors, 1 at arch midpoints
            return (1.6f + dip * 6.8f) * density;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            // Draw 3 smooth catenary wire arcs
            wirePath.reset();
            int segs = 3;
            float segW = w / (float) segs;
            float topY = 1.6f * density;
            float ctrlY = (1.6f + 6.8f * 2f) * density;
            wirePath.moveTo(0f, topY);
            for (int s = 0; s < segs; s++) {
                float sx = s * segW;
                wirePath.quadTo(sx + segW * 0.5f, ctrlY, sx + segW, topY);
            }
            canvas.drawPath(wirePath, wirePaint);

            float tSec = reducedMotion ? 0.5f : (SystemClock.uptimeMillis() / 1000f);
            float bulbRx = 2.0f * density;
            float bulbRy = 2.9f * density;

            for (int i = 0; i < BULB_COUNT; i++) {
                float xNorm = (i + 0.5f) / (float) BULB_COUNT;
                float bx = xNorm * w;
                float wy = wireYAt(xNorm);
                float cy = wy + 3.7f * density;

                float pulse = reducedMotion
                        ? 0.85f
                        : (0.62f + 0.38f * (0.5f + 0.5f * (float) Math.sin(tSec * speeds[i] + phases[i])));

                int c = BULB_COLORS[i % BULB_COLORS.length];

                // Soft hardware-accelerated 2-ring halo
                glowPaint.setColor(c);
                glowPaint.setAlpha(Math.round((lightTheme ? 38 : 48) * pulse));
                canvas.drawCircle(bx, cy, 7.6f * density * (0.9f + 0.14f * pulse), glowPaint);
                glowPaint.setAlpha(Math.round((lightTheme ? 66 : 84) * pulse));
                canvas.drawCircle(bx, cy, 4.6f * density, glowPaint);

                // Socket cap
                bulbRect.set(bx - 1.15f * density, wy - 0.3f * density, bx + 1.15f * density, wy + 1.6f * density);
                canvas.drawRoundRect(bulbRect, 0.6f * density, 0.6f * density, capPaint);

                // Glowing bulb body
                bulbPaint.setColor(c);
                bulbPaint.setAlpha(Math.round(185 + 70 * pulse));
                bulbRect.set(bx - bulbRx, cy - bulbRy, bx + bulbRx, cy + bulbRy);
                canvas.drawOval(bulbRect, bulbPaint);

                // Crisp specular glint
                specPaint.setAlpha(Math.round(150 + 85 * pulse));
                canvas.drawCircle(bx - 0.65f * density, cy - 0.9f * density, 0.72f * density, specPaint);
            }

            if (attached && visibleInWindow && !reducedMotion && isShown()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /**
     * Bespoke trailing festive charm vignette for the "TeleVip Next" entry row inside
     * Telegram's native Settings list: frosted pill containing a striped peppermint candy cane,
     * decorated mini Christmas tree, ribboned gift box, and softly twinkling crystal snowflake.
     */
    public static final class SettingsTrailDecorView extends View {
        private final float density;
        private boolean lightTheme;
        private final boolean reducedMotion;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path path = new Path();
        private boolean attached = false;
        private boolean visibleInWindow = true;

        public SettingsTrailDecorView(Context context, boolean lightTheme) {
            super(context);
            this.density = context.getResources().getDisplayMetrics().density;
            this.lightTheme = lightTheme;
            this.reducedMotion = ChristmasTheme.isReducedMotion(context);
            setClickable(false);
            setFocusable(false);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
        }

        public void setLightTheme(boolean lightTheme) {
            if (this.lightTheme != lightTheme) {
                this.lightTheme = lightTheme;
                invalidate();
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return false;
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            attached = true;
            if (!reducedMotion && getVisibility() == VISIBLE) {
                postInvalidateOnAnimation();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            attached = false;
            super.onDetachedFromWindow();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            visibleInWindow = (visibility == VISIBLE);
            if (visibleInWindow && attached && !reducedMotion && getVisibility() == VISIBLE) {
                postInvalidateOnAnimation();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float d = density;
            float cy = h * 0.5f;

            // 1. Subtle frosted holiday pill backdrop
            rect.set(0.5f * d, 1f * d, w - 0.5f * d, h - 1f * d);
            float r = (h - 2f * d) * 0.5f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(lightTheme ? Color.argb(24, 21, 128, 61) : Color.argb(36, 30, 158, 99));
            canvas.drawRoundRect(rect, r, r, paint);
            stroke.setStrokeWidth(Math.max(1f, 0.85f * d));
            stroke.setColor(lightTheme ? Color.argb(46, 21, 128, 61) : Color.argb(64, 110, 231, 183));
            canvas.drawRoundRect(rect, r, r, stroke);

            // 2. Peppermint Candy Cane (symmetrical 21dp spacing across 96dp pill)
            drawCandyCane(canvas, 16.5f * d, cy - 0.3f * d, d);

            // 3. Decorated Mini Christmas Tree
            drawMiniTree(canvas, 37.5f * d, cy + 0.4f * d, d);

            // 4. Ruby Gift Box with Golden Ribbon
            drawMiniGift(canvas, 58.5f * d, cy + 0.4f * d, d);

            // 5. Gently twinkling Crystal Snowflake
            float tSec = reducedMotion ? 0.5f : (SystemClock.uptimeMillis() / 1000f);
            float twinkle = reducedMotion ? 0.9f : (0.58f + 0.42f * (0.5f + 0.5f * (float) Math.sin(tSec * 2.5f)));
            stroke.setStrokeWidth(Math.max(1f, 1.15f * d));
            stroke.setColor(lightTheme ? Color.rgb(37, 132, 232) : Color.rgb(147, 215, 255));
            stroke.setAlpha(Math.round(255 * twinkle));
            canvas.save();
            canvas.translate(79.5f * d, cy);
            canvas.rotate(reducedMotion ? 0f : ((tSec * 14f) % 60f));
            drawSnowflake(canvas, 0f, 0f, 5.6f * d, stroke);
            canvas.restore();
            stroke.setAlpha(255);

            if (attached && visibleInWindow && !reducedMotion && isShown()) {
                postInvalidateOnAnimation();
            }
        }

        private void drawCandyCane(Canvas c, float cx, float cy, float d) {
            c.save();
            c.translate(cx, cy);
            c.rotate(-14f);

            // J-hook path centered in local space
            path.reset();
            path.moveTo(-1.2f * d, 6.8f * d);
            path.lineTo(-1.2f * d, -2.6f * d);
            path.cubicTo(-1.2f * d, -6.4f * d, 4.2f * d, -6.4f * d, 4.2f * d, -2.6f * d);

            // Soft crisp outline
            stroke.setStrokeWidth(4.0f * d);
            stroke.setColor(lightTheme ? Color.argb(40, 15, 23, 42) : Color.argb(65, 0, 0, 0));
            c.drawPath(path, stroke);

            // Pure white candy base
            stroke.setStrokeWidth(3.0f * d);
            stroke.setColor(Color.WHITE);
            c.drawPath(path, stroke);

            // Peppermint crimson diagonal stripes along shaft & hook
            stroke.setStrokeWidth(1.55f * d);
            stroke.setColor(Color.rgb(230, 52, 58));
            c.drawLine(-2.2f * d, 5.2f * d, -0.2f * d, 3.8f * d, stroke);
            c.drawLine(-2.2f * d, 2.0f * d, -0.2f * d, 0.6f * d, stroke);
            c.drawLine(-2.2f * d, -1.2f * d, -0.2f * d, -2.6f * d, stroke);
            c.drawLine(0.3f * d, -5.5f * d, 2.2f * d, -4.4f * d, stroke);
            c.drawLine(3.3f * d, -3.4f * d, 4.9f * d, -2.2f * d, stroke);

            c.restore();
        }

        private void drawMiniTree(Canvas c, float cx, float cy, float d) {
            c.save();
            c.translate(cx, cy);

            // Trunk
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(148, 92, 50));
            rect.set(-1.3f * d, 4.4f * d, 1.3f * d, 7.2f * d);
            c.drawRoundRect(rect, 0.5f * d, 0.5f * d, paint);

            // Bottom tier
            path.reset();
            path.moveTo(0f, -1.5f * d);
            path.lineTo(-6.2f * d, 5.1f * d);
            path.lineTo(6.2f * d, 5.1f * d);
            path.close();
            paint.setColor(Color.rgb(22, 134, 78));
            c.drawPath(path, paint);

            // Middle tier
            path.reset();
            path.moveTo(0f, -4.6f * d);
            path.lineTo(-4.8f * d, 1.4f * d);
            path.lineTo(4.8f * d, 1.4f * d);
            path.close();
            paint.setColor(Color.rgb(30, 166, 98));
            c.drawPath(path, paint);

            // Top tier
            path.reset();
            path.moveTo(0f, -7.2f * d);
            path.lineTo(-3.3f * d, -2.0f * d);
            path.lineTo(3.3f * d, -2.0f * d);
            path.close();
            paint.setColor(Color.rgb(46, 196, 118));
            c.drawPath(path, paint);

            // Golden topper star
            paint.setColor(Color.rgb(255, 212, 71));
            c.drawCircle(0f, -7.3f * d, 1.5f * d, paint);

            // Micro glowing ornaments
            paint.setColor(Color.rgb(255, 77, 109));
            c.drawCircle(-2.2f * d, 3.0f * d, 1.05f * d, paint);
            paint.setColor(Color.rgb(255, 214, 79));
            c.drawCircle(2.0f * d, 2.3f * d, 1.0f * d, paint);
            paint.setColor(Color.rgb(96, 184, 255));
            c.drawCircle(-0.7f * d, -0.5f * d, 0.95f * d, paint);

            c.restore();
        }

        private void drawMiniGift(Canvas c, float cx, float cy, float d) {
            c.save();
            c.translate(cx, cy);

            // Box body
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(228, 56, 68));
            rect.set(-4.8f * d, -2.5f * d, 4.8f * d, 5.6f * d);
            c.drawRoundRect(rect, 1.4f * d, 1.4f * d, paint);

            // Box lid
            paint.setColor(Color.rgb(245, 78, 92));
            rect.set(-5.4f * d, -4.4f * d, 5.4f * d, -1.6f * d);
            c.drawRoundRect(rect, 1.1f * d, 1.1f * d, paint);

            // Golden cross ribbon
            paint.setColor(Color.rgb(255, 210, 72));
            c.drawRect(-1.05f * d, -4.4f * d, 1.05f * d, 5.6f * d, paint);
            c.drawRect(-4.8f * d, 0.7f * d, 4.8f * d, 2.5f * d, paint);

            // Bow loops on top
            stroke.setStrokeWidth(1.25f * d);
            stroke.setColor(Color.rgb(255, 210, 72));
            rect.set(-3.4f * d, -7.2f * d, 0f, -4.2f * d);
            c.drawOval(rect, stroke);
            rect.set(0f, -7.2f * d, 3.4f * d, -4.2f * d);
            c.drawOval(rect, stroke);

            c.restore();
        }
    }

    /**
     * Subtle frosty winter shimmer backdrop for Clean mode when Christmas is active.
     */
    public static Drawable createCleanFestiveBackdrop(UiDesign.Palette p) {
        return new Drawable() {
            private final Paint base = new Paint();
            private final Paint shimmer = new Paint(Paint.ANTI_ALIAS_FLAG);
            private int cachedH = -1;

            {
                base.setColor(p.baseBg);
            }

            @Override
            protected void onBoundsChange(Rect bounds) {
                super.onBoundsChange(bounds);
                int h = bounds.height();
                if (h <= 0 || h == cachedH) return;
                cachedH = h;
                int topTint = p.light
                        ? Color.argb(32, 34, 156, 224)
                        : Color.argb(44, 18, 118, 92);
                shimmer.setShader(new LinearGradient(
                        0f, 0f, 0f, h * 0.42f,
                        new int[]{topTint, Color.TRANSPARENT},
                        new float[]{0f, 1f},
                        Shader.TileMode.CLAMP));
            }

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                canvas.drawRect(b, base);
                if (cachedH > 0) {
                    canvas.save();
                    canvas.translate(b.left, b.top);
                    canvas.drawRect(0, 0, b.width(), cachedH * 0.42f, shimmer);
                    canvas.restore();
                }
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter colorFilter) {}
            @Override public int getOpacity() { return PixelFormat.OPAQUE; }
        };
    }
}
