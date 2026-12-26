package tz.deadparrot.control

import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Base64
import java.util.concurrent.TimeUnit

class ApiException(message: String, val code: Int = 0) : IOException(message)

data class Status(
    val state: String = "UNKNOWN",
    val active: Boolean = false,
    val liveMonitorEnabled: Boolean = false,
    val hostMonitorVolume: Int = 100,
    val repeaterEnabled: Boolean = false,
    val recordingEnabled: Boolean = false,
    val recording: Boolean = false,
    val listening: Boolean = false,
    val error: String? = null,
) {
    val transitioning get() = state == "STARTING" || state == "STOPPING"
    val failed get() = state == "FAILED"
    val monitoring get() = active && !failed && liveMonitorEnabled
    val recordingStatus get() = when {
        !active || failed || !recordingEnabled -> "Off"
        recording -> "Recording"
        else -> "Idle"
    }
}

data class Devices(
    val inputs: List<String>,
    val outputs: List<String>,
    val selectedInput: String?,
    val selectedOutput: String?,
    val selectedFormat: String?,
)

data class Options(
    val spyMode: Boolean = false,
    val markerMode: Boolean = false,
    val keepRecordings: Boolean = false,
    val printSettings: Boolean = false,
    val openOSRecordingSettings: Boolean = false,
    val easterEgg: Boolean = false,
    val darkMode: Boolean = true,
    val soundDetectionSensitivity: String = "",
    val silenceThreshold: String = "",
    val silenceDurationMs: String = "",
    val maxRecordingTimeMs: String = "",
    val markerTime: String = "",
    val playMarker: Boolean = false,
    val customMarker: Boolean = false,
    val recordingDestination: String = "",
    val defaults: Map<String, String> = emptyMap(),
) {
    fun modesForm(): Map<String, String> = mapOf(
        "spyMode" to spyMode.toString(),
        "markerMode" to markerMode.toString(),
        "keepRecordings" to keepRecordings.toString(),
    )

    fun settingsForm(markerAudio: String? = null): Map<String, String> {
        val numbers = listOf(
            Triple("soundDetectionSensitivity", soundDetectionSensitivity, 0..32767),
            Triple("silenceThreshold", silenceThreshold, 0..32768),
            Triple("silenceDurationMs", silenceDurationMs, 1..Int.MAX_VALUE),
            Triple("maxRecordingTimeMs", maxRecordingTimeMs, 1..Int.MAX_VALUE),
            Triple("markerTime", markerTime, 1..Int.MAX_VALUE),
        )
        val form = mutableMapOf(
            "printSettings" to printSettings.toString(),
            "openOSRecordingSettings" to openOSRecordingSettings.toString(),
            "easterEgg" to easterEgg.toString(),
            "darkMode" to darkMode.toString(),
            "playMarker" to playMarker.toString(),
        )
        for ((key, text, range) in numbers) {
            val value = text.toIntOrNull()
            if (value == null || value !in range) throw ApiException("Invalid value for $key.")
            form[key] = value.toString()
        }
        if (markerAudio != null) form["markerAudio"] = markerAudio
        return form
    }
}

/** Thin client for the DeadParrot web control API (the same one the browser UI uses). */
class ApiClient(baseUrl: String, private val token: String) {
    private val base = normalizeBaseUrl(baseUrl)

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    // No read timeout: the server only sends data while audio is being detected.
    private val streamHttp = http.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun request(path: String): Request.Builder {
        val url = base.resolve(path) ?: throw ApiException("Invalid server address.")
        val builder = Request.Builder().url(url)
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        return builder
    }

    private fun execute(builder: Request.Builder): String {
        val response = try {
            http.newCall(builder.build()).execute()
        } catch (e: IOException) {
            throw ApiException(e.message ?: "Service unavailable")
        }
        response.use { return readBody(it) }
    }

