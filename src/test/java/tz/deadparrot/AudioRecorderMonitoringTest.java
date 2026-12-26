package tz.deadparrot;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class AudioRecorderMonitoringTest {
    @TempDir
    Path directory;

    private final boolean originalKeep = Settings.KEEP_RECORDINGS;
    private final boolean originalDesktop = Settings.SAVE_RECORDINGS_TO_DESKTOP;
    private final boolean originalCustom = Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR;
    private final boolean originalMonitor = Settings.LIVE_MONITOR_ENABLED;
    private final String originalDirectory = Settings.CUSTOM_RECORDINGS_DIRECTORY;

    @AfterEach
    void restoreSettings() {
        Settings.KEEP_RECORDINGS = originalKeep;
        Settings.SAVE_RECORDINGS_TO_DESKTOP = originalDesktop;
        Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = originalCustom;
        Settings.LIVE_MONITOR_ENABLED = originalMonitor;
        Settings.CUSTOM_RECORDINGS_DIRECTORY = originalDirectory;
    }

    @Test
    void monitoringWithoutRecordingSendsAudioWithoutCreatingFiles() throws Exception {
        configure();
        AtomicReference<CaptureState> mode = new AtomicReference<>(new CaptureState(CaptureMode.OFF));
        TestPlayer player = new TestPlayer();
        AudioRecorder recorder = new AudioRecorder(mode, player);
        try (LiveAudioBroadcaster.Subscription subscription = LiveAudioBroadcaster.getInstance().subscribe()) {
            run(recorder, mode, List.of(CaptureMode.OFF, CaptureMode.OFF));
            assertEquals(8, player.audio.size());
            assertNotNull(subscription.poll(1, TimeUnit.SECONDS));
            try (var files = Files.list(directory)) {
                assertEquals(0, files.count());
            }
        } finally {
            recorder.shutdown();
        }
    }

    @Test
    void recordingStartsAndStopsDuringOneMonitoredTransmission() throws Exception {
        configure();
        AtomicReference<CaptureState> mode = new AtomicReference<>(new CaptureState(CaptureMode.OFF));
        TestPlayer player = new TestPlayer();
        AudioRecorder recorder = new AudioRecorder(mode, player);
        try {
            List<Boolean> states = new java.util.ArrayList<>();
            run(recorder, mode, List.of(CaptureMode.OFF, CaptureMode.SPY, CaptureMode.SPY,
                    CaptureMode.OFF, CaptureMode.SPY, CaptureMode.OFF), states);
            assertEquals(List.of(false, false, true, true, false, true), states);
            assertFalse(recorder.isRecording());
            assertEquals(24, player.audio.size());
            try (var files = Files.list(directory)) {
                List<byte[]> recordings = files.map(path -> {
                    try {
                        return Files.readAllBytes(path);
                    } catch (java.io.IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }).sorted((a, b) -> Integer.compare(b.length, a.length)).toList();
                assertEquals(2, recordings.size());
                assertArrayEquals(new byte[]{1, 0, 1, 0, 2, 0, 2, 0},
                        java.util.Arrays.copyOfRange(recordings.get(0), 44, recordings.get(0).length));
                assertArrayEquals(new byte[]{4, 0, 4, 0},
                        java.util.Arrays.copyOfRange(recordings.get(1), 44, recordings.get(1).length));
                assertEquals(8, recordings.get(0)[40]);
                assertEquals(4, recordings.get(1)[40]);
            }

        } finally {
            recorder.shutdown();
        }
    }

    @Test
    void normalModeReplaysTheSegmentWhileMonitoringContinues() throws Exception {
        configure();
        AtomicReference<CaptureState> mode = new AtomicReference<>(new CaptureState(CaptureMode.OFF));
        TestPlayer player = new TestPlayer();
        AudioRecorder recorder = new AudioRecorder(mode, player);
        try {
            run(recorder, mode, List.of(CaptureMode.OFF, CaptureMode.NORMAL, CaptureMode.OFF));
            assertEquals(12, player.audio.size());
            assertTrue(player.played.await(2, TimeUnit.SECONDS));
            assertArrayEquals(new byte[]{1, 0, 1, 0}, player.replayed);
        } finally {
            recorder.shutdown();
        }
    }

    @Test
    void recordingStatusClearsWhenInputFails() throws Exception {
        configure();
        AtomicReference<CaptureState> mode = new AtomicReference<>(new CaptureState(CaptureMode.SPY));
        AudioRecorder recorder = new AudioRecorder(mode, new TestPlayer());
        InputStream input = new InputStream() {
            private boolean first = true;

            @Override
            public int read() {
                throw new UnsupportedOperationException();
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws java.io.IOException {
                if (first) {
                    first = false;
                    java.util.Arrays.fill(bytes, offset, offset + 4, (byte) 0);
                    return 4;
                }
                assertTrue(recorder.isRecording());
                throw new java.io.IOException("input failed");
            }
        };
        try (AudioInputStream audio = new AudioInputStream(input,
                new AudioFormat(16000, 16, 1, true, false), javax.sound.sampled.AudioSystem.NOT_SPECIFIED)) {
            assertThrows(java.io.IOException.class,
                    () -> recorder.recordWithMonitoring(audio, new AtomicBoolean(), new AtomicBoolean(true)));
            assertFalse(recorder.isRecording());
        } finally {
            recorder.shutdown();
        }
    }

    private void configure() {
        Settings.KEEP_RECORDINGS = true;
        Settings.SAVE_RECORDINGS_TO_DESKTOP = false;
        Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = true;
        Settings.CUSTOM_RECORDINGS_DIRECTORY = directory.toString() + java.io.File.separator;
        Settings.LIVE_MONITOR_ENABLED = true;
    }

    private void run(AudioRecorder recorder, AtomicReference<CaptureState> mode, List<CaptureMode> modes)
            throws Exception {
        run(recorder, mode, modes, new java.util.ArrayList<>());
    }

    private void run(AudioRecorder recorder, AtomicReference<CaptureState> mode, List<CaptureMode> modes,
                     List<Boolean> states) throws Exception {
        InputStream input = new InputStream() {
            private int index;

            @Override
            public int read() {
                throw new UnsupportedOperationException();
            }

            @Override
            public int read(byte[] bytes, int offset, int length) {
                if (index == modes.size()) {
                    return -1;
                }
                states.add(recorder.isRecording());
                CaptureMode next = modes.get(index);
                if (mode.get().mode() != next) {
                    mode.set(new CaptureState(next));
                }
                bytes[offset] = (byte) index;
                bytes[offset + 1] = 0;
                bytes[offset + 2] = (byte) index;
                bytes[offset + 3] = 0;
                index++;
                return 4;
            }
        };
        AudioFormat format = new AudioFormat(16000, 16, 1, true, false);
        try (AudioInputStream audio = new AudioInputStream(input, format, modes.size() * 2L)) {
            recorder.recordWithMonitoring(audio, new AtomicBoolean(), new AtomicBoolean(true));
        }
    }

    private static final class TestPlayer extends AudioPlayer {
        private final ByteArrayOutputStream audio = new ByteArrayOutputStream();
        private final java.util.concurrent.CountDownLatch played = new java.util.concurrent.CountDownLatch(1);
        private volatile byte[] replayed;

        @Override
        public synchronized void playLiveAudio(byte[] bytes, int length, AudioFormat format) {
            audio.write(bytes, 0, length);
        }

        @Override
        public synchronized void stopLiveAudio() {
        }

        @Override
        public void playLeadingPing() {
        }

        @Override
        public void play(java.io.File file) {
            try {
                byte[] wav = Files.readAllBytes(file.toPath());
                replayed = java.util.Arrays.copyOfRange(wav, 44, wav.length);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            } finally {
                played.countDown();
            }
        }
    }
}
