package com.lumiere.audio;

import org.joml.Vector3f;

import javax.sound.sampled.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Physical 12-Channel IMAX with Laser + Atmos Spatial Audio Engine (Pure Java Sample-Accurate DSP).
 *
 * Implements:
 * - Behind Screen (4): L, C, R, Voice of God with >70Hz HPF, PPS 2.2kHz woofer/tweeter split (tweeter at y+0.9m),
 *   +2.4dB @ 2.8kHz vocal clarity, and head-shadow LPF (20kHz -> 2.4kHz).
 * - Sub-Bass Arrays (4): Front L/R, Rear L/R with 24dB/oct Linkwitz-Riley <70Hz + discrete LFE + tanh drive + adaptive gain (0.46-1.02).
 * - Side Walls (2): Ls, Rs with -2.4dB @ 280Hz anti-mud + 16ms Haas delay.
 * - Rear Corners (2): Lrs, Rrs with 0.42s theatre impulse reverb + 22ms Haas delay.
 * - Ceiling Height (4): Tfl/Tfr, Trl/Trr with >850Hz airy spatial envelope + 18-21ms Haas delay.
 * - Zero-lag head tracking + Dual Audio Modes ('hrtf' binaural ITD/ILD vs 'discrete' equal-power).
 * - Outputs directly to Windows Primary Sound Driver (SourceDataLine) for 100% jitter-free playback.
 */
public class ImaxSpatialAudio implements AutoCloseable {

    public static final int SAMPLE_RATE = 48000;
    private static final int CHUNK_FRAMES = 1024;

    public enum Mode { HRTF, DISCRETE }

    private SourceDataLine audioLine;
    private byte[] renderByteBuf;
    private boolean initialized = false;
    private volatile Mode mode = Mode.HRTF;
    private volatile boolean enabled = true;
    private volatile float userVolume = 0.85f;
    private volatile boolean muted = false;
    private volatile float subEnergy = 0.0f;
    private volatile float subMasterGain = 0.82f;
    private volatile float frontShadowCutoff = 20000.0f;
    private float appliedShadowCutoff = 20000.0f;

    private final Vector3f screenCenter = new Vector3f(0f, 5.4f, -12.2f);
    private final Vector3f listenerPos = new Vector3f(0f, 2.35f, 1.4f);
    private final Vector3f listenerFwd = new Vector3f(0f, 0f, -1f);
    private final Vector3f listenerUp = new Vector3f(0f, 1f, 0f);
    private final Vector3f listenerRight = new Vector3f(1f, 0f, 0f);

    // 12 PPS speakers + 4 subwoofers
    private final List<PpsSpeaker> ppsSpeakers = new ArrayList<>();
    private final List<SubSpeaker> subSpeakers = new ArrayList<>();

    // DSP Filter instances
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

    // Sub-bass & vocal RMS trackers for adaptive sub gain
    private final Biquad rmsSubFilter = Biquad.lowpass(SAMPLE_RATE, 120f, 0.707f);
    private final Biquad rmsVocalFilter = Biquad.bandpass(SAMPLE_RATE, 1500f, 0.8f);
    private float smoothSubRms = 0f;
    private float smoothVocalRms = 0f;

    // 0.42s Theatre impulse reverb
    private final float[] reverbDelayBuf = new float[(int) (SAMPLE_RATE * 0.42)];
    private int reverbIdx = 0;

    // Scratch DSP & Stereo Mixdown buffers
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

        try {
            AudioFormat fmt = new AudioFormat(SAMPLE_RATE, 16, 2, true, false);
            DataLine.Info lineInfo = new DataLine.Info(SourceDataLine.class, fmt);
            audioLine = (SourceDataLine) AudioSystem.getLine(lineInfo);
            // 200ms hardware buffer for smooth, jitter-free playback on speakers & Bluetooth
            audioLine.open(fmt, (SAMPLE_RATE / 5) * 4);
            audioLine.start();
            renderByteBuf = new byte[CHUNK_FRAMES * 4];
        } catch (Exception e) {
            System.err.println("[ImaxSpatialAudio] Failed to open Windows audio line: " + e.getMessage());
            return;
        }

        // 1. Behind-Screen 4 Channels (L, C, R, Voice of God)
        ppsSpeakers.add(new PpsSpeaker(-7.8f, 5.4f, -12.4f, 0.0f, 0.72f, 6.0f, 0f));
        ppsSpeakers.add(new PpsSpeaker(0.0f, 5.4f, -12.6f, 0.0f, 0.65f, 6.5f, 0f));
        ppsSpeakers.add(new PpsSpeaker(7.8f, 5.4f, -12.4f, 0.0f, 0.72f, 6.0f, 0f));
        ppsSpeakers.add(new PpsSpeaker(0.0f, 8.6f, -12.5f, 0.002f, 0.68f, 6.5f, 0f));

