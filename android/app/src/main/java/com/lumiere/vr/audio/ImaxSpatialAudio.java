package com.lumiere.vr.audio;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import com.lumiere.vr.math.Math3D.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Physical 12-Channel IMAX with Laser + Atmos Spatial Audio Engine (Android AudioTrack Edition).
 */
public class ImaxSpatialAudio {

    public static final int SAMPLE_RATE = 48000;
    private static final int CHUNK_FRAMES = 1024;

    public enum Mode { HRTF, DISCRETE }

    private AudioTrack audioTrack;
    private short[] pcmOutBuf;
    private boolean initialized = false;
    private volatile Mode mode = Mode.HRTF;
    private volatile float userVolume = 0.85f;
    private volatile boolean muted = false;
    private volatile float subEnergy = 0.0f;
    private volatile float subMasterGain = 0.82f;
    private volatile float frontShadowCutoff = 20000.0f;
    private float appliedShadowCutoff = 20000.0f;

    private final Vec3 screenCenter = new Vec3(0f, 5.4f, -12.2f);
    private final Vec3 listenerPos = new Vec3(0f, 2.35f, 1.4f);
    private final Vec3 listenerFwd = new Vec3(0f, 0f, -1f);
    private final Vec3 listenerUp = new Vec3(0f, 1f, 0f);
    private final Vec3 listenerRight = new Vec3(1f, 0f, 0f);

    private final List<PpsSpeaker> ppsSpeakers = new ArrayList<>();
    private final List<SubSpeaker> subSpeakers = new ArrayList<>();

    private final Biquad[] mainHp = new Biquad[3];
    private final Biquad[] mainMid = new Biquad[3];
    private final Biquad[] mainAir = new Biquad[3];
    private final Biquad vocalClarity = Biquad.peaking(SAMPLE_RATE, 2800f, 0.85f, 2.4f);
    private final Biquad frontShadowLpf = Biquad.lowpass(SAMPLE_RATE, 20000f, 0.6f);

    private final Biquad subLp1 = Biquad.lowpass(SAMPLE_RATE, 70f, 0.707f);
    private final Biquad subLp2 = Biquad.lowpass(SAMPLE_RATE, 70f, 0.707f);
    private final Biquad subBoost = Biquad.peaking(SAMPLE_RATE, 46f, 0.9f, 3.0f);
    private final Biquad subPunch = Biquad.peaking(SAMPLE_RATE, 60f, 1.1f, 1.5f);

    private final Biquad[] surHp = new Biquad[4];
    private final Biquad[] surAntiMud = new Biquad[4];
    private final Biquad heightHpfL = Biquad.highpass(SAMPLE_RATE, 850f, 0.707f);
    private final Biquad heightHpfR = Biquad.highpass(SAMPLE_RATE, 850f, 0.707f);

    private final Biquad rmsSubFilter = Biquad.lowpass(SAMPLE_RATE, 120f, 0.707f);
    private final Biquad rmsVocalFilter = Biquad.bandpass(SAMPLE_RATE, 1500f, 0.8f);
    private float smoothSubRms = 0f;
    private float smoothVocalRms = 0f;

    private final float[] reverbDelayBuf = new float[(int) (SAMPLE_RATE * 0.42)];
    private int reverbIdx = 0;

    private final float[] lBuf = new float[CHUNK_FRAMES];
    private final float[] rBuf = new float[CHUNK_FRAMES];
    private final float[] cBuf = new float[CHUNK_FRAMES];
    private final float[] cVogBuf = new float[CHUNK_FRAMES];
    private final float[] subBuf = new float[CHUNK_FRAMES];
    private final float[] sideL = new float[CHUNK_FRAMES];
    private final float[] sideR = new float[CHUNK_FRAMES];
    private final float[] rearL = new float[CHUNK_FRAMES];
    private final float[] rearR = new float[CHUNK_FRAMES];
    private final float[] heightL = new float[CHUNK_FRAMES];
    private final float[] heightR = new float[CHUNK_FRAMES];
    private final float[] wetBuf = new float[CHUNK_FRAMES];
    private final float[] mixLeft = new float[CHUNK_FRAMES];
    private final float[] mixRight = new float[CHUNK_FRAMES];

