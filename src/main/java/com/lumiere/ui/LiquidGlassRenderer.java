package com.lumiere.ui;

import com.lumiere.cinema.ShaderProgram;
import org.joml.Vector3f;

import java.nio.ByteBuffer;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.glEnableVertexAttribArray;
import static org.lwjgl.opengl.GL20.glVertexAttribPointer;
import static org.lwjgl.opengl.GL30.*;

/**
 * Hardware-accelerated Apple Liquid Glass material renderer:
 * Captures the 3D scene behind UI panels, applies separable Gaussian blur,
 * RGB chromatic dispersion, saturate(210%), adaptive movie luminance tint,
 * pointer-tracking radial sheen, and prismatic edge bevels.
 */
public class LiquidGlassRenderer implements AutoCloseable {

    private static final String VS = """
        #version 330 core
        layout(location = 0) in vec2 aPos;
        layout(location = 1) in vec2 aUv;
        out vec2 vUv;
        void main() {
            vUv = aUv;
            gl_Position = vec4(aPos, 0.0, 1.0);
        }
        """;

    private static final String BLUR_FS = """
        #version 330 core
        uniform sampler2D tSrc;
        uniform vec2 uDir;
        uniform vec2 uRes;
        in vec2 vUv;
        out vec4 fragColor;
        void main() {
            vec2 texel = uDir / uRes;
            vec3 col = texture(tSrc, vUv).rgb * 0.227027;
            col += texture(tSrc, vUv + texel * 1.384615).rgb * 0.316216;
            col += texture(tSrc, vUv - texel * 1.384615).rgb * 0.316216;
            col += texture(tSrc, vUv + texel * 3.230769).rgb * 0.070270;
            col += texture(tSrc, vUv - texel * 3.230769).rgb * 0.070270;
            fragColor = vec4(col, 1.0);
        }
        """;

    private static final String GLASS_FS = """
        #version 330 core
        uniform sampler2D tBlurred;
        uniform vec2 uViewport;
        uniform vec4 uRect;      // x, y (top-left), w, h in pixels
        uniform float uRadius;
        uniform float uOpacity;
        uniform vec2 uPtr;       // pointer pos in panel UV [0..1]
        uniform vec3 uAdaptiveTint;
        uniform float uTintAlpha;
        uniform float uRimAlpha;
        uniform float uBgAlpha;

        in vec2 vUv;
        out vec4 fragColor;

        float sdRoundBox(vec2 p, vec2 b, float r) {
            vec2 q = abs(p) - b + r;
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
        }

        void main() {
            vec2 fragPx = vec2(gl_FragCoord.x, uViewport.y - gl_FragCoord.y);
            vec2 center = uRect.xy + uRect.zw * 0.5;
            vec2 halfSize = uRect.zw * 0.5;
            vec2 local = fragPx - center;

            float d = sdRoundBox(local, halfSize, uRadius);
            if (d > 1.5) discard;
            float aa = 1.0 - smoothstep(-1.0, 1.0, d);

            vec2 screenUv = gl_FragCoord.xy / uViewport;
            // Optical lens wave + chromatic aberration RGB split
            vec2 panelUv = (fragPx - uRect.xy) / uRect.zw;
            vec2 lensOffset = (panelUv - 0.5) * 0.0045;
            float r = texture(tBlurred, clamp(screenUv + lensOffset * 1.35, 0.0, 1.0)).r;
            float g = texture(tBlurred, clamp(screenUv + lensOffset * 1.00, 0.0, 1.0)).g;
            float b = texture(tBlurred, clamp(screenUv + lensOffset * 0.65, 0.0, 1.0)).b;
            vec3 bg = vec3(r, g, b);

            // Saturate 210% & brightness 1.06
            float luma = dot(bg, vec3(0.2126, 0.7152, 0.0722));
            bg = clamp(mix(vec3(luma), bg, 2.1) * 1.06, 0.0, 1.0);

            // Adaptive luminance gradient overlay
            vec3 darkBase = vec3(0.063, 0.071, 0.102);
            vec3 glassTint = mix(uAdaptiveTint, darkBase, clamp(panelUv.y * 0.7 + 0.15, 0.0, 1.0));
            vec3 col = mix(bg, glassTint, clamp(uBgAlpha + uTintAlpha, 0.25, 0.75));

            // Pointer-tracking radial sheen
            float ptrDist = length((panelUv - uPtr) * vec2(uRect.z / max(uRect.w, 1.0), 1.0));
            float sheen = exp(-ptrDist * ptrDist * 5.0) * 0.14;
            col += vec3(sheen);

            // Top specular highlight
            float topGrad = smoothstep(0.6, 0.0, panelUv.y) * 0.16;
            col += vec3(topGrad);

            // Prismatic chromatic edge bevels & rim
            float rimMask = smoothstep(-2.2, 0.0, d);
            float leftChroma = smoothstep(0.02, 0.0, panelUv.x) * 0.28;
            float rightChroma = smoothstep(0.98, 1.0, panelUv.x) * 0.28;
            float topRim = smoothstep(0.04, 0.0, panelUv.y) * 0.45;
            col += vec3(1.0, 0.45, 0.57) * leftChroma;
            col += vec3(0.39, 0.84, 1.0) * rightChroma;
            col = mix(col, vec3(1.0), rimMask * (uRimAlpha * 0.6 + topRim));

            fragColor = vec4(col, aa * uOpacity);
        }
        """;