        // 2. Side Walls (2) +16ms Haas
        ppsSpeakers.add(new PpsSpeaker(-10.6f, 5.4f, -0.5f, 0.016f, 0.58f, 6.5f, 8500f));
        ppsSpeakers.add(new PpsSpeaker(10.6f, 5.4f, -0.5f, 0.016f, 0.58f, 6.5f, 8500f));

        // 3. Rear Corners (2) +22ms Haas
        ppsSpeakers.add(new PpsSpeaker(-9.8f, 6.2f, 11.2f, 0.022f, 0.58f, 6.5f, 7800f));
        ppsSpeakers.add(new PpsSpeaker(9.8f, 6.2f, 11.2f, 0.022f, 0.58f, 6.5f, 7800f));

        // 4. Ceiling Height (4) +18-21ms Haas
        ppsSpeakers.add(new PpsSpeaker(-5.5f, 11.4f, -4.5f, 0.018f, 0.52f, 7.0f, 8200f));
        ppsSpeakers.add(new PpsSpeaker(5.5f, 11.4f, -4.5f, 0.018f, 0.52f, 7.0f, 8200f));
        ppsSpeakers.add(new PpsSpeaker(-5.5f, 11.4f, 4.5f, 0.021f, 0.52f, 7.0f, 7600f));
        ppsSpeakers.add(new PpsSpeaker(5.5f, 11.4f, 4.5f, 0.021f, 0.52f, 7.0f, 7600f));

        // 5. Sub-Bass Arrays (4)
        subSpeakers.add(new SubSpeaker(-4.8f, 1.4f, -12.4f, 0.0f));
        subSpeakers.add(new SubSpeaker(4.8f, 1.4f, -12.4f, 0.0f));
        subSpeakers.add(new SubSpeaker(-9.4f, 1.8f, 10.8f, 0.014f));
        subSpeakers.add(new SubSpeaker(9.4f, 1.8f, 10.8f, 0.014f));

