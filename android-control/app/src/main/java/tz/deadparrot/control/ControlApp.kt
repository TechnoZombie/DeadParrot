package tz.deadparrot.control

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** Palette copied from the web control panel's stylesheet. */
private class Palette(
    val bg: Color, val panel: Color, val raised: Color, val input: Color, val border: Color,
    val text: Color, val muted: Color, val accent: Color, val green: Color, val red: Color, val amber: Color,
    val console: Color, val consoleText: Color, val dark: Boolean,
)

private val DarkPalette = Palette(
    Color(0xFF202124), Color(0xFF292A2D), Color(0xFF323438), Color(0xFF1D1E20), Color(0xFF45474B),
    Color(0xFFE8EAED), Color(0xFFA7ABB2), Color(0xFF76A9FA), Color(0xFF63C174), Color(0xFFEF6A72),
    Color(0xFFE6B450), Color(0xFF111315), Color(0xFF9DDB9D), true,
)
private val LightPalette = Palette(
    Color(0xFFEFF0F2), Color(0xFFFFFFFF), Color(0xFFF5F6F7), Color(0xFFFFFFFF), Color(0xFFD3D5D9),
    Color(0xFF25272A), Color(0xFF656A72), Color(0xFF2764C5), Color(0xFF22863A), Color(0xFFC62828),
    Color(0xFF9A6900), Color(0xFF17191C), Color(0xFFA7E4A6), false,
)

@Composable
fun ControlApp(
    state: UiState,
    keepAlive: Boolean,
    remoteAudio: Boolean,
    remoteVolume: Int,
    serverUrl: String,
    token: String,
    batteryUnrestricted: Boolean,
    onRequestBatteryExemption: () -> Unit,
) {
    val p = if (state.options.darkMode) DarkPalette else LightPalette
    val scheme = if (p.dark) {
        darkColorScheme(primary = p.accent, background = p.bg, surface = p.panel, onSurface = p.text)
    } else {
        lightColorScheme(primary = p.accent, background = p.bg, surface = p.panel, onSurface = p.text)
    }
    MaterialTheme(colorScheme = scheme) {
        val status = state.status
        val online = state.connection == Connection.ONLINE
        val stateLabel = when (state.connection) {
            Connection.OFFLINE -> "OFFLINE"
            Connection.IDLE -> "NOT CONFIGURED"
            Connection.CONNECTING -> "CONNECTING"
            Connection.ONLINE -> status.state
        }

        Column(Modifier.fillMaxSize().background(p.bg)) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).statusBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TopBar(p, stateLabel, online && status.active && !status.failed, status.failed)

                if (!online) {
                    ConnectionPanel(p, state, serverUrl, token)
                }

                RepeaterPanel(p, state, remoteAudio, remoteVolume, online)
                BackgroundPanel(p, state, keepAlive, batteryUnrestricted, onRequestBatteryExemption)
                OptionsPanel(p, state, online)
                DevicesPanel(p, state, online)
                ToolsPanel(p, state, online)

                if (online) {
                    ConnectionPanel(p, state, serverUrl, token)
                }

                ConsolePanel(p, state)
            }
            Footer(p, stateLabel, status, online)
        }
        if (state.settingsOpen) SettingsDialog(p, state)
    }
}

// ---- building blocks -----------------------------------------------------------------------

@Composable
private fun Panel(p: Palette, title: String, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(p.panel)
            .border(1.dp, p.border, RoundedCornerShape(6.dp)),
    ) {
        Column(Modifier.fillMaxWidth().background(p.raised).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(title, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (subtitle != null) Text(subtitle, color = p.muted, fontSize = 11.sp)
        }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun Msg(p: Palette, message: Message?, default: String = "") {
    val text = message?.text?.takeIf { it.isNotEmpty() } ?: default
    if (text.isNotEmpty()) {
        Text(text, color = if (message?.error == true) p.amber else p.muted, fontSize = 12.sp)
    }
}

@Composable
private fun Dot(p: Palette, running: Boolean, failed: Boolean) {
    val color = when {
        failed -> p.red
        running -> p.green
        else -> p.muted
    }
    Box(Modifier.size(10.dp).clip(CircleShape).background(color))
}

@Composable
private fun StatusLight(p: Palette, title: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.semantics(mergeDescendants = true) { contentDescription = "$title: $value" },
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = p.text, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        }
    }
}

