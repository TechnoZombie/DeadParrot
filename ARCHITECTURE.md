# DeadParrot Architecture

## 1. Purpose

DeadParrot is a Java 25 desktop, console, and browser-controlled ham-radio audio repeater. It:

- listens to a Java Sound input device;
- detects signal activity;
- captures transmissions as WAV recordings;
- optionally replays recordings;
- supports recording-only spy mode and periodic marker mode;
- can monitor live audio on the host and/or in a browser;
- exposes the host's Java Sound devices and repeater controls over a local HTTP server.

The repository is a single Maven module. It has no application framework and no external database or message broker. Shared static settings, Java Sound lines, controller state, and a singleton browser-audio publisher form the runtime architecture.

## 2. System Overview

```mermaid
flowchart LR
    subgraph Presentation
        GUI["Swing / FlatLaf GUI<br/>DeadParrotGUI"]
        BROWSER["Browser UI<br/>HTML, CSS, JavaScript"]
    end

    subgraph Application
        MAIN["Main"]
        CONTROLLER["RepeaterController"]
        PROCESSOR["Processor"]
        SETTINGS["Settings and persistence"]
    end

    subgraph Audio
        LISTENER["Listener"]
        RECORDER["AudioRecorder"]
        PLAYER["AudioPlayer"]
        MARKER["AudioMarker"]
        MONITOR["MonitorAudio"]
        BROADCASTER["LiveAudioBroadcaster"]
    end

    subgraph Host
        INPUT["Java Sound input"]
        OUTPUT["Java Sound output"]
        WAV["WAV recordings"]
        OS["Windows/Linux audio settings"]
    end

    GUI --> CONTROLLER
    BROWSER -->|"HTTP API / live stream"| HTTP
    HTTP["WebControlServer"] --> CONTROLLER
    MAIN --> CONTROLLER
    MAIN --> HTTP
    MAIN --> GUI
    CONTROLLER --> PROCESSOR
    PROCESSOR --> LISTENER
    PROCESSOR --> RECORDER
    PROCESSOR --> PLAYER
    PROCESSOR --> MARKER
    LISTENER --> RECORDER
    RECORDER --> PLAYER
    RECORDER --> MONITOR
    RECORDER --> BROADCASTER
    LISTENER -->|"TargetDataLine"| INPUT
    RECORDER -->|"TargetDataLine"| INPUT
    PLAYER -->|"SourceDataLine"| OUTPUT
    RECORDER --> WAV
    CONTROLLER --> SETTINGS
    SETTINGS --> DISK["deadparrot.settings"]
```

The GUI and browser are presentation clients. Both delegate behavior to `RepeaterController`; they do not own or directly run Java Sound components.

## 3. Executable Entry Points

The Maven Shade plugin packages the application as an executable JAR and uses `tz.deadparrot.Main` as `Main-Class`.

### Startup sequence

1. `Main.main(String[])` loads `deadparrot.settings`.
2. Command-line options determine the operating mode.
3. Audio formats are probed and an unavailable saved format is normalized.
4. `RepeaterController` is created.
5. `WebControlServer` is created and starts on the configured loopback or remote address.
6. A shutdown hook stops the controller and, in GUI mode, closes the web server.

### Operating modes

| Mode | Option | GUI | Repeater on startup | Web server |
|---|---|---:|---:|---:|
| GUI | no option or `--gui` | Yes | No, until START | Yes |
| Headless | `--no-gui` | No | Yes | Yes |
| Web service | `--service` | No | No, until browser START | Yes |

`USE_GUI` in `Settings` controls the default GUI behavior. `--gui`, `--no-gui`, and `--service` override startup selection.

Unknown options and `--help` stop startup with an informational or error log. GUI startup runs format/device preparation in a `SwingWorker` and displays a startup window.

## 4. Logical Component Map

### Application orchestration

