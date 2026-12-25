package tz.deadparrot;

import com.formdev.flatlaf.util.SystemInfo;
import lombok.extern.slf4j.Slf4j;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import java.awt.*;
import java.awt.event.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import org.slf4j.LoggerFactory;

import com.formdev.flatlaf.FlatLightLaf;
import com.formdev.flatlaf.FlatDarculaLaf;
import tz.deadparrot.utils.*;
import javax.sound.sampled.AudioFormat;

@Slf4j
public class DeadParrotGUI extends JFrame {
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final String DEFAULT_FORMAT = "Default Format";
    private boolean updatingUI = false;
    private volatile boolean audioDevicesLoaded;

    // GUI components
    private JTextArea consoleOutput;
    private JButton startButton;
    private JButton stopButton;

    // Audio Device Selection
    private JComboBox<AudioDeviceManager.AudioDevice> inputDeviceCombo;
    private JComboBox<AudioDeviceManager.AudioDevice> outputDeviceCombo;
    private JComboBox<String> audioFormatCombo;

    private final Color stopButtonColor = new Color(155, 0, 20);

    private JCheckBox spyModeEnabled;
    private JCheckBox markerModeEnabled;
    private JCheckBox keepRecordingsEnabled;
    private JToggleButton liveAudioMonitorEnabled;
    private JSlider hostMonitorVolume;
    private JLabel hostMonitorVolumeLabel;
    private JProgressBar monitorLevel;

    private JLabel statusLabel;
    private JLabel recordingStatusLabel;
    private JLabel listenerStatusLabel;

    // Runtime state
    private boolean isRunning = false;
    private final RepeaterController controller;
    private final Runnable saveSettings;

    private final Timer controllerUiTimer;
    private final Timer monitorUiTimer;
    private State displayedControllerState = State.STOPPED;
    private GuiLogAppender guiLogAppender;

    public DeadParrotGUI() {
        this(new RepeaterController());
    }

    public DeadParrotGUI(RepeaterController controller) {
        this(controller, true, SettingsPersistence::saveSettings);
    }

    DeadParrotGUI(RepeaterController controller, boolean loadSettings, Runnable saveSettings) {
        this.controller = controller;
        this.saveSettings = saveSettings;
        if (loadSettings) SettingsPersistence.loadSettings();
        SystemUtils.detectOSandSetPaths(false);
        setupLookAndFeel();
        initializeGUI();
        setupLogAppender();
        loadCurrentSettings();
        controllerUiTimer = new Timer(500, _ -> refreshControllerUi());
        controllerUiTimer.start();
        monitorUiTimer = new Timer(100, _ -> refreshMonitorUi());
        monitorUiTimer.start();
    }

    private void setupLookAndFeel() {
        // Enable rounded window corners (macOS & Windows 11 native support)
        if (SystemInfo.isLinux) {
            JFrame.setDefaultLookAndFeelDecorated(true);
            JDialog.setDefaultLookAndFeelDecorated(true);
        }

        try {
            if (Settings.DARK_MODE) {
                UIManager.setLookAndFeel(new FlatDarculaLaf());
            } else {
                UIManager.setLookAndFeel(new FlatLightLaf());
            }
        } catch (Exception e) {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (ClassNotFoundException | InstantiationException | IllegalAccessException |
                     UnsupportedLookAndFeelException ex) {
                log.error("Failed to set look and feel", ex);
            }
        }
    }

