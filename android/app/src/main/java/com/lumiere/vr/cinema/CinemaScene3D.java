package com.lumiere.vr.cinema;

import android.opengl.GLES11Ext;
import android.opengl.GLES30;
import com.lumiere.vr.math.Math3D.Mat4;
import com.lumiere.vr.math.Math3D.Vec2;
import com.lumiere.vr.math.Math3D.Vec3;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * OpenGL ES 3.0 3D Scene, Instanced Mesh, Geometry Generators,
 * PBR + Real-Time Screen GI/Specular Reflection Shader, and Volumetric Projector Beam Shader.
 */
public class CinemaScene3D {

    private static final String PBR_VS = """
        #version 300 es
        layout(location = 0) in vec3 aPos;
        layout(location = 1) in vec3 aNormal;
        layout(location = 2) in vec2 aUv;
        layout(location = 3) in mat4 aInstanceMat;

        uniform mat4 uViewProj;
        uniform mat4 uModel;
        uniform int uUseInstancing;

        out vec3 vWorldPos;
        out vec3 vWorldNormal;
        out vec2 vUv;

        void main() {
            mat4 M = (uUseInstancing == 1) ? (uModel * aInstanceMat) : uModel;
            vec4 wp = M * vec4(aPos, 1.0);
            vWorldPos = wp.xyz;
            vWorldNormal = normalize(mat3(M) * aNormal);
            vUv = aUv;
            gl_Position = uViewProj * wp;
        }
        """;

