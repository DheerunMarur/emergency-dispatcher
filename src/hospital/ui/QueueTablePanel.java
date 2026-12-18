package hospital.ui;

import hospital.model.Discipline;
import hospital.model.Patient;
import hospital.model.PriorityQueueManager;
import hospital.model.SeverityLevel;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

public class QueueTablePanel extends JPanel {

    private static final String[] COLUMNS =
            {"#", "ID", "Name", "Colour", "Score", "Specialties", "Waiting", "Vitals"};
    private static final int COLOUR_COLUMN = 3;

    private final PriorityQueueManager queueManager;
    private final Consumer<Patient> dispatchAction;
    private final DefaultTableModel model;
    private final JTable table;
    private final JLabel summaryLabel = new JLabel(" ");
    private final JButton dispatchButton = new JButton("Dispatch Selected Patient");

    // Same order as the table rows, so row i is rowPatients.get(i).
    private List<Patient> rowPatients = new ArrayList<>();

    public QueueTablePanel(PriorityQueueManager queueManager, Consumer<Patient> dispatchAction) {
        super(new BorderLayout(8, 8));
        if (queueManager == null || dispatchAction == null) {
            throw new IllegalArgumentException("Queue and dispatch action are required.");
        }
        this.queueManager = queueManager;
        this.dispatchAction = dispatchAction;

        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        model = new DefaultTableModel(COLUMNS, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(24);
        table.setFillsViewportHeight(true);
        table.setDefaultRenderer(Object.class, new TriageRowRenderer());
        table.getColumnModel().getColumn(0).setMaxWidth(40);
        table.getColumnModel().getColumn(5).setPreferredWidth(260);

        dispatchButton.addActionListener(e -> dispatchSelected());

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(summaryLabel, BorderLayout.WEST);
        bottom.add(dispatchButton, BorderLayout.EAST);

        add(new JScrollPane(table), BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);

        refresh();
    }
    public void setDispatchButtonText(String text) {
        dispatchButton.setText(text);
    }

    public void refresh() {
        Background.load(this, queueManager::getQueueSnapshot, this::applyRows);
    }

    private void applyRows(List<Patient> loaded) {
        Patient selected = getSelectedPatient();

        rowPatients = loaded;
        model.setRowCount(0);

        int red = 0;
        int position = 1;
        for (Patient p : rowPatients) {
            if (p.getColourLevel() == SeverityLevel.RED) {
                red++;
            }
            model.addRow(new Object[] {
                    position++,
                    p.getId(),
                    p.getName(),
                    p.getColourLevel(),
                    p.getSeverityScore(),
                    disciplinesText(p.getRequiredDisciplines()),
                    waitingText(p.getArrivalTime()),
                    p.isVitalsAlertFlag() ? "⚠ ALERT" : "OK"
            });
        }

        summaryLabel.setText(rowPatients.size() + " waiting, " + red + " RED");
        reselect(selected);
    }

    public Patient getSelectedPatient() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= rowPatients.size()) {
            return null;
        }
        return rowPatients.get(row);
    }

    private void reselect(Patient previous) {
        if (previous == null) {
            return;
        }
        for (int i = 0; i < rowPatients.size(); i++) {
            if (rowPatients.get(i).getId().equals(previous.getId())) {
                table.setRowSelectionInterval(i, i);
                return;
            }
        }
    }
    private void dispatchSelected() {
        Patient p = getSelectedPatient();
        if (p == null) {
            JOptionPane.showMessageDialog(this, "Select a patient in the queue first.",
                    "No Patient Selected", JOptionPane.WARNING_MESSAGE);
            return;
        }
        dispatchAction.accept(p);
    }

    private String disciplinesText(List<Discipline> disciplines) {
        StringBuilder sb = new StringBuilder();
        for (Discipline d : disciplines) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(d.name());
        }
        return sb.toString();
    }

    private String waitingText(LocalDateTime arrival) {
        long minutes = Duration.between(arrival, LocalDateTime.now()).toMinutes();
        return minutes < 1 ? "< 1 min" : minutes + " min";
    }
    private static class TriageRowRenderer extends DefaultTableCellRenderer {
        private static final Color RED_BG = new Color(255, 205, 205);
        private static final Color YELLOW_BG = new Color(255, 243, 190);
        private static final Color GREEN_BG = new Color(212, 240, 212);

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (!isSelected) {
                Object colour = table.getValueAt(row, COLOUR_COLUMN);
                if (colour == SeverityLevel.RED) {
                    setBackground(RED_BG);
                } else if (colour == SeverityLevel.YELLOW) {
                    setBackground(YELLOW_BG);
                } else {
                    setBackground(GREEN_BG);
                }
            }
            boolean alertCell = "⚠ ALERT".equals(value);
            setFont(getFont().deriveFont(alertCell ? Font.BOLD : Font.PLAIN));
            if (isSelected) {
                setForeground(table.getSelectionForeground());
            } else {
                setForeground(alertCell ? new Color(170, 0, 0) : table.getForeground());
            }
            return this;
        }
    }
}
