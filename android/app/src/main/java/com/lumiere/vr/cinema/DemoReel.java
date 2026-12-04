package com.lumiere.vr.cinema;

import android.graphics.*;
import android.opengl.GLES30;
import android.opengl.GLUtils;

/**
 * 60fps procedural dual-chromatic startup demo reel rendered onto a 1280x720 GL texture.
 */
public class DemoReel {
    public static final int WIDTH = 1280;
    public static final int HEIGHT = 720;

    private final Bitmap bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
    private final Canvas canvas = new Canvas(bitmap);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int textureId;

    public final double duration = 90.0;
    public double currentTime = 0.0;
    public boolean playing = true;

    public DemoReel() {
        int[] tex = new int[1];
        GLES30.glGenTextures(1, tex, 0);
        textureId = tex[0];
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0);
    }

    public int getTextureId() { return textureId; }

    public void update(double dt) {
        if (playing) currentTime = (currentTime + dt) % duration;
        renderFrame((float) currentTime);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId);
        GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bitmap);
    }

    private void renderFrame(float t) {
        float w = WIDTH, h = HEIGHT, phase = t * 0.45f;
        canvas.drawColor(Color.rgb(3, 4, 10));

        // Left warm nebula
        float lx = w * (0.28f + 0.14f * (float) Math.sin(phase));
        float ly = h * (0.48f + 0.12f * (float) Math.cos(phase * 0.8f));
        paint.setShader(new RadialGradient(lx, ly, w * 0.46f,
            new int[]{ Color.argb(242, 255, 118, 48), Color.argb(132, 210, 48, 92), Color.TRANSPARENT },
            new float[]{ 0f, 0.45f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);

        // Right cool nebula
        float rx = w * (0.72f + 0.14f * (float) Math.cos(phase * 0.9f));
        float ry = h * (0.52f + 0.12f * (float) Math.sin(phase * 1.1f));
        paint.setShader(new RadialGradient(rx, ry, w * 0.48f,
            new int[]{ Color.argb(235, 56, 189, 248), Color.argb(122, 59, 130, 246), Color.TRANSPARENT },
            new float[]{ 0f, 0.45f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);

        // Eclipse planet
        float cx = w * 0.5f, cy = h * 0.52f, radius = h * 0.23f;
        paint.setShader(new LinearGradient(cx - radius, cy - radius, cx + radius, cy + radius,
            Color.rgb(15, 23, 42), Color.rgb(2, 3, 7), Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(cx, cy, radius, paint);

        // Rim light
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(5f);
        paint.setShader(new LinearGradient(cx - radius, cy, cx + radius, cy,
            new int[]{ Color.argb(242, 255, 160, 90), Color.argb(217, 255, 255, 255), Color.argb(242, 90, 200, 255) },
            null, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, radius, paint);

        // Anamorphic lens flare bar
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, cy, w, cy,
            new int[]{ Color.TRANSPARENT, Color.argb(41, 255, 190, 140), Color.argb(107, 255, 255, 255), Color.argb(46, 130, 210, 255), Color.TRANSPARENT },
            new float[]{ 0f, 0.35f, 0.5f, 0.65f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRect(0, cy - 3f, w, cy + 3f, paint);

        // Vignette
        paint.setShader(new RadialGradient(cx, cy, w * 0.65f,
            new int[]{ Color.TRANSPARENT, Color.argb(107, 0, 0, 0) },
            new float[]{ 0.34f, 1f }, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
    }
}
