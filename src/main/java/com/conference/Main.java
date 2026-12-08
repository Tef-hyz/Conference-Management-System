package com.conference;

import com.conference.controller.DesktopController;
import com.conference.persistence.DerbyConferenceRepository;
import com.conference.ui.swing.SwingApp;

import javax.swing.*;
import java.awt.GraphicsEnvironment;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

/** Starts the desktop application against an embedded database. */
public final class Main {
    private Main() { }

    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            throw new IllegalStateException(SwingApp.TITLE + " requires a graphical desktop.");
        }
        Path path = Path.of(System.getProperty("conference.db.path", "data/conference-derby"))
                .toAbsolutePath().normalize();
        if (System.getProperty("derby.stream.error.file") == null) {
            System.setProperty("derby.stream.error.file", path.resolveSibling("derby.log").toString());
        }
        CountDownLatch closed = new CountDownLatch(1);
        try (var repository = new DerbyConferenceRepository(path)) {
            DesktopController controller = new DesktopController(repository);
            SwingUtilities.invokeAndWait(() -> new SwingApp(controller, closed::countDown).open());
            closed.await();
        } catch (RuntimeException e) {
            SwingUtilities.invokeAndWait(() -> JOptionPane.showMessageDialog(null, e.getMessage(),
                    "Could not open " + SwingApp.TITLE, JOptionPane.ERROR_MESSAGE));
            throw e;
        }
    }
}
