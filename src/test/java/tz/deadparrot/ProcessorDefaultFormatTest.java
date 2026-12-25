package tz.deadparrot;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tz.deadparrot.utils.AudioFormatProbe;
import tz.deadparrot.utils.AudioDeviceManager;

import javax.sound.sampled.AudioFormat;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ProcessorDefaultFormatTest {
    private Map<String, List<AudioFormat>> originalInputFormats;
    private Map<String, List<AudioFormat>> originalOutputFormats;

    @BeforeEach
    void preserveProbeFormats() throws Exception {
        originalInputFormats = getProbeFormats("supportedInputFormats");
        originalOutputFormats = getProbeFormats("supportedOutputFormats");
    }

    @AfterEach
    void restoreProbeFormats() throws Exception {
        setProbeFormats("supportedInputFormats", originalInputFormats);
        setProbeFormats("supportedOutputFormats", originalOutputFormats);
    }

    @Test
    void defaultFormatUsesInputAndSelectedOutputIntersection() throws Exception {
        AudioFormat shared = new AudioFormat(44100f, 16, 2, true, false);
        AudioFormat inputOnly = new AudioFormat(48000f, 16, 2, true, false);
        AudioFormat outputOnly = new AudioFormat(44100f, 24, 2, true, false);

        setProbeFormats("supportedInputFormats",
                Map.of("input", List.of(inputOnly, shared)));
        setProbeFormats("supportedOutputFormats",
                Map.of("output", List.of(outputOnly, shared)));

        AudioDeviceManager.AudioDevice input =
                new AudioDeviceManager.AudioDevice("input", null);
        AudioDeviceManager.AudioDevice output =
                new AudioDeviceManager.AudioDevice("output", null);

        assertEquals(shared,
                Processor.chooseDefaultAudioFormat(input, output));
    }

    @Test
    void defaultFormatIsNullWhenInputAndOutputHaveNoIntersection() throws Exception {
        AudioFormat inputOnly = new AudioFormat(48000f, 16, 2, true, false);
        AudioFormat outputOnly = new AudioFormat(44100f, 16, 2, true, false);

        setProbeFormats("supportedInputFormats",
                Map.of("input", List.of(inputOnly)));
        setProbeFormats("supportedOutputFormats",
                Map.of("output", List.of(outputOnly)));

        AudioDeviceManager.AudioDevice input =
                new AudioDeviceManager.AudioDevice("input", null);
        AudioDeviceManager.AudioDevice output =
                new AudioDeviceManager.AudioDevice("output", null);

        assertNull(Processor.chooseDefaultAudioFormat(input, output));
    }

    private static void setProbeFormats(String fieldName, Map<String, List<AudioFormat>> formats)
            throws Exception {
        Field field = AudioFormatProbe.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Map<String, List<AudioFormat>> copy = new LinkedHashMap<>(formats);
        field.set(null, Map.copyOf(copy));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, List<AudioFormat>> getProbeFormats(String fieldName)
            throws Exception {
        Field field = AudioFormatProbe.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return new LinkedHashMap<>((Map<String, List<AudioFormat>>) field.get(null));
    }
}
