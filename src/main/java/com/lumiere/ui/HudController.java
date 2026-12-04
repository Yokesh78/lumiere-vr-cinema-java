package com.lumiere.ui;

import com.lumiere.audio.ImaxSpatialAudio;
import com.lumiere.motion.Spring;
import org.lwjgl.nanovg.NVGColor;
import org.lwjgl.nanovg.NVGPaint;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.lwjgl.nanovg.NanoVG.*;

/**
 * Floating Apple visionOS Spatial HUD, spring-damped Theatre & Lighting popover,
 * 1:1 pointer-capture scrubber, 6x12 interactive auditorium seat map, and auto-hide idle behavior.
 */
public class HudController {

    public interface Callbacks {
        void onTogglePlay();
        void onSeekDelta(double deltaSec);
        void onSeekFraction(double frac);
        void onOpenMovie();
        void onToggleVR();
        void onToggleMute();
        void onVolumeChange(float v);
        void onReflectionChange(float v);
        void onAmbientChange(float v);
        void onCurveChange(float v);
        void onEnvironmentChange(String envKey);
        void onAudioModeChange(ImaxSpatialAudio.Mode mode);
        void onSeatHeightChange(float meters);
        void onSeatPick(int row, int col);
        void onSeatChange(String seatPreset);
        void onRecenter();
        void onToggleFullscreen();
    }

    private record HitRect(String id, float x, float y, float w, float h, Runnable onClick) {}

    private final Callbacks callbacks;
    private final List<HitRect> hitRects = new ArrayList<>();

    // Springs
    public boolean popoverOpen = false;
    private final Spring popoverSpring = new Spring(0.0, 1.0, 0.30);
    private final Spring seatSpring = new Spring(1.0, 0.85, 0.32); // 0=front, 1=sweet, 2=balcony
    private final Spring scrubSpring = new Spring(0.0, 1.0, 0.14);
    private final Spring hudOpacitySpring = new Spring(1.0, 1.0, 0.30);

    // State
    public String movieTitle = "Demo Reel — Orbital Dawn";
    public String movieSpecs = "3840 × 2160 · Real-time Wall GI";
    public String resBadge = "4K HDR";
    public boolean isPlaying = true;
    public boolean isMuted = false;
    public boolean vrSupported = false;
    public boolean vrActive = false;
    public boolean dropOverlayVisible = false;

    public float volumeVal = 0.85f;
    public float reflectionVal = 1.0f; // 0..1.5
    public float ambientVal = 0.12f;    // 0..1.0
    public float curveVal = 0.35f;      // 0..1.0
    public float seatHeightVal = 0.0f;  // -1.0..+1.5
    public String activeEnv = "imax";
    public ImaxSpatialAudio.Mode audioMode = ImaxSpatialAudio.Mode.HRTF;
    public int selectedRow = 3; // Row D
    public int selectedCol = 5; // Seat 6
    public int quickRowIdx = 1; // Sweet Spot

    private double currentTime = 0.0;
    private double totalDuration = 90.0;
    private double lastWakeSec = 0.0;

    // Drag states
    private String activeDragId = null;
    private float ptrX = 0f, ptrY = 0f;
    private float dockX, dockY, dockW, dockH;
    private float popX, popY, popW, popH;

    // Slider bounds for active drag
    private float scrubX, scrubW;
    private float volX, volW;
    private float reflX, reflW;
    private float ambX, ambW;
    private float crvX, crvW;
    private float hgtX, hgtW;

    public HudController(Callbacks callbacks) {
        this.callbacks = callbacks;
        this.seatSpring.snap(1.0);
    }

