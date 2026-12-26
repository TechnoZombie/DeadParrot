package tz.deadparrot;

import lombok.extern.slf4j.Slf4j;
import tz.deadparrot.utils.AudioDeviceManager;
import tz.deadparrot.utils.AudioFormatProbe;
import tz.deadparrot.utils.AudioResourcesPreloader;
import tz.deadparrot.utils.SettingsPersistence;
import tz.deadparrot.utils.SoundSettingsOpener;
import tz.deadparrot.utils.SystemUtils;
import tz.deadparrot.utils.State;

import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

@Slf4j
public final class RepeaterController {

    private State state = State.STOPPED;
    private Processor processor;
    private String lastError;
    private boolean repeaterEnabled;
    private boolean probing;
    private final Supplier<Processor> processorFactory;
    private final BooleanSupplier settingsSaver;
    private final Path markerUploadDirectory;
    private final Runnable audioProbe;

    public RepeaterController() {
        this(Processor::new);
    }

    RepeaterController(Supplier<Processor> processorFactory) {
        this(processorFactory, SettingsPersistence::saveSettings, Path.of("deadparrot-marker-uploads"));
    }

    RepeaterController(Supplier<Processor> processorFactory, BooleanSupplier settingsSaver, Path markerUploadDirectory) {
        this(processorFactory, settingsSaver, markerUploadDirectory, AudioFormatProbe::probeAudioFormats);
    }

    RepeaterController(Supplier<Processor> processorFactory, BooleanSupplier settingsSaver,
                       Path markerUploadDirectory, Runnable audioProbe) {
        this.processorFactory = processorFactory;
        this.settingsSaver = settingsSaver;
        this.markerUploadDirectory = markerUploadDirectory;
        this.audioProbe = audioProbe;
    }

    public synchronized boolean start() {
        if (probing || state == State.STARTING || state == State.STOPPING || repeaterEnabled) {
            return false;
        }
        if (state == State.RUNNING) {
            processor.startMode();
            repeaterEnabled = true;
            return true;
        }
        repeaterEnabled = true;
        startProcessor(true);
        return true;
    }

    private void startProcessor(boolean startRepeater) {
        Processor nextProcessor = processorFactory.get();
        processor = nextProcessor;
        lastError = null;
        state = State.STARTING;

        Thread startup = new Thread(() -> {
            try {
                nextProcessor.init(startRepeater);
                synchronized (RepeaterController.this) {
                    if (processor == nextProcessor && state == State.STARTING) {
                        state = State.RUNNING;
                        RepeaterController.this.notifyAll();
                    }
                }
            } catch (Exception e) {
                log.error("Failed to start repeater", e);
                nextProcessor.shutdown();
                synchronized (RepeaterController.this) {
                    if (processor == nextProcessor && state != State.STOPPING) {
                        lastError = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
                        repeaterEnabled = false;
                        Settings.LIVE_MONITOR_ENABLED = false;
                        state = State.FAILED;
                        RepeaterController.this.notifyAll();
                    }
                }
            }
        }, "DeadParrot-Processor");
        startup.setDaemon(false);
        startup.start();
    }

    public synchronized void configureAudioDevices(String inputDeviceName, String outputDeviceName) {
        if (state == State.STARTING || state == State.RUNNING || state == State.STOPPING) {
            throw new IllegalStateException("Stop the repeater before changing audio devices.");
        }
        String audioFormat = Settings.SELECTED_AUDIO_FORMAT;
        if (audioFormat != null
                && !getSupportedAudioFormats(inputDeviceName, outputDeviceName).contains(audioFormat)) {
            audioFormat = null;
        }
        configureAudioDevices(inputDeviceName, outputDeviceName, audioFormat);
    }

    public synchronized void configureAudioDevices(
            String inputDeviceName, String outputDeviceName, String audioFormat) {
        if (state == State.STARTING || state == State.RUNNING || state == State.STOPPING) {
            throw new IllegalStateException("Stop the repeater before changing audio devices.");
        }
        String normalizedInput = normalizeDeviceName(inputDeviceName);
        String normalizedOutput = normalizeDeviceName(outputDeviceName);
        List<AudioDeviceManager.AudioDevice> inputDevices = AudioDeviceManager.getInputDevices();
        List<AudioDeviceManager.AudioDevice> outputDevices = AudioDeviceManager.getOutputDevices();
        validateDevice(normalizedInput, inputDevices);
        validateDevice(normalizedOutput, outputDevices);
        String normalizedFormat = validateAudioFormat(
                normalizedInput, normalizedOutput, audioFormat, inputDevices, outputDevices);

        Settings.SELECTED_INPUT_DEVICE = normalizedInput;
        Settings.SELECTED_OUTPUT_DEVICE = normalizedOutput;
        Settings.SELECTED_AUDIO_FORMAT = normalizedFormat;
        if (!settingsSaver.getAsBoolean()) {
            throw new IllegalStateException("Settings changed in memory but could not be saved.");
        }
    }

