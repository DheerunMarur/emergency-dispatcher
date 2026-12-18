package hospital.ui;

import hospital.data.AuditLogger;
import hospital.data.DataAccessException;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;

public class AuditLogPanel extends JPanel {

    private static final String ALL_USERS = "All users";
    private static final String ALL_ACTIONS = "All actions";

    private final JComboBox<String> userBox = new JComboBox<>();
    private final JComboBox<String> actionBox = new JComboBox<>();
    private final JTextField searchField = new JTextField(20);
    private final JLabel countLabel = new JLabel(" ");
    private final DefaultTableModel model;
    private final JTable table;
    private boolean updating = false;

    public AuditLogPanel() {
        super(new BorderLayout(8, 8));
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        model = new DefaultTableModel(new String[] {"Timestamp", "User", "Action", "Details"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(model);
        table.setAutoCreateRowSorter(true);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(150);
        table.getColumnModel().getColumn(1).setPreferredWidth(90);
        table.getColumnModel().getColumn(2).setPreferredWidth(140);
        table.getColumnModel().getColumn(3).setPreferredWidth(480);

        JButton refreshButton = new JButton("Refresh");
        JButton clearButton = new JButton("Clear Filters");

        JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        filters.add(new JLabel("User:"));
        filters.add(userBox);
        filters.add(new JLabel("Action:"));
        filters.add(actionBox);
        filters.add(new JLabel("Search:"));
        filters.add(searchField);
        filters.add(refreshButton);
        filters.add(clearButton);

        add(filters, BorderLayout.NORTH);
        add(new JScrollPane(table), BorderLayout.CENTER);
        add(countLabel, BorderLayout.SOUTH);

        userBox.addActionListener(e -> {
            if (!updating) {
                refresh();
            }
        });
        actionBox.addActionListener(e -> {
            if (!updating) {
                refresh();
            }
        });
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                refresh();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                refresh();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                refresh();
            }
        });
        refreshButton.addActionListener(e -> refresh());
        clearButton.addActionListener(e -> {
            updating = true;
            userBox.setSelectedIndex(0);
            actionBox.setSelectedIndex(0);
            updating = false;
            searchField.setText("");
            refresh();
        });

        refresh();
    }

    public void refresh() {
        String selectedUser = (String) userBox.getSelectedItem();
        String selectedAction = (String) actionBox.getSelectedItem();
        String search = searchField.getText();
        String user = ALL_USERS.equals(selectedUser) ? null : selectedUser;
        String action = ALL_ACTIONS.equals(selectedAction) ? null : selectedAction;

        Background.load(this, () -> {
            AuditData d = new AuditData();
            d.users = AuditLogger.getDistinctUsers();
            d.actions = AuditLogger.getDistinctActions();
            d.rows = AuditLogger.fetchLogs(user, action, search);
            return d;
        }, d -> {
            try {
                updating = true;
                try {
                    fillCombo(userBox, ALL_USERS, d.users, selectedUser);
                    fillCombo(actionBox, ALL_ACTIONS, d.actions, selectedAction);
                } finally {
                    updating = false;
                }
                model.setRowCount(0);
                for (String[] row : d.rows) {
                    model.addRow(row);
                }
                countLabel.setText(d.rows.size() + " entries");
            } catch (RuntimeException e) {
                countLabel.setText("Could not load audit log: " + e.getMessage());
            }
        });
    }

    private static final class AuditData {
        List<String> users;
        List<String> actions;
        List<String[]> rows;
    }

    private void fillCombo(JComboBox<String> box, String allLabel, List<String> values, String selected) {
        DefaultComboBoxModel<String> comboModel = new DefaultComboBoxModel<>();
        comboModel.addElement(allLabel);
        for (String v : values) {
            comboModel.addElement(v);
        }
        box.setModel(comboModel);
        if (selected != null && comboModel.getIndexOf(selected) >= 0) {
            box.setSelectedItem(selected);
        } else {
            box.setSelectedIndex(0);
        }
    }
}
