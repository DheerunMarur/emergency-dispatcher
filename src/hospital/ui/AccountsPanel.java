package hospital.ui;

import hospital.data.AuditLogger;
import hospital.data.UserDAO;
import hospital.model.Discipline;
import hospital.model.User;
import hospital.model.UserRole;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/** Administrators create login accounts and unlock locked ones. */
public class AccountsPanel extends JPanel {

    private final User activeUser;
    private final UserDAO userDAO = new UserDAO();

    private final JTextField usernameField = new JTextField(16);
    private final JPasswordField passwordField = new JPasswordField(16);
    private final JComboBox<UserRole> roleBox = new JComboBox<>(UserRole.values());
    private final JComboBox<Discipline> disciplineBox = new JComboBox<>(Discipline.values());

    private final DefaultTableModel model =
            new DefaultTableModel(new String[] {"Username", "Role", "Discipline", "Active", "Locked"}, 0) {
                @Override public boolean isCellEditable(int r, int c) { return false; }
            };
    private final JTable table = new JTable(model);
    private List<User> rows = new ArrayList<>();

    public AccountsPanel(User activeUser) {
        super(new BorderLayout(8, 8));
        this.activeUser = activeUser;
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        roleBox.addActionListener(e -> disciplineBox.setEnabled(roleBox.getSelectedItem() == UserRole.DOCTOR));
        disciplineBox.setEnabled(false);

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createTitledBorder("Create a login"));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 6, 4, 6);
        c.anchor = GridBagConstraints.WEST;
        addField(form, c, 0, "Username", usernameField);
        addField(form, c, 1, "Password", passwordField);
        addField(form, c, 2, "Role", roleBox);
        addField(form, c, 3, "Specialty (doctors only)", disciplineBox);

        JButton create = new JButton("Create Account");
        create.addActionListener(e -> createAccount());
        c.gridx = 1; c.gridy = 4; c.anchor = GridBagConstraints.EAST;
        form.add(create, c);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(22);
        JButton unlock = new JButton("Unlock");
        unlock.addActionListener(e -> changeSelected("UNLOCK"));
        JButton lock = new JButton("Lock");
        lock.addActionListener(e -> changeSelected("LOCK"));
        JButton deactivate = new JButton("Deactivate");
        deactivate.addActionListener(e -> changeSelected("DEACTIVATE"));
        JButton reactivate = new JButton("Reactivate");
        reactivate.addActionListener(e -> changeSelected("REACTIVATE"));
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        bottom.add(unlock);
        bottom.add(lock);
        bottom.add(deactivate);
        bottom.add(reactivate);

        JPanel center = new JPanel(new BorderLayout(6, 6));
        center.add(form, BorderLayout.NORTH);
        center.add(new JScrollPane(table), BorderLayout.CENTER);
        center.add(bottom, BorderLayout.SOUTH);
        add(center, BorderLayout.CENTER);
        refresh();
    }

    private void addField(JPanel p, GridBagConstraints c, int row, String label, JComponent field) {
        c.gridx = 0; c.gridy = row; c.anchor = GridBagConstraints.WEST;
        p.add(new JLabel(label), c);
        c.gridx = 1;
        p.add(field, c);
    }

    private static final class Loaded {
        List<User> users;
        java.util.Map<String, Boolean> locked = new java.util.HashMap<>();
    }

    public void refresh() {
        Background.load(this, () -> {
            Loaded l = new Loaded();
            l.users = userDAO.loadAllUsers();
            for (User u : l.users) {
                l.locked.put(u.getusername(), userDAO.isLocked(u.getusername()));
            }
            return l;
        }, this::apply);
    }

    private void apply(Loaded l) {
        rows = l.users;
        model.setRowCount(0);
        for (User u : rows) {
            String discipline = u instanceof hospital.model.Doctor
                    ? String.valueOf(((hospital.model.Doctor) u).getDiscipline()) : "";
            model.addRow(new Object[] {u.getusername(), u.getrole(), discipline,
                    u.isActive() ? "Yes" : "No", l.locked.get(u.getusername()) ? "Yes" : "No"});
        }
    }

    private void createAccount() {
        String name = usernameField.getText().trim();
        String password = new String(passwordField.getPassword());
        UserRole role = (UserRole) roleBox.getSelectedItem();
        Discipline discipline = role == UserRole.DOCTOR ? (Discipline) disciplineBox.getSelectedItem() : null;

        if (name.isEmpty() || password.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Enter a username and password.",
                    "Missing Details", JOptionPane.WARNING_MESSAGE);
            return;
        }
        Background.run(null, () -> userDAO.createUser(name, password, role, discipline), created -> {
            AuditLogger.log(activeUser.getuserId(), "ACCOUNT_CREATED",
                    name + " created as " + role + (discipline == null ? "" : " (" + discipline + ")"));
            String note = role == UserRole.DOCTOR
                    ? "\n\nTo bring this doctor on duty, use the Staff tab."
                    : "";
            JOptionPane.showMessageDialog(this, "Account '" + created.getusername() + "' created." + note,
                    "Account Created", JOptionPane.INFORMATION_MESSAGE);
            usernameField.setText("");
            passwordField.setText("");
            refresh();
        }, ex -> JOptionPane.showMessageDialog(this, ex.getMessage(), "Could Not Create",
                JOptionPane.WARNING_MESSAGE));
    }

    /** Unlock, lock, deactivate or reactivate the selected account. Admins cannot change their own. */
    private void changeSelected(String action) {
        int row = table.getSelectedRow();
        if (row < 0 || row >= rows.size()) {
            JOptionPane.showMessageDialog(this, "Select an account first.", "Nothing Selected",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        User target = rows.get(row);
        if (target.getuserId().equals(activeUser.getuserId())) {
            JOptionPane.showMessageDialog(this, "You cannot change your own account here.",
                    "Not Allowed", JOptionPane.WARNING_MESSAGE);
            return;
        }
        String name = target.getusername();
        Background.run(null, () -> {
            switch (action) {
                case "UNLOCK":     userDAO.unlockAccount(name); break;
                case "LOCK":       userDAO.setLocked(name, true); break;
                case "DEACTIVATE": userDAO.setActive(name, false); break;
                case "REACTIVATE": userDAO.setActive(name, true); break;
                default: return null;
            }
            AuditLogger.log(activeUser.getuserId(), "ACCOUNT_" + action, name + " " + action.toLowerCase() + "d");
            return null;
        }, ok -> refresh(), ex -> {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
            refresh();
        });
    }
}
