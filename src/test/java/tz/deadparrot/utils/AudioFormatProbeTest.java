package tz.deadparrot.utils;

import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;

class AudioFormatProbeTest {
    @Test
    void probesDefaultTargetAndSourceLinesSeparately() {
        List<AudioFormat> inputFormats =
                AudioFormatProbe.probeDefaultLines("test default input", TargetDataLine.class);
        List<AudioFormat> outputFormats =
                AudioFormatProbe.probeDefaultLines("test default output", SourceDataLine.class);

        assertNotNull(inputFormats);
        assertNotNull(outputFormats);
    }

    @Test
    void fullProbeStoresDefaultInputAndOutputKeys() {
        AudioFormatProbe.probeAudioFormats();

        assertNotNull(AudioFormatProbe.getSupportedFormats(null));
        assertNotNull(AudioFormatProbe.getCompatibleFormats(null, null));
    }
}