@Composable
private fun TopBar(p: Palette, stateLabel: String, running: Boolean, failed: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Image(painterResource(R.drawable.logo), null, Modifier.height(36.dp))
        Column(Modifier.weight(1f)) {
            Text("DeadParrot", color = p.text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Ham Radio Repeater v2.0 · remote", color = p.muted, fontSize = 11.sp)
        }
        Dot(p, running, failed)
        Text(stateLabel, color = p.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SmallButton(p: Palette, text: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(4.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = p.text, disabledContentColor = p.muted),
    ) { Text(text, fontSize = 13.sp) }
}

@Composable
private fun LabeledCheck(p: Palette, label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked, onChange, enabled = enabled,
            colors = CheckboxDefaults.colors(checkedColor = p.accent, uncheckedColor = p.muted),
        )
        Text(label, color = p.text, fontSize = 14.sp)
    }
}

@Composable
private fun Picker(p: Palette, label: String, value: String, options: List<String>, enabled: Boolean, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, color = p.muted, fontSize = 12.sp)
        Box {
            OutlinedButton(
                onClick = { open = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(4.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = p.input, contentColor = p.text),
            ) {
                Text(value.ifEmpty { "System Default" }, Modifier.weight(1f), maxLines = 1, fontSize = 13.sp)
                Text("▾")
            }
            DropdownMenu(open, { open = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.ifEmpty { "System Default" }, fontSize = 13.sp) },
                        onClick = { open = false; onSelect(option) },
                    )
                }
            }
        }
    }
}

// ---- panels --------------------------------------------------------------------------------

@Composable
private fun RepeaterPanel(p: Palette, state: UiState, remoteAudio: Boolean, remoteVolume: Int, online: Boolean) {
    val s = state.status
    Panel(p, "Repeater Control", "Audio runs on the service computer") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { Repository.start() },
                enabled = online && !s.transitioning && !s.repeaterEnabled,
                shape = RoundedCornerShape(4.dp),
                colors = ButtonDefaults.buttonColors(containerColor = p.green, contentColor = Color.White),
                modifier = Modifier.weight(1f),
            ) { Text("▶ START", fontWeight = FontWeight.Bold) }
            Button(
                onClick = { Repository.stop() },
                enabled = online && !s.transitioning && s.repeaterEnabled,
                shape = RoundedCornerShape(4.dp),
                colors = ButtonDefaults.buttonColors(containerColor = p.red, contentColor = Color.White),
                modifier = Modifier.weight(1f),
            ) { Text("■ STOP", fontWeight = FontWeight.Bold) }
        }
        Msg(p, state.messages["main"])

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s.liveMonitorEnabled) {
                Button(
                    onClick = { Repository.toggleLiveMonitor() },
                    enabled = online && !s.transitioning,
                    shape = RoundedCornerShape(4.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = Color.White),
                ) { Text("MONITOR") }
            } else {
                SmallButton(p, "MONITOR", online && !s.transitioning) { Repository.toggleLiveMonitor() }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Host", color = if (remoteAudio) p.muted else p.text, fontSize = 13.sp)
                Switch(
                    checked = remoteAudio,
                    onCheckedChange = { Repository.setRemoteAudio(it) },
                    enabled = online && s.monitoring,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Text("Remote", color = if (remoteAudio) p.text else p.muted, fontSize = 13.sp)
            }
        }

        val volume = if (remoteAudio) remoteVolume else s.hostMonitorVolume
        Text(
            "${if (remoteAudio) "Remote" else "Host"} volume: $volume%",
            color = p.text, fontSize = 13.sp,
        )
        Slider(
            value = volume.toFloat(),
            onValueChange = {
                if (remoteAudio) Repository.setRemoteVolume(it.toInt()) else Repository.setHostVolume(it.toInt())
            },
            valueRange = 0f..100f,
            enabled = online,
            colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent),
        )
        Msg(p, state.messages["volume"])

        Text("Input level (before volume)", color = p.muted, fontSize = 12.sp)
        LevelMeter(p, state.level)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("-60", "-40", "-20", "-10", "0 dBFS").forEach { Text(it, color = p.muted, fontSize = 10.sp) }
        }
        Msg(p, state.messages["audio"])

        val serviceStatus = when (state.connection) {
            Connection.ONLINE -> "On" to p.green
            Connection.CONNECTING -> "Connecting" to p.amber
            Connection.IDLE, Connection.OFFLINE -> "Off" to p.red
        }
        val monitorOn = online && s.monitoring
        val captureStatus = if (online) s.recordingStatus else "Off"
        val captureColor = when (captureStatus) {
            "Recording" -> p.green
            "Idle" -> p.amber
            else -> p.red
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(p.raised)
                .border(1.dp, p.border, RoundedCornerShape(5.dp)).padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusLight(p, "SERVICE", serviceStatus.first, serviceStatus.second, Modifier.weight(1f))
            StatusLight(
                p, "MONITOR", if (monitorOn) "On" else "Off", if (monitorOn) p.green else p.red,
                Modifier.weight(1f),
            )
            StatusLight(p, "RECORDING", captureStatus, captureColor, Modifier.weight(1f))
        }
        if (online && s.failed) {
            Text(s.error ?: "Startup failed", color = p.amber, fontSize = 12.sp)
        }
        val audioStatus = when {
            !online || !s.monitoring -> "Live monitoring is off."
            remoteAudio -> state.remoteAudioStatus ?: "Connecting remote audio…"
            else -> "Host monitoring enabled. Switch to Remote to listen on this phone."
        }
        Text(
            audioStatus,
            color = if (state.remoteAudioError && remoteAudio) p.amber else p.muted, fontSize = 12.sp,
        )
    }
}

