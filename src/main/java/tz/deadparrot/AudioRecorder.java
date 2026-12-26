package tz.deadparrot;

import lombok.extern.slf4j.Slf4j;
import tz.deadparrot.utils.AudioDeviceManager;
import tz.deadparrot.utils.FileUtils;
import tz.deadparrot.utils.WaveWriterUtil;

import javax.sound.sampled.*;
import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.locks.LockSupport;

@Slf4j
public class AudioRecorder {
    DataLine.Info dataInfo;
    volatile TargetDataLine recorderLine;
    volatile AudioInputStream recordingStream;
    AudioPlayer audioPlayer;
    File outputFile;
    volatile Thread audioRecorderThread;
    WaveWriterUtil waveWriterUtil = new WaveWriterUtil();
    private volatile AtomicBoolean activeRecording;
    private volatile boolean recording;
    private volatile boolean shuttingDown;
    private volatile Future<?> lastPlayback;
    private final AtomicReference<CaptureState> captureMode;
    private final ExecutorService playbackExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "DeadParrot-ReplayQueue");
        thread.setDaemon(true);
        return thread;
    });

    public AudioRecorder() throws LineUnavailableException {
        this((AudioDeviceManager.AudioDevice) null, null);
    }

    public AudioRecorder(AudioDeviceManager.AudioDevice inputDevice, AudioFormat audioFormat) throws LineUnavailableException {
        this(inputDevice, audioFormat,
                new AtomicReference<>(new CaptureState(Settings.SPY_MODE ? CaptureMode.SPY : CaptureMode.NORMAL)));
    }

    AudioRecorder(AudioDeviceManager.AudioDevice inputDevice, AudioFormat audioFormat,
                  AtomicReference<CaptureState> captureMode) throws LineUnavailableException {
        this.captureMode = captureMode;
        // Determine which format to use
        AudioFormat selectedAudioFormat = java.util.Objects.requireNonNullElse(
                audioFormat, Settings.DEFAULT_AUDIO_FORMAT);

        // Initialize audio player with selected output device
        AudioDeviceManager.AudioDevice outputDevice = null;
        if (Settings.SELECTED_OUTPUT_DEVICE != null) {
            java.util.List<AudioDeviceManager.AudioDevice> devices = AudioDeviceManager.getOutputDevices();
            outputDevice = AudioDeviceManager.findDeviceByName(Settings.SELECTED_OUTPUT_DEVICE, devices);
        }
        this.audioPlayer = new AudioPlayer(outputDevice);

        // Determine which device to use
        Mixer selectedMixer = null;
        if (inputDevice != null) {
            try {
                selectedMixer = AudioSystem.getMixer(inputDevice.getMixerInfo());
                log.info("Using selected input device: " + inputDevice.getName());
            } catch (Exception e) {
                log.warn("Failed to open selected input device, falling back to default: " + e.getMessage());
                selectedMixer = null;
            }
        }

        // Get the data line info
        dataInfo = new DataLine.Info(TargetDataLine.class, selectedAudioFormat);

        try {
            if (selectedMixer != null) {
                recorderLine = (TargetDataLine) selectedMixer.getLine(dataInfo);
            } else {
                recorderLine = (TargetDataLine) AudioSystem.getLine(dataInfo);
            }
            recordingStream = new AudioInputStream(recorderLine);
            log.info(Constants.LINE_IN_READY);
        } catch (LineUnavailableException e) {
            log.error("Failed to get recording line: " + e.getMessage());
            throw e;
        }
    }

    AudioRecorder(AtomicReference<CaptureState> captureMode, AudioPlayer audioPlayer) {
        this.captureMode = captureMode;
        this.audioPlayer = audioPlayer;
    }

    public void record() throws LineUnavailableException {
        if (shuttingDown) {
            return;
        }
        recorderLine.open();
        recorderLine.start();

        // Flags for controlling recording
        AtomicBoolean recordingActive = new AtomicBoolean(true);
        AtomicBoolean silenceDetected = new AtomicBoolean(false);
        activeRecording = recordingActive;

        audioRecorderThread = new Thread(() -> {
            try {
                recordWithMonitoring(recordingStream, silenceDetected, recordingActive);
            } catch (IOException e) {
                log.error(Constants.RECORDING_FAILED, e);
                recordingActive.set(false);
            }
        }, "DeadParrot-AudioRecorder");
        audioRecorderThread.setDaemon(true);

        audioRecorderThread.start();
        // Wait for either timeout or silence detection
        long startTime = System.currentTimeMillis();
        while (recordingActive.get() && !silenceDetected.get()) {
            LockSupport.parkNanos(100_000_000L);
            if (Thread.interrupted()) {
                Thread.currentThread().interrupt();
                log.warn(Constants.RECORDING_INTERRUPTED);
                break;
            }

            // Check if we've exceeded max recording time
            if (System.currentTimeMillis() - startTime >= Settings.MAX_RECORDING_TIME_MS) {
                log.info(Constants.MAX_TIME_REACHED);
                break;
            }
        }

        if (silenceDetected.get()) {
            log.info(Constants.SILENCE_DETECTED);
        }

        // Signal recording to stop
        recordingActive.set(false);
        stop();

        Future<?> playback = lastPlayback;
        if (!Settings.LIVE_MONITOR_ENABLED && playback != null && !shuttingDown) {
            try {
                playback.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException e) {
                log.error("Failed to replay recorded audio.", e.getCause());
            }
        }
        activeRecording = null;
    }

    void recordWithMonitoring(AudioInputStream audioStream,
                              AtomicBoolean silenceDetected, AtomicBoolean recordingActive)
            throws IOException {

        AudioFormat format = audioStream.getFormat();
        audioPlayer.resumeLiveAudio(() -> recordingActive.get() && !shuttingDown);
        long lastSoundTime = System.currentTimeMillis();
        RecordingSegment segment = null;
        List<RecordingSegment> pendingReplay = new ArrayList<>();
        try {
            byte[] buffer = new byte[4096];
            int bytesRead;

            while (recordingActive.get() && (bytesRead = audioStream.read(buffer)) != -1) {
                CaptureState mode = captureMode.get();
                if (segment != null && segment.state != mode) {
                    RecordingSegment completed = segment;
                    segment = null;
                    recording = false;
                    finishSegment(completed, pendingReplay);
                }
                if (mode.mode() != CaptureMode.OFF && segment == null) {
                    segment = new RecordingSegment(mode, format);
                    recording = true;
                }
                if (segment != null) {
                    segment.output.write(buffer, 0, bytesRead);
                    segment.bytesWritten += bytesRead;
                }

                if (Settings.LIVE_MONITOR_ENABLED) {
                    MonitorAudio.updateLevel(buffer, bytesRead, format);
                    audioPlayer.playLiveAudio(buffer, bytesRead, format);
                    LiveAudioBroadcaster.getInstance().publish(buffer, bytesRead, format);
                } else {
                    audioPlayer.stopLiveAudio();
                }

                // Monitor audio level
                double audioLevel = calculateAudioLevel(buffer, bytesRead, format);

                if (audioLevel > Settings.SILENCE_THRESHOLD) {
                    lastSoundTime = System.currentTimeMillis();
                } else if (System.currentTimeMillis() - lastSoundTime >= Settings.SILENCE_DURATION_MS) {
                    silenceDetected.set(true);
                    break;
                }
            }

        } finally {
            recording = false;
            try {
                if (segment != null) {
                    finishSegment(segment, pendingReplay);
                }
            } finally {
                audioPlayer.stopLiveAudio();
                for (RecordingSegment completed : pendingReplay) {
                    if (!shuttingDown) {
                        enqueuePlayback(completed);
                    } else {
                        deleteTemporary(completed);
                    }
                }
            }
        }
    }

    boolean isRecording() {
        return recording;
    }

    private final class RecordingSegment {
        private final CaptureState state;
        private final File file;
        private final boolean keep;
        private final BufferedOutputStream output;
        private long bytesWritten;

        private RecordingSegment(CaptureState state, AudioFormat format) throws IOException {
            this.state = state;
            keep = state.mode() == CaptureMode.SPY || Settings.KEEP_RECORDINGS;
            File requested = FileUtils.generateOutputFile();
            if (requested == null) {
                throw new IOException("No recording destination is configured.");
            }
            if (keep) {
                File candidate = requested;
                int suffix = 1;
                while (!candidate.createNewFile()) {
                    String name = requested.getName();
                    int extension = name.lastIndexOf('.');
                    String base = extension < 0 ? name : name.substring(0, extension);
                    String ending = extension < 0 ? "" : name.substring(extension);
                    candidate = new File(requested.getParentFile(), base + "-" + suffix++ + ending);
                }
                file = candidate;
            } else {
                file = File.createTempFile("deadparrot-", ".wav");
            }
            output = new BufferedOutputStream(new FileOutputStream(file));
            waveWriterUtil.startWriteWavHeader(output, format);
            log.info(Constants.RECORDING_STARTED);
        }
    }

    private void finishSegment(RecordingSegment segment, List<RecordingSegment> pendingReplay) throws IOException {
        segment.output.close();
        waveWriterUtil.startUpdateWavHeader(segment.file, segment.bytesWritten);
        log.info(Constants.RECORDING_FINISHED);
        if (segment.state.mode() == CaptureMode.NORMAL && !shuttingDown) {
            pendingReplay.add(segment);
        } else {
            deleteTemporary(segment);
        }
    }

    private void enqueuePlayback(RecordingSegment segment) {
        FutureTask<Void> replay = new FutureTask<>(() -> {
            try {
                audioPlayer.playLeadingPing();
                audioPlayer.play(segment.file);
            } catch (RuntimeException e) {
                log.error("Failed to replay recorded audio.", e);
                throw e;
            }
            return null;
        }) {
            @Override
            protected void done() {
                deleteTemporary(segment);
            }
        };
        lastPlayback = replay;
        try {
            playbackExecutor.execute(replay);
        } catch (RejectedExecutionException e) {
            replay.cancel(false);
            log.warn("Recording replay was cancelled during shutdown.", e);
        }
    }

    private void deleteTemporary(RecordingSegment segment) {
        if (!segment.keep && segment.file.exists() && !segment.file.delete()) {
            log.warn("Failed to delete temporary recording: {}", segment.file);
        }
    }

    private double calculateAudioLevel(byte[] buffer, int bytesRead, AudioFormat format) {
        if (format.getSampleSizeInBits() == 16) {
            // 16-bit audio
            long sum = 0;
            int sampleCount = 0;

            for (int i = 0; i < bytesRead - 1; i += 2) {
                short sample;
                if (format.isBigEndian()) {
                    sample = (short) ((buffer[i] << 8) | (buffer[i + 1] & 0xFF));
                } else {
                    sample = (short) ((buffer[i + 1] << 8) | (buffer[i] & 0xFF));
                }
                sum += Math.abs(sample);
                sampleCount++;
            }

            return sampleCount > 0 ? (double) sum / sampleCount : 0;
        } else if (format.getSampleSizeInBits() == 8) {
            // 8-bit audio
            long sum = 0;
            for (int i = 0; i < bytesRead; i++) {
                int sample = AudioFormat.Encoding.PCM_UNSIGNED.equals(format.getEncoding())
                        ? (buffer[i] & 0xff) - 128 : buffer[i];
                sum += Math.abs(sample);
            }
            return bytesRead > 0 ? (double) sum / bytesRead : 0;
        }

        return 0; // Unsupported format
    }


    public void stop() {
        AtomicBoolean recording = activeRecording;
        if (recording != null) {
            recording.set(false);
        }
        audioPlayer.suspendLiveAudio();
        if (recorderLine != null && recorderLine.isOpen()) {
            recorderLine.stop();
            recorderLine.close();
        }

        try {
            if (this.audioRecorderThread != null && audioRecorderThread != Thread.currentThread()) {
                audioRecorderThread.join(5000);
                if (audioRecorderThread.isAlive()) {
                    log.warn("Recording thread did not stop within the shutdown timeout.");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn(Constants.STOP_INTERRUPTED);
        }
    }

    public void shutdown() {
        shuttingDown = true;
        AtomicBoolean recording = activeRecording;
        if (recording != null) {
            recording.set(false);
        }
        audioPlayer.suspendLiveAudio();
        if (recorderLine != null && recorderLine.isOpen()) {
            recorderLine.close();
        }
        if (recordingStream != null) {
            try {
                recordingStream.close();
            } catch (IOException e) {
                log.debug("Error closing recording stream", e);
            }
        }
        try {
            if (audioRecorderThread != null && audioRecorderThread != Thread.currentThread()) {
                audioRecorderThread.interrupt();
                audioRecorderThread.join(5000);
                if (audioRecorderThread.isAlive()) {
                    log.warn("Recording thread did not stop within the shutdown timeout.");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        audioPlayer.shutdown();
        for (Runnable pending : playbackExecutor.shutdownNow()) {
            if (pending instanceof Future<?> future) {
                future.cancel(false);
            }
        }
        delete();
    }

    public void delete() {
        if (outputFile != null && outputFile.exists() && !Settings.KEEP_RECORDINGS) {
            if (!outputFile.delete()) {
                log.warn("Failed to delete temporary recording: {}", outputFile);
            }
        }
    }
}
