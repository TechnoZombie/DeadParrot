package tz.deadparrot.control

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Plays the service's live monitor stream on this phone; reconnects until cancelled. */
class RemoteAudioPlayer(
    private val api: () -> ApiClient,
    private val volume: StateFlow<Int>,
    private val onStatus: (String?, Boolean) -> Unit,
) {
    suspend fun run() {
        while (currentCoroutineContext().isActive) {
            onStatus("Connecting remote audio…", false)
            try {
                playOnce()
                onStatus("Live audio stream ended. Reconnecting…", true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onStatus(e.message ?: "Live audio failed. Reconnecting…", true)
            }
            delay(3000)
        }
    }

    private suspend fun playOnce() = coroutineScope {
        val api = api()
        val call = api.openLiveAudio()
        val cancelOnStop = launch {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        var track: AudioTrack? = null
        var trackRate = 0
        var trackChannels = 0
        try {
            withContext(Dispatchers.IO) {
                api.readLiveAudioBody(call).use { response ->
                    val stream = response.body?.byteStream() ?: throw ApiException("Live audio unavailable")
                    onStatus("Waiting for detected audio…", false)
                    LiveAudioStream.read(stream) { sampleRate, channels, pcm ->
                        if (track == null || trackRate != sampleRate || trackChannels != channels) {
                            track?.release()
                            track = null
                            track = createTrack(sampleRate, channels).also {
                                it.setVolume(volume.value / 100f)
                                it.play()
                            }
                            trackRate = sampleRate
                            trackChannels = channels
                        }
                        track!!.setVolume(volume.value / 100f)
                        var offset = 0
                        while (offset < pcm.size) {
                            val written = track!!.write(pcm, offset, pcm.size - offset)
                            if (written <= 0) throw ApiException("Audio playback failed ($written).")
                            offset += written
                        }
                        onStatus("Monitoring on host and remote.", false)
                    }
                }
            }
        } finally {
            cancelOnStop.cancel()
            track?.let {
                runCatching { it.pause(); it.flush() }
                it.release()
            }
        }
    }

    private fun createTrack(sampleRate: Int, channels: Int): AudioTrack {
        val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) throw ApiException("Unsupported audio format: $sampleRate Hz, $channels channels.")
        val buffer = maxOf(minBuffer, sampleRate * channels) // about 0.5 s of 16-bit PCM
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(channelMask)
                    .build(),
            )
            .setBufferSizeInBytes(buffer)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }
}
