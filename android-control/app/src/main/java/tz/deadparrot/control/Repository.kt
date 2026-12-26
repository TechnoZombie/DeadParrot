package tz.deadparrot.control

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

enum class Connection { IDLE, CONNECTING, ONLINE, OFFLINE }

data class Message(val text: String, val error: Boolean = false)

data class UiState(
    val connection: Connection = Connection.IDLE,
    val connectionError: String? = null,
    val status: Status = Status(),
    val level: Int = 0,
    val logs: List<String> = emptyList(),
    val options: Options = Options(),
    val settingsOpen: Boolean = false,
    val settingsLoading: Boolean = false,
    val settingsSaving: Boolean = false,
    val settingsDraft: Options? = null,
    val devices: Devices? = null,
    val formats: List<String> = emptyList(),
    val selectedInput: String = "",
    val selectedOutput: String = "",
    val selectedFormat: String = "",
    val messages: Map<String, Message> = emptyMap(),
    val remoteAudioStatus: String? = null,
    val remoteAudioError: Boolean = false,
    val serviceRunning: Boolean = false,
)

/**
 * Process-wide state holder shared by the UI and [MonitorService]. Polling runs whenever the UI is
 * visible or the keep-alive service is running, so monitoring continues with the screen off.
 */
object Repository {
    private lateinit var appContext: Context
    private lateinit var prefs: Prefs
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _remoteAudio = MutableStateFlow(false)
    val remoteAudio: StateFlow<Boolean> = _remoteAudio.asStateFlow()
    private val _remoteVolume = MutableStateFlow(100)
    val remoteVolume: StateFlow<Int> = _remoteVolume.asStateFlow()
    private val _keepAlive = MutableStateFlow(true)
    val keepAlive: StateFlow<Boolean> = _keepAlive.asStateFlow()

