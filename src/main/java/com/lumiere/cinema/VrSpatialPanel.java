package com.lumiere.cinema;

import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.lwjgl.nanovg.NVGColor;
import org.lwjgl.nanovg.NVGPaint;

import java.nio.ByteBuffer;
import java.util.List;

import static org.lwjgl.nanovg.NanoVG.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL30.*;

/**
 * 3D Floating Apple visionOS Spatial Glass Panel for OpenXR VR headsets.
 * Interactive via VR controller raycasting + trigger press.
 */
public class VrSpatialPanel implements AutoCloseable {
    public static final int WIDTH = 1024;
    public static final int HEIGHT = 360;

    private static final float PANEL_W = 1.36f;
    private static final float PANEL_H = 0.48f;

    public interface Callbacks {
        void onTogglePlay();
        void onSeekDelta(double deltaSec);
        void onSeekFraction(double frac);
        void onExitVR();
    }

    private record ButtonBox(String id, float x, float y, float w, float h) {}

    private static final List<ButtonBox> BUTTONS = List.of(
        new ButtonBox("back10",   0.34f, 0.28f, 0.09f, 0.22f),
        new ButtonBox("play",     0.45f, 0.25f, 0.10f, 0.28f),
        new ButtonBox("fwd10",    0.57f, 0.28f, 0.09f, 0.22f),
        new ButtonBox("scrubber", 0.08f, 0.56f, 0.84f, 0.14f),
        new ButtonBox("exitvr",   0.80f, 0.28f, 0.14f, 0.22f)
    );

    private static final String PANEL_VS = """
        #version 330 core
        layout(location = 0) in vec3 aPos;
        layout(location = 1) in vec3 aNormal;
        layout(location = 2) in vec2 aUv;
        uniform mat4 uViewProj;
        uniform mat4 uModel;
        out vec2 vUv;
        void main() {
            vUv = aUv;
            gl_Position = uViewProj * uModel * vec4(aPos, 1.0);
        }
        """;

    private static final String PANEL_FS = """
        #version 330 core
        in vec2 vUv;
        uniform sampler2D uTex;
        out vec4 fragColor;
        void main() {
            vec4 c = texture(uTex, vec2(vUv.x, 1.0 - vUv.y));
            fragColor = vec4(c.rgb, c.a * 0.96);
        }
        """;

    private final Callbacks callbacks;
    private final int fbo;
    private final int textureId;
    private final CinemaScene3D.Mesh mesh;
    private final ShaderProgram shader = new ShaderProgram(PANEL_VS, PANEL_FS);

    public boolean visible = true;
    private boolean inVR = false;
    private boolean dirty = true;
    private String hoverId = null;

    public String title = "Demo Reel — Orbital Dawn";
    public boolean playing = true;
    public float progress = 0f;
    public String timeText = "00:00 / 01:30";

    public VrSpatialPanel(Callbacks callbacks) {
        this.callbacks = callbacks;
        this.mesh = CinemaScene3D.createCurvedScreen(PANEL_W, PANEL_H, 1.0f, 0.08f * (PANEL_W * 0.5f) * (PANEL_W * 0.5f));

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

    public void setInVR(boolean inVR) {
        this.inVR = inVR;
        if (inVR) this.dirty = true;
    }

    public void toggleVisibility() {
        this.visible = !this.visible;
        if (this.visible) this.dirty = true;
    }

    public boolean isShowing() {
        return inVR && visible;
    }

    public void updateState(String title, boolean playing, float progress, String timeText) {
        this.title = title;
        this.playing = playing;
        this.progress = progress;
        this.timeText = timeText;
        this.dirty = true;
    }

    public Matrix4f getWorldMatrix(Matrix4f rigModel) {
        return new Matrix4f(rigModel)
            .translate(0f, -0.32f, -1.55f)
            .rotateX(-0.24f);
    }

    public boolean handleRaycast(Vector3f rayOriginWorld, Vector3f rayDirWorld, Matrix4f rigModel, boolean triggerDown) {
        if (!isShowing()) return false;
        Matrix4f inv = getWorldMatrix(rigModel).invert();
        Vector3f o = inv.transformPosition(new Vector3f(rayOriginWorld));
        Vector3f d = inv.transformDirection(new Vector3f(rayDirWorld)).normalize();

        if (Math.abs(d.z) < 1e-5f) return false;
        float t = -o.z / d.z;
        if (t <= 0f || t > 10f) {
            if (hoverId != null) { hoverId = null; dirty = true; }
            return false;
        }
        Vector3f hit = new Vector3f(o).fma(t, d);
        float u = hit.x / PANEL_W + 0.5f;
        float v = hit.y / PANEL_H + 0.5f;
        if (u < 0f || u > 1f || v < 0f || v > 1f) {
            if (hoverId != null) { hoverId = null; dirty = true; }
            return false;
        }

        ButtonBox found = null;
        for (ButtonBox b : BUTTONS) {
            if (u >= b.x && u <= b.x + b.w && v >= b.y && v <= b.y + b.h) {
                found = b;
                break;
            }
        }
        String nextHover = found != null ? found.id : null;
        if ((nextHover == null && hoverId != null) || (nextHover != null && !nextHover.equals(hoverId))) {
            hoverId = nextHover;
            dirty = true;
        }

        if (triggerDown && found != null) {
            switch (found.id) {
                case "play" -> callbacks.onTogglePlay();
                case "back10" -> callbacks.onSeekDelta(-10);
                case "fwd10" -> callbacks.onSeekDelta(10);
                case "exitvr" -> callbacks.onExitVR();
                case "scrubber" -> {
                    float frac = Math.min(Math.max((u - found.x) / found.w, 0f), 1f);
                    callbacks.onSeekFraction(frac);
                }
            }
        }
        return true;
    }

    public void renderIfNeeded(long nvg, String fontFamily, int restoreFbo, int restoreW, int restoreH) {
        if (!dirty || !isShowing()) return;
        dirty = false;

        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, WIDTH, HEIGHT);
        glClearColor(0f, 0f, 0f, 0f);
        glClear(GL_COLOR_BUFFER_BIT);

        nvgBeginFrame(nvg, WIDTH, HEIGHT, 1.0f);
        drawCard(nvg, fontFamily);
        nvgEndFrame(nvg);

        glBindFramebuffer(GL_FRAMEBUFFER, restoreFbo);
        glViewport(0, 0, restoreW, restoreH);
    }

