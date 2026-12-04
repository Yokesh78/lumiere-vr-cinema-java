package com.lumiere.vr.cinema;

import android.opengl.GLES30;
import com.lumiere.vr.math.Math3D.Mat4;
import com.lumiere.vr.math.Math3D.Vec2;
import com.lumiere.vr.math.Math3D.Vec3;

import java.util.HashMap;
import java.util.Map;

public class ShaderProgram {
    private final int programId;
    private final Map<String, Integer> uniformCache = new HashMap<>();

    public ShaderProgram(String vertexSrc, String fragmentSrc) {
        int vs = compile(GLES30.GL_VERTEX_SHADER, vertexSrc);
        int fs = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSrc);
        programId = GLES30.glCreateProgram();
        GLES30.glAttachShader(programId, vs);
        GLES30.glAttachShader(programId, fs);
        GLES30.glLinkProgram(programId);
        int[] status = new int[1];
        GLES30.glGetProgramiv(programId, GLES30.GL_LINK_STATUS, status, 0);
        if (status[0] == 0) {
            throw new RuntimeException("Shader link error: " + GLES30.glGetProgramInfoLog(programId));
        }
        GLES30.glDeleteShader(vs);
        GLES30.glDeleteShader(fs);
    }

    private static int compile(int type, String src) {
        int id = GLES30.glCreateShader(type);
        GLES30.glShaderSource(id, src);
        GLES30.glCompileShader(id);
        int[] status = new int[1];
        GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) {
            throw new RuntimeException("Shader compile error: " + GLES30.glGetShaderInfoLog(id));
        }
        return id;
    }

    public void use() { GLES30.glUseProgram(programId); }

    private int loc(String name) {
        Integer cached = uniformCache.get(name);
        if (cached != null) return cached;
        int l = GLES30.glGetUniformLocation(programId, name);
        uniformCache.put(name, l);
        return l;
    }

    public void setInt(String name, int v) { int l = loc(name); if (l >= 0) GLES30.glUniform1i(l, v); }
    public void setFloat(String name, float v) { int l = loc(name); if (l >= 0) GLES30.glUniform1f(l, v); }
    public void setVec2(String name, float x, float y) { int l = loc(name); if (l >= 0) GLES30.glUniform2f(l, x, y); }
    public void setVec2(String name, Vec2 v) { setVec2(name, v.x, v.y); }
    public void setVec3(String name, float x, float y, float z) { int l = loc(name); if (l >= 0) GLES30.glUniform3f(l, x, y, z); }
    public void setVec3(String name, Vec3 v) { setVec3(name, v.x, v.y, v.z); }
    public void setMat4(String name, Mat4 mat) { int l = loc(name); if (l >= 0) GLES30.glUniformMatrix4fv(l, 1, false, mat.m, 0); }
}