| Component | Responsibility |
|---|---|
| `Main` | Loads settings, parses options, starts startup windows or headless processing, and registers shutdown behavior |
| `RepeaterController` | Shared lifecycle, state, monitoring, device configuration, and host OS-tool operations |
| `Processor` | Builds and manages recording, listener, and marker components and applies mode-specific behavior |
| `Settings` | Runtime defaults and mutable application configuration |
| `SettingsPersistence` | Reads and writes `deadparrot.settings` |
| `utils/State` | Controller lifecycle states: `STOPPED`, `STARTING`, `RUNNING`, `STOPPING`, `FAILED` |

`RepeaterController` is the central API boundary for the GUI and web server. It owns no Java Sound capture line itself, but creates a `Processor` and coordinates its lifecycle.

### Capture and playback

| Component | Responsibility |
|---|---|
| `Listener` | Opens the input `TargetDataLine`, samples it, detects sound, and invokes the recorder |
| `AudioRecorder` | Records signal segments to WAV, performs silence/max-duration detection, splits segments by capture mode, and queues replay |
| `AudioPlayer` | Opens playback lines, applies host monitor volume, plays recordings/ping/marker, and streams live host monitoring |
| `AudioMarker` | Runs the periodic marker thread |
| `CaptureMode` | Recording state: `OFF`, `NORMAL`, or `SPY` |
| `CaptureState` | Immutable atomic wrapper used to change recording state independently of the rest of the processor |
| `MonitorAudio` | Calculates meter level and scales host-monitor PCM samples |
| `LiveAudioBroadcaster` | Converts detected audio to PCM16, preserving mono and stereo layouts, and fan-outs it to browser subscriptions |

### Java Sound and resources

| Component | Responsibility |
|---|---|
| `AudioDeviceManager` | Enumerates Java Sound input/output mixers and compatible formats |
| `AudioFormatProbe` | Opens and validates common and device-specific formats |
| `AudioResourcesPreloader` | Copies bundled WAV resources to temporary files |
| `WaveWriterUtil` | Writes and updates WAV PCM headers |
| `FileUtils` | Creates and resolves recording destinations |
| `SystemUtils` | Detects OS paths and screen properties |
| `SoundSettingsOpener` | Opens Windows/Linux recording or playback settings |
| `Constants` | Log messages and fixed paths |
| `GUILabels` | Swing labels and tooltip text |

### Presentation

| Component | Responsibility |
|---|---|
| `DeadParrotGUI` | Swing control, status, logs, devices, options, and theme UI |
| `WebControlServer` | Embedded JDK `HttpServer`, static assets, authenticated API, live stream, and security checks |
| `WebLogBuffer` | Bounded in-memory buffer receiving Logback events |
| `src/main/resources/web/index.html` | Browser control layout |
| `src/main/resources/web/app.js` | Browser state, API calls, Web Audio playback, remote volume, and polling |
| `src/main/resources/web/app.css` | Light/dark responsive browser styling |

## 5. Controller Lifecycle

```mermaid
stateDiagram-v2
    [*] --> STOPPED
    STOPPED --> STARTING: start() / monitor enabled
    STARTING --> RUNNING: Processor initialized
    STARTING --> FAILED: initialization exception
    RUNNING --> STOPPING: stop / shutdown
    RUNNING --> RUNNING: start selected mode
    RUNNING --> RUNNING: enable/disable monitoring
    STOPPING --> STOPPED: shutdown completes
    STOPPING --> FAILED: shutdown exception
    FAILED --> STOPPED: stop()
```

### Repeater enable/disable

The controller separates `repeaterEnabled` from `LIVE_MONITOR_ENABLED`:

- `start()` creates the processor and starts the selected repeater mode.
- `stopAsync()` disables the repeater mode while keeping monitoring active.
- `stop()` shuts down the processor and disables both repeater and monitoring.
- If a processor is already running, `start()` calls `Processor.startMode()` again and sets `repeaterEnabled`.

