package tz.deadparrot.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException

class LiveAudioStreamTest {
    private fun le(value: Int) = byteArrayOf(
        value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte(),
    )

    private data class Packet(val rate: Int, val channels: Int, val pcm: ByteArray)

    private fun stream(vararg packets: Packet, header: String = "DPAUD001"): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(header.toByteArray())
        packets.forEach { (rate, channels, pcm) ->
            out.write(le(rate))
            if (header == "DPAUD002") out.write(le(channels))
            out.write(le(pcm.size))
            out.write(pcm)
        }
        return out.toByteArray()
    }

    @Test
    fun decodesLegacyMonoPackets() {
        val received = mutableListOf<Packet>()
        val data = stream(Packet(8000, 1, ByteArray(4)), Packet(48000, 1, ByteArray(6)))
        LiveAudioStream.read(ByteArrayInputStream(data)) { rate, channels, pcm ->
            received += Packet(rate, channels, pcm)
        }
        assertEquals(listOf(8000 to 4, 48000 to 6), received.map { it.rate to it.pcm.size })
        assertEquals(listOf(1, 1), received.map { it.channels })
    }

    @Test
    fun decodesVersionTwoMonoAndStereoAcrossShortReads() {
        val mono = byteArrayOf(1, 2)
        val stereo = byteArrayOf(3, 4, 5, 6, 7, 8, 9, 10)
        val data = stream(Packet(8000, 1, mono), Packet(48000, 2, stereo), header = "DPAUD002")
        val input = object : ByteArrayInputStream(data) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(len, 1))
        }
        val received = mutableListOf<Triple<Int, Int, List<Byte>>>()
        LiveAudioStream.read(input) { rate, channels, pcm -> received += Triple(rate, channels, pcm.toList()) }
        assertEquals(listOf(Triple(8000, 1, mono.toList()), Triple(48000, 2, stereo.toList())), received)
    }

    @Test
    fun rejectsBadSignature() {
        val error = assertThrows(IOException::class.java) {
            LiveAudioStream.read(ByteArrayInputStream(stream(header = "NOTAUDIO"))) { _, _, _ -> }
        }
        assertTrue(error.message!!.contains("4E 4F 54 41 55 44 49 4F"))
    }

    @Test
    fun rejectsOddPayloadLength() {
        assertThrows(IOException::class.java) {
            LiveAudioStream.read(ByteArrayInputStream(stream(Packet(8000, 1, ByteArray(3))))) { _, _, _ -> }
        }
    }

    @Test
    fun rejectsInvalidVersionTwoChannelsAndIncompleteStereoFrames() {
        for (packet in listOf(Packet(8000, 0, byteArrayOf()), Packet(8000, 3, byteArrayOf()), Packet(8000, 2, ByteArray(2)))) {
            assertThrows(IOException::class.java) {
                LiveAudioStream.read(ByteArrayInputStream(stream(packet, header = "DPAUD002"))) { _, _, _ -> }
            }
        }
    }

    @Test
    fun truncatedVersionTwoHeaderOrPayloadIsAnError() {
        val full = stream(Packet(8000, 2, ByteArray(8)), header = "DPAUD002")
        for (length in listOf(10, full.size - 1)) {
            assertThrows(EOFException::class.java) {
                LiveAudioStream.read(ByteArrayInputStream(full.copyOf(length))) { _, _, _ -> }
            }
        }
    }
}
