package com.lumiere.vr.media;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.view.Surface;

import com.lumiere.vr.audio.ImaxSpatialAudio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;

/**
 * Hardware-accelerated Android MediaExtractor + MediaCodec decoder.
 * Decodes video zero-copy to an OpenGL SurfaceTexture and audio PCM into ImaxSpatialAudio.
 */
public class AndroidMediaDecoder {

    public static final class MediaInfo {
        public boolean isAudioOnly;
        public int videoWidth;
        public int videoHeight;
        public double durationSec;
        public AudioMetadataParser.AudioMeta audioMeta;
    }

    private final Context context;
    private final ImaxSpatialAudio spatialAudio;
    private Surface videoSurface;

    private volatile boolean playing = false;
    private volatile boolean stopped = true;
    private volatile double currentTimeSec = 0.0;
    private volatile double durationSec = 0.0;

    private Uri currentUri;
    private Thread videoThread;
    private Thread audioThread;

    public AndroidMediaDecoder(Context context, ImaxSpatialAudio spatialAudio) {
        this.context = context;
        this.spatialAudio = spatialAudio;
    }

    public void setVideoSurface(Surface surface) {
        this.videoSurface = surface;
    }

    public MediaInfo open(Uri uri, String displayName) throws Exception {
        stop();
        this.currentUri = uri;
        MediaInfo info = new MediaInfo();
        String lower = displayName.toLowerCase(Locale.ROOT);
        info.isAudioOnly = lower.matches(".*\\.(flac|wav|mp3|m4a|aac|ogg|opus)$");

        MediaExtractor probe = new MediaExtractor();
        probe.setDataSource(context, uri, null);
        int vidTrack = -1, audTrack = -1;
        for (int i = 0; i < probe.getTrackCount(); i++) {
            MediaFormat fmt = probe.getTrackFormat(i);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            if (mime != null) {
                if (mime.startsWith("video/") && vidTrack < 0 && !info.isAudioOnly) {
                    vidTrack = i;
                    info.videoWidth = fmt.getInteger(MediaFormat.KEY_WIDTH);
                    info.videoHeight = fmt.getInteger(MediaFormat.KEY_HEIGHT);
                } else if (mime.startsWith("audio/") && audTrack < 0) {
                    audTrack = i;
                }
                if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                    double d = fmt.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0;
                    if (d > info.durationSec) info.durationSec = d;
                }
            }
        }
        probe.release();

        if (vidTrack < 0) info.isAudioOnly = true;
        if (info.isAudioOnly) {
            info.audioMeta = AudioMetadataParser.parse(context.getContentResolver(), uri, displayName);
        }

        this.durationSec = info.durationSec;
        this.currentTimeSec = 0.0;
        this.stopped = false;
        this.playing = true;