@Composable
private fun LevelMeter(p: Palette, level: Int) {
    val fraction = (level.coerceIn(0, 100)) / 100f
    Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(3.dp)).background(p.input)) {
        Box(
            Modifier.fillMaxWidth(fraction).height(14.dp).clip(RoundedCornerShape(3.dp)).background(
                when {
                    level >= 90 -> p.red
                    level >= 75 -> p.amber
                    else -> p.green
                },
            ),
        )
    }
}

@Composable
private fun BackgroundPanel(
    p: Palette, state: UiState, keepAlive: Boolean, batteryUnrestricted: Boolean, onRequestBattery: () -> Unit,
) {
    Panel(p, "Background Keep-Alive", "Keeps monitoring connected with the screen off") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Keep alive while monitoring", color = p.text, fontSize = 14.sp)
                Text(
                    if (state.serviceRunning) "Service running — wake & Wi-Fi locks held"
                    else if (keepAlive) "Starts automatically when monitoring is active"
                    else "Off — the app may be suspended in the background",
                    color = p.muted, fontSize = 12.sp,
                )
            }
            Switch(keepAlive, { Repository.setKeepAlive(it) })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Battery optimization", color = p.text, fontSize = 14.sp)
                Text(
                    if (batteryUnrestricted) "Unrestricted — the phone will not throttle this app"
                    else "Recommended: allow unrestricted background use",
                    color = if (batteryUnrestricted) p.muted else p.amber, fontSize = 12.sp,
                )
            }
            if (!batteryUnrestricted) TextButton(onRequestBattery) { Text("Allow", color = p.accent) }
        }
    }
}

@Composable
private fun OptionsPanel(p: Palette, state: UiState, online: Boolean) {
    val o = state.options
    Panel(p, "Operation Modes", "Saved to deadparrot.settings") {
        LabeledCheck(p, "Spy Mode", o.spyMode, online) { Repository.setOptions(o.copy(spyMode = it)) }
        LabeledCheck(p, "Marker Mode", o.markerMode, online) { Repository.setOptions(o.copy(markerMode = it)) }
        LabeledCheck(p, "Keep Recordings", o.keepRecordings, online) { Repository.setOptions(o.copy(keepRecordings = it)) }
        SmallButton(p, "Save Options", online) { Repository.saveOptions() }
        SmallButton(p, "Settings", online) { Repository.openSettings() }
        Msg(p, state.messages["options"], "Mode changes take effect after restarting the repeater.")
    }
}

