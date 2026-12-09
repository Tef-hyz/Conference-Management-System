package com.conference.ui.swing;

import com.conference.model.ConferencePhase;
import com.conference.model.PaperStatus;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableModel;
import javax.swing.table.TableRowSorter;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;

final class Ui {
    static final Color INK = new Color(23, 37, 45);
    static final Color MUTED = new Color(77, 99, 106);
    static final Color BACKGROUND = new Color(242, 246, 245);
    static final Color WHITE = Color.WHITE;
    static final Color LINE = new Color(213, 224, 223);
    static final Color NAVY = new Color(18, 43, 52);
    static final Color NAV_ACTIVE = new Color(38, 74, 80);
    static final Color NAV_TEXT = new Color(214, 232, 228);
    static final Color GREEN = new Color(0, 101, 85);
    static final Color GREEN_PALE = new Color(220, 239, 231);
    static final Color AMBER = new Color(133, 82, 22);
    static final Color RED = new Color(155, 49, 54);
    static final Color RED_PALE = new Color(251, 231, 232);

    private Ui() { }

    static void install() {
        try { UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName()); }
        catch (ReflectiveOperationException | UnsupportedLookAndFeelException e) {
            throw new IllegalStateException("Could not load the Swing look and feel.", e);
        }
        var defaults = UIManager.getLookAndFeelDefaults();
        for (Object key : defaults.keySet().toArray()) {
            if (defaults.get(key) instanceof Font) UIManager.put(key, font(Font.PLAIN, 14));
        }
        UIManager.put("Panel.background", BACKGROUND);
        UIManager.put("OptionPane.background", BACKGROUND);
        UIManager.put("Table.focusCellHighlightBorder", BorderFactory.createLineBorder(GREEN));
        UIManager.put("TextField.caretForeground", INK);
        UIManager.put("PasswordField.caretForeground", INK);
        UIManager.put("TextArea.caretForeground", INK);
    }

    static Font font(int style, int size) { return new Font("SansSerif", style, size); }

    static JLabel label(String text, int size, int style, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(font(style, size));
        label.setForeground(color);
        return label;
    }

    static JLabel heading(String text, int size) {
        JLabel label = label(text, size, Font.PLAIN, INK);
        label.setFont(new Font("Serif", Font.PLAIN, size));
        return label;
    }

    static JPanel box(int axis) {
        JPanel panel = new JPanel();
        panel.setOpaque(false);
        panel.setLayout(new BoxLayout(panel, axis));
        return panel;
    }

    static JPanel layout(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }

    static void padding(JComponent component, int top, int left, int bottom, int right) {
        component.setBorder(BorderFactory.createEmptyBorder(top, left, bottom, right));
    }

    static JPanel card(LayoutManager layout, int padding) {
        JPanel panel = new JPanel(layout);
        panel.setBackground(WHITE);
        panel.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE),
                BorderFactory.createEmptyBorder(padding, padding, padding, padding)));
        return panel;
    }

    static JPanel actions(JComponent... controls) {
        JPanel panel = layout(new FlowLayout(FlowLayout.LEADING, 8, 0));
        for (JComponent control : controls) panel.add(control);
        return panel;
    }

    static JButton primary(String text, Runnable action) { return button(text, GREEN, WHITE, action); }

    static JButton secondary(String text, Runnable action) { return button(text, GREEN_PALE, GREEN, action); }

    static JButton danger(String text, Runnable action) { return button(text, RED_PALE, RED, action); }

    static JButton nav(String text, boolean active, Runnable action) {
        JButton button = button(text, active ? NAV_ACTIVE : NAVY, active ? WHITE : NAV_TEXT, action);
        button.setHorizontalAlignment(SwingConstants.LEFT);
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        return button;
    }

    private static JButton button(String text, Color fill, Color ink, Runnable action) {
        JButton button = new JButton(text) {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                boolean hover = getModel().isRollover() || getModel().isPressed();
                g.setColor(isEnabled() ? (hover ? fill.darker() : fill) : BACKGROUND);
                g.fillRoundRect(0, 0, getWidth(), getHeight(), 11, 11);
                if (isFocusOwner()) {
                    g.setColor(ink);
                    g.drawRoundRect(2, 2, getWidth() - 5, getHeight() - 5, 9, 9);
                }
                g.dispose();
                super.paintComponent(graphics);
            }
        };
        button.setContentAreaFilled(false);
        button.setOpaque(false);
        button.setFocusPainted(false);
        button.setForeground(ink);
        button.setFont(font(Font.BOLD, 13));
        button.setBorder(BorderFactory.createEmptyBorder(10, 13, 10, 13));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.addActionListener(event -> action.run());
        return button;
    }

    static JTextField input(String value) { return field(new JTextField(value, 28)); }

    static JPasswordField password() { return field(new JPasswordField(28)); }

    private static <T extends JTextComponent> T field(T field) {
        Border inner = BorderFactory.createEmptyBorder(8, 10, 8, 10);
        field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), inner));
        field.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusGained(java.awt.event.FocusEvent e) {
                field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(GREEN), inner));
            }

            @Override public void focusLost(java.awt.event.FocusEvent e) {
                field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), inner));
            }
        });
        field.setForeground(INK);
        field.setBackground(WHITE);
        field.setFont(font(Font.PLAIN, 14));
        return field;
    }

    static JTextArea area(String value, int rows, boolean editable) {
        JTextArea area = new JTextArea(value, rows, 36);
        area.setFont(font(Font.PLAIN, 14));
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setEditable(editable);
        area.setCaretPosition(0);
        area.setForeground(INK);
        area.setBackground(WHITE);
        padding(area, 9, 10, 9, 10);
        return area;
    }

    static JScrollPane scroll(JComponent component) {
        JScrollPane scroll = new JScrollPane(component);
        scroll.setBorder(BorderFactory.createLineBorder(LINE));
        scroll.getViewport().setBackground(WHITE);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    static JPanel formField(String name, JComponent component) {
        JPanel field = layout(new BorderLayout(0, 5));
        JLabel label = label(name, 13, Font.BOLD, INK);
        if (component instanceof JScrollPane scroll) label.setLabelFor(scroll.getViewport().getView());
        else label.setLabelFor(component);
        field.add(label, BorderLayout.NORTH);
        field.add(component);
        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        return field;
    }

    static JCheckBox check(String text, boolean selected) {
        JCheckBox control = new JCheckBox(text, selected);
        control.setOpaque(false);
        control.setForeground(INK);
        return control;
    }

    static JPanel phaseBar(ConferencePhase current) {
        JPanel bar = layout(new FlowLayout(FlowLayout.TRAILING, 6, 0));
        for (ConferencePhase phase : ConferencePhase.values()) {
            if (phase != ConferencePhase.SUBMISSION) bar.add(label("›", 15, Font.PLAIN, MUTED));
            JLabel pill = label(pretty(phase), 12, Font.BOLD, phase == current ? GREEN : MUTED);
            pill.setOpaque(true);
            pill.setBackground(phase == current ? GREEN_PALE : BACKGROUND);
            padding(pill, 7, 10, 7, 10);
            bar.add(pill);
        }
        return bar;
    }

    static JPanel metric(String value, String caption) {
        JPanel card = card(new BorderLayout(0, 3), 13);
        JLabel number = heading(value, 27);
        number.setForeground(GREEN);
        card.add(number, BorderLayout.CENTER);
        card.add(label(caption, 12, Font.BOLD, MUTED), BorderLayout.SOUTH);
        return card;
    }

    static JPanel detailCard(String title, String text) {
        JPanel card = card(new BorderLayout(0, 8), 12);
        card.add(label(title, 15, Font.BOLD, INK), BorderLayout.NORTH);
        JScrollPane content = scroll(area(text, 8, false));
        content.setBorder(null);
        card.add(content);
        return card;
    }

    static String pretty(Enum<?> value) {
        String text = value.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    static List<String> csv(String text) {
        return Arrays.stream(text.split("[,\n]")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    static String join(List<String> values) { return String.join(", ", values); }

    static int number(JSpinner spinner) {
        try { spinner.commitEdit(); }
        catch (java.text.ParseException e) { throw new IllegalArgumentException("Enter a value within the displayed range."); }
        return ((Number) spinner.getValue()).intValue();
    }

    static double decimal(JSpinner spinner) {
        try { spinner.commitEdit(); }
        catch (java.text.ParseException e) { throw new IllegalArgumentException("Enter a numeric value within the displayed range."); }
        return ((Number) spinner.getValue()).doubleValue();
    }

    record Column<T>(String title, int width, Class<?> type, Function<T, ?> value) {
        Column(String title, int width, Function<T, ?> value) { this(title, width, String.class, value); }
    }

    static JComponent emptyTableBody(String text) {
        JLabel message = label(text, 14, Font.PLAIN, MUTED);
        message.setHorizontalAlignment(SwingConstants.CENTER);
        JPanel panel = card(new BorderLayout(), 24);
        panel.setPreferredSize(new Dimension(0, 150));
        panel.add(message);
        return panel;
    }

    static final class DataTable<T> extends JTable {
        private final List<T> rows;
        private final TableRowSorter<TableModel> sorter;

        DataTable(List<T> rows, List<Column<T>> columns) {
            this.rows = List.copyOf(rows);
            setModel(new AbstractTableModel() {
                @Override public int getRowCount() { return DataTable.this.rows.size(); }
                @Override public int getColumnCount() { return columns.size(); }
                @Override public String getColumnName(int column) { return columns.get(column).title(); }
                @Override public Class<?> getColumnClass(int column) { return columns.get(column).type(); }
                @Override public Object getValueAt(int row, int column) {
                    return columns.get(column).value().apply(DataTable.this.rows.get(row));
                }
            });
            sorter = new TableRowSorter<>(getModel());
            setRowSorter(sorter);
            setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            setRowHeight(40);
            setShowGrid(false);
            setIntercellSpacing(new Dimension(0, 0));
            setFillsViewportHeight(true);
            setFont(font(Font.PLAIN, 13));
            setSelectionBackground(GREEN_PALE);
            setSelectionForeground(INK);
            setBackground(WHITE);
            getTableHeader().setBackground(NAVY);
            getTableHeader().setForeground(WHITE);
            getTableHeader().setFont(font(Font.BOLD, 12));
            getTableHeader().setReorderingAllowed(false);
            getTableHeader().setPreferredSize(new Dimension(0, 36));
            for (int i = 0; i < columns.size(); i++) getColumnModel().getColumn(i).setPreferredWidth(columns.get(i).width());
            var renderer = new DefaultTableCellRenderer() {
                @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                        boolean focused, int row, int column) {
                    super.getTableCellRendererComponent(table, value, selected, focused, row, column);
                    padding(this, 0, 11, 0, 11);
                    setForeground(INK);
                    setFont(font(Font.PLAIN, 13));
                    setBackground(selected ? GREEN_PALE : row % 2 == 0 ? WHITE : new Color(247, 250, 249));
                    setHorizontalAlignment(value instanceof Number ? CENTER : LEFT);
                    setToolTipText(value == null ? null : String.valueOf(value instanceof Enum<?> e ? pretty(e) : value));
                    if (value instanceof PaperStatus status) {
                        setText(pretty(status));
                        setFont(font(Font.BOLD, 12));
                        setForeground(switch (status) {
                            case ACCEPTED -> GREEN;
                            case REJECTED -> RED;
                            case UNDER_REVIEW -> AMBER;
                            default -> MUTED;
                        });
                    }
                    return this;
                }
            };
            setDefaultRenderer(Object.class, renderer);
            setDefaultRenderer(Integer.class, renderer);
            setDefaultRenderer(PaperStatus.class, renderer);
        }

        void filterRows(Predicate<T> matches) {
            sorter.setRowFilter(new RowFilter<>() {
                @Override public boolean include(Entry<? extends TableModel, ? extends Integer> entry) {
                    return matches.test(rows.get(entry.getIdentifier()));
                }
            });
        }

        T selected() {
            int row = getSelectedRow();
            return row < 0 ? null : rows.get(convertRowIndexToModel(row));
        }

        void onOpen(Runnable action) {
            addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2 && rowAtPoint(e.getPoint()) >= 0) action.run();
                }
            });
        }

        JComponent body(String empty) {
            if (rows.isEmpty()) return emptyTableBody(empty);
            JScrollPane scroll = scroll(this);
            scroll.setPreferredSize(new Dimension(0, Math.min(420, Math.max(160, 38 + getRowCount() * 40))));
            return scroll;
        }
    }
}
