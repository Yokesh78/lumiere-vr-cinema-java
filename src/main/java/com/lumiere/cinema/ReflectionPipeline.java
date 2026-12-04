package com.lumiere.cinema;

import org.joml.Vector2f;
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
import static org.lwjgl.system.MemoryUtil.*;

/**
 * GPU multi-pass blur & real-time screen-bounce reflection system.
 * Generates both a directional specular reflection map (128x72) and a wide-angle GI bounce map (32x18)
 * from the live movie/visualizer texture every frame, plus 4x2 CPU readback every 4 frames.
 */
public class ReflectionPipeline implements AutoCloseable {

    private static final String BLUR_VS = """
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

    private static final class RenderTarget {
        final int fbo;
        final int tex;
        final int w;
        final int h;

        RenderTarget(int w, int h) {
            this.w = w;
            this.h = h;
            this.fbo = glGenFramebuffers();
            this.tex = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, tex);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
        }

        void dispose() {
            glDeleteFramebuffers(fbo);
            glDeleteTextures(tex);
        }
    }

    private final RenderTarget rtSpecA = new RenderTarget(128, 72);
    private final RenderTarget rtSpecB = new RenderTarget(128, 72);
    private final RenderTarget rtGiA = new RenderTarget(32, 18);
    private final RenderTarget rtGiB = new RenderTarget(32, 18);
    private final RenderTarget rtTiny = new RenderTarget(4, 2);

    private final ShaderProgram blurShader = new ShaderProgram(BLUR_VS, BLUR_FS);
    private final int quadVao;
    private final int quadVbo;
    private final ByteBuffer pixelBuf = memAlloc(4 * 2 * 4);

    public float reflectionIntensity = 1.0f;
    public final Vector3f screenCenter = new Vector3f(0f, 5.4f, -12.2f);
    public final Vector2f screenHalfSize = new Vector2f(8.8f, 4.95f);

    public final Vector3f averageColor = new Vector3f(0.65f, 0.75f, 0.95f);
    public final Vector3f leftColor = new Vector3f(0.5f, 0.6f, 0.8f);
    public final Vector3f rightColor = new Vector3f(0.5f, 0.6f, 0.8f);

    private int frameCount = 0;

    public ReflectionPipeline() {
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

    public int getReflectionTexId() {
        return rtSpecB.tex;
    }

    public int getGiTexId() {
        return rtGiB.tex;
    }

    public void update(int sourceTextureId, int restoreFbo, int restoreW, int restoreH) {
        if (sourceTextureId == 0) return;

        glDisable(GL_DEPTH_TEST);
        glDisable(GL_BLEND);
        blurShader.use();
        blurShader.setInt("tDiffuse", 0);
        glBindVertexArray(quadVao);

        // Pass 1: Horizontal blur -> rtSpecA
        pass(sourceTextureId, rtSpecA, 1.8f, 0.0f);
        // Pass 2: Vertical blur -> rtSpecB
        pass(rtSpecA.tex, rtSpecB, 0.0f, 1.8f);
        // Pass 3: Wide GI horizontal -> rtGiA
        pass(rtSpecB.tex, rtGiA, 2.4f, 0.0f);
        // Pass 4: Wide GI vertical -> rtGiB
        pass(rtGiA.tex, rtGiB, 0.0f, 2.4f);

        // 4x2 CPU readback every 4 frames
        frameCount++;
        if (frameCount % 4 == 0) {
            pass(rtGiB.tex, rtTiny, 0.0f, 0.0f);
            pixelBuf.clear();
            glReadPixels(0, 0, 4, 2, GL_RGBA, GL_UNSIGNED_BYTE, pixelBuf);

            float lr = 0, lg = 0, lb = 0;
            float rr = 0, rg = 0, rb = 0;
            for (int y = 0; y < 2; y++) {
                for (int x = 0; x < 4; x++) {
                    int idx = (y * 4 + x) * 4;
                    float r = (pixelBuf.get(idx) & 0xFF) / 255.0f;
                    float g = (pixelBuf.get(idx + 1) & 0xFF) / 255.0f;
                    float b = (pixelBuf.get(idx + 2) & 0xFF) / 255.0f;
                    if (x < 2) {
                        lr += r; lg += g; lb += b;
                    } else {
                        rr += r; rg += g; rb += b;
                    }
                }
            }
            float n = 4.0f;
            leftColor.lerp(new Vector3f(lr / n, lg / n, lb / n), 0.25f);
            rightColor.lerp(new Vector3f(rr / n, rg / n, rb / n), 0.25f);
            averageColor.set(leftColor).lerp(rightColor, 0.5f);
        }

        glBindVertexArray(0);
        glBindFramebuffer(GL_FRAMEBUFFER, restoreFbo);
        glViewport(0, 0, restoreW, restoreH);
        glEnable(GL_DEPTH_TEST);
    }

    private void pass(int srcTex, RenderTarget dst, float dx, float dy) {
        glBindFramebuffer(GL_FRAMEBUFFER, dst.fbo);
        glViewport(0, 0, dst.w, dst.h);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, srcTex);
        blurShader.setVec2("uDirection", dx, dy);
        blurShader.setVec2("uResolution", dst.w, dst.h);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    @Override
    public void close() {
        rtSpecA.dispose();
        rtSpecB.dispose();
        rtGiA.dispose();
        rtGiB.dispose();
        rtTiny.dispose();
        blurShader.close();
        glDeleteVertexArrays(quadVao);
        glDeleteBuffers(quadVbo);
        memFree(pixelBuf);
    }
}
