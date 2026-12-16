package tz.deadparrot;

import lombok.extern.slf4j.Slf4j;
import tz.deadparrot.utils.AudioDeviceManager;
import tz.deadparrot.utils.AudioFormatProbe;
import tz.deadparrot.utils.SettingsPersistence;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;

/**
 * DeadParrot Ham Radio Repeater
 *
 * @author TechnoZombie
 * @version 2.0
 */

@Slf4j
public class Main {
        static void main(String[] args) {
            SettingsPersistence.loadSettings();
            boolean serviceOnly = false;
            boolean useGui = Settings.USE_GUI;
            for (String arg : args) {
                switch (arg) {
                    case "--service" -> serviceOnly = true;
                    case "--no-gui" -> useGui = false;
                    case "--gui" -> useGui = true;
                    case "--help", "-h" -> {
                        System.out.println("Usage: java -jar deadparrot.jar [--service|--no-gui|--gui]");
                        System.out.println("  --service  Run web control idle; start audio from the browser.");
                        System.out.println("  --no-gui   Run headless and start host audio immediately.");
                        System.out.println("  --gui      Show Swing UI, overriding the USE_GUI setting.");
                        return;
                    }
                    default -> {
                        log.error("Unknown option: {}", arg);
                        return;
                    }
                }
            }
            if (serviceOnly) {
                useGui = false;
            }

            if (useGui) {
                SwingUtilities.invokeLater(Main::startGuiStartup);
            } else {
                runWithoutGui(serviceOnly);
            }
        }

        private static void runWithoutGui(boolean serviceOnly) {
            log.info("Probing available audio formats...");
            AudioFormatProbe.probeAudioFormats();
            normalizeSavedAudioFormat();

            RepeaterController controller = new RepeaterController();
            try (WebControlServer webControlServer = new WebControlServer(controller)) {
                boolean webControlStarted = false;
                try {
                    webControlServer.start();
                    webControlStarted = true;
                } catch (IOException | IllegalStateException | IllegalArgumentException e) {
                    log.warn("Web control is unavailable: {}", e.getMessage());
                }
                if (serviceOnly && !webControlStarted) {
                    return;
                }

                Runtime.getRuntime().addShutdownHook(new Thread(controller::stopAsync, "DeadParrot-Shutdown"));

                if (serviceOnly) {
                    log.info("Web-control-only service ready; repeater audio is stopped until requested.");
                    awaitShutdown();
                } else {
                    controller.start();
                    awaitShutdown();
                }
            }
        }

        private static void startGuiStartup() {
            StartupWindow startupWindow = new StartupWindow();
            startupWindow.setVisible(true);

            SwingWorker<GuiStartup, String> startupWorker = new SwingWorker<>() {
                @Override
                protected GuiStartup doInBackground() {
                    publish("Probing available audio formats...");
                    AudioFormatProbe.probeAudioFormats();

                    publish("Checking saved audio settings...");
                    normalizeSavedAudioFormat();

                    RepeaterController controller = new RepeaterController();
                    WebControlServer webControlServer = new WebControlServer(controller);
                    publish("Starting web control...");
                    try {
                        webControlServer.start();
                    } catch (IOException | IllegalStateException | IllegalArgumentException e) {
                        log.warn("Web control is unavailable: {}", e.getMessage());
                    }

                    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                        controller.stopAsync();
                        webControlServer.close();
                    }, "DeadParrot-Shutdown"));

