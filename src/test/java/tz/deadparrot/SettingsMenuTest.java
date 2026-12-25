package tz.deadparrot;

import com.formdev.flatlaf.FlatDarculaLaf;
import com.formdev.flatlaf.FlatLightLaf;
import org.junit.jupiter.api.Test;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SettingsMenuTest {
    @Test
    void matchesTopLevelMenuStyleAndOpensOnClickOrKeyboardSelection() throws Exception {
        LookAndFeel original = UIManager.getLookAndFeel();
        AtomicInteger activations = new AtomicInteger();
        try {
            for (LookAndFeel lookAndFeel : new LookAndFeel[]{new FlatLightLaf(), new FlatDarculaLaf()}) {
                SwingUtilities.invokeAndWait(() -> {
                    try {
                        UIManager.setLookAndFeel(lookAndFeel);
                    } catch (UnsupportedLookAndFeelException e) {
                        throw new AssertionError(e);
                    }
                    JMenuBar bar = new JMenuBar();
                    JMenu audio = new JMenu("Audio Tools");
                    JMenu settings = DeadParrotGUI.createSettingsMenu(activations::incrementAndGet);
                    bar.add(audio);
                    bar.add(settings);
                    assertEquals(audio.getFont(), settings.getFont());
                    assertEquals(audio.getUI().getClass(), settings.getUI().getClass());
                    assertEquals(audio.isRolloverEnabled(), settings.isRolloverEnabled());
                });
            }

            JMenu[] menu = new JMenu[1];
            SwingUtilities.invokeAndWait(() -> {
                JMenuBar bar = new JMenuBar();
                menu[0] = DeadParrotGUI.createSettingsMenu(activations::incrementAndGet);
                bar.add(menu[0]);
                menu[0].setSize(100, 25);
            });
            Toolkit.getDefaultToolkit().getSystemEventQueue().postEvent(new MouseEvent(menu[0],
                    MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0, 5, 5, 1, false,
                    MouseEvent.BUTTON1));
            awaitActivations(activations, 1);
            Toolkit.getDefaultToolkit().getSystemEventQueue().postEvent(new MouseEvent(menu[0],
                    MouseEvent.MOUSE_ENTERED, System.currentTimeMillis(), 0, 5, 5, 0, false,
                    MouseEvent.NOBUTTON));
            Toolkit.getDefaultToolkit().getSystemEventQueue().postEvent(new MouseEvent(menu[0],
                    MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0, 5, 5, 1, false,
                    MouseEvent.BUTTON3));
            SwingUtilities.invokeAndWait(() -> { });
            assertEquals(1, activations.get());
            SwingUtilities.invokeAndWait(() -> {
                Object key = menu[0].getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                        .get(KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.ALT_DOWN_MASK));
                assertNotNull(key);
                menu[0].getActionMap().get(key).actionPerformed(
                        new ActionEvent(menu[0], ActionEvent.ACTION_PERFORMED, "keyboard"));
            });
            awaitActivations(activations, 2);
            assertEquals(2, activations.get());
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    UIManager.setLookAndFeel(original);
                } catch (UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            });
        }
    }

    private void awaitActivations(AtomicInteger activations, int expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (activations.get() < expected && System.nanoTime() < deadline) {
            SwingUtilities.invokeAndWait(() -> { });
        }
        assertEquals(expected, activations.get());
    }
}
