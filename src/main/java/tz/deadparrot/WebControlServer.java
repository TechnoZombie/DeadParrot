package tz.deadparrot;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import lombok.extern.slf4j.Slf4j;
import tz.deadparrot.utils.AudioDeviceManager;
import tz.deadparrot.utils.State;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Slf4j
public final class WebControlServer implements AutoCloseable {
    private static final int MAX_LIVE_STREAMS = 4;

    private final RepeaterController controller;
    private HttpServer server;
    private ExecutorService executor;
    private volatile ExecutorService streamExecutor;
    private final Semaphore liveStreamSlots = new Semaphore(MAX_LIVE_STREAMS);
    private InetAddress bindAddress;

    public WebControlServer(RepeaterController controller) {
        this.controller = controller;
    }

    public synchronized void start() throws IOException {
        if (server != null) {
            return;
        }

        bindAddress = InetAddress.getByName(Settings.WEB_BIND_ADDRESS);
        if (Settings.WEB_PORT < 1 || Settings.WEB_PORT > 65535) {
            throw new IllegalStateException("Web control port must be between 1 and 65535.");
        }
        boolean remoteBinding = !bindAddress.isLoopbackAddress();
        String token = Settings.WEB_AUTH_TOKEN;
        if (remoteBinding && (token == null || token.isBlank())) {
            throw new IllegalStateException(
                    "Remote web control requires DEADPARROT_WEB_TOKEN; refusing to bind without authentication.");
        }

        HttpServer created = HttpServer.create(
                new InetSocketAddress(bindAddress, Settings.WEB_PORT), 0);
        created.createContext("/", this::handle);
        executor = Executors.newFixedThreadPool(4, runnable -> {
            Thread thread = new Thread(runnable, "DeadParrot-WebControl");
            thread.setDaemon(true);
            return thread;
        });
        streamExecutor = Executors.newFixedThreadPool(MAX_LIVE_STREAMS, runnable -> {
            Thread thread = new Thread(runnable, "DeadParrot-WebAudio");
            thread.setDaemon(true);
            return thread;
        });
        created.setExecutor(executor);
        created.start();
        server = created;
        WebLogBuffer.attach();
        log.info("Web control available at http://{}:{}/", bindAddress.getHostAddress(), Settings.WEB_PORT);
    }