    private static final String PBR_FS = """
        #version 300 es
        precision highp float;
        in vec3 vWorldPos;
        in vec3 vWorldNormal;
        in vec2 vUv;

        uniform vec3 uCameraPos;
        uniform vec3 uBaseColor;
        uniform float uRoughness;
        uniform float uMetalness;
        uniform float uBounceStrength;
        uniform float uSpecularStrength;
        uniform int uUnlit;
        uniform float uOpacity;

        uniform vec3 uAmbientColor;
        uniform float uAmbientIntensity;

        uniform int uLightCount;
        uniform vec3 uLightPos[12];
        uniform vec3 uLightColor[12];
        uniform float uLightIntensity[12];
        uniform float uLightRange[12];
        uniform float uLightDecay[12];

        uniform sampler2D uReflectionMap;
        uniform sampler2D uGiMap;
        uniform float uReflectionIntensity;
        uniform vec3 uScreenCenter;
        uniform vec2 uScreenHalfSize;

        uniform vec3 uFogColor;
        uniform float uFogDensity;
        uniform float uExposure;

        out vec4 fragColor;

        vec3 sampleCinemaScreen(sampler2D tex, vec2 uv) {
            float edgeX = smoothstep(0.0, 0.16, uv.x) * (1.0 - smoothstep(0.84, 1.0, uv.x));
            float edgeY = smoothstep(0.0, 0.16, uv.y) * (1.0 - smoothstep(0.84, 1.0, uv.y));
            vec2 softUv = clamp(uv * 0.92 + 0.04, vec2(0.01), vec2(0.99));
            return texture(tex, softUv).rgb * mix(0.35, 1.0, edgeX * edgeY);
        }

        vec3 acesFilm(vec3 x) {
            return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
        }

        void main() {
            if (uUnlit == 1) {
                vec3 col = uBaseColor;
                if (uFogDensity > 0.0) {
                    float dist = length(uCameraPos - vWorldPos);
                    float fogFactor = 1.0 - exp(-uFogDensity * uFogDensity * dist * dist);
                    col = mix(col, uFogColor, clamp(fogFactor, 0.0, 1.0));
                }
                fragColor = vec4(col, uOpacity);
                return;
            }

            vec3 N = normalize(vWorldNormal);
            if (!gl_FrontFacing) N = -N;
            vec3 V = normalize(uCameraPos - vWorldPos);

            vec3 F0 = mix(vec3(0.04), uBaseColor, uMetalness);
            vec3 diffuseColor = uBaseColor * (1.0 - uMetalness);
            vec3 Lo = uAmbientColor * uAmbientIntensity * diffuseColor;

            for (int i = 0; i < 12; i++) {
                if (i >= uLightCount) break;
                vec3 toL = uLightPos[i] - vWorldPos;
                float d = length(toL);
                if (d > uLightRange[i] && uLightRange[i] > 0.0) continue;
                vec3 L = toL / max(d, 0.001);
                vec3 H = normalize(V + L);

                float atten = 1.0 / (1.0 + pow(d / max(uLightRange[i], 1.0), uLightDecay[i]) * 4.0);
                if (uLightRange[i] > 0.0) {
                    atten *= clamp(1.0 - pow(d / uLightRange[i], 4.0), 0.0, 1.0);
                }
                float ndotl = max(dot(N, L), 0.0);
                float ndoth = max(dot(N, H), 0.0);
                float specPow = mix(256.0, 4.0, uRoughness * uRoughness);
                float spec = pow(ndoth, specPow) * (specPow + 2.0) / 8.0;
                vec3 F = F0 + (1.0 - F0) * pow(1.0 - max(dot(H, V), 0.0), 5.0);
                vec3 rad = uLightColor[i] * uLightIntensity[i] * atten;
                Lo += (diffuseColor / 3.14159265 + F * spec * 0.25) * rad * ndotl;
            }

            vec3 toScreen = uScreenCenter - vWorldPos;
            float dist = length(toScreen);
            vec3 Ls = toScreen / max(dist, 0.001);
            float ndotlS = max(dot(N, Ls), 0.0);
            float distAtten = 1.0 / (1.0 + 0.018 * dist * dist);

            vec3 samplePoint = vWorldPos + N * 2.2;
            vec2 giUv = vec2(
                0.5 + (samplePoint.x - uScreenCenter.x) / (uScreenHalfSize.x * 2.7),
                0.5 + (samplePoint.y - uScreenCenter.y) / (uScreenHalfSize.y * 2.7)
            );
            vec3 giColor = texture(uGiMap, clamp(giUv, vec2(0.02), vec2(0.98))).rgb;
            vec3 diffuseBounce = giColor * ndotlS * distAtten * 0.85 * uBounceStrength * diffuseColor * 3.0;

            vec3 R = reflect(-V, N);
            float rDotForward = -R.z;
            vec3 specBounce = vec3(0.0);
            if (rDotForward > 0.02) {
                float tHit = (uScreenCenter.z - vWorldPos.z) / R.z;
                if (tHit > 0.0 && tHit < 45.0) {
                    vec3 hitPos = vWorldPos + R * tHit;
                    vec2 specUv = vec2(
                        0.5 + (hitPos.x - uScreenCenter.x) / (uScreenHalfSize.x * 2.0),
                        0.5 + (hitPos.y - uScreenCenter.y) / (uScreenHalfSize.y * 2.0)
                    );
                    vec2 over = max(abs(specUv - 0.5) - 0.5, vec2(0.0));
                    float outMask = exp(-dot(over, over) * 8.0);
                    float fresnel = pow(1.0 - max(dot(N, V), 0.0), 3.0) * 0.75 + 0.25;
                    float gloss = clamp(1.0 - uRoughness, 0.0, 1.0);
                    float specWeight = pow(gloss, 1.8) * fresnel * outMask * distAtten * 1.85;
                    vec3 reflSample = sampleCinemaScreen(uReflectionMap, specUv);
                    specBounce = reflSample * specWeight * uSpecularStrength;
                }
            }

            float floorMask = smoothstep(0.55, 0.9, N.y) * (1.0 - smoothstep(uScreenCenter.y - uScreenHalfSize.y - 0.5, uScreenCenter.y, vWorldPos.y));
            float frontFloorDamp = mix(1.0, 0.18, floorMask * (1.0 - smoothstep(uScreenCenter.z + 2.0, uScreenCenter.z + 12.0, vWorldPos.z)));

            vec3 color = Lo + (diffuseBounce + specBounce) * uReflectionIntensity * frontFloorDamp;
            color = acesFilm(color * uExposure);
            color = pow(color, vec3(1.0 / 2.2));

            if (uFogDensity > 0.0) {
                float camDist = length(uCameraPos - vWorldPos);
                float fogFactor = 1.0 - exp(-uFogDensity * uFogDensity * camDist * camDist);
                color = mix(color, uFogColor, clamp(fogFactor, 0.0, 1.0));
            }
            fragColor = vec4(color, uOpacity);
        }
        """;

