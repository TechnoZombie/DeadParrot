package tz.deadparrot;

import lombok.extern.slf4j.Slf4j;
import tz.deadparrot.utils.AudioDeviceManager;
import tz.deadparrot.utils.AudioResourcesPreloader;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

@Slf4j
public class AudioPlayer {
    private File leadingPing;
    private File markerFile;
    private volatile Thread audioPlayerThread;
    private final AudioDeviceManager.AudioDevice outputDevice;
    private volatile SourceDataLine activeLine;
    private volatile SourceDataLine liveMonitorLine;
    private boolean liveMonitorFailed;
    private boolean liveMonitorSuspended;
    private long liveMonitorGeneration;
    private final Object livePlaybackLock = new Object();
    private volatile boolean shuttingDown;


    public AudioPlayer() {
        this(null);
    }

    public AudioPlayer(AudioDeviceManager.AudioDevice outputDevice) {
        this.outputDevice = outputDevice;
        AudioResourcesPreloader preloader = new AudioResourcesPreloader();
        try {
            leadingPing = preloader.copyLeadingPingToTemp();
        } catch (IOException e) {
            log.error(Constants.ERROR_COPY_TO_TEMP, e);
        }
        if (Settings.MARKER_MODE || Settings.PLAY_MARKER) {
            try {
                markerFile = Settings.CUSTOM_MARKER_FILE == null
                        ? preloader.copyMarkerToTemp()
                        : preloader.copyMarkerToTemp(Path.of(Settings.CUSTOM_MARKER_FILE));
            } catch (IOException | InvalidPathException | SecurityException e) {
                log.error("Could not load marker audio; select a valid marker file in settings.", e);
            }
        }
    }

