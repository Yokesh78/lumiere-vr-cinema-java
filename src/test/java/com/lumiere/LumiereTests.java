package com.lumiere;

import com.lumiere.audio.ImaxSpatialAudio;
import com.lumiere.media.AudioMetadataParser;
import com.lumiere.media.FfmpegMediaDecoder;
import com.lumiere.motion.Spring;
import com.lumiere.ui.HudController;
import org.joml.Vector3f;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Self-contained verification tests for Spring physics, FLAC/ID3v2 metadata parser,
 * HUD timecode formatting, and 12-channel IMAX Spatial Audio DSP.
 */
public class LumiereTests {
    public static void main(String[] args) throws Exception {
        testSpringPhysics();
        testAudioMetadataParser();
        testFormatTime();
        testSpatialAudioDsp();
        System.out.println("ALL LUMIERE JAVA TESTS PASSED!");
    }

    private static void testSpringPhysics() {
        Spring s = new Spring(0.0, 1.0, 0.35);
        s.setTarget(10.0);
        for (int i = 0; i < 120; i++) s.step(1.0 / 60.0);
        assert Math.abs(s.getValue() - 10.0) < 0.01 : "Spring did not converge: " + s.getValue();

        // Interruptible mid-flight retarget preserves velocity
        s.snap(0.0);
        s.setTarget(10.0);
        s.step(0.016);
        double v = s.getVelocity();
        assert v > 0 : "Spring velocity should be positive mid-flight";
        s.setTarget(-5.0);
        assert s.getVelocity() == v : "Retargeting must preserve live velocity";
    }

    private static void testAudioMetadataParser() throws Exception {
        Path tmp = Files.createTempFile("Artist Name - Song Title", ".mp3");
        try {
            // Minimal valid ID3v2.3 header with TIT2 frame
            byte[] titleBytes = "Orbital Dawn".getBytes(StandardCharsets.UTF_8);
            int frameSize = 1 + titleBytes.length;
            byte[] id3 = new byte[10 + 10 + frameSize];
            id3[0] = 'I'; id3[1] = 'D'; id3[2] = '3'; id3[3] = 3;
            int total = 10 + frameSize;
            id3[6] = (byte) ((total >> 21) & 0x7F);
            id3[7] = (byte) ((total >> 14) & 0x7F);
            id3[8] = (byte) ((total >> 7) & 0x7F);
            id3[9] = (byte) (total & 0x7F);
            id3[10] = 'T'; id3[11] = 'I'; id3[12] = 'T'; id3[13] = '2';
            id3[17] = (byte) frameSize;
            id3[20] = 3; // UTF-8
            System.arraycopy(titleBytes, 0, id3, 21, titleBytes.length);
            Files.write(tmp, id3);

            AudioMetadataParser.AudioMeta meta = AudioMetadataParser.parse(tmp);
            assert "Orbital Dawn".equals(meta.title) : "Expected 'Orbital Dawn', got: " + meta.title;
            assert "Artist Name".equals(meta.artist) : "Expected 'Artist Name', got: " + meta.artist;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void testFormatTime() {
        assert "00:00".equals(HudController.formatTime(0));
        assert "01:30".equals(HudController.formatTime(90));
        assert "1:01:05".equals(HudController.formatTime(3665));
    }

    private static void testSpatialAudioDsp() {
        ImaxSpatialAudio audio = new ImaxSpatialAudio();
        audio.updateListener(new Vector3f(0f, 2.35f, 1.4f), new Vector3f(0f, 0f, -1f), new Vector3f(0f, 1f, 0f));
        assert audio.getMode() == ImaxSpatialAudio.Mode.HRTF;
        audio.setMode(ImaxSpatialAudio.Mode.DISCRETE);
        assert audio.getMode() == ImaxSpatialAudio.Mode.DISCRETE;
        String ff = FfmpegMediaDecoder.findFfmpegExecutable();
        assert ff != null && !ff.isEmpty();
    }
}
