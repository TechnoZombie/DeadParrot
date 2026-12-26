package tz.deadparrot.control

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import okio.Buffer
import java.io.ByteArrayInputStream

class ApiClientTest {
    private lateinit var server: MockWebServer
    private lateinit var api: ApiClient

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        api = ApiClient("${server.hostName}:${server.port}", "secret")
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun statusParsesAndSendsBearerToken() {
        server.enqueue(
            json(
                """{"state":"RUNNING","active":true,"liveMonitorEnabled":true,"hostMonitorVolume":40,
                "repeaterEnabled":false,"recordingEnabled":true,"recording":true,"listening":true,"error":null}""",
            ),
        )
        val status = api.status()
        assertTrue(status.monitoring)
        assertEquals("Recording", status.recordingStatus)
        assertEquals(40, status.hostMonitorVolume)
        assertEquals(null, status.error)
        val request = server.takeRequest()
        assertEquals("/api/status", request.path)
        assertEquals("Bearer secret", request.getHeader("Authorization"))
    }

    @Test
    fun liveMonitorSendsFormBody() {
        server.enqueue(json("""{"liveMonitorEnabled":true}"""))
        api.setLiveMonitor(true)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/audio/live-monitor", request.path)
        assertEquals("enabled=true", request.body.readUtf8())
    }

    @Test
    fun liveAudioReadsChunkedServerPackets() {
        val packet = Buffer()
            .writeUtf8("DPAUD002")
            .writeIntLe(16000)
            .writeIntLe(2)
            .writeIntLe(4)
            .write(byteArrayOf(1, 0, 2, 0))
        server.enqueue(MockResponse().setChunkedBody(packet, 3))

        val packets = mutableListOf<Triple<Int, Int, List<Byte>>>()
        api.readLiveAudioBody(api.openLiveAudio()).use { response ->
            LiveAudioStream.read(response.body!!.byteStream()) { rate, channels, pcm ->
                packets += Triple(rate, channels, pcm.toList())
            }
        }
        assertEquals(listOf(Triple(16000, 2, listOf<Byte>(1, 0, 2, 0))), packets)
        val request = server.takeRequest()
        assertEquals("/api/audio/live", request.path)
        assertEquals("Bearer secret", request.getHeader("Authorization"))
    }

    @Test
    fun startSendsEmptyJsonObject() {
        server.enqueue(json("""{"accepted":true,"state":"STARTING"}""", 202))
        api.start()
        val request = server.takeRequest()
        assertEquals("{}", request.body.readUtf8())
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
    }

    @Test
    fun errorBodyBecomesMessage() {
        server.enqueue(MockResponse().setResponseCode(409).setBody("Stop the repeater before probing audio formats."))
        val e = assertThrows(ApiException::class.java) { api.runAudioProbe() }
        assertEquals("Stop the repeater before probing audio formats.", e.message)
        assertEquals(409, e.code)
    }

