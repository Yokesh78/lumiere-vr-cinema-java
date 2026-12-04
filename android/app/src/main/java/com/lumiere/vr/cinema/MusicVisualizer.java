package com.lumiere.vr.cinema;

import android.graphics.*;
import android.opengl.GLES30;
import android.opengl.GLUtils;
import com.lumiere.vr.media.AudioMetadataParser;

/**
 * Apple Music-style centered Album Art + Ambient Blurred Mesh Background (1280x720 GL texture).
 */
public class MusicVisualizer {
    public static final int WIDTH = 1280;
    public static final int HEIGHT = 720;

    private final Bitmap bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
    private final Canvas canvas = new Canvas(bitmap);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int textureId;

    private String title = "Now Playing";
    private String artist = "Unknown Artist";
    private String album = "Lossless Audio";
    private Bitmap coverBitmap = null;
    private final int[] palette = { Color.rgb(48, 66, 56), Color.rgb(78, 72, 108), Color.rgb(116, 86, 102) };

    public MusicVisualizer() {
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

    public void setTrack(AudioMetadataParser.AudioMeta meta) {
        this.title = meta.title != null ? meta.title : "Now Playing";
        this.artist = meta.artist != null ? meta.artist : "Unknown Artist";
        this.album = meta.album != null ? meta.album : "";
        if (meta.coverBytes != null) {
            coverBitmap = BitmapFactory.decodeByteArray(meta.coverBytes, 0, meta.coverBytes.length);
            if (coverBitmap != null) {
                int w = coverBitmap.getWidth(), h = coverBitmap.getHeight();
                palette[0] = coverBitmap.getPixel(w / 4, h / 4);
                palette[1] = coverBitmap.getPixel(w * 3 / 4, h / 4);
                palette[2] = coverBitmap.getPixel(w / 2, h * 3 / 4);
            }
        } else {
            coverBitmap = null;
            palette[0] = Color.rgb(45, 58, 72);
            palette[1] = Color.rgb(74, 56, 92);
            palette[2] = Color.rgb(92, 68, 76);
        }
    }

    public void update(double nowSec, float subEnergy) {
        float w = WIDTH, h = HEIGHT, t = (float) nowSec * 0.35f;
        canvas.drawColor(Color.rgb(18, 21, 30));

        float[][] blobs = {
            { w * (0.28f + 0.08f * (float) Math.sin(t)), h * 0.38f, w * 0.55f, palette[0] },
            { w * (0.74f + 0.08f * (float) Math.cos(t * 0.9f)), h * 0.44f, w * 0.52f, palette[1] },
            { w * 0.5f, h * (0.72f + 0.06f * (float) Math.sin(t * 1.2f)), w * 0.50f, palette[2] }
        };
        for (float[] b : blobs) {
            int col = (int) b[3];
            int c0 = Color.argb(220, Color.red(col), Color.green(col), Color.blue(col));
            paint.setShader(new RadialGradient(b[0], b[1], b[2], c0, Color.TRANSPARENT, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
        }

        paint.setShader(new RadialGradient(w / 2f, h / 2f, w * 0.68f,
            Color.argb(12, 0, 0, 0), Color.argb(108, 0, 0, 0), Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        float pulse = 1.0f + Math.min(subEnergy, 1.0f) * 0.025f;
        float size = 365f * pulse;
        float x = (w - size) / 2f, y = h * 0.44f - size / 2f;
        RectF rect = new RectF(x, y, x + size, y + size);

        if (coverBitmap != null) {
            Path p = new Path();
            p.addRoundRect(rect, 14f, 14f, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(p);
            canvas.drawBitmap(coverBitmap, null, rect, paint);
            canvas.restore();
        } else {
            paint.setShader(new LinearGradient(x, y, x + size, y + size, Color.rgb(42, 51, 71), Color.rgb(20, 24, 36), Shader.TileMode.CLAMP));
            canvas.drawRoundRect(rect, 14f, 14f, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(3f); paint.setColor(Color.argb(46, 255, 255, 255));
            canvas.drawCircle(w / 2f, y + size / 2f, size * 0.24f, paint);
            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.argb(166, 255, 255, 255));
            canvas.drawCircle(w / 2f, y + size / 2f, size * 0.06f, paint);
        }

        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.5f); paint.setColor(Color.argb(42, 255, 255, 255));
        canvas.drawRoundRect(rect, 14f, 14f, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(Color.argb(245, 255, 255, 255));
        paint.setTextSize(28f);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        canvas.drawText(title.length() > 48 ? title.substring(0, 47) + "…" : title, w / 2f, y + size + 46f, paint);

        paint.setColor(Color.argb(168, 255, 255, 255));
        paint.setTextSize(20f);
        paint.setTypeface(Typeface.DEFAULT);
        String sub = !album.isEmpty() ? artist + " — " + album : artist;
        canvas.drawText(sub.length() > 62 ? sub.substring(0, 61) + "…" : sub, w / 2f, y + size + 76f, paint);

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureId);
        GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bitmap);
    }
}
