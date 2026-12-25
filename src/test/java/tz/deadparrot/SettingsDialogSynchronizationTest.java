package tz.deadparrot;

import org.junit.jupiter.api.Test;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import java.awt.Component;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SettingsDialogSynchronizationTest {
    @Test
    void applyingOnlyEditedFieldsPreservesChangesFromWeb() throws Exception {
        int sensitivity = Settings.SOUND_DETECTION_SENSITIVITY;
        int threshold = Settings.SILENCE_THRESHOLD;
        int duration = Settings.SILENCE_DURATION_MS;
        int recording = Settings.MAX_RECORDING_TIME_MS;
        int interval = Settings.MARKER_TIME;
        boolean dark = Settings.DARK_MODE;
        boolean preload = Settings.PLAY_MARKER;
        boolean spy = Settings.SPY_MODE;
        String marker = Settings.CUSTOM_MARKER_FILE;
        try {
            Settings.SOUND_DETECTION_SENSITIVITY = 100;
            Settings.SILENCE_THRESHOLD = 100;
            Settings.SILENCE_DURATION_MS = 100;
            Settings.MAX_RECORDING_TIME_MS = 100;
            Settings.MARKER_TIME = 100;
            Settings.SPY_MODE = false;
            Settings.DARK_MODE = false;
            Settings.PLAY_MARKER = false;
            Settings.CUSTOM_MARKER_FILE = "old-marker.wav";
            RepeaterController controller = new RepeaterController(Processor::new, () -> true, Path.of("."));
            SwingUtilities.invokeAndWait(() -> {
                SettingsDialog dialog = new SettingsDialog();
                JSpinner localThreshold = (JSpinner) section(dialog, "Silence Detection Settings").getComponent(1);
                ((JSpinner.DefaultEditor) localThreshold.getEditor()).getTextField().setText("111");
                controller.configureWebSettings(Map.of(
                        "soundDetectionSensitivity", "200", "silenceThreshold", "222",
                        "silenceDurationMs", "400", "maxRecordingTimeMs", "500",
                        "markerTime", "300", "darkMode", "true", "playMarker", "true", "markerAudio", ""));
                synchronized (controller) {
                    assertDoesNotThrow(dialog::apply);
                }
                assertEquals(111, Settings.SILENCE_THRESHOLD);
                assertEquals(200, Settings.SOUND_DETECTION_SENSITIVITY);
                assertEquals(400, Settings.SILENCE_DURATION_MS);
                assertEquals(500, Settings.MAX_RECORDING_TIME_MS);
                assertEquals(300, Settings.MARKER_TIME);
                assertTrue(Settings.DARK_MODE);
                assertTrue(Settings.PLAY_MARKER);
                assertNull(Settings.CUSTOM_MARKER_FILE);

                controller.configureWebSettings(Map.of("silenceThreshold", "333"));
                synchronized (controller) {
                    assertDoesNotThrow(dialog::apply);
                }
                assertEquals(333, Settings.SILENCE_THRESHOLD);
            });
        } finally {
            Settings.SOUND_DETECTION_SENSITIVITY = sensitivity;
            Settings.SILENCE_THRESHOLD = threshold;
            Settings.SILENCE_DURATION_MS = duration;
            Settings.MAX_RECORDING_TIME_MS = recording;
            Settings.MARKER_TIME = interval;
            Settings.DARK_MODE = dark;
            Settings.PLAY_MARKER = preload;
            Settings.SPY_MODE = spy;
            Settings.CUSTOM_MARKER_FILE = marker;
        }
    }

    private static JPanel section(SettingsDialog dialog, String title) {
        for (Component component : dialog.getComponents()) {
            if (component instanceof JPanel panel && panel.getBorder() instanceof TitledBorder border
                    && title.equals(border.getTitle())) return panel;
        }
        throw new AssertionError("Missing section: " + title);
    }
}
