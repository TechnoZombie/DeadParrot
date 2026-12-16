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
    private static final String DEFAULT_INPUT = "";
    private static volatile Map<String, List<AudioFormat>> supportedFormats = Map.of();

    public static void main(String[] args) {
        probeAudioFormats();
    }

    public static synchronized void probeAudioFormats() {
        Map<String, List<AudioFormat>> discoveredFormats = new LinkedHashMap<>();
        Mixer.Info[] mixers;
        try {
            mixers = AudioSystem.getMixerInfo();
        } catch (RuntimeException e) {
            supportedFormats = Map.of();
            log.error("Unable to enumerate audio mixers for format probing.", e);
            return;
        }

        for (Mixer.Info mixerInfo : mixers) {
            try {
                List<AudioFormat> formats = probeMixer(AudioSystem.getMixer(mixerInfo), mixerInfo.getName());
                discoveredFormats.put(mixerInfo.getName(), formats);
            } catch (RuntimeException e) {
                log.warn("Unable to probe audio mixer {}: {}", mixerInfo.getName(), e.getMessage());
            }
        }

        try {
            discoveredFormats.put(DEFAULT_INPUT, probeMixer(AudioSystem.getMixer(null), "System default"));
        } catch (RuntimeException e) {
            log.warn("Unable to probe the system default input device: {}", e.getMessage());
        }

        Map<String, List<AudioFormat>> immutableFormats = new LinkedHashMap<>();
        discoveredFormats.forEach((name, formats) -> immutableFormats.put(name, List.copyOf(formats)));
        supportedFormats = Collections.unmodifiableMap(immutableFormats);
        log.info("Audio format probe completed for {} input device(s).", discoveredFormats.size());
    }

    public static List<AudioFormat> getSupportedFormats(String inputDeviceName) {
        String key = inputDeviceName == null ? DEFAULT_INPUT : inputDeviceName;
        return supportedFormats.getOrDefault(key, List.of());
    }

    private static List<AudioFormat> probeMixer(Mixer mixer, String mixerName) {
        List<AudioFormat> formats = new ArrayList<>();
        List<String> formatLabels = new ArrayList<>();
        boolean hasInputLine = false;
        for (Line.Info lineInfo : mixer.getTargetLineInfo()) {
            if (!TargetDataLine.class.isAssignableFrom(lineInfo.getLineClass())) {
                continue;
            }
            hasInputLine = true;
            for (AudioFormat format : AudioDeviceManager.getCommonFormats()) {
                TargetDataLine line = null;
                try {
                    line = (TargetDataLine) mixer.getLine(lineInfo);
                    line.open(format);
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
        if (hasInputLine && formats.isEmpty()) {
            log.info("No probed audio formats are supported on {}.", mixerName);
        }
        return formats;
    }

}
