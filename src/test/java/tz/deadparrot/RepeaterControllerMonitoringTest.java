package tz.deadparrot;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tz.deadparrot.utils.State;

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

    private void awaitState(RepeaterController controller, State expected) throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        synchronized (controller) {
            while (controller.getState() != expected && System.nanoTime() < deadline) {
                controller.wait(100);
            }
        }
        assertEquals(expected, controller.getState());
    }

    private static final class TestProcessor extends Processor {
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
