package tz.deadparrot;

import org.junit.jupiter.api.Test;
import tz.deadparrot.utils.AudioDeviceManager;
import tz.deadparrot.utils.AudioFormatProbe;

import javax.sound.sampled.AudioFormat;
import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class DeadParrotGUISettingsTest {
    private static final AudioFormat FIRST = new AudioFormat(8000, 16, 1, true, false);
    private static final AudioFormat SECOND = new AudioFormat(16000, 16, 1, true, false);

    @Test
    void formatChoicesFollowBothDevicesAndDefaultRemainsNull() throws Exception {
        Field inputs = probeField("supportedInputFormats");
        Field outputs = probeField("supportedOutputFormats");
        Object oldInputs = inputs.get(null);
        Object oldOutputs = outputs.get(null);
        try {
            inputs.set(null, Map.of("", List.of(FIRST), "input", List.of(FIRST, SECOND)));
            outputs.set(null, Map.of("", List.of(SECOND), "output", List.of(FIRST)));
            SwingUtilities.invokeAndWait(() -> {
                JComboBox<String> formats = new JComboBox<>();
                var input = new AudioDeviceManager.AudioDevice("input", null);
                var output = new AudioDeviceManager.AudioDevice("output", null);
                String first = AudioDeviceManager.formatToString(FIRST);
                String second = AudioDeviceManager.formatToString(SECOND);
                DeadParrotGUI.populateFormats(formats, input, output, null);
                assertEquals(2, formats.getItemCount());
                assertEquals("Default Format", formats.getSelectedItem());
                assertEquals(first, formats.getItemAt(1));
                DeadParrotGUI.populateFormats(formats, input, null, second);
                assertEquals(2, formats.getItemCount());
                assertEquals(second, formats.getSelectedItem());
                DeadParrotGUI.populateFormats(formats, null, null, second);
                assertEquals(1, formats.getItemCount());
                assertEquals("Default Format", formats.getSelectedItem());
            });
        } finally {
            inputs.set(null, oldInputs);
            outputs.set(null, oldOutputs);
        }
    }

    @Test
    void probeClearsAndPersistsOnlyFormatsNoLongerSupported() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        Field inputs = probeField("supportedInputFormats");
        Field outputs = probeField("supportedOutputFormats");
        Object oldInputs = inputs.get(null);
        Object oldOutputs = outputs.get(null);
        String oldInput = Settings.SELECTED_INPUT_DEVICE;
        String oldOutput = Settings.SELECTED_OUTPUT_DEVICE;
        String oldFormat = Settings.SELECTED_AUDIO_FORMAT;
        AtomicInteger saves = new AtomicInteger();
        RepeaterController controller = new RepeaterController(Processor::new, () -> true, Path.of("."));
        DeadParrotGUI[] gui = new DeadParrotGUI[1];
        try {
            inputs.set(null, Map.of("", List.of(FIRST)));
            outputs.set(null, Map.of("", List.of(FIRST)));
            Settings.SELECTED_INPUT_DEVICE = null;
            Settings.SELECTED_OUTPUT_DEVICE = null;
            Settings.SELECTED_AUDIO_FORMAT = AudioDeviceManager.formatToString(FIRST);
            SwingUtilities.invokeAndWait(() -> {
                gui[0] = new DeadParrotGUI(controller, false, () -> {
                    assertTrue(Thread.holdsLock(controller));
                    saves.incrementAndGet();
                });
                try {
                    outputs.set(null, Map.of("", List.of(SECOND)));
                    invoke(gui[0], "refreshControllerUi");
                    assertEquals(AudioDeviceManager.formatToString(FIRST), Settings.SELECTED_AUDIO_FORMAT);
                    assertEquals(0, saves.get());
                    outputs.set(null, Map.of("", List.of(FIRST)));
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            SwingUtilities.invokeAndWait(() -> {
                try {
                    synchronized (controller) {
                        invoke(gui[0], "normalizeProbedAudioFormat");
                    }
                    assertEquals(AudioDeviceManager.formatToString(FIRST), Settings.SELECTED_AUDIO_FORMAT);
                    assertEquals(0, saves.get());
                    outputs.set(null, Map.of("", List.of(SECOND)));
                    invoke(gui[0], "refreshControllerUi");
                    assertNull(Settings.SELECTED_AUDIO_FORMAT);
                    assertEquals("Default Format", ((JComboBox<?>) field(gui[0], "audioFormatCombo"))
                            .getSelectedItem());
                    assertEquals(1, saves.get());
                    synchronized (controller) {
                        invoke(gui[0], "normalizeProbedAudioFormat");
                    }
                    assertEquals(1, saves.get());
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            if (gui[0] != null) SwingUtilities.invokeAndWait(() -> {
                try {
                    invoke(gui[0], "cleanup");
                    gui[0].dispose();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            inputs.set(null, oldInputs);
            outputs.set(null, oldOutputs);
            Settings.SELECTED_INPUT_DEVICE = oldInput;
            Settings.SELECTED_OUTPUT_DEVICE = oldOutput;
            Settings.SELECTED_AUDIO_FORMAT = oldFormat;
        }
    }

    @Test
    void pollingSkipsAnInProgressProbeWithoutBlockingTheEdt() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        Field inputs = probeField("supportedInputFormats");
        Field outputs = probeField("supportedOutputFormats");
        Object oldInputs = inputs.get(null);
        Object oldOutputs = outputs.get(null);
        String oldInput = Settings.SELECTED_INPUT_DEVICE;
        String oldOutput = Settings.SELECTED_OUTPUT_DEVICE;
        String oldFormat = Settings.SELECTED_AUDIO_FORMAT;
        AtomicInteger saves = new AtomicInteger();
        DeadParrotGUI[] gui = new DeadParrotGUI[1];
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        CountDownLatch refreshed = new CountDownLatch(1);
        RepeaterController controller = new RepeaterController(Processor::new, () -> true, Path.of("."), () -> {
            try {
                inputs.set(null, Map.of("", List.of()));
                started.countDown();
                if (!finish.await(5, TimeUnit.SECONDS)) throw new AssertionError("Probe did not complete");
                inputs.set(null, Map.of("", List.of(FIRST)));
                outputs.set(null, Map.of("", List.of(FIRST)));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        try {
            inputs.set(null, Map.of("", List.of(FIRST)));
            outputs.set(null, Map.of("", List.of(FIRST)));
            Settings.SELECTED_INPUT_DEVICE = null;
            Settings.SELECTED_OUTPUT_DEVICE = null;
            Settings.SELECTED_AUDIO_FORMAT = AudioDeviceManager.formatToString(FIRST);
            SwingUtilities.invokeAndWait(() -> gui[0] = new DeadParrotGUI(controller, false, saves::incrementAndGet));
            SwingUtilities.invokeAndWait(() -> {
                try {
                    ((Timer) field(gui[0], "controllerUiTimer")).stop();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            assertTrue(controller.runAudioProbe(finished::countDown));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeLater(() -> {
                try {
                    invoke(gui[0], "refreshControllerUi");
                } catch (Exception e) {
                    throw new AssertionError(e);
                } finally {
                    refreshed.countDown();
                }
            });
            assertTrue(refreshed.await(2, TimeUnit.SECONDS), "Polling blocked the EDT");
            assertEquals(AudioDeviceManager.formatToString(FIRST), Settings.SELECTED_AUDIO_FORMAT);
            assertEquals(0, saves.get());
            finish.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                try {
                    invoke(gui[0], "refreshControllerUi");
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            assertEquals(AudioDeviceManager.formatToString(FIRST), Settings.SELECTED_AUDIO_FORMAT);
            assertEquals(0, saves.get());
        } finally {
            finish.countDown();
            if (gui[0] != null) SwingUtilities.invokeAndWait(() -> {
                try {
                    invoke(gui[0], "cleanup");
                    gui[0].dispose();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            inputs.set(null, oldInputs);
            outputs.set(null, oldOutputs);
            Settings.SELECTED_INPUT_DEVICE = oldInput;
            Settings.SELECTED_OUTPUT_DEVICE = oldOutput;
            Settings.SELECTED_AUDIO_FORMAT = oldFormat;
        }
    }

    @Test
    void webChangesAreNotOverwrittenByDesktopActionsAndDialogEditsStayStaged() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        boolean spy = Settings.SPY_MODE, marker = Settings.MARKER_MODE, keep = Settings.KEEP_RECORDINGS;
        String input = Settings.SELECTED_INPUT_DEVICE, output = Settings.SELECTED_OUTPUT_DEVICE;
        String format = Settings.SELECTED_AUDIO_FORMAT;
        int sensitivity = Settings.SOUND_DETECTION_SENSITIVITY;
        AtomicInteger saves = new AtomicInteger();
        RepeaterController controller = new RepeaterController(Processor::new, () -> true, Path.of("."));
        DeadParrotGUI[] gui = new DeadParrotGUI[1];
        try {
            Settings.SPY_MODE = false;
            Settings.MARKER_MODE = false;
            Settings.KEEP_RECORDINGS = true;
            Settings.SELECTED_INPUT_DEVICE = null;
            Settings.SELECTED_OUTPUT_DEVICE = null;
            Settings.SELECTED_AUDIO_FORMAT = null;
            SwingUtilities.invokeAndWait(() -> gui[0] = new DeadParrotGUI(controller, false, saves::incrementAndGet));
            SwingUtilities.invokeAndWait(() -> {
                try {
                    SettingsDialog dialog = new SettingsDialog();
                    JSpinner staged = findSpinner(dialog);
                    int stagedValue = ((Integer) staged.getValue()) == 10 ? 11 : 10;
                    staged.setValue(stagedValue);
                    controller.configureWebSettings(Map.of("markerMode", "true"));
                    Settings.SELECTED_OUTPUT_DEVICE = "web output";
                    JCheckBox keepBox = field(gui[0], "keepRecordingsEnabled");
                    keepBox.doClick();
                    assertTrue(Settings.MARKER_MODE);
                    assertEquals("web output", Settings.SELECTED_OUTPUT_DEVICE);
                    assertEquals(1, saves.get());
                    invoke(gui[0], "refreshControllerUi");
                    assertTrue(((JCheckBox) field(gui[0], "markerModeEnabled")).isSelected());
                    assertEquals("web output", ((JComboBox<?>) field(gui[0], "outputDeviceCombo"))
                            .getSelectedItem().toString());
                    assertEquals(stagedValue, staged.getValue());
                    assertEquals(sensitivity, Settings.SOUND_DETECTION_SENSITIVITY);
                    controller.configureWebSettings(Map.of("spyMode", "true"));
                    invoke(gui[0], "refreshControllerUi");
                    assertFalse(keepBox.isEnabled());
                    assertTrue(keepBox.isSelected());
                    assertFalse(((JCheckBox) field(gui[0], "markerModeEnabled")).isSelected());
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        } finally {
            if (gui[0] != null) SwingUtilities.invokeAndWait(() -> {
                try {
                    invoke(gui[0], "cleanup");
                    gui[0].dispose();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            Settings.SPY_MODE = spy;
            Settings.MARKER_MODE = marker;
            Settings.KEEP_RECORDINGS = keep;
            Settings.SELECTED_INPUT_DEVICE = input;
            Settings.SELECTED_OUTPUT_DEVICE = output;
            Settings.SELECTED_AUDIO_FORMAT = format;
        }
    }

    @Test
    void desktopProbeHonorsControllerExclusionAndRestoresButtons() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless());
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        RepeaterController controller = new RepeaterController(Processor::new, () -> true, Path.of("."), () -> {
            started.countDown();
            try {
                assertTrue(finish.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        });
        DeadParrotGUI[] gui = new DeadParrotGUI[1];
        JButton first = new JButton();
        JButton second = new JButton();
        try {
            SwingUtilities.invokeAndWait(() -> gui[0] = new DeadParrotGUI(controller, false, () -> { }));
            SwingUtilities.invokeAndWait(() -> {
                try {
                    invokeProbe(gui[0], first);
                    invokeProbe(gui[0], second);
                    assertFalse(first.isEnabled());
                    assertTrue(second.isEnabled());
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            finish.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) {
                boolean[] enabled = new boolean[1];
                SwingUtilities.invokeAndWait(() -> enabled[0] = first.isEnabled());
                if (enabled[0]) return;
                Thread.sleep(10);
            }
            fail("Probe button was not re-enabled");
        } finally {
            finish.countDown();
            if (gui[0] != null) SwingUtilities.invokeAndWait(() -> {
                try {
                    invoke(gui[0], "cleanup");
                    gui[0].dispose();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
        }
    }

    private static Field probeField(String name) throws Exception {
        Field field = AudioFormatProbe.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Object object, String name) throws Exception {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(object);
    }

    private static void invoke(Object object, String name) throws Exception {
        Method method = object.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(object);
    }

    private static void invokeProbe(DeadParrotGUI gui, JButton button) throws Exception {
        Method method = DeadParrotGUI.class.getDeclaredMethod("runAudioProbe", AbstractButton.class);
        method.setAccessible(true);
        method.invoke(gui, button);
    }

    private static JSpinner findSpinner(SettingsDialog dialog) {
        for (java.awt.Component section : dialog.getComponents()) {
            if (section instanceof JPanel panel && panel.getBorder() instanceof javax.swing.border.TitledBorder border
                    && "Sound Detection Sensitivity".equals(border.getTitle())) {
                return (JSpinner) panel.getComponent(1);
            }
        }
        throw new AssertionError("Missing sensitivity spinner");
    }
}
