package hospital.ui;

import hospital.concurrency.SynchronizationHandler;
import hospital.data.AuditLogger;
import hospital.data.ConfigManager;
import hospital.data.PatientDAO;
import hospital.model.Discipline;
import hospital.model.EquipmentType;
import hospital.model.Patient;
import hospital.model.PriorityQueueManager;
import hospital.model.SeverityLevel;
import hospital.model.User;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.*;
import java.util.EnumMap;
import java.util.Map;

public class TriagePanel extends JPanel {

    private final User activeUser;
    private final PatientDAO patientDAO;
    private final PriorityQueueManager queueManager;
    private final SynchronizationHandler sync;
    private final Runnable onPatientRegistered;

    private final JTextField nameField = new JTextField(22);
    private final Map<SeverityLevel, ChoiceButton> colourButtons = new EnumMap<>(SeverityLevel.class);
    private final ButtonGroup colourGroup = new ButtonGroup();
    private final JTextField scoreField = new JTextField("50", 4);
    private boolean scoreWarningShowing = false;
    private final JCheckBox surgicalBox = new JCheckBox("Needs surgery (operating theatre)");
    private final JTextArea notesArea = new JTextArea(5, 30);
    private final JLabel notesCounter = new JLabel();

    private final Map<Discipline, ChoiceButton> disciplineBoxes = new EnumMap<>(Discipline.class);
    private final Map<EquipmentType, ChoiceButton> equipmentBoxes = new EnumMap<>(EquipmentType.class);

    public TriagePanel(User activeUser, PatientDAO patientDAO, PriorityQueueManager queueManager,
                       SynchronizationHandler sync, Runnable onPatientRegistered) {
        super(new BorderLayout(10, 10));
        if (activeUser == null || patientDAO == null || queueManager == null || sync == null) {
            throw new IllegalArgumentException("User, PatientDAO, queue and lock are required.");
        }
        this.activeUser = activeUser;
        this.patientDAO = patientDAO;
        this.queueManager = queueManager;
        this.sync = sync;
        this.onPatientRegistered = onPatientRegistered == null ? () -> { } : onPatientRegistered;

        setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        add(buildForm(), BorderLayout.CENTER);
        add(buildButtons(), BorderLayout.SOUTH);
        hookNotesCounter();
    }

    private JPanel buildForm() {
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(6, 6, 6, 6);
        c.anchor = GridBagConstraints.NORTHWEST;

        int row = 0;
        addRow(form, c, row++, "Patient name", nameField);
        addRow(form, c, row++, "Triage colour", buildColourRow());
        addRow(form, c, row++, "Severity score (1-100)", buildScoreRow());
        addRow(form, c, row++, "Specialties needed", buildDisciplineGrid());
        addRow(form, c, row++, "Equipment needed", buildEquipmentRow());
        addRow(form, c, row++, "", surgicalBox);

        notesArea.setLineWrap(true);
        notesArea.setWrapStyleWord(true);
        JPanel notesPanel = new JPanel(new BorderLayout(0, 4));
        notesPanel.add(new JScrollPane(notesArea), BorderLayout.CENTER);
        notesPanel.add(notesCounter, BorderLayout.SOUTH);
        addRow(form, c, row, "Intake notes", notesPanel);

        return form;
    }

    private JPanel buildColourRow() {
        JPanel row = new JPanel(new GridLayout(1, 3, 10, 0));
        Color[][] palette = {
                // on, off, onText, offText   (RED, YELLOW, GREEN in enum order)
                {new Color(200, 35, 35), new Color(250, 218, 218), Color.WHITE, new Color(130, 20, 20)},
                {new Color(240, 190, 0), new Color(255, 245, 200), Color.BLACK, new Color(120, 90, 0)},
                {new Color(35, 150, 70), new Color(215, 240, 220), Color.WHITE, new Color(20, 95, 45)}
        };
        int i = 0;
        for (SeverityLevel level : SeverityLevel.values()) {
            Color[] pc = palette[i++];
            ChoiceButton button = new ChoiceButton(level.name() + " - " + level.getDescription(),
                    pc[0], pc[1], pc[2], pc[3], 18, 64);
            colourButtons.put(level, button);
            colourGroup.add(button);
            row.add(button);
        }
        return row;
    }

