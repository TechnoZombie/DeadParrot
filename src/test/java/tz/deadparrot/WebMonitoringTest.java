package tz.deadparrot;

import org.junit.jupiter.api.Test;
import tz.deadparrot.utils.State;

import javax.sound.sampled.AudioFormat;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class WebMonitoringTest {
    @Test
    void liveAudioStreamsDoNotStarveControlRequestsAndAdmissionIsReleased() throws Exception {
        int originalPort = Settings.WEB_PORT;
        String originalBind = Settings.WEB_BIND_ADDRESS;
        boolean originalMonitor = Settings.LIVE_MONITOR_ENABLED;
        try (ServerSocket socket = new ServerSocket(0)) {
            Settings.WEB_PORT = socket.getLocalPort();
        }
        Settings.WEB_BIND_ADDRESS = "127.0.0.1";
        Settings.LIVE_MONITOR_ENABLED = false;
        RepeaterController controller = new RepeaterController(TestProcessor::new);
        HttpClient client = HttpClient.newHttpClient();
        String base = "http://127.0.0.1:" + Settings.WEB_PORT;
        var streams = new java.util.ArrayList<InputStream>();
        try (WebControlServer server = new WebControlServer(controller)) {
            server.start();
            assertEquals(200, post(client, base + "/api/audio/live-monitor",
                    "enabled=true", "application/x-www-form-urlencoded").statusCode());
            assertEquals(202, post(client, base + "/api/start", "{}", "application/json").statusCode());
            awaitRunning(controller);

            for (int i = 0; i < 4; i++) {
                HttpResponse<InputStream> response = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/audio/live"))
                                .timeout(Duration.ofSeconds(5)).GET().build(),
                        HttpResponse.BodyHandlers.ofInputStream());
                assertEquals(200, response.statusCode());
                streams.add(response.body());
                assertEquals("DPAUD002", new String(response.body().readNBytes(8), StandardCharsets.US_ASCII));
            }

            HttpResponse<String> status = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/status"))
                            .timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, status.statusCode());
            assertTrue(status.body().contains("\"recording\":false"));
            HttpResponse<String> rejected = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/audio/live"))
                            .timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(503, rejected.statusCode());

            streams.forEach(input -> {
                try {
                    input.close();
                } catch (Exception ignored) {
                }
            });
            streams.clear();
            assertEquals(200, post(client, base + "/api/audio/live-monitor",
                    "enabled=false", "application/x-www-form-urlencoded").statusCode());
            assertEquals(200, post(client, base + "/api/stop", "{}", "application/json").statusCode());
            Thread.sleep(700);
            assertEquals(200, post(client, base + "/api/audio/live-monitor",
                    "enabled=true", "application/x-www-form-urlencoded").statusCode());
            assertEquals(202, post(client, base + "/api/start", "{}", "application/json").statusCode());
            awaitRunning(controller);
            for (int i = 0; i < 4; i++) {
                HttpResponse<InputStream> response = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/audio/live"))
                                .timeout(Duration.ofSeconds(5)).GET().build(),
                        HttpResponse.BodyHandlers.ofInputStream());
                assertEquals(200, response.statusCode());
                streams.add(response.body());
            }
        } finally {
            streams.forEach(input -> {
                try {
                    input.close();
                } catch (Exception ignored) {
                }
            });
            controller.stop();
            Settings.WEB_PORT = originalPort;
            Settings.WEB_BIND_ADDRESS = originalBind;
            Settings.LIVE_MONITOR_ENABLED = originalMonitor;
        }
    }

    @Test
    void numericIpv6HostAndEquivalentOriginAreValidatedAsAddresses() throws Exception {
        int originalPort = Settings.WEB_PORT;
        String originalBind = Settings.WEB_BIND_ADDRESS;
        try (ServerSocket socket = new ServerSocket(0)) {
            Settings.WEB_PORT = socket.getLocalPort();
        }
        Settings.WEB_BIND_ADDRESS = "127.0.0.1";
        try (WebControlServer server = new WebControlServer(new RepeaterController(TestProcessor::new))) {
            server.start();
            int port = Settings.WEB_PORT;
            assertTrue(rawStatusLine(port,
                    "[0:0:0:0:0:0:0:1]:" + port, "http://[::1]:" + port).startsWith("HTTP/1.1 200"));
            assertTrue(rawStatusLine(port,
                    "[::1]:" + port, "http://evil.example:" + port).startsWith("HTTP/1.1 421"));
        } finally {
            Settings.WEB_PORT = originalPort;
            Settings.WEB_BIND_ADDRESS = originalBind;
        }
    }

    private String rawStatusLine(int port, String host, String origin) throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(("GET /api/status HTTP/1.1\r\nHost: " + host
                    + "\r\nOrigin: " + origin + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
                    .readLine();
        }
    }

    @Test
    void browserStreamSurvivesStartingAndStoppingRepeater() throws Exception {
        int originalPort = Settings.WEB_PORT;
        String originalBind = Settings.WEB_BIND_ADDRESS;
        boolean originalMonitor = Settings.LIVE_MONITOR_ENABLED;
        int originalVolume = MonitorAudio.hostVolume();
        try (ServerSocket socket = new ServerSocket(0)) {
            Settings.WEB_PORT = socket.getLocalPort();
        }
        Settings.WEB_BIND_ADDRESS = "127.0.0.1";
        Settings.LIVE_MONITOR_ENABLED = false;
        RepeaterController controller = new RepeaterController(TestProcessor::new);
        HttpClient client = HttpClient.newHttpClient();
        String base = "http://127.0.0.1:" + Settings.WEB_PORT;
        try (WebControlServer server = new WebControlServer(controller)) {
            server.start();
            Settings.WEB_PORT = Settings.WEB_PORT == 65535 ? 65534 : Settings.WEB_PORT + 1;
            HttpResponse<String> originalPortResponse = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/")).timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, originalPortResponse.statusCode());
            Settings.WEB_PORT = URI.create(base).getPort();
            assertEquals(200, post(client, base + "/api/audio/monitor-volume",
                    "volume=25", "application/x-www-form-urlencoded").statusCode());
            assertEquals(25, controller.getHostMonitorVolume());
            assertEquals(400, post(client, base + "/api/audio/monitor-volume",
                    "volume=101", "application/x-www-form-urlencoded").statusCode());
            assertEquals(25, controller.getHostMonitorVolume());
            assertEquals(200, post(client, base + "/api/audio/live-monitor",
                    "enabled=true", "application/x-www-form-urlencoded").statusCode());
            awaitRunning(controller);
            MonitorAudio.updateLevel(new byte[]{0, 64, 0, (byte) 0xc0}, 4,
                    new AudioFormat(16000, 16, 1, true, false));
            HttpResponse<String> meter = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/audio/monitor-level"))
                            .timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, meter.statusCode());
            assertEquals("{\"level\":90}", meter.body());
            HttpResponse<InputStream> response = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/audio/live"))
                            .timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, response.statusCode());
            try (InputStream stream = response.body()) {
                assertEquals("DPAUD002", new String(stream.readNBytes(8), StandardCharsets.US_ASCII));
                assertEquals(202, post(client, base + "/api/start", "{}", "application/json").statusCode());
                publish();
                assertEquals(16, assertTimeoutPreemptively(Duration.ofSeconds(5),
                        () -> stream.readNBytes(16)).length);
                assertEquals(200, post(client, base + "/api/stop", "{}", "application/json").statusCode());
                assertTrue(controller.isLiveMonitorEnabled());
                assertFalse(controller.isRepeaterEnabled());
                publish();
                assertEquals(16, assertTimeoutPreemptively(Duration.ofSeconds(5),
                        () -> stream.readNBytes(16)).length);
                assertEquals(200, post(client, base + "/api/audio/live-monitor",
                        "enabled=false", "application/x-www-form-urlencoded").statusCode());
                assertTimeoutPreemptively(Duration.ofSeconds(5), () -> assertEquals(-1, stream.read()));
            }
        } finally {
            controller.stop();
            Settings.WEB_PORT = originalPort;
            Settings.WEB_BIND_ADDRESS = originalBind;
            Settings.LIVE_MONITOR_ENABLED = originalMonitor;
            MonitorAudio.setHostVolume(originalVolume);
            MonitorAudio.resetLevel();
        }
    }

    private HttpResponse<String> post(HttpClient client, String url, String body, String contentType)
            throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5))
                        .header("Content-Type", contentType)
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private void awaitRunning(RepeaterController controller) throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        synchronized (controller) {
            while (controller.getState() == State.STARTING && System.nanoTime() < deadline) {
                controller.wait(100);
            }
        }
        assertEquals(State.RUNNING, controller.getState());
    }

    private void publish() {
        LiveAudioBroadcaster.getInstance().publish(new byte[]{1, 0, 2, 0}, 4,
                new AudioFormat(16000, 16, 1, true, false));
    }

    private static final class TestProcessor extends Processor {
        @Override
        synchronized void init(boolean startRepeater) {
        }

        @Override
        synchronized void startMode() {
        }

        @Override
        synchronized void stopMode() {
        }

        @Override
        synchronized void shutdown() {
        }
    }
}