    private void handle(HttpExchange exchange) throws IOException {
        boolean exchangeHandedOff = false;
        try {
            if (!validRequestOrigin(exchange)) {
                sendText(exchange, 421, "Unrecognized request host or origin.");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();

            if ("/app.css".equals(path) && "GET".equals(method)) {
                try (var stylesheet = WebControlServer.class.getResourceAsStream("/web/app.css")) {
                    if (stylesheet == null) {
                        sendText(exchange, 404, "Browser control stylesheet is unavailable.");
                        return;
                    }
                    exchange.getResponseHeaders().set("Content-Type", "text/css; charset=utf-8");
                    exchange.getResponseHeaders().set("Cache-Control", "no-store");
                    exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                    send(exchange, 200, stylesheet.readAllBytes());
                }
                return;
            }

            if ("/app.js".equals(path) && "GET".equals(method)) {
                try (var script = WebControlServer.class.getResourceAsStream("/web/app.js")) {
                    if (script == null) {
                        sendText(exchange, 404, "Browser control script is unavailable.");
                        return;
                    }
                    exchange.getResponseHeaders().set("Content-Type", "text/javascript; charset=utf-8");
                    exchange.getResponseHeaders().set("Cache-Control", "no-store");
                    exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                    send(exchange, 200, script.readAllBytes());
                }
                return;
            }

            if ("/img/DeadParrotSmall.png".equals(path) && "GET".equals(method)) {
                try (var image = WebControlServer.class.getResourceAsStream("/img/DeadParrotSmall.png")) {
                    if (image == null) {
                        sendText(exchange, 404, "Application icon is unavailable.");
                        return;
                    }
                    exchange.getResponseHeaders().set("Content-Type", "image/png");
                    exchange.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
                    exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                    send(exchange, 200, image.readAllBytes());
                }
                return;
            }

            if ("/".equals(path) && "GET".equals(method)) {
                byte[] page;
                try (var input = WebControlServer.class.getResourceAsStream("/web/index.html")) {
                    if (input == null) {
                        sendText(exchange, 404, "Browser control page is unavailable.");
                        return;
                    }
                    page = input.readAllBytes();
                }
                exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                exchange.getResponseHeaders().set("Content-Security-Policy",
                        "default-src 'self'; connect-src 'self'; style-src 'self'; script-src 'self'");
                send(exchange, 200, page);
                return;
            }

            if (!authorized(exchange)) {
                exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
                sendText(exchange, 401, "Authentication required.");
                return;
            }

            if ("GET".equals(method) && "/api/status".equals(path)) {
                sendJson(exchange, 200, statusJson());
            } else if ("GET".equals(method) && "/api/audio/monitor-level".equals(path)) {
                sendJson(exchange, 200, "{\"level\":" + controller.getMonitorLevel() + "}");
            } else if ("POST".equals(method) && "/api/audio/monitor-volume".equals(path)) {
                String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                if (contentType == null
                        || !"application/x-www-form-urlencoded".equalsIgnoreCase(contentType.split(";", 2)[0].trim())) {
                    sendText(exchange, 415, "Send a form-encoded monitor volume.");
                    return;
                }
                byte[] body = exchange.getRequestBody().readNBytes(4097);
                if (body.length > 4096) {
                    sendText(exchange, 413, "Request body is too large.");
                    return;
                }
                try {
                    var form = parseForm(new String(body, StandardCharsets.UTF_8));
                    if (form.size() != 1 || !form.containsKey("volume")) {
                        throw new IllegalArgumentException("Provide one volume from 0 to 100.");
                    }
                    controller.setHostMonitorVolume(Integer.parseInt(form.get("volume")));
                    sendJson(exchange, 200, "{\"hostVolume\":" + controller.getHostMonitorVolume() + "}");
                } catch (IllegalArgumentException e) {
                    sendText(exchange, 400, "Provide one volume from 0 to 100.");
                }
            } else if ("GET".equals(method) && "/api/settings".equals(path)) {
                sendJson(exchange, 200, settingsJson());
            } else if ("GET".equals(method) && "/api/logs".equals(path)) {
                sendJson(exchange, 200, logsJson());
            } else if ("GET".equals(method) && "/api/devices".equals(path)) {
                sendJson(exchange, 200, devicesJson());
            } else if ("GET".equals(method) && "/api/audio-formats".equals(path)) {
                try {
                    var query = parseForm(exchange.getRequestURI().getRawQuery() == null
                            ? "" : exchange.getRequestURI().getRawQuery());
                    if (query.size() > 2
                            || query.keySet().stream().anyMatch(key -> !key.equals("input") && !key.equals("output"))) {
                        sendText(exchange, 400, "Provide only input and output device names.");
                        return;
                    }
                    sendJson(exchange, 200, audioFormatsJson(
                            query.get("input"), query.getOrDefault("output", Settings.SELECTED_OUTPUT_DEVICE)));
                } catch (IllegalArgumentException e) {
                    sendText(exchange, 400, e.getMessage());
                }
            } else if ("POST".equals(method) && "/api/settings".equals(path)) {
                String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                if (contentType == null
                        || !"application/x-www-form-urlencoded".equalsIgnoreCase(contentType.split(";", 2)[0].trim())) {
                    sendText(exchange, 415, "Send form-encoded settings.");
                    return;
                }
                int maxSettingsBytes = 15 * 1024 * 1024;
                byte[] body = exchange.getRequestBody().readNBytes(maxSettingsBytes + 1);
                if (body.length > maxSettingsBytes) {
                    sendText(exchange, 413, "Settings request is too large.");
                    return;
                }
                try {
                    controller.configureWebSettings(parseForm(new String(body, StandardCharsets.UTF_8)));
                    sendJson(exchange, 200, "{\"saved\":true}");
                } catch (IllegalArgumentException e) {
                    sendText(exchange, 400, e.getMessage());
                }
            } else if ("POST".equals(method) && "/api/audio/live-monitor".equals(path)) {
                String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                if (contentType == null
                        || !"application/x-www-form-urlencoded".equalsIgnoreCase(contentType.split(";", 2)[0].trim())) {
                    sendText(exchange, 415, "Send form-encoded live monitor settings.");
                    return;
                }
                byte[] body = exchange.getRequestBody().readNBytes(4097);
                if (body.length > 4096) {
                    sendText(exchange, 413, "Request body is too large.");
                    return;
                }
                java.util.Map<String, String> form;
                try {
                    form = parseForm(new String(body, StandardCharsets.UTF_8));
                } catch (IllegalArgumentException e) {
                    sendText(exchange, 400, e.getMessage());
                    return;
                }
                if (form.size() != 1 || !form.containsKey("enabled")
                        || (!"true".equalsIgnoreCase(form.get("enabled"))
                        && !"false".equalsIgnoreCase(form.get("enabled")))) {
                    sendText(exchange, 400, "Provide one enabled field with a true or false value.");
                    return;
                }
                try {
                    controller.setLiveMonitorEnabled(Boolean.parseBoolean(form.get("enabled")));
                } catch (IllegalStateException e) {
                    sendText(exchange, 409, e.getMessage());
                    return;
                }
                sendJson(exchange, 200,
                        "{\"liveMonitorEnabled\":" + controller.isLiveMonitorEnabled() + "}");
            } else if ("GET".equals(method) && "/api/audio/live".equals(path)) {
                if (!liveStreamSlots.tryAcquire()) {
                    sendText(exchange, 503, "Too many live audio clients.");
                    return;
                }
                ExecutorService streams = streamExecutor;
                try {
                    if (streams == null) {
                        throw new RejectedExecutionException("Live audio service is stopping.");
                    }
                    streams.execute(() -> {
                        try {
                            streamLiveAudio(exchange);
                        } catch (IOException e) {
                            log.debug("Live audio client disconnected: {}", e.getMessage());
                        } finally {
                            exchange.close();
                            liveStreamSlots.release();
                        }
                    });
                    exchangeHandedOff = true;
                } catch (RejectedExecutionException e) {
                    liveStreamSlots.release();
                    sendText(exchange, 503, "Live audio service is unavailable.");
                }
                return;
            } else if ("POST".equals(method) && "/api/logs/clear".equals(path)) {
                WebLogBuffer.clear();
                sendJson(exchange, 200, "{\"cleared\":true}");
            } else if ("POST".equals(method) && "/api/audio/probe".equals(path)) {
                if (controller.runAudioProbe()) {
                    sendJson(exchange, 202, "{\"accepted\":true}");
                } else {
                    sendText(exchange, 409, "Stop the repeater before probing audio formats.");
                }
            } else if ("POST".equals(method) && "/api/audio/playback-settings".equals(path)) {
                controller.openHostPlaybackSettings();
                sendJson(exchange, 200, "{\"opened\":true}");
            } else if ("POST".equals(method) && "/api/audio/recording-settings".equals(path)) {
                controller.openHostRecordingSettings();
                sendJson(exchange, 200, "{\"opened\":true}");
            } else if ("POST".equals(method) && "/api/audio-devices".equals(path)) {
                String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                if (contentType == null
                        || !"application/x-www-form-urlencoded".equalsIgnoreCase(contentType.split(";", 2)[0].trim())) {
                    sendText(exchange, 415, "Send form-encoded audio device selections.");
                    return;
                }
                byte[] body = exchange.getRequestBody().readNBytes(4097);
                if (body.length > 4096) {
                    sendText(exchange, 413, "Request body is too large.");
                    return;
                }
                try {
                    var form = parseForm(new String(body, StandardCharsets.UTF_8));
                    if ((form.size() != 2 && form.size() != 3)
                            || !form.containsKey("input") || !form.containsKey("output")
                            || (form.size() == 3 && !form.containsKey("format"))) {
                        sendText(exchange, 400, "Provide input and output device names and an optional audio format.");
                        return;
                    }
                    if (form.containsKey("format")) {
                        controller.configureAudioDevices(form.get("input"), form.get("output"), form.get("format"));
                    } else {
                        controller.configureAudioDevices(form.get("input"), form.get("output"));
                    }
                    sendJson(exchange, 200, "{\"saved\":true}");
                } catch (IllegalStateException e) {
                    sendText(exchange, 409, e.getMessage());
                } catch (IllegalArgumentException e) {
                    sendText(exchange, 400, e.getMessage());
                }
            } else if ("POST".equals(method) && ("/api/start".equals(path) || "/api/stop".equals(path))) {
                String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                if (contentType == null
                        || !"application/json".equalsIgnoreCase(contentType.split(";", 2)[0].trim())) {
                    sendText(exchange, 415, "Send an application/json request body.");
                    return;
                }
                byte[] body = exchange.getRequestBody().readNBytes(1024);
                if (body.length == 1024) {
                    sendText(exchange, 413, "Request body is too large.");
                    return;
                }
                if (!"{}".equals(new String(body, StandardCharsets.UTF_8).trim())) {
                    sendText(exchange, 400, "Expected an empty JSON object.");
                    return;
                }
                if ("/api/start".equals(path)) {
                    boolean started = controller.start();
                    sendJson(exchange, started ? 202 : 409,
                            "{\"accepted\":" + started + ",\"state\":\"" + controller.getState() + "\"}");
                } else {
                    try {
                        controller.stopAsync();
                    } catch (IllegalStateException e) {
                        sendText(exchange, 409, e.getMessage());
                        return;
                    }
                    sendJson(exchange, 200, "{\"state\":\"" + controller.getState() + "\"}");
                }
            } else {
                sendText(exchange, 404, "Not found.");
            }
        } catch (IllegalStateException e) {
            sendText(exchange, 500, e.getMessage());
        } catch (Exception e) {
            log.warn("Web control request failed: {}", e.getMessage());
            sendText(exchange, 500, "Request failed.");
        } finally {
            if (!exchangeHandedOff) {
                exchange.close();
            }
        }
    }

    private void streamLiveAudio(HttpExchange exchange) throws IOException {
        if (!controller.isActive()) {
            sendText(exchange, 409, "Start the repeater before listening to live audio.");
            return;
        }
        if (!controller.isLiveMonitorEnabled()) {
            sendText(exchange, 409, "Enable live monitoring before listening to live audio.");
            return;
        }

        try (LiveAudioBroadcaster.Subscription subscription =
                     LiveAudioBroadcaster.getInstance().subscribe()) {
            exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.sendResponseHeaders(200, 0);

            try (OutputStream output = exchange.getResponseBody()) {
                output.write(LiveAudioBroadcaster.STREAM_HEADER);
                output.flush();
                while (controller.isActive() && controller.isLiveMonitorEnabled()) {
                    LiveAudioBroadcaster.AudioPacket packet = subscription.poll(500, TimeUnit.MILLISECONDS);
                    if (packet == null) {
                        continue;
                    }
                    writeLittleEndianInt(output, packet.sampleRate());
                    writeLittleEndianInt(output, packet.channels());
                    writeLittleEndianInt(output, packet.pcm16().length);
                    output.write(packet.pcm16());
                    output.flush();
                }
            }
        } catch (SocketException e) {
            if (controller.isActive() && controller.isLiveMonitorEnabled()) {
                log.debug("Live audio client disconnected: {}", e.getMessage());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            log.warn("Failed to stream live audio to the browser client.", e);
        }
    }

    private void writeLittleEndianInt(OutputStream output, int value) throws IOException {
        output.write(value & 0xff);
        output.write((value >>> 8) & 0xff);
        output.write((value >>> 16) & 0xff);
        output.write((value >>> 24) & 0xff);
    }

    private boolean validRequestOrigin(HttpExchange exchange) {
        String hostHeader = exchange.getRequestHeaders().getFirst("Host");
        if (hostHeader == null) {
            return false;
        }
        URI hostUri;
        try {
            hostUri = URI.create("http://" + hostHeader);
        } catch (IllegalArgumentException e) {
            return false;
        }
        String requestHost = hostUri.getHost();
        int requestPort = hostUri.getPort() < 0 ? 80 : hostUri.getPort();
        if (requestHost == null || requestPort != exchange.getLocalAddress().getPort() || !allowedHost(requestHost)) {
            return false;
        }

        String origin = exchange.getRequestHeaders().getFirst("Origin");
        if (origin == null) {
            return true;
        }
        try {
            URI originUri = URI.create(origin);
            int originPort = originUri.getPort() < 0 ? 80 : originUri.getPort();
            return "http".equalsIgnoreCase(originUri.getScheme())
                    && originUri.getHost() != null
                    && sameHost(originUri.getHost(), requestHost)
                    && originPort == requestPort;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private boolean allowedHost(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        if (bindAddress.isLoopbackAddress()) {
            if ("localhost".equals(normalized)) {
                return true;
            }
            InetAddress requestedAddress = parseNumericAddress(host);
            return requestedAddress != null && requestedAddress.isLoopbackAddress();
        }
        if (bindAddress.isAnyLocalAddress() && "localhost".equals(normalized)) {
            return true;
        }
        InetAddress requestedAddress = parseNumericAddress(host);
        if (requestedAddress == null) {
            return false;
        }
        if (!bindAddress.isAnyLocalAddress()) {
            return bindAddress.equals(requestedAddress);
        }
        try {
            var interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                var addresses = interfaces.nextElement().getInetAddresses();
                while (addresses.hasMoreElements()) {
                    if (addresses.nextElement().equals(requestedAddress)) {
                        return true;
                    }
                }
            }
        } catch (IOException e) {
            return false;
        }
        return false;
    }

    private boolean sameHost(String first, String second) {
        if (first.equalsIgnoreCase(second)) {
            return true;
        }
        InetAddress firstAddress = parseNumericAddress(first);
        InetAddress secondAddress = parseNumericAddress(second);
        return firstAddress != null && firstAddress.equals(secondAddress);
    }

    private InetAddress parseNumericAddress(String host) {
        String literal = host;
        if (literal.startsWith("[") || literal.endsWith("]")) {
            if (!literal.startsWith("[") || !literal.endsWith("]")) {
                return null;
            }
            literal = literal.substring(1, literal.length() - 1);
        }
        try {
            if (literal.indexOf(':') >= 0) {
                if (!literal.matches("[0-9a-fA-F:.]+")) {
                    return null;
                }
                return InetAddress.getByName(literal);
            }
            String[] octets = literal.split("\\.", -1);
            if (octets.length != 4) {
                return null;
            }
            byte[] address = new byte[4];
            for (int i = 0; i < octets.length; i++) {
                if (!octets[i].matches("[0-9]{1,3}")) {
                    return null;
                }
                int value = Integer.parseInt(octets[i]);
                if (value > 255) {
                    return null;
                }
                address[i] = (byte) value;
            }
            return InetAddress.getByAddress(address);
        } catch (IOException | NumberFormatException e) {
            return null;
        }
    }

    private boolean authorized(HttpExchange exchange) {
        InetSocketAddress remote = exchange.getRemoteAddress();
        if (remote != null && remote.getAddress() != null && remote.getAddress().isLoopbackAddress()) {
            return true;
        }

        String token = Settings.WEB_AUTH_TOKEN;
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        if (token == null || token.isBlank() || authorization == null
                || !authorization.startsWith("Bearer ")) {
            return false;
        }
        return MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8),
                authorization.substring("Bearer ".length()).getBytes(StandardCharsets.UTF_8));
    }

    private String statusJson() {
        State state = controller.getState();
        String error = controller.getLastError();
        return "{\"state\":\"" + state + "\",\"active\":" + controller.isActive()
                + ",\"liveMonitorEnabled\":" + controller.isLiveMonitorEnabled()
                + ",\"hostMonitorVolume\":" + controller.getHostMonitorVolume()
                + ",\"repeaterEnabled\":" + controller.isRepeaterEnabled()
                + ",\"recordingEnabled\":" + controller.isRecordingEnabled()
                + ",\"recording\":" + controller.isRecording()
                + ",\"listening\":" + controller.isListening()
                + ",\"audioBackend\":\"host-java-sound\",\"browserAudioAvailable\":true,\"error\":"
                + (error == null ? "null" : "\"" + jsonEscape(error) + "\"") + "}";
    }

    private String devicesJson() {
        List<AudioDeviceManager.AudioDevice> inputs = AudioDeviceManager.getInputDevices();
        List<AudioDeviceManager.AudioDevice> outputs = AudioDeviceManager.getOutputDevices();
        return "{\"inputDevices\":" + devicesToJson(inputs)
                + ",\"outputDevices\":" + devicesToJson(outputs)
                + ",\"selectedInputDevice\":" + nullableJson(Settings.SELECTED_INPUT_DEVICE)
                + ",\"selectedOutputDevice\":" + nullableJson(Settings.SELECTED_OUTPUT_DEVICE)
                + ",\"selectedAudioFormat\":" + nullableJson(Settings.SELECTED_AUDIO_FORMAT)
                + ",\"audioBackend\":\"host-java-sound\",\"browserAudioAvailable\":true}";
    }

    private String audioFormatsJson(String inputDeviceName, String outputDeviceName) {
        List<String> formats = controller.getSupportedAudioFormats(inputDeviceName, outputDeviceName);
        StringBuilder json = new StringBuilder("{\"audioFormats\":[");
        for (int i = 0; i < formats.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append('"').append(jsonEscape(formats.get(i))).append('"');
        }
        return json.append("]}").toString();
    }

    private String settingsJson() {
        return "{\"spyMode\":" + Settings.SPY_MODE
                + ",\"markerMode\":" + Settings.MARKER_MODE
                + ",\"keepRecordings\":" + Settings.KEEP_RECORDINGS
                + ",\"printSettings\":" + Settings.PRINT_SETTINGS
                + ",\"openOSRecordingSettings\":" + Settings.OPEN_OS_RECORDING_SETTINGS
                + ",\"easterEgg\":" + Settings.EASTER_EGG
                + ",\"darkMode\":" + Settings.DARK_MODE
                + ",\"soundDetectionSensitivity\":" + Settings.SOUND_DETECTION_SENSITIVITY
                + ",\"silenceThreshold\":" + Settings.SILENCE_THRESHOLD
                + ",\"silenceDurationMs\":" + Settings.SILENCE_DURATION_MS
                + ",\"maxRecordingTimeMs\":" + Settings.MAX_RECORDING_TIME_MS
                + ",\"markerTime\":" + Settings.MARKER_TIME
                + ",\"playMarker\":" + Settings.PLAY_MARKER
                + ",\"customMarker\":" + (Settings.CUSTOM_MARKER_FILE != null)
                + ",\"recordingDestination\":\"" + (Settings.SAVE_RECORDINGS_TO_DESKTOP ? "Desktop"
                    : Settings.SAVE_RECORDINGS_TO_CUSTOM_DIR ? "Custom folder" : "Not set") + "\""
                + ",\"defaults\":{\"printSettings\":" + Settings.DEFAULT_PRINT_SETTINGS
                + ",\"darkMode\":" + Settings.DEFAULT_DARK_MODE
                + ",\"easterEgg\":" + Settings.DEFAULT_EASTER_EGG
                + ",\"openOSRecordingSettings\":" + Settings.DEFAULT_OPEN_OS_RECORDING_SETTINGS
                + ",\"soundDetectionSensitivity\":" + Settings.DEFAULT_SOUND_DETECTION_SENSITIVITY
                + ",\"silenceThreshold\":" + Settings.DEFAULT_SILENCE_THRESHOLD
                + ",\"silenceDurationMs\":" + Settings.DEFAULT_SILENCE_DURATION_MS
                + ",\"maxRecordingTimeMs\":" + Settings.DEFAULT_MAX_RECORDING_TIME_MS
                + ",\"markerTime\":" + Settings.DEFAULT_MARKER_TIME
                + ",\"playMarker\":" + Settings.DEFAULT_PLAY_MARKER + "}}";
    }

    private String logsJson() {
        List<String> entries = WebLogBuffer.snapshot();
        StringBuilder json = new StringBuilder("{\"entries\":[");
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append('"').append(jsonEscape(entries.get(i))).append('"');
        }
        return json.append("]}").toString();
    }