    public synchronized List<String> getSupportedAudioFormats(String inputDeviceName) {
        return getSupportedAudioFormats(inputDeviceName, Settings.SELECTED_OUTPUT_DEVICE);
    }

    public synchronized List<String> getSupportedAudioFormats(
            String inputDeviceName, String outputDeviceName) {
        String normalizedName = normalizeDeviceName(inputDeviceName);
        String normalizedOutputName = normalizeDeviceName(outputDeviceName);
        List<AudioDeviceManager.AudioDevice> inputDevices = AudioDeviceManager.getInputDevices();
        List<AudioDeviceManager.AudioDevice> outputDevices = AudioDeviceManager.getOutputDevices();
        validateDevice(normalizedName, inputDevices);
        validateDevice(normalizedOutputName, outputDevices);
        AudioDeviceManager.AudioDevice inputDevice = normalizedName == null
                ? null : AudioDeviceManager.findDeviceByName(normalizedName, inputDevices);
        AudioDeviceManager.AudioDevice outputDevice = normalizedOutputName == null
                ? null : AudioDeviceManager.findDeviceByName(normalizedOutputName, outputDevices);
        List<AudioFormat> formats = AudioDeviceManager.getCompatibleFormats(inputDevice, outputDevice);
        return formats.stream()
                .map(AudioDeviceManager::formatToString)
                .toList();
    }

    private List<AudioFormat> getCompatibleAudioFormats(
            String inputDeviceName, String outputDeviceName,
            List<AudioDeviceManager.AudioDevice> inputDevices,
            List<AudioDeviceManager.AudioDevice> outputDevices) {
        AudioDeviceManager.AudioDevice inputDevice = inputDeviceName == null
                ? null : AudioDeviceManager.findDeviceByName(inputDeviceName, inputDevices);
        AudioDeviceManager.AudioDevice outputDevice = outputDeviceName == null
                ? null : AudioDeviceManager.findDeviceByName(outputDeviceName, outputDevices);
        return AudioDeviceManager.getCompatibleFormats(inputDevice, outputDevice);
    }

    /*
     * The selected capture format must be openable by the input device and the
     * corresponding recording format must also be playable by the output device.
     */
    private String validateAudioFormat(
            String inputDeviceName, String outputDeviceName, String audioFormat,
            List<AudioDeviceManager.AudioDevice> inputDevices,
            List<AudioDeviceManager.AudioDevice> outputDevices) {
        String normalizedFormat = normalizeDeviceName(audioFormat);
        if (normalizedFormat == null || "Default Format".equals(normalizedFormat)) {
            return null;
        }
        boolean supported = getCompatibleAudioFormats(
                inputDeviceName, outputDeviceName, inputDevices, outputDevices).stream()
                .map(AudioDeviceManager::formatToString)
                .anyMatch(normalizedFormat::equals);
        if (!supported) {
            throw new IllegalArgumentException(
                    "The selected audio format is not supported by both selected devices.");
        }
        return normalizedFormat;
    }

    private void validateDevice(String deviceName, java.util.List<AudioDeviceManager.AudioDevice> devices) {
        String normalizedName = normalizeDeviceName(deviceName);
        if (normalizedName != null
                && AudioDeviceManager.findDeviceByName(normalizedName, devices) == null) {
            throw new IllegalArgumentException("The selected audio device is not available: " + normalizedName);
        }
    }

    private String normalizeDeviceName(String deviceName) {
        return deviceName == null || deviceName.isBlank() ? null : deviceName;
    }

    public synchronized void configureWebSettings(Map<String, String> values) {
        Set<String> allowedKeys = Set.of(
                "spyMode", "markerMode", "keepRecordings", "printSettings",
                "openOSRecordingSettings", "easterEgg", "darkMode", "soundDetectionSensitivity",
                "silenceThreshold", "silenceDurationMs", "maxRecordingTimeMs", "markerTime",
                "playMarker", "markerAudio");
        if (values.isEmpty() || !allowedKeys.containsAll(values.keySet())) {
            throw new IllegalArgumentException("Unsupported or missing setting.");
        }

        Set<String> booleanKeys = Set.of("spyMode", "markerMode", "keepRecordings", "printSettings",
                "openOSRecordingSettings", "easterEgg", "darkMode", "playMarker");
        for (String key : booleanKeys) {
            if (!values.containsKey(key)) continue;
            String value = values.get(key);
            if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
                throw new IllegalArgumentException("Settings must be true or false.");
            }
        }

