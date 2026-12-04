package com.lumiere.vr;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import com.lumiere.vr.audio.ImaxSpatialAudio;
import com.lumiere.vr.math.Math3D.Vec3;
import com.lumiere.vr.motion.Spring;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Apple Liquid Glass Spatial HUD & Theatre/Lighting Popover rendered natively on Android Canvas.
 */
public class HudOverlayView extends View {

    public interface Callbacks {
        void onTogglePlay();
        void onSeekDelta(double deltaSec);
        void onSeekFraction(double frac);
        void onOpenMedia();
        void onToggleVR();
        void onToggleGyro();
        void onToggleMute();
        void onVolumeChange(float v);
        void onReflectionChange(float v);
        void onAmbientChange(float v);
        void onCurveChange(float v);
        void onEnvironmentChange(String envKey);
        void onAudioModeChange(ImaxSpatialAudio.Mode mode);
        void onSeatHeightChange(float meters);
        void onSeatPick(int row, int col);
        void onSeatChange(String preset);
        void onRecenter();
    }

    private record HitRect(String id, float x, float y, float w, float h, Runnable onClick) {}

    private final Callbacks callbacks;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<HitRect> hitRects = new ArrayList<>();

    private boolean popoverOpen = false;
    private final Spring popoverSpring = new Spring(0.0, 1.0, 0.30);
    private final Spring seatSpring = new Spring(1.0, 0.85, 0.32);
    private final Spring scrubSpring = new Spring(0.0, 1.0, 0.14);
    private final Spring hudOpacitySpring = new Spring(1.0, 1.0, 0.30);

    public String movieTitle = "Demo Reel — Orbital Dawn";
    public String movieSpecs = "3840 × 2160 · Real-time Wall GI";
    public String resBadge = "4K HDR";
    public boolean isPlaying = true;
    public boolean isMuted = false;
    public boolean vrActive = false;
    public boolean gyroActive = false;

    public float volumeVal = 0.85f;
    public float reflectionVal = 1.0f;
    public float ambientVal = 0.12f;
    public float curveVal = 0.35f;
    public float seatHeightVal = 0.0f;
    public String activeEnv = "imax";
    public ImaxSpatialAudio.Mode audioMode = ImaxSpatialAudio.Mode.HRTF;
    public int selectedRow = 3, selectedCol = 5, quickRowIdx = 1;

    private double currentTime = 0, totalDuration = 90;
    private long lastWakeMs = System.currentTimeMillis();
    private long lastStepMs = System.currentTimeMillis();
    private int adaptiveColor = Color.rgb(140, 175, 235);

    private String activeDragId = null;
    private float dockX, dockY, dockW, dockH, popX, popY, popW, popH;
    private float scrubX, scrubW, volX, volW, reflX, reflW, ambX, ambW, crvX, crvW, hgtX, hgtW;
    private float dp = 1f;

    public HudOverlayView(Context ctx, Callbacks callbacks) {
        super(ctx);
        this.callbacks = callbacks;
        this.dp = ctx.getResources().getDisplayMetrics().density;
        this.seatSpring.snap(1.0);
    }

    public void setAdaptiveLuminance(Vec3 avg) {
        adaptiveColor = Color.rgb(
            Math.min(255, Math.max(0, Math.round(avg.x * 255))),
            Math.min(255, Math.max(0, Math.round(avg.y * 255))),
            Math.min(255, Math.max(0, Math.round(avg.z * 255)))
        );
    }

    public void updateTime(double cur, double dur) {
        this.currentTime = cur;
        this.totalDuration = dur;
        if (!"scrubber".equals(activeDragId) && dur > 0) {
            scrubSpring.setTarget(Math.min(Math.max(cur / dur, 0.0), 1.0));
        }
        postInvalidate();
    }

    public void wakeHud() {
        lastWakeMs = System.currentTimeMillis();
        hudOpacitySpring.setTarget(1.0);
        postInvalidate();
    }

