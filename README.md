# ![Diagram](https://github.com/TechnoZombie/DeadParrot/blob/main/img/DeadParrotSmall.png?raw=true) DeadParrot

**DeadParrot** is a Java 25 audio repeater for amateur radio enthusiasts. It monitors a host audio input, detects speech or other audio, records a transmission until silence or a maximum duration is reached, and plays the recording back through a selected audio output.

The project has four ways to operate:

- **GUI:** a Swing/FlatLaf desktop application
- **Console:** a headless, command-line repeater
- **Web app:** a browser control panel that manages the host Java Sound repeater
- **Android app:** a native Android companion app that mirrors the web controls, streams live audio, and keeps monitoring active in the background.

For component responsibilities, runtime flows, state machines, and security boundaries, see [ARCHITECTURE.md](ARCHITECTURE.md).

The GUI, console, web app, and Android app all control the same repeater controller and audio components. Live monitoring can play detected audio through the host output and stream it to a connected browser or Android device, with or without recording.

**Version:** 2.0.0-SNAPSHOT | **Status:** Active Development

## Screenshots

<div style="text-align:center">
  <img src="images/dp01.png" width="30%" alt="DeadParrot repeater screenshot 1">
  <img src="images/dp02.png" width="30%" alt="DeadParrot repeater screenshot 2">
  <img src="images/dp03.png" width="30%" alt="DeadParrot repeater screenshot 3">
</div>

## Operating Modes

### Swing GUI

Launch the packaged JAR without an option to open the Swing interface when `USE_GUI` is enabled in the settings:

```bash
java -jar target/deadparrot-2.0.0-SNAPSHOT.jar
```

To force the desktop GUI:

```bash
java -jar target/deadparrot-2.0.0-SNAPSHOT.jar --gui
```

The GUI provides start/stop controls, operating modes, recording storage options, Java Sound device selection, audio tools, live status, logs, and dark/light themes.

### Console-only mode

Use `--no-gui` to run without the Swing interface. The repeater starts immediately and continues until the process receives a shutdown signal:

```bash
java -jar target/deadparrot-2.0.0-SNAPSHOT.jar --no-gui
```

This mode is useful for servers, terminals, Raspberry Pi setups, and service scripts. The web control server is still started, so the repeater can also be controlled through the browser.

### Web app mode

Use `--service` to start the HTTP control page without starting audio automatically:

```bash
java -jar target/deadparrot-2.0.0-SNAPSHOT.jar --service
```

Open:

```text
http://127.0.0.1:8765/
```

The page is idle until **START** or **MONITOR** is pressed. **STOP** stops the selected repeater mode; **MONITOR** separately starts or stops monitoring. Press `Ctrl+C` to shut down the service.

### Android app

The native Android companion provides the same repeater controls as the web panel on a phone:

- Start or stop the repeater and monitor live status.
- Switch between host and remote audio and adjust remote volume.
- View the input level, operation mode, settings, audio devices, and console output.
- Upload a PCM WAV marker or restore the bundled marker.
- Keep monitoring active when the app is in the background or the screen is locked.

#### Build the APK

The Android app uses JDK 17 or later (JDK 21 recommended) and Android SDK platform 36.

1. Install Android Studio or the Android SDK command-line tools and set `ANDROID_HOME` to the SDK directory.
2. From the repository root, set `sdk.dir` in `local.properties` only if `ANDROID_HOME` is not configured:

```properties
sdk.dir=C:\\Users\\YourName\\AppData\\Local\\Android\\Sdk
```

3. Build the debug APK:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

The APK is written to `app\build\outputs\apk\debug\app-debug.apk`.

##### Run the build from IntelliJ IDEA

The build can be assigned to IntelliJ's run configuration menu so that it starts from the **Run** button in the IDE header.

1. Open the Android project in IntelliJ IDEA.
2. In the project root, create `build-apk.ps1` with:

```powershell
Set-Location "D:\Coding\DeadParrot\android-control"
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

Replace both paths with the locations used on your machine.

3. Open **Run > Edit Configurations**.
4. Click **+**, choose **Shell Script** (or **PowerShell** if that option is available), and name the configuration `Build Android APK`.
5. Set **Interpreter** to `powershell.exe`, or select the PowerShell executable on your system.
6. Set **Script** to the full path of `build-apk.ps1`, or select **Script text** and paste the script above.
7. Set the working directory to the Android project directory.
8. Apply the configuration and select **Build Android APK** in the IDE header.
9. Click the **Run**/play button to build and test the app and produce the debug APK.

## Quick Start

### Requirements

- JDK 25 or later
- Maven 3.6 or later for source builds
- A microphone or other audio input supported by Java Sound
- Speakers or another playback device

Verify Java:

```bash
java -version
```

### First GUI run

1. Start the JAR with `--gui`.
2. Select an input device and output device.
3. Select a compatible audio format if needed.
4. Press **START**.
5. Transmit or speak into the input.
6. DeadParrot records and then plays the recording back.

The web control page is available at `http://127.0.0.1:8765/` for GUI and console launches as well.