        int sensitivity = webInt(values, "soundDetectionSensitivity", Settings.SOUND_DETECTION_SENSITIVITY, 0, 32767);
        int threshold = webInt(values, "silenceThreshold", Settings.SILENCE_THRESHOLD, 0, 32768);
        int silence = webInt(values, "silenceDurationMs", Settings.SILENCE_DURATION_MS, 1, Integer.MAX_VALUE);
        int recording = webInt(values, "maxRecordingTimeMs", Settings.MAX_RECORDING_TIME_MS, 1, Integer.MAX_VALUE);
        int markerTime = webInt(values, "markerTime", Settings.MARKER_TIME, 1, Integer.MAX_VALUE);

        String marker = Settings.CUSTOM_MARKER_FILE;
        if (values.containsKey("markerAudio")) {
            String encoded = values.get("markerAudio");
            if (encoded.isEmpty()) {
                marker = null;
            } else {
                byte[] audio;
                try {
                    audio = Base64.getUrlDecoder().decode(encoded);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Invalid marker audio encoding.", e);
                }
                if (audio.length == 0 || audio.length > 10 * 1024 * 1024) {
                    throw new IllegalArgumentException("Marker WAV must be at most 10 MiB.");
                }
                Path uploaded = null;
                try {
                    Path directory = markerUploadDirectory.toAbsolutePath();
                    Files.createDirectories(directory);
                    uploaded = Files.createTempFile(directory, "marker-", ".wav");
                    Files.write(uploaded, audio);
                    AudioResourcesPreloader.validateMarker(uploaded);
                    marker = uploaded.toString();
                } catch (IOException e) {
                    if (uploaded != null) {
                        try {
                            Files.deleteIfExists(uploaded);
                        } catch (IOException cleanup) {
                            log.warn("Failed to remove invalid uploaded marker {}.", uploaded, cleanup);
                        }
                    }
                    throw new IllegalArgumentException("Could not save marker WAV: " + e.getMessage(), e);
                }
            }
        }

        for (String key : booleanKeys) {
            if (values.containsKey(key)) applyWebSetting(key, Boolean.parseBoolean(values.get(key)));
        }
        Settings.SOUND_DETECTION_SENSITIVITY = sensitivity;
        Settings.SILENCE_THRESHOLD = threshold;
        Settings.SILENCE_DURATION_MS = silence;
        Settings.MAX_RECORDING_TIME_MS = recording;
        Settings.MARKER_TIME = markerTime;
        Settings.CUSTOM_MARKER_FILE = marker;

