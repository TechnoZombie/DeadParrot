package tz.deadparrot;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tz.deadparrot.utils.State;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class RepeaterControllerMonitoringTest {
    private final boolean originalMonitor = Settings.LIVE_MONITOR_ENABLED;
    private final boolean originalMarker = Settings.MARKER_MODE;

    @AfterEach
    void restoreSettings() {
        Settings.LIVE_MONITOR_ENABLED = originalMonitor;
        Settings.MARKER_MODE = originalMarker;
    }

    @Test
    void startAndStopSelectedModeLeaveMonitoringRunning() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = false;
        Settings.MARKER_MODE = true;
        TestProcessor processor = new TestProcessor();
        RepeaterController controller = new RepeaterController(() -> processor);
        try {
            controller.setLiveMonitorEnabled(true);
            awaitState(controller, State.RUNNING);
            assertFalse(processor.startedAtInit);
            assertFalse(controller.isRepeaterEnabled());
            assertTrue(controller.start());
            assertTrue(processor.markerSelected);
            assertTrue(controller.isRepeaterEnabled());

            controller.stopAsync();
            assertTrue(processor.modeStopped);
            assertFalse(controller.isRepeaterEnabled());
            assertTrue(controller.isLiveMonitorEnabled());
            assertEquals(State.RUNNING, controller.getState());

            controller.setLiveMonitorEnabled(false);
            awaitState(controller, State.STOPPED);
            assertTrue(processor.shutdown);
        } finally {
            controller.stop();
        }
    }

    @Test
    void disablingMonitoringDoesNotStopRepeater() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = false;
        TestProcessor processor = new TestProcessor();
        RepeaterController controller = new RepeaterController(() -> processor);
        try {
            assertTrue(controller.start());
            awaitState(controller, State.RUNNING);
            assertTrue(processor.startedAtInit);
            controller.setLiveMonitorEnabled(true);
            assertTrue(processor.monitoringInitialized);
            controller.setLiveMonitorEnabled(false);
            assertTrue(controller.isRepeaterEnabled());
            assertEquals(State.RUNNING, controller.getState());
            assertFalse(processor.shutdown);
        } finally {
            controller.stop();
        }
    }

    @Test
    void recordingStatusRequiresEnabledModeAndActiveCapture() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = false;
        java.util.concurrent.atomic.AtomicBoolean enabled = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicBoolean recording = new java.util.concurrent.atomic.AtomicBoolean();
        TestProcessor processor = new TestProcessor() {
            @Override
            boolean isRecordingEnabled() {
                return enabled.get();
            }

            @Override
            synchronized boolean isRecording() {
                return recording.get();
            }
        };
        RepeaterController controller = new RepeaterController(() -> processor);
        try {
            assertTrue(controller.start());
            awaitState(controller, State.RUNNING);
            assertFalse(controller.isRecording());
            enabled.set(true);
            assertFalse(controller.isRecording());
            recording.set(true);
            assertTrue(controller.isRecording());
            enabled.set(false);
            assertFalse(controller.isRecording());
        } finally {
            controller.stop();
        }
    }

    @Test
    void stoppingRepeaterTransitionsBeforeAllowingAnotherStart() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = false;
        CountDownLatch shutdownStarted = new CountDownLatch(1);
        CountDownLatch releaseShutdown = new CountDownLatch(1);
        TestProcessor processor = new TestProcessor() {
            @Override
            synchronized void shutdown() {
                shutdownStarted.countDown();
                try {
                    releaseShutdown.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        RepeaterController controller = new RepeaterController(() -> processor);
        try {
            assertTrue(controller.start());
            awaitState(controller, State.RUNNING);
            controller.stopAsync();
            assertTrue(shutdownStarted.await(2, TimeUnit.SECONDS));
            assertEquals(State.STOPPING, controller.getState());
            assertFalse(controller.start());
            assertThrows(IllegalStateException.class, () -> controller.setLiveMonitorEnabled(true));
        } finally {
            releaseShutdown.countDown();
            awaitState(controller, State.STOPPED);
        }
    }

    @Test
    void probeExcludesStartsUntilItFinishes() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = false;
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RepeaterController controller = new RepeaterController(TestProcessor::new, () -> true, Path.of("."),
                () -> {
                    entered.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
        try {
            assertTrue(controller.runAudioProbe());
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            assertFalse(controller.runAudioProbe());
            assertFalse(controller.start());
            assertThrows(IllegalStateException.class, () -> controller.setLiveMonitorEnabled(true));
            assertFalse(controller.isLiveMonitorEnabled());
            synchronized (controller) {
                release.countDown();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (!controller.start() && System.nanoTime() < deadline) {
                    controller.wait(100);
                }
            }
            awaitState(controller, State.RUNNING);
        } finally {
            release.countDown();
            controller.stop();
        }
    }

    @Test
    void audioDeviceConfigurationReportsSaveFailure() {
        String input = Settings.SELECTED_INPUT_DEVICE;
        String output = Settings.SELECTED_OUTPUT_DEVICE;
        String format = Settings.SELECTED_AUDIO_FORMAT;
        RepeaterController controller = new RepeaterController(TestProcessor::new, () -> false, Path.of("."));
        try {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> controller.configureAudioDevices(null, null, null));
            assertTrue(error.getMessage().contains("could not be saved"));
        } finally {
            Settings.SELECTED_INPUT_DEVICE = input;
            Settings.SELECTED_OUTPUT_DEVICE = output;
            Settings.SELECTED_AUDIO_FORMAT = format;
        }
    }

    @Test
    void probeCompletionRunsAfterFailureAndReleasesReservation() throws Exception {
        Settings.LIVE_MONITOR_ENABLED = false;
        CountDownLatch completed = new CountDownLatch(1);
        RepeaterController controller = new RepeaterController(TestProcessor::new, () -> true, Path.of("."),
                () -> { throw new IllegalStateException("probe failed"); });
        try {
            assertTrue(controller.runAudioProbe(completed::countDown));
            assertTrue(completed.await(2, TimeUnit.SECONDS));
            assertTrue(controller.start());
            awaitState(controller, State.RUNNING);
        } finally {
            controller.stop();
        }
    }

    private void awaitState(RepeaterController controller, State expected) throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        synchronized (controller) {
            while (controller.getState() != expected && System.nanoTime() < deadline) {
                controller.wait(100);
            }
        }
        assertEquals(expected, controller.getState());
    }

    private static class TestProcessor extends Processor {
        boolean startedAtInit;
        boolean monitoringInitialized;
        boolean markerSelected;
        boolean modeStopped;
        boolean shutdown;

        @Override
        synchronized void init(boolean startRepeater) {
            startedAtInit = startRepeater;
        }

        @Override
        synchronized void startMode() {
            markerSelected = Settings.MARKER_MODE;
        }

        @Override
        synchronized void stopMode() {
            modeStopped = true;
        }

        @Override
        synchronized void ensureMonitoring() {
            monitoringInitialized = true;
        }

        @Override
        synchronized void shutdown() {
            shutdown = true;
        }
    }
}