        startThreads(0.0, vidTrack >= 0, audTrack >= 0);
        return info;
    }

    private void startThreads(double startSec, boolean hasVideo, boolean hasAudio) {
        long startUs = (long) (startSec * 1_000_000.0);
        if (hasAudio) {
            audioThread = new Thread(() -> decodeAudio(startUs), "Lumiere-Audio");
            audioThread.start();
        }
        if (hasVideo && videoSurface != null) {
            videoThread = new Thread(() -> decodeVideo(startUs), "Lumiere-Video");
            videoThread.start();
        }
    }

    private void decodeAudio(long startUs) {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(context, currentUri, null);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { track = i; fmt = f; break; }
            }
            if (track < 0) return;
            ex.selectTrack(track);
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);

            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();

            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            boolean eos = false;
            float[] eightCh = new float[4096 * 8];
            int chCount = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;

            while (!stopped) {
                if (!playing) { Thread.sleep(10); continue; }
                if (!eos) {
                    int inIdx = codec.dequeueInputBuffer(5000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        int size = ex.readSampleData(inBuf, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            eos = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(bi, 5000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outFmt = codec.getOutputFormat();
                    if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        chCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                } else if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (outBuf != null && bi.size > 0) {
                        currentTimeSec = bi.presentationTimeUs / 1_000_000.0;
                        outBuf.order(ByteOrder.LITTLE_ENDIAN);
                        int samples = bi.size / 2;
                        int frames = Math.min(samples / Math.max(chCount, 1), 4096);
                        for (int f = 0; f < frames; f++) {
                            int dst = f * 8;
                            float fl = outBuf.getShort() / 32768f;
                            float fr = chCount >= 2 ? outBuf.getShort() / 32768f : fl;
                            float fc = chCount >= 3 ? outBuf.getShort() / 32768f : 0f;
                            float lfe = chCount >= 4 ? outBuf.getShort() / 32768f : 0f;
                            float bl = chCount >= 5 ? outBuf.getShort() / 32768f : 0f;
                            float br = chCount >= 6 ? outBuf.getShort() / 32768f : 0f;
                            float sl = chCount >= 7 ? outBuf.getShort() / 32768f : 0f;
                            float sr = chCount >= 8 ? outBuf.getShort() / 32768f : 0f;
                            for (int c = 8; c < chCount; c++) outBuf.getShort();
                            eightCh[dst] = fl; eightCh[dst + 1] = fr; eightCh[dst + 2] = fc; eightCh[dst + 3] = lfe;
                            eightCh[dst + 4] = bl; eightCh[dst + 5] = br; eightCh[dst + 6] = sl; eightCh[dst + 7] = sr;
                        }
                        spatialAudio.processAndQueue(eightCh, frames);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
        } catch (Exception ignored) {
        } finally {
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Exception ignored) {}
            ex.release();
        }
    }

    private void decodeVideo(long startUs) {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(context, currentUri, null);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) { track = i; fmt = f; break; }
            }
            if (track < 0) return;
            ex.selectTrack(track);
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);

            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, videoSurface, null, 0);
            codec.start();

            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            boolean eos = false;
            long baseSysNs = -1L;
            long basePtsUs = -1L;

            while (!stopped) {
                if (!playing) { baseSysNs = -1L; Thread.sleep(10); continue; }
                if (!eos) {
                    int inIdx = codec.dequeueInputBuffer(5000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        int size = ex.readSampleData(inBuf, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            eos = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(bi, 5000);
                if (outIdx >= 0) {
                    if (baseSysNs < 0) {
                        baseSysNs = System.nanoTime();
                        basePtsUs = bi.presentationTimeUs;
                    }
                    long targetNs = baseSysNs + (bi.presentationTimeUs - basePtsUs) * 1000L;
                    long waitMs = (targetNs - System.nanoTime()) / 1_000_000L;
                    if (waitMs > 1 && waitMs < 500) Thread.sleep(waitMs);

                    codec.releaseOutputBuffer(outIdx, true);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
        } catch (Exception ignored) {
        } finally {
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Exception ignored) {}
            ex.release();
        }
    }

    public void setPlaying(boolean play) { this.playing = play; spatialAudio.setPaused(!play); }
    public boolean isPlaying() { return playing; }
    public double getCurrentTime() { return currentTimeSec; }
    public double getDuration() { return durationSec; }

    public void seekTo(double targetSec) {
        if (currentUri == null) return;
        double clamped = Math.max(0.0, durationSec > 0 ? Math.min(targetSec, durationSec) : targetSec);
        boolean wasPlaying = playing;
        stop();
        spatialAudio.flushBuffers();
        this.currentTimeSec = clamped;
        this.stopped = false;
        this.playing = wasPlaying;
        startThreads(clamped, videoSurface != null, true);
    }

    public void stop() {
        stopped = true;
        if (videoThread != null) { videoThread.interrupt(); try { videoThread.join(200); } catch (InterruptedException ignored) {} videoThread = null; }
        if (audioThread != null) { audioThread.interrupt(); try { audioThread.join(200); } catch (InterruptedException ignored) {} audioThread = null; }
    }
}
