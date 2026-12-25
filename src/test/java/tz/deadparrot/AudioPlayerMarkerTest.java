package tz.deadparrot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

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

    private static class CapturingPlayer extends AudioPlayer {
        File played;

        @Override
        public void play(File file) {
            played = file;
        }
    }
}
