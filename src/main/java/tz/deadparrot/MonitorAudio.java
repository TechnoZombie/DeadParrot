package tz.deadparrot;

import lombok.extern.slf4j.Slf4j;

import javax.sound.sampled.AudioFormat;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Slf4j
final class MonitorAudio {
    private static final Set<String> unsupportedFormatsLogged = ConcurrentHashMap.newKeySet();
    private static volatile int hostVolume = 100;
    private static volatile Level level = new Level(0, 0);

    private MonitorAudio() {
    }

    static int hostVolume() {
        return hostVolume;
    }

    static void setHostVolume(int volume) {
        if (volume < 0 || volume > 100) {
            throw new IllegalArgumentException("Monitor volume must be between 0 and 100.");
        }
        hostVolume = volume;
    }

    static int level() {
        Level current = level;
        if (!Settings.LIVE_MONITOR_ENABLED
                || System.nanoTime() - current.timestamp() > TimeUnit.MILLISECONDS.toNanos(500)) {
            return 0;
        }
        return current.value();
    }

    static void resetLevel() {
        level = new Level(0, 0);
    }

    static void updateLevel(byte[] audio, int length, AudioFormat format) {
        if (!Settings.LIVE_MONITOR_ENABLED) {
            return;
        }
        try {
            validateFormat(format);
        } catch (IllegalArgumentException e) {
            if (unsupportedFormatsLogged.add(format.toString())) {
                log.warn("Cannot display monitor level: {}", e.getMessage());
            }
            level = new Level(0, System.nanoTime());
            return;
        }
        int bits = format.getSampleSizeInBits();
        int sampleBytes = bits / 8;
        int frameSize = format.getFrameSize();
        double sumSquares = 0;
        int samples = 0;
        double fullScale = (double) (1L << (bits - 1));
        for (int frame = 0; frame + frameSize <= length; frame += frameSize) {
            for (int channel = 0; channel < format.getChannels(); channel++) {
                double sample = readSample(audio, frame + channel * sampleBytes, format) / fullScale;
                sumSquares += sample * sample;
                samples++;
            }
        }
        double rms = samples == 0 ? 0 : Math.sqrt(sumSquares / samples);
        double decibels = rms > 0 ? 20 * Math.log10(rms) : -60;
        int value = (int) Math.round(Math.max(0, Math.min(100, (decibels + 60) * 100 / 60)));
        level = new Level(value, System.nanoTime());
    }

    static byte[] applyHostVolume(byte[] audio, int length, AudioFormat format) {
        int volume = hostVolume;
        if (volume == 100) {
            return audio;
        }
        validateFormat(format);
        byte[] scaled = Arrays.copyOf(audio, length);
        int sampleBytes = format.getSampleSizeInBits() / 8;
        int frameSize = format.getFrameSize();
        for (int frame = 0; frame + frameSize <= length; frame += frameSize) {
            for (int channel = 0; channel < format.getChannels(); channel++) {
                int offset = frame + channel * sampleBytes;
                long sample = readSample(audio, offset, format);
                writeSample(scaled, offset, sample * volume / 100, format);
            }
        }
        return scaled;
    }

    private static void validateFormat(AudioFormat format) {
        int bits = format.getSampleSizeInBits();
        if ((!AudioFormat.Encoding.PCM_SIGNED.equals(format.getEncoding())
                && !AudioFormat.Encoding.PCM_UNSIGNED.equals(format.getEncoding()))
                || (bits != 8 && bits != 16 && bits != 24 && bits != 32)
                || format.getChannels() <= 0 || format.getFrameSize() < (bits / 8) * format.getChannels()) {
            throw new IllegalArgumentException("Unsupported monitor PCM format: " + format);
        }
    }

    private static long readSample(byte[] audio, int offset, AudioFormat format) {
        int bits = format.getSampleSizeInBits();
        int bytes = bits / 8;
        long value = 0;
        for (int i = 0; i < bytes; i++) {
            int index = format.isBigEndian() ? offset + i : offset + bytes - 1 - i;
            value = (value << 8) | (audio[index] & 0xffL);
        }
        long midpoint = 1L << (bits - 1);
        if (AudioFormat.Encoding.PCM_UNSIGNED.equals(format.getEncoding())) {
            return value - midpoint;
        }
        return (value & midpoint) == 0 ? value : value - (1L << bits);
    }

    private static void writeSample(byte[] audio, int offset, long sample, AudioFormat format) {
        int bits = format.getSampleSizeInBits();
        int bytes = bits / 8;
        long value = AudioFormat.Encoding.PCM_UNSIGNED.equals(format.getEncoding())
                ? sample + (1L << (bits - 1)) : sample;
        for (int i = 0; i < bytes; i++) {
            int index = format.isBigEndian() ? offset + bytes - 1 - i : offset + i;
            audio[index] = (byte) (value >>> (i * 8));
        }
    }

    private record Level(int value, long timestamp) {
    }
}