The selected mode is not shared with a new processor until `Processor.startMode()` runs. The controller can start monitoring by itself using `init(false)`.

### Monitoring independently of repeater mode

`setLiveMonitorEnabled(true)` can create a processor with no repeater mode. `setLiveMonitorEnabled(false)`:

- stops monitoring only if repeater mode remains enabled;
- shuts down the processor if neither monitoring nor repeater mode is enabled;
- is rejected during controller `STARTING` or `STOPPING` transitions.

This is the key behavior that allows audio monitoring while START/STOP is independent.

## 6. Processor and Capture Modes

`Processor` is the assembly point for Java Sound components.

In `init(startRepeater)`:

- OS paths are detected.
- `startRepeater=true` calls `startMode()`.
- monitoring may initialize capture components without enabling recording.
- bundled marker resources are preloaded.

`startMode()` chooses behavior:

```mermaid
flowchart TD
    START["startMode()"]
    SPY["SPY_MODE?"]
    MARKER["MARKER_MODE?"]
    NORMAL["NORMAL capture"]

    START --> SPY
    SPY -->|"yes"| FORCE_KEEP["KEEP_RECORDINGS=true<br/>MARKER_MODE=false"]
    FORCE_KEEP --> INIT["Initialize listener/recorder"]
    INIT --> CAPTURE_SPY["CaptureMode.SPY"]
    SPY -->|"no"| MARKER
    MARKER -->|"yes"| MARKER_THREAD["Run AudioMarker"]
    MARKER -->|"no"| NORMAL
    NORMAL --> INIT
    INIT --> CAPTURE_NORMAL["CaptureMode.NORMAL"]
```

- Spy mode forces keep-recordings and disables marker mode.
- Marker mode starts a periodic marker thread and does not initialize listener/recorder components unless monitoring is separately enabled.
- Standard mode initializes listener/recorder components and sets `CaptureMode.NORMAL`.
- `stopMode()` sets capture mode to `OFF`, so recording activity stops while monitoring can continue.

## 7. Audio Data Flow

```mermaid
sequenceDiagram
    participant MIC as Java Sound input
    participant L as Listener
    participant R as AudioRecorder
    participant M as MonitorAudio
    participant H as Host output
    participant B as LiveAudioBroadcaster
    participant W as Browser

    MIC->>L: PCM samples
    L->>L: sample threshold detection
    L->>R: start recording
    loop transmission
        MIC->>R: PCM buffer
        R->>M: RMS level
        opt live monitor enabled
            R->>H: scaled PCM
            R->>B: PCM buffer
            B->>W: mono/stereo PCM16 stream
        end
    end
    R->>R: silence or maximum duration
    R->>R: close/update WAV
    opt normal mode
        R->>H: leading ping
        R->>H: replay WAV
    end
```

### Listener detection

`Listener` opens a `TargetDataLine` with the selected format and mixer. It reads 4096-byte buffers and detects a 16-bit or 8-bit sample above `SOUND_DETECTION_SENSITIVITY`.

Before recording begins, every read updates the monitor RMS level only when monitoring is enabled.

When sound is detected:

1. The listener stops and closes its line.
2. `AudioRecorder.record()` opens/restarts its recording line.
3. A 100 ms polling loop waits for silence or the maximum recording timeout.

### Recording segmentation

`AudioRecorder.recordWithMonitoring()` reads recording samples and maintains a `RecordingSegment` per capture state.

- A segment changes to a new file when capture mode changes from `NORMAL` to `SPY`, `SPY` to `NORMAL`, or to `OFF`.
- `NORMAL` segments are enqueued for replay.
- `SPY` segments are kept and not replayed.
- Temporary `NORMAL` segments are deleted after playback unless `KEEP_RECORDINGS=true`.
- `KEEP_RECORDINGS=true` creates timestamped WAV files in the configured destination.
- Spy mode always sets keep-recordings behavior.
- The WAV header begins with placeholders and is finalized after capture.

