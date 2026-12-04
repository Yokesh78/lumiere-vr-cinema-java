# Lumière VR Cinema (Java Edition)

A Java 21 + LWJGL 3 (OpenGL 3.3 Core, OpenXR, NanoVG, STB, Native File Dialog) desktop & VR cinema application featuring:

- **4K Video & Hi-Res/Dolby Audio Playback**: FFmpeg-backed decoder (`.mp4`, `.mkv`, `.webm`, `.mov`, `.m4v`, `.avi`, `.flac`, `.wav`, `.mp3`, `.m4a`, `.aac`, `.ogg`, `.opus`) with SHA-1 cached WAV fallback.
- **12-Channel IMAX PPS + Atmos Spatial Audio**: Sample-accurate Java DSP with 2.2 kHz woofer/tweeter crossover, 24 dB/oct Linkwitz-Riley <70 Hz sub-bass, Haas delays (16–22 ms), 0.42s theatre impulse reverb, head-shadow LPF, zero-lag head tracking, and binaural ITD/ILD HRTF vs discrete modes.
- **4 Switchable 3D Environments**: IMAX Theatre, Forest Campfire, VIP Lounge, and Neon Wave with real-time 4-pass GPU Gaussian blur & GLSL wall/ceiling GI + specular reflections.
- **60fps Procedural Demo Reel & Apple Music-Style Visualizer**: Sub-bass beat-pulsing cover art with zero-dependency FLAC/ID3v2 metadata parsing.
- **Apple Liquid Glass UI & OpenXR VR**: Blur + RGB chromatic dispersion backdrop shader, physical spring solver, 1:1 pointer-capture scrubber, 6×12 interactive seat map, and curved 3D `VrSpatialPanel`.

## Build & Run

Requirements: **Java 21+** and **Apache Maven 3.9+** (plus `ffmpeg` on PATH or in `vr-cinema/node_modules/ffmpeg-static/ffmpeg.exe`).

```bash
mvn clean package -DskipTests
java -jar target/lumiere-vr-cinema-1.0.0.jar
```

### Run Unit Tests
```bash
mvn test-compile
java -ea -cp "target/test-classes;target/lumiere-vr-cinema-1.0.0.jar" com.lumiere.LumiereTests
```

## Android APK (`android/`)

An Android Java port (OpenGL ES 3.0, `MediaExtractor`/`MediaCodec` hardware 4K decode, `AudioTrack` 12-channel IMAX spatial audio, Gyroscope head tracking, and Side-by-Side Stereo VR mode) is located in `android/`.

- **GitHub Releases / Actions**: Every push to `main` automatically builds `lumiere-vr-cinema-android.apk` via `.github/workflows/build-apk.yml` and attaches it to **Releases** (`v1.0.0-android`) and **Actions Artifacts**.