    private int sceneFbo = 0, sceneTex = 0;
    private int blurFboA = 0, blurTexA = 0;
    private int blurFboB = 0, blurTexB = 0;
    private int fbW = 0, fbH = 0;

    private final ShaderProgram blurShader = new ShaderProgram(VS, BLUR_FS);
    private final ShaderProgram glassShader = new ShaderProgram(VS, GLASS_FS);
    private final int quadVao, quadVbo;

    public final Vector3f adaptiveTint = new Vector3f(0.55f, 0.69f, 0.92f);
    public float tintAlpha = 0.14f;
    public float rimAlpha = 0.38f;
    public float bgAlpha = 0.36f;

    public LiquidGlassRenderer() {
        float[] quad = {
            -1f, -1f, 0f, 0f,
             1f, -1f, 1f, 0f,
            -1f,  1f, 0f, 1f,
             1f,  1f, 1f, 1f
        };
        quadVao = glGenVertexArrays();
        quadVbo = glGenBuffers();
        glBindVertexArray(quadVao);
        glBindBuffer(GL_ARRAY_BUFFER, quadVbo);
        glBufferData(GL_ARRAY_BUFFER, quad, GL_STATIC_DRAW);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 16, 0);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1, 2, GL_FLOAT, false, 16, 8);
        glBindVertexArray(0);
    }

    public void setAdaptiveLuminance(Vector3f avgColor) {
        adaptiveTint.set(avgColor);
        float lum = 0.2126f * avgColor.x + 0.7152f * avgColor.y + 0.0722f * avgColor.z;
        tintAlpha = 0.10f + lum * 0.16f;
        rimAlpha = 0.24f + lum * 0.34f;
        bgAlpha = 0.44f - lum * 0.16f;
    }

    public void ensureSize(int w, int h) {
        if (w <= 0 || h <= 0) return;
        if (w == fbW && h == fbH) return;
        disposeTargets();
        fbW = w;
        fbH = h;

        int[] s = createTarget(w, h);
        sceneFbo = s[0]; sceneTex = s[1];

        int bw = Math.max(1, w / 4), bh = Math.max(1, h / 4);
        int[] a = createTarget(bw, bh);
        blurFboA = a[0]; blurTexA = a[1];
        int[] b = createTarget(bw, bh);
        blurFboB = b[0]; blurTexB = b[1];
    }

    private static int[] createTarget(int w, int h) {
        int fbo = glGenFramebuffers();
        int tex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, tex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        return new int[] { fbo, tex };
    }

    /**
     * Captures the current default framebuffer (3D scene) and runs a 2-pass blur for glass backdrop.
     */
    public void captureAndBlurBackdrop(int w, int h) {
        ensureSize(w, h);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, sceneFbo);
        glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL_COLOR_BUFFER_BIT, GL_LINEAR);

        int bw = Math.max(1, w / 4), bh = Math.max(1, h / 4);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_BLEND);
        blurShader.use();
        blurShader.setInt("tSrc", 0);
        blurShader.setVec2("uRes", bw, bh);
        glBindVertexArray(quadVao);

        glBindFramebuffer(GL_FRAMEBUFFER, blurFboA);
        glViewport(0, 0, bw, bh);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, sceneTex);
        blurShader.setVec2("uDir", 2.2f, 0f);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

        glBindFramebuffer(GL_FRAMEBUFFER, blurFboB);
        glBindTexture(GL_TEXTURE_2D, blurTexA);
        blurShader.setVec2("uDir", 0f, 2.2f);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

        glBindVertexArray(0);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, w, h);
    }

    public void drawGlassPanel(float x, float y, float w, float h, float radius, float opacity, float ptrX, float ptrY) {
        if (opacity <= 0.005f || blurTexB == 0) return;
        glDisable(GL_DEPTH_TEST);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);

        glassShader.use();
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, blurTexB);
        glassShader.setInt("tBlurred", 0);
        glassShader.setVec2("uViewport", fbW, fbH);
        glassShader.setVec2("uPtr", ptrX, ptrY);
        glassShader.setFloat("uRadius", radius);
        glassShader.setFloat("uOpacity", opacity);
        glassShader.setVec3("uAdaptiveTint", adaptiveTint);
        glassShader.setFloat("uTintAlpha", tintAlpha);
        glassShader.setFloat("uRimAlpha", rimAlpha);
        glassShader.setFloat("uBgAlpha", bgAlpha);
        glassShader.setVec4("uRect", x, y, w, h);

        glBindVertexArray(quadVao);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glBindVertexArray(0);
    }

    private void disposeTargets() {
        if (sceneFbo != 0) { glDeleteFramebuffers(sceneFbo); glDeleteTextures(sceneTex); sceneFbo = 0; }
        if (blurFboA != 0) { glDeleteFramebuffers(blurFboA); glDeleteTextures(blurTexA); blurFboA = 0; }
        if (blurFboB != 0) { glDeleteFramebuffers(blurFboB); glDeleteTextures(blurTexB); blurFboB = 0; }
    }

    @Override
    public void close() {
        disposeTargets();
        blurShader.close();
        glassShader.close();
        glDeleteVertexArrays(quadVao);
        glDeleteBuffers(quadVbo);
    }
}