        if (Settings.SPY_MODE) {
            Settings.MARKER_MODE = false;
            Settings.KEEP_RECORDINGS = true;
        }
        if (!settingsSaver.getAsBoolean()) {
            throw new IllegalStateException("Settings changed in memory but could not be saved.");
        }
    }

    private int webInt(Map<String, String> values, String key, int current, int min, int max) {
        if (!values.containsKey(key)) return current;
        try {
            int value = Integer.parseInt(values.get(key));
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid value for " + key + ".", e);
        }
        throw new IllegalArgumentException("Invalid value for " + key + ".");
    }

    public synchronized void setLiveMonitorEnabled(boolean enabled) {
        if (enabled && probing) {
            throw new IllegalStateException("Wait for the audio probe to finish.");
        }
        if (state == State.STARTING || state == State.STOPPING) {
            throw new IllegalStateException("Wait for the current audio transition to finish.");
        }
        if (enabled == Settings.LIVE_MONITOR_ENABLED) {
            return;
        }
        if (enabled && state == State.RUNNING) {
            processor.ensureMonitoring();
        }
        Settings.LIVE_MONITOR_ENABLED = enabled;
        MonitorAudio.resetLevel();
        if (enabled && state != State.RUNNING) {
            startProcessor(false);
        } else if (!enabled && repeaterEnabled && state == State.RUNNING) {
            processor.stopMonitoring();
        } else if (!enabled && !repeaterEnabled && state == State.RUNNING) {
            shutdownAsync();
        }
    }

    public boolean isLiveMonitorEnabled() {
        return Settings.LIVE_MONITOR_ENABLED;
    }

    public int getHostMonitorVolume() {
        return MonitorAudio.hostVolume();
    }

    public void setHostMonitorVolume(int volume) {
        MonitorAudio.setHostVolume(volume);
    }

    public int getMonitorLevel() {
        return MonitorAudio.level();
    }

    public synchronized boolean isRepeaterEnabled() {
        return repeaterEnabled;
    }

    public synchronized boolean isRecordingEnabled() {
        return processor != null && processor.isRecordingEnabled();
    }

    public synchronized boolean isRecording() {
        return processor != null && processor.isRecordingEnabled() && processor.isRecording();
    }

    public synchronized boolean isListening() {
        return processor != null && processor.isListening();
    }

    private void applyWebSetting(String key, boolean value) {
        switch (key) {
            case "spyMode" -> Settings.SPY_MODE = value;
            case "markerMode" -> Settings.MARKER_MODE = value;
            case "keepRecordings" -> Settings.KEEP_RECORDINGS = value;
            case "printSettings" -> Settings.PRINT_SETTINGS = value;
            case "openOSRecordingSettings" -> Settings.OPEN_OS_RECORDING_SETTINGS = value;
            case "easterEgg" -> Settings.EASTER_EGG = value;
            case "darkMode" -> Settings.DARK_MODE = value;
            case "playMarker" -> Settings.PLAY_MARKER = value;
            default -> throw new IllegalArgumentException("Unsupported setting: " + key);
        }
    }

    synchronized boolean isAudioProbeRunning() {
        return probing;
    }

    public boolean runAudioProbe() {
        return runAudioProbe(() -> {});
    }

    synchronized boolean runAudioProbe(Runnable completion) {
        Objects.requireNonNull(completion);
        if (probing || isActive()) {
            return false;
        }
        probing = true;
        Thread probeThread = new Thread(() -> {
            try {
                audioProbe.run();
            } finally {
                synchronized (RepeaterController.this) {
                    probing = false;
                    RepeaterController.this.notifyAll();
                }
                completion.run();
            }
        }, "DeadParrot-AudioProbe");
        probeThread.setDaemon(true);
        try {
            probeThread.start();
        } catch (RuntimeException | Error e) {
            probing = false;
            throw e;
        }
        return true;
    }

    public void openHostPlaybackSettings() {
        SystemUtils.detectOSandSetPaths(false);
        SoundSettingsOpener.openPlaybackSettings();
    }

    public void openHostRecordingSettings() {
        SystemUtils.detectOSandSetPaths(false);
        SoundSettingsOpener.openRecordingSettings();
    }

    public void stop() {
        Processor current;
        synchronized (this) {
            if (state == State.STOPPED || state == State.STOPPING) {
                return;
            }
            state = State.STOPPING;
            repeaterEnabled = false;
            Settings.LIVE_MONITOR_ENABLED = false;
            current = processor;
        }

        if (current != null) {
            current.shutdown();
        }

        synchronized (this) {
            if (processor == current) {
                state = State.STOPPED;
                processor = null;
                notifyAll();
            }
        }
    }

    public void stopAsync() {
        synchronized (this) {
            if (state == State.STARTING || state == State.STOPPING) {
                throw new IllegalStateException("Wait for the current audio transition to finish.");
            }
            if (!repeaterEnabled) {
                return;
            }
            repeaterEnabled = false;
            if (Settings.LIVE_MONITOR_ENABLED && state == State.RUNNING) {
                processor.stopMode();
                return;
            }
            shutdownAsync();
        }
    }

    public void shutdownAsync() {
        Processor current;
        synchronized (this) {
            if (state == State.STOPPED || state == State.STOPPING) {
                return;
            }
            state = State.STOPPING;
            repeaterEnabled = false;
            Settings.LIVE_MONITOR_ENABLED = false;
            current = processor;
        }

        Thread shutdown = new Thread(() -> {
            try {
                if (current != null) {
                    current.shutdown();
                }
                synchronized (RepeaterController.this) {
                    if (processor == current) {
                        state = State.STOPPED;
                        processor = null;
                        RepeaterController.this.notifyAll();
                    }
                }
            } catch (RuntimeException e) {
                log.error("Failed to stop repeater", e);
                synchronized (RepeaterController.this) {
                    if (processor == current) {
                        lastError = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
                        state = State.FAILED;
                        RepeaterController.this.notifyAll();
                    }
                }
            }
        }, "DeadParrot-Processor-Shutdown");
        shutdown.setDaemon(true);
        shutdown.start();
    }

    public synchronized State getState() {
        return state;
    }

    public synchronized String getLastError() {
        return lastError;
    }

    public synchronized boolean isActive() {
        return state == State.STARTING || state == State.RUNNING || state == State.STOPPING;
    }
}
