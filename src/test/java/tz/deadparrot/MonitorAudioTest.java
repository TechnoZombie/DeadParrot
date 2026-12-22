package tz.deadparrot;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioFormat;

import static org.junit.jupiter.api.Assertions.*;

class MonitorAudioTest {
    private final boolean originalMonitor = Settings.LIVE_MONITOR_ENABLED;
    private final int originalVolume = MonitorAudio.hostVolume();

    @AfterEach
    void restoreSettings() {
        Settings.LIVE_MONITOR_ENABLED = originalMonitor;
        MonitorAudio.setHostVolume(originalVolume);
        MonitorAudio.resetLevel();
    }

    @Test
    void scalesSignedPcmWithoutChangingTheInput() {
        byte[] audio = {0, 64, 0, (byte) 0xc0};
        MonitorAudio.setHostVolume(50);
        assertArrayEquals(new byte[]{0, 32, 0, (byte) 0xe0},
                MonitorAudio.applyHostVolume(audio, audio.length, new AudioFormat(16000, 16, 1, true, false)));
        assertArrayEquals(new byte[]{0, 64, 0, (byte) 0xc0}, audio);
    }

    @Test
    void mutesUnsignedSamplesAtTheirMidpointAndPreservesPadding() {
        AudioFormat format = new AudioFormat(AudioFormat.Encoding.PCM_UNSIGNED, 8000, 8, 2, 3, 8000, false);
        byte[] audio = {0, (byte) 255, 42};
        MonitorAudio.setHostVolume(0);
        assertArrayEquals(new byte[]{(byte) 128, (byte) 128, 42},
                MonitorAudio.applyHostVolume(audio, audio.length, format));
    }

    @Test
    void scalesBigEndian24BitAndLittleEndian32Bit() {
        MonitorAudio.setHostVolume(50);
        assertArrayEquals(new byte[]{0x20, 0, 0, (byte) 0xe0, 0, 0},
                MonitorAudio.applyHostVolume(new byte[]{0x40, 0, 0, (byte) 0xc0, 0, 0}, 6,
                        new AudioFormat(48000, 24, 1, true, true)));
        assertArrayEquals(new byte[]{0, 0, 0, 0x20, 0, 0, 0, (byte) 0xe0},
                MonitorAudio.applyHostVolume(new byte[]{0, 0, 0, 0x40, 0, 0, 0, (byte) 0xc0}, 8,
                        new AudioFormat(48000, 32, 1, true, false)));
    }

    @Test
    void measuresInputBeforeVolumeAndClearsWhenMonitoringIsOff() {
        Settings.LIVE_MONITOR_ENABLED = true;
        MonitorAudio.setHostVolume(0);
        AudioFormat format = new AudioFormat(16000, 16, 1, true, false);
        MonitorAudio.updateLevel(new byte[]{0, 64, 0, (byte) 0xc0}, 4, format);
        assertEquals(90, MonitorAudio.level());
        MonitorAudio.updateLevel(new byte[]{0, 0}, 2, format);
        assertEquals(0, MonitorAudio.level());
        MonitorAudio.updateLevel(new byte[]{(byte) 0xff, 0x7f}, 2, format);
        assertEquals(100, MonitorAudio.level());
        Settings.LIVE_MONITOR_ENABLED = false;
        assertEquals(0, MonitorAudio.level());
    }

    @Test
    void rejectsInvalidVolume() {
        assertThrows(IllegalArgumentException.class, () -> MonitorAudio.setHostVolume(-1));
        assertThrows(IllegalArgumentException.class, () -> MonitorAudio.setHostVolume(101));
    }
}
