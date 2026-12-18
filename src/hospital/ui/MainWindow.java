package hospital.ui;

import hospital.concurrency.AutoRefreshWorker;
import hospital.concurrency.DoctorMonitor.DoctorSuggestion;
import hospital.concurrency.SynchronizationHandler;
import hospital.data.AuditLogger;
import hospital.data.Database;
import hospital.data.PatientDAO;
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
import hospital.model.patientStatus;
import hospital.service.DoctorBoard;
import hospital.service.MatchResult;
import hospital.service.PreemptionManager;
import hospital.service.ResourceMatcher;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;


public class MainWindow extends JFrame {

    private final User activeUser;
    private final SynchronizationHandler sync;
    private final PriorityQueueManager queueManager;
    private final PatientDAO patientDAO;
    private final ResourceDAO resourceDAO;
    private final DoctorBoard doctorBoard;
    private final ResourceMatcher resourceMatcher;
    private final PreemptionManager preemptionManager;

    private final JTabbedPane tabs = new JTabbedPane();
    private final JLabel statusBar = new JLabel(" ");

    private final QueueTablePanel queuePanel;
    private final VitalsEntryPanel vitalsPanel;
    private final DoctorBoardPanel doctorPanel;
    private final ResourcePanel resourcePanel;
    private final ActiveCasesPanel casesPanel;
    private StaffPanel staffPanel;      // coordinators and administrators
    private AccountsPanel accountsPanel; // administrators only
    private AuditLogPanel auditPanel;   // administrators only

    private final AutoRefreshWorker refreshWorker;
    private Runnable onLogout; // set by Main: shows the login screen again