    @Test
    fun unauthorizedHasHelpfulMessage() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("Authentication required."))
        val e = assertThrows(ApiException::class.java) { api.status() }
        assertTrue(e.message!!.contains("token"))
    }

    @Test
    fun saveOptionsOnlyChangesOperationModes() {
        server.enqueue(json("""{"saved":true}"""))
        api.saveOptions(Options(spyMode = true))
        val form = server.takeRequest().body.readUtf8().split("&").associate { it.substringBefore("=") to it.substringAfter("=") }
        assertEquals(3, form.size)
        assertEquals("true", form["spyMode"])
        assertFalse(form["markerMode"].toBoolean())
    }

    @Test
    fun settingsParseAndSaveTheCurrentWebFields() {
        server.enqueue(json("""{
            "spyMode":true,"markerMode":false,"keepRecordings":true,"printSettings":true,
            "darkMode":false,"openOSRecordingSettings":false,"easterEgg":false,
            "soundDetectionSensitivity":5000,"silenceThreshold":500,"silenceDurationMs":1500,
            "maxRecordingTimeMs":180000,"markerTime":300000,"playMarker":true,
            "customMarker":true,"recordingDestination":"Desktop",
            "defaults":{"markerTime":300000,"playMarker":false}
        }"""))
        val settings = api.options()
        server.takeRequest()
        assertEquals("Desktop", settings.recordingDestination)
        assertTrue(settings.customMarker)
        assertEquals("300000", settings.defaults["markerTime"])

        server.enqueue(json("""{"saved":true}"""))
        api.saveSettings(settings.copy(silenceThreshold = "34"), "AQID")
        val form = server.takeRequest().body.readUtf8().split("&")
            .associate { it.substringBefore("=") to it.substringAfter("=") }
        assertEquals("34", form["silenceThreshold"])
        assertEquals("AQID", form["markerAudio"])
        assertEquals("true", form["playMarker"])
        assertFalse(form.containsKey("spyMode"))

        server.enqueue(json("""{"saved":true}"""))
        api.saveSettings(settings, "")
        assertTrue(server.takeRequest().body.readUtf8().contains("markerAudio="))
        server.enqueue(json("""{"saved":true}"""))
        api.saveSettings(settings)
        assertFalse(server.takeRequest().body.readUtf8().contains("markerAudio="))
    }

    @Test
    fun settingsRejectInvalidNumbersBeforeSending() {
        val valid = Options(
            soundDetectionSensitivity = "0", silenceThreshold = "32768", silenceDurationMs = "1",
            maxRecordingTimeMs = "2147483647", markerTime = "1",
        )
        assertEquals("32768", valid.settingsForm()["silenceThreshold"])
        for (invalid in listOf(
            valid.copy(soundDetectionSensitivity = "32768"),
            valid.copy(silenceThreshold = "-1"),
            valid.copy(silenceDurationMs = "0"),
            valid.copy(maxRecordingTimeMs = "2147483648"),
            valid.copy(markerTime = ""),
        )) {
            assertThrows(ApiException::class.java) { api.saveSettings(invalid) }
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun markerUploadUsesUrlSafeEncodingAndEnforcesSizeLimit() {
        assertEquals("-_8", ApiClient.encodeMarkerAudio(ByteArrayInputStream(byteArrayOf(0xfb.toByte(), 0xff.toByte()))))
        assertThrows(ApiException::class.java) { ApiClient.encodeMarkerAudio(ByteArrayInputStream(byteArrayOf())) }
        assertTrue(ApiClient.encodeMarkerAudio(ByteArrayInputStream(ByteArray(10 * 1024 * 1024))).isNotEmpty())
        assertThrows(ApiException::class.java) {
            ApiClient.encodeMarkerAudio(ByteArrayInputStream(ByteArray(10 * 1024 * 1024 + 1)))
        }
    }

    @Test
    fun monitoringDoesNotDependOnRepeaterMode() {
        val monitorOnly = ApiClient.parseStatus(org.json.JSONObject(
            """{"state":"RUNNING","active":true,"liveMonitorEnabled":true,"repeaterEnabled":false}""",
        ))
        assertTrue(monitorOnly.monitoring)
        assertFalse(monitorOnly.copy(liveMonitorEnabled = false).monitoring)
        assertFalse(monitorOnly.copy(active = false).monitoring)
        assertFalse(monitorOnly.copy(state = "FAILED").monitoring)
    }

    @Test
    fun recordingStatusDistinguishesOffIdleAndRecording() {
        val enabled = ApiClient.parseStatus(org.json.JSONObject(
            """{"state":"RUNNING","active":true,"recordingEnabled":true,"recording":false}""",
        ))
        assertEquals("Idle", enabled.recordingStatus)
        assertEquals("Recording", enabled.copy(recording = true).recordingStatus)
        assertEquals("Off", enabled.copy(recordingEnabled = false).recordingStatus)
        assertEquals("Off", enabled.copy(active = false).recordingStatus)
        assertEquals("Off", enabled.copy(state = "FAILED").recordingStatus)
    }

    @Test
    fun baseUrlNormalization() {
        assertEquals("http://192.168.1.5:8765/", ApiClient.normalizeBaseUrl("192.168.1.5:8765").toString())
        assertThrows(ApiException::class.java) { ApiClient.normalizeBaseUrl("  ") }
    }
}
