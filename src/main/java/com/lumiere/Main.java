package com.lumiere;

import com.lumiere.audio.ImaxSpatialAudio;
import com.lumiere.cinema.*;
import com.lumiere.media.FfmpegMediaDecoder;
import com.lumiere.motion.Spring;
import com.lumiere.ui.HudController;
import com.lumiere.ui.LiquidGlassRenderer;
import com.lumiere.vr.OpenXRManager;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.nanovg.NanoVGGL3;
import org.lwjgl.util.nfd.NFDFilterItem;
import org.lwjgl.util.nfd.NativeFileDialog;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static org.lwjgl.glfw.Callbacks.glfwFreeCallbacks;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.nanovg.NanoVG.nvgCreateFont;
import static org.lwjgl.nanovg.NanoVGGL3.NVG_ANTIALIAS;
import static org.lwjgl.nanovg.NanoVGGL3.NVG_STENCIL_STROKES;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.system.MemoryUtil.*;

/**
 * Lumière VR Cinema — Java / LWJGL 3 / OpenGL 3.3 / OpenAL Soft HRTF / OpenXR Edition.
 */
public class Main {

    private long window;
    private long nvg;
    private String fontFamily = "sans";

    private int winW = 1440;
    private int winH = 900;
    private boolean fullscreen = false;
    private int savedX, savedY, savedW = 1440, savedH = 900;

    // Subsystems
    private CinemaScene3D scene3D;
    private ReflectionPipeline reflectionPipeline;
    private final Map<String, Environment> environments = new LinkedHashMap<>();
    private Environment activeEnv;
    private String activeEnvKey = "imax";

    private DemoReel demoReel;
    private MusicVisualizer musicVisualizer;
    private FfmpegMediaDecoder mediaDecoder;
    private ImaxSpatialAudio spatialAudio;
    private OpenXRManager xrManager;
    private VrSpatialPanel vrPanel;
    private LiquidGlassRenderer glassRenderer;
    private HudController hud;

    // Video OpenGL texture
    private int videoTexId = 0;
    private int videoTexW = 0, videoTexH = 0;
    private ByteBuffer videoUploadBuf = null;

    // Playback state
    private boolean usingDemo = true;
    private boolean playingAudio = false;
    private float userVolume = 0.85f;
    private boolean isMuted = false;

    // Seat & Look Springs
    private final Vector3f currentSeatPos = new Vector3f(TheatreBuilder.SEAT_SWEET);
    private float seatHeightOffset = 0f;
    private final Spring seatXSpring = new Spring(TheatreBuilder.SEAT_SWEET.x, 1.0, 0.45);
    private final Spring seatYSpring = new Spring(TheatreBuilder.SEAT_SWEET.y, 1.0, 0.45);
    private final Spring seatZSpring = new Spring(TheatreBuilder.SEAT_SWEET.z, 1.0, 0.45);
    private final Spring yawSpring = new Spring(0.0, 1.0, 0.25);
    private final Spring pitchSpring = new Spring(0.04, 1.0, 0.25);
    private final Spring fovSpring = new Spring(62.0, 1.0, 0.30);

    // Input state
    private boolean isLooking = false;
    private double lastPtrX = 0, lastPtrY = 0;

    public static void main(String[] args) {
        new Main().run();
    }

    public void run() {
        initWindow();
        initSubsystems();
        loop();
        cleanup();
    }

