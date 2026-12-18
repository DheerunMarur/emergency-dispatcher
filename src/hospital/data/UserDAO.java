package hospital.data;

import hospital.model.Administrator;
import hospital.model.Coordinator;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.Nurse;
import hospital.model.User;
import hospital.model.UserRole;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class UserDAO {

    public enum AuthStatus {
        SUCCESS, INVALID_CREDENTIALS, ACCOUNT_LOCKED, ACCOUNT_INACTIVE
    }

    public static class AuthResult {
        private final AuthStatus status;
        private final User user;
        private final int attemptsRemaining;

        public AuthResult(AuthStatus status, User user, int attemptsRemaining) {
            this.status = status;
            this.user = user;
            this.attemptsRemaining = attemptsRemaining;
        }

        public AuthStatus getStatus() {
            return status;
        }

        public User getUser() {
            return user;
        }

        public int getAttemptsRemaining() {
            return attemptsRemaining;
        }

        public boolean isSuccess() {
            return status == AuthStatus.SUCCESS;
        }
    }

    private static final String USER_COLUMNS = "user_id, username, password_hash, role, is_active, discipline, is_on_duty";
    private static final SecureRandom RANDOM = new SecureRandom();

    public synchronized AuthResult authenticate(String username, String password, UserRole role) {
        int maxAttempts = ConfigManager.getMaxLoginAttempts();
        if (username == null || username.trim().isEmpty() || password == null || role == null) {
            AuditLogger.log("UNKNOWN", "LOGIN_FAILED", "Missing credentials");
            return new AuthResult(AuthStatus.INVALID_CREDENTIALS, null, maxAttempts);
        }

        String name = username.trim();
        User user = null;
        int failed = 0;
        boolean locked = false;
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT " + USER_COLUMNS + ", failed_attempts, is_locked FROM users WHERE username = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    user = mapUser(rs);
                    failed = rs.getInt("failed_attempts");
                    locked = rs.getInt("is_locked") == 1;
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to look up user " + name, e);
        }

        if (user == null) {
            AuditLogger.log("UNKNOWN", "LOGIN_FAILED", "Unknown username: " + name);
            return new AuthResult(AuthStatus.INVALID_CREDENTIALS, null, maxAttempts);
        }
        if (locked) {
            AuditLogger.log(user.getuserId(), "LOGIN_BLOCKED", "Login attempted on locked account");
            return new AuthResult(AuthStatus.ACCOUNT_LOCKED, null, 0);
        }
        if (!user.isActive()) {
            AuditLogger.log(user.getuserId(), "LOGIN_BLOCKED", "Login attempted on inactive account");
            return new AuthResult(AuthStatus.ACCOUNT_INACTIVE, null, 0);
        }

        if (verifyPassword(password, user.getPasswordHash()) && user.getrole() == role) {
            updateFailures(user.getuserId(), 0, false);
            AuditLogger.log(user.getuserId(), "LOGIN_SUCCESS", "Signed in as " + role);
            return new AuthResult(AuthStatus.SUCCESS, user, maxAttempts);
        }

        failed++;
        if (failed >= maxAttempts) {
            updateFailures(user.getuserId(), failed, true);
            AuditLogger.log(user.getuserId(), "ACCOUNT_LOCKED", "Locked after " + failed + " failed login attempts");
            return new AuthResult(AuthStatus.ACCOUNT_LOCKED, null, 0);
        }
        updateFailures(user.getuserId(), failed, false);
        AuditLogger.log(user.getuserId(), "LOGIN_FAILED", "Failed attempt " + failed + " of " + maxAttempts);
        return new AuthResult(AuthStatus.INVALID_CREDENTIALS, null, maxAttempts - failed);
    }

    public synchronized User createUser(String username, String plainPassword, UserRole role, Discipline discipline) {
        if (username == null || username.trim().isEmpty()) {
            throw new IllegalArgumentException("Username cannot be empty.");
        }
        if (plainPassword == null || plainPassword.isEmpty()) {
            throw new IllegalArgumentException("Password cannot be empty.");
        }
        if (role == null) {
            throw new IllegalArgumentException("Role cannot be null.");
        }
        if (role == UserRole.DOCTOR && discipline == null) {
            throw new IllegalArgumentException("A doctor must have a discipline.");
        }
        String name = username.trim();
        if (findByUsername(name) != null) {
            throw new IllegalArgumentException("Username already exists: " + name);
        }

        String userId = Database.nextId("users", "user_id", "U", 3);
        String hash = hashPassword(plainPassword);
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO users (user_id, username, password_hash, role, is_active, discipline, is_on_duty) "
                     + "VALUES (?, ?, ?, ?, 1, ?, ?)")) {
            ps.setString(1, userId);
            ps.setString(2, name);
            ps.setString(3, hash);
            ps.setString(4, role.name());
            ps.setString(5, role == UserRole.DOCTOR ? discipline.name() : null);
            ps.setInt(6, role == UserRole.DOCTOR ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to create user " + name, e);
        }
        return findById(userId);
    }

    public User findByUsername(String username) {
        return findOne("username = ?", username);
    }

    public User findById(String userId) {
        return findOne("user_id = ?", userId);
    }

    public List<User> loadAllUsers() {
        return findMany(null, null);
    }

    public List<User> loadUsersByRole(UserRole role) {
        return findMany("role = ?", role.name());
    }

    public synchronized void unlockAccount(String username) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE users SET failed_attempts = 0, is_locked = 0 WHERE username = ?")) {
            ps.setString(1, username);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to unlock account " + username, e);
        }
    }

    /** Locks or unlocks an account. A locked account is refused at login. */
    public synchronized void setLocked(String username, boolean locked) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE users SET is_locked = ? WHERE username = ?")) {
            ps.setInt(1, locked ? 1 : 0);
            ps.setString(2, username);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to change lock for " + username, e);
        }
    }

    /** Deactivates or reactivates an account. A deactivated account is refused at login. */
    public synchronized void setActive(String username, boolean active) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE users SET is_active = ? WHERE username = ?")) {
            ps.setInt(1, active ? 1 : 0);
            ps.setString(2, username);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to change active state for " + username, e);
        }
    }

    public boolean isLocked(String username) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT is_locked FROM users WHERE username = ?")) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) == 1;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to read lock state for " + username, e);
        }
    }

    void seedDefaultUsersIfEmpty() {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM users");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next() && rs.getInt(1) > 0) {
                return;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to check users table", e);
        }

        createUser("admin", "admin123", UserRole.ADMINISTRATOR, null);
        createUser("coordinator", "coord123", UserRole.COORDINATOR, null);
        createUser("nurse1", "nurse123", UserRole.NURSE, null);
        createUser("nurse2", "nurse123", UserRole.NURSE, null);
        createUser("nurse3", "nurse123", UserRole.NURSE, null);
        for (Discipline d : Discipline.values()) {
            createUser("dr_" + d.name().toLowerCase(), "doctor123", UserRole.DOCTOR, d);
        }
    }

    public static String hashPassword(String plain) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return toHex(salt) + ":" + toHex(digest(salt, plain));
    }

    public static boolean verifyPassword(String plain, String stored) {
        if (plain == null || stored == null) {
            return false;
        }
        int sep = stored.indexOf(':');
        if (sep <= 0) {
            return false;
        }
        byte[] salt;
        byte[] expected;
        try {
            salt = fromHex(stored.substring(0, sep));
            expected = fromHex(stored.substring(sep + 1));
        } catch (NumberFormatException e) {
            return false;
        }
        return MessageDigest.isEqual(expected, digest(salt, plain));
    }

    private User findOne(String where, String value) {
        List<User> users = findMany(where, value);
        return users.isEmpty() ? null : users.get(0);
    }

    private List<User> findMany(String where, String value) {
        String sql = "SELECT " + USER_COLUMNS + " FROM users" + (where == null ? "" : " WHERE " + where) + " ORDER BY user_id";
        List<User> users = new ArrayList<>();
        try (Connection c = Database.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            if (where != null) {
                ps.setString(1, value);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    users.add(mapUser(rs));
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to load users", e);
        }
        return users;
    }

    private void updateFailures(String userId, int failed, boolean lock) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE users SET failed_attempts = ?, is_locked = ? WHERE user_id = ?")) {
            ps.setInt(1, failed);
            ps.setInt(2, lock ? 1 : 0);
            ps.setString(3, userId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to update login attempts for " + userId, e);
        }
    }

    private User mapUser(ResultSet rs) throws SQLException {
        String userId = rs.getString("user_id");
        String username = rs.getString("username");
        String hash = rs.getString("password_hash");
        UserRole role = UserRole.valueOf(rs.getString("role"));
        boolean active = rs.getInt("is_active") == 1;
        switch (role) {
            case DOCTOR:
                String disc = rs.getString("discipline");
                Discipline discipline = disc == null ? null : Discipline.valueOf(disc);
                return new Doctor(userId, username, hash, active, discipline, rs.getInt("is_on_duty") == 1);
            case NURSE:
                return new Nurse(userId, username, hash, active);
            case COORDINATOR:
                return new Coordinator(userId, username, hash, active);
            default:
                return new Administrator(userId, username, hash, active);
        }
    }

    private static byte[] digest(byte[] salt, String plain) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt);
            return md.digest(plain.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static byte[] fromHex(String hex) {
        if (hex.length() % 2 != 0) {
            throw new NumberFormatException("Odd-length hex string");
        }
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