    public void play(File fileToPlay) {
        if (shuttingDown || fileToPlay == null) {
            return;
        }
        audioPlayerThread = new Thread(() -> {
            SourceDataLine line = null;
            AudioInputStream audioInput = null;
            try {
                if (shuttingDown) {
                    return;
                }
                if (fileToPlay.exists()) {
                    audioInput = AudioSystem.getAudioInputStream(fileToPlay);
                    AudioFormat format = audioInput.getFormat();
                    DataLine.Info lineInfo = new DataLine.Info(SourceDataLine.class, format);
                    if (outputDevice != null) {
                        try {
                            Mixer mixer = AudioSystem.getMixer(outputDevice.getMixerInfo());
                            line = (SourceDataLine) mixer.getLine(lineInfo);
                        } catch (LineUnavailableException | IllegalArgumentException e) {
                            log.warn("Failed to open selected output device {}; falling back to system default.",
                                    outputDevice.getName(), e);
                            line = AudioSystem.getSourceDataLine(format);
                        }
                    } else {
                        line = AudioSystem.getSourceDataLine(format);
                    }

                    activeLine = line;
                    if (shuttingDown) {
                        return;
                    }
                    line.open(format);
                    if (shuttingDown) {
                        return;
                    }
                    line.start();

                    // Log info based on what file is playing
                    if (fileToPlay == leadingPing) {
                        log.info(Constants.PLAYING_LEADING_PING);
                    } else if (!fileToPlay.equals(markerFile)) {
                        // Optional: handle other files if needed
                        log.info(Constants.PLAYBACK_STARTED);
                    }

                    byte[] buffer = new byte[4096];
                    int bytesRead;
                    while (!shuttingDown && (bytesRead = audioInput.read(buffer, 0, buffer.length)) != -1) {
                        int offset = 0;
                        while (!shuttingDown && offset < bytesRead) {
                            offset += line.write(buffer, offset, bytesRead - offset);
                        }
                    }
                    if (!shuttingDown) {
                        line.drain();
                    }

                    // Only display info is file being played is recording
                    if (!shuttingDown && !fileToPlay.equals(leadingPing) && !fileToPlay.equals(markerFile)) {
                        log.info(Constants.PLAYBACK_FINISHED);
                    }
                } else {
                    log.error(Constants.FILE_DOESNT_EXIST);
                }
            } catch (Exception e) {
                if (!shuttingDown) {
                    log.error(Constants.ERROR_DURING_PLAYBACK, e);
                }
            } finally {
                activeLine = null;
                if (line != null && line.isOpen()) {
                    line.stop();
                    line.close();
                }
                if (audioInput != null) {
                    try {
                        audioInput.close();
                    } catch (IOException e) {
                        log.debug("Error closing playback stream", e);
                    }
                }
            }
        }, "DeadParrot-AudioPlayer");
        audioPlayerThread.setDaemon(true);

        audioPlayerThread.start();

        try {
            audioPlayerThread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void playLiveAudio(byte[] audio, int length, AudioFormat format) {
        synchronized (livePlaybackLock) {
            SourceDataLine line;
            long generation;
            boolean published;
            synchronized (this) {
                if (shuttingDown || liveMonitorSuspended || liveMonitorFailed || !Settings.LIVE_MONITOR_ENABLED) {
                    return;
                }
                line = liveMonitorLine;
                generation = liveMonitorGeneration;
                published = line != null;
            }
            try {
                if (line == null || !line.isOpen()) {
                    synchronized (this) {
                        if (shuttingDown || liveMonitorSuspended || generation != liveMonitorGeneration) {
                            return;
                        }
                    }
                    line = createLiveMonitorLine(format);
                    published = false;
                    synchronized (this) {
                        if (shuttingDown || liveMonitorSuspended || generation != liveMonitorGeneration) {
                            return;
                        }
                    }
                    line.open(format);
                    line.start();
                    boolean installed;
                    synchronized (this) {
                        installed = !shuttingDown && !liveMonitorSuspended && generation == liveMonitorGeneration;
                        if (installed) {
                            liveMonitorLine = line;
                            published = true;
                        }
                    }
                    if (!installed) {
                        closeLiveMonitorLine(line);
                        return;
                    }
                    log.info("Live audio monitoring started.");
                }
                byte[] output = MonitorAudio.applyHostVolume(audio, length, format);
                line.write(output, 0, length);
            } catch (LineUnavailableException | IllegalArgumentException | IllegalStateException e) {
                boolean closeLine = !published;
                synchronized (this) {
                    if (generation == liveMonitorGeneration) {
                        liveMonitorFailed = true;
                        liveMonitorLine = null;
                        closeLine = true;
                    }
                }
                if (closeLine) {
                    closeLiveMonitorLine(line);
                }
                if (!shuttingDown) {
                    log.error("Live audio monitoring failed; recording will continue without host playback.", e);
                }
            }
        }
    }

    SourceDataLine createLiveMonitorLine(AudioFormat format) throws LineUnavailableException {
        if (outputDevice != null) {
            try {
                Mixer mixer = AudioSystem.getMixer(outputDevice.getMixerInfo());
                return (SourceDataLine) mixer.getLine(new DataLine.Info(SourceDataLine.class, format));
            } catch (LineUnavailableException | IllegalArgumentException e) {
                log.warn("Failed to open selected output device {}; falling back to system default.",
                        outputDevice.getName(), e);
            }
        }
        return AudioSystem.getSourceDataLine(format);
    }

    synchronized void resumeLiveAudio(BooleanSupplier canResume) {
        if (!shuttingDown && canResume.getAsBoolean()) {
            liveMonitorSuspended = false;
        }
    }

    void suspendLiveAudio() {
        stopLiveAudio(true);
    }

    public void stopLiveAudio() {
        stopLiveAudio(false);
    }

    private void stopLiveAudio(boolean suspend) {
        SourceDataLine line;
        synchronized (this) {
            liveMonitorSuspended |= suspend;
            liveMonitorGeneration++;
            line = liveMonitorLine;
            liveMonitorLine = null;
            liveMonitorFailed = false;
        }
        closeLiveMonitorLine(line);
    }

    private void closeLiveMonitorLine(SourceDataLine line) {
        if (line != null && line.isOpen()) {
            line.close();
            log.info("Live audio monitoring stopped.");
        }
    }

    public void stopAndDelete() {
        try {
            if (audioPlayerThread != null && audioPlayerThread.isAlive()) {
                log.info("Waiting for audio playback to finish before deleting marker.");
                audioPlayerThread.join(3000);
                if (audioPlayerThread.isAlive()) {
                    log.warn("Audio playback thread did not stop; skipping marker deletion.");
                    return;
                }
            }

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        if (markerFile != null && markerFile.exists()) {
            if (markerFile.delete()) {
                log.info("Marker file deleted successfully.");
            } else {
                log.warn("Failed to delete marker file.");
            }
        }
    }

    public void shutdown() {
        shuttingDown = true;
        stopLiveAudio();
        SourceDataLine line = activeLine;
        if (line != null) {
            if (line.isRunning()) {
                line.stop();
            }
            if (line.isOpen()) {
                line.close();
            }
        }
        Thread playerThread = audioPlayerThread;
        if (playerThread != null && playerThread != Thread.currentThread()) {
            playerThread.interrupt();
            try {
                playerThread.join(3000);
                if (playerThread.isAlive()) {
                    log.warn("Audio playback thread did not stop within the shutdown timeout.");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public void playLeadingPing() {
        play(leadingPing);
    }

    public void playMarker() {
        play(markerFile);
    }
}