## Repeater Behavior

### Standard mode

The listener waits for the input level to cross the configured detection threshold. When audio is detected:

1. Recording begins.
2. Recording stops after continuous silence or when the maximum recording time is reached.
3. A short leading ping may be played to give a radio or VOX time to activate.
4. The WAV recording is played through the selected output device.
5. The recording is kept or deleted according to the storage setting.

### Spy mode

Spy mode suppresses automatic playback after recording and always keeps recordings. Explicitly enabling **Live Audio Monitor** still routes captured audio to the host output and connected browsers.

### Marker mode

Marker mode periodically plays the bundled marker sound instead of recording or repeating incoming audio. In **Settings > Marker Mode Options**, choose an uncompressed PCM WAV file to use instead, or select **Use default** to restore the bundled sound. Stop and restart the repeater to apply the change. The original file is not modified; keep it available for future starts. If it cannot be loaded, an error is logged and no marker plays. Playback also depends on the selected output device supporting the file's audio format. Monitoring can still listen to incoming audio independently.

Spy mode and marker mode override and exclude each other.

## Features

- Sound detection with configurable sensitivity, silence level, silence duration, and maximum recording duration
- Standard repeater, spy, and marker modes
- WAV recording output
- Leading ping and periodic marker audio
- Swing GUI with FlatLaf light/dark themes
- Browser control with repeater state, settings, devices, tools, and live logs
- Native Android control with remote live audio and background monitoring
- Optional live audio monitoring through the host output or a connected browser
- Input and output Java Sound device selection
- Input format discovery and validation
- Desktop, custom-directory, or local recording destinations
- Settings persistence in `deadparrot.settings`
- Cross-platform Windows and Linux audio and settings helpers
- Optional startup audio settings integration
- Optional shutdown parrot quote Easter egg

## Web Control

The web server listens on `127.0.0.1:8765` by default. Change it in the GUI's **Settings** dialog or in `deadparrot.settings`, then restart the application:

```properties
webBindAddress=127.0.0.1
webPort=8765
```

Loopback access requires no token. Binding to a remote address is refused unless `DEADPARROT_WEB_TOKEN` is set before the process starts. Remote API requests must include:

```text
Authorization: Bearer <token>
```

The web server uses HTTP and does not provide TLS. Do not expose it on an untrusted network.

Press **MONITOR** next to START and STOP in the GUI or web app to listen to detected input without recording. In the web app, **Remote** is selected by default and also plays the stream in that browser; switching to **Host** stops browser playback but leaves host playback enabled. The selection remains in place when monitoring is stopped. If monitoring is already running when the page opens, switch to Host and back to Remote to start browser playback. START and STOP independently enable and disable the selected repeater mode, including during a transmission; a recording contains only audio captured while that mode was enabled. Spy mode keeps the recording without replay, while standard mode replays it after the transmission ends. Marker mode remains independent of monitoring.

The web app's volume slider follows the **Host/Remote** switch. Host volume is shared with the desktop control; remote volume affects only that browser. Each retains its own level, and neither changes recordings or repeater playback. Volume settings last for the current host process or browser page session, respectively. The green-to-red input meter shows the incoming RMS level from -60 to 0 dBFS before either volume control, including when muted; it is not a calibrated analog VU meter.

Below the input meter, **SERVICE** indicates whether the web service is reachable, **MONITOR** indicates whether live monitoring is on, and **RECORDING** shows Off, Idle (enabled and waiting), or Recording. Status updates are polled every 1 second, so brief recordings may not appear.

The browser does not access the user's microphone. Monitoring resets to off when DeadParrot restarts. Stop both the repeater and monitoring before changing input, output, or format selections.

Remote browser audio uses the same authenticated web API as other remote controls. Remote binding requires `DEADPARROT_WEB_TOKEN`; the web server itself uses HTTP without TLS, so keep it within a trusted network or use a secure tunnel.

The Android app uses this same API. Configure it with the host computer's reachable IP address, port `8765`, and the same bearer token; remote audio also requires `Remote` monitoring mode. Android monitoring uses the host live-stream endpoint and can keep playing in the background. Use only a trusted local network or VPN because the service uses plain HTTP.

## Configuration

Configuration is stored in `deadparrot.settings` in the application's working directory.