    private fun readBody(response: Response): String {
        val text = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
            val message = when {
                response.code == 401 -> "Authentication required. Check the access token."
                text.isBlank() -> "HTTP ${response.code}"
                else -> text
            }
            throw ApiException(message, response.code)
        }
        return text
    }

    private fun get(path: String) = execute(request(path).get())

    private fun postForm(path: String, form: Map<String, String>): String {
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        return execute(request(path).post(body))
    }

    private fun postEmptyJson(path: String) =
        execute(request(path).post("{}".toRequestBody("application/json".toMediaType())))

    fun status(): Status = parseStatus(JSONObject(get("api/status")))

    fun monitorLevel(): Int = JSONObject(get("api/audio/monitor-level")).optInt("level", 0)

    fun logs(): List<String> = parseStringArray(JSONObject(get("api/logs")).optJSONArray("entries"))

    fun options(): Options = parseOptions(JSONObject(get("api/settings")))

    fun devices(): Devices = parseDevices(JSONObject(get("api/devices")))

    fun audioFormats(input: String, output: String): List<String> {
        val url = base.resolve("api/audio-formats")!!.newBuilder()
            .addQueryParameter("input", input)
            .addQueryParameter("output", output)
            .build()
        val builder = Request.Builder().url(url)
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        return parseStringArray(JSONObject(execute(builder)).optJSONArray("audioFormats"))
    }

    fun start() = postEmptyJson("api/start")
    fun stop() = postEmptyJson("api/stop")
    fun clearLogs() = postEmptyJson("api/logs/clear")
    fun runAudioProbe() = postEmptyJson("api/audio/probe")
    fun openPlaybackSettings() = postEmptyJson("api/audio/playback-settings")
    fun openRecordingSettings() = postEmptyJson("api/audio/recording-settings")

    fun setLiveMonitor(enabled: Boolean) =
        postForm("api/audio/live-monitor", mapOf("enabled" to enabled.toString()))

    fun setHostVolume(volume: Int) =
        postForm("api/audio/monitor-volume", mapOf("volume" to volume.coerceIn(0, 100).toString()))

    fun saveOptions(options: Options) = postForm("api/settings", options.modesForm())

    fun saveSettings(options: Options, markerAudio: String? = null) =
        postForm("api/settings", options.settingsForm(markerAudio))

    fun saveDevices(input: String, output: String, format: String) {
        val form = mutableMapOf("input" to input, "output" to output)
        if (format.isNotBlank()) form["format"] = format
        postForm("api/audio-devices", form)
    }

    /** Opens the live PCM stream. The caller owns the returned response and must close it. */
    fun openLiveAudio(): okhttp3.Call = streamHttp.newCall(request("api/audio/live").get().build())

    fun readLiveAudioBody(call: okhttp3.Call): Response {
        val response = try {
            call.execute()
        } catch (e: IOException) {
            throw ApiException(e.message ?: "Live audio unavailable")
        }
        if (!response.isSuccessful) {
            response.use { readBody(it) }
        }
        return response
    }

    companion object {
        fun encodeMarkerAudio(input: InputStream): String {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > 10 * 1024 * 1024) {
                    throw ApiException("Marker WAV must be at most 10 MiB.")
                }
                output.write(buffer, 0, count)
            }
            val bytes = output.toByteArray()
            if (bytes.isEmpty()) throw ApiException("Select a non-empty PCM WAV file.")
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        fun normalizeBaseUrl(input: String): okhttp3.HttpUrl {
            var text = input.trim()
            if (text.isEmpty()) throw ApiException("Enter the DeadParrot service address.")
            if (!text.contains("://")) text = "http://$text"
            if (!text.endsWith("/")) text += "/"
            return text.toHttpUrlOrNull() ?: throw ApiException("Invalid server address.")
        }

        fun parseStatus(json: JSONObject) = Status(
            state = json.optString("state", "UNKNOWN"),
            active = json.optBoolean("active"),
            liveMonitorEnabled = json.optBoolean("liveMonitorEnabled"),
            hostMonitorVolume = json.optInt("hostMonitorVolume", 100),
            repeaterEnabled = json.optBoolean("repeaterEnabled"),
            recordingEnabled = json.optBoolean("recordingEnabled"),
            recording = json.optBoolean("recording"),
            listening = json.optBoolean("listening"),
            error = if (json.isNull("error")) null else json.optString("error"),
        )

        fun parseOptions(json: JSONObject) = Options(
            spyMode = json.optBoolean("spyMode"),
            markerMode = json.optBoolean("markerMode"),
            keepRecordings = json.optBoolean("keepRecordings"),
            printSettings = json.optBoolean("printSettings"),
            openOSRecordingSettings = json.optBoolean("openOSRecordingSettings"),
            easterEgg = json.optBoolean("easterEgg"),
            darkMode = json.optBoolean("darkMode", true),
            soundDetectionSensitivity = json.optString("soundDetectionSensitivity", ""),
            silenceThreshold = json.optString("silenceThreshold", ""),
            silenceDurationMs = json.optString("silenceDurationMs", ""),
            maxRecordingTimeMs = json.optString("maxRecordingTimeMs", ""),
            markerTime = json.optString("markerTime", ""),
            playMarker = json.optBoolean("playMarker"),
            customMarker = json.optBoolean("customMarker"),
            recordingDestination = json.optString("recordingDestination", ""),
            defaults = json.optJSONObject("defaults")?.let { defaults ->
                defaults.keys().asSequence().associateWith { defaults.get(it).toString() }
            } ?: emptyMap(),
        )

        fun parseDevices(json: JSONObject) = Devices(
            inputs = parseStringArray(json.optJSONArray("inputDevices")),
            outputs = parseStringArray(json.optJSONArray("outputDevices")),
            selectedInput = json.optString("selectedInputDevice").takeIf { !json.isNull("selectedInputDevice") },
            selectedOutput = json.optString("selectedOutputDevice").takeIf { !json.isNull("selectedOutputDevice") },
            selectedFormat = json.optString("selectedAudioFormat").takeIf { !json.isNull("selectedAudioFormat") },
        )

        private fun parseStringArray(array: JSONArray?): List<String> =
            if (array == null) emptyList() else List(array.length()) { array.getString(it) }
    }
}
