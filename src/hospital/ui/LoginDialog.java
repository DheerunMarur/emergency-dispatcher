package hospital.ui;

import hospital.data.UserDAO;
import hospital.model.User;
import hospital.model.UserRole;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

public class LoginDialog extends JDialog {

    private final UserDAO userDAO;
    private final JTextField usernameField = new JTextField(18);
    private final JPasswordField passwordField = new JPasswordField(18);
    private final JComboBox<UserRole> roleBox = new JComboBox<>(UserRole.values());

    private User authenticatedUser;
    private boolean authenticated;

    public LoginDialog(Window parent) {
        this(parent, new UserDAO());
    }

    public LoginDialog(Window parent, UserDAO userDAO) {
        super(parent, "Emergency Dispatcher - Login", ModalityType.APPLICATION_MODAL);
        if (userDAO == null) {
            throw new IllegalArgumentException("UserDAO cannot be null.");
        }
        this.userDAO = userDAO;
        buildWindow();
    }

    private void buildWindow() {
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);

        JPanel main = new JPanel(new BorderLayout(12, 12));
        main.setBorder(new EmptyBorder(24, 28, 22, 28));
        main.setBackground(new Color(245, 248, 252));

        JLabel heading = new JLabel("Emergency Dispatcher");
        heading.setFont(new Font("SansSerif", Font.BOLD, 22));
        heading.setForeground(new Color(28, 54, 85));

        JLabel subheading = new JLabel("Sign in with your hospital account");
        subheading.setForeground(new Color(95, 108, 125));

        JPanel titlePanel = new JPanel(new GridLayout(2, 1, 0, 5));
        titlePanel.setOpaque(false);
        titlePanel.add(heading);
        titlePanel.add(subheading);

        JPanel fields = new JPanel(new GridBagLayout());
        fields.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(8, 0, 8, 10);
        c.anchor = GridBagConstraints.WEST;

        addField(fields, c, 0, "Username", usernameField);
        addField(fields, c, 1, "Password", passwordField);
        addField(fields, c, 2, "Role", roleBox);

        JButton loginButton = new JButton("Sign In");
        loginButton.setFocusPainted(false);
        loginButton.setBackground(new Color(35, 105, 170));
        loginButton.setForeground(Color.WHITE);
        loginButton.addActionListener(e -> login());

        JButton cancelButton = new JButton("Cancel");
        cancelButton.addActionListener(e -> dispose());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancelButton);
        buttons.add(loginButton);

        main.add(titlePanel, BorderLayout.NORTH);
        main.add(fields, BorderLayout.CENTER);
        main.add(buttons, BorderLayout.SOUTH);

        setContentPane(main);
        getRootPane().setDefaultButton(loginButton);
        pack();
        setLocationRelativeTo(getOwner());
    }

    private void addField(JPanel panel, GridBagConstraints c, int row,
                          String label, JComponent field) {
        c.gridx = 0;
        c.gridy = row;
        c.weightx = 0;
        panel.add(new JLabel(label), c);

        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        panel.add(field, c);
        c.fill = GridBagConstraints.NONE;
    }

    private void login() {
        String username = usernameField.getText().trim();
        String password = new String(passwordField.getPassword());
        UserRole role = (UserRole) roleBox.getSelectedItem();

        if (username.isEmpty() || password.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Enter both username and password.",
                    "Missing Details", JOptionPane.WARNING_MESSAGE);
            return;
        }

        try {
            UserDAO.AuthResult result = userDAO.authenticate(username, password, role);

            switch (result.getStatus()) {
                case SUCCESS:
                    authenticatedUser = result.getUser();
                    authenticated = true;
                    dispose();
                    break;
                case ACCOUNT_LOCKED:
                    JOptionPane.showMessageDialog(this,
                            "This account is locked after too many failed attempts.\nContact the administrator.",
                            "Account Locked", JOptionPane.ERROR_MESSAGE);
                    passwordField.setText("");
                    break;
                case ACCOUNT_INACTIVE:
                    JOptionPane.showMessageDialog(this, "This account is inactive.",
                            "Login Denied", JOptionPane.ERROR_MESSAGE);
                    passwordField.setText("");
                    break;
                default:
                    JOptionPane.showMessageDialog(this,
                            "Username, password or role is incorrect.\nAttempts remaining: "
                                    + result.getAttemptsRemaining(),
                            "Login Failed", JOptionPane.WARNING_MESSAGE);
                    passwordField.setText("");
                    passwordField.requestFocusInWindow();
            }
        } catch (RuntimeException ex) {
            JOptionPane.showMessageDialog(this, "Could not complete login:\n" + ex.getMessage(),
                    "Login Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    public boolean isAuthenticated() {
        return authenticated;
    }

    public User getAuthenticatedUser() {
        return authenticatedUser;
    }
}