    public MainWindow(User activeUser, SynchronizationHandler sync, PriorityQueueManager queueManager,
                      PatientDAO patientDAO, ResourceDAO resourceDAO, DoctorBoard doctorBoard,
                      ResourceMatcher resourceMatcher, PreemptionManager preemptionManager) {
        super("Emergency Dispatcher");
        if (activeUser == null || sync == null || queueManager == null || patientDAO == null
                || resourceDAO == null || doctorBoard == null || resourceMatcher == null
                || preemptionManager == null) {
            throw new IllegalArgumentException("MainWindow needs every service from Main.");
        }
        this.activeUser = activeUser;
        this.sync = sync;
        this.queueManager = queueManager;
        this.patientDAO = patientDAO;
        this.resourceDAO = resourceDAO;
        this.doctorBoard = doctorBoard;
        this.resourceMatcher = resourceMatcher;
        this.preemptionManager = preemptionManager;

        // Build the tabs. this::dispatchPatient passes our method as a Consumer<Patient>.
        TriagePanel triagePanel = new TriagePanel(activeUser, patientDAO, queueManager, sync, this::refreshAll);
        vitalsPanel = new VitalsEntryPanel(activeUser, patientDAO, queueManager, sync);
        queuePanel = new QueueTablePanel(queueManager, this::dispatchPatient);
        doctorPanel = new DoctorBoardPanel(activeUser, doctorBoard, resourceDAO::loadAllDoctors, queueManager, this::dispatchPatient);
        casesPanel = new ActiveCasesPanel(activeUser, resourceDAO, preemptionManager, queueManager, sync, this::refreshAll);
        if (activeUser.getrole() == UserRole.DOCTOR) {
            queuePanel.setDispatchButtonText("Accept Selected Patient (assign to me)");
        }
        resourcePanel = new ResourcePanel(resourceDAO, doctorBoard);

        tabs.addTab("Triage", triagePanel);
        tabs.addTab("Vitals", vitalsPanel);
        tabs.addTab("Queue", queuePanel);
        tabs.addTab("Doctors", doctorPanel);
        tabs.addTab("Active Cases", casesPanel);
        tabs.addTab("Resources", resourcePanel);
        if (activeUser.getrole() == UserRole.COORDINATOR || activeUser.getrole() == UserRole.ADMINISTRATOR) {
            staffPanel = new StaffPanel(activeUser, resourceDAO, doctorBoard, sync, this::refreshAll);
            tabs.addTab("Staff", staffPanel);
        }
        if (activeUser.getrole() == UserRole.ADMINISTRATOR) {
            accountsPanel = new AccountsPanel(activeUser);
            tabs.addTab("Accounts", accountsPanel);
            auditPanel = new AuditLogPanel();
            tabs.addTab("Audit Log", auditPanel);
        }
        tabs.addChangeListener(e -> refreshVisibleTab());

        setLayout(new BorderLayout());
        add(buildHeader(), BorderLayout.NORTH);
        add(tabs, BorderLayout.CENTER);
        add(statusBar, BorderLayout.SOUTH);
        statusBar.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));

        refreshWorker = new AutoRefreshWorker(this::refreshVisibleTab);

        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });

        setSize(1100, 700);
        setLocationRelativeTo(null);
        refreshWorker.start();
        updateStatusBar();
    }

    private JPanel buildHeader() {
        JLabel title = new JLabel("Emergency Dispatcher");
        title.setFont(new Font("SansSerif", Font.BOLD, 18));
        title.setForeground(Color.WHITE);

        JLabel who = new JLabel("Signed in: " + activeUser.getusername() + " (" + activeUser.getrole() + ")");
        who.setForeground(Color.WHITE);

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(new Color(28, 54, 85));
        header.setBorder(BorderFactory.createEmptyBorder(10, 14, 10, 14));
        header.add(title, BorderLayout.WEST);

        JButton logoutButton = new JButton("Log Out");
        logoutButton.setFocusPainted(false);
        logoutButton.addActionListener(e -> logout());

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0));
        right.setOpaque(false);
        right.add(who);
        right.add(logoutButton);
        header.add(right, BorderLayout.EAST);
        return header;
    }

    private void refreshVisibleTab() {
        Component visible = tabs.getSelectedComponent();
        if (visible == queuePanel) {
            queuePanel.refresh();
        } else if (visible == doctorPanel) {
            doctorPanel.refresh();
        } else if (visible == resourcePanel) {
            resourcePanel.refresh();
        } else if (visible == casesPanel) {
            casesPanel.refresh();
        } else if (visible == staffPanel && staffPanel != null) {
            staffPanel.refresh();
        } else if (visible == accountsPanel && accountsPanel != null) {
            accountsPanel.refresh();
        }
        updateStatusBar();
    }

    private void refreshAll() {
        queuePanel.refresh();
        doctorPanel.refresh();
        resourcePanel.refresh();
        casesPanel.refresh();
        if (staffPanel != null) {
            staffPanel.refresh();
        }
        vitalsPanel.reloadPatients();
        if (auditPanel != null) {
            auditPanel.refresh();
        }
        updateStatusBar();
    }

    private void updateStatusBar() {
        Background.load(this, queueManager::getQueueSnapshot, waiting -> {
            Patient next = waiting.isEmpty() ? null : waiting.get(0);
            String nextText = next == null ? "none"
                    : next.getId() + " " + next.getName() + " (" + next.getColourLevel() + ")";
            statusBar.setText("Waiting: " + waiting.size() + "    Next: " + nextText);
        });
    }

    public void showSuggestion(DoctorSuggestion suggestion) {
        doctorPanel.addSuggestion(suggestion);
    }

    private void dispatchPatient(Patient patient) {
        UserRole role = activeUser.getrole();
        if (role == UserRole.DOCTOR) {
            acceptAsDoctor(patient);
            return;
        }
        if (role != UserRole.COORDINATOR && role != UserRole.ADMINISTRATOR) {
            JOptionPane.showMessageDialog(this, "Only a coordinator or administrator can dispatch patients.",
                    "Permission Denied", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (patient.getStatus() != patientStatus.WAITING) {
            JOptionPane.showMessageDialog(this, patient.getId() + " is no longer waiting.",
                    "Already Dispatched", JOptionPane.INFORMATION_MESSAGE);
            refreshAll();
            return;
        }

        Background.run(null, () -> resourceMatcher.findMatch(patient), result -> {
            if (result.isMatched()) {
                confirmAndSave(patient, result);
            } else if (patient.getColourLevel() == SeverityLevel.RED) {
                offerPreemption(patient, result.getShortages());
            } else {
                JOptionPane.showMessageDialog(this,
                        "Cannot dispatch " + patient.getName() + " yet:\n• " + String.join("\n• ", result.getShortages()),
                        "Resources Unavailable", JOptionPane.WARNING_MESSAGE);
            }
            refreshAll();
        }, ex -> {
            JOptionPane.showMessageDialog(this, "Dispatch failed:\n" + ex.getMessage(),
                    "Dispatch Error", JOptionPane.ERROR_MESSAGE);
            refreshAll();
        });
    }

    /** A doctor takes a patient personally, whatever specialties the patient was triaged for. */
    private void acceptAsDoctor(Patient patient) {
        if (patient.getStatus() != patientStatus.WAITING) {
            JOptionPane.showMessageDialog(this, patient.getId() + " is no longer waiting.",
                    "Already Taken", JOptionPane.INFORMATION_MESSAGE);
            refreshAll();
            return;
        }
        Doctor me = currentDoctor();
        if (me == null) {
            JOptionPane.showMessageDialog(this, "Your doctor record could not be found.",
                    "Cannot Accept", JOptionPane.ERROR_MESSAGE);
            return;
        }
        Background.run(null, () -> resourceMatcher.findMatchForDoctor(patient, me), result -> {
            if (result.isMatched()) {
                confirmAndSave(patient, result);
            } else {
                JOptionPane.showMessageDialog(this,
                        "Cannot accept " + patient.getName() + " yet:\n• " + String.join("\n• ", result.getShortages()),
                        "Cannot Accept", JOptionPane.WARNING_MESSAGE);
            }
            refreshAll();
        }, ex -> {
            JOptionPane.showMessageDialog(this, "Accept failed:\n" + ex.getMessage(),
                    "Accept Error", JOptionPane.ERROR_MESSAGE);
            refreshAll();
        });
    }

    /** Undoes a partial dispatch so nothing stays half-claimed. */
    private void releaseClaims(List<Doctor> claimed, Patient patient) {
        for (Doctor d : claimed) {
            try {
                doctorBoard.freeDoctor(d.getuserId());
            } catch (RuntimeException ignored) {
                // already released
            }
        }
        patientDAO.updateStatus(patient.getId(), patientStatus.WAITING);
    }

    private Doctor currentDoctor() {
        if (activeUser instanceof Doctor) {
            return (Doctor) activeUser;
        }
        for (Doctor d : resourceDAO.loadAllDoctors()) {
            if (d.getuserId().equals(activeUser.getuserId())) {
                return d;
            }
        }
        return null;
    }

    private void confirmAndSave(Patient patient, MatchResult result) {
        Assignment a = result.getAssignment();
        int answer = JOptionPane.showConfirmDialog(this, describeAssignment(a, result),
                "Confirm Dispatch", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) {
            return;
        }

        final java.util.List<Doctor> claimed = new java.util.ArrayList<>();
        Background.run(null, () -> {
            sync.write(() -> {
                // Claim the patient first: fails if another window already dispatched them.
                if (!patientDAO.claimWaiting(patient.getId())) {
                    throw new IllegalStateException(patient.getId() + " was already taken by another user.");
                }
                try {
                    for (Doctor d : a.getAssignedDoctors()) {
                        doctorBoard.assignDoctor(d.getuserId(), patient.getId());
                        claimed.add(d);
                    }
                    resourceDAO.saveAssignment(a); // resources are claimed here too (conditional)
                } catch (RuntimeException ex) {
                    releaseClaims(claimed, patient);
                    throw ex;
                }
                patient.setStatus(patientStatus.ASSIGNED);
                queueManager.removePatient(patient);
            });
            return null;
        }, ok -> {
            AuditLogger.log(activeUser.getuserId(), "DISPATCH",
                    patient.getId() + " assigned " + a.getAssignmentId()
                            + (result.hasCover() ? " using cover doctor(s) " + result.getCoverDoctorIds() : ""));
            refreshAll();
        }, ex -> {
            JOptionPane.showMessageDialog(this,
                    "Could not dispatch " + patient.getName() + ":\n" + ex.getMessage()
                            + "\nThe queue and doctors have been refreshed; please check and try again.",
                    "Dispatch Failed", JOptionPane.WARNING_MESSAGE);
            refreshAll();
        });
    }

    private void offerPreemption(Patient patient, List<String> shortages) {
        List<Assignment> candidates = preemptionManager.findCandidates(patient);
        if (candidates.isEmpty()) {
            JOptionPane.showMessageDialog(this,
                    "RED patient " + patient.getName() + " cannot be matched and no elective case can be paused:\n• "
                            + String.join("\n• ", shortages),
                    "No Resources", JOptionPane.ERROR_MESSAGE);
            return;
        }

        PreemptionDialog dialog = new PreemptionDialog(this, patient, candidates, preemptionManager, activeUser);
        dialog.setVisible(true); // modal: waits here until the dialog closes

        if (dialog.isCompleted()) {
            sync.write(() -> {
                patient.setStatus(patientStatus.ASSIGNED);
                queueManager.removePatient(patient);
            });
        }
    }

    private String describeAssignment(Assignment a, MatchResult result) {
        StringBuilder sb = new StringBuilder();
        sb.append("Dispatch ").append(a.getPatient().getName()).append(" (").append(a.getPatient().getId()).append(")?\n\n");
        if (a.getBayOrTheatre() != null) {
            sb.append("Location: ").append(a.getBayOrTheatre().getName()).append('\n');
        }
        for (Doctor d : a.getAssignedDoctors()) {
            sb.append("Doctor: ").append(d.getusername()).append(" (").append(d.getDiscipline()).append(")");
            if (result.getCoverDoctorIds().contains(d.getuserId())) {
                sb.append("  ← COVER, not the exact specialty");
            }
            sb.append('\n');
        }
        for (Nurse n : a.getAssignedNurses()) {
            sb.append("Nurse: ").append(n.getusername()).append('\n');
        }
        for (Resource r : a.getAssignedEquipment()) {
            sb.append("Equipment: ").append(r.getName()).append('\n');
        }
        return sb.toString();
    }

    /** Called by Main. When set, Log Out returns to the login screen instead of exiting. */
    public void setOnLogout(Runnable onLogout) {
        this.onLogout = onLogout;
    }

    private void logout() {
        int answer = JOptionPane.showConfirmDialog(this, "Log out " + activeUser.getusername() + "?",
                "Log Out", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        if (onLogout == null) { // no login screen to return to: behave like closing the window
            shutdown();
            return;
        }
        refreshWorker.stop();
        AuditLogger.log(activeUser.getuserId(), "LOGOUT", activeUser.getusername() + " logged out");
        dispose();
        onLogout.run();
    }

    private void shutdown() {
        refreshWorker.stop();
        AuditLogger.log(activeUser.getuserId(), "LOGOUT", activeUser.getusername() + " closed the application");
        Database.closeAll();
        dispose();
        System.exit(0);
    }
}