    public static String formatTime(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) return "00:00";
        long s = (long) Math.floor(seconds);
        long hrs = s / 3600;
        long mins = (s % 3600) / 60;
        long secs = s % 60;
        if (hrs > 0) return String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs);
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    public void setPlaying(boolean playing) {
        this.isPlaying = playing;
        if (!playing) wakeHud();
    }

    public void setMovieInfo(String title, String specs, String badge) {
        this.movieTitle = title;
        this.movieSpecs = specs;
        this.resBadge = badge;
    }

    public void setVRStatus(boolean supported, boolean active) {
        this.vrSupported = supported;
        this.vrActive = active;
    }

    public void updateTime(double current, double duration) {
        this.currentTime = current;
        this.totalDuration = duration;
        if (!"scrubber".equals(activeDragId) && duration > 0) {
            double frac = Math.min(Math.max(current / duration, 0.0), 1.0);
            scrubSpring.setTarget(frac);
        }
    }

    public void setPopoverOpen(boolean open) {
        this.popoverOpen = open;
        popoverSpring.setTarget(open ? 1.0 : 0.0);
        wakeHud();
    }

    public void wakeHud() {
        lastWakeSec = System.nanoTime() / 1_000_000_000.0;
        hudOpacitySpring.setTarget(1.0);
    }

    public boolean isPointerOverHud(float mx, float my) {
        if (hudOpacitySpring.getValue() < 0.05) return false;
        if (mx >= dockX && mx <= dockX + dockW && my >= dockY && my <= dockY + dockH) return true;
        if (popoverOpen && mx >= popX && mx <= popX + popW && my >= popY && my <= popY + popH) return true;
        return false;
    }

    public boolean onPointerMove(float mx, float my) {
        this.ptrX = mx;
        this.ptrY = my;
        wakeHud();
        if (activeDragId != null) {
            updateDrag(mx);
            return true;
        }
        return false;
    }

    public boolean onPointerDown(float mx, float my) {
        this.ptrX = mx;
        this.ptrY = my;
        wakeHud();

        // Check sliders first
        if (hit(mx, my, scrubX - 6, dockY + 52, scrubW + 12, 24)) {
            activeDragId = "scrubber";
            updateDrag(mx);
            return true;
        }
        if (hit(mx, my, volX - 6, dockY + 98, volW + 12, 24)) {
            activeDragId = "volume";
            updateDrag(mx);
            return true;
        }

        // Check buttons
        for (int i = hitRects.size() - 1; i >= 0; i--) {
            HitRect hr = hitRects.get(i);
            if (hit(mx, my, hr.x, hr.y, hr.w, hr.h)) {
                if (hr.id.startsWith("slider:")) {
                    activeDragId = hr.id.substring(7);
                    updateDrag(mx);
                } else if (hr.onClick != null) {
                    hr.onClick.run();
                }
                return true;
            }
        }

        if (popoverOpen && !hit(mx, my, popX, popY, popW, popH)) {
            setPopoverOpen(false);
            return true;
        }
        return isPointerOverHud(mx, my);
    }

    public void onPointerUp() {
        activeDragId = null;
    }

    private void updateDrag(float mx) {
        switch (activeDragId) {
            case "scrubber" -> {
                float frac = Math.min(Math.max((mx - scrubX) / Math.max(scrubW, 1f), 0f), 1f);
                scrubSpring.snap(frac);
                callbacks.onSeekFraction(frac);
            }
            case "volume" -> {
                float v = Math.min(Math.max((mx - volX) / Math.max(volW, 1f), 0f), 1f);
                volumeVal = v;
                isMuted = (v == 0f);
                callbacks.onVolumeChange(v);
            }
            case "reflection" -> {
                float f = Math.min(Math.max((mx - reflX) / Math.max(reflW, 1f), 0f), 1f);
                reflectionVal = f * 1.5f;
                callbacks.onReflectionChange(reflectionVal);
            }
            case "ambient" -> {
                float f = Math.min(Math.max((mx - ambX) / Math.max(ambW, 1f), 0f), 1f);
                ambientVal = f;
                callbacks.onAmbientChange(ambientVal);
            }
            case "curve" -> {
                float f = Math.min(Math.max((mx - crvX) / Math.max(crvW, 1f), 0f), 1f);
                curveVal = f;
                callbacks.onCurveChange(curveVal);
            }
            case "height" -> {
                float f = Math.min(Math.max((mx - hgtX) / Math.max(hgtW, 1f), 0f), 1f);
                seatHeightVal = -1.0f + f * 2.5f;
                callbacks.onSeatHeightChange(seatHeightVal);
            }
        }
    }

    public void step(double dt) {
        double nowSec = System.nanoTime() / 1_000_000_000.0;
        if (isPlaying && !popoverOpen && activeDragId == null && (nowSec - lastWakeSec) > 3.5) {
            hudOpacitySpring.setTarget(0.0);
        }
        popoverSpring.step(dt);
        seatSpring.step(dt);
        if (!"scrubber".equals(activeDragId)) scrubSpring.step(dt);
        hudOpacitySpring.step(dt);
    }

    public void render(int winW, int winH, long nvg, String fontFamily, LiquidGlassRenderer glass) {
        hitRects.clear();
        float hudAlpha = hudOpacitySpring.getValueF();
        float popP = popoverSpring.getValueF();

        // Layout coordinates
        dockW = Math.min(740f, winW - 40f);
        dockH = 148f;
        dockX = (winW - dockW) * 0.5f;
        dockY = winH - 28f - dockH;

        popW = 360f;
        popH = 540f;
        popX = dockX + dockW - popW;
        float popScale = 0.94f + 0.06f * popP;
        float popTy = (1f - popP) * 8f;
        popY = dockY - 14f - popH + popTy;

        // 1. Glass Backdrops (OpenGL Shader)
        if (hudAlpha > 0.01f) {
            float dPtrX = (ptrX - dockX) / dockW;
            float dPtrY = (ptrY - dockY) / dockH;
            glass.drawGlassPanel(dockX, dockY, dockW, dockH, 30f, hudAlpha, dPtrX, dPtrY);

            if (popP > 0.01f) {
                float sw = popW * popScale, sh = popH * popScale;
                float sx = popX + (popW - sw) * 0.5f;
                float sy = popY + (popH - sh) * 0.5f;
                glass.drawGlassPanel(sx, sy, sw, sh, 26f, hudAlpha * popP, (ptrX - sx) / sw, (ptrY - sy) / sh);
            }
        }

        if (dropOverlayVisible) {
            float dw = 460f, dh = 120f;
            float dx = (winW - dw) * 0.5f, dy = (winH - dh) * 0.5f;
            glass.drawGlassPanel(dx, dy, dw, dh, 28f, 1.0f, 0.5f, 0.5f);
        }

        // 2. NanoVG Crisp Text, Icons, Sliders, Seat Map
        nvgBeginFrame(nvg, winW, winH, 1.0f);
        nvgFontFace(nvg, fontFamily);

        if (hudAlpha > 0.01f) {
            nvgGlobalAlpha(nvg, hudAlpha);
            drawTopBrandBar(nvg);
            drawControlDock(nvg);
            if (popP > 0.02f) {
                nvgGlobalAlpha(nvg, hudAlpha * popP);
                drawPopover(nvg);
            }
        }

        if (dropOverlayVisible) {
            nvgGlobalAlpha(nvg, 1.0f);
            drawDropOverlay(winW, winH, nvg);
        }

        nvgEndFrame(nvg);
    }

    private void drawTopBrandBar(long nvg) {
        try (NVGColor c = NVGColor.calloc()) {
            float bx = 16f, by = 8f, bw = 158f, bh = 28f;
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, bx, by, bw, bh, 14f);
            nvgFillColor(nvg, rgba(c, 20, 22, 28, 128));
            nvgFill(nvg);
            nvgStrokeWidth(nvg, 1f);
            nvgStrokeColor(nvg, rgba(c, 255, 255, 255, 32));
            nvgStroke(nvg);

            nvgBeginPath(nvg);
            nvgCircle(nvg, bx + 15f, by + 14f, 3.5f);
            nvgFillColor(nvg, rgba(c, 245, 247, 250, 255));
            nvgFill(nvg);

            nvgTextAlign(nvg, NVG_ALIGN_LEFT | NVG_ALIGN_MIDDLE);
            nvgFontSize(nvg, 13f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 245));
            nvgText(nvg, bx + 26f, by + 14.5f, "Lumière");

            nvgFontSize(nvg, 11f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 173));
            nvgText(nvg, bx + 84f, by + 14.5f, "|  " + resBadge);
        }
    }

    private void drawControlDock(long nvg) {
        try (NVGColor c = NVGColor.calloc()) {
            float padX = 24f;

            // Top row: Movie Title & Specs + Action Buttons
            nvgTextAlign(nvg, NVG_ALIGN_LEFT | NVG_ALIGN_BASELINE);
            nvgFontSize(nvg, 16f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 245));
            nvgText(nvg, dockX + padX, dockY + 30f, truncate(movieTitle, 40));

            nvgFontSize(nvg, 12f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 173));
            nvgText(nvg, dockX + padX, dockY + 48f, truncate(movieSpecs, 56));

            // Action Buttons (Right aligned)
            float vrW = 94f, envW = 34f, openW = 104f, btnH = 32f, btnY = dockY + 18f;
            float vrX = dockX + dockW - padX - vrW;
            float envX = vrX - 8f - envW;
            float openX = envX - 8f - openW;

            drawButtonPill(nvg, openX, btnY, openW, btnH, "Open Media", false, false);
            hitRects.add(new HitRect("open", openX, btnY, openW, btnH, callbacks::onOpenMovie));

            drawButtonPill(nvg, envX, btnY, envW, btnH, "⚙", popoverOpen, false);
            hitRects.add(new HitRect("env", envX, btnY, envW, btnH, () -> setPopoverOpen(!popoverOpen)));

            String vrLabel = vrActive ? "Exit VR" : (vrSupported ? "Enter VR" : "VR Ready");
            drawButtonPill(nvg, vrX, btnY, vrW, btnH, vrLabel, vrActive, true);
            hitRects.add(new HitRect("vr", vrX, btnY, vrW, btnH, callbacks::onToggleVR));

            // Scrubber Row
            float scrubY = dockY + 72f;
            nvgFontSize(nvg, 12f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 190));
            nvgTextAlign(nvg, NVG_ALIGN_LEFT | NVG_ALIGN_MIDDLE);
            nvgText(nvg, dockX + padX, scrubY, formatTime(currentTime));

            nvgTextAlign(nvg, NVG_ALIGN_RIGHT | NVG_ALIGN_MIDDLE);
            nvgText(nvg, dockX + dockW - padX, scrubY, formatTime(totalDuration));

            scrubX = dockX + padX + 52f;
            scrubW = dockW - (padX + 52f) * 2f;
            float frac = scrubSpring.getValueF();

            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, scrubX, scrubY - 2.5f, scrubW, 5f, 2.5f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 50));
            nvgFill(nvg);

            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, scrubX, scrubY - 2.5f, Math.max(4f, scrubW * frac), 5f, 2.5f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 240));
            nvgFill(nvg);

            nvgBeginPath(nvg);
            nvgCircle(nvg, scrubX + scrubW * frac, scrubY, 7f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 255));
            nvgFill(nvg);

            // Transport Row
            float trY = dockY + 112f;
            // Mute + Volume
            drawButtonPill(nvg, dockX + padX, trY - 16f, 32f, 32f, isMuted ? "🔇" : "🔊", false, false);
            hitRects.add(new HitRect("mute", dockX + padX, trY - 16f, 32f, 32f, () -> {
                isMuted = !isMuted;
                callbacks.onToggleMute();
            }));

            volX = dockX + padX + 42f;
            volW = 86f;
            drawSliderTrack(nvg, volX, trY, volW, isMuted ? 0f : volumeVal);

            // Center transport (-10s, Play/Pause, +10s)
            float cx = dockX + dockW * 0.5f;
            drawButtonPill(nvg, cx - 72f, trY - 17f, 36f, 34f, "-10", false, false);
            hitRects.add(new HitRect("back10", cx - 72f, trY - 17f, 36f, 34f, () -> callbacks.onSeekDelta(-10)));

            drawButtonPill(nvg, cx - 22f, trY - 20f, 44f, 40f, isPlaying ? "❚❚" : "▶", true, false);
            hitRects.add(new HitRect("play", cx - 22f, trY - 20f, 44f, 40f, callbacks::onTogglePlay));

            drawButtonPill(nvg, cx + 36f, trY - 17f, 36f, 34f, "+10", false, false);
            hitRects.add(new HitRect("fwd10", cx + 36f, trY - 17f, 36f, 34f, () -> callbacks.onSeekDelta(10)));

            // Right: Recenter & Fullscreen
            float fsX = dockX + dockW - padX - 32f;
            float recX = fsX - 40f;
            drawButtonPill(nvg, recX, trY - 16f, 32f, 32f, "⌖", false, false);
            hitRects.add(new HitRect("recenter", recX, trY - 16f, 32f, 32f, callbacks::onRecenter));

            drawButtonPill(nvg, fsX, trY - 16f, 32f, 32f, "⛶", false, false);
            hitRects.add(new HitRect("fullscreen", fsX, trY - 16f, 32f, 32f, callbacks::onToggleFullscreen));
        }
    }

    private void drawPopover(long nvg) {
        try (NVGColor c = NVGColor.calloc()) {
            float px = popX + 18f, pw = popW - 36f;
            float y = popY + 26f;

            nvgTextAlign(nvg, NVG_ALIGN_LEFT | NVG_ALIGN_BASELINE);
            nvgFontSize(nvg, 14f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 245));
            nvgText(nvg, px, y, "Theatre & Lighting");
            y += 22f;

            // Sliders: Wall Reflections, House Lights, Screen Curve
            reflX = px; reflW = pw;
            drawLabeledSlider(nvg, "Wall Reflections", Math.round(reflectionVal * 100) + "%", px, y, pw, reflectionVal / 1.5f);
            hitRects.add(new HitRect("slider:reflection", px - 4, y + 10, pw + 8, 22, null));
            y += 42f;

            ambX = px; ambW = pw;
            drawLabeledSlider(nvg, "House Lights", Math.round(ambientVal * 100) + "%", px, y, pw, ambientVal);
            hitRects.add(new HitRect("slider:ambient", px - 4, y + 10, pw + 8, 22, null));
            y += 42f;

            crvX = px; crvW = pw;
            drawLabeledSlider(nvg, "Screen Curve", Math.round(curveVal * 100) + "%", px, y, pw, curveVal);
            hitRects.add(new HitRect("slider:curve", px - 4, y + 10, pw + 8, 22, null));
            y += 46f;

            // Environment 2x2 Grid
            nvgFontSize(nvg, 11.5f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 175));
            nvgText(nvg, px, y, "Environment");
            y += 8f;
            String[][] envs = {
                { "imax", "IMAX Theatre" }, { "forest", "Forest Campfire" },
                { "lounge", "VIP Lounge" }, { "neon", "Neon Wave" }
            };
            float ew = (pw - 8f) * 0.5f, eh = 28f;
            for (int i = 0; i < 4; i++) {
                float ex = px + (i % 2) * (ew + 8f);
                float ey = y + (i / 2) * (eh + 6f);
                String key = envs[i][0];
                drawButtonPill(nvg, ex, ey, ew, eh, envs[i][1], key.equals(activeEnv), false);
                hitRects.add(new HitRect("env:" + key, ex, ey, ew, eh, () -> {
                    activeEnv = key;
                    callbacks.onEnvironmentChange(key);
                }));
            }
            y += 76f;

            // Seat Height Slider
            hgtX = px; hgtW = pw;
            String sign = seatHeightVal > 0.04f ? "+" : "";
            drawLabeledSlider(nvg, "Seat Height", String.format(Locale.US, "%s%.1f m", sign, seatHeightVal), px, y, pw, (seatHeightVal + 1.0f) / 2.5f);
            hitRects.add(new HitRect("slider:height", px - 4, y + 10, pw + 8, 22, null));
            y += 44f;

            // Audio Engine
            nvgFontSize(nvg, 11.5f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 175));
            nvgText(nvg, px, y, "Audio Engine");
            y += 8f;
            drawButtonPill(nvg, px, y, ew, eh, "IMAX 12-Ch HRTF", audioMode == ImaxSpatialAudio.Mode.HRTF, false);
            hitRects.add(new HitRect("audio:hrtf", px, y, ew, eh, () -> {
                audioMode = ImaxSpatialAudio.Mode.HRTF;
                callbacks.onAudioModeChange(audioMode);
            }));
            drawButtonPill(nvg, px + ew + 8f, y, ew, eh, "7.1 / Atmos Clean", audioMode == ImaxSpatialAudio.Mode.DISCRETE, false);
            hitRects.add(new HitRect("audio:discrete", px + ew + 8f, y, ew, eh, () -> {
                audioMode = ImaxSpatialAudio.Mode.DISCRETE;
                callbacks.onAudioModeChange(audioMode);
            }));
            y += 44f;

            // 6x12 Interactive Seat Map
            String[] rowNames = { "A", "B", "C", "D", "E", "F" };
            nvgFontSize(nvg, 11.5f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 175));
            nvgTextAlign(nvg, NVG_ALIGN_LEFT | NVG_ALIGN_BASELINE);
            nvgText(nvg, px, y, "Choose Seat");
            nvgTextAlign(nvg, NVG_ALIGN_RIGHT | NVG_ALIGN_BASELINE);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 230));
            nvgText(nvg, px + pw, y, "Row " + rowNames[selectedRow] + " · Seat " + (selectedCol + 1));
            y += 8f;

            // Screen bar
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, px + 40f, y, pw - 80f, 4f, 2f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 140));
            nvgFill(nvg);
            y += 10f;

            float cellW = (pw - 11f * 4f) / 12f;
            float cellH = 12f;
            for (int r = 0; r < 6; r++) {
                for (int col = 0; col < 12; col++) {
                    float cx = px + col * (cellW + 4f);
                    float cy = y + r * (cellH + 4f);
                    boolean active = (r == selectedRow && col == selectedCol);
                    nvgBeginPath(nvg);
                    nvgRoundedRect(nvg, cx, cy, cellW, cellH, 3f);
                    nvgFillColor(nvg, active ? rgba(c, 255, 255, 255, 240) : rgba(c, 255, 255, 255, 42));
                    nvgFill(nvg);
                    final int rr = r, cc = col;
                    hitRects.add(new HitRect("seat:" + r + ":" + col, cx, cy, cellW, cellH, () -> {
                        selectedRow = rr;
                        selectedCol = cc;
                        callbacks.onSeatPick(rr, cc);
                    }));
                }
            }
            y += 6 * (cellH + 4f) + 12f;

            // Quick Row Segmented Control
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, px, y, pw, 28f, 14f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 26));
            nvgFill(nvg);

            float segW = pw / 3f;
            float thumbX = px + seatSpring.getValueF() * segW;
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, thumbX + 2f, y + 2f, segW - 4f, 24f, 12f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 64));
            nvgFill(nvg);

            String[] presets = { "front", "sweet", "balcony" };
            String[] labels = { "Front", "Sweet Spot", "Balcony" };
            nvgTextAlign(nvg, NVG_ALIGN_CENTER | NVG_ALIGN_MIDDLE);
            nvgFontSize(nvg, 11.5f);
            for (int i = 0; i < 3; i++) {
                float sx = px + i * segW;
                nvgFillColor(nvg, rgba(c, 255, 255, 255, i == quickRowIdx ? 255 : 180));
                nvgText(nvg, sx + segW * 0.5f, y + 14f, labels[i]);
                final int idx = i;
                final String p = presets[i];
                hitRects.add(new HitRect("qrow:" + p, sx, y, segW, 28f, () -> {
                    quickRowIdx = idx;
                    seatSpring.setTarget(idx);
                    selectedRow = idx == 0 ? 1 : (idx == 1 ? 3 : 5);
                    selectedCol = 5;
                    callbacks.onSeatChange(p);
                }));
            }
        }
    }

    private void drawLabeledSlider(long nvg, String label, String val, float x, float y, float w, float frac) {
        try (NVGColor c = NVGColor.calloc()) {
            nvgFontSize(nvg, 11.5f);
            nvgTextAlign(nvg, NVG_ALIGN_LEFT | NVG_ALIGN_BASELINE);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 190));
            nvgText(nvg, x, y, label);

            nvgTextAlign(nvg, NVG_ALIGN_RIGHT | NVG_ALIGN_BASELINE);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 240));
            nvgText(nvg, x + w, y, val);

            drawSliderTrack(nvg, x, y + 14f, w, frac);
        }
    }

    private void drawSliderTrack(long nvg, float x, float cy, float w, float frac) {
        try (NVGColor c = NVGColor.calloc()) {
            float f = Math.min(Math.max(frac, 0f), 1f);
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, x, cy - 2f, w, 4f, 2f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 45));
            nvgFill(nvg);

            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, x, cy - 2f, Math.max(4f, w * f), 4f, 2f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 225));
            nvgFill(nvg);

            nvgBeginPath(nvg);
            nvgCircle(nvg, x + w * f, cy, 6.5f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 255));
            nvgFill(nvg);
        }
    }

    private void drawButtonPill(long nvg, float x, float y, float w, float h, String label, boolean active, boolean vrStyle) {
        try (NVGColor c = NVGColor.calloc()) {
            boolean hover = hit(ptrX, ptrY, x, y, w, h);
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, x, y, w, h, h * 0.5f);
            if (vrStyle) {
                nvgFillColor(nvg, rgba(c, 125, 180, 255, active ? 110 : (hover ? 80 : 58)));
            } else if (active) {
                nvgFillColor(nvg, rgba(c, 255, 255, 255, 235));
            } else {
                nvgFillColor(nvg, rgba(c, 255, 255, 255, hover ? 56 : 30));
            }
            nvgFill(nvg);

            nvgStrokeWidth(nvg, 1f);
            nvgStrokeColor(nvg, vrStyle ? rgba(c, 160, 205, 255, 112) : rgba(c, 255, 255, 255, 45));
            nvgStroke(nvg);

            nvgFontSize(nvg, 12f);
            nvgTextAlign(nvg, NVG_ALIGN_CENTER | NVG_ALIGN_MIDDLE);
            nvgFillColor(nvg, (active && !vrStyle) ? rgba(c, 12, 14, 20, 255) : rgba(c, 255, 255, 255, 245));
            nvgText(nvg, x + w * 0.5f, y + h * 0.5f, label);
        }
    }

    private void drawDropOverlay(int winW, int winH, long nvg) {
        try (NVGColor c = NVGColor.calloc()) {
            nvgTextAlign(nvg, NVG_ALIGN_CENTER | NVG_ALIGN_MIDDLE);
            nvgFontSize(nvg, 18f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 245));
            nvgText(nvg, winW * 0.5f, winH * 0.5f - 14f, "Drop movie or music to play in VR Cinema");
            nvgFontSize(nvg, 12.5f);
            nvgFillColor(nvg, rgba(c, 255, 255, 255, 175));
            nvgText(nvg, winW * 0.5f, winH * 0.5f + 16f, "Supports 4K MP4, MKV, WebM, MOV · FLAC, WAV, MP3, M4A, OGG");
        }
    }

    private static boolean hit(float px, float py, float x, float y, float w, float h) {
        return px >= x && px <= x + w && py >= y && py <= y + h;
    }

    private static String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }

    private static NVGColor rgba(NVGColor c, int r, int g, int b, int a) {
        return c.r(r / 255f).g(g / 255f).b(b / 255f).a(a / 255f);
    }
}
