package hospital.ui;

import hospital.concurrency.SynchronizationHandler;
import hospital.data.AuditLogger;
import hospital.data.ResourceDAO;
import hospital.model.Doctor;
import hospital.model.Nurse;
import hospital.model.ResourceStatus;
import hospital.model.User;
import hospital.service.DoctorBoard;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.Map;

/**
 * Coordinators and administrators bring doctors and nurses on or off duty while the app runs.
 * A doctor who is treating a patient or on break cannot go off duty. A nurse who is working cannot end a shift.
 */
public class StaffPanel extends JPanel {

    private final User activeUser;
    private final ResourceDAO resourceDAO;
    private final DoctorBoard doctorBoard;
    private final SynchronizationHandler sync;
    private final Runnable onChanged;

    private final DefaultTableModel doctorModel =
            new DefaultTableModel(new String[] {"Doctor ID", "Name", "Specialty", "On Duty", "Status"}, 0) {
                @Override public boolean isCellEditable(int r, int c) { return false; }
            };
    private final DefaultTableModel nurseModel =
            new DefaultTableModel(new String[] {"Nurse ID", "Name", "Shift Status"}, 0) {
                @Override public boolean isCellEditable(int r, int c) { return false; }
            };
    private final JTable doctorTable = new JTable(doctorModel);
    private final JTable nurseTable = new JTable(nurseModel);

    private java.util.List<Doctor> doctorRows = new java.util.ArrayList<>();
    private java.util.List<Nurse> nurseRows = new java.util.ArrayList<>();

    public StaffPanel(User activeUser, ResourceDAO resourceDAO, DoctorBoard doctorBoard,
                      SynchronizationHandler sync, Runnable onChanged) {
        super(new BorderLayout(8, 8));
        if (activeUser == null || resourceDAO == null || doctorBoard == null || sync == null) {
            throw new IllegalArgumentException("User and services are required.");
        }
        this.activeUser = activeUser;
        this.resourceDAO = resourceDAO;
        this.doctorBoard = doctorBoard;
        this.sync = sync;
        this.onChanged = onChanged == null ? () -> { } : onChanged;

        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        doctorTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        nurseTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        doctorTable.setRowHeight(22);
        nurseTable.setRowHeight(22);

        JPanel doctorPanel = new JPanel(new BorderLayout(4, 4));
        doctorPanel.setBorder(BorderFactory.createTitledBorder("Doctors"));
        doctorPanel.add(new JScrollPane(doctorTable), BorderLayout.CENTER);
        JPanel doctorButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton onDuty = new JButton("Put On Duty");
        onDuty.addActionListener(e -> putDoctorOnDuty());
        JButton offDuty = new JButton("Take Off Duty");
        offDuty.addActionListener(e -> takeDoctorOffDuty());
        doctorButtons.add(onDuty);
        doctorButtons.add(offDuty);
        doctorPanel.add(doctorButtons, BorderLayout.SOUTH);

        JPanel nursePanel = new JPanel(new BorderLayout(4, 4));
        nursePanel.setBorder(BorderFactory.createTitledBorder("Nurses"));
        nursePanel.add(new JScrollPane(nurseTable), BorderLayout.CENTER);
        JPanel nurseButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton startShift = new JButton("Start Shift");
        startShift.addActionListener(e -> setNurseShift(true));
        JButton endShift = new JButton("End Shift");
        endShift.addActionListener(e -> setNurseShift(false));
        nurseButtons.add(startShift);
        nurseButtons.add(endShift);
        nursePanel.add(nurseButtons, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, doctorPanel, nursePanel);
        split.setResizeWeight(0.5);
        add(split, BorderLayout.CENTER);
        refresh();
    }

    /** Everything the staff tables show, read on a worker thread. */
    private static final class Loaded {
        Map<String, DoctorBoard.DoctorStatus> board;
        java.util.List<Doctor> doctors;
        Map<String, ResourceStatus> staff;
        java.util.List<Nurse> nurses;
    }

    public void refresh() {
        Background.load(this, this::loadAll, this::apply);
    }

    private Loaded loadAll() {
        Loaded l = new Loaded();
        l.board = doctorBoard.snapshot();
        l.doctors = resourceDAO.loadAllDoctors();
        l.staff = resourceDAO.loadStaffStatuses();
        l.nurses = resourceDAO.loadAllNurses();
        return l;
    }

