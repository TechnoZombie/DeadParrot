package tz.deadparrot;

import lombok.extern.slf4j.Slf4j;
import tz.deadparrot.utils.AudioDeviceManager;
import tz.deadparrot.utils.AudioResourcesPreloader;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

@Slf4j
public class AudioPlayer {
    private File leadingPing;
    private File markerFile;
    private volatile Thread audioPlayerThread;
    private final AudioDeviceManager.AudioDevice outputDevice;
    private volatile SourceDataLine activeLine;
    private volatile SourceDataLine liveMonitorLine;
    private boolean liveMonitorFailed;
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
        SourceDataLine line = null;
        try {
            synchronized (this) {
                if (shuttingDown || liveMonitorFailed || !Settings.LIVE_MONITOR_ENABLED) {
                    return;
                }
                if (liveMonitorLine == null || !liveMonitorLine.isOpen()) {
                    liveMonitorLine = null;
                    SourceDataLine openedLine;
                    if (outputDevice != null) {
                        try {
                            Mixer mixer = AudioSystem.getMixer(outputDevice.getMixerInfo());
                            openedLine = (SourceDataLine) mixer.getLine(new DataLine.Info(SourceDataLine.class, format));
                        } catch (LineUnavailableException | IllegalArgumentException e) {
                            log.warn("Failed to open selected output device {}; falling back to system default.",
                                    outputDevice.getName(), e);
                            openedLine = AudioSystem.getSourceDataLine(format);
                        }
                    } else {
                        openedLine = AudioSystem.getSourceDataLine(format);
                    }
                    openedLine.open(format);
                    openedLine.start();
                    liveMonitorLine = openedLine;
                    if (shuttingDown) {
                        closeLiveMonitorLine();
                        return;
                    }
                    log.info("Live audio monitoring started.");
                }
                line = liveMonitorLine;
            }
            byte[] output = MonitorAudio.applyHostVolume(audio, length, format);
            line.write(output, 0, length);
        } catch (LineUnavailableException | IllegalArgumentException | IllegalStateException e) {
            synchronized (this) {
                if (!shuttingDown && liveMonitorLine == line) {
                    log.error("Live audio monitoring failed; recording will continue without host playback.", e);
                    liveMonitorFailed = true;
                    closeLiveMonitorLine();
                }
            }
        }
    }

    public void stopLiveAudio() {
        SourceDataLine line;
        synchronized (this) {
            line = liveMonitorLine;
            liveMonitorLine = null;
            liveMonitorFailed = false;
        }
        closeLiveMonitorLine(line);
    }

    private void closeLiveMonitorLine() {
        SourceDataLine line = liveMonitorLine;
        liveMonitorLine = null;
        closeLiveMonitorLine(line);
    }

    private void closeLiveMonitorLine(SourceDataLine line) {
        if (line != null) {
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
        SourceDataLine monitorLine = liveMonitorLine;
        if (monitorLine != null) {
            monitorLine.close();
        }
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
