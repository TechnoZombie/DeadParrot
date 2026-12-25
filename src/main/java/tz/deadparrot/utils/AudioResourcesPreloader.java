package tz.deadparrot.utils;

import tz.deadparrot.Constants;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * AudioResourcesPreloader
 * Preloads audio resources to temp to avoid path issues when running from a .jar package.
 */
public class AudioResourcesPreloader {

    public File copyLeadingPingToTemp() throws IOException {
        return copyResourceToTemp(Constants.LEADING_PING_FILE_PATH, "tempPing");
    }

    public File copyMarkerToTemp() throws IOException {
        return copyResourceToTemp(Constants.MARKER_FILE_PATH, "tempMarker");
    }

    public static void validateMarker(Path file) throws IOException {
        try {
            if (!Files.isRegularFile(file)
                    || !AudioFileFormat.Type.WAVE.equals(AudioSystem.getAudioFileFormat(file.toFile()).getType())) {
                throw new IOException("Select a readable WAV audio file.");
            }
            try (AudioInputStream audio = AudioSystem.getAudioInputStream(file.toFile())) {
                AudioFormat.Encoding encoding = audio.getFormat().getEncoding();
                if (!AudioFormat.Encoding.PCM_SIGNED.equals(encoding)
                        && !AudioFormat.Encoding.PCM_UNSIGNED.equals(encoding)) {
                    throw new IOException("Marker audio must be an uncompressed PCM WAV file.");
                }
            }
        } catch (UnsupportedAudioFileException e) {
            throw new IOException("Select a supported uncompressed PCM WAV file.", e);
        }
    }

    public File copyMarkerToTemp(Path source) throws IOException {
        validateMarker(source);
        Path temp = Files.createTempFile("tempMarker", Constants.FILENAME_EXTENSION);
        try {
            Files.copy(source, temp, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.deleteIfExists(temp);
            throw e;
        }
        File result = temp.toFile();
        result.deleteOnExit();
        return result;
    }

    private File copyResourceToTemp(String resourcePath, String tempPrefix) throws IOException {
        // Get the resource as an InputStream
        InputStream inputStream = getClass().getResourceAsStream(resourcePath);
        if (inputStream == null) {
            throw new IOException(Constants.FILE_DOESNT_EXIST + ": " + resourcePath);
        }

        // Create a temporary file
        Path tempFile = Files.createTempFile(tempPrefix, Constants.FILENAME_EXTENSION);
        File tempFileAsFile = tempFile.toFile();
        tempFileAsFile.deleteOnExit();

        // Copy the resource to the temporary file
        try (InputStream is = inputStream;
             OutputStream os = Files.newOutputStream(tempFile)) {
            is.transferTo(os);
        }

        return tempFileAsFile;
    }
}