| Setting | Description | Default |
|---|---|---|
| `spyMode` | Record without playback | `false` |
| `markerMode` | Periodically play the marker sound | `false` |
| `keepRecordings` | Keep WAV files after playback | `true` |
| `saveToDesktop` | Save recordings under the Desktop recordings folder | `true` |
| `saveToCustomDir` | Save recordings to a custom directory | `false` |
| `customRecordingsDirectory` | Custom recordings folder | Not set |
| `darkMode` | Use the dark GUI/web theme | `true` |
| `printSettings` | Print settings when the repeater starts | `true` |
| `openOSRecordingSettings` | Open recording settings during startup | `false` |
| `easterEgg` | Print a random shutdown quote | `false` |
| `selectedInputDevice` | Host Java Sound input mixer | System default |
| `selectedOutputDevice` | Host Java Sound output mixer | System default |
| `selectedAudioFormat` | Selected input format | Default format |
| `webBindAddress` | HTTP control bind address | `127.0.0.1` |
| `webPort` | HTTP control port | `8765` |
| `soundDetectionSensitivity` | Sound detection threshold, 0-32767 | `5000` |
| `silenceThreshold` | Silence amplitude threshold, 0-32768 | `500` |
| `silenceDurationMs` | Continuous silence before stopping, in milliseconds | `1500` |
| `maxRecordingTimeMs` | Maximum recording duration, in milliseconds | `180000` |
| `markerTime` | Marker interval, in milliseconds | `300000` |
| `customMarkerFile` | Path to an uncompressed PCM WAV marker file on the host | Bundled marker |
| `playMarker` | Preload marker audio; does not enable playback | `false` |

The default audio format is PCM signed, 44.1 kHz, 16-bit, stereo. The settings above are available in the GUI's **Settings** menu. Choose a directory there to save recordings in its `Recordings` subfolder. Audio thresholds and durations apply while running; a changed marker interval applies after the current wait. The silence threshold uses the input format's sample scale (up to 128 for 8-bit, or 32768 for 16-bit). Marker preloading applies when audio components restart.

The browser's **Settings** dialog exposes these settings except the web bind address and port. Recording destinations remain configurable only in the desktop app. A browser can upload a PCM WAV marker of up to 10 MiB; uploads are stored in `deadparrot-marker-uploads` in the service working directory and retained when replaced or reset to the bundled marker.

Settings can be changed through the GUI or web interface where supported. Restart the repeater after changing operating mode or audio device and format settings.

## Project Structure

| Package or class | Responsibility |
|---|---|
| `Main` | Parses startup options and starts GUI, web, or headless operation |
| `RepeaterController` | Shared lifecycle and state for the audio processor |
| `Processor` | Applies settings and initializes the listener, recorder, or marker |
| `DeadParrotGUI` | Swing desktop interface |
| `WebControlServer` | Embedded HTTP and browser control server |
| `Listener` | Monitors audio input for transmission activity |
| `AudioRecorder` | Records detected audio to WAV |
| `AudioPlayer` | Plays recordings and leading ping audio |
| `AudioMarker` | Runs marker-mode playback |
| `Settings` | Runtime defaults and configuration values |
| `SettingsPersistence` | Loads and saves `deadparrot.settings` |
| `AudioDeviceManager` | Discovers Java Sound devices and formats |
| `AudioFormatProbe` | Tests compatible input formats |
| `AudioResourcesPreloader` | Extracts bundled WAV resources |
| `WaveWriterUtil` | Writes WAV recording data |
| `SoundSettingsOpener` | Opens host recording or playback settings |

The web assets are in `src/main/resources/web/`, and bundled sound resources are in `src/main/resources/`.

## Build from Source

```bash
git clone https://github.com/TechnoZombie/DeadParrot.git
cd DeadParrot
mvn clean package
java -jar target/deadparrot-2.0.0-SNAPSHOT.jar --gui
```

The Maven Shade plugin produces an executable JAR with `tz.deadparrot.Main` as the main class.

## Tests

Run the test suite:

```bash
mvn test
```

With Node.js installed, run the browser control tests separately (they are not included in Maven):

```powershell
node --test src\test\web\monitor-volume.test.js
```

Run all configured verification checks:

```bash
mvn verify
```

Tests use simulated audio devices and injectable process launchers where real hardware or OS integration is not required.

## Troubleshooting

### "Line not supported"

The selected format is incompatible with the input or output device.

- Stop the repeater.
- Run **Audio Probe**.
- Choose a format supported by the selected input device.
- Use system defaults if an incompatible format remains selected.

### No audio input is detected

- Verify that the microphone is connected and enabled.
- Select the correct input device.
- Open the host recording settings from the GUI or web tools.
- Lower `SOUND_DETECTION_SENSITIVITY` only when this project is intended to be more sensitive.

### Playback does not work

- Select the correct output device.
- Confirm the output device is not muted or in use.
- Open the host playback settings.
- Test playback in the operating system before restarting DeadParrot.

### Application or web service does not start

- Confirm Java 25: `java -version`
- Check whether port `8765` is already in use.
- Review console or log output.
- Verify that the application has write permission for `deadparrot.settings` and the recordings directory.

### Web page loads but API requests return 404

The browser may be reaching a separate web server or reverse proxy rather than DeadParrot. Ensure API requests are forwarded to the same host and port configured in `deadparrot.settings`.

## Dependencies

- Java 25
- Java Sound API (`javax.sound.sampled`)
- Lombok 1.18.48
- SLF4J 2.0.16
- Logback Classic 1.6.6
- Logback Core 1.5.35
- FlatLaf 3.5.4
- Maven Shade Plugin 3.5.0

## License

See the `LICENSE` file for details.

## Contributing

Contributions are welcome. Open an issue for bugs or feature requests, or submit a pull request with a focused change.