    private var uiRefs = 0
    private var serviceRefs = 0
    private var pollJobs = emptyList<Job>()
    private var pendingHostVolume: Int? = null
    private var savingHostVolume = false
    private var initialized = false
    private val settingsRequest = AtomicInteger()

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        appContext = context.applicationContext
        prefs = Prefs(appContext)
        _remoteAudio.value = prefs.remoteAudio
        _remoteVolume.value = prefs.remoteVolume
        _keepAlive.value = prefs.keepAlive
    }

    val serverUrl get() = prefs.serverUrl
    val token get() = prefs.token

    fun api(): ApiClient = ApiClient(prefs.serverUrl, prefs.token)

    // ---- lifecycle -------------------------------------------------------------------------

    @Synchronized
    fun uiVisible(visible: Boolean) {
        uiRefs = (uiRefs + if (visible) 1 else -1).coerceAtLeast(0)
        reconcilePolling()
    }

    @Synchronized
    fun serviceRunning(running: Boolean) {
        serviceRefs = (serviceRefs + if (running) 1 else -1).coerceAtLeast(0)
        _state.update { it.copy(serviceRunning = serviceRefs > 0) }
        reconcilePolling()
    }

    private fun reconcilePolling() {
        val shouldPoll = (uiRefs > 0 || serviceRefs > 0) && prefs.serverUrl.isNotBlank()
        if (shouldPoll && pollJobs.isEmpty()) {
            _state.update { it.copy(connection = Connection.CONNECTING) }
            pollJobs = listOf(
                scope.launch { statusLoop() },
                scope.launch { logLoop() },
                scope.launch { levelLoop() },
            )
            scope.launch { loadStatic() }
        } else if (!shouldPoll && pollJobs.isNotEmpty()) {
            pollJobs.forEach { it.cancel() }
            pollJobs = emptyList()
        }
    }

    private val uiVisibleNow get() = uiRefs > 0

    // ---- connection settings ---------------------------------------------------------------

    fun saveConnection(url: String, token: String) {
        settingsRequest.incrementAndGet()
        prefs.serverUrl = url.trim()
        prefs.token = token
        _state.update { UiState(serviceRunning = it.serviceRunning, connection = Connection.CONNECTING) }
        synchronized(this) {
            pollJobs.forEach { it.cancel() }
            pollJobs = emptyList()
            reconcilePolling()
        }
        setMessage("auth", "Connection settings saved.")
    }

    fun setKeepAlive(enabled: Boolean) {
        prefs.keepAlive = enabled
        _keepAlive.value = enabled
        if (!enabled) {
            _remoteAudio.value = false
            prefs.remoteAudio = false
            MonitorService.stop(appContext)
        } else {
            ensureService()
        }
    }

    fun setRemoteAudio(enabled: Boolean) {
        prefs.remoteAudio = enabled
        _remoteAudio.value = enabled
        if (enabled) {
            prefs.keepAlive = true
            _keepAlive.value = true
            MonitorService.start(appContext)
        }
    }

    fun setRemoteVolume(volume: Int) {
        prefs.remoteVolume = volume
        _remoteVolume.value = volume
    }

    fun setRemoteAudioStatus(text: String?, error: Boolean = false) {
        _state.update { it.copy(remoteAudioStatus = text, remoteAudioError = error) }
    }

    /** Starts the keep-alive service when monitoring is active; only valid while the UI is visible. */
    private fun ensureService() {
        val s = _state.value
        if (_keepAlive.value && s.status.monitoring && serviceRefs == 0 && uiVisibleNow) {
            MonitorService.start(appContext)
        }
    }

    // ---- polling ---------------------------------------------------------------------------

    private suspend fun statusLoop() {
        while (true) {
            try {
                val status = api().status()
                _state.update {
                    var next = it.copy(status = status, connection = Connection.ONLINE, connectionError = null)
                    if (!status.monitoring) next = next.copy(level = 0)
                    if (savingHostVolume || pendingHostVolume != null) {
                        next = next.copy(status = status.copy(hostMonitorVolume = it.status.hostMonitorVolume))
                    }
                    next
                }
                ensureService()
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        connection = Connection.OFFLINE,
                        connectionError = e.message ?: "Service unavailable",
                        level = 0,
                    )
                }
            }
            delay(if (uiVisibleNow) 1500 else 3000)
        }
    }

    private suspend fun logLoop() {
        while (true) {
            if (uiVisibleNow && _state.value.connection == Connection.ONLINE) {
                try {
                    val logs = api().logs()
                    _state.update { it.copy(logs = logs) }
                } catch (_: Exception) {
                }
            }
            delay(2000)
        }
    }

    private suspend fun levelLoop() {
        while (true) {
            val s = _state.value
            if (uiVisibleNow && s.connection == Connection.ONLINE && s.status.monitoring) {
                try {
                    val level = api().monitorLevel()
                    _state.update { it.copy(level = level) }
                } catch (_: Exception) {
                    _state.update { it.copy(level = 0) }
                }
            }
            delay(250)
        }
    }

    private suspend fun loadStatic() {
        try {
            val api = api()
            val options = api.options()
            _state.update { it.copy(options = options) }
            val devices = api.devices()
            val formats = api.audioFormats(devices.selectedInput.orEmpty(), devices.selectedOutput.orEmpty())
            _state.update {
                it.copy(
                    devices = devices,
                    formats = formats,
                    selectedInput = devices.selectedInput.orEmpty(),
                    selectedOutput = devices.selectedOutput.orEmpty(),
                    selectedFormat = devices.selectedFormat?.takeIf { f -> f in formats }
                        ?: formats.firstOrNull().orEmpty(),
                )
            }
        } catch (e: Exception) {
            setMessage("device", e.message ?: "Could not load devices.", error = true)
        }
    }

    // ---- actions ---------------------------------------------------------------------------

    fun setMessage(key: String, text: String, error: Boolean = false, clearAfterMs: Long = 0) {
        _state.update { it.copy(messages = it.messages + (key to Message(text, error))) }
        if (clearAfterMs > 0) {
            scope.launch {
                delay(clearAfterMs)
                _state.update {
                    if (it.messages[key]?.text == text) it.copy(messages = it.messages - key) else it
                }
            }
        }
    }

    private fun act(messageKey: String, success: String, block: suspend (ApiClient) -> Unit) {
        scope.launch {
            try {
                block(api())
                setMessage(messageKey, success, clearAfterMs = 4000)
            } catch (e: Exception) {
                setMessage(messageKey, e.message ?: "Request failed", error = true)
            }
            refreshNow()
        }
    }

    private suspend fun refreshNow() {
        try {
            val api = api()
            val status = api.status()
            _state.update { it.copy(status = status, connection = Connection.ONLINE, connectionError = null) }
            if (uiVisibleNow) _state.update { it.copy(logs = runCatching { api.logs() }.getOrDefault(it.logs)) }
            ensureService()
        } catch (_: Exception) {
        }
    }

    fun start() = act("main", "Start requested.") { withContext(Dispatchers.IO) { it.start() } }
    fun stop() = act("main", "Stop requested.") { withContext(Dispatchers.IO) { it.stop() } }

    fun toggleLiveMonitor() {
        val enable = !_state.value.status.liveMonitorEnabled
        act("audio", if (enable) "Monitoring enabled." else "Monitoring disabled.") { it.setLiveMonitor(enable) }
    }

    fun setHostVolume(volume: Int) {
        _state.update { it.copy(status = it.status.copy(hostMonitorVolume = volume)) }
        pendingHostVolume = volume
        if (savingHostVolume) return
        savingHostVolume = true
        scope.launch {
            try {
                while (true) {
                    val next = pendingHostVolume ?: break
                    pendingHostVolume = null
                    try {
                        api().setHostVolume(next)
                        setMessage("volume", "")
                    } catch (e: Exception) {
                        pendingHostVolume = null
                        setMessage("volume", "Host volume not saved: ${e.message}", error = true)
                        break
                    }
                }
            } finally {
                savingHostVolume = false
            }
        }
    }

    fun setOptions(options: Options) = _state.update { it.copy(options = options) }

    fun saveOptions() {
        val options = _state.value.options
        act("options", "Options saved. Mode changes take effect after restarting the repeater.") {
            it.saveOptions(options)
            val saved = it.options()
            _state.update { state -> state.copy(options = saved) }
        }
    }

    fun openSettings() {
        val request = settingsRequest.incrementAndGet()
        _state.update { it.copy(settingsOpen = true, settingsLoading = true, settingsDraft = null, messages = it.messages - "settings") }
        scope.launch {
            try {
                val options = api().options()
                if (settingsRequest.get() == request) {
                    _state.update { it.copy(options = options, settingsDraft = options) }
                }
            } catch (e: Exception) {
                if (settingsRequest.get() == request) {
                    setMessage("settings", e.message ?: "Could not load settings.", error = true)
                }
            } finally {
                if (settingsRequest.get() == request) _state.update { it.copy(settingsLoading = false) }
            }
        }
    }

    fun closeSettings() {
        if (!_state.value.settingsSaving) {
            settingsRequest.incrementAndGet()
            _state.update { it.copy(settingsOpen = false) }
        }
    }

    fun setSettingsDraft(options: Options) = _state.update { it.copy(settingsDraft = options) }

    fun saveSettings(markerUri: Uri?, useBundledMarker: Boolean) {
        val draft = _state.value.settingsDraft ?: return
        if (_state.value.settingsSaving) return
        _state.update { it.copy(settingsSaving = true, messages = it.messages - "settings") }
        scope.launch {
            try {
                val marker = when {
                    markerUri != null -> {
                        appContext.contentResolver.openInputStream(markerUri)?.use { input ->
                            ApiClient.encodeMarkerAudio(input)
                        } ?: throw ApiException("Could not open marker WAV.")
                    }
                    useBundledMarker -> ""
                    else -> null
                }
                val client = api()
                client.saveSettings(draft, marker)
                val saved = client.options()
                _state.update { it.copy(options = saved, settingsOpen = false) }
                setMessage("options", "Settings saved.", clearAfterMs = 4000)
            } catch (e: Exception) {
                setMessage("settings", e.message ?: "Could not save settings.", error = true)
            } finally {
                _state.update { it.copy(settingsSaving = false) }
            }
        }
    }

    fun clearLogs() {
        scope.launch {
            try {
                api().clearLogs()
                _state.update { it.copy(logs = emptyList()) }
            } catch (e: Exception) {
                setMessage("console", e.message ?: "Request failed", error = true)
            }
        }
    }

    fun runAudioProbe() = act("tools", "Audio probe started; see Console Output.") { it.runAudioProbe() }
    fun openPlaybackSettings() =
        act("tools", "Playback settings opened on the service computer.") { it.openPlaybackSettings() }
    fun openRecordingSettings() =
        act("tools", "Recording settings opened on the service computer.") { it.openRecordingSettings() }

    fun selectInput(device: String) {
        _state.update { it.copy(selectedInput = device) }
        refreshFormats()
    }

    fun selectOutput(device: String) {
        _state.update { it.copy(selectedOutput = device) }
        refreshFormats()
    }

    fun selectFormat(format: String) = _state.update { it.copy(selectedFormat = format) }

    private fun refreshFormats() {
        val s = _state.value
        scope.launch {
            try {
                val formats = api().audioFormats(s.selectedInput, s.selectedOutput)
                _state.update {
                    it.copy(
                        formats = formats,
                        selectedFormat = if (it.selectedFormat in formats) it.selectedFormat
                        else formats.firstOrNull().orEmpty(),
                    )
                }
            } catch (e: Exception) {
                setMessage("device", e.message ?: "Request failed", error = true)
            }
        }
    }

    fun saveDevices() {
        val s = _state.value
        act("device", "Audio selection saved. Start the repeater to apply it.") {
            it.saveDevices(s.selectedInput, s.selectedOutput, s.selectedFormat)
        }
    }

    fun reload() {
        scope.launch { loadStatic() }
    }

}
