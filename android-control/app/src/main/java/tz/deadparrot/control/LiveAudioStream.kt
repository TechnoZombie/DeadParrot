package tz.deadparrot.control

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/**
 * Decodes signed 16-bit little-endian PCM. DPAUD001 packets contain sample rate and length;
 * DPAUD002 packets also contain a channel count between those fields.
 */
object LiveAudioStream {
    private val SIGNATURE_V1 = "DPAUD001".toByteArray(Charsets.US_ASCII)
    private val SIGNATURE_V2 = "DPAUD002".toByteArray(Charsets.US_ASCII)
    private const val MAX_PAYLOAD = 1_048_576

    /** Blocks reading [input], calling [onPacket] for each packet, until EOF or an exception. */
    fun read(input: InputStream, onPacket: (sampleRate: Int, channels: Int, pcm: ByteArray) -> Unit) {
        val header = ByteArray(SIGNATURE_V1.size)
        readFully(input, header)
        val hasChannels = when {
            header.contentEquals(SIGNATURE_V1) -> false
            header.contentEquals(SIGNATURE_V2) -> true
            else -> {
                val received = header.joinToString(" ") { "%02X".format(it.toInt() and 0xff) }
                throw IOException("Unrecognized live audio stream (first bytes: $received).")
            }
        }

        val packetHeader = ByteArray(if (hasChannels) 12 else 8)
        while (true) {
            if (!readFully(input, packetHeader, allowCleanEof = true)) return
            val sampleRate = littleEndianInt(packetHeader, 0)
            val channels = if (hasChannels) littleEndianInt(packetHeader, 4) else 1
            val length = littleEndianInt(packetHeader, if (hasChannels) 8 else 4)
            if (sampleRate < 1 || channels !in 1..2 || length < 0 ||
                length > MAX_PAYLOAD || length % (2 * channels) != 0
            ) {
                throw IOException("Invalid live audio packet.")
            }
            val pcm = ByteArray(length)
            readFully(input, pcm)
            onPacket(sampleRate, channels, pcm)
        }
    }

    private fun littleEndianInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)

    /** Returns false only when [allowCleanEof] is set and the stream ended before the first byte. */
    private fun readFully(input: InputStream, buffer: ByteArray, allowCleanEof: Boolean = false): Boolean {
        var read = 0
        while (read < buffer.size) {
            val n = input.read(buffer, read, buffer.size - read)
            if (n < 0) {
                if (allowCleanEof && read == 0) return false
                throw EOFException("Live audio stream ended unexpectedly.")
            }
            read += n
        }
        return true
    }
}
