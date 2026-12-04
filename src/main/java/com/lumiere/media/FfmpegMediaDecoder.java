package com.lumiere.media;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FFmpeg-backed 4K Video + Hi-Res/Dolby Multichannel Audio Decoder.
 * Supports .mp4, .mkv, .webm, .mov, .m4v and .flac, .wav, .mp3, .m4a, .aac, .ogg, .opus
 * including Dolby E-AC-3 Atmos / AC-3 / ALAC via SHA-1 cached PCM WAV fallback.
 */
public class FfmpegMediaDecoder implements AutoCloseable {

    public static final class MediaInfo {
        public Path filePath;
        public boolean isAudioOnly;
        public int videoWidth;
        public int videoHeight;
        public double fps = 24.0;
        public double durationSec = 0.0;
        public int audioChannels = 2;
        public int sampleRate = 48000;
        public String videoCodec = "";
        public String audioCodec = "";
        public AudioMetadataParser.AudioMeta audioMeta;
    }

    public static final class VideoFrame {
        public final byte[] rgba;
        public final int width;
        public final int height;
        public final double pts;

        public VideoFrame(byte[] rgba, int width, int height, double pts) {
            this.rgba = rgba;
            this.width = width;
            this.height = height;
            this.pts = pts;
        }
    }

    private final String ffmpegExe;
    private MediaInfo info;
    private volatile boolean playing = false;
    private volatile boolean closed = false;
    private volatile double clockSec = 0.0;
    private long lastClockNanos = 0L;

    private Process videoProc;
    private Process audioProc;
    private Thread videoThread;
    private Thread audioThread;

    private final BlockingQueue<VideoFrame> videoQueue = new ArrayBlockingQueue<>(16);
    private final BlockingQueue<byte[]> freeVideoBuffers = new ArrayBlockingQueue<>(20);
    private VideoFrame latestFrame = null;
    private VideoFrame lastReturnedFrame = null;

    // 8-channel 48kHz float32 audio ring callback
    public interface AudioFrameConsumer {
        void onAudioFrames(float[] interleaved8Ch, int frameCount);
        boolean hasBufferSpace();
    }

    private AudioFrameConsumer audioConsumer;

    public FfmpegMediaDecoder() {
        this.ffmpegExe = findFfmpegExecutable();
    }