                    publish("Preparing the control panel...");
                    return new GuiStartup(controller);
                }

                @Override
                protected void process(List<String> statuses) {
                    startupWindow.setStatus(statuses.get(statuses.size() - 1));
                }

                @Override
                protected void done() {
                    startupWindow.dispose();
                    try {
                        new DeadParrotGUI(get().controller()).setVisible(true);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        showStartupError(e);
                    } catch (ExecutionException e) {
                        showStartupError(e.getCause());
                    }
                }
            };
            startupWorker.execute();
        }

        private static void showStartupError(Throwable error) {
            log.error("Unable to initialize the graphical interface.", error);
            JOptionPane.showMessageDialog(
                    null,
                    "DeadParrot could not finish starting:\n" + error.getMessage(),
                    "Startup failed",
                    JOptionPane.ERROR_MESSAGE);
        }

        private record GuiStartup(RepeaterController controller) {
        }

        private static final class StartupWindow extends JWindow {
            private final JLabel statusLabel = new JLabel("Starting DeadParrot...");

            private StartupWindow() {
                JPanel content = new JPanel(new BorderLayout(16, 0));
                content.setBorder(new EmptyBorder(22, 28, 22, 28));

                java.net.URL logoUrl = Main.class.getResource("/img/DeadParrot.png");
                if (logoUrl != null) {
                    ImageIcon logo = new ImageIcon(logoUrl);
                    Image scaledLogo = logo.getImage().getScaledInstance(96, 56, Image.SCALE_SMOOTH);
                    content.add(new JLabel(new ImageIcon(scaledLogo)), BorderLayout.WEST);
                }

                JPanel startupDetails = new JPanel(new BorderLayout(0, 14));
                JLabel titleLabel = new JLabel("DeadParrot Ham Radio Repeater");
                titleLabel.setFont(titleLabel.getFont().deriveFont(Font.BOLD, 18f));
                startupDetails.add(titleLabel, BorderLayout.NORTH);

                JPanel progressPanel = new JPanel(new BorderLayout(0, 8));
                progressPanel.add(statusLabel, BorderLayout.NORTH);
                JProgressBar progressBar = new JProgressBar();
                progressBar.setIndeterminate(true);
                progressPanel.add(progressBar, BorderLayout.CENTER);
                startupDetails.add(progressPanel, BorderLayout.CENTER);
                content.add(startupDetails, BorderLayout.CENTER);

                setContentPane(content);
                setSize(460, 120);
                setLocationRelativeTo(null);
            }

            private void setStatus(String status) {
                statusLabel.setText(status);
            }
        }

        private static void normalizeSavedAudioFormat() {
            List<AudioDeviceManager.AudioDevice> devices = AudioDeviceManager.getInputDevices();
            List<AudioDeviceManager.AudioDevice> outputDevices = AudioDeviceManager.getOutputDevices();
            AudioDeviceManager.AudioDevice selectedDevice = Settings.SELECTED_INPUT_DEVICE == null
                    ? null
                    : AudioDeviceManager.findDeviceByName(Settings.SELECTED_INPUT_DEVICE, devices);
            AudioDeviceManager.AudioDevice selectedOutputDevice = Settings.SELECTED_OUTPUT_DEVICE == null
                    ? null
                    : AudioDeviceManager.findDeviceByName(Settings.SELECTED_OUTPUT_DEVICE, outputDevices);
            List<javax.sound.sampled.AudioFormat> supportedFormats;
            if (Settings.SELECTED_INPUT_DEVICE != null && selectedDevice == null) {
                supportedFormats = List.of();
            } else if (Settings.SELECTED_OUTPUT_DEVICE != null && selectedOutputDevice == null) {
                supportedFormats = List.of();
            } else {
                supportedFormats = AudioDeviceManager.getCompatibleFormats(selectedDevice, selectedOutputDevice);
            }
            boolean formatIsSupported = Settings.SELECTED_AUDIO_FORMAT != null
                    && supportedFormats.stream()
                    .map(AudioDeviceManager::formatToString)
                    .anyMatch(Settings.SELECTED_AUDIO_FORMAT::equals);
            if (Settings.SELECTED_AUDIO_FORMAT != null && formatIsSupported) {
                return;
            }
            if (Settings.SELECTED_AUDIO_FORMAT != null) {
                log.warn("Saved audio format is unavailable for the selected input device; using a probed format instead.");
            }

            String firstSupportedFormat = supportedFormats.isEmpty()
                    ? null
                    : AudioDeviceManager.formatToString(supportedFormats.get(0));
            if (!java.util.Objects.equals(Settings.SELECTED_AUDIO_FORMAT, firstSupportedFormat)) {
                Settings.SELECTED_AUDIO_FORMAT = firstSupportedFormat;
                SettingsPersistence.saveSettings();
            }
        }

        private static void awaitShutdown() {
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
}