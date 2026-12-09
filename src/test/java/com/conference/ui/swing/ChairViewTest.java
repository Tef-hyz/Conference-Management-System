package com.conference.ui.swing;

import com.conference.controller.DesktopController.Progress;
import com.conference.model.PaperStatus;
import org.junit.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.function.Predicate;

import static com.conference.ui.swing.SwingApp.Page.PROGRESS;
import static org.junit.Assert.*;

public class ChairViewTest {
    @Test public void filtersReviewProgressInPlace() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel body = new ChairView(null).paperList(PROGRESS, List.of(
                    new Progress("P001", "Ready", PaperStatus.UNDER_REVIEW, 2, 2, 2, 0),
                    new Progress("P002", "Pending", PaperStatus.SUBMITTED, 0, 0, 2, 2),
                    new Progress("P003", "Withdrawn", PaperStatus.WITHDRAWN, 0, 0, 2, 0)));
            JComboBox<?> filter = find(body, JComboBox.class, combo -> true);
            JTable table = find(body, JTable.class, candidate -> true);
            JButton open = find(body, JButton.class, button -> button.getText().equals("Open paper"));

            assertEquals(3, table.getRowCount());
            table.setRowSelectionInterval(0, 0);
            assertTrue(open.isEnabled());

            filter.setSelectedIndex(1);
            assertEquals(2, table.getRowCount());
            assertFalse(open.isEnabled());
            filter.setSelectedIndex(2);
            assertEquals(1, table.getRowCount());
            assertEquals("P002", table.getValueAt(0, 0));
            filter.setSelectedIndex(0);
            assertEquals(3, table.getRowCount());
            assertSame(filter, find(body, JComboBox.class, combo -> true));
            assertSame(table, find(body, JTable.class, candidate -> true));
        });
    }

    @Test public void showsEmptyFilterResults() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel body = new ChairView(null).paperList(PROGRESS, List.of(
                    new Progress("P001", "Withdrawn", PaperStatus.WITHDRAWN, 0, 0, 2, 0)));
            JComboBox<?> filter = find(body, JComboBox.class, combo -> true);
            JTable table = find(body, JTable.class, candidate -> true);
            JLabel noMatches = find(body, JLabel.class, label -> label.getText().equals("No papers match this filter."));

            filter.setSelectedIndex(2);
            assertEquals(0, table.getRowCount());
            assertTrue(noMatches.getParent().isVisible());
            filter.setSelectedIndex(0);
            assertEquals(1, table.getRowCount());
            assertFalse(noMatches.getParent().isVisible());
        });
    }

    private static <T extends Component> T find(Component root, Class<T> type, Predicate<T> matches) {
        if (type.isInstance(root) && matches.test(type.cast(root))) return type.cast(root);
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                T match = find(child, type, matches);
                if (match != null) return match;
            }
        }
        return null;
    }
}
