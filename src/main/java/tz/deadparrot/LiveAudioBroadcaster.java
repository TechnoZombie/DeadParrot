package tz.deadparrot;

import lombok.extern.slf4j.Slf4j;

import javax.sound.sampled.AudioFormat;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.TimeUnit;

@Slf4j
public final class LiveAudioBroadcaster {
    public static final byte[] STREAM_HEADER = {'D', 'P', 'A', 'U', 'D', '0', '0', '2'};

    private static final LiveAudioBroadcaster INSTANCE = new LiveAudioBroadcaster();
    private static final int MAX_QUEUED_PACKETS = 12;

    private final Set<Subscription> subscriptions = new CopyOnWriteArraySet<>();
    private final Set<String> unsupportedFormatsLogged = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private LiveAudioBroadcaster() {
    }

    public static LiveAudioBroadcaster getInstance() {
        return INSTANCE;
    }

    public Subscription subscribe() {
        Subscription subscription = new Subscription();
        subscriptions.add(subscription);
        return subscription;
    }

    public void publish(byte[] audio, int length, AudioFormat format) {
        if (subscriptions.isEmpty()) {
            return;
        }

        Pcm16 pcm = toPcm16(audio, length, format);
        if (pcm == null || pcm.pcm().length == 0) {
            return;
        }

        AudioPacket packet = new AudioPacket(Math.round(format.getSampleRate()), pcm.channels(), pcm.pcm());
        for (Subscription subscription : subscriptions) {
            subscription.offer(packet);
        }
    }

    private Pcm16 toPcm16(byte[] audio, int length, AudioFormat format) {
        AudioFormat.Encoding encoding = format.getEncoding();
        int bitsPerSample = format.getSampleSizeInBits();
        int sampleBytes = bitsPerSample / 8;
        int channels = format.getChannels();
        int frameSize = format.getFrameSize();
        if ((!AudioFormat.Encoding.PCM_SIGNED.equals(encoding)
                && !AudioFormat.Encoding.PCM_UNSIGNED.equals(encoding))
                || (bitsPerSample != 8 && bitsPerSample != 16 && bitsPerSample != 24 && bitsPerSample != 32)
                || sampleBytes * channels > frameSize || frameSize <= 0 || channels <= 0) {
            String key = format.toString();
            if (unsupportedFormatsLogged.add(key)) {
                log.warn("Browser live audio does not support the selected PCM format: {}", format);
            }
            return null;
        }

        int frames = length / frameSize;
        if (channels == 1) {
            byte[] pcm = new byte[frames * 2];
            for (int frame = 0; frame < frames; frame++) {
                int sample = decodeSample(audio, frame * frameSize, bitsPerSample,
                        format.isBigEndian(), encoding);
                pcm[frame * 2] = (byte) sample;
                pcm[frame * 2 + 1] = (byte) (sample >>> 8);
            }
            return new Pcm16(1, pcm);
        }

        if (channels == 2) {
            byte[] pcm = new byte[frames * 4];
            for (int frame = 0; frame < frames; frame++) {
                int frameOffset = frame * frameSize;
                for (int channel = 0; channel < 2; channel++) {
                    int sample = decodeSample(audio, frameOffset + channel * sampleBytes,
                            bitsPerSample, format.isBigEndian(), encoding);
                    int outputOffset = frame * 4 + channel * 2;
                    pcm[outputOffset] = (byte) sample;
                    pcm[outputOffset + 1] = (byte) (sample >>> 8);
                }
            }
            return new Pcm16(2, pcm);
        }

        byte[] monoPcm = new byte[frames * 2];
        for (int frame = 0; frame < frames; frame++) {
            long sum = 0;
            int frameOffset = frame * frameSize;
            for (int channel = 0; channel < channels; channel++) {
                int sampleOffset = frameOffset + channel * sampleBytes;
                sum += decodeSample(audio, sampleOffset, bitsPerSample, format.isBigEndian(), encoding);
            }
            int monoSample = (int) (sum / channels);
            monoPcm[frame * 2] = (byte) monoSample;
            monoPcm[frame * 2 + 1] = (byte) (monoSample >>> 8);
        }
        return new Pcm16(1, monoPcm);
    }

    private record Pcm16(int channels, byte[] pcm) {
    }

    private int decodeSample(byte[] audio, int offset, int bits, boolean bigEndian,
                             AudioFormat.Encoding encoding) {
        int sampleBytes = bits / 8;
        long value = 0;
        if (bigEndian) {
            for (int i = 0; i < sampleBytes; i++) {
                value = (value << 8) | (audio[offset + i] & 0xffL);
            }
        } else {
            for (int i = sampleBytes - 1; i >= 0; i--) {
                value = (value << 8) | (audio[offset + i] & 0xffL);
            }
        }

        long midpoint = 1L << (bits - 1);
        if (AudioFormat.Encoding.PCM_UNSIGNED.equals(encoding)) {
            value -= midpoint;
        } else if ((value & midpoint) != 0) {
            value -= 1L << bits;
        }
        return bits >= 16
                ? (int) (value >> (bits - 16))
                : (int) (value << (16 - bits));
    }

    public final class Subscription implements AutoCloseable {
        private final ArrayBlockingQueue<AudioPacket> packets = new ArrayBlockingQueue<>(MAX_QUEUED_PACKETS);
        private volatile boolean closed;

        private void offer(AudioPacket packet) {
            if (closed) {
                return;
            }
            if (!packets.offer(packet)) {
                packets.poll();
                packets.offer(packet);
            }
        }

        public AudioPacket poll(long timeout, TimeUnit unit) throws InterruptedException {
            return packets.poll(timeout, unit);
        }

        @Override
        public void close() {
            closed = true;
            subscriptions.remove(this);
            packets.clear();
        }
    }

    public record AudioPacket(int sampleRate, int channels, byte[] pcm16) {
    }
}
