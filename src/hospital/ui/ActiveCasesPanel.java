package hospital.ui;

import hospital.concurrency.SynchronizationHandler;
import hospital.data.ResourceDAO;
import hospital.model.Assignment;
import hospital.model.Doctor;
import hospital.model.Nurse;
import hospital.model.Patient;
import hospital.model.PriorityQueueManager;
import hospital.model.Resource;
import hospital.model.SeverityLevel;
import hospital.model.User;
import hospital.model.UserRole;
import hospital.service.PreemptionManager;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Patients currently being treated. Treatment Done frees their bay, doctors, nurses and equipment.
 * Doctors can only act on cases they are treating; coordinators and administrators act on any case.
 */
public class ActiveCasesPanel extends JPanel {

    private static final String[] COLUMNS =
            {"Case", "Patient", "Name", "Colour", "Space", "Doctors", "Nurses", "Equipment", "Started"};
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private final User activeUser;
    private final ResourceDAO resourceDAO;
    private final PreemptionManager preemptionManager;
    private final PriorityQueueManager queueManager;
    private final SynchronizationHandler sync;
    private final Runnable onChanged;

    private final DefaultTableModel model;
    private final JTable table;
    private final JLabel summary = new JLabel(" ");
    private List<Assignment> rows = new java.util.ArrayList<>();

    public ActiveCasesPanel(User activeUser, ResourceDAO resourceDAO, PreemptionManager preemptionManager,
                            PriorityQueueManager queueManager, SynchronizationHandler sync, Runnable onChanged) {
        super(new BorderLayout(8, 8));
        if (activeUser == null || resourceDAO == null || preemptionManager == null
                || queueManager == null || sync == null) {
            throw new IllegalArgumentException("User and services are required.");
        }
        this.activeUser = activeUser;
        this.resourceDAO = resourceDAO;
        this.preemptionManager = preemptionManager;
        this.queueManager = queueManager;
        this.sync = sync;
        this.onChanged = onChanged == null ? () -> { } : onChanged;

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

        JButton doneButton = new JButton("Treatment Done");
        doneButton.addActionListener(e -> treatmentDone());
        JButton retriageButton = new JButton("Re-triage (back to queue)");
        retriageButton.addActionListener(e -> retriage());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(retriageButton);
        buttons.add(doneButton);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(summary, BorderLayout.WEST);
        bottom.add(buttons, BorderLayout.EAST);

        add(new JScrollPane(table), BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);
        refresh();
    }

    public void refresh() {
        Background.load(this, resourceDAO::loadActiveAssignments, this::applyRows);
    }

    private void applyRows(List<Assignment> loaded) {
        String selCase = rows.isEmpty() || table.getSelectedRow() < 0 ? null
                : rows.get(table.getSelectedRow()).getAssignmentId();

        rows = loaded;
        model.setRowCount(0);
        for (Assignment a : rows) {
            Patient p = a.getPatient();
            model.addRow(new Object[] {
                    a.getAssignmentId(), p.getId(), p.getName(), p.getColourLevel(),
                    a.getBayOrTheatre() == null ? "" : a.getBayOrTheatre().getName(),
                    names(a.getAssignedDoctors()), names(a.getAssignedNurses()),
                    equipmentText(a), a.getStartTime() == null ? "" : a.getStartTime().format(TIME)
            });
        }
        summary.setText(rows.size() + " active case(s)");
        if (selCase != null) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).getAssignmentId().equals(selCase)) {
                    table.setRowSelectionInterval(i, i);
                    break;
                }
            }
        }
    }

    private Assignment selected() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= rows.size()) {
            JOptionPane.showMessageDialog(this, "Select a case first.", "No Case Selected",
                    JOptionPane.WARNING_MESSAGE);
            return null;
        }
        Assignment a = rows.get(row);
        if (!canManage(a)) {
            JOptionPane.showMessageDialog(this,
                    "You can only end or re-triage cases you are treating.",
                    "Not Allowed", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return a;
    }

    private boolean canManage(Assignment a) {
        if (activeUser.getrole() != UserRole.DOCTOR) {
            return true;
        }
        for (Doctor d : a.getAssignedDoctors()) {
            if (d.getuserId().equals(activeUser.getuserId())) {
                return true;
            }
        }
        return false;
    }

    private void treatmentDone() {
        Assignment a = selected();
        if (a == null) {
            return;
        }
        String reason = askReason("Why is treatment finished? (required)");
        if (reason == null) {
            return;
        }
        Background.run(null,
                () -> { sync.write(() -> preemptionManager.endTreatment(a, activeUser.getuserId(), reason)); return null; },
                ok -> {
                    JOptionPane.showMessageDialog(this,
                            a.getPatient().getId() + " treatment ended. Bay, doctors, nurses and equipment are free.",
                            "Treatment Done", JOptionPane.INFORMATION_MESSAGE);
                    afterChange();
                },
                ex -> {
                    JOptionPane.showMessageDialog(this, "Could not end treatment:\n" + ex.getMessage(),
                            "Error", JOptionPane.ERROR_MESSAGE);
                    afterChange();
                });
    }

    private void retriage() {
        Assignment a = selected();
        if (a == null) {
            return;
        }
        Object choice = JOptionPane.showOptionDialog(this,
                "New triage colour for " + a.getPatient().getName() + ":",
                "Re-triage", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null,
                new Object[] {"YELLOW - Urgent", "GREEN - Minor", "Cancel"}, "Cancel");
        SeverityLevel colour;
        if (choice instanceof Integer && (Integer) choice == 0) {
            colour = SeverityLevel.YELLOW;
        } else if (choice instanceof Integer && (Integer) choice == 1) {
            colour = SeverityLevel.GREEN;
        } else {
            return;
        }
        String reason = askReason("Why is the patient being sent back to the queue? (required)");
        if (reason == null) {
            return;
        }
        Background.run(null,
                () -> {
                    sync.write(() -> {
                        Patient back = preemptionManager.retriage(a, colour, activeUser.getuserId(), reason);
                        queueManager.addPatient(back);
                    });
                    return null;
                },
                ok -> afterChange(),
                ex -> {
                    JOptionPane.showMessageDialog(this, "Could not re-triage:\n" + ex.getMessage(),
                            "Error", JOptionPane.ERROR_MESSAGE);
                    afterChange();
                });
    }

    private String askReason(String question) {
        String reason = JOptionPane.showInputDialog(this, question, "Reason", JOptionPane.QUESTION_MESSAGE);
        if (reason == null || reason.trim().isEmpty()) {
            return null;
        }
        return reason.trim();
    }

    private void afterChange() {
        refresh();
        onChanged.run();
    }

    private static String names(List<? extends User> users) {
        StringBuilder sb = new StringBuilder();
        for (User u : users) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(u.getusername());
        }
        return sb.toString();
    }

    private static String equipmentText(Assignment a) {
        StringBuilder sb = new StringBuilder();
        for (Resource r : a.getAssignedEquipment()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(r.getName());
        }
        return sb.toString();
    }
}
