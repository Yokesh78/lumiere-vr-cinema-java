package com.lumiere.vr;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.opengl.GLES11Ext;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;

import com.lumiere.vr.audio.ImaxSpatialAudio;
import com.lumiere.vr.cinema.*;
import com.lumiere.vr.math.Math3D.Mat4;
import com.lumiere.vr.math.Math3D.Vec3;
import com.lumiere.vr.media.AndroidMediaDecoder;
import com.lumiere.vr.motion.Spring;

import java.util.LinkedHashMap;
import java.util.Map;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * OpenGL ES 3.0 3D Cinema Viewport with Touch Free-Look, Pinch FOV,
 * Gyroscope Head Tracking, and Side-by-Side Stereo VR Mode.
 */
public class CinemaGLSurfaceView extends GLSurfaceView implements GLSurfaceView.Renderer, SensorEventListener {

    public interface FrameListener {
        void onFrameTick(double curTime, double durTime, Vec3 avgColor);
        void onVideoSurfaceReady(Surface surface);
    }

    private final ImaxSpatialAudio spatialAudio;
    private final AndroidMediaDecoder mediaDecoder;
    private final FrameListener listener;

    private CinemaScene3D scene3D;
    private ReflectionPipeline reflectionPipeline;
    private final Map<String, Environment> environments = new LinkedHashMap<>();
    private Environment activeEnv;

    private DemoReel demoReel;
    private MusicVisualizer musicVisualizer;
    private int oesTexId = 0;
    private SurfaceTexture videoSurfaceTexture;
    private Surface videoSurface;

    private volatile boolean usingDemo = true;
    private volatile boolean playingAudio = false;
    private volatile boolean vrMode = false;
    private volatile boolean gyroEnabled = false;

    private int viewW = 1280, viewH = 720;
    private long lastNs = System.nanoTime();

    // Seat & Look Springs
    private final Vec3 currentSeatPos = new Vec3(TheatreBuilder.SEAT_SWEET);
    private float seatHeightOffset = 0f;
    private final Spring seatXSpring = new Spring(TheatreBuilder.SEAT_SWEET.x, 1.0, 0.45);
    private final Spring seatYSpring = new Spring(TheatreBuilder.SEAT_SWEET.y, 1.0, 0.45);
    private final Spring seatZSpring = new Spring(TheatreBuilder.SEAT_SWEET.z, 1.0, 0.45);
    private final Spring yawSpring = new Spring(0.0, 1.0, 0.25);
    private final Spring pitchSpring = new Spring(0.04, 1.0, 0.25);
    private final Spring fovSpring = new Spring(62.0, 1.0, 0.30);

    // Touch & Gyro
    private float lastTouchX, lastTouchY;
    private boolean dragging = false;
    private final ScaleGestureDetector scaleDetector;
    private final SensorManager sensorManager;
    private final Sensor rotSensor;
    private volatile float gyroYaw = 0f, gyroPitch = 0f;

