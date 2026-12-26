# DeadParrot Android Control

A native Android remote control for the [DeadParrot](https://github.com/TechnoZombie/DeadParrot) ham radio
repeater service. It mirrors the service's browser control panel (`feature/web-interface` branch) and talks
to the same HTTP API, plus it **stays alive while monitoring is active, even with the app in the background
or the phone locked.**

## Features

Everything in the web UI, in a phone layout:

- START / STOP the repeater, live lifecycle status, and SERVICE / MONITOR / RECORDING status lights
- MONITOR toggle, Host/Remote audio switch, host or remote volume, input level meter
- **Remote audio**: plays the service's live monitor stream on the phone (`/api/audio/live`)
- Operation modes and settings, including detection thresholds, recording limits, marker interval and preload
- Upload a PCM WAV marker (up to 10 MiB) or restore the bundled marker; view the host recording destination
- Audio device and format selection, audio probe, open playback/recording settings on the host
- Live console output with clear
- Connection settings (IP address, port and bearer token)

## Background keep-alive

When monitoring is active the app runs a foreground service (`MonitorService`) that:

- holds a partial wake lock and a Wi-Fi lock so the CPU and radio stay on with the screen off
- keeps polling the service and plays remote audio through `AudioTrack` (type `mediaPlayback`)
- shows an ongoing notification with a **Stop keep-alive** action
- raises a high-priority alert if the service is unreachable for 15 s, and keeps retrying
- stops itself 10 s after monitoring ends

It starts automatically when monitoring becomes active while the app is open. For the most reliable
behaviour, use the **Allow** button in the *Background Keep-Alive* panel to exempt the app from battery
optimization (some vendors, e.g. Xiaomi/Huawei/Samsung, also need "autostart"/"unrestricted" in their own
settings), and grant the notification permission on Android 13+.

## Connecting

1. Run DeadParrot with web control bound to a reachable address and set `DEADPARROT_WEB_TOKEN`
   (see the web interface docs; the service refuses to bind remotely without a token).
2. Enter the remote server's IP address (e.g. `192.168.1.88`), port (e.g. `8765`), and token in *Service Connection*. Plain HTTP is allowed
   because the service speaks HTTP on the local network — use a trusted network or VPN.

The service validates marker WAV files; changes to marker audio apply when audio restarts. Recording
directories must be chosen or opened in the desktop application on the service computer.

## Build

Requires JDK 17+ (21 recommended) and the Android SDK (platform 36).

```
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. Create `local.properties` with `sdk.dir=...` if
`ANDROID_HOME` is not set.

## Layout

| File | Purpose |
|---|---|
| `ApiClient.kt` | HTTP client for the web control API |
| `LiveAudioStream.kt` | Decoder for `DPAUD001` mono and `DPAUD002` mono/stereo PCM streams |
| `Repository.kt` | Shared state and polling used by the UI and service |
| `MonitorService.kt` | Foreground keep-alive service |
| `RemoteAudioPlayer.kt` | Plays the live stream via `AudioTrack` |
| `ControlApp.kt` | Compose UI replicating the web panel |