Recording ends after:

- `SILENCE_DURATION_MS` of continuous calculated audio below `SILENCE_THRESHOLD`; or
- `MAX_RECORDING_TIME_MS`.

### Playback

`AudioPlayer` uses `SourceDataLine` and the selected output mixer.

For normal recordings:

1. The leading ping WAV is played.
2. The captured WAV is replayed.
3. Temporary recordings are deleted after replay.

Host live monitoring writes incoming PCM directly to a persistent monitor `SourceDataLine`. Browser live monitoring does not use this host line and is supplied independently.

## 8. Live Monitoring and Audio Streaming

Host live monitoring and remote browser listening are separate controls:

- Host volume is stored in `MonitorAudio` and shared by the desktop and browser UI for the host stream.
- Remote volume belongs to browser page state and is applied in the Web Audio gain node.
- The input meter is calculated before either volume control.
- Meter values represent a normalized RMS approximation in the range -60 to 0 dBFS, not a calibrated hardware VU meter.

Browser audio uses `LiveAudioBroadcaster`:

1. `AudioRecorder` publishes each live buffer.
2. The broadcaster converts one-channel and two-channel input to little-endian PCM16; stereo channels are preserved as interleaved left/right samples. Inputs with more than two channels are averaged into mono.
3. Each subscriber receives at most 12 queued packets.
4. An overflow replaces the oldest queued packet.
5. `/api/audio/live` sends an 8-byte `DPAUD002` header. Each packet contains 32-bit sample rate, channel count, and payload length fields, followed by interleaved little-endian PCM16 bytes. Channel count is `1` for mono or `2` for stereo.

The browser decodes the stream with `Fetch`, `ReadableStream`, `AudioContext`, and a resampling script processor. Remote playback stops independently of host monitoring.

## 9. Settings and Persistence

Configuration is persisted in `deadparrot.settings` in the process working directory.

```properties
spyMode=false
markerMode=false
keepRecordings=true
printSettings=true
darkMode=true
openOSRecordingSettings=false
saveToDesktop=true
saveToCustomDir=false
easterEgg=false
webBindAddress=127.0.0.1
webPort=8765
selectedInputDevice=
selectedOutputDevice=
selectedAudioFormat=
```

`SettingsPersistence.loadSettings()` replaces missing values with defaults. `saveSettings()` rewrites the properties file.

Important distinctions:

- `LIVE_MONITOR_ENABLED` is volatile runtime state and resets to off on process restart.
- Host monitor volume is process-local.
- Browser remote volume is page-local.
- Audio device and format changes are saved, but repeater operation must stop first.
- Recording destinations are implemented by `FileUtils`; custom-directory persistence is not currently a field in `SettingsPersistence`.

Fixed values such as sample format, detection sensitivity, silence threshold/duration, maximum recording duration, and marker interval live in `Settings`.

## 10. Web Control Architecture

`WebControlServer` uses the JDK HTTP server. It owns one context for `/` and serves static resources plus API routes from `handle(HttpExchange)`.

Static resources:

- `GET /`
- `GET /app.css`
- `GET /app.js`
- `GET /img/DeadParrotSmall.png`

API groups include:

| Area | Routes |
|---|---|
| Repeater | `GET /api/status`, `POST /api/start`, `POST /api/stop` |
| Live monitor | `GET /api/audio/monitor-level`, `POST /api/audio/live-monitor`, `POST /api/audio/monitor-volume`, `GET /api/audio/live` |
| Settings | `GET /api/settings`, `POST /api/settings` |
| Devices/formats | `GET /api/devices`, `GET /api/audio-formats`, `POST /api/audio-devices`, `POST /api/audio/probe` |
| Host tools | `POST /api/audio/playback-settings`, `POST /api/audio/recording-settings` |
| Logs | `GET /api/logs`, `POST /api/logs/clear` |

