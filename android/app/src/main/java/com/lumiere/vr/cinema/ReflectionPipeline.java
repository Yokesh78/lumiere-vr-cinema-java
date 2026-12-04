package com.lumiere.vr.cinema;

import android.opengl.GLES11Ext;
import android.opengl.GLES30;
import com.lumiere.vr.math.Math3D.Vec2;
import com.lumiere.vr.math.Math3D.Vec3;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * OpenGL ES 3.0 4-pass separable Gaussian blur & real-time screen reflection pipeline.
 */
public class ReflectionPipeline {

    private static final String BLUR_VS = """
        #version 300 es
        layout(location = 0) in vec2 aPos;
        layout(location = 1) in vec2 aUv;
        out vec2 vUv;
        void main() {
            vUv = aUv;
            gl_Position = vec4(aPos, 0.0, 1.0);
        }
        """;

    private static final String BLUR_FS = """
        #version 300 es
        precision highp float;
        uniform sampler2D tDiffuse;
        uniform vec2 uDirection;
        uniform vec2 uResolution;
        in vec2 vUv;
        out vec4 fragColor;
        void main() {
            vec2 texel = uDirection / uResolution;
            vec3 result = texture(tDiffuse, vUv).rgb * 0.227027;
            result += texture(tDiffuse, vUv + texel * 1.384615).rgb * 0.316216;
            result += texture(tDiffuse, vUv - texel * 1.384615).rgb * 0.316216;
            result += texture(tDiffuse, vUv + texel * 3.230769).rgb * 0.070270;
            result += texture(tDiffuse, vUv - texel * 3.230769).rgb * 0.070270;
            fragColor = vec4(result, 1.0);
        }
        """;

    private static final String OES_BLIT_FS = """
        #version 300 es
        #extension GL_OES_EGL_image_external_essl3 : require
        precision highp float;
        uniform samplerExternalOES tExt;
        in vec2 vUv;
        out vec4 fragColor;
        void main() {
            fragColor = texture(tExt, vec2(vUv.x, 1.0 - vUv.y));
        }
        """;

    private static final class RenderTarget {
        final int fbo, tex, w, h;
        RenderTarget(int w, int h) {
            this.w = w; this.h = h;
            int[] f = new int[1], t = new int[1];
            GLES30.glGenFramebuffers(1, f, 0);
            GLES30.glGenTextures(1, t, 0);
            fbo = f[0]; tex = t[0];
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo);
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex, 0);
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        }
    }

    private final RenderTarget rtOes = new RenderTarget(256, 144);
    private final RenderTarget rtSpecA = new RenderTarget(128, 72);
    private final RenderTarget rtSpecB = new RenderTarget(128, 72);
    private final RenderTarget rtGiA = new RenderTarget(32, 18);
    private final RenderTarget rtGiB = new RenderTarget(32, 18);
    private final RenderTarget rtTiny = new RenderTarget(4, 2);

    private final ShaderProgram blurShader = new ShaderProgram(BLUR_VS, BLUR_FS);
    private final ShaderProgram oesBlitShader = new ShaderProgram(BLUR_VS, OES_BLIT_FS);
    private final int quadVao;
    private final ByteBuffer pixelBuf = ByteBuffer.allocateDirect(4 * 2 * 4).order(ByteOrder.nativeOrder());

    public float reflectionIntensity = 1.0f;
    public final Vec3 screenCenter = new Vec3(0f, 5.4f, -12.2f);
    public final Vec2 screenHalfSize = new Vec2(8.8f, 4.95f);

    public final Vec3 averageColor = new Vec3(0.65f, 0.75f, 0.95f);
    public final Vec3 leftColor = new Vec3(0.5f, 0.6f, 0.8f);
    public final Vec3 rightColor = new Vec3(0.5f, 0.6f, 0.8f);
    private int frameCount = 0;

    public ReflectionPipeline() {
        float[] quad = { -1f,-1f,0f,0f,  1f,-1f,1f,0f,  -1f,1f,0f,1f,  1f,1f,1f,1f };
        int[] v = new int[1], b = new int[1];
        GLES30.glGenVertexArrays(1, v, 0);
        GLES30.glGenBuffers(1, b, 0);
        quadVao = v[0];
        GLES30.glBindVertexArray(quadVao);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, b[0]);
        FloatBuffer fb = ByteBuffer.allocateDirect(quad.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(quad);
        fb.flip();
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.length * 4, fb, GLES30.GL_STATIC_DRAW);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0);
        GLES30.glEnableVertexAttribArray(1);
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8);
        GLES30.glBindVertexArray(0);
    }

    public int getReflectionTexId() { return rtSpecB.tex; }
    public int getGiTexId() { return rtGiB.tex; }

    public void update(int sourceTexId, boolean isExternalOes, int restoreW, int restoreH) {
        if (sourceTexId == 0) return;
        GLES30.glDisable(GLES30.GL_DEPTH_TEST);
        GLES30.glDisable(GLES30.GL_BLEND);
        GLES30.glBindVertexArray(quadVao);

        int tex2D = sourceTexId;
        if (isExternalOes) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, rtOes.fbo);
            GLES30.glViewport(0, 0, rtOes.w, rtOes.h);
            oesBlitShader.use();
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, sourceTexId);
            oesBlitShader.setInt("tExt", 0);
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
            tex2D = rtOes.tex;
        }

        blurShader.use();
        blurShader.setInt("tDiffuse", 0);

        pass(tex2D, rtSpecA, 1.8f, 0f);
        pass(rtSpecA.tex, rtSpecB, 0f, 1.8f);
        pass(rtSpecB.tex, rtGiA, 2.4f, 0f);
        pass(rtGiA.tex, rtGiB, 0f, 2.4f);

        frameCount++;
        if (frameCount % 4 == 0) {
            pass(rtGiB.tex, rtTiny, 0f, 0f);
            pixelBuf.clear();
            GLES30.glReadPixels(0, 0, 4, 2, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixelBuf);
            float lr = 0, lg = 0, lb = 0, rr = 0, rg = 0, rb = 0;
            for (int y = 0; y < 2; y++) {
                for (int x = 0; x < 4; x++) {
                    int idx = (y * 4 + x) * 4;
                    float r = (pixelBuf.get(idx) & 0xFF) / 255f;
                    float g = (pixelBuf.get(idx + 1) & 0xFF) / 255f;
                    float b = (pixelBuf.get(idx + 2) & 0xFF) / 255f;
                    if (x < 2) { lr += r; lg += g; lb += b; } else { rr += r; rg += g; rb += b; }
                }
            }
            leftColor.lerp(new Vec3(lr / 4f, lg / 4f, lb / 4f), 0.25f);
            rightColor.lerp(new Vec3(rr / 4f, rg / 4f, rb / 4f), 0.25f);
            averageColor.set(leftColor).lerp(rightColor, 0.5f);
        }

        GLES30.glBindVertexArray(0);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glViewport(0, 0, restoreW, restoreH);
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
    }

    private void pass(int srcTex, RenderTarget dst, float dx, float dy) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, dst.fbo);
        GLES30.glViewport(0, 0, dst.w, dst.h);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex);
        blurShader.setVec2("uDirection", dx, dy);
        blurShader.setVec2("uResolution", dst.w, dst.h);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }
}
