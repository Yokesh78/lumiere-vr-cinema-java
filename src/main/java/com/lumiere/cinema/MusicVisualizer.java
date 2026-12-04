package com.lumiere.cinema;

import com.lumiere.media.AudioMetadataParser;
import org.lwjgl.nanovg.NVGColor;
import org.lwjgl.nanovg.NVGPaint;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import static org.lwjgl.nanovg.NanoVG.*;
import static org.lwjgl.stb.STBImage.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.system.MemoryUtil.*;

/**
 * Apple Music-style centered Album Art + Ambient Blurred Mesh Background (1600x900 FBO)
 * rendered onto the 16:9 cinema screen (driving real-time theatre wall reflections).
 */
public class MusicVisualizer implements AutoCloseable {
    public static final int WIDTH = 1600;
    public static final int HEIGHT = 900;

    private final int fbo;
    private final int textureId;

    private String title = "Now Playing";
    private String artist = "Unknown Artist";
    private String album = "Lossless Audio";

    private int coverNvgImage = 0;
    private byte[] pendingCoverBytes = null;
    private final int[][] palette = {
        { 48, 66, 56 },
        { 78, 72, 108 },
        { 116, 86, 102 }
    };

    public MusicVisualizer() {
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

    public void setTrack(AudioMetadataParser.AudioMeta meta) {
        this.title = meta.title != null ? meta.title : "Now Playing";
        this.artist = meta.artist != null ? meta.artist : "Unknown Artist";
        this.album = meta.album != null ? meta.album : "";
        this.pendingCoverBytes = meta.coverBytes;
        this.palette[0] = new int[] { 45, 58, 72 };
        this.palette[1] = new int[] { 74, 56, 92 };
        this.palette[2] = new int[] { 92, 68, 76 };
    }

    public void update(long nvg, String fontFamily, double nowSec, float subEnergy, int restoreFbo, int restoreW, int restoreH) {
        if (pendingCoverBytes != null) {
            if (coverNvgImage != 0) {
                nvgDeleteImage(nvg, coverNvgImage);
                coverNvgImage = 0;
            }
            ByteBuffer imgBuf = memAlloc(pendingCoverBytes.length);
            imgBuf.put(pendingCoverBytes).flip();
            coverNvgImage = nvgCreateImageMem(nvg, 0, imgBuf);
            extractPalette(imgBuf);
            memFree(imgBuf);
            pendingCoverBytes = null;
        }

        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, WIDTH, HEIGHT);
        glClearColor(0.071f, 0.082f, 0.118f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT);

        nvgBeginFrame(nvg, WIDTH, HEIGHT, 1.0f);
        render(nvg, fontFamily, (float) nowSec, subEnergy);
        nvgEndFrame(nvg);

        glBindFramebuffer(GL_FRAMEBUFFER, restoreFbo);
        glViewport(0, 0, restoreW, restoreH);
    }