    private JPanel buildScoreRow() {
        scoreField.setFont(scoreField.getFont().deriveFont(Font.BOLD, 20f));
        scoreField.setHorizontalAlignment(JTextField.CENTER);
        ((javax.swing.text.AbstractDocument) scoreField.getDocument()).setDocumentFilter(new ScoreFilter());

        // Tab or click into the box: select everything, so typing replaces the old number.
        scoreField.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                SwingUtilities.invokeLater(scoreField::selectAll);
            }
        });
        scoreField.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                SwingUtilities.invokeLater(scoreField::selectAll);
            }
        });

        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row.add(scoreField);
        row.add(new JLabel("1 to 100"));
        return row;
    }

    private JPanel buildDisciplineGrid() {
        JPanel grid = new JPanel(new GridLayout(0, 3, 8, 8));
        for (Discipline d : Discipline.values()) {
            ChoiceButton button = ChoiceButton.multi(pretty(d.name()));
            disciplineBoxes.put(d, button);
            grid.add(button);
        }
        return grid;
    }

    private JPanel buildEquipmentRow() {
        JPanel grid = new JPanel(new GridLayout(1, 3, 8, 8));
        for (EquipmentType t : EquipmentType.values()) {
            ChoiceButton button = ChoiceButton.multi(t.getResourceName());
            equipmentBoxes.put(t, button);
            grid.add(button);
        }
        return grid;
    }

    /** EMERGENCY_MEDICINE -> Emergency Medicine */
    private static String pretty(String enumName) {
        StringBuilder sb = new StringBuilder();
        for (String part : enumName.split("_")) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(part.charAt(0)).append(part.substring(1).toLowerCase());
        }
        return sb.toString();
    }

    private void addRow(JPanel panel, GridBagConstraints c, int row, String label, JComponent field) {
        c.gridx = 0;
        c.gridy = row;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        panel.add(new JLabel(label), c);

        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        panel.add(field, c);
    }

    private JPanel buildButtons() {
        JButton registerButton = new JButton("Register Patient");
        registerButton.addActionListener(e -> registerPatient());

        JButton clearButton = new JButton("Clear Form");
        clearButton.addActionListener(e -> clearForm());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(clearButton);
        buttons.add(registerButton);
        return buttons;
    }

    private void hookNotesCounter() {
        notesArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { updateNotesCounter(); }
            @Override public void removeUpdate(DocumentEvent e) { updateNotesCounter(); }
            @Override public void changedUpdate(DocumentEvent e) { updateNotesCounter(); }
        });
        updateNotesCounter();
    }

    private void updateNotesCounter() {
        int max = ConfigManager.getMaxNoteLength();
        int used = notesArea.getText().length();
        notesCounter.setText(used + " / " + max + " characters");
        notesCounter.setForeground(used > max ? Color.RED : Color.DARK_GRAY);
    }

    private void registerPatient() {
        String name = nameField.getText().trim();
        String notes = notesArea.getText().trim();
        SeverityLevel colour = selectedColour();

        if (name.isEmpty()) {
            showWarning("Enter the patient's name.");
            return;
        }
        if (colour == null) {
            showWarning("Choose a triage colour (RED, YELLOW or GREEN).");
            return;
        }
        int score = parseScore();
        if (score < 0) {
            return; // warning already shown
        }
        if (notes.length() > ConfigManager.getMaxNoteLength()) {
            showWarning("Intake notes are longer than " + ConfigManager.getMaxNoteLength() + " characters.");
            return;
        }
        if (!anyChecked(disciplineBoxes)) {
            showWarning("Select at least one specialty so a doctor can be matched.");
            return;
        }

        // Read the form on the screen thread; do the database work on a worker thread.
        java.util.List<Discipline> disciplines = new java.util.ArrayList<>();
        for (Map.Entry<Discipline, ChoiceButton> entry : disciplineBoxes.entrySet()) {
            if (entry.getValue().isSelected()) {
                disciplines.add(entry.getKey());
            }
        }
        java.util.List<EquipmentType> equipment = new java.util.ArrayList<>();
        for (Map.Entry<EquipmentType, ChoiceButton> entry : equipmentBoxes.entrySet()) {
            if (entry.getValue().isSelected()) {
                equipment.add(entry.getKey());
            }
        }
        boolean surgical = surgicalBox.isSelected();

        Background.run(null, () -> {
            Patient patient = new Patient(patientDAO.nextPatientId(), name, colour, score, notes);
            for (Discipline d : disciplines) {
                patient.addDiscipline(d);
            }
            for (EquipmentType t : equipment) {
                patient.addEquipment(t);
            }
            patient.setSurgical(surgical);
            sync.write(() -> {
                patientDAO.insertPatient(patient);
                queueManager.addPatient(patient);
            });
            return patient;
        }, patient -> {
            AuditLogger.log(activeUser.getuserId(), "PATIENT_REGISTERED",
                    patient.getId() + " " + patient.getName() + " triaged " + colour + " score " + score);
            JOptionPane.showMessageDialog(this,
                    "Registered " + patient.getName() + " as " + patient.getId() + ".",
                    "Patient Registered", JOptionPane.INFORMATION_MESSAGE);
            clearForm();
            onPatientRegistered.run();
        }, ex -> {
            if (ex instanceof IllegalArgumentException) {
                showWarning(ex.getMessage());
            } else {
                JOptionPane.showMessageDialog(this, "Could not register patient:\n" + ex.getMessage(),
                        "Registration Failed", JOptionPane.ERROR_MESSAGE);
            }
        });
    }

    /** Returns the score from the box, or -1 after showing a warning. */
    private int parseScore() {
        String text = scoreField.getText().trim();
        try {
            int value = Integer.parseInt(text);
            if (value < 1 || value > 100) {
                showWarning("Severity score must be between 1 and 100.");
                return -1;
            }
            return value;
        } catch (NumberFormatException ex) {
            showWarning("Enter a severity score from 1 to 100.");
            return -1;
        }
    }

    private boolean anyChecked(Map<?, ChoiceButton> boxes) {
        for (ChoiceButton box : boxes.values()) {
            if (box.isSelected()) {
                return true;
            }
        }
        return false;
    }

    private void clearForm() {
        nameField.setText("");
        colourGroup.clearSelection();
        scoreField.setText("50");
        surgicalBox.setSelected(false);
        notesArea.setText("");
        disciplineBoxes.values().forEach(b -> b.setSelected(false));
        equipmentBoxes.values().forEach(b -> b.setSelected(false));
        nameField.requestFocusInWindow();
    }

    private void showWarning(String message) {
        JOptionPane.showMessageDialog(this, message, "Check the Form", JOptionPane.WARNING_MESSAGE);
    }

    private SeverityLevel selectedColour() {
        for (Map.Entry<SeverityLevel, ChoiceButton> entry : colourButtons.entrySet()) {
            if (entry.getValue().isSelected()) {
                return entry.getKey();
            }
        }
        return null;
    }

    /** Digits only, no leading zero, at most 100. Anything else is refused; too big shows a warning. */
    private class ScoreFilter extends DocumentFilter {
        @Override
        public void insertString(FilterBypass fb, int offset, String text, AttributeSet attrs)
                throws BadLocationException {
            replace(fb, offset, 0, text, attrs);
        }

        @Override
        public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs)
                throws BadLocationException {
            String insert = text == null ? "" : text;
            String current = fb.getDocument().getText(0, fb.getDocument().getLength());
            String next = current.substring(0, offset) + insert + current.substring(offset + length);

            if (next.isEmpty()) {
                super.replace(fb, offset, length, insert, attrs);
                return;
            }
            if (!next.matches("[0-9]+") || next.startsWith("0")) {
                Toolkit.getDefaultToolkit().beep();
                return;
            }
            if (next.length() > 3 || Integer.parseInt(next) > 100) {
                Toolkit.getDefaultToolkit().beep();
                warnScoreTooHigh();
                return;
            }
            super.replace(fb, offset, length, insert, attrs);
        }
    }

    private void warnScoreTooHigh() {
        if (scoreWarningShowing) {
            return;
        }
        scoreWarningShowing = true;
        SwingUtilities.invokeLater(() -> {
            JOptionPane.showMessageDialog(TriagePanel.this,
                    "The severity score cannot be more than 100.",
                    "Score Too High", JOptionPane.WARNING_MESSAGE);
            scoreWarningShowing = false;
            scoreField.requestFocusInWindow();
        });
    }

    /** A big toggle button that is filled with a colour when selected. Works under any look and feel. */
    private static class ChoiceButton extends JToggleButton {
        private final Color onColour;
        private final Color offColour;
        private final Color onText;
        private final Color offText;

        static ChoiceButton multi(String text) {
            return new ChoiceButton(text, new Color(35, 105, 170), new Color(236, 239, 243),
                    Color.WHITE, new Color(40, 40, 40), 14, 46);
        }

        ChoiceButton(String text, Color onColour, Color offColour, Color onText, Color offText,
                     int fontSize, int height) {
            super(text);
            this.onColour = onColour;
            this.offColour = offColour;
            this.onText = onText;
            this.offText = offText;
            setFont(new Font("SansSerif", Font.BOLD, fontSize));
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(120, height));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            boolean on = isSelected();

            g2.setColor(on ? onColour : offColour);
            g2.fillRoundRect(0, 0, w - 1, h - 1, 16, 16);
            g2.setStroke(new BasicStroke(on ? 3f : 1f));
            g2.setColor(on ? onColour.darker() : new Color(185, 190, 197));
            g2.drawRoundRect(1, 1, w - 3, h - 3, 16, 16);

            if (hasFocus()) { // keyboard focus ring, so Tab navigation is visible
                g2.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                        new float[] {3f, 3f}, 0f));
                g2.setColor(Color.BLACK);
                g2.drawRoundRect(4, 4, w - 9, h - 9, 10, 10);
            }

            String label = (on ? "\u2713 " : "") + getText();
            g2.setFont(getFont());
            FontMetrics fm = g2.getFontMetrics();
            g2.setColor(on ? onText : offText);
            g2.drawString(label, (w - fm.stringWidth(label)) / 2, (h - fm.getHeight()) / 2 + fm.getAscent());
            g2.dispose();
        }
    }
}