    public void draw3D(Matrix4f viewProj, Matrix4f rigModel) {
        if (!isShowing()) return;
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glDepthMask(false);
        shader.use();
        shader.setMat4("uViewProj", viewProj);
        shader.setMat4("uModel", getWorldMatrix(rigModel));
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, textureId);
        shader.setInt("uTex", 0);
        mesh.draw();
        glDepthMask(true);
        glDisable(GL_BLEND);
    }

    private void drawCard(long nvg, String fontFamily) {
        float w = WIDTH, h = HEIGHT;
        try (NVGColor c1 = NVGColor.calloc();
             NVGColor c2 = NVGColor.calloc();
             NVGPaint paint = NVGPaint.calloc()) {

            nvgLinearGradient(nvg, 0, 12, 0, h - 12,
                rgba(c1, 42, 46, 58, 220), rgba(c2, 22, 24, 32, 230), paint);
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, 12, 12, w - 24, h - 24, 52);
            nvgFillPaint(nvg, paint);
            nvgFill(nvg);

            nvgStrokeWidth(nvg, 3f);
            nvgStrokeColor(nvg, rgba(c1, 255, 255, 255, 72));
            nvgStroke(nvg);

            nvgFontFace(nvg, fontFamily);
            nvgFontSize(nvg, 28f);
            nvgTextAlign(nvg, NVG_ALIGN_LEFT | NVG_ALIGN_BASELINE);
            nvgFillColor(nvg, rgba(c1, 255, 255, 255, 242));
            nvgText(nvg, 68, 76, title.length() > 42 ? title.substring(0, 42) : title);

            nvgFontSize(nvg, 24f);
            nvgTextAlign(nvg, NVG_ALIGN_RIGHT | NVG_ALIGN_BASELINE);
            nvgFillColor(nvg, rgba(c1, 255, 255, 255, 166));
            nvgText(nvg, w - 68, 76, timeText);

            // Scrubber
            float barX = 82, barW = w - 164, barY = 132;
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, barX, barY, barW, 12, 6);
            nvgFillColor(nvg, rgba(c1, 255, 255, 255, 51));
            nvgFill(nvg);

            float fillW = Math.max(12f, barW * progress);
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, barX, barY, fillW, 12, 6);
            nvgFillColor(nvg, rgba(c1, 255, 255, 255, 255));
            nvgFill(nvg);

            drawPill(nvg, fontFamily, 348, 200, 92, 72, "back10".equals(hoverId), "-10s", false);
            drawPill(nvg, fontFamily, 462, 192, 100, 88, "play".equals(hoverId), playing ? "Pause" : "Play", true);
            drawPill(nvg, fontFamily, 584, 200, 92, 72, "fwd10".equals(hoverId), "+10s", false);
            drawPill(nvg, fontFamily, 816, 200, 140, 72, "exitvr".equals(hoverId), "Exit VR", false);
        }
    }

    private void drawPill(long nvg, String fontFamily, float x, float y, float w, float h, boolean hovered, String label, boolean primary) {
        try (NVGColor c = NVGColor.calloc()) {
            nvgBeginPath(nvg);
            nvgRoundedRect(nvg, x, y, w, h, h / 2f);
            if (primary) {
                nvgFillColor(nvg, rgba(c, 255, 255, 255, hovered ? 255 : 235));
            } else {
                nvgFillColor(nvg, rgba(c, 255, 255, 255, hovered ? 66 : 31));
            }
            nvgFill(nvg);

            nvgFontFace(nvg, fontFamily);
            nvgFontSize(nvg, 22f);
            nvgTextAlign(nvg, NVG_ALIGN_CENTER | NVG_ALIGN_MIDDLE);
            nvgFillColor(nvg, primary ? rgba(c, 9, 11, 16, 255) : rgba(c, 255, 255, 255, 255));
            nvgText(nvg, x + w / 2f, y + h / 2f, label);
        }
    }

    private static NVGColor rgba(NVGColor c, int r, int g, int b, int a) {
        return c.r(r / 255f).g(g / 255f).b(b / 255f).a(a / 255f);
    }

    @Override
    public void close() {
        glDeleteFramebuffers(fbo);
        glDeleteTextures(textureId);
        mesh.close();
        shader.close();
    }
}