    private void initWindow() {
        GLFWErrorCallback.createPrint(System.err).set();
        if (!glfwInit()) throw new IllegalStateException("Unable to initialize GLFW");

        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
        glfwWindowHint(GLFW_SAMPLES, 4);

        window = glfwCreateWindow(winW, winH, "Lumière VR Cinema", NULL, NULL);
        if (window == NULL) throw new RuntimeException("Failed to create GLFW window");

        glfwSetWindowSizeLimits(window, 1024, 640, GLFW_DONT_CARE, GLFW_DONT_CARE);

        GLFWVidMode vid = glfwGetVideoMode(glfwGetPrimaryMonitor());
        if (vid != null) {
            glfwSetWindowPos(window, (vid.width() - winW) / 2, (vid.height() - winH) / 2);
        }

        glfwMakeContextCurrent(window);
        glfwSwapInterval(1);
        GL.createCapabilities();

        nvg = NanoVGGL3.nvgCreate(NVG_ANTIALIAS | NVG_STENCIL_STROKES);
        loadSystemFont();

        NativeFileDialog.NFD_Init();
        bindInputCallbacks();
    }

    private void loadSystemFont() {
        String[] candidates = {
            "C:\\Windows\\Fonts\\segoeui.ttf",
            "C:\\Windows\\Fonts\\arial.ttf",
            "C:\\Windows\\Fonts\\calibri.ttf"
        };
        for (String path : candidates) {
            if (Files.isRegularFile(Paths.get(path))) {
                int id = nvgCreateFont(nvg, "sans", path);
                if (id >= 0) {
                    fontFamily = "sans";
                    return;
                }
            }
        }
    }

    private void initSubsystems() {
        scene3D = new CinemaScene3D();
        reflectionPipeline = new ReflectionPipeline();

        environments.put("imax", TheatreBuilder.build());
        environments.put("forest", Environments.buildForestEnvironment());
        environments.put("lounge", Environments.buildLoungeEnvironment());
        environments.put("neon", Environments.buildNeonWaveEnvironment());
        activeEnv = environments.get("imax");

        demoReel = new DemoReel();
        musicVisualizer = new MusicVisualizer();

        spatialAudio = new ImaxSpatialAudio();
        spatialAudio.init();
        spatialAudio.setVolume(userVolume, isMuted);

        mediaDecoder = new FfmpegMediaDecoder();
        mediaDecoder.setAudioConsumer(new FfmpegMediaDecoder.AudioFrameConsumer() {
            @Override public void onAudioFrames(float[] frames, int count) {
                spatialAudio.processAndQueue(frames, count);
            }
            @Override public boolean hasBufferSpace() {
                return spatialAudio.hasBufferSpace();
            }
        });

        xrManager = new OpenXRManager();
        vrPanel = new VrSpatialPanel(new VrSpatialPanel.Callbacks() {
            @Override public void onTogglePlay() { togglePlay(); }
            @Override public void onSeekDelta(double d) { seekDelta(d); }
            @Override public void onSeekFraction(double f) { seekFraction(f); }
            @Override public void onExitVR() { toggleVR(); }
        });

        glassRenderer = new LiquidGlassRenderer();
        hud = new HudController(new HudController.Callbacks() {
            @Override public void onTogglePlay() { togglePlay(); }
            @Override public void onSeekDelta(double d) { seekDelta(d); }
            @Override public void onSeekFraction(double f) { seekFraction(f); }
            @Override public void onOpenMovie() { openMediaDialog(); }
            @Override public void onToggleVR() { toggleVR(); }
            @Override public void onToggleMute() {
                isMuted = !isMuted;
                spatialAudio.setVolume(userVolume, isMuted);
            }
            @Override public void onVolumeChange(float v) {
                userVolume = v;
                isMuted = (v == 0f);
                spatialAudio.setVolume(userVolume, isMuted);
            }
            @Override public void onReflectionChange(float v) { reflectionPipeline.reflectionIntensity = v; }
            @Override public void onAmbientChange(float v) { activeEnv.setHouseLights(v); }
            @Override public void onCurveChange(float v) { activeEnv.setScreenCurve(v); }
            @Override public void onEnvironmentChange(String key) { switchEnvironment(key); }
            @Override public void onAudioModeChange(ImaxSpatialAudio.Mode mode) { spatialAudio.setMode(mode); }
            @Override public void onSeatHeightChange(float meters) { seatHeightOffset = meters; updateSeatTarget(); }
            @Override public void onSeatPick(int row, int col) { moveToExactSeat(row, col); }
            @Override public void onSeatChange(String preset) { moveToSeat(preset); }
            @Override public void onRecenter() { recenterView(); }
            @Override public void onToggleFullscreen() { toggleFullscreen(); }
        });
        hud.setVRStatus(xrManager.isSupported(), false);
    }

