package tz.deadparrot;

import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioFormat;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class LiveAudioBroadcasterTest {
    @Test
    void stereoAudioIsPreservedForSubscribers() throws Exception {
        byte[] stereo = {(byte) 0x00, (byte) 0x80, (byte) 0xff, (byte) 0x7f};
        try (LiveAudioBroadcaster.Subscription subscription =
                     LiveAudioBroadcaster.getInstance().subscribe()) {
            LiveAudioBroadcaster.getInstance().publish(
                    stereo, stereo.length, new AudioFormat(48000, 16, 2, true, false));

            LiveAudioBroadcaster.AudioPacket packet =
                    subscription.poll(1, TimeUnit.SECONDS);
            assertNotNull(packet);
            assertEquals(48000, packet.sampleRate());
            assertEquals(2, packet.channels());
            assertArrayEquals(stereo, packet.pcm16());
        }
    }

    @Test
    void monoAudioIsPreservedForSubscribers() throws Exception {
        byte[] mono = {(byte) 0x34, (byte) 0x12};
        try (LiveAudioBroadcaster.Subscription subscription =
                     LiveAudioBroadcaster.getInstance().subscribe()) {
            LiveAudioBroadcaster.getInstance().publish(
                    mono, mono.length, new AudioFormat(16000, 16, 1, true, false));

            LiveAudioBroadcaster.AudioPacket packet =
                    subscription.poll(1, TimeUnit.SECONDS);
            assertNotNull(packet);
            assertEquals(16000, packet.sampleRate());
            assertEquals(1, packet.channels());
            assertArrayEquals(mono, packet.pcm16());
        }
    }
}
