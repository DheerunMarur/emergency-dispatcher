package hospital.ui;

import hospital.concurrency.DoctorMonitor.DoctorSuggestion;
import hospital.data.AuditLogger;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.Patient;
import hospital.model.PriorityQueueManager;
import hospital.model.SeverityLevel;
import hospital.model.User;
import hospital.model.UserRole;
import hospital.model.patientStatus;
import hospital.service.DoctorBoard;
import hospital.service.DoctorBoard.DoctorStatus;

import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Top: every on-duty doctor (everyone can view; a doctor can only change their OWN break).
 * Bottom: the waiting patients in queue (priority) order, with the doctor monitor's suggestions marked.
 */
public class DoctorBoardPanel extends JPanel {

    private static final String ALL = "All specialties";
    private static final String[] WAITING_COLUMNS =
            {"#", "ID", "Name", "Colour", "Score", "Specialties", "Monitor suggests"};
    private static final int WAITING_COLOUR_COLUMN = 3;

    private final User activeUser;
    private final DoctorBoard doctorBoard;
    private final PriorityQueueManager queueManager;
    private final Supplier<List<Doctor>> doctorSource;
    private final Consumer<Patient> dispatchAction;
    private final boolean isDoctorUser;
    private final String ownId;

    private final JComboBox<Object> filterBox = new JComboBox<>();
    private final JButton breakButton = new JButton();
    private final DefaultTableModel model;
    private final JTable table;
    private final List<Doctor> rowDoctors = new ArrayList<>();
    private boolean ownRowSelected = false;

    private final DefaultTableModel waitingModel;
    private final JTable waitingTable;
    private List<Patient> waitingRows = new ArrayList<>();

    // patientId -> (doctorId -> doctor) for the doctors the monitor suggested for that patient
    private final Map<String, Map<String, Doctor>> suggestions = new LinkedHashMap<>();

