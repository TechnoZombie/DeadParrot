package tz.deadparrot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import java.awt.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SettingsDialogTest {
    @TempDir
    Path directory;

    @Test
    void portTextFieldValidatesInputAndAcceptsRangeBoundaries() throws Exception {
        int originalPort = Settings.WEB_PORT;
        try {
            SwingUtilities.invokeAndWait(() -> {
                SettingsDialog dialog = new SettingsDialog();
                JTextField port = (JTextField) section(dialog, "Webapp settings").getComponent(4);
                assertEquals(String.valueOf(originalPort), port.getText());
                for (String invalid : new String[]{"", "abc", "0", "65536", "99999999999"}) {
                    port.setText(invalid);
                    assertThrows(IllegalArgumentException.class, dialog::apply);
                    assertEquals(originalPort, Settings.WEB_PORT);
                }
                port.setText("1");
                assertDoesNotThrow(dialog::apply);
                assertEquals(1, Settings.WEB_PORT);
                port.setText("65535");
                assertDoesNotThrow(dialog::apply);
                assertEquals(65535, Settings.WEB_PORT);
            });
        } finally {
            Settings.WEB_PORT = originalPort;
        }
    }

    @Test
    void directoryButtonsStageChangesWithoutSaving() throws Exception {
        String originalDesktopPath = Settings.OUTPUT_DESKTOP_FOLDER_PATH;
        boolean originalDesktop = Settings.SAVE_RECORDINGS_TO_DESKTOP;
        boolean originalCustom = Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR;
        String originalDirectory = Settings.CUSTOM_RECORDINGS_DIRECTORY;
        try {
            Settings.OUTPUT_DESKTOP_FOLDER_PATH = directory.resolve("Desktop").toString();
            SwingUtilities.invokeAndWait(() -> {
                SettingsDialog dialog = new SettingsDialog();
                JPanel saveDirectory = section(dialog, "Save Directory");
                JPanel buttons = (JPanel) saveDirectory.getComponent(3);
                JButton desktop = (JButton) buttons.getComponent(0);
                JButton open = (JButton) buttons.getComponent(2);
                dialog.selectCustomDirectory(directory);
                assertTrue(desktop.isEnabled());
                assertTrue(open.isEnabled());
                desktop.doClick();
                assertFalse(desktop.isEnabled());
                assertEquals("Dir: Desktop", ((JLabel) saveDirectory.getComponent(1)).getText());
                assertEquals(originalDesktop, Settings.SAVE_RECORDINGS_TO_DESKTOP);
                assertEquals(originalCustom, Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR);
                assertEquals(originalDirectory, Settings.CUSTOM_RECORDINGS_DIRECTORY);
                assertFalse(Files.exists(directory.resolve("Desktop")));
            });
        } finally {
            Settings.OUTPUT_DESKTOP_FOLDER_PATH = originalDesktopPath;
        }
    }

    @Test
    void invalidDirectoryDoesNotApplySettings() throws Exception {
        Path file = Files.createFile(directory.resolve("not-a-directory"));
        String originalDirectory = Settings.CUSTOM_RECORDINGS_DIRECTORY;
        boolean originalCustom = Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR;
        SwingUtilities.invokeAndWait(() -> {
            SettingsDialog dialog = new SettingsDialog();
            dialog.selectCustomDirectory(file);
            assertThrows(IOException.class, dialog::apply);
            assertEquals(originalDirectory, Settings.CUSTOM_RECORDINGS_DIRECTORY);
            assertEquals(originalCustom, Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR);
        });
    }

    @Test
    void markerSelectionIsStagedValidatedAndCanBeReset() throws Exception {
        String original = Settings.CUSTOM_MARKER_FILE;
        Path marker = directory.resolve("marker.wav");
        try (var source = getClass().getResourceAsStream("/Marker.wav")) {
            Files.copy(source, marker);
        }
        Path invalid = directory.resolve("invalid.wav");
        Files.writeString(invalid, "not audio");
        try {
            Settings.CUSTOM_MARKER_FILE = null;
            SwingUtilities.invokeAndWait(() -> {
                SettingsDialog dialog = new SettingsDialog();
                dialog.selectMarkerFile(directory.resolve("missing.wav"));
                assertThrows(IOException.class, dialog::apply);
                assertNull(Settings.CUSTOM_MARKER_FILE);
                dialog.selectMarkerFile(invalid);
                assertThrows(IOException.class, dialog::apply);
                assertNull(Settings.CUSTOM_MARKER_FILE);
                dialog.selectMarkerFile(marker);
                assertNull(Settings.CUSTOM_MARKER_FILE);
                assertDoesNotThrow(dialog::apply);
                assertEquals(marker.toAbsolutePath().normalize().toString(), Settings.CUSTOM_MARKER_FILE);
                dialog.selectMarkerFile(null);
                assertDoesNotThrow(dialog::apply);
                assertNull(Settings.CUSTOM_MARKER_FILE);
            });
        } finally {
            Settings.CUSTOM_MARKER_FILE = original;
        }
    }

    @Test
    void groupsAllSettingsAndAppliesOnlyAfterValidation() throws Exception {
        int originalPort = Settings.WEB_PORT;
        String originalAddress = Settings.WEB_BIND_ADDRESS;
        int originalSensitivity = Settings.SOUND_DETECTION_SENSITIVITY;
        int originalThreshold = Settings.SILENCE_THRESHOLD;
        int originalSilence = Settings.SILENCE_DURATION_MS;
        int originalRecording = Settings.MAX_RECORDING_TIME_MS;
        int originalMarker = Settings.MARKER_TIME;
        boolean originalPreload = Settings.PLAY_MARKER;
        boolean originalDesktop = Settings.SAVE_RECORDINGS_TO_DESKTOP;
        boolean originalCustom = Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR;
        String originalDirectory = Settings.CUSTOM_RECORDINGS_DIRECTORY;
        boolean originalPrint = Settings.PRINT_SETTINGS;
        boolean originalDark = Settings.DARK_MODE;
        boolean originalEasterEgg = Settings.EASTER_EGG;
        boolean originalOpenOs = Settings.OPEN_OS_RECORDING_SETTINGS;
        try {
            SwingUtilities.invokeAndWait(() -> {
                SettingsDialog dialog = new SettingsDialog();
                assertEquals(7, dialog.getComponentCount());
                JPanel general = section(dialog, "General settings");
                section(dialog, "Save Directory");
                JPanel web = section(dialog, "Webapp settings");
                JPanel sound = section(dialog, "Sound Detection Sensitivity");
                JPanel silence = section(dialog, "Silence Detection Settings");
                JPanel recording = section(dialog, "Maximum Recording time per file");
                JPanel marker = section(dialog, "Marker Mode Options");
                assertDefault(web, 0, Settings.DEFAULT_WEB_BIND_ADDRESS);
                assertDefault(web, 1, Settings.DEFAULT_WEB_PORT);
                assertDefault(sound, 0, Settings.DEFAULT_SOUND_DETECTION_SENSITIVITY);
                assertDefault(silence, 0, Settings.DEFAULT_SILENCE_THRESHOLD);
                assertDefault(silence, 1, Settings.DEFAULT_SILENCE_DURATION_MS);
                assertDefault(recording, 0, Settings.DEFAULT_MAX_RECORDING_TIME_MS);
                assertDefault(marker, 0, Settings.DEFAULT_MARKER_TIME);
                assertDefault(marker, 1, Settings.DEFAULT_PLAY_MARKER ? "on" : "off");
                assertDefault(general, 0, Settings.DEFAULT_PRINT_SETTINGS ? "on" : "off");
                assertDefault(general, 1, Settings.DEFAULT_DARK_MODE ? "on" : "off");
                assertDefault(general, 2, Settings.DEFAULT_EASTER_EGG ? "on" : "off");
                assertDefault(general, 3, Settings.DEFAULT_OPEN_OS_RECORDING_SETTINGS ? "on" : "off");
                assertEquals("Open OS Recording settings on repeater start",
                        ((JCheckBox) general.getComponent(10)).getText());

                JTextField address = (JTextField) web.getComponent(1);
                JTextField port = (JTextField) web.getComponent(4);
                address.setText("localhost");
                port.setText("12345");
                ((JSpinner) sound.getComponent(1)).setValue(1234);
                ((JSpinner) silence.getComponent(1)).setValue(456);
                ((JSpinner) silence.getComponent(4)).setValue(2345);
                ((JSpinner) recording.getComponent(1)).setValue(45000);
                ((JSpinner) marker.getComponent(1)).setValue(12000);
                ((JCheckBox) marker.getComponent(4)).setSelected(true);
                ((JCheckBox) general.getComponent(1)).setSelected(!originalPrint);
                ((JCheckBox) general.getComponent(4)).setSelected(!originalDark);
                ((JCheckBox) general.getComponent(7)).setSelected(!originalEasterEgg);
                ((JCheckBox) general.getComponent(10)).setSelected(!originalOpenOs);
                dialog.selectCustomDirectory(directory);
                assertEquals(originalPort, Settings.WEB_PORT);
                assertEquals(originalSensitivity, Settings.SOUND_DETECTION_SENSITIVITY);
                assertEquals(originalDirectory, Settings.CUSTOM_RECORDINGS_DIRECTORY);
                assertFalse(Files.exists(directory.resolve("Recordings")));

                address.setText(" ");
                assertThrows(IllegalArgumentException.class, dialog::apply);
                assertEquals(originalPort, Settings.WEB_PORT);
                assertEquals(originalSensitivity, Settings.SOUND_DETECTION_SENSITIVITY);
                assertFalse(Files.exists(directory.resolve("Recordings")));
                address.setText("localhost");
                assertDoesNotThrow(dialog::apply);
                assertEquals("localhost", Settings.WEB_BIND_ADDRESS);
                assertEquals(12345, Settings.WEB_PORT);
                assertEquals(1234, Settings.SOUND_DETECTION_SENSITIVITY);
                assertEquals(456, Settings.SILENCE_THRESHOLD);
                assertEquals(2345, Settings.SILENCE_DURATION_MS);
                assertEquals(45000, Settings.MAX_RECORDING_TIME_MS);
                assertEquals(12000, Settings.MARKER_TIME);
                assertTrue(Settings.PLAY_MARKER);
                assertFalse(Settings.SAVE_RECORDINGS_TO_DESKTOP);
                assertTrue(Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR);
                assertEquals(directory.resolve("Recordings").toAbsolutePath().normalize(),
                        Path.of(Settings.CUSTOM_RECORDINGS_DIRECTORY));
                assertTrue(Files.isDirectory(directory.resolve("Recordings")));
                assertEquals(!originalPrint, Settings.PRINT_SETTINGS);
                assertEquals(!originalDark, Settings.DARK_MODE);
                assertEquals(!originalEasterEgg, Settings.EASTER_EGG);
                assertEquals(!originalOpenOs, Settings.OPEN_OS_RECORDING_SETTINGS);
            });
        } finally {
            Settings.WEB_PORT = originalPort;
            Settings.WEB_BIND_ADDRESS = originalAddress;
            Settings.SOUND_DETECTION_SENSITIVITY = originalSensitivity;
            Settings.SILENCE_THRESHOLD = originalThreshold;
            Settings.SILENCE_DURATION_MS = originalSilence;
            Settings.MAX_RECORDING_TIME_MS = originalRecording;
            Settings.MARKER_TIME = originalMarker;
            Settings.PLAY_MARKER = originalPreload;
            Settings.SAVE_RECORDINGS_TO_DESKTOP = originalDesktop;
            Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = originalCustom;
            Settings.CUSTOM_RECORDINGS_DIRECTORY = originalDirectory;
            Settings.PRINT_SETTINGS = originalPrint;
            Settings.DARK_MODE = originalDark;
            Settings.EASTER_EGG = originalEasterEgg;
            Settings.OPEN_OS_RECORDING_SETTINGS = originalOpenOs;
        }
    }

    private JPanel section(SettingsDialog dialog, String title) {
        for (Component component : dialog.getComponents()) {
            if (component instanceof JPanel panel && panel.getBorder() instanceof TitledBorder border
                    && title.equals(border.getTitle())) {
                return panel;
            }
        }
        throw new AssertionError("Missing section: " + title);
    }

    private void assertDefault(JPanel section, int row, Object expected) {
        assertEquals("Default: " + expected, ((JLabel) section.getComponent(row * 3 + 2)).getText());
    }
}