    public ImaxSpatialAudio() {
        for (int i = 0; i < 3; i++) {
            mainHp[i] = Biquad.highpass(SAMPLE_RATE, 70f, 0.707f);
            mainMid[i] = Biquad.peaking(SAMPLE_RATE, 115f, 0.9f, 1.0f);
            mainAir[i] = Biquad.highshelf(SAMPLE_RATE, 6500f, 2.4f);
        }
        for (int i = 0; i < 4; i++) {
            surHp[i] = Biquad.highpass(SAMPLE_RATE, 75f, 0.707f);
            surAntiMud[i] = Biquad.peaking(SAMPLE_RATE, 280f, 1.1f, -2.4f);
        }
    }

    public synchronized void init() {
        if (initialized) return;
        int minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(minBuf, (SAMPLE_RATE / 5) * 4);
        audioTrack = new AudioTrack.Builder()
            .setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build())
            .setAudioFormat(new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build())
            .setBufferSizeInBytes(bufSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build();
        audioTrack.play();
        pcmOutBuf = new short[CHUNK_FRAMES * 2];

        ppsSpeakers.add(new PpsSpeaker(-7.8f, 5.4f, -12.4f, 0.0f, 0.72f, 6.0f, 0f));
        ppsSpeakers.add(new PpsSpeaker(0.0f, 5.4f, -12.6f, 0.0f, 0.65f, 6.5f, 0f));
        ppsSpeakers.add(new PpsSpeaker(7.8f, 5.4f, -12.4f, 0.0f, 0.72f, 6.0f, 0f));
        ppsSpeakers.add(new PpsSpeaker(0.0f, 8.6f, -12.5f, 0.002f, 0.68f, 6.5f, 0f));

        ppsSpeakers.add(new PpsSpeaker(-10.6f, 5.4f, -0.5f, 0.016f, 0.58f, 6.5f, 8500f));
        ppsSpeakers.add(new PpsSpeaker(10.6f, 5.4f, -0.5f, 0.016f, 0.58f, 6.5f, 8500f));

        ppsSpeakers.add(new PpsSpeaker(-9.8f, 6.2f, 11.2f, 0.022f, 0.58f, 6.5f, 7800f));
        ppsSpeakers.add(new PpsSpeaker(9.8f, 6.2f, 11.2f, 0.022f, 0.58f, 6.5f, 7800f));

        ppsSpeakers.add(new PpsSpeaker(-5.5f, 11.4f, -4.5f, 0.018f, 0.52f, 7.0f, 8200f));
        ppsSpeakers.add(new PpsSpeaker(5.5f, 11.4f, -4.5f, 0.018f, 0.52f, 7.0f, 8200f));
        ppsSpeakers.add(new PpsSpeaker(-5.5f, 11.4f, 4.5f, 0.021f, 0.52f, 7.0f, 7600f));
        ppsSpeakers.add(new PpsSpeaker(5.5f, 11.4f, 4.5f, 0.021f, 0.52f, 7.0f, 7600f));

        subSpeakers.add(new SubSpeaker(-4.8f, 1.4f, -12.4f, 0.0f));
        subSpeakers.add(new SubSpeaker(4.8f, 1.4f, -12.4f, 0.0f));
        subSpeakers.add(new SubSpeaker(-9.4f, 1.8f, 10.8f, 0.014f));
        subSpeakers.add(new SubSpeaker(9.4f, 1.8f, 10.8f, 0.014f));
        initialized = true;
    }

    public void setMode(Mode m) { this.mode = m; }
    public Mode getMode() { return mode; }
    public void setScreenCenter(Vec3 c) { this.screenCenter.set(c); }
    public void setVolume(float vol, boolean isMuted) { this.userVolume = Math.min(Math.max(vol, 0f), 1.5f); this.muted = isMuted; }
    public float getSubEnergy() { return subEnergy; }