    public DoctorBoardPanel(User activeUser, DoctorBoard doctorBoard, Supplier<List<Doctor>> doctorSource,
                            PriorityQueueManager queueManager, Consumer<Patient> dispatchAction) {
        super(new BorderLayout(8, 8));
        if (activeUser == null || doctorBoard == null || doctorSource == null
                || queueManager == null || dispatchAction == null) {
            throw new IllegalArgumentException("User, board, doctor list, queue and dispatch action are required.");
        }
        this.activeUser = activeUser;
        this.doctorBoard = doctorBoard;
        this.queueManager = queueManager;
        this.dispatchAction = dispatchAction;
        this.isDoctorUser = activeUser.getrole() == UserRole.DOCTOR;
        this.ownId = activeUser.getuserId();

        this.doctorSource = doctorSource;

        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        model = new DefaultTableModel(new String[] {"Doctor ID", "Name", "Specialty", "Status", "Patient"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(22);
        table.setDefaultRenderer(Object.class, new DoctorRowRenderer());
        table.getSelectionModel().addListSelectionListener(e -> updateBreakButton());

        waitingModel = new DefaultTableModel(WAITING_COLUMNS, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        waitingTable = new JTable(waitingModel);
        waitingTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        waitingTable.setRowHeight(24);
        waitingTable.setFillsViewportHeight(true);
        waitingTable.setDefaultRenderer(Object.class, new WaitingRowRenderer());
        waitingTable.getColumnModel().getColumn(0).setMaxWidth(40);
        waitingTable.getColumnModel().getColumn(5).setPreferredWidth(240);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, buildBoard(), buildWaiting());
        split.setResizeWeight(0.5);
        add(split, BorderLayout.CENTER);

        refresh();
    }

    private JPanel buildBoard() {
        filterBox.addItem(ALL);
        for (Discipline d : Discipline.values()) {
            filterBox.addItem(d);
        }
        filterBox.addActionListener(e -> refresh());

        breakButton.setText(isDoctorUser ? "Toggle My Break" : "Toggle Break");
        breakButton.addActionListener(e -> toggleBreak());

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        top.add(new JLabel("Show:"));
        top.add(filterBox);
        top.add(breakButton);
        if (isDoctorUser) {
            JLabel hint = new JLabel("You can view everyone, but only change your own break (your row is highlighted).");
            hint.setForeground(Color.DARK_GRAY);
            top.add(hint);
        }

        JPanel board = new JPanel(new BorderLayout(4, 4));
        board.add(top, BorderLayout.NORTH);
        board.add(new JScrollPane(table), BorderLayout.CENTER);
        return board;
    }

    private JPanel buildWaiting() {
        JButton acceptButton = new JButton(isDoctorUser ? "Accept Patient (assign to me)" : "Accept (Dispatch)");
        acceptButton.addActionListener(e -> acceptSelected());
        JButton dismissButton = new JButton("Dismiss Suggestion");
        dismissButton.addActionListener(e -> dismissSelected());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(dismissButton);
        buttons.add(acceptButton);

        JPanel panel = new JPanel(new BorderLayout(4, 4));
        panel.setBorder(BorderFactory.createTitledBorder("Waiting patients in priority order (doctor monitor suggestions marked)"));
        panel.add(new JScrollPane(waitingTable), BorderLayout.CENTER);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    /** Everything the board shows, read on a worker thread. */
    private static final class Loaded {
        Map<String, DoctorStatus> statuses;
        List<Doctor> doctors;
        Map<String, String> current = new java.util.HashMap<>();
        List<Patient> waiting;
    }

    public void refresh() {
        Background.load(this, this::loadAll, this::applyAll);
    }

    private Loaded loadAll() {
        Loaded l = new Loaded();
        l.statuses = doctorBoard.snapshot();
        l.doctors = doctorSource.get();
        for (String id : l.statuses.keySet()) {
            l.current.put(id, doctorBoard.currentPatientOf(id));
        }
        l.waiting = queueManager.getQueueSnapshot();
        return l;
    }

    private void applyAll(Loaded l) {
        applyBoard(l);
        applyWaiting(l);
    }

    private void applyBoard(Loaded l) {
        String selectedId = selectedDoctorId();
        Object filter = filterBox.getSelectedItem();
        Map<String, DoctorStatus> statuses = l.statuses;

        model.setRowCount(0);
        rowDoctors.clear();
        for (Doctor d : onDutyNow(l)) {
            if (filter instanceof Discipline && d.getDiscipline() != filter) {
                continue;
            }
            String patient = l.current.get(d.getuserId());
            model.addRow(new Object[] {
                    d.getuserId(), d.getusername(), d.getDiscipline(),
                    statuses.get(d.getuserId()), patient == null ? "" : patient
            });
            rowDoctors.add(d);
        }

        if (selectedId != null) {
            for (int i = 0; i < rowDoctors.size(); i++) {
                if (rowDoctors.get(i).getuserId().equals(selectedId)) {
                    table.setRowSelectionInterval(i, i);
                }
            }
        } else if (isDoctorUser && !ownRowSelected) {
            selectOwnRow(); // first load: start with my own row, so "Toggle My Break" works straight away
            ownRowSelected = true;
        }
        updateBreakButton();
    }

    private void applyWaiting(Loaded l) {
        Patient selected = selectedPatient();
        Map<String, DoctorStatus> statuses = l.statuses;
        waitingRows = l.waiting; // already in priority order
        pruneSuggestions(statuses);

        waitingModel.setRowCount(0);
        int position = 1;
        for (Patient p : waitingRows) {
            waitingModel.addRow(new Object[] {
                    position++, p.getId(), p.getName(), p.getColourLevel(), p.getSeverityScore(),
                    disciplinesText(p.getRequiredDisciplines()), suggestedText(p.getId())
            });
        }
        if (selected != null) {
            for (int i = 0; i < waitingRows.size(); i++) {
                if (waitingRows.get(i).getId().equals(selected.getId())) {
                    waitingTable.setRowSelectionInterval(i, i);
                    break;
                }
            }
        }
    }

    /** Doctors currently on the board, from the loaded data. */
    private List<Doctor> onDutyNow(Loaded l) {
        List<Doctor> result = new ArrayList<>();
        for (Doctor d : l.doctors) {
            if (l.statuses.containsKey(d.getuserId())) {
                result.add(d);
            }
        }
        return result;
    }

    private String selectedDoctorId() {
        int row = table.getSelectedRow();
        return (row < 0 || row >= rowDoctors.size()) ? null : rowDoctors.get(row).getuserId();
    }

    private Patient selectedPatient() {
        int row = waitingTable.getSelectedRow();
        return (row < 0 || row >= waitingRows.size()) ? null : waitingRows.get(row);
    }

    private void selectOwnRow() {
        for (int i = 0; i < rowDoctors.size(); i++) {
            if (rowDoctors.get(i).getuserId().equals(ownId)) {
                table.setRowSelectionInterval(i, i);
                return;
            }
        }
    }

    /** A doctor may only press the button when their own row (or no row) is selected. */
    private void updateBreakButton() {
        if (!isDoctorUser) {
            breakButton.setEnabled(true);
            return;
        }
        String id = selectedDoctorId();
        boolean ownOrNone = id == null || id.equals(ownId);
        breakButton.setEnabled(ownOrNone);
        breakButton.setToolTipText(ownOrNone ? null : "You can only change your own break.");
    }

    private void toggleBreak() {
        String id = selectedDoctorId();
        if (isDoctorUser) {
            if (id != null && !id.equals(ownId)) {
                JOptionPane.showMessageDialog(this, "You can only change your own break status.",
                        "Not Allowed", JOptionPane.WARNING_MESSAGE);
                return;
            }
            id = ownId;
        } else if (id == null) {
            JOptionPane.showMessageDialog(this, "Select a doctor first.",
                    "No Doctor Selected", JOptionPane.WARNING_MESSAGE);
            return;
        }
        final String target = id;
        Background.run(null, () -> {
            if (!doctorBoard.isOnBoard(target)) {
                throw new IllegalStateException("You are not on duty, so you are not on the board.");
            }
            boolean goingOnBreak = doctorBoard.snapshot().get(target) != DoctorStatus.ON_BREAK;
            doctorBoard.setOnBreak(target, goingOnBreak);
            AuditLogger.log(activeUser.getuserId(), goingOnBreak ? "DOCTOR_BREAK" : "DOCTOR_RETURN",
                    "Doctor " + target + (goingOnBreak ? " went on break" : " returned from break"));
            return null;
        }, ok -> refresh(),
           ex -> {
               JOptionPane.showMessageDialog(this, ex.getMessage(), "Not Allowed", JOptionPane.WARNING_MESSAGE);
               refresh();
           });
    }

    /** Called when the doctor monitor suggests a free doctor for a waiting patient. */
    public void addSuggestion(DoctorSuggestion s) {
        suggestions.computeIfAbsent(s.getPatient().getId(), k -> new LinkedHashMap<>())
                .put(s.getDoctor().getuserId(), s.getDoctor());
        refresh();
    }

    /** Forget suggestions whose doctor is no longer free or whose patient is no longer waiting. */
    private void pruneSuggestions(Map<String, DoctorStatus> statuses) {
        Set<String> waitingIds = new HashSet<>();
        for (Patient p : waitingRows) {
            if (p.getStatus() == patientStatus.WAITING) {
                waitingIds.add(p.getId());
            }
        }
        Iterator<Map.Entry<String, Map<String, Doctor>>> it = suggestions.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Map<String, Doctor>> entry = it.next();
            if (!waitingIds.contains(entry.getKey())) {
                it.remove();
                continue;
            }
            entry.getValue().keySet().removeIf(docId -> statuses.get(docId) != DoctorStatus.FREE);
            if (entry.getValue().isEmpty()) {
                it.remove();
            }
        }
    }

    private String suggestedText(String patientId) {
        Map<String, Doctor> docs = suggestions.get(patientId);
        if (docs == null || docs.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Doctor d : docs.values()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(d.getusername());
        }
        return sb.toString();
    }

    private void dismissSelected() {
        Patient p = selectedPatient();
        if (p == null) {
            JOptionPane.showMessageDialog(this, "Select a patient first.",
                    "Nothing Selected", JOptionPane.WARNING_MESSAGE);
            return;
        }
        suggestions.remove(p.getId());
        refresh();
    }

    private void acceptSelected() {
        Patient p = selectedPatient();
        if (p == null) {
            JOptionPane.showMessageDialog(this, "Select a patient in the list first.",
                    "Nothing Selected", JOptionPane.WARNING_MESSAGE);
            return;
        }
        dispatchAction.accept(p);
        refresh();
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

    /** Doctor table: the logged-in doctor's own row is highlighted and bold. */
    private class DoctorRowRenderer extends DefaultTableCellRenderer {
        private final Color OWN_BG = new Color(210, 228, 250);

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
            boolean own = isDoctorUser && row < rowDoctors.size()
                    && rowDoctors.get(row).getuserId().equals(ownId);
            setFont(getFont().deriveFont(own ? Font.BOLD : Font.PLAIN));
            if (!isSelected) {
                setBackground(own ? OWN_BG : t.getBackground());
            }
            return this;
        }
    }

    /** Waiting table: row colour follows the triage colour, like the Queue tab. */
    private static class WaitingRowRenderer extends DefaultTableCellRenderer {
        private static final Color RED_BG = new Color(255, 205, 205);
        private static final Color YELLOW_BG = new Color(255, 243, 190);
        private static final Color GREEN_BG = new Color(212, 240, 212);

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(t, value, isSelected, hasFocus, row, column);
            if (!isSelected) {
                Object colour = t.getValueAt(row, WAITING_COLOUR_COLUMN);
                if (colour == SeverityLevel.RED) {
                    setBackground(RED_BG);
                } else if (colour == SeverityLevel.YELLOW) {
                    setBackground(YELLOW_BG);
                } else {
                    setBackground(GREEN_BG);
                }
            }
            return this;
        }
    }
}
