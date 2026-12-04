package com.lumiere.cinema;

import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;

import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.opengl.GL20.*;

public class ShaderProgram implements AutoCloseable {
    private final int programId;
    private final Map<String, Integer> uniformCache = new HashMap<>();

    public ShaderProgram(String vertexSrc, String fragmentSrc) {
        int vs = compile(GL_VERTEX_SHADER, vertexSrc);
        int fs = compile(GL_FRAGMENT_SHADER, fragmentSrc);
        programId = glCreateProgram();
        glAttachShader(programId, vs);
        glAttachShader(programId, fs);
        glLinkProgram(programId);
        if (glGetProgrami(programId, GL_LINK_STATUS) == GL_FALSE) {
            String log = glGetProgramInfoLog(programId);
            throw new RuntimeException("Shader link error: " + log);
        }
        glDetachShader(programId, vs);
        glDetachShader(programId, fs);
        glDeleteShader(vs);
        glDeleteShader(fs);
    }

    private static int compile(int type, String src) {
        int id = glCreateShader(type);
        glShaderSource(id, src);
        glCompileShader(id);
        if (glGetShaderi(id, GL_COMPILE_STATUS) == GL_FALSE) {
            String log = glGetShaderInfoLog(id);
            throw new RuntimeException("Shader compile error (" + (type == GL_VERTEX_SHADER ? "VS" : "FS") + "): " + log);
        }
        return id;
    }

    public void use() {
        glUseProgram(programId);
    }

    private int loc(String name) {
        return uniformCache.computeIfAbsent(name, n -> glGetUniformLocation(programId, n));
    }

    public void setInt(String name, int v) {
        int l = loc(name);
        if (l >= 0) glUniform1i(l, v);
    }

    public void setFloat(String name, float v) {
        int l = loc(name);
        if (l >= 0) glUniform1f(l, v);
    }

    public void setVec2(String name, float x, float y) {
        int l = loc(name);
        if (l >= 0) glUniform2f(l, x, y);
    }

    public void setVec2(String name, Vector2f v) {
        setVec2(name, v.x, v.y);
    }

    public void setVec3(String name, float x, float y, float z) {
        int l = loc(name);
        if (l >= 0) glUniform3f(l, x, y, z);
    }

    public void setVec3(String name, Vector3f v) {
        setVec3(name, v.x, v.y, v.z);
    }

    public void setVec4(String name, float x, float y, float z, float w) {
        int l = loc(name);
        if (l >= 0) glUniform4f(l, x, y, z, w);
    }

    public void setMat4(String name, Matrix4f mat) {
        int l = loc(name);
        if (l >= 0) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                FloatBuffer fb = stack.mallocFloat(16);
                mat.get(fb);
                glUniformMatrix4fv(l, false, fb);
            }
        }
    }

    @Override
    public void close() {
        glDeleteProgram(programId);
    }
}
