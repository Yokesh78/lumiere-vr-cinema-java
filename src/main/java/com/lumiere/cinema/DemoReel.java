package com.lumiere.cinema;

import org.lwjgl.nanovg.NVGColor;
import org.lwjgl.nanovg.NVGPaint;

import java.nio.ByteBuffer;

import static org.lwjgl.nanovg.NanoVG.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL30.*;

/**
 * Generates a high-contrast 60fps procedural cinematic demo reel (1280x720 FBO)
 * so the theatre, screen, and real-time wall reflections are immediately alive on launch.
 */
public class DemoReel implements AutoCloseable {
    public static final int WIDTH = 1280;
    public static final int HEIGHT = 720;

    private final int fbo;
    private final int textureId;

    public final double duration = 90.0;
    public double currentTime = 0.0;
    public boolean playing = true;

    public DemoReel() {
        fbo = glGenFramebuffers();
        textureId = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, textureId);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, WIDTH, HEIGHT, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textureId, 0);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
    }

    public int getTextureId() {
        return textureId;
    }

    public void update(double dt, long nvg, int restoreFbo, int restoreW, int restoreH) {
        if (playing) {
            currentTime = (currentTime + dt) % duration;
        }

        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, WIDTH, HEIGHT);
        glClearColor(0.012f, 0.016f, 0.039f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT);

        nvgBeginFrame(nvg, WIDTH, HEIGHT, 1.0f);
        renderFrame(nvg, (float) currentTime);
        nvgEndFrame(nvg);

        glBindFramebuffer(GL_FRAMEBUFFER, restoreFbo);
        glViewport(0, 0, restoreW, restoreH);
    }

    private void renderFrame(long nvg, float t) {
        float w = WIDTH, h = HEIGHT;
        float phase = t * 0.45f;

        try (NVGColor c1 = NVGColor.calloc();
             NVGColor c2 = NVGColor.calloc();
             NVGPaint paint = NVGPaint.calloc()) {

            // Left warm nebula
            float leftX = w * (0.28f + 0.14f * (float) Math.sin(phase));
            float leftY = h * (0.48f + 0.12f * (float) Math.cos(phase * 0.8f));
            nvgRadialGradient(nvg, leftX, leftY, 20f, w * 0.46f,
                rgba(c1, 255, 118, 48, 242),
                rgba(c2, 210, 48, 92, 0), paint);
            nvgBeginPath(nvg);
            nvgRect(nvg, 0, 0, w, h);
            nvgFillPaint(nvg, paint);
            nvgFill(nvg);

            // Right cool nebula
            float rightX = w * (0.72f + 0.14f * (float) Math.cos(phase * 0.9f));
            float rightY = h * (0.52f + 0.12f * (float) Math.sin(phase * 1.1f));
            nvgRadialGradient(nvg, rightX, rightY, 20f, w * 0.48f,
                rgba(c1, 56, 189, 248, 235),
                rgba(c2, 59, 130, 246, 0), paint);
            nvgBeginPath(nvg);
            nvgRect(nvg, 0, 0, w, h);
            nvgFillPaint(nvg, paint);
            nvgFill(nvg);

            // Horizon eclipse planet
            float cx = w * 0.5f, cy = h * 0.52f, radius = h * 0.23f;
            nvgLinearGradient(nvg, cx - radius, cy - radius, cx + radius, cy + radius,
                rgba(c1, 15, 23, 42, 255),
                rgba(c2, 2, 3, 7, 255), paint);
            nvgBeginPath(nvg);
            nvgCircle(nvg, cx, cy, radius);
            nvgFillPaint(nvg, paint);
            nvgFill(nvg);

            // Rim light on eclipse
            nvgLinearGradient(nvg, cx - radius, cy, cx + radius, cy,
                rgba(c1, 255, 160, 90, 242),
                rgba(c2, 90, 200, 255, 242), paint);
            nvgBeginPath(nvg);
            nvgCircle(nvg, cx, cy, radius);
            nvgStrokeWidth(nvg, 5.0f);
            nvgStrokePaint(nvg, paint);
            nvgStroke(nvg);

            // Anamorphic lens flare bar
            nvgLinearGradient(nvg, w * 0.15f, cy, w * 0.85f, cy,
                rgba(c1, 255, 160, 100, 0),
                rgba(c2, 255, 255, 255, 110), paint);
            nvgBeginPath(nvg);
            nvgRect(nvg, 0, cy - 3f, w * 0.5f, 6f);
            nvgFillPaint(nvg, paint);
            nvgFill(nvg);

            nvgLinearGradient(nvg, w * 0.5f, cy, w * 0.85f, cy,
                rgba(c1, 255, 255, 255, 110),
                rgba(c2, 80, 180, 255, 0), paint);
            nvgBeginPath(nvg);
            nvgRect(nvg, w * 0.5f, cy - 3f, w * 0.5f, 6f);
            nvgFillPaint(nvg, paint);
            nvgFill(nvg);

            // Vignette
            nvgRadialGradient(nvg, cx, cy, w * 0.22f, w * 0.65f,
                rgba(c1, 0, 0, 0, 0),
                rgba(c2, 0, 0, 0, 108), paint);
            nvgBeginPath(nvg);
            nvgRect(nvg, 0, 0, w, h);
            nvgFillPaint(nvg, paint);
            nvgFill(nvg);
        }
    }

    private static NVGColor rgba(NVGColor c, int r, int g, int b, int a) {
        return c.r(r / 255f).g(g / 255f).b(b / 255f).a(a / 255f);
    }

    @Override
    public void close() {
        glDeleteFramebuffers(fbo);
        glDeleteTextures(textureId);
    }
}