    private void bindInputCallbacks() {
        glfwSetFramebufferSizeCallback(window, (win, w, h) -> {
            if (w > 0 && h > 0) {
                winW = w;
                winH = h;
                glViewport(0, 0, w, h);
            }
        });

        glfwSetCursorPosCallback(window, (win, xpos, ypos) -> {
            float mx = (float) xpos, my = (float) ypos;
            if (hud != null && hud.onPointerMove(mx, my)) return;
            if (isLooking) {
                double dx = xpos - lastPtrX;
                double dy = ypos - lastPtrY;
                lastPtrX = xpos;
                lastPtrY = ypos;
                yawSpring.setTarget(Math.min(Math.max(yawSpring.getTarget() - dx * 0.0026, -1.1), 1.1));
                pitchSpring.setTarget(Math.min(Math.max(pitchSpring.getTarget() - dy * 0.0024, -0.45), 0.72));
            }
        });

        glfwSetMouseButtonCallback(window, (win, button, action, mods) -> {
            if (button != GLFW_MOUSE_BUTTON_LEFT) return;
            double[] px = new double[1], py = new double[1];
            glfwGetCursorPos(win, px, py);
            float mx = (float) px[0], my = (float) py[0];
            if (action == GLFW_PRESS) {
                if (hud != null && hud.onPointerDown(mx, my)) return;
                isLooking = true;
                lastPtrX = px[0];
                lastPtrY = py[0];
            } else if (action == GLFW_RELEASE) {
                if (hud != null) hud.onPointerUp();
                isLooking = false;
            }
        });

        glfwSetScrollCallback(window, (win, xoff, yoff) -> {
            fovSpring.setTarget(Math.min(Math.max(fovSpring.getTarget() - yoff * 2.5, 42.0), 78.0));
        });

        glfwSetKeyCallback(window, (win, key, scancode, action, mods) -> {
            if (action != GLFW_PRESS) return;
            switch (key) {
                case GLFW_KEY_SPACE -> togglePlay();
                case GLFW_KEY_LEFT -> seekDelta(-10);
                case GLFW_KEY_RIGHT -> seekDelta(10);
                case GLFW_KEY_R -> recenterView();
                case GLFW_KEY_F -> toggleFullscreen();
            }
        });

        glfwSetDropCallback(window, (win, count, names) -> {
            if (count > 0) {
                String pathStr = org.lwjgl.glfw.GLFWDropCallback.getName(names, 0);
                loadMediaFile(Paths.get(pathStr));
            }
        });
    }

