package tz.deadparrot;

import lombok.extern.slf4j.Slf4j;
import java.util.concurrent.locks.LockSupport;

@Slf4j
public class AudioMarker {

    volatile AudioPlayer player;
    private volatile boolean running;
    private Thread markerThread;

    public void runMarkerMode() {
        running = true;
        markerThread = new Thread(() -> {
            int procCounter = 0;
            log.info(Constants.RUNNING_IN_MARKER_MODE);
            log.info("Marker is enabled at {}ms interval", Settings.MARKER_TIME);
            player = new AudioPlayer();

            while (running && !Thread.currentThread().isInterrupted()) {
                procCounter++;
                log.info(Constants.MARKER_COUNT + procCounter);
                player.playMarker();

                LockSupport.parkNanos(Settings.MARKER_TIME * 1_000_000L);
                if (Thread.interrupted()) {
                    Thread.currentThread().interrupt();
                }
            }
        }, "DeadParrot-Marker");
        markerThread.setDaemon(true);
        markerThread.start();
    }

    public void shutdown() {
        running = false;
        if (player != null) {
            player.shutdown();
            player.stopAndDelete();
        }
        if (markerThread != null) {
            markerThread.interrupt();
        }
    }

}