    private void initializeGUI() {
        setTitle("DeadParrot Ham Radio Repeater v2.0");
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        // setSize(1200, 650);

        // rounded corners on macOS
        getRootPane().putClientProperty("apple.awt.windowCornerRadius", 12); // macOS only

        // Sets the window size to a percentage of the screen resolution. For example, 75% = 0.75
        Dimension size = SystemUtils.getScaledScreenSize(0.75);
        setSize(size);

        setLocationRelativeTo(null);
        setLayout(new BorderLayout());
        java.net.URL iconUrl = getClass().getResource("/img/DeadParrotSmall.png");
        if (iconUrl != null) {
            setIconImage(new ImageIcon(iconUrl).getImage());
        }

        // Add menu bar
        setJMenuBar(createMenuBar());

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                handleExit();
            }
        });

        JPanel northPanel = new JPanel(new BorderLayout());
        northPanel.add(createControlPanel(), BorderLayout.NORTH);
        northPanel.add(createAudioSelectionPanel(), BorderLayout.SOUTH);

        add(northPanel, BorderLayout.NORTH);
        add(createConsolePanel(), BorderLayout.CENTER);
        add(createAudioControlsPanel(), BorderLayout.SOUTH);
        add(createStatusPanel(), BorderLayout.PAGE_END);
    }

    private void setupLogAppender() {
        guiLogAppender = new GuiLogAppender();
        guiLogAppender.setContext((LoggerContext) LoggerFactory.getILoggerFactory());
        guiLogAppender.start();

        Logger rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        rootLogger.addAppender(guiLogAppender);
    }

    private JMenuBar createMenuBar() {
        JMenuBar menuBar = new JMenuBar();

        // Audio Tools Menu
        JMenu audioToolsMenu = new JMenu("Audio Tools");
        audioToolsMenu.setMnemonic(KeyEvent.VK_A);

        JMenuItem runAudioProbeItem = new JMenuItem("Run Audio Probe");
        runAudioProbeItem.setToolTipText(GUILabels.AUDIO_PROBE_BUTTON_TOOLTIP);
        runAudioProbeItem.addActionListener(e -> runAudioProbe(runAudioProbeItem));

        JMenuItem openPlaybackSettingsItem = new JMenuItem("Open Playback Settings");
        openPlaybackSettingsItem.setToolTipText(GUILabels.OPEN_PLAYBACK_SETTINGS_BUTTON_TOOLTIP);
        openPlaybackSettingsItem.addActionListener(e -> SoundSettingsOpener.openPlaybackSettings());

        JMenuItem openRecordingSettingsItem = new JMenuItem("Open Recording Settings");
        openRecordingSettingsItem.setToolTipText(GUILabels.OPEN_RECORDING_SETTINGS_BUTTON_TOOLTIP);
        openRecordingSettingsItem.addActionListener(e -> SoundSettingsOpener.openRecordingSettings());

        audioToolsMenu.add(runAudioProbeItem);
        audioToolsMenu.addSeparator();
        audioToolsMenu.add(openPlaybackSettingsItem);
        audioToolsMenu.add(openRecordingSettingsItem);

        menuBar.add(audioToolsMenu);
        menuBar.add(createSettingsMenu(() -> {
            boolean previousDarkMode = Settings.DARK_MODE;
            if (SettingsDialog.show(this, controller) && previousDarkMode != Settings.DARK_MODE) {
                setLookAndFeel(Settings.DARK_MODE);
                updateConsoleColors(Settings.DARK_MODE);
                logToConsole(GUILabels.LOG_DARK_MODE + Settings.DARK_MODE);
            }
        }));

        return menuBar;
    }

    static JMenu createSettingsMenu(Runnable openSettings) {
        JMenu menu = new JMenu("Settings") {
            @Override
            public void setPopupMenuVisible(boolean visible) {
                // This top-level menu opens a dialog instead of a popup menu.
            }
        };
        menu.setMnemonic(KeyEvent.VK_S);
        Runnable activate = () -> {
            MenuSelectionManager.defaultManager().clearSelectedPath();
            SwingUtilities.invokeLater(openSettings);
        };
        menu.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.ALT_DOWN_MASK), "openSettings");
        menu.getActionMap().put("openSettings", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (menu.isEnabled()) {
                    activate.run();
                }
            }
        });
        menu.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && menu.isEnabled()) {
                    activate.run();
                }
            }
        });
        menu.addMenuListener(new MenuListener() {
            @Override
            public void menuSelected(MenuEvent e) {
                if (!(EventQueue.getCurrentEvent() instanceof MouseEvent)) {
                    activate.run();
                }
            }

            @Override
            public void menuDeselected(MenuEvent e) {
            }

            @Override
            public void menuCanceled(MenuEvent e) {
            }
        });
        return menu;
    }

    private JPanel createControlPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(new TitledBorder(GUILabels.CONTROL_PANEL_TITLE));

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 20, 10));
       // startButton = new JButton("▶ START");
        startButton = new JButton(GUILabels.START_BUTTON);
        stopButton = new JButton(GUILabels.STOP_BUTTON);
        liveAudioMonitorEnabled = new JToggleButton("MONITOR");
        liveAudioMonitorEnabled.setToolTipText(GUILabels.LIVE_AUDIO_MONITOR_CHECKBOX_TOOLTIP);
       // stopButton.setEnabled(true);
        stopButton.setForeground(stopButtonColor);

        startButton.addActionListener(e -> {
            if (!controller.isRepeaterEnabled()) startRepeater();
        });

        stopButton.addActionListener(e -> {
            if (controller.isRepeaterEnabled()) stopRepeater();
        });
        liveAudioMonitorEnabled.addActionListener(e -> {
            try {
                controller.setLiveMonitorEnabled(liveAudioMonitorEnabled.isSelected());
            } catch (IllegalStateException ex) {
                logToConsole(ex.getMessage());
            }
            refreshControllerUi();
        });

        buttonPanel.add(startButton);
        buttonPanel.add(stopButton);
        buttonPanel.add(liveAudioMonitorEnabled);

        JPanel monitorPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 2));
        hostMonitorVolume = new JSlider(0, 100, controller.getHostMonitorVolume());
        hostMonitorVolume.setPreferredSize(new Dimension(150, 30));
        hostMonitorVolume.setToolTipText("Adjust host monitor playback without changing recordings or remote audio.");
        hostMonitorVolume.getAccessibleContext().setAccessibleName("Host monitor volume");
        hostMonitorVolumeLabel = new JLabel(hostMonitorVolume.getValue() + "%");
        hostMonitorVolume.addChangeListener(_ -> {
            controller.setHostMonitorVolume(hostMonitorVolume.getValue());
            hostMonitorVolumeLabel.setText(hostMonitorVolume.getValue() + "%");
        });
        monitorLevel = new MonitorLevelBar();
        monitorLevel.setToolTipText("Incoming signal level before monitor volume (-60 to 0 dBFS).");
        monitorLevel.getAccessibleContext().setAccessibleName("Incoming monitor level");
        monitorPanel.add(new JLabel("Host volume"));
        monitorPanel.add(hostMonitorVolume);
        monitorPanel.add(hostMonitorVolumeLabel);
        monitorPanel.add(new JLabel("Input level  -60"));
        monitorPanel.add(monitorLevel);
        monitorPanel.add(new JLabel("0 dBFS"));

        JPanel controls = new JPanel(new BorderLayout());
        controls.add(buttonPanel, BorderLayout.NORTH);
        controls.add(monitorPanel, BorderLayout.SOUTH);
        panel.add(controls, BorderLayout.NORTH);
        panel.add(createOptionsPanel(), BorderLayout.CENTER);

        return panel;
    }

    private void refreshMonitorUi() {
        monitorLevel.setValue(controller.getMonitorLevel());
        if (!hostMonitorVolume.getValueIsAdjusting()
                && hostMonitorVolume.getValue() != controller.getHostMonitorVolume()) {
            hostMonitorVolume.setValue(controller.getHostMonitorVolume());
        }
    }

    private static final class MonitorLevelBar extends JProgressBar {
        private MonitorLevelBar() {
            super(0, 100);
            setPreferredSize(new Dimension(180, 16));
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                int width = getWidth();
                int height = getHeight();
                g.setColor(getBackground().darker());
                g.fillRect(0, 0, width, height);
                g.setPaint(new LinearGradientPaint(0, 0, Math.max(1, width), 0,
                        new float[]{0f, .75f, .95f, 1f},
                        new Color[]{new Color(40, 175, 75), new Color(40, 175, 75),
                                new Color(235, 190, 45), new Color(220, 55, 55)}));
                g.fillRect(0, 0, width * getValue() / 100, height);
                g.setColor(getForeground());
                g.drawRect(0, 0, width - 1, height - 1);
            } finally {
                g.dispose();
            }
        }
    }

    private JPanel createOptionsPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(new TitledBorder(GUILabels.OPTIONS_PANEL_TITLE));
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(10, 10, 10, 10);
        gbc.anchor = GridBagConstraints.WEST;

        spyModeEnabled = new JCheckBox(GUILabels.SPY_MODE_CHECKBOX);
        markerModeEnabled = new JCheckBox(GUILabels.MARKER_MODE_CHECKBOX);
        keepRecordingsEnabled = new JCheckBox(GUILabels.KEEP_RECORDINGS_CHECKBOX);

        spyModeEnabled.setToolTipText(GUILabels.SPY_MODE_CHECKBOX_TOOLTIP);
        markerModeEnabled.setToolTipText(GUILabels.MARKER_MODE_CHECKBOX_TOOLTIP);
        keepRecordingsEnabled.setToolTipText(GUILabels.KEEP_RECORDINGS_CHECKBOX_TOOLTIP);

        spyModeEnabled.addActionListener(e -> {
            if (updatingUI) {
                return;
            }
            synchronized (controller) {
                Settings.SPY_MODE = spyModeEnabled.isSelected();
                if (Settings.SPY_MODE) {
                    Settings.MARKER_MODE = false;
                    Settings.KEEP_RECORDINGS = true;
                }
                saveSettings.run();
                refreshSharedSettings();
            }

            if (Settings.SPY_MODE) {
                logToConsole(Constants.SPY_MODE_ENABLED);
            } else {
                logToConsole(Constants.RUNNING_IN_STANDARD_MODE);
            }
        });

        markerModeEnabled.addActionListener(e -> {
            if (updatingUI) {
                return;
            }
            synchronized (controller) {
                if (!Settings.SPY_MODE) {
                    Settings.MARKER_MODE = markerModeEnabled.isSelected();
                    saveSettings.run();
                }
                refreshSharedSettings();
            }

            logToConsole(GUILabels.LOG_MARKER_MODE + Settings.MARKER_MODE);
        });

        keepRecordingsEnabled.addActionListener(e -> {
            if (updatingUI) {
                return;
            }
            synchronized (controller) {
                if (!Settings.SPY_MODE) {
                    Settings.KEEP_RECORDINGS = keepRecordingsEnabled.isSelected();
                    saveSettings.run();
                }
                refreshSharedSettings();
            }

            logToConsole(GUILabels.LOG_KEEP_RECORDINGS + Settings.KEEP_RECORDINGS);
        });

        gbc.gridx = 0;
        gbc.gridy = 0;
        panel.add(spyModeEnabled, gbc);
        gbc.gridx = 1;
        panel.add(markerModeEnabled, gbc);
        gbc.gridx = 2;
        panel.add(keepRecordingsEnabled, gbc);
        return panel;
    }

    private JPanel createAudioControlsPanel() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.CENTER, 20, 10));
        panel.setBorder(new TitledBorder(GUILabels.AUDIO_CONTROLS_PANEL_TITLE));

        JButton runAudioProbeButton = new JButton(GUILabels.AUDIO_PROBE_BUTTON);
        JButton openPlaybackSettingsButton = new JButton(GUILabels.OPEN_PLAYBACK_SETTINGS_BUTTON);
        JButton openRecordingSettingsButton = new JButton(GUILabels.OPEN_RECORDING_SETTINGS_BUTTON);

        runAudioProbeButton.setToolTipText(GUILabels.AUDIO_PROBE_BUTTON_TOOLTIP);
        openPlaybackSettingsButton.setToolTipText(GUILabels.OPEN_PLAYBACK_SETTINGS_BUTTON_TOOLTIP);
        openRecordingSettingsButton.setToolTipText(GUILabels.OPEN_RECORDING_SETTINGS_BUTTON_TOOLTIP);

        runAudioProbeButton.addActionListener(e -> runAudioProbe(runAudioProbeButton));

        openPlaybackSettingsButton.addActionListener(e -> SoundSettingsOpener.openPlaybackSettings());

        openRecordingSettingsButton.addActionListener(e -> SoundSettingsOpener.openRecordingSettings());

        panel.add(runAudioProbeButton);
        panel.add(openPlaybackSettingsButton);
        panel.add(openRecordingSettingsButton);

        return panel;
    }

    private void runAudioProbe(AbstractButton button) {
        button.setEnabled(false);
        try {
            if (!controller.runAudioProbe(() -> {
                try {
                    synchronized (controller) {
                        normalizeProbedAudioFormat();
                    }
                } finally {
                    SwingUtilities.invokeLater(() -> {
                        refreshSharedSettings();
                        button.setEnabled(true);
                        log.info(GUILabels.LOG_AUDIO_PROBE_COMPLETED);
                    });
                }
            })) {
                button.setEnabled(true);
                logToConsole("Audio probe unavailable while audio is active or another probe is running.");
                return;
            }
            log.info(GUILabels.LOG_AUDIO_PROBE_RUNNING);
        } catch (RuntimeException | Error ex) {
            button.setEnabled(true);
            throw ex;
        }
    }

    private void normalizeProbedAudioFormat() {
        if (!audioDevicesLoaded || controller.isAudioProbeRunning() || Settings.SELECTED_AUDIO_FORMAT == null) return;
        if (AudioFormatProbe.getCompatibleFormats(Settings.SELECTED_INPUT_DEVICE, Settings.SELECTED_OUTPUT_DEVICE)
                .stream().map(AudioDeviceManager::formatToString)
                .noneMatch(Settings.SELECTED_AUDIO_FORMAT::equals)) {
            Settings.SELECTED_AUDIO_FORMAT = null;
            saveSettings.run();
        }
    }

    private JPanel createAudioSelectionPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(new TitledBorder(GUILabels.AUDIO_DEVICE_PANEL_TITLE));
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.insets = new Insets(10, 10, 10, 10);
        gbc.anchor = GridBagConstraints.WEST;

        // Input Device Label and Combo
        JLabel inputLabel = new JLabel(GUILabels.INPUT_DEVICE_LABEL);
        inputDeviceCombo = new JComboBox<>();
        inputDeviceCombo.setToolTipText(GUILabels.INPUT_DEVICE_TOOLTIP);
        inputDeviceCombo.setPreferredSize(new Dimension(250, 30));

        // Output Device Label and Combo
        JLabel outputLabel = new JLabel(GUILabels.OUTPUT_DEVICE_LABEL);
        outputDeviceCombo = new JComboBox<>();
        outputDeviceCombo.setToolTipText(GUILabels.OUTPUT_DEVICE_TOOLTIP);
        outputDeviceCombo.setPreferredSize(new Dimension(250, 30));

        // Audio Format Label and Combo
        JLabel formatLabel = new JLabel(GUILabels.INPUT_AUDIO_FORMAT_LABEL);
        audioFormatCombo = new JComboBox<>();
        audioFormatCombo.setToolTipText(GUILabels.AUDIO_FORMAT_TOOLTIP);
        audioFormatCombo.setPreferredSize(new Dimension(250, 30));

        // Add listener for input device changes
        inputDeviceCombo.addActionListener(e -> {
            if (!updatingUI) {
                logToConsole(GUILabels.LOG_INPUT_DEVICE_CHANGED +
                    (inputDeviceCombo.getSelectedItem() != null ? inputDeviceCombo.getSelectedItem().toString() : "Default"));
                updateDeviceSelection(true);
            }
        });

        // Add listener for output device changes
        outputDeviceCombo.addActionListener(e -> {
            if (!updatingUI) {
                updateDeviceSelection(false);
                logToConsole(GUILabels.LOG_OUTPUT_DEVICE_CHANGED +
                    (outputDeviceCombo.getSelectedItem() != null ? outputDeviceCombo.getSelectedItem().toString() : "Default"));
            }
        });

        // Add listener for format changes
        audioFormatCombo.addActionListener(e -> {
            if (!updatingUI) {
                String chosenFormat = selectedAudioFormat(audioFormatCombo);
                synchronized (controller) {
                    if (controller.isAudioProbeRunning()) {
                        refreshSharedSettings();
                        return;
                    }
                    boolean wasUpdatingUI = updatingUI;
                    updatingUI = true;
                    try {
                        selectDevice(inputDeviceCombo, Settings.SELECTED_INPUT_DEVICE);
                        selectDevice(outputDeviceCombo, Settings.SELECTED_OUTPUT_DEVICE);
                        populateFormats(audioFormatCombo, selectedDevice(inputDeviceCombo),
                                selectedDevice(outputDeviceCombo), chosenFormat);
                    } finally {
                        updatingUI = wasUpdatingUI;
                    }
                    Settings.SELECTED_AUDIO_FORMAT = selectedAudioFormat(audioFormatCombo);
                    saveSettings.run();
                }
                logToConsole(GUILabels.LOG_AUDIO_FORMAT_CHANGED +
                    (audioFormatCombo.getSelectedItem() != null ? audioFormatCombo.getSelectedItem().toString() : "Default"));
            }
        });

        // Layout
        gbc.gridx = 0;
        gbc.gridy = 0;
        panel.add(inputLabel, gbc);
        gbc.gridx = 1;
        panel.add(inputDeviceCombo, gbc);

        gbc.gridx = 2;
        gbc.gridy = 0;
        panel.add(outputLabel, gbc);
        gbc.gridx = 3;
        panel.add(outputDeviceCombo, gbc);

        gbc.gridx = 4;
        gbc.gridy = 0;
        panel.add(formatLabel, gbc);
        gbc.gridx = 5;
        panel.add(audioFormatCombo, gbc);

        // Load devices in background
        SwingUtilities.invokeLater(this::loadAudioDevices);

        return panel;
    }

    private void loadAudioDevices() {
        logToConsole(GUILabels.LOG_DEVICES_LOADING);

        updatingUI = true;
        try {
            // Load input devices
            java.util.List<AudioDeviceManager.AudioDevice> inputDevices = AudioDeviceManager.getInputDevices();
            inputDeviceCombo.removeAllItems();
            inputDeviceCombo.addItem(new AudioDeviceManager.AudioDevice("Default", null));
            for (AudioDeviceManager.AudioDevice device : inputDevices) {
                inputDeviceCombo.addItem(device);
            }

            // Load output devices
            java.util.List<AudioDeviceManager.AudioDevice> outputDevices = AudioDeviceManager.getOutputDevices();
            outputDeviceCombo.removeAllItems();
            outputDeviceCombo.addItem(new AudioDeviceManager.AudioDevice("Default", null));
            for (AudioDeviceManager.AudioDevice device : outputDevices) {
                outputDeviceCombo.addItem(device);
            }

            audioDevicesLoaded = true;
            refreshSharedSettings();
        } finally {
            updatingUI = false;
        }
        logToConsole(GUILabels.LOG_DEVICES_LOADED);
    }

    private void refreshAudioFormatDropdown() {
        boolean wasUpdatingUI = updatingUI;
        updatingUI = true;
        try {
            populateFormats(audioFormatCombo, selectedDevice(inputDeviceCombo),
                    selectedDevice(outputDeviceCombo), Settings.SELECTED_AUDIO_FORMAT);
        } finally {
            updatingUI = wasUpdatingUI;
        }
    }

    static void populateFormats(JComboBox<String> combo, AudioDeviceManager.AudioDevice input,
                                AudioDeviceManager.AudioDevice output, String selectedFormat) {
        java.util.List<String> formats = AudioDeviceManager.getCompatibleFormats(input, output).stream()
                .map(AudioDeviceManager::formatToString).toList();
        boolean matches = combo.getItemCount() == formats.size() + 1
                && DEFAULT_FORMAT.equals(combo.getItemAt(0));
        for (int i = 0; matches && i < formats.size(); i++) {
            matches = formats.get(i).equals(combo.getItemAt(i + 1));
        }
        if (!matches) {
            combo.removeAllItems();
            combo.addItem(DEFAULT_FORMAT);
            for (String format : formats) {
                combo.addItem(format);
            }
        }
        for (int i = 1; i < combo.getItemCount(); i++) {
            if (combo.getItemAt(i).equals(selectedFormat)) {
                combo.setSelectedIndex(i);
                return;
            }
        }
        combo.setSelectedIndex(0);
    }

    private static String selectedAudioFormat(JComboBox<String> combo) {
        return combo.getSelectedIndex() <= 0 ? null : (String) combo.getSelectedItem();
    }

    private static AudioDeviceManager.AudioDevice selectedDevice(
            JComboBox<AudioDeviceManager.AudioDevice> combo) {
        return combo.getSelectedIndex() <= 0 ? null : (AudioDeviceManager.AudioDevice) combo.getSelectedItem();
    }

    private static void selectDevice(JComboBox<AudioDeviceManager.AudioDevice> combo, String name) {
        if (combo.getItemCount() == 0) return;
        if (name == null) {
            combo.setSelectedIndex(0);
            return;
        }
        for (int i = 1; i < combo.getItemCount(); i++) {
            if (name.equals(combo.getItemAt(i).getName())) {
                combo.setSelectedIndex(i);
                return;
            }
        }
        combo.addItem(new AudioDeviceManager.AudioDevice(name, null));
        combo.setSelectedIndex(combo.getItemCount() - 1);
    }

    private void updateDeviceSelection(boolean inputChanged) {
        synchronized (controller) {
            if (controller.isAudioProbeRunning()) {
                refreshSharedSettings();
                return;
            }
            AudioDeviceManager.AudioDevice selected = selectedDevice(
                    inputChanged ? inputDeviceCombo : outputDeviceCombo);
            if (inputChanged) {
                Settings.SELECTED_INPUT_DEVICE = selected == null ? null : selected.getName();
            } else {
                Settings.SELECTED_OUTPUT_DEVICE = selected == null ? null : selected.getName();
            }
            refreshSharedSettings();
            Settings.SELECTED_AUDIO_FORMAT = selectedAudioFormat(audioFormatCombo);
            saveSettings.run();
        }
    }

    private void refreshSharedSettings() {
        synchronized (controller) {
            boolean wasUpdatingUI = updatingUI;
            updatingUI = true;
            try {
                spyModeEnabled.setSelected(Settings.SPY_MODE);
                markerModeEnabled.setSelected(Settings.MARKER_MODE);
                keepRecordingsEnabled.setSelected(Settings.KEEP_RECORDINGS);
                refreshSettingsUIState();
                selectDevice(inputDeviceCombo, Settings.SELECTED_INPUT_DEVICE);
                selectDevice(outputDeviceCombo, Settings.SELECTED_OUTPUT_DEVICE);
                if (!controller.isAudioProbeRunning()) refreshAudioFormatDropdown();
            } finally {
                updatingUI = wasUpdatingUI;
            }
        }
    }

    private JPanel createConsolePanel() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(new TitledBorder(GUILabels.CONSOLE_PANEL_TITLE));

        consoleOutput = new JTextArea();
        consoleOutput.setEditable(false);
        consoleOutput.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        consoleOutput.setLineWrap(true);
        consoleOutput.setWrapStyleWord(true);

        JScrollPane scrollPane = new JScrollPane(consoleOutput);
        scrollPane.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_ALWAYS);
        scrollPane.setPreferredSize(new Dimension(850, 350));

        panel.add(scrollPane, BorderLayout.CENTER);

        JButton clearConsoleButton = new JButton(GUILabels.CLEAR_CONSOLE_BUTTON);
        clearConsoleButton.addActionListener(e -> consoleOutput.setText(""));

        JPanel buttonPanel = new JPanel(new FlowLayout());
        buttonPanel.add(clearConsoleButton);

        panel.add(buttonPanel, BorderLayout.SOUTH);

        return panel;
    }

    private JPanel createStatusPanel() {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT));
        panel.setBorder(BorderFactory.createLoweredBevelBorder());

        statusLabel = new JLabel(GUILabels.STATUS_STOPPED);
        recordingStatusLabel = new JLabel(GUILabels.STATUS_RECORDING_IDLE);
        listenerStatusLabel = new JLabel(GUILabels.STATUS_LISTENER_IDLE);

        panel.add(statusLabel);
        panel.add(new JLabel(GUILabels.PIPE_SPACED));
        panel.add(recordingStatusLabel);
        panel.add(new JLabel(GUILabels.PIPE_SPACED));
        panel.add(listenerStatusLabel);

        return panel;
    }

    private void logToConsole(String message) {
        String timestamp = LocalDateTime.now().format(TIME_FORMATTER);
        SwingUtilities.invokeLater(() -> {
            consoleOutput.append("[" + timestamp + "] " + message + "\n");
            consoleOutput.setCaretPosition(consoleOutput.getDocument().getLength());
        });
    }

    private void startRepeater() {
        try {
            if (!controller.start()) {
                logToConsole("Repeater is already starting or running.");
                return;
            }
            refreshControllerUi();

        } catch (Exception ex) {
            logToConsole(GUILabels.LOG_FAILED_TO_START_REPEATER + ex.getMessage());
            log.error(GUILabels.LOG_FAILED_TO_START_REPEATER, ex);
        }
    }

    private void stopRepeater() {
        try {
            controller.stopAsync();
            refreshControllerUi();

        } catch (Exception ex) {
            logToConsole(GUILabels.LOG_ERROR_STOPPING_REPEATER + ex.getMessage());
            log.error(GUILabels.LOG_ERROR_STOPPING_REPEATER, ex);
        }
    }

    private void refreshControllerUi() {
        State state = controller.getState();
        isRunning = controller.isActive();
        boolean repeaterEnabled = controller.isRepeaterEnabled();
        boolean transitioning = state == State.STARTING || state == State.STOPPING;
        boolean wasUpdatingUI = updatingUI;
        updatingUI = true;
        try {
            liveAudioMonitorEnabled.setSelected(controller.isLiveMonitorEnabled());
            synchronized (controller) {
                normalizeProbedAudioFormat();
                boolean enabled = !controller.isAudioProbeRunning();
                inputDeviceCombo.setEnabled(enabled);
                outputDeviceCombo.setEnabled(enabled);
                audioFormatCombo.setEnabled(enabled);
            }
            refreshSharedSettings();
        } finally {
            updatingUI = wasUpdatingUI;
        }
        statusLabel.setText("Status: " + state);
        startButton.setEnabled(!transitioning && !repeaterEnabled);
        stopButton.setEnabled(!transitioning && repeaterEnabled);
        liveAudioMonitorEnabled.setEnabled(!transitioning);
        startButton.setForeground(repeaterEnabled ? Color.GREEN : null);
        stopButton.setForeground(repeaterEnabled ? null : stopButtonColor);
        recordingStatusLabel.setText(controller.isRecordingEnabled()
                ? GUILabels.STATUS_RECORDING_ACTIVE : GUILabels.STATUS_RECORDING_IDLE);
        listenerStatusLabel.setText(controller.isListening()
                ? GUILabels.STATUS_LISTENER_ACTIVE : GUILabels.STATUS_LISTENER_IDLE);
        if (state == State.FAILED
                && displayedControllerState != State.FAILED
                && controller.getLastError() != null) {
            logToConsole(GUILabels.LOG_ERROR_STARTING_REPEATER + controller.getLastError());
        }
        displayedControllerState = state;
    }

    private void handleExit() {
        if (isRunning) {
            int result = JOptionPane.showConfirmDialog(this, "Repeater is still running. Stop it before exiting?", "Confirm Exit", JOptionPane.YES_NO_CANCEL_OPTION);

            if (result == JOptionPane.YES_OPTION) {
                stopRepeater();
                cleanup();
                System.exit(0);
            } else if (result == JOptionPane.NO_OPTION) {
                cleanup();
                System.exit(0);
            }
        } else {
            cleanup();
            System.exit(0);
        }
    }

    private void loadCurrentSettings() {

        spyModeEnabled.setSelected(Settings.SPY_MODE);
        markerModeEnabled.setSelected(Settings.MARKER_MODE);
        keepRecordingsEnabled.setSelected(Settings.KEEP_RECORDINGS);
        refreshSettingsUIState();

        setLookAndFeel(Settings.DARK_MODE);
        updateConsoleColors(Settings.DARK_MODE);

        logToConsole(GUILabels.LOG_SETTINGS_LOADED_FROM_CONFIG);
    }

    private void cleanup() {
        if (monitorUiTimer != null) {
            monitorUiTimer.stop();
        }
        if (controllerUiTimer != null) {
            controllerUiTimer.stop();
        }
        if (guiLogAppender != null) {
            Logger rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
            rootLogger.detachAppender(guiLogAppender);
            guiLogAppender.stop();
        }
    }

    private class GuiLogAppender extends AppenderBase<ILoggingEvent> {
        @Override
        protected void append(ILoggingEvent event) {
            String logLevel = event.getLevel().toString();
            String loggerName = event.getLoggerName();
            String message = event.getFormattedMessage();

            String simpleName = loggerName.substring(loggerName.lastIndexOf('.') + 1);
            String logEntry = String.format("[%s] %s - %s", logLevel, simpleName, message);
            String timestamp = LocalDateTime.now().format(TIME_FORMATTER);

            SwingUtilities.invokeLater(() -> {
                consoleOutput.append("[" + timestamp + "] " + logEntry + "\n");
                consoleOutput.setCaretPosition(consoleOutput.getDocument().getLength());
            });
        }
    }


    private void setLookAndFeel(boolean dark) {
        try {
            if (dark) {
                UIManager.setLookAndFeel(new FlatDarculaLaf());
            } else {
                UIManager.setLookAndFeel(new FlatLightLaf());
            }
            SwingUtilities.updateComponentTreeUI(this);
        } catch (Exception e) {
            log.error(GUILabels.LOG_FAILED_TO_SET_LOOK_AND_FEEL, e);
        }
    }

    private void updateConsoleColors(boolean dark) {
        if (dark) {
            consoleOutput.setBackground(Color.BLACK);
            consoleOutput.setForeground(Color.GREEN);
        } else {
            consoleOutput.setBackground(Color.WHITE);
            consoleOutput.setForeground(Color.BLACK);
        }
    }

    private void refreshSettingsUIState() {

        boolean wasUpdatingUI = updatingUI;
        updatingUI = true;

        try {

            boolean spyMode = Settings.SPY_MODE;

            keepRecordingsEnabled.setEnabled(!spyMode);
            markerModeEnabled.setEnabled(!spyMode);

            if (spyMode) {
                keepRecordingsEnabled.setSelected(true);
                markerModeEnabled.setSelected(false);
            }

        } finally {
            updatingUI = wasUpdatingUI;
        }
    }
}
