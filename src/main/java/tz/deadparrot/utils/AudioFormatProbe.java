package tz.deadparrot.utils;

import lombok.extern.slf4j.Slf4j;

import javax.sound.sampled.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AudioFormatProbe
 * Utility class that will return which audio formats the computer supports.
 */

@Slf4j
public class AudioFormatProbe {
    private static final String DEFAULT_DEVICE = "";
    private static volatile Map<String, List<AudioFormat>> supportedInputFormats = Map.of();
    private static volatile Map<String, List<AudioFormat>> supportedOutputFormats = Map.of();

    public static void main(String[] args) {
        probeAudioFormats();
    }

    public static synchronized void probeAudioFormats() {
        Map<String, List<AudioFormat>> discoveredInputFormats = new LinkedHashMap<>();
        Map<String, List<AudioFormat>> discoveredOutputFormats = new LinkedHashMap<>();
        Mixer.Info[] mixers;
        try {
            mixers = AudioSystem.getMixerInfo();
        } catch (RuntimeException e) {
            supportedInputFormats = Map.of();
            supportedOutputFormats = Map.of();
            log.error("Unable to enumerate audio mixers for format probing.", e);
            return;
        }

        for (Mixer.Info mixerInfo : mixers) {
            try {
                Mixer mixer = AudioSystem.getMixer(mixerInfo);
                discoveredInputFormats.put(mixerInfo.getName(),
                        probeMixer(mixer, mixerInfo.getName(), TargetDataLine.class));
                discoveredOutputFormats.put(mixerInfo.getName(),
                        probeMixer(mixer, mixerInfo.getName(), SourceDataLine.class));
            } catch (RuntimeException e) {
                log.warn("Unable to probe audio mixer {}: {}", mixerInfo.getName(), e.getMessage());
            }
        }

        discoveredInputFormats.put(DEFAULT_DEVICE,
                probeDefaultLines("System default input", TargetDataLine.class));
        discoveredOutputFormats.put(DEFAULT_DEVICE,
                probeDefaultLines("System default output", SourceDataLine.class));

        supportedInputFormats = immutableCopy(discoveredInputFormats);
        supportedOutputFormats = immutableCopy(discoveredOutputFormats);
        log.info("Audio format probe completed for {} audio device(s).",
                Math.max(discoveredInputFormats.size(), discoveredOutputFormats.size()));
    }

    public static List<AudioFormat> getSupportedFormats(String inputDeviceName) {
        String key = inputDeviceName == null ? DEFAULT_DEVICE : inputDeviceName;
        return supportedInputFormats.getOrDefault(key, List.of());
    }

    public static List<AudioFormat> getCompatibleFormats(String inputDeviceName, String outputDeviceName) {
        String inputKey = inputDeviceName == null ? DEFAULT_DEVICE : inputDeviceName;
        String outputKey = outputDeviceName == null ? DEFAULT_DEVICE : outputDeviceName;
        List<AudioFormat> outputFormats = supportedOutputFormats.getOrDefault(outputKey, List.of());
        List<String> outputLabels = outputFormats.stream()
                .map(AudioDeviceManager::formatToString)
                .toList();
        return supportedInputFormats.getOrDefault(inputKey, List.of()).stream()
                .filter(format -> outputLabels.contains(AudioDeviceManager.formatToString(format)))
                .toList();
    }

    private static Map<String, List<AudioFormat>> immutableCopy(Map<String, List<AudioFormat>> formats) {
        Map<String, List<AudioFormat>> copy = new LinkedHashMap<>();
        formats.forEach((name, supported) -> copy.put(name, List.copyOf(supported)));
        return Collections.unmodifiableMap(copy);
    }

    static List<AudioFormat> probeDefaultLines(
            String lineName, Class<? extends DataLine> lineClass) {
        List<AudioFormat> formats = new ArrayList<>();
        List<String> formatLabels = new ArrayList<>();
        for (AudioFormat format : AudioDeviceManager.getCommonFormats()) {
            DataLine line = null;
            try {
                DataLine.Info formatInfo = new DataLine.Info(lineClass, format);
                if (!AudioSystem.isLineSupported(formatInfo)) {
                    continue;
                }
                line = (DataLine) AudioSystem.getLine(formatInfo);
                if (line instanceof TargetDataLine targetLine) {
                    targetLine.open(format);
                } else if (line instanceof SourceDataLine sourceLine) {
                    sourceLine.open(format);
                } else {
                    continue;
                }
                String formatLabel = AudioDeviceManager.formatToString(format);
                if (!formatLabels.contains(formatLabel)) {
                    formats.add(format);
                    formatLabels.add(formatLabel);
                }
                log.info("Supported audio format on {}: {}", lineName, format);
            } catch (Exception e) {
                log.debug("Audio format {} not supported on {}: {}", format, lineName, e.getMessage());
            } finally {
                if (line != null && line.isOpen()) {
                    try {
                        line.close();
                    } catch (RuntimeException e) {
                        log.warn("Unable to close default audio line for {}: {}", lineName, e.getMessage());
                    }
                }
            }
        }
        return List.copyOf(formats);
    }

    private static List<AudioFormat> probeMixer(
            Mixer mixer, String mixerName, Class<? extends DataLine> lineClass) {
        List<AudioFormat> formats = new ArrayList<>();
        List<String> formatLabels = new ArrayList<>();
        Line.Info[] lineInfos = lineClass == TargetDataLine.class
                ? mixer.getTargetLineInfo()
                : mixer.getSourceLineInfo();
        for (Line.Info lineInfo : lineInfos) {
            if (!lineClass.isAssignableFrom(lineInfo.getLineClass())) {
                continue;
            }
            for (AudioFormat format : AudioDeviceManager.getCommonFormats()) {
                DataLine line = null;
                try {
                    DataLine.Info formatInfo = new DataLine.Info(lineClass, format);
                    if (!mixer.isLineSupported(formatInfo)) {
                        continue;
                    }
                    line = (DataLine) mixer.getLine(formatInfo);
                    if (line instanceof TargetDataLine targetLine) {
                        targetLine.open(format);
                    } else if (line instanceof SourceDataLine sourceLine) {
                        sourceLine.open(format);
                    } else {
                        continue;
                    }
                    String formatLabel = AudioDeviceManager.formatToString(format);
                    if (!formatLabels.contains(formatLabel)) {
                        formats.add(format);
                        formatLabels.add(formatLabel);
                    }
                    log.info("Supported audio format on {}: {}", mixerName, format);
                } catch (Exception e) {
                    log.debug("Audio format {} not supported on {}: {}", format, mixerName, e.getMessage());
                } finally {
                    if (line != null && line.isOpen()) {
                        try {
                            line.close();
                        } catch (RuntimeException e) {
                            log.warn("Unable to close audio line for {}: {}", mixerName, e.getMessage());
                        }
                    }
                }
            }
        }
        if (formats.isEmpty()) {
            log.info("No probed {} formats are supported on {}.", lineClass.getSimpleName(), mixerName);
        }
        return formats;
    }

}
