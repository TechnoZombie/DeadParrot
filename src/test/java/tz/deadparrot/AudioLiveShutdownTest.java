package tz.deadparrot;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.SourceDataLine;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class AudioLiveShutdownTest {
    private static final AudioFormat FORMAT = new AudioFormat(16000, 16, 1, true, false);
    private final boolean originalMonitor = Settings.LIVE_MONITOR_ENABLED;

    @AfterEach
    void restoreSettings() {
        Settings.LIVE_MONITOR_ENABLED = originalMonitor;
    }

    @Test
    void playerShutdownClosesBlockedWrite() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = true;
        FakeLine line = new FakeLine(false);
        TestPlayer player = new TestPlayer(line);
        Thread writer = start(() -> player.playLiveAudio(new byte[4], 4, FORMAT));
        try {
            assertTrue(line.writing.await(2, TimeUnit.SECONDS));
            Thread shutdown = start(player::shutdown);
            shutdown.join(2000);
            writer.join(2000);
            assertFalse(shutdown.isAlive(), "shutdown must not wait for the write lock");
            assertFalse(writer.isAlive(), "closing the line must release the write");
            assertTrue(line.closed.get());
        } finally {
            line.release();
            writer.join(2000);
        }
    }

    @Test
    void recorderStopAndShutdownUnblockWriteBeforeJoining() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = true;
        for (boolean shutdown : new boolean[]{false, true}) {
            FakeLine line = new FakeLine(false);
            TestPlayer player = new TestPlayer(line);
            AudioRecorder recorder = new AudioRecorder(
                    new AtomicReference<>(new CaptureState(CaptureMode.OFF)), player);
            AudioInputStream input = new AudioInputStream(new ByteArrayInputStream(new byte[4]), FORMAT, 2);
            Thread recording = start(() -> {
                try {
                    recorder.recordWithMonitoring(input, new AtomicBoolean(), new AtomicBoolean(true));
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            recorder.audioRecorderThread = recording;
            try {
                assertTrue(line.writing.await(2, TimeUnit.SECONDS));
                Thread stopping = start(shutdown ? recorder::shutdown : recorder::stop);
                stopping.join(2000);
                assertFalse(stopping.isAlive(), "line must be closed before joining the recording thread");
                assertFalse(recording.isAlive());
                assertTrue(line.closed.get());
                if (!shutdown) {
                    player.playLiveAudio(new byte[4], 4, FORMAT);
                    assertEquals(1, player.created.get(), "stopped recorder must not reopen the line");
                }
            } finally {
                line.release();
                recording.join(2000);
                recorder.shutdown();
            }
        }
    }

    @Test
    void stoppedPlayerDiscardsLineWhoseOpenWasInProgressAndCanResume() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = true;
        FakeLine opening = new FakeLine(true);
        FakeLine next = new FakeLine(false);
        TestPlayer player = new TestPlayer(opening, next);
        Thread writer = start(() -> player.playLiveAudio(new byte[4], 4, FORMAT));
        try {
            assertTrue(opening.opening.await(2, TimeUnit.SECONDS));
            player.suspendLiveAudio();
            opening.allowOpen.countDown();
            writer.join(2000);
            assertFalse(writer.isAlive());
            assertTrue(opening.closed.get());
            assertEquals(1, opening.writing.getCount());
            player.playLiveAudio(new byte[4], 4, FORMAT);
            assertEquals(1, player.created.get());
            player.resumeLiveAudio(() -> true);
            Thread resumed = start(() -> player.playLiveAudio(new byte[4], 4, FORMAT));
            assertTrue(next.writing.await(2, TimeUnit.SECONDS));
            player.stopLiveAudio();
            resumed.join(2000);
            assertFalse(resumed.isAlive());
            assertTrue(next.closed.get());
        } finally {
            opening.release();
            next.release();
            player.shutdown();
            writer.join(2000);
        }
    }

    @Test
    void inactiveRecordingDoesNotUndoPriorStop() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = true;
        TestPlayer player = new TestPlayer();
        AudioRecorder recorder = new AudioRecorder(
                new AtomicReference<>(new CaptureState(CaptureMode.OFF)), player);
        try {
            recorder.stop();
            try (AudioInputStream input = new AudioInputStream(
                    new ByteArrayInputStream(new byte[0]), FORMAT, 0)) {
                recorder.recordWithMonitoring(input, new AtomicBoolean(), new AtomicBoolean(false));
            }
            player.playLiveAudio(new byte[4], 4, FORMAT);
            assertEquals(0, player.created.get());
        } finally {
            recorder.shutdown();
        }
    }

    @Test
    void staleWriteFailureDoesNotDisableNextLiveLine() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = true;
        FakeLine old = new FakeLine(false, true);
        FakeLine next = new FakeLine(false);
        TestPlayer player = new TestPlayer(old, next);
        Thread first = start(() -> player.playLiveAudio(new byte[4], 4, FORMAT));
        Thread second = null;
        try {
            assertTrue(old.writing.await(2, TimeUnit.SECONDS));
            player.suspendLiveAudio();
            player.resumeLiveAudio(() -> true);
            second = start(() -> player.playLiveAudio(new byte[4], 4, FORMAT));
            assertTrue(next.writing.await(2, TimeUnit.SECONDS));
            assertFalse(next.closed.get());
            player.stopLiveAudio();
            second.join(2000);
            assertFalse(second.isAlive());
        } finally {
            old.release();
            next.release();
            player.shutdown();
            first.join(2000);
            if (second != null) {
                second.join(2000);
            }
        }
    }

    private static Thread start(Runnable task) {
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static final class TestPlayer extends AudioPlayer {
        private final FakeLine[] lines;
        private final AtomicInteger created = new AtomicInteger();

        private TestPlayer(FakeLine... lines) {
            this.lines = lines;
        }

        @Override
        SourceDataLine createLiveMonitorLine(AudioFormat format) {
            return lines[created.getAndIncrement()].proxy;
        }
    }

    private static final class FakeLine {
        private final CountDownLatch opening = new CountDownLatch(1);
        private final CountDownLatch allowOpen = new CountDownLatch(1);
        private final CountDownLatch writing = new CountDownLatch(1);
        private final CountDownLatch allowWrite = new CountDownLatch(1);
        private final AtomicBoolean open = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private final SourceDataLine proxy;

        private FakeLine(boolean blockOpen) {
            this(blockOpen, false);
        }

        private FakeLine(boolean blockOpen, boolean failWriteOnClose) {
            if (!blockOpen) {
                allowOpen.countDown();
            }
            proxy = (SourceDataLine) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{SourceDataLine.class}, (ignored, method, args) -> {
                        switch (method.getName()) {
                            case "open" -> {
                                opening.countDown();
                                if (!allowOpen.await(5, TimeUnit.SECONDS)) {
                                    throw new AssertionError("open not released");
                                }
                                open.set(true);
                            }
                            case "isOpen" -> { return open.get(); }
                            case "write" -> {
                                writing.countDown();
                                if (!allowWrite.await(5, TimeUnit.SECONDS)) {
                                    throw new AssertionError("write not released");
                                }
                                if (failWriteOnClose && closed.get()) {
                                    throw new IllegalStateException("line closed during write");
                                }
                                return (int) args[2];
                            }
                            case "close" -> {
                                open.set(false);
                                closed.set(true);
                                allowWrite.countDown();
                            }
                            default -> { }
                        }
                        return null;
                    });
        }

        private void release() {
            allowOpen.countDown();
            allowWrite.countDown();
        }
    }
}
