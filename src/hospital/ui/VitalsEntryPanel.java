package hospital.ui;

import hospital.concurrency.SynchronizationHandler;
import hospital.data.AuditLogger;
import hospital.data.ConfigManager;
import hospital.data.PatientDAO;
import hospital.model.AlertRule;
import hospital.model.Patient;
import hospital.model.PriorityQueueManager;
import hospital.model.User;
import hospital.model.Vitals;
import hospital.model.patientStatus;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.time.LocalDateTime;

public class VitalsEntryPanel extends JPanel {

    private static final Color OK_COLOUR = new Color(46, 125, 50);
    private static final Color ALERT_COLOUR = new Color(198, 40, 40);

    private final User activeUser;
    private final PatientDAO patientDAO;
    private final PriorityQueueManager queueManager;
    private final SynchronizationHandler sync;
    private final AlertRule alertRule = new AlertRule();

    private final JComboBox<Patient> patientBox = new JComboBox<>();

    private final JSpinner systolicSpinner = new JSpinner(new SpinnerNumberModel(120, 1, 300, 1));
    private final JSpinner pulseSpinner = new JSpinner(new SpinnerNumberModel(80, 1, 250, 1));
    private final JSpinner spo2Spinner = new JSpinner(new SpinnerNumberModel(98, 0, 100, 1));
    private final JSpinner tempSpinner = new JSpinner(new SpinnerNumberModel(37.0, 25.0, 45.0, 0.1));
    private final JSpinner respSpinner = new JSpinner(new SpinnerNumberModel(16, 1, 60, 1));

    private final JLabel systolicBadge = new JLabel();
    private final JLabel pulseBadge = new JLabel();
    private final JLabel spo2Badge = new JLabel();
    private final JLabel tempBadge = new JLabel();
    private final JLabel respBadge = new JLabel();
    private final JLabel overallBadge = new JLabel(" ", SwingConstants.CENTER);

    private final DefaultTableModel historyModel;

