package hospital.ui;

import hospital.model.Assignment;
import hospital.model.Patient;
import hospital.model.User;
import hospital.model.UserRole;
import hospital.service.MatchResult;
import hospital.service.PreemptionManager;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.util.List;

public class PreemptionDialog extends JDialog {

    private final Patient emergencyPatient;
    private final List<Assignment> candidates;
    private final PreemptionManager preemptionManager;
    private final User activeUser;

    private final JComboBox<Assignment> candidateBox;
    private final JTextArea detailsArea = new JTextArea(9, 42);
    private final JTextArea reasonArea = new JTextArea(3, 42);
    private boolean completed;

    public PreemptionDialog(Window parent, Patient emergencyPatient,
                            List<Assignment> candidates,
                            PreemptionManager preemptionManager, User activeUser) {
        super(parent, "Emergency Pre-emption Confirmation", ModalityType.APPLICATION_MODAL);

        if (emergencyPatient == null || candidates == null || preemptionManager == null || activeUser == null) {
            throw new IllegalArgumentException("Emergency case, candidates, manager and logged-in user are required.");
        }

        this.emergencyPatient = emergencyPatient;
        this.candidates = candidates;
        this.preemptionManager = preemptionManager;
        this.activeUser = activeUser;
        this.candidateBox = new JComboBox<>(candidates.toArray(new Assignment[0]));

        buildWindow();
    }

    private void buildWindow() {
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);

        JPanel main = new JPanel(new BorderLayout(12, 12));
        main.setBorder(new EmptyBorder(18, 20, 18, 20));
        main.setBackground(new Color(248, 249, 252));

        JLabel heading = new JLabel("Critical emergency needs resources");
        heading.setFont(new Font("SansSerif", Font.BOLD, 19));
        heading.setForeground(new Color(155, 40, 40));

        JLabel patientLabel = new JLabel("RED patient: " + emergencyPatient.getName()
                + "  (" + emergencyPatient.getId() + ")");
        patientLabel.setFont(new Font("SansSerif", Font.BOLD, 13));

        JPanel top = new JPanel(new GridLayout(2, 1, 0, 6));
        top.setOpaque(false);
        top.add(heading);
        top.add(patientLabel);

        JPanel center = new JPanel(new BorderLayout(6, 8));
        center.setOpaque(false);
        center.add(new JLabel("Elective procedure to consider pausing:"), BorderLayout.NORTH);
        center.add(candidateBox, BorderLayout.CENTER);

        detailsArea.setEditable(false);
        detailsArea.setLineWrap(true);
        detailsArea.setWrapStyleWord(true);
        detailsArea.setBackground(Color.WHITE);
        detailsArea.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JPanel detailPanel = new JPanel(new BorderLayout(4, 4));
        detailPanel.setOpaque(false);
        detailPanel.add(new JLabel("Resources affected"), BorderLayout.NORTH);
        detailPanel.add(new JScrollPane(detailsArea), BorderLayout.CENTER);

        reasonArea.setLineWrap(true);
        reasonArea.setWrapStyleWord(true);
        JPanel reasonPanel = new JPanel(new BorderLayout(4, 4));
        reasonPanel.setOpaque(false);
        reasonPanel.add(new JLabel("Reason for pre-emption (required)"), BorderLayout.NORTH);
        reasonPanel.add(new JScrollPane(reasonArea), BorderLayout.CENTER);

        JPanel middle = new JPanel(new BorderLayout(10, 10));
        middle.setOpaque(false);
        middle.add(center, BorderLayout.NORTH);
        middle.add(detailPanel, BorderLayout.CENTER);
        middle.add(reasonPanel, BorderLayout.SOUTH);

        JButton confirmButton = new JButton("Confirm and Pause");
        confirmButton.setBackground(new Color(170, 55, 55));
        confirmButton.setForeground(Color.WHITE);
        confirmButton.setFocusPainted(false);
        confirmButton.addActionListener(e -> confirmPause());

        JButton cancelButton = new JButton("Cancel");
        cancelButton.addActionListener(e -> dispose());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.setOpaque(false);
        buttons.add(cancelButton);
        buttons.add(confirmButton);

        candidateBox.addActionListener(e -> showCandidateDetails());
        main.add(top, BorderLayout.NORTH);
        main.add(middle, BorderLayout.CENTER);
        main.add(buttons, BorderLayout.SOUTH);

        setContentPane(main);
        pack();
        setLocationRelativeTo(getOwner());
        showCandidateDetails();

        if (candidates.isEmpty()) {
            confirmButton.setEnabled(false);
            detailsArea.setText("No elective procedure is available for pre-emption.");
        }
    }

    private void showCandidateDetails() {
        Assignment selected = (Assignment) candidateBox.getSelectedItem();
        if (selected == null) {
            detailsArea.setText("No procedure selected.");
            return;
        }

        Background.run(null, () -> preemptionManager.proposePreemption(emergencyPatient, selected), lines -> {
            StringBuilder text = new StringBuilder();
            for (String line : lines) {
                text.append("• ").append(line).append('\n');
            }
            detailsArea.setText(text.toString());
            detailsArea.setCaretPosition(0);
        }, ex -> detailsArea.setText("Could not work out the details: " + ex.getMessage()));
    }

    private void confirmPause() {
        UserRole role = activeUser.getrole();
        if (role != UserRole.COORDINATOR && role != UserRole.ADMINISTRATOR) {
            JOptionPane.showMessageDialog(this,
                    "Only an authorised coordinator or administrator can approve pre-emption.",
                    "Permission Denied", JOptionPane.ERROR_MESSAGE);
            return;
        }

        Assignment selected = (Assignment) candidateBox.getSelectedItem();
        String reason = reasonArea.getText().trim();
        if (selected == null) {
            JOptionPane.showMessageDialog(this, "Select an elective procedure first.",
                    "No Procedure", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (reason.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Enter a reason before confirming.",
                    "Reason Required", JOptionPane.WARNING_MESSAGE);
            return;
        }

        int answer = JOptionPane.showConfirmDialog(this,
                "Pause the selected elective procedure for this RED emergency?",
                "Final Confirmation", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);

        if (answer != JOptionPane.YES_OPTION) {
            return;
        }

        Background.run(null, () -> preemptionManager.executePreemption(
                emergencyPatient, selected, activeUser.getuserId(), reason), result -> {
            if (result.isMatched()) {
                completed = true;
                JOptionPane.showMessageDialog(this, "Pre-emption completed and emergency resources assigned.",
                        "Pre-emption Complete", JOptionPane.INFORMATION_MESSAGE);
                dispose();
            } else {
                JOptionPane.showMessageDialog(this,
                        "The emergency still could not be fully matched:\n" + result.getShortages(),
                        "Resources Still Unavailable", JOptionPane.WARNING_MESSAGE);
            }
        }, ex -> JOptionPane.showMessageDialog(this, "Pre-emption failed:\n" + ex.getMessage(),
                "Operation Failed", JOptionPane.ERROR_MESSAGE));
    }

    public boolean isCompleted() {
        return completed;
    }
}