Form endpoints use `application/x-www-form-urlencoded`; start/stop uses a JSON `{}` body. Error status codes include `400`, `401`, `409`, `413`, `415`, `421`, and `500`.

The web server has a fixed four-thread executor. The live stream is a chunked HTTP response rather than WebSocket or Server-Sent Events.

### Security model

- Loopback bindings permit requests without a bearer token.
- Remote bindings are refused unless `DEADPARROT_WEB_TOKEN` is set.
- Remote API requests require `Authorization: Bearer <token>`.
- The token comparison uses `MessageDigest.isEqual`.
- Host/origin validation checks the `Host` and optional `Origin` headers against the configured bind address and port.
- Static and API responses include `Cache-Control` or `X-Content-Type-Options` where applicable.
- The HTML content-security-policy allows only same-origin scripts, styles, and connections.
- The server uses plain HTTP with no TLS. Remote use should be limited to trusted networks or a secure tunnel.

Loopback authorization is based on the remote socket address, while origin checks are still applied to every request.

## 11. GUI Architecture

`DeadParrotGUI` extends `JFrame` and creates a FlatLaf-themed desktop panel. It receives a `RepeaterController` and:

- starts/stops repeater state;
- toggles monitoring;
- refreshes status, recording/listener indicators, and the input meter;
- loads Java Sound devices and compatible formats;
- saves boolean settings;
- embeds a Logback appender that writes timestamped events to the Swing console;
- opens playback/recording settings and recording destinations;
- supports desktop light/dark themes.

The GUI is not a Spring or MVC framework. UI event handlers call controller methods synchronously or schedule refresh timers, while background Swing workers and Java Sound threads perform blocking work.

## 12. Threading and Concurrency

| Thread/executor | Owner | Purpose |
|---|---|---|
| EDT/Swing | GUI | UI events and updates |
| `DeadParrot-Processor` | `RepeaterController` | Asynchronous processor initialization |
| `DeadParrot-Processor-Shutdown` | `RepeaterController` | Asynchronous processor shutdown |
| `DeadParrot-AudioRecorder` | `AudioRecorder` | Continuous recording reads |
| `DeadParrot-AudioPlayer` | `AudioPlayer` | Recording, ping, marker, and playback file reads |
| `DeadParrot-ReplayQueue` | `AudioRecorder` | Sequential replay queue |
| `DeadParrot-Marker` | `AudioMarker` | Periodic marker playback |
| `DeadParrot-WebControl` | `WebControlServer` | HTTP API requests |
| `DeadParrot-AudioProbe` | `RepeaterController` | One-shot format probing |

Synchronization is primarily:

- `synchronized` methods on `RepeaterController` and `Processor`;
- atomic capture state and shutdown flags;
- volatile runtime flags;
- `ConcurrentHashMap` sets and copy-on-write subscriber sets;
- bounded blocking queues for browser audio;
- `SourceDataLine`/`TargetDataLine` ownership within the audio components.

Startup and shutdown operations run off EDT/web-request threads where initialization or blocking is possible. `Listener.shutdown()` and `AudioRecorder.shutdown()` join their worker threads with bounded waits.

## 13. File and Resource Layout

```text
src/main/java/tz/deadparrot/
    Main.java
    RepeaterController.java
    Processor.java
    DeadParrotGUI.java
    WebControlServer.java
    Listener.java
    AudioRecorder.java
    AudioPlayer.java
    AudioMarker.java
    MonitorAudio.java
    LiveAudioBroadcaster.java
    Settings.java
    CaptureMode.java
    CaptureState.java
    utils/
        AudioDeviceManager.java
        AudioFormatProbe.java
        FileUtils.java
        SettingsPersistence.java
        ...

src/main/resources/
    Marker.wav
    leadingPing.wav
    img/
    web/
        index.html
        app.css
        app.js

src/test/java/tz/deadparrot/
src/test/web/
deadparrot.settings
pom.xml
```