    private static final String SCREEN_VS = """
        #version 300 es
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

    private static final String SCREEN_FS = """
        #version 300 es
        precision highp float;
        in vec2 vUv;
        uniform sampler2D uScreenTex;
        out vec4 fragColor;
        void main() {
            fragColor = vec4(texture(uScreenTex, vec2(vUv.x, 1.0 - vUv.y)).rgb, 1.0);
        }
        """;

    private static final String SCREEN_OES_FS = """
        #version 300 es
        #extension GL_OES_EGL_image_external_essl3 : require
        precision highp float;
        in vec2 vUv;
        uniform samplerExternalOES uScreenExt;
        out vec4 fragColor;
        void main() {
            fragColor = vec4(texture(uScreenExt, vec2(vUv.x, 1.0 - vUv.y)).rgb, 1.0);
        }
        """;

    private static final String BEAM_VS = """
        #version 300 es
        layout(location = 0) in vec3 aPos;
        layout(location = 1) in vec3 aNormal;
        layout(location = 2) in vec2 aUv;
        uniform mat4 uViewProj;
        uniform mat4 uModel;
        uniform vec3 uCameraPos;
        out vec2 vUv;
        out vec3 vNormal;
        out vec3 vViewDir;
        void main() {
            vUv = aUv;
            vec4 wp = uModel * vec4(aPos, 1.0);
            vNormal = normalize(mat3(uModel) * aNormal);
            vViewDir = normalize(uCameraPos - wp.xyz);
            gl_Position = uViewProj * wp;
        }
        """;

    private static final String BEAM_FS = """
        #version 300 es
        precision highp float;
        uniform vec3 uColor;
        uniform float uTime;
        uniform float uOpacity;
        in vec2 vUv;
        in vec3 vNormal;
        in vec3 vViewDir;
        out vec4 fragColor;
        void main() {
            float edgeFade = pow(abs(dot(normalize(vNormal), normalize(vViewDir))), 1.6);
            float lengthFade = smoothstep(0.0, 0.15, vUv.y) * (1.0 - smoothstep(0.55, 1.0, vUv.y));
            float dust = 0.85 + 0.15 * sin(vUv.y * 28.0 - uTime * 0.7) * cos(vUv.x * 16.0 + uTime * 0.4);
            fragColor = vec4(uColor, edgeFade * lengthFade * dust * uOpacity);
        }
        """;

    public static final class Material {
        public final Vec3 color = new Vec3(1f, 1f, 1f);
        public float roughness, metalness, bounceStrength, specularStrength;
        public boolean unlit = false;
        public float opacity = 1.0f;
        public boolean doubleSided = false;

        public Material(int hexColor, float roughness, float metalness, float bounce, float spec) {
            setHex(hexColor);
            this.roughness = roughness; this.metalness = metalness;
            this.bounceStrength = bounce; this.specularStrength = spec;
        }

        public static Material basic(int hexColor, float opacity) {
            Material m = new Material(hexColor, 1f, 0f, 0f, 0f);
            m.unlit = true; m.opacity = opacity;
            return m;
        }

        public void setHex(int hex) {
            float r = ((hex >> 16) & 0xFF) / 255f, g = ((hex >> 8) & 0xFF) / 255f, b = (hex & 0xFF) / 255f;
            color.set((float) Math.pow(r, 2.2), (float) Math.pow(g, 2.2), (float) Math.pow(b, 2.2));
        }
    }

    public static final class PointLight {
        public final Vec3 position = new Vec3();
        public final Vec3 color = new Vec3(1f, 1f, 1f);
        public float intensity, range, decay;

        public PointLight(int hex, float intensity, float range, float decay, float x, float y, float z) {
            float r = ((hex >> 16) & 0xFF) / 255f, g = ((hex >> 8) & 0xFF) / 255f, b = (hex & 0xFF) / 255f;
            this.color.set((float) Math.pow(r, 2.2), (float) Math.pow(g, 2.2), (float) Math.pow(b, 2.2));
            this.intensity = intensity; this.range = range; this.decay = decay;
            this.position.set(x, y, z);
        }

        public void setColor(Vec3 c) {
            this.color.set((float) Math.pow(c.x, 2.2), (float) Math.pow(c.y, 2.2), (float) Math.pow(c.z, 2.2));
        }
    }

    public static final class Mesh {
        final int vao, vbo, ebo, instanceVbo;
        final int indexCount;
        int instanceCount = 0;

        public Mesh(float[] vertices8, int[] indices) {
            this.indexCount = indices.length;
            int[] ids = new int[4];
            GLES30.glGenVertexArrays(1, ids, 0); vao = ids[0];
            GLES30.glGenBuffers(3, ids, 0); vbo = ids[0]; ebo = ids[1]; instanceVbo = ids[2];

            GLES30.glBindVertexArray(vao);
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo);
            FloatBuffer fb = ByteBuffer.allocateDirect(vertices8.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(vertices8);
            fb.flip();
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices8.length * 4, fb, GLES30.GL_STATIC_DRAW);

            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ebo);
            IntBuffer ib = ByteBuffer.allocateDirect(indices.length * 4).order(ByteOrder.nativeOrder()).asIntBuffer().put(indices);
            ib.flip();
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.length * 4, ib, GLES30.GL_STATIC_DRAW);

            int stride = 8 * 4;
            GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0);
            GLES30.glEnableVertexAttribArray(1); GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12);
            GLES30.glEnableVertexAttribArray(2); GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 24);
            GLES30.glBindVertexArray(0);
        }

        public void setInstances(List<Mat4> matrices) {
            this.instanceCount = matrices.size();
            FloatBuffer fb = ByteBuffer.allocateDirect(instanceCount * 16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            for (Mat4 mat : matrices) fb.put(mat.m);
            fb.flip();
            GLES30.glBindVertexArray(vao);
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, instanceVbo);
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, instanceCount * 64, fb, GLES30.GL_STATIC_DRAW);
            for (int col = 0; col < 4; col++) {
                int loc = 3 + col;
                GLES30.glEnableVertexAttribArray(loc);
                GLES30.glVertexAttribPointer(loc, 4, GLES30.GL_FLOAT, false, 64, col * 16);
                GLES30.glVertexAttribDivisor(loc, 1);
            }
            GLES30.glBindVertexArray(0);
        }

        public void draw() {
            GLES30.glBindVertexArray(vao);
            if (instanceCount > 0) GLES30.glDrawElementsInstanced(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_INT, 0, instanceCount);
            else GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_INT, 0);
            GLES30.glBindVertexArray(0);
        }

        public void close() {
            GLES30.glDeleteVertexArrays(1, new int[]{vao}, 0);
            GLES30.glDeleteBuffers(3, new int[]{vbo, ebo, instanceVbo}, 0);
        }
    }

    public static final class RenderNode {
        public final Mesh mesh;
        public final Material material;
        public final Mat4 model = new Mat4();
        public RenderNode(Mesh mesh, Material material) { this.mesh = mesh; this.material = material; }
    }

    private final ShaderProgram pbrShader = new ShaderProgram(PBR_VS, PBR_FS);
    private final ShaderProgram screenShader = new ShaderProgram(SCREEN_VS, SCREEN_FS);
    private final ShaderProgram screenOesShader = new ShaderProgram(SCREEN_VS, SCREEN_OES_FS);
    private final ShaderProgram beamShader = new ShaderProgram(BEAM_VS, BEAM_FS);

    public void renderEnvironment(Environment env, Mat4 viewProj, Vec3 cameraPos, ReflectionPipeline refl, int screenTexId, boolean isOes, float elapsedSec) {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        pbrShader.use();
        pbrShader.setMat4("uViewProj", viewProj);
        pbrShader.setVec3("uCameraPos", cameraPos);
        pbrShader.setVec3("uAmbientColor", env.ambientColor);
        pbrShader.setFloat("uAmbientIntensity", env.ambientIntensity);
        pbrShader.setFloat("uExposure", 1.08f);
        pbrShader.setVec3("uFogColor", env.fogColor);
        pbrShader.setFloat("uFogDensity", env.fogDensity);
        pbrShader.setFloat("uReflectionIntensity", refl.reflectionIntensity);
        pbrShader.setVec3("uScreenCenter", env.screenCenter);
        pbrShader.setVec2("uScreenHalfSize", env.screenHalfSize);

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, refl.getReflectionTexId());
        pbrShader.setInt("uReflectionMap", 0);

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, refl.getGiTexId());
        pbrShader.setInt("uGiMap", 1);

        int lCount = Math.min(env.lights.size(), 12);
        pbrShader.setInt("uLightCount", lCount);
        for (int i = 0; i < lCount; i++) {
            PointLight l = env.lights.get(i);
            pbrShader.setVec3("uLightPos[" + i + "]", l.position);
            pbrShader.setVec3("uLightColor[" + i + "]", l.color);
            pbrShader.setFloat("uLightIntensity[" + i + "]", l.intensity);
            pbrShader.setFloat("uLightRange[" + i + "]", l.range);
            pbrShader.setFloat("uLightDecay[" + i + "]", l.decay);
        }

        GLES30.glDisable(GLES30.GL_BLEND);
        for (RenderNode node : env.nodes) {
            if (node.material.opacity < 0.99f) continue;
            drawPbrNode(node);
        }

        if (env.screenMesh != null && screenTexId != 0) {
            ShaderProgram sp = isOes ? screenOesShader : screenShader;
            sp.use();
            sp.setMat4("uViewProj", viewProj);
            sp.setMat4("uModel", env.screenModel);
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
            GLES30.glBindTexture(isOes ? GLES11Ext.GL_TEXTURE_EXTERNAL_OES : GLES30.GL_TEXTURE_2D, screenTexId);
            sp.setInt(isOes ? "uScreenExt" : "uScreenTex", 0);
            env.screenMesh.draw();
        }

        GLES30.glEnable(GLES30.GL_BLEND);
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA);
        pbrShader.use();
        for (RenderNode node : env.nodes) {
            if (node.material.opacity >= 0.99f) continue;
            drawPbrNode(node);
        }

        if (env.beamMesh != null) {
            GLES30.glEnable(GLES30.GL_BLEND);
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE);
            GLES30.glDepthMask(false);
            GLES30.glDisable(GLES30.GL_CULL_FACE);
            beamShader.use();
            beamShader.setMat4("uViewProj", viewProj);
            beamShader.setMat4("uModel", env.beamModel);
            beamShader.setVec3("uCameraPos", cameraPos);
            beamShader.setVec3("uColor", env.beamColor);
            beamShader.setFloat("uTime", elapsedSec);
            beamShader.setFloat("uOpacity", env.beamOpacity);
            env.beamMesh.draw();
            GLES30.glDepthMask(true);
        }
        GLES30.glDisable(GLES30.GL_BLEND);
    }

    private void drawPbrNode(RenderNode node) {
        if (node.material.doubleSided) GLES30.glDisable(GLES30.GL_CULL_FACE);
        else GLES30.glEnable(GLES30.GL_CULL_FACE);
        pbrShader.setMat4("uModel", node.model);
        pbrShader.setInt("uUseInstancing", node.mesh.instanceCount > 0 ? 1 : 0);
        pbrShader.setVec3("uBaseColor", node.material.color);
        pbrShader.setFloat("uRoughness", node.material.roughness);
        pbrShader.setFloat("uMetalness", node.material.metalness);
        pbrShader.setFloat("uBounceStrength", node.material.bounceStrength);
        pbrShader.setFloat("uSpecularStrength", node.material.specularStrength);
        pbrShader.setInt("uUnlit", node.material.unlit ? 1 : 0);
        pbrShader.setFloat("uOpacity", node.material.opacity);
        node.mesh.draw();
    }

    public static Mesh createCurvedScreen(float width, float height, float curveAmount, float maxDepthScale) {
        int segX = 48, segY = 20;
        float maxDepth = maxDepthScale * curveAmount;
        List<Float> v = new ArrayList<>();
        List<Integer> idx = new ArrayList<>();
        for (int iy = 0; iy <= segY; iy++) {
            float ty = (float) iy / segY, y = (ty - 0.5f) * height;
            for (int ix = 0; ix <= segX; ix++) {
                float tx = (float) ix / segX, x = (tx - 0.5f) * width;
                float nx = x / (width * 0.5f), z = maxDepth * (nx * nx);
                float dzdx = 2.0f * maxDepth * nx / (width * 0.5f);
                Vec3 n = new Vec3(-dzdx, 0f, 1f).normalize();
                v.add(x); v.add(y); v.add(z); v.add(n.x); v.add(n.y); v.add(n.z); v.add(tx); v.add(ty);
            }
        }
        int row = segX + 1;
        for (int iy = 0; iy < segY; iy++) {
            for (int ix = 0; ix < segX; ix++) {
                int a = iy * row + ix, b = a + 1, c = (iy + 1) * row + ix, d = c + 1;
                idx.add(a); idx.add(b); idx.add(d); idx.add(a); idx.add(d); idx.add(c);
            }
        }
        return toMesh(v, idx);
    }

    public static Mesh createPlane(float w, float h) { return createCurvedScreen(w, h, 0f, 0f); }

    public static Mesh createBox(float w, float h, float d) {
        float hw = w * 0.5f, hh = h * 0.5f, hd = d * 0.5f;
        float[] verts = {
            -hw,-hh, hd, 0,0, 1, 0,0,  hw,-hh, hd, 0,0, 1, 1,0,  hw, hh, hd, 0,0, 1, 1,1, -hw, hh, hd, 0,0, 1, 0,1,
             hw,-hh,-hd, 0,0,-1, 0,0, -hw,-hh,-hd, 0,0,-1, 1,0, -hw, hh,-hd, 0,0,-1, 1,1,  hw, hh,-hd, 0,0,-1, 0,1,
            -hw,-hh,-hd,-1,0, 0, 0,0, -hw,-hh, hd,-1,0, 0, 1,0, -hw, hh, hd,-1,0, 0, 1,1, -hw, hh,-hd,-1,0, 0, 0,1,
             hw,-hh, hd, 1,0, 0, 0,0,  hw,-hh,-hd, 1,0, 0, 1,0,  hw, hh,-hd, 1,0, 0, 1,1,  hw, hh, hd, 1,0, 0, 0,1,
            -hw, hh, hd, 0,1, 0, 0,0,  hw, hh, hd, 0,1, 0, 1,0,  hw, hh,-hd, 0,1, 0, 1,1, -hw, hh,-hd, 0,1, 0, 0,1,
            -hw,-hh,-hd, 0,-1,0, 0,0,  hw,-hh,-hd, 0,-1,0, 1,0,  hw,-hh, hd, 0,-1,0, 1,1, -hw,-hh, hd, 0,-1,0, 0,1,
        };
        int[] idx = new int[36];
        for (int f = 0; f < 6; f++) {
            int b = f * 4, o = f * 6;
            idx[o] = b; idx[o+1] = b+1; idx[o+2] = b+2; idx[o+3] = b; idx[o+4] = b+2; idx[o+5] = b+3;
        }
        return new Mesh(verts, idx);
    }

    public static Mesh createCylinder(float rTop, float rBot, float h, int segs, boolean openEnded) {
        List<Float> v = new ArrayList<>(); List<Integer> idx = new ArrayList<>();
        float hh = h * 0.5f;
        for (int y = 0; y <= 1; y++) {
            float py = y == 0 ? -hh : hh, r = y == 0 ? rBot : rTop;
            for (int i = 0; i <= segs; i++) {
                float u = (float) i / segs; double a = u * Math.PI * 2.0;
                float cx = (float) Math.cos(a), cz = (float) Math.sin(a);
                Vec3 n = new Vec3(cx, (rBot - rTop) / h, cz).normalize();
                v.add(cx * r); v.add(py); v.add(cz * r); v.add(n.x); v.add(n.y); v.add(n.z); v.add(u); v.add((float) y);
            }
        }
        int row = segs + 1;
        for (int i = 0; i < segs; i++) {
            int a = i, b = i + 1, c = row + i, d = row + i + 1;
            idx.add(a); idx.add(c); idx.add(b); idx.add(b); idx.add(c); idx.add(d);
        }
        if (!openEnded) {
            if (rTop > 0.0001f) addCap(v, idx, hh, rTop, segs, true);
            if (rBot > 0.0001f) addCap(v, idx, -hh, rBot, segs, false);
        }
        return toMesh(v, idx);
    }

    private static void addCap(List<Float> v, List<Integer> idx, float y, float r, int segs, boolean top) {
        int center = v.size() / 8; float ny = top ? 1f : -1f;
        v.add(0f); v.add(y); v.add(0f); v.add(0f); v.add(ny); v.add(0f); v.add(0.5f); v.add(0.5f);
        for (int i = 0; i <= segs; i++) {
            double a = (double) i / segs * Math.PI * 2.0;
            v.add((float) Math.cos(a) * r); v.add(y); v.add((float) Math.sin(a) * r);
            v.add(0f); v.add(ny); v.add(0f); v.add(0.5f); v.add(0.5f);
        }
        for (int i = 0; i < segs; i++) {
            if (top) { idx.add(center); idx.add(center + 1 + i + 1); idx.add(center + 1 + i); }
            else { idx.add(center); idx.add(center + 1 + i); idx.add(center + 1 + i + 1); }
        }
    }

    public static Mesh createCone(float r, float h, int segs, boolean open) { return createCylinder(0.0001f, r, h, segs, open); }

    public static Mesh createCircle(float r, int segs) {
        List<Float> v = new ArrayList<>(); List<Integer> idx = new ArrayList<>();
        v.add(0f); v.add(0f); v.add(0f); v.add(0f); v.add(0f); v.add(1f); v.add(0.5f); v.add(0.5f);
        for (int i = 0; i <= segs; i++) {
            double a = (double) i / segs * Math.PI * 2.0;
            float x = (float) Math.cos(a) * r, y = (float) Math.sin(a) * r;
            v.add(x); v.add(y); v.add(0f); v.add(0f); v.add(0f); v.add(1f);
            v.add(0.5f + x / (2 * r)); v.add(0.5f + y / (2 * r));
        }
        for (int i = 0; i < segs; i++) { idx.add(0); idx.add(1 + i); idx.add(1 + i + 1); }
        return toMesh(v, idx);
    }

    public static Mesh createSphere(float r, int wSegs, int hSegs) {
        List<Float> v = new ArrayList<>(); List<Integer> idx = new ArrayList<>();
        for (int y = 0; y <= hSegs; y++) {
            float vy = (float) y / hSegs; double phi = vy * Math.PI;
            for (int x = 0; x <= wSegs; x++) {
                float vx = (float) x / wSegs; double theta = vx * Math.PI * 2.0;
                float nx = (float) (-Math.cos(theta) * Math.sin(phi)), ny = (float) Math.cos(phi), nz = (float) (Math.sin(theta) * Math.sin(phi));
                v.add(nx * r); v.add(ny * r); v.add(nz * r); v.add(nx); v.add(ny); v.add(nz); v.add(vx); v.add(vy);
            }
        }
        int row = wSegs + 1;
        for (int y = 0; y < hSegs; y++) {
            for (int x = 0; x < wSegs; x++) {
                int a = y * row + x, b = a + 1, c = (y + 1) * row + x, d = c + 1;
                idx.add(a); idx.add(c); idx.add(b); idx.add(b); idx.add(c); idx.add(d);
            }
        }
        return toMesh(v, idx);
    }

    public static Mesh createTube(List<Vec3> cp, int tubularSegs, float radius, int radialSegs) {
        List<Vec3> pts = new ArrayList<>(tubularSegs + 1);
        for (int i = 0; i <= tubularSegs; i++) pts.add(catmullRom(cp, (float) i / tubularSegs));
        List<Float> v = new ArrayList<>(); List<Integer> idx = new ArrayList<>();
        for (int i = 0; i <= tubularSegs; i++) {
            Vec3 p = pts.get(i), pNext = pts.get(Math.min(i + 1, tubularSegs)), pPrev = pts.get(Math.max(i - 1, 0));
            Vec3 T = new Vec3(pNext).sub(pPrev).normalize();
            Vec3 N = Math.abs(T.x) < 0.9f ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
            Vec3 B = new Vec3(); T.cross(N, B).normalize();
            B.cross(T, N).normalize();
            for (int j = 0; j <= radialSegs; j++) {
                double a = (double) j / radialSegs * Math.PI * 2.0;
                float c = (float) Math.cos(a), s = (float) Math.sin(a);
                Vec3 norm = new Vec3(N.x * c + B.x * s, N.y * c + B.y * s, N.z * c + B.z * s).normalize();
                v.add(p.x + norm.x * radius); v.add(p.y + norm.y * radius); v.add(p.z + norm.z * radius);
                v.add(norm.x); v.add(norm.y); v.add(norm.z); v.add((float) i / tubularSegs); v.add((float) j / radialSegs);
            }
        }
        int row = radialSegs + 1;
        for (int i = 0; i < tubularSegs; i++) {
            for (int j = 0; j < radialSegs; j++) {
                int a = i * row + j, b = (i + 1) * row + j, c = (i + 1) * row + j + 1, d = i * row + j + 1;
                idx.add(a); idx.add(b); idx.add(d); idx.add(b); idx.add(c); idx.add(d);
            }
        }
        return toMesh(v, idx);
    }

    private static Vec3 catmullRom(List<Vec3> cp, float t) {
        int n = cp.size() - 1; float ft = t * n; int i = Math.min((int) ft, n - 1); float u = ft - i;
        Vec3 p0 = cp.get(Math.max(i - 1, 0)), p1 = cp.get(i), p2 = cp.get(Math.min(i + 1, n)), p3 = cp.get(Math.min(i + 2, n));
        float u2 = u * u, u3 = u2 * u;
        return new Vec3(
            0.5f * ((2f * p1.x) + (-p0.x + p2.x) * u + (2f * p0.x - 5f * p1.x + 4f * p2.x - p3.x) * u2 + (-p0.x + 3f * p1.x - 3f * p2.x + p3.x) * u3),
            0.5f * ((2f * p1.y) + (-p0.y + p2.y) * u + (2f * p0.y - 5f * p1.y + 4f * p2.y - p3.y) * u2 + (-p0.y + 3f * p1.y - 3f * p2.y + p3.y) * u3),
            0.5f * ((2f * p1.z) + (-p0.z + p2.z) * u + (2f * p0.z - 5f * p1.z + 4f * p2.z - p3.z) * u2 + (-p0.z + 3f * p1.z - 3f * p2.z + p3.z) * u3)
        );
    }

    private static Mesh toMesh(List<Float> v, List<Integer> idx) {
        float[] va = new float[v.size()]; for (int i = 0; i < va.length; i++) va[i] = v.get(i);
        int[] ia = new int[idx.size()]; for (int i = 0; i < ia.length; i++) ia[i] = idx.get(i);
        return new Mesh(va, ia);
    }
}
