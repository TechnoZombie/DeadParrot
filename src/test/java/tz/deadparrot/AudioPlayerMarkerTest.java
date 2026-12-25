package tz.deadparrot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.SourceDataLine;
import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class AudioPlayerMarkerTest {
    @TempDir
    Path directory;

    @Test
    void playsCustomCopyAndNeverDeletesOriginal() throws Exception {
        boolean originalMode = Settings.MARKER_MODE;
        String originalFile = Settings.CUSTOM_MARKER_FILE;
        Path marker = directory.resolve("custom.wav");
        try (var source = getClass().getResourceAsStream("/Marker.wav")) {
            Files.copy(source, marker);
        }
        Files.write(marker, new byte[]{1, 2, 3, 4}, StandardOpenOption.APPEND);
        try {
            Settings.MARKER_MODE = true;
            Settings.CUSTOM_MARKER_FILE = marker.toString();
            CapturingPlayer player = new CapturingPlayer();
            player.playMarker();
            assertNotNull(player.played);
            assertNotEquals(marker, player.played.toPath());
            assertEquals(-1, Files.mismatch(marker, player.played.toPath()));
            player.stopAndDelete();
            assertFalse(player.played.exists());
            assertTrue(Files.exists(marker));
        } finally {
            Settings.MARKER_MODE = originalMode;
            Settings.CUSTOM_MARKER_FILE = originalFile;
        }
    }

    @Test
    void usesBundledMarkerWhenNoCustomFileIsSelected() throws Exception {
        boolean originalMode = Settings.MARKER_MODE;
        String originalFile = Settings.CUSTOM_MARKER_FILE;
        try {
            Settings.MARKER_MODE = true;
            Settings.CUSTOM_MARKER_FILE = null;
            CapturingPlayer player = new CapturingPlayer();
            player.playMarker();
            assertNotNull(player.played);
            try (var source = getClass().getResourceAsStream("/Marker.wav")) {
                assertArrayEquals(source.readAllBytes(), Files.readAllBytes(player.played.toPath()));
            } finally {
                player.stopAndDelete();
            }
        } finally {
            Settings.MARKER_MODE = originalMode;
            Settings.CUSTOM_MARKER_FILE = originalFile;
        }
    }

    @Test
    void missingCustomFileDoesNotSilentlyPlayDefault() {
        boolean originalMode = Settings.MARKER_MODE;
        String originalFile = Settings.CUSTOM_MARKER_FILE;
        try {
            Settings.MARKER_MODE = true;
            Settings.CUSTOM_MARKER_FILE = directory.resolve("missing.wav").toString();
            CapturingPlayer player = new CapturingPlayer();
            player.playMarker();
            assertNull(player.played);
        } finally {
            Settings.MARKER_MODE = originalMode;
            Settings.CUSTOM_MARKER_FILE = originalFile;
        }
    }

    @Test
    void shutdownClosesMonitorLineWhileWriteIsBlocked() throws Exception {
        closesMonitorLineWhileWriteIsBlocked(true);
    }

    @Test
    void stopLiveAudioClosesMonitorLineWhileWriteIsBlocked() throws Exception {
        closesMonitorLineWhileWriteIsBlocked(false);
    }

    private void closesMonitorLineWhileWriteIsBlocked(boolean shutdownPlayer) throws Exception {
        boolean originalMonitor = Settings.LIVE_MONITOR_ENABLED;
        Settings.LIVE_MONITOR_ENABLED = true;
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        AtomicBoolean open = new AtomicBoolean(true);
        SourceDataLine line = (SourceDataLine) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{SourceDataLine.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isOpen": return open.get();
                        case "write":
                            writing.countDown();
                            closed.await(5, TimeUnit.SECONDS);
                            return (int) args[2];
                        case "close":
                            open.set(false);
                            closed.countDown();
                            return null;
                        default: return null;
                    }
                });
        AudioPlayer player = new AudioPlayer();
        var field = AudioPlayer.class.getDeclaredField("liveMonitorLine");
        field.setAccessible(true);
        field.set(player, line);
        Thread writer = new Thread(() -> player.playLiveAudio(
                new byte[2], 2, new AudioFormat(8000, 16, 1, true, false)));
        writer.setDaemon(true);
        Thread shutdown = new Thread(shutdownPlayer ? player::shutdown : player::stopLiveAudio);
        shutdown.setDaemon(true);
        try {
            writer.start();
            assertTrue(writing.await(2, TimeUnit.SECONDS));
            shutdown.start();
            assertTrue(closed.await(2, TimeUnit.SECONDS), "stopping must close the blocked line");
            shutdown.join(2000);
            writer.join(2000);
            assertFalse(shutdown.isAlive());
            assertFalse(writer.isAlive());
        } finally {
            closed.countDown();
            writer.join(2000);
            shutdown.join(2000);
            Settings.LIVE_MONITOR_ENABLED = originalMonitor;
        }
    }

    private static class CapturingPlayer extends AudioPlayer {
        File played;

        @Override
        public void play(File file) {
            played = file;
        }
    }
}