    public void updateListener(Vec3 pos, Vec3 fwd, Vec3 up) {
        this.listenerPos.set(pos);
        this.listenerFwd.set(fwd).normalize();
        this.listenerUp.set(up).normalize();
        this.listenerFwd.cross(this.listenerUp, this.listenerRight).normalize();

        Vec3 toScreen = new Vec3(screenCenter).sub(pos).normalize();
        float facing = Math.max(-1f, Math.min(1f, this.listenerFwd.dot(toScreen)));
        float norm = (facing + 1f) * 0.5f;
        this.frontShadowCutoff = 2400f + (float) Math.pow(norm, 1.85) * 17600f;
    }

    public synchronized void setPaused(boolean paused) {
        if (!initialized || audioTrack == null) return;
        if (paused) audioTrack.pause();
        else audioTrack.play();
    }

    public synchronized void flushBuffers() {
        if (!initialized || audioTrack == null) return;
        audioTrack.pause();
        audioTrack.flush();
        audioTrack.play();
    }

    public void processAndQueue(float[] interleaved8, int frames) {
        if (!initialized || frames <= 0 || audioTrack == null) return;
        int offset = 0;
        while (offset < frames) {
            int n = Math.min(CHUNK_FRAMES, frames - offset);
            processBlock(interleaved8, offset, n);
            offset += n;
        }
    }

