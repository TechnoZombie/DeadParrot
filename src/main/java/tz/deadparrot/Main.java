package tz.deadparrot;

import lombok.extern.slf4j.Slf4j;
import tz.deadparrot.utils.SettingsPersistence;

import javax.swing.*;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;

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

                if (useGui) {
                    SwingUtilities.invokeLater(() -> new DeadParrotGUI(controller).setVisible(true));
                } else if (serviceOnly) {
                    log.info("Web-control-only service ready; repeater audio is stopped until requested.");
                    awaitShutdown();
                } else {
                    controller.start();
                    awaitShutdown();
                }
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