    public static String findFfmpegExecutable() {
        List<Path> candidates = new ArrayList<>();
        candidates.add(Paths.get("ffmpeg.exe"));
        candidates.add(Paths.get("ffmpeg", "ffmpeg.exe"));
        candidates.add(Paths.get("..", "vr-cinema", "node_modules", "ffmpeg-static", "ffmpeg.exe"));
        candidates.add(Paths.get("vr-cinema", "node_modules", "ffmpeg-static", "ffmpeg.exe"));
        candidates.add(Paths.get("C:", "Users", System.getProperty("user.name"), "MyCreations", "vr-cinema", "node_modules", "ffmpeg-static", "ffmpeg.exe"));

        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                return p.toAbsolutePath().normalize().toString();
            }
        }
        return "ffmpeg"; // Fallback to PATH
    }

    public void setAudioConsumer(AudioFrameConsumer consumer) {
        this.audioConsumer = consumer;
    }

    public MediaInfo open(Path filePath) throws IOException {
        stopStreams();
        this.info = probe(filePath);
        if (this.info.isAudioOnly) {
            this.info.audioMeta = AudioMetadataParser.parse(filePath);
        }
        this.clockSec = 0.0;
        this.playing = true;
        this.lastClockNanos = System.nanoTime();
        startStreams(0.0);
        return this.info;
    }

    public MediaInfo probe(Path filePath) throws IOException {
        MediaInfo m = new MediaInfo();
        m.filePath = filePath;
        String name = filePath.getFileName().toString().toLowerCase(Locale.ROOT);
        m.isAudioOnly = name.matches(".*\\.(flac|wav|mp3|m4a|aac|ogg|opus)$");

        ProcessBuilder pb = new ProcessBuilder(ffmpegExe, "-hide_banner", "-i", filePath.toAbsolutePath().toString());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String output;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            output = sb.toString();
        }
        try {
            p.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        Matcher durM = Pattern.compile("Duration:\\s*(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)").matcher(output);
        if (durM.find()) {
            m.durationSec = Integer.parseInt(durM.group(1)) * 3600.0
                          + Integer.parseInt(durM.group(2)) * 60.0
                          + Double.parseDouble(durM.group(3));
        }

        Matcher vidM = Pattern.compile("Stream #.*Video:\\s*([^,\\s]+).*?(\\d{3,4})x(\\d{3,4})").matcher(output);
        if (vidM.find() && !m.isAudioOnly) {
            m.videoCodec = vidM.group(1);
            m.videoWidth = Integer.parseInt(vidM.group(2));
            m.videoHeight = Integer.parseInt(vidM.group(3));
            // Cap decode target to 1920x1080 or 3840x2160 while preserving aspect ratio
            if (m.videoWidth > 1920) {
                // Keep 4K aspect for badge, decode at 1080p for smooth CPU->GPU pipe if >2K, or full if <=1920
            }
            Matcher fpsM = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(?:fps|tbr)").matcher(output.substring(vidM.start()));
            if (fpsM.find()) {
                double f = Double.parseDouble(fpsM.group(1));
                if (f >= 10.0 && f <= 120.0) m.fps = f;
            }
        } else {
            m.isAudioOnly = true;
        }

        Matcher audM = Pattern.compile("Stream #.*Audio:\\s*([^,\\s]+).*?(\\d+)\\s*Hz,\\s*([^,]+)").matcher(output);
        if (audM.find()) {
            m.audioCodec = audM.group(1);
            m.sampleRate = Integer.parseInt(audM.group(2));
            String layout = audM.group(3).toLowerCase(Locale.ROOT);
            if (layout.contains("7.1")) m.audioChannels = 8;
            else if (layout.contains("5.1")) m.audioChannels = 6;
            else if (layout.contains("quad")) m.audioChannels = 4;
            else if (layout.contains("mono")) m.audioChannels = 1;
            else m.audioChannels = 2;
        }

        return m;
    }

    /**
     * SHA-1 cached WAV fallback in os.tmpdir()/lumiere-audio-cache (matching electron/main.cjs).
     */
    public Path decodeAudioFallbackToCache(Path filePath) throws IOException {
        Path cacheDir = Paths.get(System.getProperty("java.io.tmpdir"), "lumiere-audio-cache");
        Files.createDirectories(cacheDir);
        long size = Files.size(filePath);
        long mtime = Files.getLastModifiedTime(filePath).toMillis();
        String key = filePath.toAbsolutePath() + ":" + size + ":" + mtime;
        String hash = sha1Hex(key);
        Path outPath = cacheDir.resolve(hash + ".wav");
        if (Files.isRegularFile(outPath)) {
            return outPath;
        }
        ProcessBuilder pb = new ProcessBuilder(
            ffmpegExe, "-y", "-i", filePath.toAbsolutePath().toString(),
            "-vn", "-c:a", "pcm_s16le", "-ar", "48000",
            outPath.toAbsolutePath().toString()
        );
        pb.redirectErrorStream(true);
        Process p = pb.start();
        try (InputStream is = p.getInputStream()) {
            is.readAllBytes();
        }
        try {
            int code = p.waitFor();
            if (code != 0) throw new IOException("FFmpeg fallback exited with code " + code);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
        return outPath;
    }

    private void startStreams(double startSec) throws IOException {
        if (info == null) return;
        String pathStr = info.filePath.toAbsolutePath().toString();
        String ss = String.format(Locale.US, "%.3f", Math.max(0.0, startSec));

        // 1. Audio stream (always decoded to 48kHz 8-channel float32 LE for 12-ch IMAX DSP)
        ProcessBuilder audioPb = new ProcessBuilder(
            ffmpegExe, "-v", "error", "-threads", "0", "-ss", ss, "-i", pathStr,
            "-vn", "-ac", "8", "-ar", "48000", "-f", "f32le", "pipe:1"
        );
        audioProc = audioPb.start();
        audioThread = new Thread(() -> runAudioLoop(audioProc), "Lumiere-AudioDecode");
        audioThread.setDaemon(true);
        audioThread.start();

        // 2. Video stream (if not audio-only)
        if (!info.isAudioOnly && info.videoWidth > 0 && info.videoHeight > 0) {
            int decodeW = Math.min(info.videoWidth, 1280);
            int decodeH = Math.max(2, (int) Math.round((double) info.videoHeight * decodeW / info.videoWidth) & ~1);
            freeVideoBuffers.clear();
            int frameBytes = decodeW * decodeH * 4;
            for (int i = 0; i < 18; i++) freeVideoBuffers.offer(new byte[frameBytes]);

            ProcessBuilder videoPb = new ProcessBuilder(
                ffmpegExe, "-v", "error", "-threads", "0", "-ss", ss, "-i", pathStr,
                "-an", "-vf", "scale=" + decodeW + ":" + decodeH + ":flags=fast_bilinear",
                "-pix_fmt", "rgba", "-f", "rawvideo", "pipe:1"
            );
            videoProc = videoPb.start();
            videoThread = new Thread(() -> runVideoLoop(videoProc, decodeW, decodeH, startSec), "Lumiere-VideoDecode");
            videoThread.setDaemon(true);
            videoThread.start();
        }
    }

    private void runAudioLoop(Process proc) {
        final int channels = 8;
        final int framesPerChunk = 1024;
        final int bytesPerChunk = framesPerChunk * channels * 4;
        byte[] buf = new byte[bytesPerChunk];
        float[] floats = new float[framesPerChunk * channels];

        try (InputStream in = new BufferedInputStream(proc.getInputStream(), bytesPerChunk * 4)) {
            while (!closed && proc.isAlive()) {
                if (!playing || (audioConsumer != null && !audioConsumer.hasBufferSpace())) {
                    Thread.sleep(3);
                    continue;
                }
                int read = readFullyOrEof(in, buf, bytesPerChunk);
                if (read <= 0) break;
                int frames = read / (channels * 4);
                ByteBuffer bb = ByteBuffer.wrap(buf, 0, frames * channels * 4).order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < frames * channels; i++) {
                    floats[i] = bb.getFloat();
                }
                if (audioConsumer != null) {
                    audioConsumer.onAudioFrames(floats, frames);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
        }
    }

    private void runVideoLoop(Process proc, int w, int h, double startSec) {
        int frameBytes = w * h * 4;
        double frameDur = 1.0 / Math.max(info.fps, 1.0);
        long frameIdx = 0;
        try (InputStream in = new BufferedInputStream(proc.getInputStream(), frameBytes * 2)) {
            while (!closed && proc.isAlive()) {
                byte[] rgba = freeVideoBuffers.poll();
                if (rgba == null || rgba.length != frameBytes) {
                    rgba = new byte[frameBytes];
                }
                int read = readFullyOrEof(in, rgba, frameBytes);
                if (read < frameBytes) break;
                double pts = startSec + frameIdx * frameDur;
                frameIdx++;
                VideoFrame vf = new VideoFrame(rgba, w, h, pts);
                while (!closed && proc.isAlive()) {
                    if (videoQueue.offer(vf)) break;
                    Thread.sleep(4);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {
        }
    }

    private static int readFullyOrEof(InputStream in, byte[] dst, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int r = in.read(dst, off, len - off);
            if (r < 0) return off;
            off += r;
        }
        return off;
    }

    public void updateClock() {
        long now = System.nanoTime();
        if (playing && info != null) {
            double dt = (now - lastClockNanos) / 1_000_000_000.0;
            clockSec += Math.min(dt, 0.1);
            if (info.durationSec > 0 && clockSec > info.durationSec) {
                clockSec = info.durationSec;
                playing = false;
            }
        }
        lastClockNanos = now;
    }

    public VideoFrame pollFrameForCurrentTime() {
        while (true) {
            VideoFrame head = videoQueue.peek();
            if (head == null) break;
            if (head.pts <= clockSec + 0.015) {
                VideoFrame prev = latestFrame;
                latestFrame = videoQueue.poll();
                if (prev != null && prev != lastReturnedFrame) {
                    freeVideoBuffers.offer(prev.rgba);
                }
            } else {
                break;
            }
        }
        if (latestFrame != null && latestFrame != lastReturnedFrame) {
            if (lastReturnedFrame != null) {
                freeVideoBuffers.offer(lastReturnedFrame.rgba);
            }
            lastReturnedFrame = latestFrame;
            return latestFrame;
        }
        return null;
    }

    public void setPlaying(boolean play) {
        this.playing = play;
        this.lastClockNanos = System.nanoTime();
    }

    public boolean isPlaying() {
        return playing;
    }

    public double getCurrentTime() {
        return clockSec;
    }

    public double getDuration() {
        return info != null ? info.durationSec : 0.0;
    }

    public MediaInfo getInfo() {
        return info;
    }

    public void seekTo(double targetSec) {
        if (info == null) return;
        double clamped = Math.max(0.0, info.durationSec > 0 ? Math.min(targetSec, info.durationSec) : targetSec);
        stopStreams();
        this.clockSec = clamped;
        this.lastClockNanos = System.nanoTime();
        try {
            startStreams(clamped);
        } catch (IOException ignored) {}
    }

    public void stopStreams() {
        if (videoProc != null) {
            videoProc.destroyForcibly();
            videoProc = null;
        }
        if (audioProc != null) {
            audioProc.destroyForcibly();
            audioProc = null;
        }
        if (videoThread != null) {
            videoThread.interrupt();
            videoThread = null;
        }
        if (audioThread != null) {
            audioThread.interrupt();
            audioThread = null;
        }
        videoQueue.clear();
        latestFrame = null;
        lastReturnedFrame = null;
    }

    private static String sha1Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    @Override
    public void close() {
        closed = true;
        stopStreams();
    }
}