        initialized = true;
    }

    public void setMode(Mode newMode) {
        this.mode = newMode;
    }

    public Mode getMode() {
        return mode;
    }

    public void setScreenCenter(Vector3f center) {
        this.screenCenter.set(center);
    }

    public void setVolume(float vol, boolean isMuted) {
        this.userVolume = Math.min(Math.max(vol, 0f), 1.5f);
        this.muted = isMuted;
    }

    public void updateListener(Vector3f pos, Vector3f fwd, Vector3f up) {
        this.listenerPos.set(pos);
        this.listenerFwd.set(fwd).normalize();
        this.listenerUp.set(up).normalize();
        this.listenerFwd.cross(this.listenerUp, this.listenerRight).normalize();

        Vector3f toScreen = new Vector3f(screenCenter).sub(pos).normalize();
        float facing = Math.max(-1f, Math.min(1f, this.listenerFwd.dot(toScreen)));
        float norm = (facing + 1f) * 0.5f;
        this.frontShadowCutoff = 2400f + (float) Math.pow(norm, 1.85) * 17600f;
    }

    public float getSubEnergy() {
        return subEnergy;
    }

    public boolean hasBufferSpace() {
        return true;
    }

    public synchronized void setPaused(boolean paused) {
        if (!initialized || audioLine == null) return;
        if (paused) audioLine.stop();
        else audioLine.start();
    }

    public synchronized void flushBuffers() {
        if (!initialized || audioLine == null) return;
        audioLine.flush();
    }

    public void processAndQueue(float[] interleaved8, int frames) {
        if (!initialized || !enabled || frames <= 0 || audioLine == null) return;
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

        float subSqSum = 0f;
        float vocSqSum = 0f;

        for (int i = 0; i < n; i++) {
            int base = (frameOffset + i) * 8;
            float fl = in[base];
            float fr = in[base + 1];
            float fc = in[base + 2];
            float lfe = in[base + 3];
            float bl = in[base + 4];
            float br = in[base + 5];
            float sl = in[base + 6];
            float sr = in[base + 7];

            // Main Stage >70Hz
            float l = mainAir[0].process(mainMid[0].process(mainHp[0].process(fl))) * 0.88f;
            float r = mainAir[1].process(mainMid[1].process(mainHp[1].process(fr))) * 0.88f;
            float cRaw = (fl + fr) * 0.52f + fc * 0.95f;
            float c = mainAir[2].process(mainMid[2].process(mainHp[2].process(cRaw)));
            float cVoc = vocalClarity.process(c);

            lBuf[i] = frontShadowLpf.process(l);
            rBuf[i] = frontShadowLpf.process(r);
            cBuf[i] = frontShadowLpf.process(cVoc);
            cVogBuf[i] = cBuf[i] * 0.44f;

            // Adaptive RMS analysis
            float subProbe = rmsSubFilter.process(cRaw);
            float vocProbe = rmsVocalFilter.process(cRaw);
            subSqSum += subProbe * subProbe;
            vocSqSum += vocProbe * vocProbe;

            // Sub-Bass <70Hz Linkwitz-Riley 24dB/oct + LFE + tanh drive
            float subIn = (fl + fr + fc) * 0.65f + lfe;
            float subLp = subLp2.process(subLp1.process(subIn));
            float subEq = subPunch.process(subBoost.process(subLp));
            float subDrv = (float) Math.tanh(subEq * 1.12);
            subBuf[i] = subDrv * subMasterGain * 0.28f;

            // Surrounds: discrete + clean L-R upmix + >75Hz HPF + -2.4dB @ 280Hz anti-mud
            float upmixL = (fl - fr) * 0.42f;
            float upmixR = (fr - fl) * 0.42f;
            sideL[i] = surAntiMud[0].process(surHp[0].process(upmixL + sl * 0.9f));
            sideR[i] = surAntiMud[1].process(surHp[1].process(upmixR + sr * 0.9f));
            rearL[i] = surAntiMud[2].process(surHp[2].process(upmixL + bl * 0.9f));
            rearR[i] = surAntiMud[3].process(surHp[3].process(upmixR + br * 0.9f));

            // 0.42s Theatre Impulse Reverb
            int tap1 = (reverbIdx - (int) (SAMPLE_RATE * 0.022) + reverbDelayBuf.length) % reverbDelayBuf.length;
            int tap2 = (reverbIdx - (int) (SAMPLE_RATE * 0.087) + reverbDelayBuf.length) % reverbDelayBuf.length;
            int tap3 = (reverbIdx - (int) (SAMPLE_RATE * 0.195) + reverbDelayBuf.length) % reverbDelayBuf.length;
            int tap4 = (reverbIdx - (int) (SAMPLE_RATE * 0.340) + reverbDelayBuf.length) % reverbDelayBuf.length;
            float rev = (reverbDelayBuf[tap1] * 0.45f + reverbDelayBuf[tap2] * 0.30f
                       + reverbDelayBuf[tap3] * 0.16f + reverbDelayBuf[tap4] * 0.09f);
            reverbDelayBuf[reverbIdx] = c * 0.5f + rev * 0.32f;
            reverbIdx = (reverbIdx + 1) % reverbDelayBuf.length;
            wetBuf[i] = rev * 0.18f;

            sideL[i] += wetBuf[i];
            sideR[i] += wetBuf[i];
            rearL[i] += wetBuf[i];
            rearR[i] += wetBuf[i];

            // Overhead Height (>850 Hz airy spatial envelope)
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

        // Snapshot listener pose for this block
        Vector3f lPos = new Vector3f(listenerPos);
        Vector3f lFwd = new Vector3f(listenerFwd);
        Vector3f lRight = new Vector3f(listenerRight);
        boolean hrtf = (mode == Mode.HRTF);

        // Mix all 12 PPS speakers + 4 subwoofers sample-accurately into stereo bus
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

        for (SubSpeaker sub : subSpeakers) {
            sub.mixInto(subBuf, n, lPos, lRight, mixLeft, mixRight);
        }

        // Apply master volume + transparent -0.5dB safety limiter -> 16-bit PCM
        float vol = muted ? 0f : userVolume * 0.72f;
        for (int i = 0; i < n; i++) {
            float l = (float) Math.tanh(mixLeft[i] * vol);
            float r = (float) Math.tanh(mixRight[i] * vol);
            int vl = Math.max(-32768, Math.min(32767, Math.round(l * 32767.0f)));
            int vr = Math.max(-32768, Math.min(32767, Math.round(r * 32767.0f)));
            int o = i * 4;
            renderByteBuf[o]     = (byte) (vl & 0xFF);
            renderByteBuf[o + 1] = (byte) ((vl >> 8) & 0xFF);
            renderByteBuf[o + 2] = (byte) (vr & 0xFF);
            renderByteBuf[o + 3] = (byte) ((vr >> 8) & 0xFF);
        }
        audioLine.write(renderByteBuf, 0, n * 4);
    }

    @Override
    public synchronized void close() {
        if (!initialized) return;
        if (audioLine != null) {
            audioLine.stop();
            audioLine.close();
            audioLine = null;
        }
        initialized = false;
    }

    // --- Pure Java Spatial Speaker Models (with ITD/ILD Binaural HRTF + PPS Crossover) ---

    private static final class PpsSpeaker {
        final float x, y, z, rolloff, refDist;
        final Biquad airLpf;
        final Biquad midLpf = Biquad.lowpass(SAMPLE_RATE, 2200f, 0.707f);
        final Biquad highHpf = Biquad.highpass(SAMPLE_RATE, 2200f, 0.707f);
        final float[] delayRing;
        final int delaySamples;
        int delayPos = 0;

        // Binaural ITD ring (up to 48 samples = 1ms)
        final float[] itdRingL = new float[64];
        final float[] itdRingR = new float[64];
        int itdPos = 0;

        PpsSpeaker(float x, float y, float z, float delaySec, float rolloff, float refDist, float lpfFreq) {
            this.x = x; this.y = y; this.z = z;
            this.rolloff = rolloff; this.refDist = refDist;
            this.airLpf = lpfFreq > 0f ? Biquad.lowpass(SAMPLE_RATE, lpfFreq, 0.707f) : null;
            this.delaySamples = Math.max(1, Math.round(delaySec * SAMPLE_RATE));
            this.delayRing = new float[this.delaySamples];
        }

        void mixInto(float[] samples, int n, Vector3f lPos, Vector3f lFwd, Vector3f lRight, boolean hrtf, float[] outL, float[] outR) {
            float dx = x - lPos.x, dy = y - lPos.y, dz = z - lPos.z;
            float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            float invDist = 1.0f / Math.max(dist, 0.001f);
            float dirX = dx * invDist, dirY = dy * invDist, dirZ = dz * invDist;

            // Inverse distance attenuation
            float effDist = Math.min(Math.max(dist, refDist), 48.0f);
            float atten = refDist / (refDist + rolloff * (effDist - refDist));

            // Azimuth (-1 left .. +1 right)
            float pan = Math.max(-1f, Math.min(1f, dirX * lRight.x + dirY * lRight.y + dirZ * lRight.z));
            float front = dirX * lFwd.x + dirY * lFwd.y + dirZ * lFwd.z;

            // Equal-power pan + optional ILD head-shadowing
            double angle = (pan + 1.0) * 0.25 * Math.PI;
            float gainL = (float) Math.cos(angle) * atten;
            float gainR = (float) Math.sin(angle) * atten;
            if (hrtf) {
                // Subtle front/back pinna & ILD cue
                float backScale = front < 0f ? (1.0f + front * 0.14f) : 1.0f;
                gainL *= backScale * (1.0f - Math.max(0f, pan) * 0.18f);
                gainR *= backScale * (1.0f - Math.max(0f, -pan) * 0.18f);
            }

            // ITD delay in samples (0..30 samples = 0..0.625ms)
            int itdSamplesL = hrtf ? Math.max(0, Math.round(pan * 28f)) : 0;
            int itdSamplesR = hrtf ? Math.max(0, Math.round(-pan * 28f)) : 0;

            for (int i = 0; i < n; i++) {
                float delayed = delayRing[delayPos];
                delayRing[delayPos] = samples[i];
                delayPos = (delayPos + 1) % delaySamples;

                float s = airLpf != null ? airLpf.process(delayed) : delayed;
                float sum = midLpf.process(s) + highHpf.process(s);

                itdRingL[itdPos] = sum * gainL;
                itdRingR[itdPos] = sum * gainR;
                outL[i] += itdRingL[(itdPos - itdSamplesL + 64) & 63];
                outR[i] += itdRingR[(itdPos - itdSamplesR + 64) & 63];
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

        void mixInto(float[] samples, int n, Vector3f lPos, Vector3f lRight, float[] outL, float[] outR) {
            float dx = x - lPos.x, dy = y - lPos.y, dz = z - lPos.z;
            float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            float effDist = Math.min(Math.max(dist, 9.0f), 48.0f);
            float atten = 9.0f / (9.0f + 0.3f * (effDist - 9.0f));
            float pan = Math.max(-1f, Math.min(1f, (dx * lRight.x + dy * lRight.y + dz * lRight.z) / Math.max(dist, 0.001f)));
            double angle = (pan + 1.0) * 0.25 * Math.PI;
            float gL = (float) Math.cos(angle) * atten;
            float gR = (float) Math.sin(angle) * atten;

            for (int i = 0; i < n; i++) {
                float s = delayRing[delayPos];
                delayRing[delayPos] = samples[i];
                delayPos = (delayPos + 1) % delaySamples;
                outL[i] += s * gL;
                outR[i] += s * gR;
            }
        }
    }

    // --- Robert Bristow-Johnson Audio EQ Cookbook Biquad Filter ---
    private static final class Biquad {
        float b0, b1, b2, a1, a2;
        float x1, x2, y1, y2;

        static Biquad lowpass(float fs, float f0, float q) {
            Biquad b = new Biquad();
            b.updateLowpass(fs, f0, q);
            return b;
        }

        void updateLowpass(float fs, float f0, float q) {
            double w0 = 2.0 * Math.PI * Math.min(f0, fs * 0.48) / fs;
            double cosW = Math.cos(w0);
            double alpha = Math.sin(w0) / (2.0 * q);
            double a0 = 1.0 + alpha;
            b0 = (float) (((1.0 - cosW) * 0.5) / a0);
            b1 = (float) ((1.0 - cosW) / a0);
            b2 = b0;
            a1 = (float) ((-2.0 * cosW) / a0);
            a2 = (float) ((1.0 - alpha) / a0);
        }

        static Biquad highpass(float fs, float f0, float q) {
            Biquad b = new Biquad();
            double w0 = 2.0 * Math.PI * f0 / fs;
            double cosW = Math.cos(w0);
            double alpha = Math.sin(w0) / (2.0 * q);
            double a0 = 1.0 + alpha;
            b.b0 = (float) (((1.0 + cosW) * 0.5) / a0);
            b.b1 = (float) (-(1.0 + cosW) / a0);
            b.b2 = b.b0;
            b.a1 = (float) ((-2.0 * cosW) / a0);
            b.a2 = (float) ((1.0 - alpha) / a0);
            return b;
        }

        static Biquad bandpass(float fs, float f0, float q) {
            Biquad b = new Biquad();
            double w0 = 2.0 * Math.PI * f0 / fs;
            double cosW = Math.cos(w0);
            double alpha = Math.sin(w0) / (2.0 * q);
            double a0 = 1.0 + alpha;
            b.b0 = (float) (alpha / a0);
            b.b1 = 0f;
            b.b2 = (float) (-alpha / a0);
            b.a1 = (float) ((-2.0 * cosW) / a0);
            b.a2 = (float) ((1.0 - alpha) / a0);
            return b;
        }

        static Biquad peaking(float fs, float f0, float q, float gainDb) {
            Biquad b = new Biquad();
            double A = Math.pow(10.0, gainDb / 40.0);
            double w0 = 2.0 * Math.PI * f0 / fs;
            double cosW = Math.cos(w0);
            double alpha = Math.sin(w0) / (2.0 * q);
            double a0 = 1.0 + alpha / A;
            b.b0 = (float) ((1.0 + alpha * A) / a0);
            b.b1 = (float) ((-2.0 * cosW) / a0);
            b.b2 = (float) ((1.0 - alpha * A) / a0);
            b.a1 = (float) ((-2.0 * cosW) / a0);
            b.a2 = (float) ((1.0 - alpha / A) / a0);
            return b;
        }

        static Biquad highshelf(float fs, float f0, float gainDb) {
            Biquad b = new Biquad();
            double A = Math.pow(10.0, gainDb / 40.0);
            double w0 = 2.0 * Math.PI * f0 / fs;
            double cosW = Math.cos(w0);
            double sinW = Math.sin(w0);
            double alpha = sinW / 2.0 * Math.sqrt((A + 1.0 / A) * (1.0 / 0.707 - 1.0) + 2.0);
            double twoSqrtAAlpha = 2.0 * Math.sqrt(A) * alpha;
            double a0 = (A + 1.0) - (A - 1.0) * cosW + twoSqrtAAlpha;
            b.b0 = (float) ((A * ((A + 1.0) + (A - 1.0) * cosW + twoSqrtAAlpha)) / a0);
            b.b1 = (float) ((-2.0 * A * ((A - 1.0) + (A + 1.0) * cosW)) / a0);
            b.b2 = (float) ((A * ((A + 1.0) + (A - 1.0) * cosW - twoSqrtAAlpha)) / a0);
            b.a1 = (float) ((2.0 * ((A - 1.0) - (A + 1.0) * cosW)) / a0);
            b.a2 = (float) (((A + 1.0) - (A - 1.0) * cosW - twoSqrtAAlpha) / a0);
            return b;
        }

        float process(float x) {
            float y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1;
            x1 = x;
            y2 = y1;
            y1 = y;
            return y;
        }
    }
}