    public CinemaGLSurfaceView(Context ctx, ImaxSpatialAudio audio, AndroidMediaDecoder decoder, FrameListener listener) {
        super(ctx);
        this.spatialAudio = audio;
        this.mediaDecoder = decoder;
        this.listener = listener;

        setEGLContextClientVersion(3);
        setRenderer(this);
        setRenderMode(RENDERMODE_CONTINUOUSLY);

        scaleDetector = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                double nextFov = fovSpring.getTarget() / detector.getScaleFactor();
                fovSpring.setTarget(Math.min(Math.max(nextFov, 42.0), 78.0));
                return true;
            }
        });

        sensorManager = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        rotSensor = sensorManager != null ? sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) : null;
    }

    public void setGyroEnabled(boolean enabled) {
        this.gyroEnabled = enabled;
        if (sensorManager != null && rotSensor != null) {
            if (enabled) sensorManager.registerListener(this, rotSensor, SensorManager.SENSOR_DELAY_GAME);
            else sensorManager.unregisterListener(this);
        }
    }

    public boolean isGyroEnabled() { return gyroEnabled; }
    public void setVrMode(boolean vr) { this.vrMode = vr; if (vr && !gyroEnabled) setGyroEnabled(true); }
    public boolean isVrMode() { return vrMode; }
    public void setUsingDemo(boolean demo, boolean isAudio) { this.usingDemo = demo; this.playingAudio = isAudio; }
    public boolean isUsingDemo() { return usingDemo; }
    public DemoReel getDemoReel() { return demoReel; }
    public MusicVisualizer getMusicVisualizer() { return musicVisualizer; }

    public void switchEnvironment(String key) {
        queueEvent(() -> {
            Environment next = environments.get(key);
            if (next != null && next != activeEnv) {
                activeEnv = next;
                reflectionPipeline.screenCenter.set(activeEnv.screenCenter);
                reflectionPipeline.screenHalfSize.set(activeEnv.screenHalfSize);
                spatialAudio.setScreenCenter(activeEnv.screenCenter);
            }
        });
    }

    public void setReflectionIntensity(float v) { queueEvent(() -> { if (reflectionPipeline != null) reflectionPipeline.reflectionIntensity = v; }); }
    public void setHouseLights(float v) { queueEvent(() -> { if (activeEnv != null) activeEnv.setHouseLights(v); }); }
    public void setScreenCurve(float v) { queueEvent(() -> { if (activeEnv != null) activeEnv.setScreenCurve(v); }); }

    public void setSeatHeight(float meters) { seatHeightOffset = meters; updateSeatTarget(); }
    public void moveToSeat(String key) {
        Vec3 t = switch (key) {
            case "front" -> TheatreBuilder.SEAT_FRONT;
            case "balcony" -> TheatreBuilder.SEAT_BALCONY;
            default -> TheatreBuilder.SEAT_SWEET;
        };
        currentSeatPos.set(t);
        updateSeatTarget();
    }
    public void moveToExactSeat(int row, int col) {
        currentSeatPos.set((col - 5.5f) * 1.14f, row * 0.55f + 1.25f, -6.2f + row * 2.55f);
        updateSeatTarget();
    }
    private void updateSeatTarget() {
        seatXSpring.setTarget(currentSeatPos.x);
        seatYSpring.setTarget(currentSeatPos.y + seatHeightOffset);
        seatZSpring.setTarget(currentSeatPos.z);
    }

    public void recenter() {
        yawSpring.setTarget(0.0);
        pitchSpring.setTarget(0.04);
        fovSpring.setTarget(62.0);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaleDetector.onTouchEvent(e);
        if (e.getPointerCount() > 1) { dragging = false; return true; }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> { dragging = true; lastTouchX = e.getX(); lastTouchY = e.getY(); }
            case MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    float dx = e.getX() - lastTouchX, dy = e.getY() - lastTouchY;
                    lastTouchX = e.getX(); lastTouchY = e.getY();
                    yawSpring.setTarget(Math.min(Math.max(yawSpring.getTarget() - dx * 0.0032, -1.1), 1.1));
                    pitchSpring.setTarget(Math.min(Math.max(pitchSpring.getTarget() - dy * 0.0028, -0.45), 0.72));
                }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false;
        }
        return true;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!gyroEnabled || event.sensor.getType() != Sensor.TYPE_ROTATION_VECTOR) return;
        float[] rotMat = new float[9], ori = new float[3];
        SensorManager.getRotationMatrixFromVector(rotMat, event.values);
        SensorManager.remapCoordinateSystem(rotMat, SensorManager.AXIS_X, SensorManager.AXIS_Z, rotMat);
        SensorManager.getOrientation(rotMat, ori);
        gyroYaw = -ori[0];
        gyroPitch = -ori[1];
    }
    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        scene3D = new CinemaScene3D();
        reflectionPipeline = new ReflectionPipeline();
        environments.put("imax", TheatreBuilder.build());
        environments.put("forest", Environments.buildForestEnvironment());
        environments.put("lounge", Environments.buildLoungeEnvironment());
        environments.put("neon", Environments.buildNeonWaveEnvironment());
        activeEnv = environments.get("imax");

        demoReel = new DemoReel();
        musicVisualizer = new MusicVisualizer();

        int[] tex = new int[1];
        GLES30.glGenTextures(1, tex, 0);
        oesTexId = tex[0];
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);

        videoSurfaceTexture = new SurfaceTexture(oesTexId);
        videoSurface = new Surface(videoSurfaceTexture);
        if (listener != null) listener.onVideoSurfaceReady(videoSurface);
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        viewW = Math.max(1, width);
        viewH = Math.max(1, height);
        GLES30.glViewport(0, 0, viewW, viewH);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        long nowNs = System.nanoTime();
        double dt = Math.min(Math.max((nowNs - lastNs) / 1_000_000_000.0, 0.0001), 0.05);
        lastNs = nowNs;
        float elapsed = nowNs / 1_000_000_000.0f;

        int activeTex;
        boolean isOes = false;
        double curTime = 0, durTime = 90;

        if (usingDemo) {
            demoReel.update(dt);
            activeTex = demoReel.getTextureId();
            curTime = demoReel.currentTime; durTime = demoReel.duration;
        } else if (playingAudio) {
            musicVisualizer.update(elapsed, spatialAudio.getSubEnergy());
            activeTex = musicVisualizer.getTextureId();
            curTime = mediaDecoder.getCurrentTime(); durTime = mediaDecoder.getDuration();
        } else {
            videoSurfaceTexture.updateTexImage();
            activeTex = oesTexId;
            isOes = true;
            curTime = mediaDecoder.getCurrentTime(); durTime = mediaDecoder.getDuration();
        }

        reflectionPipeline.update(activeTex, isOes, viewW, viewH);
        activeEnv.updateDynamicLights(elapsed, reflectionPipeline);

        Vec3 camPos = new Vec3(seatXSpring.step(dt) == 0 ? 0 : seatXSpring.getValueF(),
                               seatYSpring.step(dt) == 0 ? 0 : seatYSpring.getValueF(),
                               seatZSpring.step(dt) == 0 ? 0 : seatZSpring.getValueF());
        float yaw = (float) yawSpring.step(dt) + (gyroEnabled ? gyroYaw * 0.65f : 0f);
        float pitch = (float) pitchSpring.step(dt) + (gyroEnabled ? gyroPitch * 0.45f : 0f);
        float fov = (float) fovSpring.step(dt);

        Vec3 fwd = new Vec3(
            (float) (-Math.sin(yaw) * Math.cos(pitch)),
            (float) Math.sin(pitch),
            (float) (-Math.cos(yaw) * Math.cos(pitch))
        ).normalize();
        Vec3 up = new Vec3(0f, 1f, 0f);
        Vec3 right = new Vec3();
        fwd.cross(up, right).normalize();
        spatialAudio.updateListener(camPos, fwd, up);

        GLES30.glClearColor(activeEnv.backgroundColor.x, activeEnv.backgroundColor.y, activeEnv.backgroundColor.z, 1.0f);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);

        if (vrMode) {
            // Side-by-side Stereo VR rendering (Left Eye + Right Eye with 64mm IPD)
            int halfW = viewW / 2;
            float aspect = (float) halfW / Math.max(viewH, 1);
            for (int eye = 0; eye < 2; eye++) {
                float eyeOffset = (eye == 0 ? -0.032f : 0.032f);
                Vec3 eyePos = new Vec3(camPos).add(new Vec3(right).mul(eyeOffset));
                Mat4 proj = new Mat4().perspective(fov, aspect, 0.1f, 80f);
                Mat4 view = new Mat4().lookAt(eyePos, new Vec3(eyePos).add(fwd), up);
                Mat4 vp = new Mat4(); proj.mul(view, vp);
                GLES30.glViewport(eye * halfW, 0, halfW, viewH);
                scene3D.renderEnvironment(activeEnv, vp, eyePos, reflectionPipeline, activeTex, isOes, elapsed);
            }
        } else {
            Mat4 proj = new Mat4().perspective(fov, (float) viewW / Math.max(viewH, 1), 0.1f, 80f);
            Mat4 view = new Mat4().lookAt(camPos, new Vec3(camPos).add(fwd), up);
            Mat4 vp = new Mat4(); proj.mul(view, vp);
            GLES30.glViewport(0, 0, viewW, viewH);
            scene3D.renderEnvironment(activeEnv, vp, camPos, reflectionPipeline, activeTex, isOes, elapsed);
        }

        if (listener != null) {
            listener.onFrameTick(curTime, durTime, reflectionPipeline.averageColor);
        }
    }
}