    public VitalsEntryPanel(User activeUser, PatientDAO patientDAO,
                            PriorityQueueManager queueManager, SynchronizationHandler sync) {
        super(new BorderLayout(10, 10));
        if (activeUser == null || patientDAO == null || queueManager == null || sync == null) {
            throw new IllegalArgumentException("User, PatientDAO, queue and lock are required.");
        }
        this.activeUser = activeUser;
        this.patientDAO = patientDAO;
        this.queueManager = queueManager;
        this.sync = sync;

        historyModel = new DefaultTableModel(
                new String[] {"Reading", "Systolic", "Pulse", "SpO2 %", "Temp °C", "Resp"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };

        setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        add(buildTop(), BorderLayout.NORTH);
        add(buildEntryForm(), BorderLayout.WEST);
        add(buildHistory(), BorderLayout.CENTER);

        for (JSpinner s : new JSpinner[] {systolicSpinner, pulseSpinner, spo2Spinner, tempSpinner, respSpinner}) {
            s.addChangeListener(e -> updateBadges());
        }
        patientBox.addActionListener(e -> loadHistory());

        reloadPatients();
        updateBadges();
    }

    private JPanel buildTop() {
        patientBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof Patient) {
                    Patient p = (Patient) value;
                    setText(p.getId() + "  " + p.getName() + "  [" + p.getColourLevel() + ", "
                            + p.getStatus() + "]");
                } else {
                    setText("No active patients");
                }
                return this;
            }
        });

        JButton reloadButton = new JButton("Reload Patients");
        reloadButton.addActionListener(e -> reloadPatients());

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        top.add(new JLabel("Patient:"));
        top.add(patientBox);
        top.add(reloadButton);
        return top;
    }

    private JPanel buildEntryForm() {
        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createTitledBorder("New reading"));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(5, 6, 5, 6);
        c.anchor = GridBagConstraints.WEST;

        addVitalRow(form, c, 0, "Systolic BP (mmHg)", systolicSpinner, systolicBadge);
        addVitalRow(form, c, 1, "Pulse (bpm)", pulseSpinner, pulseBadge);
        addVitalRow(form, c, 2, "SpO2 (%)", spo2Spinner, spo2Badge);
        addVitalRow(form, c, 3, "Temperature (°C)", tempSpinner, tempBadge);
        addVitalRow(form, c, 4, "Respiratory rate (/min)", respSpinner, respBadge);

        overallBadge.setOpaque(true);
        overallBadge.setFont(overallBadge.getFont().deriveFont(Font.BOLD, 14f));
        overallBadge.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        c.gridx = 0;
        c.gridy = 5;
        c.gridwidth = 3;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(overallBadge, c);

        JButton saveButton = new JButton("Record Vitals");
        saveButton.addActionListener(e -> recordVitals());
        c.gridy = 6;
        form.add(saveButton, c);
        return form;
    }

    private void addVitalRow(JPanel form, GridBagConstraints c, int row,
                             String label, JSpinner spinner, JLabel badge) {
        c.gridwidth = 1;
        c.fill = GridBagConstraints.NONE;
        c.gridy = row;
        c.gridx = 0;
        form.add(new JLabel(label), c);
        c.gridx = 1;
        form.add(spinner, c);
        c.gridx = 2;
        badge.setOpaque(true);
        badge.setForeground(Color.WHITE);
        badge.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
        form.add(badge, c);
    }

    private JScrollPane buildHistory() {
        JTable table = new JTable(historyModel);
        table.setFillsViewportHeight(true);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createTitledBorder("Previous readings (newest first)"));
        return scroll;
    }

    private void updateBadges() {
        int systolic = (Integer) systolicSpinner.getValue();
        int pulse = (Integer) pulseSpinner.getValue();
        int spo2 = (Integer) spo2Spinner.getValue();
        double temp = (Double) tempSpinner.getValue();
        int resp = (Integer) respSpinner.getValue();

        boolean anyAlert = false;
        anyAlert |= setBadge(systolicBadge, systolic, ConfigManager.getMinSystolicBp(), ConfigManager.getMaxSystolicBp());
        anyAlert |= setBadge(pulseBadge, pulse, ConfigManager.getMinPulse(), ConfigManager.getMaxPulse());
        anyAlert |= setBadge(spo2Badge, spo2, ConfigManager.getMinSpO2(), 100);
        anyAlert |= setBadge(tempBadge, temp, ConfigManager.getMinTemperature(), ConfigManager.getMaxTemperature());
        anyAlert |= setBadge(respBadge, resp, ConfigManager.getMinRespiratoryRate(), ConfigManager.getMaxRespiratoryRate());

        overallBadge.setText(anyAlert ? "ALERT: values outside safe range" : "All vitals within range");
        overallBadge.setBackground(anyAlert ? ALERT_COLOUR : OK_COLOUR);
        overallBadge.setForeground(Color.WHITE);
    }

    private boolean setBadge(JLabel badge, double value, double min, double max) {
        if (value < min) {
            badge.setText("LOW");
            badge.setBackground(ALERT_COLOUR);
            return true;
        }
        if (value > max) {
            badge.setText("HIGH");
            badge.setBackground(ALERT_COLOUR);
            return true;
        }
        badge.setText("OK");
        badge.setBackground(OK_COLOUR);
        return false;
    }

    public void reloadPatients() {
        Patient previous = (Patient) patientBox.getSelectedItem();
        Background.load(this, () -> {
            java.util.List<Patient> active = new java.util.ArrayList<>();
            for (Patient p : patientDAO.loadAllPatients()) {
                patientStatus s = p.getStatus();
                if (s != patientStatus.COMPLETED && s != patientStatus.CANCELLED) {
                    active.add(p);
                }
            }
            return active;
        }, active -> {
            patientBox.removeAllItems();
            for (Patient p : active) {
                patientBox.addItem(p);
            }
            // Keep the same patient selected after a reload, if they are still there.
            if (previous != null) {
                for (int i = 0; i < patientBox.getItemCount(); i++) {
                    if (patientBox.getItemAt(i).getId().equals(previous.getId())) {
                        patientBox.setSelectedIndex(i);
                        break;
                    }
                }
            }
            loadHistory();
        });
    }

    private void loadHistory() {
        Patient p = (Patient) patientBox.getSelectedItem();
        historyModel.setRowCount(0);
        if (p == null) {
            return;
        }
        final String wanted = p.getId();
        Background.run(null, () -> patientDAO.loadVitalsForPatient(wanted), history -> {
            // Ignore the answer if the user has picked a different patient meanwhile.
            Patient now = (Patient) patientBox.getSelectedItem();
            if (now == null || !now.getId().equals(wanted)) {
                return;
            }
            historyModel.setRowCount(0);
            for (Vitals v : history) {
                historyModel.addRow(new Object[] {
                        v.getReadingId(), v.getBloodPressureSystolic(), v.getPulse(),
                        v.getSpO2(), v.getTemperature(), v.getRespiratoryRate()
                });
            }
        }, ex -> System.err.println("Could not load vitals: " + ex.getMessage()));
    }

    private void recordVitals() {
        Patient p = (Patient) patientBox.getSelectedItem();
        if (p == null) {
            JOptionPane.showMessageDialog(this, "Select a patient first.",
                    "No Patient", JOptionPane.WARNING_MESSAGE);
            return;
        }
        // Read the spinners on the screen thread; save on a worker thread.
        int systolic = (Integer) systolicSpinner.getValue();
        int pulse = (Integer) pulseSpinner.getValue();
        int spo2 = (Integer) spo2Spinner.getValue();
        double temp = (Double) tempSpinner.getValue();
        int resp = (Integer) respSpinner.getValue();

        Background.run(null, () -> {
            Vitals v = new Vitals(patientDAO.nextReadingId(), p.getId(),
                    systolic, pulse, spo2, temp, resp, LocalDateTime.now());
            boolean breached = alertRule.isBreached(v);
            sync.write(() -> {
                patientDAO.insertVitals(v);
                patientDAO.updateVitalsAlertFlag(p.getId(), breached);
                for (Patient queued : queueManager.getQueueSnapshot()) {
                    if (queued.getId().equals(p.getId())) {
                        queued.setVitalsAlertFlag(breached);
                    }
                }
            });
            return v;
        }, v -> {
            boolean breached = alertRule.isBreached(v);
            AuditLogger.log(activeUser.getuserId(), breached ? "VITALS_ALERT" : "VITALS_RECORDED",
                    p.getId() + " BP " + v.getBloodPressureSystolic() + ", pulse " + v.getPulse()
                            + ", SpO2 " + v.getSpO2() + ", temp " + v.getTemperature()
                            + ", resp " + v.getRespiratoryRate());
            loadHistory();
            if (breached) {
                JOptionPane.showMessageDialog(this,
                        p.getName() + "'s vitals are outside the safe range.\nThe patient is flagged on the queue.",
                        "Vitals Alert", JOptionPane.WARNING_MESSAGE);
            }
        }, ex -> JOptionPane.showMessageDialog(this, "Could not save vitals:\n" + ex.getMessage(),
                "Save Failed", JOptionPane.ERROR_MESSAGE));
    }
}
