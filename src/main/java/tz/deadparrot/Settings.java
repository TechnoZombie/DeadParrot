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
    public static String WEB_BIND_ADDRESS = "127.0.0.1";
    public static int WEB_PORT = 8765;
    public static final String WEB_AUTH_TOKEN = System.getenv("DEADPARROT_WEB_TOKEN");

    // Sound Detection Settings
    /**
     * Sensitivity threshold for sound detection.
     * Higher values make detection less sensitive.
     * Default: 5000
     */
    public static final int SOUND_DETECTION_SENSITIVITY = 5000;

    // Operation Modes
    // Default: Standard - SPY_MODE = false && MARKER_MODE = false

    /**
     *  Prints full settings to console on boot
     *  Default: false
     */
    public static boolean PRINT_SETTINGS = true;

    /**
     * When true, opens OS sound recording settings.
     * Default: false
     */
    public static boolean OPEN_OS_RECORDING_SETTINGS = false;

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
     * Default: 50000ms (5 minutes)
     */
    public static boolean MARKER_MODE = false;
    public static final int MARKER_TIME = 50000;
    public static final String MARKER_ENABLED = "Marker is Enabled at " + MARKER_TIME + "ms interval";
    public static final boolean PLAY_MARKER = false;

    // Recording Behavior Settings
    /**
     * When true, all recordings are kept permanently.
     * Default: false
     */
    public static boolean KEEP_RECORDINGS = true;
    public static boolean SAVE_RECORDINGS_TO_DESKTOP = true;
    public static boolean SAVE_RECORDINGS_TO_CUSTOM_DIR = false;
    public static String OUTPUT_DESKTOP_FOLDER_PATH;
    public static String CUSTOM_RECORDINGS_DIRECTORY;

    // Silence Detection Settings
    /**
     * Amplitude threshold below which audio is considered silence.
     * Higher values require more quiet audio to trigger silence detection.
     * Default: 500
     */
    public static final int SILENCE_THRESHOLD = 500;

    /**
     * Duration of continuous silence required before stopping recording.
     * Default: 1000ms (1 second)
     */
    public static final int SILENCE_DURATION_MS = 1500;

    /**
     * Maximum allowed recording duration.
     * Default: 60000ms (60 seconds)
     */
    public static final int MAX_RECORDING_TIME_MS = 60000;
    public static boolean EASTER_EGG = false;
    public static boolean DARK_MODE = true;

}