    public static String formatTime(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) return "00:00";
        long s = (long) Math.floor(seconds);
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, sec) : String.format(Locale.US, "%02d:%02d", m, sec);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float mx = e.getX(), my = e.getY();
        wakeHud();

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                if (hudOpacitySpring.getValue() < 0.1) return false;
                if (hit(mx, my, scrubX - 10 * dp, dockY + 42 * dp, scrubW + 20 * dp, 28 * dp)) {
                    activeDragId = "scrubber"; updateDrag(mx); return true;
                }
                if (hit(mx, my, volX - 8 * dp, dockY + 86 * dp, volW + 16 * dp, 28 * dp)) {
                    activeDragId = "volume"; updateDrag(mx); return true;
                }
                for (int i = hitRects.size() - 1; i >= 0; i--) {
                    HitRect hr = hitRects.get(i);
                    if (hit(mx, my, hr.x, hr.y, hr.w, hr.h)) {
                        if (hr.id.startsWith("slider:")) { activeDragId = hr.id.substring(7); updateDrag(mx); }
                        else if (hr.onClick != null) hr.onClick.run();
                        return true;
                    }
                }
                if (popoverOpen && !hit(mx, my, popX, popY, popW, popH)) {
                    popoverOpen = false; popoverSpring.setTarget(0.0); return true;
                }
                return hit(mx, my, dockX, dockY, dockW, dockH);
            }
            case MotionEvent.ACTION_MOVE -> {
                if (activeDragId != null) { updateDrag(mx); return true; }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> activeDragId = null;
        }
        return false;
    }

    private void updateDrag(float mx) {
        switch (activeDragId) {
            case "scrubber" -> {
                float f = Math.min(Math.max((mx - scrubX) / Math.max(scrubW, 1f), 0f), 1f);
                scrubSpring.snap(f); callbacks.onSeekFraction(f);
            }
            case "volume" -> {
                float v = Math.min(Math.max((mx - volX) / Math.max(volW, 1f), 0f), 1f);
                volumeVal = v; isMuted = (v == 0f); callbacks.onVolumeChange(v);
            }
            case "reflection" -> {
                reflectionVal = Math.min(Math.max((mx - reflX) / Math.max(reflW, 1f), 0f), 1f) * 1.5f;
                callbacks.onReflectionChange(reflectionVal);
            }
            case "ambient" -> {
                ambientVal = Math.min(Math.max((mx - ambX) / Math.max(ambW, 1f), 0f), 1f);
                callbacks.onAmbientChange(ambientVal);
            }
            case "curve" -> {
                curveVal = Math.min(Math.max((mx - crvX) / Math.max(crvW, 1f), 0f), 1f);
                callbacks.onCurveChange(curveVal);
            }
            case "height" -> {
                seatHeightVal = -1.0f + Math.min(Math.max((mx - hgtX) / Math.max(hgtW, 1f), 0f), 1f) * 2.5f;
                callbacks.onSeatHeightChange(seatHeightVal);
            }
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long now = System.currentTimeMillis();
        double dt = Math.min(Math.max((now - lastStepMs) / 1000.0, 0.001), 0.05);
        lastStepMs = now;

        if (isPlaying && !popoverOpen && activeDragId == null && (now - lastWakeMs) > 3500) {
            hudOpacitySpring.setTarget(0.0);
        }
        popoverSpring.step(dt);
        seatSpring.step(dt);
        if (!"scrubber".equals(activeDragId)) scrubSpring.step(dt);
        hudOpacitySpring.step(dt);

        float hudAlpha = hudOpacitySpring.getValueF();
        if (hudAlpha <= 0.01f) return;

        hitRects.clear();
        float w = getWidth(), h = getHeight();

        // Top Brand Pill
        drawBrandBar(canvas, hudAlpha);

        // Control Dock
        dockW = Math.min(580f * dp, w - 24f * dp);
        dockH = 126f * dp;
        dockX = (w - dockW) * 0.5f;
        dockY = h - 16f * dp - dockH;
        drawGlassCard(canvas, dockX, dockY, dockW, dockH, 24f * dp, hudAlpha);
        drawDockContents(canvas, hudAlpha);

        // Popover
        float popP = popoverSpring.getValueF();
        if (popP > 0.02f) {
            popW = Math.min(310f * dp, w - 24f * dp);
            popH = Math.min(340f * dp, dockY - 16f * dp);
            popX = dockX + dockW - popW;
            popY = dockY - 10f * dp - popH + (1f - popP) * 8f * dp;
            drawGlassCard(canvas, popX, popY, popW, popH, 20f * dp, hudAlpha * popP);
            drawPopoverContents(canvas, hudAlpha * popP);
        }
    }

    private void drawGlassCard(Canvas canvas, float x, float y, float w, float h, float r, float alpha) {
        int a = Math.round(alpha * 255);
        RectF rect = new RectF(x, y, x + w, y + h);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(x, y, x, y + h,
            Color.argb(Math.round(alpha * 175), Color.red(adaptiveColor) / 3 + 22, Color.green(adaptiveColor) / 3 + 24, Color.blue(adaptiveColor) / 3 + 32),
            Color.argb(Math.round(alpha * 215), 14, 16, 24), Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, r, r, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f * dp);
        paint.setColor(Color.argb(Math.round(alpha * 95), 255, 255, 255));
        canvas.drawRoundRect(rect, r, r, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawBrandBar(Canvas canvas, float alpha) {
        float bx = 14f * dp, by = 10f * dp, bw = 138f * dp, bh = 26f * dp;
        drawGlassCard(canvas, bx, by, bw, bh, 13f * dp, alpha * 0.85f);
        paint.setColor(Color.argb(Math.round(alpha * 255), 245, 247, 250));
        canvas.drawCircle(bx + 14f * dp, by + bh * 0.5f, 3f * dp, paint);
        paint.setTextSize(11.5f * dp);
        paint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("Lumière  |  " + resBadge, bx + 24f * dp, by + 17f * dp, paint);
    }

    private void drawDockContents(Canvas canvas, float alpha) {
        int a245 = Math.round(alpha * 245), a175 = Math.round(alpha * 175);
        float px = dockX + 18f * dp;

        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(Color.argb(a245, 255, 255, 255));
        paint.setTextSize(13.5f * dp);
        canvas.drawText(movieTitle.length() > 34 ? movieTitle.substring(0, 33) + "…" : movieTitle, px, dockY + 24f * dp, paint);

        paint.setColor(Color.argb(a175, 255, 255, 255));
        paint.setTextSize(10.5f * dp);
        canvas.drawText(movieSpecs.length() > 46 ? movieSpecs.substring(0, 45) + "…" : movieSpecs, px, dockY + 39f * dp, paint);

        float vrW = 72f * dp, envW = 30f * dp, openW = 82f * dp, btnH = 26f * dp, btnY = dockY + 14f * dp;
        float vrX = dockX + dockW - 18f * dp - vrW;
        float envX = vrX - 6f * dp - envW;
        float openX = envX - 6f * dp - openW;

        drawPill(canvas, openX, btnY, openW, btnH, "Open Media", false, false, alpha);
        hitRects.add(new HitRect("open", openX, btnY, openW, btnH, callbacks::onOpenMedia));

        drawPill(canvas, envX, btnY, envW, btnH, "⚙", popoverOpen, false, alpha);
        hitRects.add(new HitRect("env", envX, btnY, envW, btnH, () -> { popoverOpen = !popoverOpen; popoverSpring.setTarget(popoverOpen ? 1.0 : 0.0); invalidate(); }));

        drawPill(canvas, vrX, btnY, vrW, btnH, vrActive ? "Exit VR" : "Enter VR", vrActive, true, alpha);
        hitRects.add(new HitRect("vr", vrX, btnY, vrW, btnH, () -> { vrActive = !vrActive; callbacks.onToggleVR(); invalidate(); }));

        // Scrubber
        float sy = dockY + 60f * dp;
        paint.setColor(Color.argb(a175, 255, 255, 255));
        paint.setTextSize(10.5f * dp);
        paint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(formatTime(currentTime), px, sy + 4f * dp, paint);
        paint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(formatTime(totalDuration), dockX + dockW - 18f * dp, sy + 4f * dp, paint);

        scrubX = px + 44f * dp;
        scrubW = dockW - (18f * dp + 44f * dp) * 2f;
        drawSlider(canvas, scrubX, sy, scrubW, scrubSpring.getValueF(), alpha);

        // Transport
        float ty = dockY + 96f * dp;
        drawPill(canvas, px, ty - 14f * dp, 28f * dp, 28f * dp, isMuted ? "🔇" : "🔊", false, false, alpha);
        hitRects.add(new HitRect("mute", px, ty - 14f * dp, 28f * dp, 28f * dp, () -> { isMuted = !isMuted; callbacks.onToggleMute(); invalidate(); }));

        volX = px + 36f * dp; volW = 68f * dp;
        drawSlider(canvas, volX, ty, volW, isMuted ? 0f : volumeVal, alpha);

        float cx = dockX + dockW * 0.5f;
        drawPill(canvas, cx - 64f * dp, ty - 14f * dp, 32f * dp, 28f * dp, "-10", false, false, alpha);
        hitRects.add(new HitRect("b10", cx - 64f * dp, ty - 14f * dp, 32f * dp, 28f * dp, () -> callbacks.onSeekDelta(-10)));

        drawPill(canvas, cx - 20f * dp, ty - 16f * dp, 40f * dp, 32f * dp, isPlaying ? "❚❚" : "▶", true, false, alpha);
        hitRects.add(new HitRect("play", cx - 20f * dp, ty - 16f * dp, 40f * dp, 32f * dp, callbacks::onTogglePlay));

        drawPill(canvas, cx + 32f * dp, ty - 14f * dp, 32f * dp, 28f * dp, "+10", false, false, alpha);
        hitRects.add(new HitRect("f10", cx + 32f * dp, ty - 14f * dp, 32f * dp, 28f * dp, () -> callbacks.onSeekDelta(10)));

        float recX = dockX + dockW - 18f * dp - 30f * dp;
        float gyroX = recX - 54f * dp;
        drawPill(canvas, gyroX, ty - 14f * dp, 48f * dp, 28f * dp, "Gyro", gyroActive, false, alpha);
        hitRects.add(new HitRect("gyro", gyroX, ty - 14f * dp, 48f * dp, 28f * dp, () -> { gyroActive = !gyroActive; callbacks.onToggleGyro(); invalidate(); }));

        drawPill(canvas, recX, ty - 14f * dp, 30f * dp, 28f * dp, "⌖", false, false, alpha);
        hitRects.add(new HitRect("rec", recX, ty - 14f * dp, 30f * dp, 28f * dp, callbacks::onRecenter));
    }

    private void drawPopoverContents(Canvas canvas, float alpha) {
        float px = popX + 14f * dp, pw = popW - 28f * dp, y = popY + 18f * dp;
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(Color.argb(Math.round(alpha * 245), 255, 255, 255));
        paint.setTextSize(12f * dp);
        canvas.drawText("Theatre & Lighting", px, y, paint);
        y += 14f * dp;

        reflX = px; reflW = pw;
        drawLabeledSlider(canvas, "Wall Reflections", Math.round(reflectionVal * 100) + "%", px, y, pw, reflectionVal / 1.5f, alpha);
        hitRects.add(new HitRect("slider:reflection", px, y, pw, 22f * dp, null));
        y += 26f * dp;

        ambX = px; ambW = pw;
        drawLabeledSlider(canvas, "House Lights", Math.round(ambientVal * 100) + "%", px, y, pw, ambientVal, alpha);
        hitRects.add(new HitRect("slider:ambient", px, y, pw, 22f * dp, null));
        y += 26f * dp;

        crvX = px; crvW = pw;
        drawLabeledSlider(canvas, "Screen Curve", Math.round(curveVal * 100) + "%", px, y, pw, curveVal, alpha);
        hitRects.add(new HitRect("slider:curve", px, y, pw, 22f * dp, null));
        y += 26f * dp;

        hgtX = px; hgtW = pw;
        drawLabeledSlider(canvas, "Seat Height", String.format(Locale.US, "%+.1f m", seatHeightVal), px, y, pw, (seatHeightVal + 1.0f) / 2.5f, alpha);
        hitRects.add(new HitRect("slider:height", px, y, pw, 22f * dp, null));
        y += 28f * dp;

        String[][] envs = { { "imax", "IMAX" }, { "forest", "Forest" }, { "lounge", "Lounge" }, { "neon", "Neon" } };
        float ew = (pw - 12f * dp) / 4f, eh = 22f * dp;
        for (int i = 0; i < 4; i++) {
            float ex = px + i * (ew + 4f * dp);
            String k = envs[i][0];
            drawPill(canvas, ex, y, ew, eh, envs[i][1], k.equals(activeEnv), false, alpha);
            hitRects.add(new HitRect("env:" + k, ex, y, ew, eh, () -> { activeEnv = k; callbacks.onEnvironmentChange(k); invalidate(); }));
        }
        y += 28f * dp;

        float aw = (pw - 6f * dp) * 0.5f;
        drawPill(canvas, px, y, aw, eh, "12-Ch HRTF", audioMode == ImaxSpatialAudio.Mode.HRTF, false, alpha);
        hitRects.add(new HitRect("ah", px, y, aw, eh, () -> { audioMode = ImaxSpatialAudio.Mode.HRTF; callbacks.onAudioModeChange(audioMode); invalidate(); }));
        drawPill(canvas, px + aw + 6f * dp, y, aw, eh, "7.1 / Clean", audioMode == ImaxSpatialAudio.Mode.DISCRETE, false, alpha);
        hitRects.add(new HitRect("ad", px + aw + 6f * dp, y, aw, eh, () -> { audioMode = ImaxSpatialAudio.Mode.DISCRETE; callbacks.onAudioModeChange(audioMode); invalidate(); }));
        y += 28f * dp;

        // 6x12 Seat Map
        float cellW = (pw - 11f * 3f * dp) / 12f, cellH = 9f * dp;
        for (int r = 0; r < 6; r++) {
            for (int c = 0; c < 12; c++) {
                float cx = px + c * (cellW + 3f * dp), cy = y + r * (cellH + 3f * dp);
                boolean act = (r == selectedRow && c == selectedCol);
                paint.setColor(Color.argb(Math.round(alpha * (act ? 240 : 48)), 255, 255, 255));
                canvas.drawRoundRect(new RectF(cx, cy, cx + cellW, cy + cellH), 2f * dp, 2f * dp, paint);
                final int rr = r, cc = c;
                hitRects.add(new HitRect("s:" + r + ":" + c, cx, cy, cellW, cellH, () -> { selectedRow = rr; selectedCol = cc; callbacks.onSeatPick(rr, cc); invalidate(); }));
            }
        }
        y += 6 * (cellH + 3f * dp) + 8f * dp;

        // Quick Row
        String[] presets = { "front", "sweet", "balcony" }, labels = { "Front", "Sweet Spot", "Balcony" };
        float sw = pw / 3f;
        for (int i = 0; i < 3; i++) {
            float sx = px + i * sw;
            drawPill(canvas, sx + 2f * dp, y, sw - 4f * dp, 22f * dp, labels[i], i == quickRowIdx, false, alpha);
            final int idx = i; final String p = presets[i];
            hitRects.add(new HitRect("qr:" + p, sx, y, sw, 22f * dp, () -> {
                quickRowIdx = idx; selectedRow = idx == 0 ? 1 : (idx == 1 ? 3 : 5); selectedCol = 5;
                callbacks.onSeatChange(p); invalidate();
            }));
        }
    }

    private void drawLabeledSlider(Canvas canvas, String label, String val, float x, float y, float w, float frac, float alpha) {
        paint.setTextSize(10f * dp);
        paint.setColor(Color.argb(Math.round(alpha * 195), 255, 255, 255));
        paint.setTextAlign(Paint.Align.LEFT); canvas.drawText(label, x, y + 8f * dp, paint);
        paint.setTextAlign(Paint.Align.RIGHT); canvas.drawText(val, x + w, y + 8f * dp, paint);
        drawSlider(canvas, x, y + 16f * dp, w, frac, alpha);
    }

    private void drawSlider(Canvas canvas, float x, float cy, float w, float frac, float alpha) {
        float f = Math.min(Math.max(frac, 0f), 1f);
        paint.setColor(Color.argb(Math.round(alpha * 50), 255, 255, 255));
        canvas.drawRoundRect(new RectF(x, cy - 2f * dp, x + w, cy + 2f * dp), 2f * dp, 2f * dp, paint);
        paint.setColor(Color.argb(Math.round(alpha * 235), 255, 255, 255));
        canvas.drawRoundRect(new RectF(x, cy - 2f * dp, x + Math.max(4f * dp, w * f), cy + 2f * dp), 2f * dp, 2f * dp, paint);
        canvas.drawCircle(x + w * f, cy, 5.5f * dp, paint);
    }

    private void drawPill(Canvas canvas, float x, float y, float w, float h, String text, boolean active, boolean vrStyle, float alpha) {
        if (vrStyle) paint.setColor(Color.argb(Math.round(alpha * (active ? 150 : 75)), 125, 180, 255));
        else if (active) paint.setColor(Color.argb(Math.round(alpha * 235), 255, 255, 255));
        else paint.setColor(Color.argb(Math.round(alpha * 38), 255, 255, 255));
        canvas.drawRoundRect(new RectF(x, y, x + w, y + h), h * 0.5f, h * 0.5f, paint);

        paint.setTextSize(10.5f * dp);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor((active && !vrStyle) ? Color.argb(Math.round(alpha * 255), 12, 14, 20) : Color.argb(Math.round(alpha * 245), 255, 255, 255));
        Paint.FontMetrics fm = paint.getFontMetrics();
        canvas.drawText(text, x + w * 0.5f, y + h * 0.5f - (fm.ascent + fm.descent) * 0.5f, paint);
    }

    private static boolean hit(float px, float py, float x, float y, float w, float h) {
        return px >= x && px <= x + w && py >= y && py <= y + h;
    }
}