    private String nullableJson(String value) {
        return value == null ? "null" : "\"" + jsonEscape(value) + "\"";
    }

    private java.util.Map<String, String> parseForm(String body) {
        java.util.Map<String, String> values = new java.util.HashMap<>();
        if (body.isEmpty()) {
            return values;
        }
        for (String pair : body.split("&", -1)) {
            String[] parts = pair.split("=", 2);
            String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
            String value = parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
            if (values.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException("Duplicate form field: " + key);
            }
        }
        return values;
    }

    private String devicesToJson(List<AudioDeviceManager.AudioDevice> devices) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < devices.size(); i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append('"').append(jsonEscape(devices.get(i).getName())).append('"');
        }
        return json.append(']').toString();
    }

    private String jsonEscape(String value) {
        StringBuilder escaped = new StringBuilder();
        for (char character : value.toCharArray()) {
            switch (character) {
                case '\\' -> escaped.append("\\\\");
                case '"' -> escaped.append("\\\"");
                case '\b' -> escaped.append("\\b");
                case '\f' -> escaped.append("\\f");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (character < 0x20) {
                        escaped.append(String.format("\\u%04x", (int) character));
                    } else {
                        escaped.append(character);
                    }
                }
            }
        }
        return escaped.toString();
    }

    private void sendJson(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        send(exchange, status, body.getBytes(StandardCharsets.UTF_8));
    }

    private void sendText(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        send(exchange, status, body.getBytes(StandardCharsets.UTF_8));
    }

    private void send(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(body);
        }
    }

    @Override
    public synchronized void close() {
        if (server != null) {
            server.stop(0);
            server = null;
            WebLogBuffer.detach();
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        if (streamExecutor != null) {
            streamExecutor.shutdownNow();
            streamExecutor = null;
        }
    }
}