@Composable
private fun SettingsDialog(p: Palette, state: UiState) {
    var markerUri by remember { mutableStateOf<Uri?>(null) }
    var bundled by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            markerUri = uri
            bundled = false
        }
    }
    Dialog(onDismissRequest = { Repository.closeSettings() }) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(p.panel)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Settings", color = p.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            val draft = state.settingsDraft
            if (state.settingsLoading) Text("Loading settings…", color = p.muted)
            if (draft != null) {
                val enabled = !state.settingsSaving
                Text("Recording destination: ${draft.recordingDestination}", color = p.text)
                Text("Choose or open a recording directory in the desktop application on the service computer.", color = p.muted, fontSize = 12.sp)
                Text("General settings", color = p.text, fontWeight = FontWeight.Bold)
                LabeledCheck(p, "Print Settings on Start${defaultSuffix(draft, "printSettings")}", draft.printSettings, enabled) { Repository.setSettingsDraft(draft.copy(printSettings = it)) }
                LabeledCheck(p, "Dark Mode${defaultSuffix(draft, "darkMode")}", draft.darkMode, enabled) { Repository.setSettingsDraft(draft.copy(darkMode = it)) }
                LabeledCheck(p, "Easter Egg${defaultSuffix(draft, "easterEgg")}", draft.easterEgg, enabled) { Repository.setSettingsDraft(draft.copy(easterEgg = it)) }
                LabeledCheck(p, "Open Recording Settings on Start${defaultSuffix(draft, "openOSRecordingSettings")}", draft.openOSRecordingSettings, enabled) { Repository.setSettingsDraft(draft.copy(openOSRecordingSettings = it)) }
                SettingsNumber(p, "Sound detection threshold (0–32767)", draft.soundDetectionSensitivity, draft, "soundDetectionSensitivity", enabled) { Repository.setSettingsDraft(draft.copy(soundDetectionSensitivity = it)) }
                Text("Higher values are less sensitive.", color = p.muted, fontSize = 12.sp)
                SettingsNumber(p, "Silence threshold (0–32768)", draft.silenceThreshold, draft, "silenceThreshold", enabled) { Repository.setSettingsDraft(draft.copy(silenceThreshold = it)) }
                Text("Input sample scale: 8-bit 0–128; 16-bit 0–32768.", color = p.muted, fontSize = 12.sp)
                SettingsNumber(p, "Silence duration (ms)", draft.silenceDurationMs, draft, "silenceDurationMs", enabled) { Repository.setSettingsDraft(draft.copy(silenceDurationMs = it)) }
                SettingsNumber(p, "Maximum recording duration (ms)", draft.maxRecordingTimeMs, draft, "maxRecordingTimeMs", enabled) { Repository.setSettingsDraft(draft.copy(maxRecordingTimeMs = it)) }
                SettingsNumber(p, "Marker interval (ms)", draft.markerTime, draft, "markerTime", enabled) { Repository.setSettingsDraft(draft.copy(markerTime = it)) }
                LabeledCheck(p, "Preload marker audio${defaultSuffix(draft, "playMarker")}", draft.playMarker, enabled) { Repository.setSettingsDraft(draft.copy(playMarker = it)) }
                Text("Marker audio: ${if (markerUri != null) "Selected WAV" else if (bundled || !draft.customMarker) "Bundled sound" else "Custom sound"}", color = p.text)
                SmallButton(p, "Choose PCM WAV (max 10 MiB)", enabled) { picker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/*")) }
                LabeledCheck(p, "Use bundled marker sound", bundled, enabled) {
                    bundled = it
                    if (it) markerUri = null
                }
                Text("Preload does not enable playback; marker audio changes apply when audio restarts.", color = p.muted, fontSize = 12.sp)
                SmallButton(p, if (state.settingsSaving) "Saving…" else "Save", enabled) { Repository.saveSettings(markerUri, bundled) }
            }
            Msg(p, state.messages["settings"])
            SmallButton(p, "Cancel", !state.settingsSaving) { Repository.closeSettings() }
        }
    }
}

private fun defaultSuffix(options: Options, key: String): String =
    options.defaults[key]?.let { " (default: $it)" } ?: ""

@Composable
private fun SettingsNumber(
    p: Palette, label: String, value: String, options: Options, key: String, enabled: Boolean, onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, enabled = enabled, singleLine = true,
        label = { Text(label) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
    val default = options.defaults[key]
    if (default != null) Text("Default: $default", color = p.muted, fontSize = 12.sp)
}

@Composable
private fun DevicesPanel(p: Palette, state: UiState, online: Boolean) {
    val devices = state.devices
    Panel(p, "Audio Device Selection", "Host Java Sound") {
        Picker(p, "Input Device", state.selectedInput, listOf("") + (devices?.inputs ?: emptyList()), online) {
            Repository.selectInput(it)
        }
        Picker(p, "Output Device", state.selectedOutput, listOf("") + (devices?.outputs ?: emptyList()), online) {
            Repository.selectOutput(it)
        }
        Picker(p, "Input Audio Format", state.selectedFormat, state.formats, online && state.formats.isNotEmpty()) {
            Repository.selectFormat(it)
        }
        SmallButton(p, "Save Audio Selection", online) { Repository.saveDevices() }
        Msg(
            p, state.messages["device"],
            "Only formats supported by both selected devices are shown. Stop the repeater before saving changes.",
        )
    }
}

@Composable
private fun ToolsPanel(p: Palette, state: UiState, online: Boolean) {
    Panel(p, "Audio Controls", "Actions run on the service host") {
        SmallButton(p, "Run Audio Probe", online) { Repository.runAudioProbe() }
        SmallButton(p, "Open Playback Settings", online) { Repository.openPlaybackSettings() }
        SmallButton(p, "Open Recording Settings", online) { Repository.openRecordingSettings() }
        Msg(p, state.messages["tools"])
    }
}

@Composable
private fun ConnectionPanel(p: Palette, state: UiState, serverUrl: String, token: String) {
    val initialAddress = remember { ConnectionAddress.fromStored(serverUrl) }
    var address by remember { mutableStateOf(initialAddress.address) }
    var port by remember { mutableStateOf(initialAddress.port) }
    var tokenValue by remember { mutableStateOf(token) }
    val combinedAddress = ConnectionAddress(address, port).combined()
    Panel(p, "Service Connection", "Address of the DeadParrot web control") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = address, onValueChange = { address = it }, singleLine = true,
                label = { Text("IP address") },
                placeholder = { Text("192.168.1.50") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.weight(2f),
            )
            OutlinedTextField(
                value = port, onValueChange = { port = it }, singleLine = true,
                label = { Text("Port") },
                placeholder = { Text("8765") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        if ((address.isNotBlank() || port.isNotBlank()) && combinedAddress == null) {
            Text("Enter a valid address and a port from 1 to 65535.", color = p.amber, fontSize = 12.sp)
        }
        OutlinedTextField(
            value = tokenValue, onValueChange = { tokenValue = it }, singleLine = true,
            label = { Text("Bearer access token") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "The token is the service's DEADPARROT_WEB_TOKEN, required when it is bound to a network address.",
            color = p.muted, fontSize = 12.sp,
        )
        SmallButton(p, "Apply", combinedAddress != null) {
            if (combinedAddress != null) Repository.saveConnection(combinedAddress, tokenValue)
        }
        if (state.connection == Connection.OFFLINE && state.connectionError != null) {
            Text(state.connectionError, color = p.amber, fontSize = 12.sp)
        }
        Msg(p, state.messages["auth"])
    }
}

@Composable
private fun ConsolePanel(p: Palette, state: UiState) {
    val scroll = rememberScrollState()
    androidx.compose.runtime.LaunchedEffect(state.logs.size) { scroll.scrollTo(scroll.maxValue) }
    Panel(p, "Console Output", "Live log") {
        Box(
            Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(4.dp)).background(p.console)
                .verticalScroll(scroll).padding(8.dp),
        ) {
            Text(
                state.logs.joinToString("\n"),
                color = p.consoleText, fontFamily = FontFamily.Monospace, fontSize = 11.sp,
            )
        }
        SmallButton(p, "Clear Console", state.connection == Connection.ONLINE) { Repository.clearLogs() }
        Msg(p, state.messages["console"])
    }
}

@Composable
private fun Footer(p: Palette, stateLabel: String, s: Status, online: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(p.raised).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Status: $stateLabel", color = p.muted, fontSize = 11.sp)
        Text("Recording: ${if (online) s.recordingStatus else "Off"}", color = p.muted, fontSize = 11.sp)
        Text("Listener: ${if (!online) "Off" else if (s.listening) "Active" else "Idle"}", color = p.muted, fontSize = 11.sp)
    }
}
