package tz.deadparrot;

import tz.deadparrot.utils.AudioResourcesPreloader;
import tz.deadparrot.utils.SettingsPersistence;
import tz.deadparrot.utils.SystemUtils;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class SettingsDialog extends JPanel {
    private final List<JSpinner> spinners = new ArrayList<>();
    private final Set<JComponent> edited = new HashSet<>();
    private final JTextField address = new JTextField(Settings.WEB_BIND_ADDRESS, 18);
    private final JTextField port = new JTextField(String.valueOf(Settings.WEB_PORT), 5);
    private final JCheckBox preloadMarker = new JCheckBox("Preload marker audio", Settings.PLAY_MARKER);
    private final JCheckBox printSettings = new JCheckBox(GUILabels.PRINT_SETTINGS_CHECKBOX, Settings.PRINT_SETTINGS);
    private final JCheckBox darkMode = new JCheckBox(GUILabels.DARK_MODE_CHECKBOX, Settings.DARK_MODE);
    private final JCheckBox easterEgg = new JCheckBox(GUILabels.EASTER_EGG_CHECKBOX, Settings.EASTER_EGG);
    private final JCheckBox openOsSettings = new JCheckBox(GUILabels.OPEN_OS_RECORDING_SETTINGS_CHECKBOX,
            Settings.OPEN_OS_RECORDING_SETTINGS);
    private final JLabel directoryLabel = new JLabel();
    private final JButton desktopButton = new JButton(GUILabels.SAVE_TO_DESKTOP_BUTTON);
    private final JButton openDirectoryButton = new JButton(GUILabels.OPEN_DIRECTORY_BUTTON);
    private boolean saveToDesktop = Settings.SAVE_RECORDINGS_TO_DESKTOP;
    private boolean saveToCustomDir = Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR;
    private String customDirectory = Settings.CUSTOM_RECORDINGS_DIRECTORY;
    private boolean directoryChanged;
    private String markerFile = Settings.CUSTOM_MARKER_FILE;
    private boolean markerFileChanged;
    private final JLabel markerFileLabel = new JLabel();
    private final JSpinner sensitivity;
    private final JSpinner silenceThreshold;
    private final JSpinner silenceDuration;
    private final JSpinner recordingDuration;
    private final JSpinner markerInterval;

    SettingsDialog() {
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));

        JPanel directory = addSection(GUILabels.DIRECTORY_PANEL_TITLE);
        addField(directory, "Destination:", directoryLabel, "Desktop");
        JPanel directoryButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        JButton chooseDirectoryButton = new JButton(GUILabels.CHOOSE_DIRECTORY_BUTTON);
        desktopButton.setToolTipText(GUILabels.SAVE_TO_DESKTOP_BUTTON_TOOLTIP);
        chooseDirectoryButton.setToolTipText(GUILabels.CHOOSE_DIRECTORY_BUTTON_TOOLTIP);
        openDirectoryButton.setToolTipText(GUILabels.OPEN_DIRECTORY_BUTTON_TOOLTIP);
        desktopButton.addActionListener(e -> {
            saveToDesktop = true;
            saveToCustomDir = false;
            directoryChanged = true;
            refreshDirectory();
        });
        chooseDirectoryButton.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                selectCustomDirectory(chooser.getSelectedFile().toPath());
            }
        });
        openDirectoryButton.addActionListener(e -> openDirectory());
        directoryButtons.add(desktopButton);
        directoryButtons.add(chooseDirectoryButton);
        directoryButtons.add(openDirectoryButton);
        addWideComponent(directory, directoryButtons);
        refreshDirectory();

        JPanel options = addSection("General settings");
        printSettings.setToolTipText(GUILabels.PRINT_SETTINGS_CHECKBOX_TOOLTIP);
        darkMode.setToolTipText(GUILabels.DARK_MODE_CHECKBOX_TOOLTIP);
        easterEgg.setToolTipText(GUILabels.EASTER_EGG_CHECKBOX_TOOLTIP);
        openOsSettings.setToolTipText(GUILabels.OPEN_OS_RECORDING_SETTINGS_CHECKBOX_TOOLTIP);
        addField(options, "", printSettings, onOff(Settings.DEFAULT_PRINT_SETTINGS));
        addField(options, "", darkMode, onOff(Settings.DEFAULT_DARK_MODE));
        addField(options, "", easterEgg, onOff(Settings.DEFAULT_EASTER_EGG));
        addField(options, "", openOsSettings, onOff(Settings.DEFAULT_OPEN_OS_RECORDING_SETTINGS));

        JPanel web = addSection("Webapp settings");
        addField(web, "Bind address:", address, Settings.DEFAULT_WEB_BIND_ADDRESS);
        addField(web, "Port:", port, Settings.DEFAULT_WEB_PORT);
        addNote(web, "Changes require an application restart. Remote binds require DEADPARROT_WEB_TOKEN.");

        JPanel sound = addSection("Sound Detection Sensitivity");
        sensitivity = addSpinner(sound, "Threshold (0-32767):", Settings.SOUND_DETECTION_SENSITIVITY,
                0, 32767, Settings.DEFAULT_SOUND_DETECTION_SENSITIVITY);
        addNote(sound, "Higher values are less sensitive.");

        JPanel silence = addSection("Silence Detection Settings");
        silenceThreshold = addSpinner(silence, "Threshold:", Settings.SILENCE_THRESHOLD,
                0, 32768, Settings.DEFAULT_SILENCE_THRESHOLD);
        silenceDuration = addSpinner(silence, "Duration (ms):", Settings.SILENCE_DURATION_MS,
                1, Integer.MAX_VALUE, Settings.DEFAULT_SILENCE_DURATION_MS);
        addNote(silence, "Input sample scale: 8-bit 0-128; 16-bit 0-32768.");

        JPanel recording = addSection("Maximum Recording time per file");
        recordingDuration = addSpinner(recording, "Maximum duration (ms):", Settings.MAX_RECORDING_TIME_MS,
                1, Integer.MAX_VALUE, Settings.DEFAULT_MAX_RECORDING_TIME_MS);

        JPanel marker = addSection("Marker Mode Options");
        markerInterval = addSpinner(marker, "Marker interval (ms):", Settings.MARKER_TIME,
                1, Integer.MAX_VALUE, Settings.DEFAULT_MARKER_TIME);
        addField(marker, "", preloadMarker, Settings.DEFAULT_PLAY_MARKER ? "on" : "off");
        JPanel markerFileControls = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        JButton chooseMarker = new JButton("Choose WAV...");
        JButton defaultMarker = new JButton("Use default");
        chooseMarker.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setFileFilter(new FileNameExtensionFilter("WAV audio", "wav"));
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                selectMarkerFile(chooser.getSelectedFile().toPath());
            }
        });
        defaultMarker.addActionListener(e -> selectMarkerFile(null));
        markerFileControls.add(markerFileLabel);
        markerFileControls.add(chooseMarker);
        markerFileControls.add(defaultMarker);
        refreshMarkerFile();
        addField(marker, "Marker audio:", markerFileControls, "bundled sound");
        addNote(marker, "PCM WAV only. Preload does not enable playback; audio changes apply on restart.");

        for (JSpinner spinner : spinners) {
            spinner.addChangeListener(e -> edited.add(spinner));
            trackText(((JSpinner.DefaultEditor) spinner.getEditor()).getTextField(), spinner);
        }
        trackText(address, address);
        trackText(port, port);
        for (JCheckBox box : List.of(preloadMarker, printSettings, darkMode, easterEgg, openOsSettings)) {
            box.addItemListener(e -> edited.add(box));
        }
    }

    private void trackText(JTextField text, JComponent field) {
        text.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) { edited.add(field); }
            @Override
            public void removeUpdate(DocumentEvent e) { edited.add(field); }
            @Override
            public void changedUpdate(DocumentEvent e) { edited.add(field); }
        });
    }

    static boolean show(Component parent, RepeaterController controller) {
        SettingsDialog dialog;
        synchronized (controller) {
            dialog = new SettingsDialog();
        }
        JScrollPane scroll = new JScrollPane(dialog);
        scroll.setPreferredSize(new Dimension(690, 500));
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        while (JOptionPane.showConfirmDialog(parent, scroll, "Settings",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                boolean saved;
                synchronized (controller) {
                    dialog.apply();
                    saved = SettingsPersistence.saveSettings();
                }
                if (!saved) {
                    JOptionPane.showMessageDialog(parent, "Settings changed in memory but could not be saved.",
                            "Settings not saved", JOptionPane.ERROR_MESSAGE);
                }
                return true;
            } catch (ParseException | IllegalArgumentException e) {
                JOptionPane.showMessageDialog(parent, "Enter valid values within the allowed ranges.",
                        "Invalid settings", JOptionPane.ERROR_MESSAGE);
            } catch (IOException | SecurityException e) {
                JOptionPane.showMessageDialog(parent, "Could not apply settings: " + e.getMessage(),
                        "Invalid settings", JOptionPane.ERROR_MESSAGE);
            }
        }
        return false;
    }

    void apply() throws ParseException, IOException {
        for (JSpinner spinner : spinners) {
            spinner.commitEdit();
            SpinnerNumberModel model = (SpinnerNumberModel) spinner.getModel();
            int value = ((Number) spinner.getValue()).intValue();
            if (value < ((Number) model.getMinimum()).intValue()
                    || value > ((Number) model.getMaximum()).intValue()) {
                throw new IllegalArgumentException("Value outside the allowed range.");
            }
        }
        if (address.getText().trim().isEmpty()) {
            throw new IllegalArgumentException("The bind address cannot be empty.");
        }
        int webPort = Integer.parseInt(port.getText().trim());
        if (webPort < 1 || webPort > 65535) {
            throw new IllegalArgumentException("Web port must be between 1 and 65535.");
        }
        if (markerFileChanged && markerFile != null) {
            AudioResourcesPreloader.validateMarker(Path.of(markerFile));
        }
        if (directoryChanged) {
            Files.createDirectories(Path.of(selectedDirectory()));
        }

        if (directoryChanged) {
            Settings.SAVE_RECORDINGS_TO_DESKTOP = saveToDesktop;
            Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR = saveToCustomDir;
            Settings.CUSTOM_RECORDINGS_DIRECTORY = customDirectory;
        }
        if (edited.contains(printSettings)) Settings.PRINT_SETTINGS = printSettings.isSelected();
        if (edited.contains(darkMode)) Settings.DARK_MODE = darkMode.isSelected();
        if (edited.contains(easterEgg)) Settings.EASTER_EGG = easterEgg.isSelected();
        if (edited.contains(openOsSettings)) Settings.OPEN_OS_RECORDING_SETTINGS = openOsSettings.isSelected();
        if (edited.contains(address)) Settings.WEB_BIND_ADDRESS = address.getText().trim();
        if (edited.contains(port)) Settings.WEB_PORT = webPort;
        if (edited.contains(sensitivity)) Settings.SOUND_DETECTION_SENSITIVITY = (int) sensitivity.getValue();
        if (edited.contains(silenceThreshold)) Settings.SILENCE_THRESHOLD = (int) silenceThreshold.getValue();
        if (edited.contains(silenceDuration)) Settings.SILENCE_DURATION_MS = (int) silenceDuration.getValue();
        if (edited.contains(recordingDuration)) Settings.MAX_RECORDING_TIME_MS = (int) recordingDuration.getValue();
        if (edited.contains(markerInterval)) Settings.MARKER_TIME = (int) markerInterval.getValue();
        if (edited.contains(preloadMarker)) Settings.PLAY_MARKER = preloadMarker.isSelected();
        if (markerFileChanged) Settings.CUSTOM_MARKER_FILE = markerFile;
        edited.clear();
        directoryChanged = false;
        markerFileChanged = false;
    }

    void selectMarkerFile(Path file) {
        markerFile = file == null ? null : file.toAbsolutePath().normalize().toString();
        markerFileChanged = true;
        refreshMarkerFile();
    }

    private void refreshMarkerFile() {
        markerFileLabel.setText(markerFile == null ? "Bundled sound" : SystemUtils.shortenPath(markerFile, 30));
        markerFileLabel.setToolTipText(markerFile);
    }

    void selectCustomDirectory(Path parent) {
        customDirectory = parent.resolve("Recordings").toAbsolutePath().normalize() + File.separator;
        saveToDesktop = false;
        saveToCustomDir = true;
        directoryChanged = true;
        refreshDirectory();
    }

    private String selectedDirectory() {
        return saveToDesktop ? Settings.OUTPUT_DESKTOP_FOLDER_PATH : saveToCustomDir ? customDirectory : null;
    }

    private void refreshDirectory() {
        String path = selectedDirectory();
        directoryLabel.setText(path == null ? GUILabels.DIR_NOT_SET
                : saveToDesktop ? GUILabels.DIR_DESKTOP : GUILabels.DIR + SystemUtils.shortenPath(path, 40));
        directoryLabel.setToolTipText(path);
        desktopButton.setEnabled(!saveToDesktop && Settings.OUTPUT_DESKTOP_FOLDER_PATH != null);
        openDirectoryButton.setEnabled(path != null);
    }

    private void openDirectory() {
        try {
            Path path = Path.of(selectedDirectory());
            Files.createDirectories(path);
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                throw new IOException("Opening folders is not supported on this system.");
            }
            Desktop.getDesktop().open(path.toFile());
        } catch (IOException | SecurityException | IllegalArgumentException e) {
            JOptionPane.showMessageDialog(this, "Could not open the recordings directory: " + e.getMessage(),
                    "Open directory", JOptionPane.ERROR_MESSAGE);
        }
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }

    private JPanel addSection(String title) {
        JPanel section = new JPanel(new GridBagLayout());
        section.setBorder(new TitledBorder(title));
        section.setAlignmentX(Component.LEFT_ALIGNMENT);
        section.setMaximumSize(new Dimension(Integer.MAX_VALUE, section.getPreferredSize().height));
        add(section);
        return section;
    }

    private JSpinner addSpinner(JPanel section, String label, int value, int min, int max, int defaultValue) {
        JSpinner spinner = new JSpinner(new SpinnerNumberModel(value, min, max, 1));
        spinners.add(spinner);
        addField(section, label, spinner, defaultValue);
        return spinner;
    }

    private void addField(JPanel section, String text, JComponent field, Object defaultValue) {
        int row = section.getComponentCount() / 3;
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridy = row;
        constraints.insets = new Insets(3, 5, 3, 5);
        constraints.anchor = GridBagConstraints.LINE_START;
        JLabel label = new JLabel(text);
        label.setLabelFor(field);
        section.add(label, constraints);
        constraints.gridx = 1;
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        section.add(field, constraints);
        constraints.gridx = 2;
        constraints.weightx = 0;
        constraints.fill = GridBagConstraints.NONE;
        section.add(new JLabel("Default: " + defaultValue), constraints);
        updateSectionSize(section);
    }

    private void addNote(JPanel section, String text) {
        addWideComponent(section, new JLabel(text));
    }

    private void addWideComponent(JPanel section, JComponent component) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridy = section.getComponentCount() / 3;
        constraints.gridwidth = 3;
        constraints.anchor = GridBagConstraints.LINE_START;
        constraints.insets = new Insets(3, 5, 3, 5);
        section.add(component, constraints);
        updateSectionSize(section);
    }

    private void updateSectionSize(JPanel section) {
        section.setMaximumSize(new Dimension(Integer.MAX_VALUE, section.getPreferredSize().height));
    }
}