    private void extractPalette(ByteBuffer imgMem) {
        imgMem.rewind();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer w = stack.mallocInt(1), h = stack.mallocInt(1), ch = stack.mallocInt(1);
            ByteBuffer pixels = stbi_load_from_memory(imgMem, w, h, ch, 4);
            if (pixels != null) {
                int[][] coords = { { w.get(0) / 4, h.get(0) / 4 }, { w.get(0) * 3 / 4, h.get(0) / 4 }, { w.get(0) / 2, h.get(0) * 3 / 4 } };
                for (int i = 0; i < 3; i++) {
                    int idx = (coords[i][1] * w.get(0) + coords[i][0]) * 4;
                    if (idx + 2 < pixels.capacity()) {
                        palette[i][0] = Math.min(220, Math.round((pixels.get(idx) & 0xFF) * 0.85f + 18));
                        palette[i][1] = Math.min(220, Math.round((pixels.get(idx + 1) & 0xFF) * 0.85f + 18));
                        palette[i][2] = Math.min(220, Math.round((pixels.get(idx + 2) & 0xFF) * 0.85f + 18));
                    }
                }
                stbi_image_free(pixels);
            }
        }
    }

    private void render(long nvg, String fontFamily, float tSec, float subEnergy) {
        float w = WIDTH, h = HEIGHT;
        float t = tSec * 0.35f;

        try (NVGColor c1 = NVGColor.calloc();
             NVGColor c2 = NVGColor.calloc();
             NVGPaint paint = NVGPaint.calloc()) {

            // Drifting ambient color blobs (driven by extracted album palette)
            float[][] blobs = {
                { w * (0.28f + 0.08f * (float) Math.sin(t)), h * 0.38f, w * 0.55f, palette[0][0], palette[0][1], palette[0][2] },
                { w * (0.74f + 0.08f * (float) Math.cos(t * 0.9f)), h * 0.44f, w * 0.52f, palette[1][0], palette[1][1], palette[1][2] },
                { w * 0.5f, h * (0.72f + 0.06f * (float) Math.sin(t * 1.2f)), w * 0.50f, palette[2][0], palette[2][1], palette[2][2] }
            };
            for (float[] b : blobs) {
                nvgRadialGradient(nvg, b[0], b[1], 20f, b[2],
                    rgba(c1, (int) b[3], (int) b[4], (int) b[5], 235),
                    rgba(c2, 14, 16, 22, 0), paint);
                nvgBeginPath(nvg);
                nvgRect(nvg, 0, 0, w, h);
                nvgFillPaint(nvg, paint);
                nvgFill(nvg);
            }

            // Soft dark vignette
            nvgRadialGradient(nvg, w / 2f, h / 2f, h * 0.2f, w * 0.68f,
                rgba(c1, 0, 0, 0, 12),
                rgba(c2, 0, 0, 0, 108), paint);
            nvgBeginPath(nvg);
            nvgRect(nvg, 0, 0, w, h);
            nvgFillPaint(nvg, paint);
            nvgFill(nvg);

            // Centered Square Album Art with sub-bass pulse (0 - 2.5%)
            float pulse = 1.0f + Math.min(subEnergy, 1.0f) * 0.025f;
            float size = Math.round(456f * pulse);
            float x = Math.round((w - size) / 2f);
            float y = Math.round(h * 0.44f - size / 2f);
            float radius = 16f;

            // Shadow
            nvgBoxGradient(nvg, x, y + 18, size, size, radius, 46f,
                rgba(c1, 0, 0, 0, 140), rgba(c2, 0, 0, 0, 0), paint);
            nvgBeginPath(nvg);
            nvgRect(nvg, x - 40, y - 20, size + 80, size + 80);
            nvgFillPaint(nvg, paint);
            nvgFill(nvg);

            if (coverNvgImage != 0) {
                nvgImagePattern(nvg, x, y, size, size, 0f, coverNvgImage, 1.0f, paint);
                nvgBeginPath(nvg);
                nvgRoundedRect(nvg, x, y, size, size, radius);
                nvgFillPaint(nvg, paint);
                nvgFill(nvg);
            } else {
                nvgLinearGradient(nvg, x, y, x + size, y + size,
                    rgba(c1, 42, 51, 71, 255), rgba(c2, 20, 24, 36, 255), paint);
                nvgBeginPath(nvg);
                nvgRoundedRect(nvg, x, y, size, size, radius);
                nvgFillPaint(nvg, paint);
                nvgFill(nvg);

                nvgBeginPath(nvg);
                nvgCircle(nvg, x + size / 2f, y + size / 2f, size * 0.24f);
                nvgStrokeWidth(nvg, 4f);
                nvgStrokeColor(nvg, rgba(c1, 255, 255, 255, 46));
                nvgStroke(nvg);

                nvgBeginPath(nvg);
                nvgCircle(nvg, x + size / 2f, y + size / 2f, size * 0.06f);
                nvgFillColor(nvg, rgba(c1, 255, 255, 255, 166));
                nvgFill(nvg);
            }

            // Specular 1.5px border
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, x, y, size, size, radius);
            nvgStrokeWidth(nvg, 1.5f);
            nvgStrokeColor(nvg, rgba(c1, 255, 255, 255, 42));
            nvgStroke(nvg);

            // Centered Title & Artist — Album
            float textBaseY = y + size + 58f;
            nvgFontFace(nvg, fontFamily);
            nvgTextAlign(nvg, NVG_ALIGN_CENTER | NVG_ALIGN_BASELINE);

            nvgFontSize(nvg, 32f);
            nvgFillColor(nvg, rgba(c1, 255, 255, 255, 245));
            nvgText(nvg, w / 2f, textBaseY, truncate(title, 48));

            nvgFontSize(nvg, 24f);
            nvgFillColor(nvg, rgba(c1, 255, 255, 255, 168));
            String subLine = (album != null && !album.isEmpty()) ? artist + " — " + album : artist;
            nvgText(nvg, w / 2f, textBaseY + 38f, truncate(subLine, 62));
        }
    }

    private static String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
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