    private void openMediaDialog() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            NFDFilterItem.Buffer filters = NFDFilterItem.malloc(2, stack);
            filters.get(0).name(stack.UTF8("4K Movies & Audio")).spec(stack.UTF8("mp4,mkv,webm,mov,m4v,avi,flac,wav,mp3,m4a,aac,ogg,opus"));
            filters.get(1).name(stack.UTF8("Hi-Res Audio")).spec(stack.UTF8("flac,wav,mp3,m4a,aac,ogg,opus"));
            PointerBuffer outPath = stack.mallocPointer(1);
            int res = NativeFileDialog.NFD_OpenDialog(outPath, filters, (String) null);
            if (res == NativeFileDialog.NFD_OKAY) {
                String selected = outPath.getStringUTF8(0);
                NativeFileDialog.NFD_FreePath(outPath.get(0));
                loadMediaFile(Paths.get(selected));
            }
        }
    }

    private void loadMediaFile(Path path) {
        try {
            spatialAudio.flushBuffers();
            FfmpegMediaDecoder.MediaInfo info = mediaDecoder.open(path);
            usingDemo = false;
            demoReel.playing = false;
            playingAudio = info.isAudioOnly;
            spatialAudio.setVolume(userVolume, isMuted);

            String fileName = path.getFileName().toString();
            if (playingAudio) {
                musicVisualizer.setTrack(info.audioMeta);
                String ext = fileName.contains(".") ? fileName.substring(fileName.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT) : "AUDIO";
                String specs = info.audioMeta.artist + (info.audioMeta.album != null && !info.audioMeta.album.isEmpty() ? " · " + info.audioMeta.album : "") + " · IMAX Spatial Audio";
                hud.setMovieInfo(info.audioMeta.title, specs, ext);
                hud.setPlaying(true);
                vrPanel.updateState(info.audioMeta.title, true, 0f, "00:00 / " + HudController.formatTime(info.durationSec));
            } else {
                String badge = info.videoWidth >= 3800 ? "4K UHD" : (info.videoWidth >= 1900 ? "1080p" : "HD");
                hud.setMovieInfo(fileName, info.videoWidth + " × " + info.videoHeight + " · Real-time Wall GI", badge);
                hud.setPlaying(true);
                vrPanel.updateState(fileName, true, 0f, "00:00 / " + HudController.formatTime(info.durationSec));
            }
        } catch (Exception e) {
            hud.setMovieInfo(path.getFileName().toString(), "Playback error: " + e.getMessage(), "ERR");
            hud.setPlaying(false);
        }
    }

    private void switchEnvironment(String key) {
        Environment next = environments.get(key);
        if (next == null || next == activeEnv) return;
        activeEnv = next;
        activeEnvKey = key;
        reflectionPipeline.screenCenter.set(activeEnv.screenCenter);
        reflectionPipeline.screenHalfSize.set(activeEnv.screenHalfSize);
        spatialAudio.setScreenCenter(activeEnv.screenCenter);
        activeEnv.setHouseLights(hud.ambientVal);
        activeEnv.setScreenCurve(hud.curveVal);
    }

    private void togglePlay() {
        if (usingDemo) {
            demoReel.playing = !demoReel.playing;
            hud.setPlaying(demoReel.playing);
            vrPanel.playing = demoReel.playing;
        } else {
            boolean next = !mediaDecoder.isPlaying();
            mediaDecoder.setPlaying(next);
            spatialAudio.setPaused(!next);
            hud.setPlaying(next);
            vrPanel.playing = next;
        }
    }

    private void seekDelta(double deltaSec) {
        if (usingDemo) {
            demoReel.currentTime = (demoReel.currentTime + deltaSec + demoReel.duration) % demoReel.duration;
        } else {
            spatialAudio.flushBuffers();
            mediaDecoder.seekTo(mediaDecoder.getCurrentTime() + deltaSec);
        }
    }

    private void seekFraction(double frac) {
        if (usingDemo) {
            demoReel.currentTime = frac * demoReel.duration;
        } else if (mediaDecoder.getDuration() > 0) {
            spatialAudio.flushBuffers();
            mediaDecoder.seekTo(frac * mediaDecoder.getDuration());
        }
    }

    private void updateSeatTarget() {
        seatXSpring.setTarget(currentSeatPos.x);
        seatYSpring.setTarget(currentSeatPos.y + seatHeightOffset);
        seatZSpring.setTarget(currentSeatPos.z);
    }

    private void moveToSeat(String seatKey) {
        Vector3f target = switch (seatKey) {
            case "front" -> TheatreBuilder.SEAT_FRONT;
            case "balcony" -> TheatreBuilder.SEAT_BALCONY;
            default -> TheatreBuilder.SEAT_SWEET;
        };
        currentSeatPos.set(target);
        updateSeatTarget();
    }

    private void moveToExactSeat(int row, int col) {
        float seatX = (col - 5.5f) * 1.14f;
        float rowY = row * 0.55f + 1.25f;
        float rowZ = -6.2f + row * 2.55f;
        currentSeatPos.set(seatX, rowY, rowZ);
        updateSeatTarget();
    }

    private void recenterView() {
        yawSpring.setTarget(0.0);
        pitchSpring.setTarget(0.04);
        fovSpring.setTarget(62.0);
    }

    private void toggleFullscreen() {
        fullscreen = !fullscreen;
        if (fullscreen) {
            int[] wx = new int[1], wy = new int[1], ww = new int[1], wh = new int[1];
            glfwGetWindowPos(window, wx, wy);
            glfwGetWindowSize(window, ww, wh);
            savedX = wx[0]; savedY = wy[0]; savedW = ww[0]; savedH = wh[0];
            long mon = glfwGetPrimaryMonitor();
            GLFWVidMode mode = glfwGetVideoMode(mon);
            if (mode != null) {
                glfwSetWindowMonitor(window, mon, 0, 0, mode.width(), mode.height(), mode.refreshRate());
            }
        } else {
            glfwSetWindowMonitor(window, NULL, savedX, savedY, savedW, savedH, 0);
        }
    }

    private void toggleVR() {
        if (xrManager.isActive()) {
            xrManager.endSession();
            vrPanel.setInVR(false);
            hud.setVRStatus(xrManager.isSupported(), false);
            return;
        }
        if (!xrManager.isSupported()) {
            hud.setMovieInfo(hud.movieTitle, "No VR headset detected — Desktop 3D Cinema active", hud.resBadge);
            return;
        }
        if (xrManager.startSession(window)) {
            vrPanel.setInVR(true);
            hud.setVRStatus(true, true);
        }
    }

    private void uploadVideoFrame(FfmpegMediaDecoder.VideoFrame frame) {
        if (frame == null) return;
        if (videoTexId == 0 || videoTexW != frame.width || videoTexH != frame.height) {
            if (videoTexId != 0) glDeleteTextures(videoTexId);
            if (videoUploadBuf != null) memFree(videoUploadBuf);
            videoTexW = frame.width;
            videoTexH = frame.height;
            videoUploadBuf = memAlloc(videoTexW * videoTexH * 4);
            videoTexId = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, videoTexId);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, videoTexW, videoTexH, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        }
        videoUploadBuf.clear();
        videoUploadBuf.put(frame.rgba).flip();
        glBindTexture(GL_TEXTURE_2D, videoTexId);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, videoTexW, videoTexH, GL_RGBA, GL_UNSIGNED_BYTE, videoUploadBuf);
    }

    private void loop() {
        double prevTime = glfwGetTime();
        Matrix4f proj = new Matrix4f();
        Matrix4f view = new Matrix4f();
        Matrix4f viewProj = new Matrix4f();
        Quaternionf camQuat = new Quaternionf();
        Vector3f camPos = new Vector3f();
        Vector3f camFwd = new Vector3f();
        Vector3f camUp = new Vector3f();

        while (!glfwWindowShouldClose(window)) {
            double now = glfwGetTime();
            double dt = Math.min(Math.max(now - prevTime, 0.0001), 0.05);
            prevTime = now;

            glfwPollEvents();
            mediaDecoder.updateClock();

            // 1. Update Active Screen Texture
            int activeTexId;
            boolean flipScreenY = false;
            if (usingDemo) {
                demoReel.update(dt, nvg, 0, winW, winH);
                activeTexId = demoReel.getTextureId();
                hud.updateTime(demoReel.currentTime, demoReel.duration);
                vrPanel.updateState(hud.movieTitle, demoReel.playing,
                    (float) (demoReel.currentTime / demoReel.duration),
                    HudController.formatTime(demoReel.currentTime) + " / " + HudController.formatTime(demoReel.duration));
            } else if (playingAudio) {
                musicVisualizer.update(nvg, fontFamily, now, spatialAudio.getSubEnergy(), 0, winW, winH);
                activeTexId = musicVisualizer.getTextureId();
                double cur = mediaDecoder.getCurrentTime(), dur = mediaDecoder.getDuration();
                hud.updateTime(cur, dur);
                vrPanel.updateState(hud.movieTitle, mediaDecoder.isPlaying(),
                    dur > 0 ? (float) (cur / dur) : 0f,
                    HudController.formatTime(cur) + " / " + HudController.formatTime(dur));
            } else {
                FfmpegMediaDecoder.VideoFrame vf = mediaDecoder.pollFrameForCurrentTime();
                if (vf != null) uploadVideoFrame(vf);
                activeTexId = videoTexId != 0 ? videoTexId : demoReel.getTextureId();
                flipScreenY = (videoTexId != 0);
                double cur = mediaDecoder.getCurrentTime(), dur = mediaDecoder.getDuration();
                hud.updateTime(cur, dur);
                vrPanel.updateState(hud.movieTitle, mediaDecoder.isPlaying(),
                    dur > 0 ? (float) (cur / dur) : 0f,
                    HudController.formatTime(cur) + " / " + HudController.formatTime(dur));
            }

            // 2. Real-time Wall Reflections & Dynamic Lights
            reflectionPipeline.update(activeTexId, 0, winW, winH);
            activeEnv.updateDynamicLights((float) now, reflectionPipeline);
            glassRenderer.setAdaptiveLuminance(reflectionPipeline.averageColor);

            // 3. Step Seat & Camera Springs + Zero-Lag Head Tracking
            camPos.set(seatXSpring.step(dt), seatYSpring.step(dt), seatZSpring.step(dt));
            float yaw = (float) yawSpring.step(dt);
            float pitch = (float) pitchSpring.step(dt);
            float fov = (float) fovSpring.step(dt);

            camQuat.identity().rotateY(yaw).rotateX(pitch);
            camQuat.transform(new Vector3f(0f, 0f, -1f), camFwd);
            camQuat.transform(new Vector3f(0f, 1f, 0f), camUp);

            spatialAudio.updateListener(camPos, camFwd, camUp);

            proj.identity().perspective((float) Math.toRadians(fov), (float) winW / Math.max(winH, 1), 0.1f, 80f);
            view.identity().lookAt(camPos, new Vector3f(camPos).add(camFwd), camUp);
            proj.mul(view, viewProj);

            // 4. Render 3D Cinema Environment
            glViewport(0, 0, winW, winH);
            scene3D.renderEnvironment(activeEnv, viewProj, camPos, reflectionPipeline, activeTexId, flipScreenY, (float) now);

            if (vrPanel.isShowing()) {
                vrPanel.renderIfNeeded(nvg, fontFamily, 0, winW, winH);
                vrPanel.draw3D(viewProj, new Matrix4f().translation(camPos));
            }

            // 5. Render Liquid Glass Backdrop + HUD
            hud.step(dt);
            glassRenderer.captureAndBlurBackdrop(winW, winH);
            hud.render(winW, winH, nvg, fontFamily, glassRenderer);

            glfwSwapBuffers(window);
        }
    }

    private void cleanup() {
        mediaDecoder.close();
        spatialAudio.close();
        xrManager.close();
        vrPanel.close();
        demoReel.close();
        musicVisualizer.close();
        reflectionPipeline.close();
        for (Environment env : environments.values()) env.close();
        scene3D.close();
        glassRenderer.close();
        if (videoTexId != 0) glDeleteTextures(videoTexId);
        if (videoUploadBuf != null) memFree(videoUploadBuf);
        NanoVGGL3.nvgDelete(nvg);
        NativeFileDialog.NFD_Quit();
        glfwFreeCallbacks(window);
        glfwDestroyWindow(window);
        glfwTerminate();
    }
}
