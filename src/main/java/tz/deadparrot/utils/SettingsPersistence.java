package tz.deadparrot.utils;

import lombok.extern.slf4j.Slf4j;
import tz.deadparrot.Settings;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Properties;

@Slf4j
public class SettingsPersistence {

    private static final String SETTINGS_FILE = "deadparrot.settings";

    public static synchronized boolean saveSettings() {
        return saveSettings(Path.of(SETTINGS_FILE));
    }

    static synchronized boolean saveSettings(Path file) {

        Properties properties = new Properties();

        properties.setProperty("spyMode", String.valueOf(Settings.SPY_MODE));

        properties.setProperty("markerMode", String.valueOf(Settings.MARKER_MODE));

        properties.setProperty("keepRecordings", String.valueOf(Settings.KEEP_RECORDINGS));

        properties.setProperty("printSettings", String.valueOf(Settings.PRINT_SETTINGS));

        properties.setProperty("darkMode", String.valueOf(Settings.DARK_MODE));

        properties.setProperty("openOSRecordingSettings", String.valueOf(Settings.OPEN_OS_RECORDING_SETTINGS));

        properties.setProperty("saveToDesktop", String.valueOf(Settings.SAVE_RECORDINGS_TO_DESKTOP));

        properties.setProperty("saveToCustomDir", String.valueOf(Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR));
        if (Settings.CUSTOM_RECORDINGS_DIRECTORY != null) {
            properties.setProperty("customRecordingsDirectory", Settings.CUSTOM_RECORDINGS_DIRECTORY);
        }

        properties.setProperty("easterEgg", String.valueOf(Settings.EASTER_EGG));
        properties.setProperty("webBindAddress", Settings.WEB_BIND_ADDRESS);
        properties.setProperty("webPort", String.valueOf(Settings.WEB_PORT));
        properties.setProperty("soundDetectionSensitivity", String.valueOf(Settings.SOUND_DETECTION_SENSITIVITY));
        properties.setProperty("silenceThreshold", String.valueOf(Settings.SILENCE_THRESHOLD));
        properties.setProperty("silenceDurationMs", String.valueOf(Settings.SILENCE_DURATION_MS));
        properties.setProperty("maxRecordingTimeMs", String.valueOf(Settings.MAX_RECORDING_TIME_MS));
        properties.setProperty("markerTime", String.valueOf(Settings.MARKER_TIME));
        properties.setProperty("playMarker", String.valueOf(Settings.PLAY_MARKER));
        if (Settings.CUSTOM_MARKER_FILE != null) {
            properties.setProperty("customMarkerFile", Settings.CUSTOM_MARKER_FILE);
        }

        // Audio device and format settings
        if (Settings.SELECTED_INPUT_DEVICE != null) {
            properties.setProperty("selectedInputDevice", Settings.SELECTED_INPUT_DEVICE);
        }

        if (Settings.SELECTED_OUTPUT_DEVICE != null) {
            properties.setProperty("selectedOutputDevice", Settings.SELECTED_OUTPUT_DEVICE);
        }

        if (Settings.SELECTED_AUDIO_FORMAT != null) {
            properties.setProperty("selectedAudioFormat", Settings.SELECTED_AUDIO_FORMAT);
        }

        try (FileOutputStream fos = new FileOutputStream(file.toFile())) {

            properties.store(fos, "DeadParrot Settings");

            return true;

        } catch (IOException e) {
            log.error("Failed to save settings.", e);
            return false;
        }
    }

    public static synchronized void loadSettings() {
        loadSettings(Path.of(SETTINGS_FILE));
    }

    static synchronized void loadSettings(Path file) {

        Properties properties = new Properties();

        try (FileInputStream fis = new FileInputStream(file.toFile())) {

            properties.load(fis);

            Settings.SPY_MODE = Boolean.parseBoolean(properties.getProperty("spyMode", "false"));

            Settings.MARKER_MODE = Boolean.parseBoolean(properties.getProperty("markerMode", "false"));

            Settings.KEEP_RECORDINGS = Boolean.parseBoolean(properties.getProperty("keepRecordings", "true"));

            Settings.PRINT_SETTINGS = Boolean.parseBoolean(properties.getProperty("printSettings", "false"));

            Settings.DARK_MODE = Boolean.parseBoolean(properties.getProperty("darkMode", "true"));

            Settings.OPEN_OS_RECORDING_SETTINGS = Boolean.parseBoolean(properties.getProperty("openOSRecordingSettings", "false"));

            Settings.SAVE_RECORDINGS_TO_DESKTOP = Boolean.parseBoolean(properties.getProperty("saveToDesktop", "true"));

            Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = Boolean.parseBoolean(properties.getProperty("saveToCustomDir", "false"));
            Settings.CUSTOM_RECORDINGS_DIRECTORY = properties.getProperty("customRecordingsDirectory");
            if (Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR
                    && (Settings.CUSTOM_RECORDINGS_DIRECTORY == null || Settings.CUSTOM_RECORDINGS_DIRECTORY.isBlank())) {
                log.warn("Saved custom recordings directory is missing; select a save directory in settings.");
                Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = false;
            }

            Settings.EASTER_EGG = Boolean.parseBoolean(properties.getProperty("easterEgg", "false"));
            Settings.WEB_BIND_ADDRESS = properties.getProperty("webBindAddress", Settings.WEB_BIND_ADDRESS);
            Settings.WEB_PORT = readInt(properties, "webPort", Settings.WEB_PORT, 1, 65535);
            Settings.SOUND_DETECTION_SENSITIVITY = readInt(properties, "soundDetectionSensitivity",
                    Settings.SOUND_DETECTION_SENSITIVITY, 0, 32767);
            Settings.SILENCE_THRESHOLD = readInt(properties, "silenceThreshold", Settings.SILENCE_THRESHOLD, 0, 32768);
            Settings.SILENCE_DURATION_MS = readInt(properties, "silenceDurationMs", Settings.SILENCE_DURATION_MS, 1, Integer.MAX_VALUE);
            Settings.MAX_RECORDING_TIME_MS = readInt(properties, "maxRecordingTimeMs", Settings.MAX_RECORDING_TIME_MS, 1, Integer.MAX_VALUE);
            Settings.MARKER_TIME = readInt(properties, "markerTime", Settings.MARKER_TIME, 1, Integer.MAX_VALUE);
            Settings.PLAY_MARKER = Boolean.parseBoolean(properties.getProperty("playMarker",
                    String.valueOf(Settings.PLAY_MARKER)));
            String markerFile = properties.getProperty("customMarkerFile");
            Settings.CUSTOM_MARKER_FILE = markerFile == null || markerFile.isBlank() ? null : markerFile;

            // Audio device and format settings
            Settings.SELECTED_INPUT_DEVICE = properties.getProperty("selectedInputDevice", null);
            Settings.SELECTED_OUTPUT_DEVICE = properties.getProperty("selectedOutputDevice", null);
            Settings.SELECTED_AUDIO_FORMAT = properties.getProperty("selectedAudioFormat", null);

            log.info("Settings loaded successfully.");

        } catch (IOException e) {

            log.warn("No settings file found. Using defaults.");
        }
    }

    private static int readInt(Properties properties, String key, int fallback, int min, int max) {
        String value = properties.getProperty(key);
        if (value == null) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(value);
            if (parsed >= min && parsed <= max) {
                return parsed;
            }
        } catch (NumberFormatException e) {
            // Report invalid or out-of-range values consistently below.
        }
        log.warn("Invalid {} in settings; using {}.", key, fallback);
        return fallback;
    }
}