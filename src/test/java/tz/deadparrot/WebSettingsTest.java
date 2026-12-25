package tz.deadparrot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tz.deadparrot.utils.AudioResourcesPreloader;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class WebSettingsTest {
    @TempDir
    Path directory;

    @Test
    void settingsAreValidatedAndMarkerUploadsAreStoredOnTheHost() throws Exception {
        int port = Settings.WEB_PORT;
        String bind = Settings.WEB_BIND_ADDRESS;
        int sensitivity = Settings.SOUND_DETECTION_SENSITIVITY;
        int threshold = Settings.SILENCE_THRESHOLD;
        int silence = Settings.SILENCE_DURATION_MS;
        int recording = Settings.MAX_RECORDING_TIME_MS;
        int interval = Settings.MARKER_TIME;
        boolean play = Settings.PLAY_MARKER;
        boolean dark = Settings.DARK_MODE;
        boolean markerMode = Settings.MARKER_MODE;
        boolean keep = Settings.KEEP_RECORDINGS;
        String marker = Settings.CUSTOM_MARKER_FILE;
        try {
            try (ServerSocket socket = new ServerSocket(0)) {
                Settings.WEB_PORT = socket.getLocalPort();
            }
            Settings.WEB_BIND_ADDRESS = "127.0.0.1";
            String base = "http://127.0.0.1:" + Settings.WEB_PORT;
            HttpClient client = HttpClient.newHttpClient();
            RepeaterController controller = new RepeaterController(Processor::new, () -> true, directory);
            try (WebControlServer server = new WebControlServer(controller)) {
                server.start();
                String initial = get(client, base + "/api/settings").body();
                assertTrue(initial.contains("\"defaults\":"));
                assertTrue(initial.contains("\"recordingDestination\":"));
                assertFalse(initial.contains("webBindAddress"));
                assertFalse(initial.contains("webPort"));
                assertEquals(400, post(client, base, "webPort=1234").statusCode());
                assertEquals(400, post(client, base, "soundDetectionSensitivity=32768&darkMode=false").statusCode());
                assertEquals(sensitivity, Settings.SOUND_DETECTION_SENSITIVITY);
                assertEquals(dark, Settings.DARK_MODE);
                assertEquals(400, post(client, base, "silenceDurationMs=0").statusCode());
                assertEquals(400, post(client, base, "markerAudio=not-valid!").statusCode());
                assertEquals(400, post(client, base, "markerAudio=Zm9v").statusCode());
                try (var files = Files.list(directory)) {
                    assertEquals(0, files.count());
                }

                byte[] wav;
                try (var stream = getClass().getResourceAsStream("/leadingPing.wav")) {
                    assertNotNull(stream);
                    wav = stream.readAllBytes();
                }
                String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(wav);
                assertEquals(200, post(client, base, "markerAudio=" + encoded
                        + "&soundDetectionSensitivity=12&silenceThreshold=34&silenceDurationMs=56"
                        + "&maxRecordingTimeMs=78&markerTime=90&playMarker=true").statusCode());
                assertEquals(12, Settings.SOUND_DETECTION_SENSITIVITY);
                assertEquals(34, Settings.SILENCE_THRESHOLD);
                assertEquals(56, Settings.SILENCE_DURATION_MS);
                assertEquals(78, Settings.MAX_RECORDING_TIME_MS);
                assertEquals(90, Settings.MARKER_TIME);
                assertTrue(Settings.PLAY_MARKER);
                Path uploaded = Path.of(Settings.CUSTOM_MARKER_FILE);
                assertTrue(uploaded.startsWith(directory));
                assertArrayEquals(wav, Files.readAllBytes(uploaded));
                AudioResourcesPreloader.validateMarker(uploaded);
                assertTrue(get(client, base + "/api/settings").body().contains("\"customMarker\":true"));
                assertEquals(200, post(client, base, "markerAudio=").statusCode());
                assertNull(Settings.CUSTOM_MARKER_FILE);
                assertTrue(Files.exists(uploaded));
                assertEquals(413, post(client, base, "x=" + "a".repeat(15 * 1024 * 1024)).statusCode());
            }
        } finally {
            Settings.WEB_PORT = port;
            Settings.WEB_BIND_ADDRESS = bind;
            Settings.SOUND_DETECTION_SENSITIVITY = sensitivity;
            Settings.SILENCE_THRESHOLD = threshold;
            Settings.SILENCE_DURATION_MS = silence;
            Settings.MAX_RECORDING_TIME_MS = recording;
            Settings.MARKER_TIME = interval;
            Settings.PLAY_MARKER = play;
            Settings.DARK_MODE = dark;
            Settings.MARKER_MODE = markerMode;
            Settings.KEEP_RECORDINGS = keep;
            Settings.CUSTOM_MARKER_FILE = marker;
        }
    }

    @Test
    void failedPersistenceIsReported() throws Exception {
        int port = Settings.WEB_PORT;
        String bind = Settings.WEB_BIND_ADDRESS;
        int sensitivity = Settings.SOUND_DETECTION_SENSITIVITY;
        boolean markerMode = Settings.MARKER_MODE;
        boolean keep = Settings.KEEP_RECORDINGS;
        try {
            try (ServerSocket socket = new ServerSocket(0)) {
                Settings.WEB_PORT = socket.getLocalPort();
            }
            Settings.WEB_BIND_ADDRESS = "127.0.0.1";
            String base = "http://127.0.0.1:" + Settings.WEB_PORT;
            RepeaterController controller = new RepeaterController(Processor::new, () -> false, directory);
            try (WebControlServer server = new WebControlServer(controller)) {
                server.start();
                HttpResponse<String> response = post(HttpClient.newHttpClient(), base, "soundDetectionSensitivity=55");
                assertEquals(500, response.statusCode());
                assertTrue(response.body().contains("could not be saved"));
            }
        } finally {
            Settings.WEB_PORT = port;
            Settings.WEB_BIND_ADDRESS = bind;
            Settings.SOUND_DETECTION_SENSITIVITY = sensitivity;
            Settings.MARKER_MODE = markerMode;
            Settings.KEEP_RECORDINGS = keep;
        }
    }

    private HttpResponse<String> get(HttpClient client, String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(HttpClient client, String base, String form) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + "/api/settings"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