The Shade JAR includes all resources and runtime dependencies. Temporary resources are extracted by `AudioResourcesPreloader`; recording WAV files are written through `FileUtils` destinations.

## 14. Build, Packaging, and Runtime

The Maven build uses:

- Java 25 release target;
- JUnit Jupiter 5.11.4 for Java tests;
- Lombok 1.18.48;
- SLF4J 2.0.16;
- Logback Core 1.5.35 and Classic 1.6.6;
- FlatLaf 3.5.4;
- Maven Compiler Plugin 3.14.1;
- Maven Shade Plugin 3.5.0.

The package lifecycle produces:

- `target/deadparrot-2.0.0-SNAPSHOT.jar`;
- `target/deadparrot-2.0.0-SNAPSHOT-shaded.jar`;
- an executable JAR whose manifest points to `tz.deadparrot.Main`.

The browser test suite is Node.js-only and is not run by Maven.

## 15. Testing Architecture

Java tests use JUnit and fake/injectable processor, player, and recorder dependencies to avoid real audio hardware:

| Test suite | Coverage area |
|---|---|
| `RepeaterControllerMonitoringTest` | Monitoring/repeater independence and controller transitions |
| `AudioRecorderMonitoringTest` | Segment capture, monitoring, replay, spy/normal behavior |
| `MonitorAudioTest` | PCM scaling, unsigned/multibyte handling, meter state, volume validation |
| `WebMonitoringTest` | Live browser-stream lifecycle while repeater state changes |

The JavaScript test loads `app.js` in a VM and mocks `fetch`, DOM elements, `AudioContext`, and stream readers. It verifies host/remote volume independence and stream failure behavior.

Tests exercise asynchronous state transitions through waits and timeouts. Real hardware behavior remains integration-dependent.

## 16. Data and State Boundaries

There is no database or persistent domain model. Persistent state is:

- `deadparrot.settings`;
- WAV recordings;
- temporary extracted WAV resources.

Runtime state is spread across:

- `Settings` static fields;
- `RepeaterController` fields;
- `Processor` atomic capture state;
- audio component fields;
- `MonitorAudio` static level/volume;
- `LiveAudioBroadcaster` singleton subscriptions;
- `WebLogBuffer` singleton log queue.

Static settings are simple and fast but create process-wide coupling. Components should preserve the existing `Settings` boundary unless a future refactor introduces configuration objects.

## 17. Operational Constraints and Known Tradeoffs

- Java 25 is required by the Maven release setting and runtime API usage.
- Java Sound behavior depends on host mixer, format, endian, channel count, and sample-width support.
- The web server has no TLS and should not be exposed directly to untrusted networks.
- Remote binding requires an environment-supplied bearer token.
- Audio configuration changes require stopping the repeater.
- Browser streaming quality depends on network timing and packet overflow behavior.
- Live browser audio preserves mono and stereo layouts; inputs with more than two channels are converted to mono.
- The HTTP server is in-process and cannot be horizontally scaled.
- `deadparrot.settings` is process-working-directory-relative.
- Marker and repeater components are not Spring-managed, so lifecycle behavior is explicit and thread-oriented.

## 18. Extension Guidelines

When changing the project:

1. Route GUI and web behavior through `RepeaterController`.
2. Add controller behavior rather than controlling `Processor` directly from presentation code.
3. Preserve the distinction between repeater enabled state and live-monitor state.
4. Keep CaptureMode transitions atomic and documented.
5. Add new persisted settings through `Settings`, `SettingsPersistence`, and the web/GUI surfaces together.
6. Validate input/output mixers and formats before opening Java Sound lines.
7. Shut down worker threads and close lines in `Processor.shutdown()`/component shutdown paths.
8. Keep browser and host volume behavior independent.
9. Add focused Java tests for lifecycle/PCM behavior and Node tests for browser behavior.