    private void processBlock(float[] in, int frameOffset, int n) {
        float targetCutoff = this.frontShadowCutoff;
        if (Math.abs(targetCutoff - appliedShadowCutoff) > 25f) {
            appliedShadowCutoff = targetCutoff;
            frontShadowLpf.updateLowpass(SAMPLE_RATE, targetCutoff, 0.6f);
        }

        float subSqSum = 0f, vocSqSum = 0f;
        for (int i = 0; i < n; i++) {
            int base = (frameOffset + i) * 8;
            float fl = in[base], fr = in[base + 1], fc = in[base + 2], lfe = in[base + 3];
            float bl = in[base + 4], br = in[base + 5], sl = in[base + 6], sr = in[base + 7];

            float l = mainAir[0].process(mainMid[0].process(mainHp[0].process(fl))) * 0.88f;
            float r = mainAir[1].process(mainMid[1].process(mainHp[1].process(fr))) * 0.88f;
            float cRaw = (fl + fr) * 0.52f + fc * 0.95f;
            float c = mainAir[2].process(mainMid[2].process(mainHp[2].process(cRaw)));
            float cVoc = vocalClarity.process(c);

            lBuf[i] = frontShadowLpf.process(l);
            rBuf[i] = frontShadowLpf.process(r);
            cBuf[i] = frontShadowLpf.process(cVoc);
            cVogBuf[i] = cBuf[i] * 0.44f;

            float subProbe = rmsSubFilter.process(cRaw);
            float vocProbe = rmsVocalFilter.process(cRaw);
            subSqSum += subProbe * subProbe;
            vocSqSum += vocProbe * vocProbe;

            float subIn = (fl + fr + fc) * 0.65f + lfe;
            float subLp = subLp2.process(subLp1.process(subIn));
            float subEq = subPunch.process(subBoost.process(subLp));
            subBuf[i] = (float) Math.tanh(subEq * 1.12) * subMasterGain * 0.28f;

            float upmixL = (fl - fr) * 0.42f, upmixR = (fr - fl) * 0.42f;
            sideL[i] = surAntiMud[0].process(surHp[0].process(upmixL + sl * 0.9f));
            sideR[i] = surAntiMud[1].process(surHp[1].process(upmixR + sr * 0.9f));
            rearL[i] = surAntiMud[2].process(surHp[2].process(upmixL + bl * 0.9f));
            rearR[i] = surAntiMud[3].process(surHp[3].process(upmixR + br * 0.9f));

            int len = reverbDelayBuf.length;
            int tap1 = (reverbIdx - (int) (SAMPLE_RATE * 0.022) + len) % len;
            int tap2 = (reverbIdx - (int) (SAMPLE_RATE * 0.087) + len) % len;
            int tap3 = (reverbIdx - (int) (SAMPLE_RATE * 0.195) + len) % len;
            int tap4 = (reverbIdx - (int) (SAMPLE_RATE * 0.340) + len) % len;
            float rev = reverbDelayBuf[tap1] * 0.45f + reverbDelayBuf[tap2] * 0.30f + reverbDelayBuf[tap3] * 0.16f + reverbDelayBuf[tap4] * 0.09f;
            reverbDelayBuf[reverbIdx] = c * 0.5f + rev * 0.32f;
            reverbIdx = (reverbIdx + 1) % len;
            wetBuf[i] = rev * 0.18f;

            sideL[i] += wetBuf[i]; sideR[i] += wetBuf[i];
            rearL[i] += wetBuf[i]; rearR[i] += wetBuf[i];

            heightL[i] = heightHpfL.process(sideL[i]) * 0.58f;
            heightR[i] = heightHpfR.process(sideR[i]) * 0.58f;
            mixLeft[i] = 0f;
            mixRight[i] = 0f;
        }

        float blockSubRms = (float) Math.sqrt(subSqSum / n);
        float blockVocRms = (float) Math.sqrt(vocSqSum / n);
        smoothSubRms = smoothSubRms * 0.82f + Math.min(1f, blockSubRms * 2.5f) * 0.18f;
        smoothVocalRms = smoothVocalRms * 0.82f + Math.min(1f, blockVocRms * 2.5f) * 0.18f;
        this.subEnergy = smoothSubRms;
        this.subMasterGain = Math.min(1.02f, Math.max(0.46f, 0.92f - smoothSubRms * 0.38f - smoothVocalRms * 0.24f));

        Vec3 lPos = new Vec3(listenerPos), lFwd = new Vec3(listenerFwd), lRight = new Vec3(listenerRight);
        boolean hrtf = (mode == Mode.HRTF);

        ppsSpeakers.get(0).mixInto(lBuf, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(1).mixInto(cBuf, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(2).mixInto(rBuf, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(3).mixInto(cVogBuf, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(4).mixInto(sideL, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(5).mixInto(sideR, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(6).mixInto(rearL, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(7).mixInto(rearR, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(8).mixInto(heightL, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(9).mixInto(heightR, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(10).mixInto(heightL, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);
        ppsSpeakers.get(11).mixInto(heightR, n, lPos, lFwd, lRight, hrtf, mixLeft, mixRight);

        for (SubSpeaker sub : subSpeakers) sub.mixInto(subBuf, n, lPos, lRight, mixLeft, mixRight);

        float vol = muted ? 0f : userVolume * 0.72f;
        for (int i = 0; i < n; i++) {
            float l = (float) Math.tanh(mixLeft[i] * vol);
            float r = (float) Math.tanh(mixRight[i] * vol);
            pcmOutBuf[i * 2]     = (short) Math.max(-32768, Math.min(32767, Math.round(l * 32767.0f)));
            pcmOutBuf[i * 2 + 1] = (short) Math.max(-32768, Math.min(32767, Math.round(r * 32767.0f)));
        }
        audioTrack.write(pcmOutBuf, 0, n * 2);
    }

    public synchronized void close() {
        if (!initialized) return;
        if (audioTrack != null) {
            audioTrack.stop();
            audioTrack.release();
            audioTrack = null;
        }
        initialized = false;
    }

    private static final class PpsSpeaker {
        final float x, y, z, rolloff, refDist;
        final Biquad airLpf;
        final Biquad midLpf = Biquad.lowpass(SAMPLE_RATE, 2200f, 0.707f);
        final Biquad highHpf = Biquad.highpass(SAMPLE_RATE, 2200f, 0.707f);
        final float[] delayRing;
        final int delaySamples;
        int delayPos = 0;
        final float[] itdRingL = new float[64], itdRingR = new float[64];
        int itdPos = 0;

        PpsSpeaker(float x, float y, float z, float delaySec, float rolloff, float refDist, float lpfFreq) {
            this.x = x; this.y = y; this.z = z; this.rolloff = rolloff; this.refDist = refDist;
            this.airLpf = lpfFreq > 0f ? Biquad.lowpass(SAMPLE_RATE, lpfFreq, 0.707f) : null;
            this.delaySamples = Math.max(1, Math.round(delaySec * SAMPLE_RATE));
            this.delayRing = new float[this.delaySamples];
        }

        void mixInto(float[] samples, int n, Vec3 lPos, Vec3 lFwd, Vec3 lRight, boolean hrtf, float[] outL, float[] outR) {
            float dx = x - lPos.x, dy = y - lPos.y, dz = z - lPos.z;
            float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            float invDist = 1.0f / Math.max(dist, 0.001f);
            float dirX = dx * invDist, dirY = dy * invDist, dirZ = dz * invDist;
            float effDist = Math.min(Math.max(dist, refDist), 48.0f);
            float atten = refDist / (refDist + rolloff * (effDist - refDist));
            float pan = Math.max(-1f, Math.min(1f, dirX * lRight.x + dirY * lRight.y + dirZ * lRight.z));
            float front = dirX * lFwd.x + dirY * lFwd.y + dirZ * lFwd.z;

            double angle = (pan + 1.0) * 0.25 * Math.PI;
            float gainL = (float) Math.cos(angle) * atten;
            float gainR = (float) Math.sin(angle) * atten;
            if (hrtf) {
                float backScale = front < 0f ? (1.0f + front * 0.14f) : 1.0f;
                gainL *= backScale * (1.0f - Math.max(0f, pan) * 0.18f);
                gainR *= backScale * (1.0f - Math.max(0f, -pan) * 0.18f);
            }
            int itdL = hrtf ? Math.max(0, Math.round(pan * 28f)) : 0;
            int itdR = hrtf ? Math.max(0, Math.round(-pan * 28f)) : 0;

            for (int i = 0; i < n; i++) {
                float delayed = delayRing[delayPos];
                delayRing[delayPos] = samples[i];
                delayPos = (delayPos + 1) % delaySamples;
                float s = airLpf != null ? airLpf.process(delayed) : delayed;
                float sum = midLpf.process(s) + highHpf.process(s);
                itdRingL[itdPos] = sum * gainL;
                itdRingR[itdPos] = sum * gainR;
                outL[i] += itdRingL[(itdPos - itdL + 64) & 63];
                outR[i] += itdRingR[(itdPos - itdR + 64) & 63];
                itdPos = (itdPos + 1) & 63;
            }
        }
    }

    private static final class SubSpeaker {
        final float x, y, z;
        final float[] delayRing;
        final int delaySamples;
        int delayPos = 0;

        SubSpeaker(float x, float y, float z, float delaySec) {
            this.x = x; this.y = y; this.z = z;
            this.delaySamples = Math.max(1, Math.round(delaySec * SAMPLE_RATE));
            this.delayRing = new float[this.delaySamples];
        }

        void mixInto(float[] samples, int n, Vec3 lPos, Vec3 lRight, float[] outL, float[] outR) {
            float dx = x - lPos.x, dy = y - lPos.y, dz = z - lPos.z;
            float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            float effDist = Math.min(Math.max(dist, 9.0f), 48.0f);
            float atten = 9.0f / (9.0f + 0.3f * (effDist - 9.0f));
            float pan = Math.max(-1f, Math.min(1f, (dx * lRight.x + dy * lRight.y + dz * lRight.z) / Math.max(dist, 0.001f)));
            double angle = (pan + 1.0) * 0.25 * Math.PI;
            float gL = (float) Math.cos(angle) * atten, gR = (float) Math.sin(angle) * atten;
            for (int i = 0; i < n; i++) {
                float s = delayRing[delayPos];
                delayRing[delayPos] = samples[i];
                delayPos = (delayPos + 1) % delaySamples;
                outL[i] += s * gL;
                outR[i] += s * gR;
            }
        }
    }

    private static final class Biquad {
        float b0, b1, b2, a1, a2, x1, x2, y1, y2;

        static Biquad lowpass(float fs, float f0, float q) {
            Biquad b = new Biquad(); b.updateLowpass(fs, f0, q); return b;
        }

        void updateLowpass(float fs, float f0, float q) {
            double w0 = 2.0 * Math.PI * Math.min(f0, fs * 0.48) / fs, cosW = Math.cos(w0), alpha = Math.sin(w0) / (2.0 * q), a0 = 1.0 + alpha;
            b0 = (float) (((1.0 - cosW) * 0.5) / a0); b1 = (float) ((1.0 - cosW) / a0); b2 = b0;
            a1 = (float) ((-2.0 * cosW) / a0); a2 = (float) ((1.0 - alpha) / a0);
        }

        static Biquad highpass(float fs, float f0, float q) {
            Biquad b = new Biquad();
            double w0 = 2.0 * Math.PI * f0 / fs, cosW = Math.cos(w0), alpha = Math.sin(w0) / (2.0 * q), a0 = 1.0 + alpha;
            b.b0 = (float) (((1.0 + cosW) * 0.5) / a0); b.b1 = (float) (-(1.0 + cosW) / a0); b.b2 = b.b0;
            b.a1 = (float) ((-2.0 * cosW) / a0); b.a2 = (float) ((1.0 - alpha) / a0); return b;
        }

        static Biquad bandpass(float fs, float f0, float q) {
            Biquad b = new Biquad();
            double w0 = 2.0 * Math.PI * f0 / fs, cosW = Math.cos(w0), alpha = Math.sin(w0) / (2.0 * q), a0 = 1.0 + alpha;
            b.b0 = (float) (alpha / a0); b.b1 = 0f; b.b2 = (float) (-alpha / a0);
            b.a1 = (float) ((-2.0 * cosW) / a0); b.a2 = (float) ((1.0 - alpha) / a0); return b;
        }

        static Biquad peaking(float fs, float f0, float q, float gainDb) {
            Biquad b = new Biquad();
            double A = Math.pow(10.0, gainDb / 40.0), w0 = 2.0 * Math.PI * f0 / fs, cosW = Math.cos(w0), alpha = Math.sin(w0) / (2.0 * q), a0 = 1.0 + alpha / A;
            b.b0 = (float) ((1.0 + alpha * A) / a0); b.b1 = (float) ((-2.0 * cosW) / a0); b.b2 = (float) ((1.0 - alpha * A) / a0);
            b.a1 = (float) ((-2.0 * cosW) / a0); b.a2 = (float) ((1.0 - alpha / A) / a0); return b;
        }

        static Biquad highshelf(float fs, float f0, float gainDb) {
            Biquad b = new Biquad();
            double A = Math.pow(10.0, gainDb / 40.0), w0 = 2.0 * Math.PI * f0 / fs, cosW = Math.cos(w0), sinW = Math.sin(w0);
            double alpha = sinW / 2.0 * Math.sqrt((A + 1.0 / A) * (1.0 / 0.707 - 1.0) + 2.0), tsa = 2.0 * Math.sqrt(A) * alpha;
            double a0 = (A + 1.0) - (A - 1.0) * cosW + tsa;
            b.b0 = (float) ((A * ((A + 1.0) + (A - 1.0) * cosW + tsa)) / a0);
            b.b1 = (float) ((-2.0 * A * ((A - 1.0) + (A + 1.0) * cosW)) / a0);
            b.b2 = (float) ((A * ((A + 1.0) + (A - 1.0) * cosW - tsa)) / a0);
            b.a1 = (float) ((2.0 * ((A - 1.0) - (A + 1.0) * cosW)) / a0);
            b.a2 = (float) (((A + 1.0) - (A - 1.0) * cosW - tsa) / a0); return b;
        }

        float process(float x) {
            float y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1; x1 = x; y2 = y1; y1 = y; return y;
        }
    }
}
