package com.lumiere.vr;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Surface;
import android.view.View;
import android.widget.FrameLayout;

import com.lumiere.vr.audio.ImaxSpatialAudio;
import com.lumiere.vr.math.Math3D.Vec3;
import com.lumiere.vr.media.AndroidMediaDecoder;

import java.util.Locale;

/**
 * Lumière VR Cinema — Android Entry Activity.
 */
public class MainActivity extends Activity {

    private static final int REQ_OPEN_MEDIA = 1001;

    private ImaxSpatialAudio spatialAudio;
    private AndroidMediaDecoder mediaDecoder;
    private CinemaGLSurfaceView glView;
    private HudOverlayView hudView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        hideSystemUI();

        spatialAudio = new ImaxSpatialAudio();
        spatialAudio.init();
        mediaDecoder = new AndroidMediaDecoder(this, spatialAudio);

        FrameLayout root = new FrameLayout(this);

        hudView = new HudOverlayView(this, new HudOverlayView.Callbacks() {
            @Override public void onTogglePlay() {
                if (glView.isUsingDemo()) {
                    glView.getDemoReel().playing = !glView.getDemoReel().playing;
                    hudView.isPlaying = glView.getDemoReel().playing;
                } else {
                    boolean next = !mediaDecoder.isPlaying();
                    mediaDecoder.setPlaying(next);
                    hudView.isPlaying = next;
                }
                hudView.wakeHud();
            }
            @Override public void onSeekDelta(double d) {
                if (glView.isUsingDemo()) {
                    glView.getDemoReel().currentTime = (glView.getDemoReel().currentTime + d + 90.0) % 90.0;
                } else {
                    mediaDecoder.seekTo(mediaDecoder.getCurrentTime() + d);
                }
            }
            @Override public void onSeekFraction(double f) {
                if (glView.isUsingDemo()) glView.getDemoReel().currentTime = f * 90.0;
                else if (mediaDecoder.getDuration() > 0) mediaDecoder.seekTo(f * mediaDecoder.getDuration());
            }
            @Override public void onOpenMedia() { openMediaPicker(); }
            @Override public void onToggleVR() {
                glView.setVrMode(!glView.isVrMode());
                hudView.vrActive = glView.isVrMode();
                hudView.gyroActive = glView.isGyroEnabled();
            }
            @Override public void onToggleGyro() {
                glView.setGyroEnabled(!glView.isGyroEnabled());
                hudView.gyroActive = glView.isGyroEnabled();
            }
            @Override public void onToggleMute() { spatialAudio.setVolume(hudView.volumeVal, hudView.isMuted); }
            @Override public void onVolumeChange(float v) { spatialAudio.setVolume(v, v == 0f); }
            @Override public void onReflectionChange(float v) { glView.setReflectionIntensity(v); }
            @Override public void onAmbientChange(float v) { glView.setHouseLights(v); }
            @Override public void onCurveChange(float v) { glView.setScreenCurve(v); }
            @Override public void onEnvironmentChange(String key) { glView.switchEnvironment(key); }
            @Override public void onAudioModeChange(ImaxSpatialAudio.Mode mode) { spatialAudio.setMode(mode); }
            @Override public void onSeatHeightChange(float m) { glView.setSeatHeight(m); }
            @Override public void onSeatPick(int r, int c) { glView.moveToExactSeat(r, c); }
            @Override public void onSeatChange(String p) { glView.moveToSeat(p); }
            @Override public void onRecenter() { glView.recenter(); }
        });

        glView = new CinemaGLSurfaceView(this, spatialAudio, mediaDecoder, new CinemaGLSurfaceView.FrameListener() {
            @Override public void onFrameTick(double curTime, double durTime, Vec3 avgColor) {
                hudView.setAdaptiveLuminance(avgColor);
                hudView.updateTime(curTime, durTime);
            }
            @Override public void onVideoSurfaceReady(Surface surface) {
                mediaDecoder.setVideoSurface(surface);
            }
        });

        root.addView(glView);
        root.addView(hudView);
        setContentView(root);
    }

    private void openMediaPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{ "video/*", "audio/*" });
        startActivityForResult(intent, REQ_OPEN_MEDIA);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OPEN_MEDIA && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            String name = queryDisplayName(uri);
            new Thread(() -> {
                try {
                    AndroidMediaDecoder.MediaInfo info = mediaDecoder.open(uri, name);
                    glView.setUsingDemo(false, info.isAudioOnly);
                    if (info.isAudioOnly && info.audioMeta != null) {
                        glView.getMusicVisualizer().setTrack(info.audioMeta);
                        hudView.movieTitle = info.audioMeta.title;
                        hudView.movieSpecs = info.audioMeta.artist + " · IMAX Spatial Audio";
                        hudView.resBadge = "HI-RES";
                    } else {
                        hudView.movieTitle = name;
                        hudView.movieSpecs = info.videoWidth + " × " + info.videoHeight + " · Real-time Wall GI";
                        hudView.resBadge = info.videoWidth >= 3800 ? "4K UHD" : "HD";
                    }
                    hudView.isPlaying = true;
                    hudView.wakeHud();
                } catch (Exception e) {
                    hudView.movieTitle = name;
                    hudView.movieSpecs = "Error: " + e.getMessage();
                    hudView.resBadge = "ERR";
                }
            }).start();
        }
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{ OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {}
        String p = uri.getLastPathSegment();
        return p != null ? p : "Media";
    }

    private void hideSystemUI() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        );
    }

    @Override protected void onPause() { super.onPause(); glView.onPause(); }
    @Override protected void onResume() { super.onResume(); glView.onResume(); hideSystemUI(); }
    @Override protected void onDestroy() { super.onDestroy(); mediaDecoder.stop(); spatialAudio.close(); }
}
