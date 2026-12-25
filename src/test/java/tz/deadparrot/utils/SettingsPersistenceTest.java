package tz.deadparrot.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tz.deadparrot.Settings;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.junit.jupiter.api.Assertions.*;

class SettingsPersistenceTest {
    @TempDir
    Path directory;

    @Test
    void persistsMarkerFileAndLoadsLegacyDefault() throws Exception {
        String original = Settings.CUSTOM_MARKER_FILE;
        Path file = directory.resolve("settings.properties");
        try {
            String marker = directory.resolve("marker.wav").toString();
            Settings.CUSTOM_MARKER_FILE = marker;
            assertTrue(SettingsPersistence.saveSettings(file));
            Settings.CUSTOM_MARKER_FILE = null;
            SettingsPersistence.loadSettings(file);
            assertEquals(marker, Settings.CUSTOM_MARKER_FILE);
            Files.writeString(file, "markerMode=false\n");
            SettingsPersistence.loadSettings(file);
            assertNull(Settings.CUSTOM_MARKER_FILE);
        } finally {
            Settings.CUSTOM_MARKER_FILE = original;
        }
    }

    @Test
    void customDirectoryDoesNotRequireTrailingSeparator() {
        boolean originalKeep = Settings.KEEP_RECORDINGS;
        boolean originalDesktop = Settings.SAVE_RECORDINGS_TO_DESKTOP;
        boolean originalCustom = Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR;
        String originalDirectory = Settings.CUSTOM_RECORDINGS_DIRECTORY;
        try {
            Settings.KEEP_RECORDINGS = true;
            Settings.SAVE_RECORDINGS_TO_DESKTOP = false;
            Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = true;
            Settings.CUSTOM_RECORDINGS_DIRECTORY = directory.toString();
            assertEquals(directory, FileUtils.generateOutputFile().toPath().getParent());
            Settings.CUSTOM_RECORDINGS_DIRECTORY = null;
            assertNull(FileUtils.generateOutputFile());
        } finally {
            Settings.KEEP_RECORDINGS = originalKeep;
            Settings.SAVE_RECORDINGS_TO_DESKTOP = originalDesktop;
            Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = originalCustom;
            Settings.CUSTOM_RECORDINGS_DIRECTORY = originalDirectory;
        }
    }

    @Test
    void persistsCustomDirectoryAndRejectsLegacyMissingPath() throws Exception {
        boolean originalDesktop = Settings.SAVE_RECORDINGS_TO_DESKTOP;
        boolean originalCustom = Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR;
        String originalDirectory = Settings.CUSTOM_RECORDINGS_DIRECTORY;
        Path file = directory.resolve("settings.properties");
        try {
            Settings.SAVE_RECORDINGS_TO_DESKTOP = false;
            Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = true;
            Settings.CUSTOM_RECORDINGS_DIRECTORY = directory.resolve("Recordings").toString();
            assertTrue(SettingsPersistence.saveSettings(file));
            Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = false;
            Settings.CUSTOM_RECORDINGS_DIRECTORY = null;
            SettingsPersistence.loadSettings(file);
            assertTrue(Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR);
            assertEquals(directory.resolve("Recordings").toString(), Settings.CUSTOM_RECORDINGS_DIRECTORY);

            Files.writeString(file, "customRecordingsDirectory=\n", StandardOpenOption.APPEND);
            SettingsPersistence.loadSettings(file);
            assertFalse(Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR);
        } finally {
            Settings.SAVE_RECORDINGS_TO_DESKTOP = originalDesktop;
            Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = originalCustom;
            Settings.CUSTOM_RECORDINGS_DIRECTORY = originalDirectory;
        }
    }

    @Test
    void persistsNewSettingsAndRejectsInvalidValues() throws Exception {
        int sensitivity = Settings.SOUND_DETECTION_SENSITIVITY;
        int threshold = Settings.SILENCE_THRESHOLD;
        int silence = Settings.SILENCE_DURATION_MS;
        int maximum = Settings.MAX_RECORDING_TIME_MS;
        int interval = Settings.MARKER_TIME;
        boolean preload = Settings.PLAY_MARKER;
        String bind = Settings.WEB_BIND_ADDRESS;
        int port = Settings.WEB_PORT;
        Path file = directory.resolve("settings.properties");
        try {
            Settings.SOUND_DETECTION_SENSITIVITY = 1234;
            Settings.SILENCE_THRESHOLD = 456;
            Settings.SILENCE_DURATION_MS = 2345;
            Settings.MAX_RECORDING_TIME_MS = 45000;
            Settings.MARKER_TIME = 12345;
            Settings.PLAY_MARKER = true;
            Settings.WEB_BIND_ADDRESS = "localhost";
            Settings.WEB_PORT = 12345;
            assertTrue(SettingsPersistence.saveSettings(file));

            Settings.SOUND_DETECTION_SENSITIVITY = 0;
            Settings.SILENCE_THRESHOLD = 0;
            Settings.SILENCE_DURATION_MS = 1;
            Settings.MAX_RECORDING_TIME_MS = 1;
            Settings.MARKER_TIME = 1;
            Settings.PLAY_MARKER = false;
            Settings.WEB_BIND_ADDRESS = "127.0.0.1";
            Settings.WEB_PORT = 1;
            SettingsPersistence.loadSettings(file);
            assertEquals(1234, Settings.SOUND_DETECTION_SENSITIVITY);
            assertEquals(456, Settings.SILENCE_THRESHOLD);
            assertEquals(2345, Settings.SILENCE_DURATION_MS);
            assertEquals(45000, Settings.MAX_RECORDING_TIME_MS);
            assertEquals(12345, Settings.MARKER_TIME);
            assertTrue(Settings.PLAY_MARKER);
            assertEquals("localhost", Settings.WEB_BIND_ADDRESS);
            assertEquals(12345, Settings.WEB_PORT);

            Files.writeString(file, "soundDetectionSensitivity=32768\nsilenceThreshold=-1\n"
                    + "silenceDurationMs=0\nmaxRecordingTimeMs=bad\nmarkerTime=0\nwebPort=65536\n",
                    StandardOpenOption.APPEND);
            SettingsPersistence.loadSettings(file);
            assertEquals(1234, Settings.SOUND_DETECTION_SENSITIVITY);
            assertEquals(456, Settings.SILENCE_THRESHOLD);
            assertEquals(2345, Settings.SILENCE_DURATION_MS);
            assertEquals(45000, Settings.MAX_RECORDING_TIME_MS);
            assertEquals(12345, Settings.MARKER_TIME);
            assertEquals(12345, Settings.WEB_PORT);
        } finally {
            Settings.SOUND_DETECTION_SENSITIVITY = sensitivity;
            Settings.SILENCE_THRESHOLD = threshold;
            Settings.SILENCE_DURATION_MS = silence;
            Settings.MAX_RECORDING_TIME_MS = maximum;
            Settings.MARKER_TIME = interval;
            Settings.PLAY_MARKER = preload;
            Settings.WEB_BIND_ADDRESS = bind;
            Settings.WEB_PORT = port;
        }
    }
}
