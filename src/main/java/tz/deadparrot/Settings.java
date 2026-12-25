package tz.deadparrot;

import lombok.extern.slf4j.Slf4j;

import javax.sound.sampled.AudioFormat;

/**
 * Configuration settings for DeadParrot Ham Radio Repeater
 */
@Slf4j
public class Settings {

    // Working mode configuration
    /**
     * Defines if the application should use a graphical user interface (GUI) or run in console mode.
     */
    public static boolean USE_GUI = true;

    // Audio Format Configuration
    /**
     * Standard audio format used throughout the application.
     * Default: PCM signed, 44.1kHz, 16-bit, stereo.
     */
    public static final AudioFormat DEFAULT_AUDIO_FORMAT = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED,
            44100, 16, 2, 4, 44100, false);

    // Audio Device Selection
    /**
     * Selected input device (recording device) name
     * Default: null (uses system default)
     */
    public static String SELECTED_INPUT_DEVICE = null;

    /**
     * Selected output device (playback device) name
     * Default: null (uses system default)
     */
    public static String SELECTED_OUTPUT_DEVICE = null;

    /**
     * Selected audio format (as string representation)
     * Default: null (uses AUDIO_FORMAT)
     */
    public static String SELECTED_AUDIO_FORMAT = null;

    /**
     * Web control listens on loopback by default. Remote binds require a bearer
     * token supplied through DEADPARROT_WEB_TOKEN.
     */
    public static final String DEFAULT_WEB_BIND_ADDRESS = "127.0.0.1";
    public static final int DEFAULT_WEB_PORT = 8765;
    public static String WEB_BIND_ADDRESS = DEFAULT_WEB_BIND_ADDRESS;
    public static int WEB_PORT = DEFAULT_WEB_PORT;
    public static final String WEB_AUTH_TOKEN = System.getenv("DEADPARROT_WEB_TOKEN");

    // Sound Detection Settings
    /**
     * Sensitivity threshold for sound detection.
     * Higher values make detection less sensitive.
     * Default: 5000
     */
    public static final int DEFAULT_SOUND_DETECTION_SENSITIVITY = 5000;
    public static volatile int SOUND_DETECTION_SENSITIVITY = DEFAULT_SOUND_DETECTION_SENSITIVITY;

    // Operation Modes
    // Default: Standard - SPY_MODE = false && MARKER_MODE = false

    /**
     *  Prints full settings to console on boot
     *  Default: true
     */
    public static final boolean DEFAULT_PRINT_SETTINGS = true;
    public static boolean PRINT_SETTINGS = DEFAULT_PRINT_SETTINGS;

    /**
     * When true, opens OS sound recording settings.
     * Default: false
     */
    public static final boolean DEFAULT_OPEN_OS_RECORDING_SETTINGS = false;
    public static boolean OPEN_OS_RECORDING_SETTINGS = DEFAULT_OPEN_OS_RECORDING_SETTINGS;

    /**
     * When true, enables spy mode (audio recording only, no other features).
     * Default: false
     */
    public static boolean SPY_MODE = false;

    /**
     * When enabled, detected audio is sent to the host output and made
     * available to authenticated web clients while recording.
     */
    public static volatile boolean LIVE_MONITOR_ENABLED = false;

    /**
     * When true, enables marker mode (only plays audio marker, no other features).
     * Default: false
     * MARKER_TIME sets how far apart markers are played
     * Default: 300000ms (5 minutes)
     */
    public static boolean MARKER_MODE = false;
    public static final int DEFAULT_MARKER_TIME = 300000;
    public static final boolean DEFAULT_PLAY_MARKER = false;
    public static volatile int MARKER_TIME = DEFAULT_MARKER_TIME;
    public static volatile boolean PLAY_MARKER = DEFAULT_PLAY_MARKER;
    public static String CUSTOM_MARKER_FILE = null;

    // Recording Behavior Settings
    /**
     * When true, all recordings are kept permanently.
     * Default: false
     */
    public static boolean KEEP_RECORDINGS = true;
    public static final boolean DEFAULT_SAVE_RECORDINGS_TO_DESKTOP = true;
    public static boolean SAVE_RECORDINGS_TO_DESKTOP = DEFAULT_SAVE_RECORDINGS_TO_DESKTOP;
    public static boolean SAVE_RECORDINGS_TO_CUSTOM_DIR = false;
    public static String OUTPUT_DESKTOP_FOLDER_PATH;
    public static String CUSTOM_RECORDINGS_DIRECTORY;

    // Silence Detection Settings
    /**
     * Amplitude threshold below which audio is considered silence.
     * Higher values require more quiet audio to trigger silence detection.
     * Default: 500
     */
    public static final int DEFAULT_SILENCE_THRESHOLD = 500;
    public static volatile int SILENCE_THRESHOLD = DEFAULT_SILENCE_THRESHOLD;

    /**
     * Duration of continuous silence required before stopping recording.
     * Default: 1500ms (1.5 seconds)
     */
    public static final int DEFAULT_SILENCE_DURATION_MS = 1500;
    public static volatile int SILENCE_DURATION_MS = DEFAULT_SILENCE_DURATION_MS;

    /**
     * Maximum allowed recording duration.
     * Default: 180000ms (3 minutes)
     */
    public static final int DEFAULT_MAX_RECORDING_TIME_MS = 180000;
    public static volatile int MAX_RECORDING_TIME_MS = DEFAULT_MAX_RECORDING_TIME_MS;
    public static final boolean DEFAULT_EASTER_EGG = false;
    public static final boolean DEFAULT_DARK_MODE = true;
    public static boolean EASTER_EGG = DEFAULT_EASTER_EGG;
    public static boolean DARK_MODE = DEFAULT_DARK_MODE;

}