    private void apply(Loaded l) {
        String selDoc = doctorRows.isEmpty() || doctorTable.getSelectedRow() < 0 ? null
                : doctorRows.get(doctorTable.getSelectedRow()).getuserId();
        String selNurse = nurseRows.isEmpty() || nurseTable.getSelectedRow() < 0 ? null
                : nurseRows.get(nurseTable.getSelectedRow()).getuserId();

        doctorRows = l.doctors;
        doctorModel.setRowCount(0);
        for (Doctor d : doctorRows) {
            boolean on = l.board.containsKey(d.getuserId());
            doctorModel.addRow(new Object[] {
                    d.getuserId(), d.getusername(), d.getDiscipline(),
                    on ? "Yes" : "No", on ? l.board.get(d.getuserId()) : "OFF DUTY"
            });
        }

        nurseRows = l.nurses;
        nurseModel.setRowCount(0);
        for (Nurse n : nurseRows) {
            ResourceStatus st = l.staff.get(n.getuserId());
            nurseModel.addRow(new Object[] {
                    n.getuserId(), n.getusername(),
                    st == ResourceStatus.UNAVAILABLE ? "OFF SHIFT" : st
            });
        }

        restoreSelection(doctorTable, doctorRows, selDoc, Doctor::getuserId);
        restoreSelection(nurseTable, nurseRows, selNurse, Nurse::getuserId);
    }

    private static <T> void restoreSelection(JTable table, java.util.List<T> rows, String id,
                                             java.util.function.Function<T, String> key) {
        if (id == null) {
            return;
        }
        for (int i = 0; i < rows.size(); i++) {
            if (key.apply(rows.get(i)).equals(id)) {
                table.setRowSelectionInterval(i, i);
                return;
            }
        }
    }

    private void putDoctorOnDuty() {
        Doctor d = selectedDoctor();
        if (d == null) {
            return;
        }
        run(() -> {
            resourceDAO.updateDoctorOnDuty(d.getuserId(), true);
            doctorBoard.addDoctor(d);
        }, "DOCTOR_ON_DUTY", d.getusername() + " put on duty");
    }

    private void takeDoctorOffDuty() {
        Doctor d = selectedDoctor();
        if (d == null) {
            return;
        }
        run(() -> {
            doctorBoard.removeDoctor(d.getuserId());
            resourceDAO.updateDoctorOnDuty(d.getuserId(), false);
        }, "DOCTOR_OFF_DUTY", d.getusername() + " taken off duty");
    }

    private void setNurseShift(boolean starting) {
        int row = nurseTable.getSelectedRow();
        if (row < 0 || row >= nurseRows.size()) {
            info("Select a nurse first.");
            return;
        }
        Nurse n = nurseRows.get(row);
        run(() -> {
            ResourceStatus current = resourceDAO.loadStaffStatuses().get(n.getuserId());
            if (starting && current != ResourceStatus.UNAVAILABLE) {
                throw new IllegalStateException(n.getusername() + " is already on shift.");
            }
            if (!starting && current != ResourceStatus.AVAILABLE) {
                throw new IllegalStateException(n.getusername() + " cannot end shift while " + current + ".");
            }
            resourceDAO.updateStaffStatus(n.getuserId(),
                    starting ? ResourceStatus.AVAILABLE : ResourceStatus.UNAVAILABLE, null);
        }, starting ? "NURSE_SHIFT_START" : "NURSE_SHIFT_END",
           n.getusername() + (starting ? " started shift" : " ended shift"));
    }

    private Doctor selectedDoctor() {
        int row = doctorTable.getSelectedRow();
        if (row < 0 || row >= doctorRows.size()) {
            info("Select a doctor first.");
            return null;
        }
        return doctorRows.get(row);
    }

    /** Runs a staff change off the screen thread. Rule errors are shown as messages. */
    private void run(Runnable change, String action, String detail) {
        Background.run(null, () -> {
            sync.write(change);
            AuditLogger.log(activeUser.getuserId(), action, detail);
            return null;
        }, ok -> {
            refresh();
            onChanged.run();
        }, ex -> {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Not Allowed", JOptionPane.WARNING_MESSAGE);
            refresh();
        });
    }

    private void info(String msg) {
        JOptionPane.showMessageDialog(this, msg, "Staff", JOptionPane.INFORMATION_MESSAGE);
    }
}
