package hospital.data;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public final class AuditLogger {

    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_ROWS = 1000;

    private AuditLogger() {
    }

    public static synchronized void log(String userId, String action, String details) {
        String user = (userId == null || userId.trim().isEmpty()) ? "SYSTEM" : userId;
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO audit_logs (timestamp, user_id, action, details) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, LocalDateTime.now().format(FORMAT));
            ps.setString(2, user);
            ps.setString(3, action);
            ps.setString(4, details);
            ps.executeUpdate();
        } catch (SQLException e) {
            System.err.println("Audit log write failed: " + e.getMessage());
        }
    }

    public static List<String[]> fetchLogs(String userFilter, String actionFilter, String textFilter) {
        StringBuilder sql = new StringBuilder("SELECT timestamp, user_id, action, details FROM audit_logs WHERE 1=1");
        List<String> params = new ArrayList<>();
        if (userFilter != null && !userFilter.isEmpty()) {
            sql.append(" AND user_id = ?");
            params.add(userFilter);
        }
        if (actionFilter != null && !actionFilter.isEmpty()) {
            sql.append(" AND action = ?");
            params.add(actionFilter);
        }
        if (textFilter != null && !textFilter.trim().isEmpty()) {
            sql.append(" AND (user_id LIKE ? ESCAPE '\\' OR action LIKE ? ESCAPE '\\' OR details LIKE ? ESCAPE '\\')");
            String pattern = "%" + escapeLike(textFilter.trim()) + "%";
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        sql.append(" ORDER BY log_id DESC LIMIT ").append(MAX_ROWS);

        List<String[]> rows = new ArrayList<>();
        try (Connection c = Database.getConnection(); PreparedStatement ps = c.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setString(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new String[] {
                        rs.getString("timestamp"),
                        rs.getString("user_id"),
                        rs.getString("action"),
                        rs.getString("details") == null ? "" : rs.getString("details")
                    });
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to read audit log", e);
        }
        return rows;
    }

    public static List<String> getDistinctUsers() {
        return distinctValues("user_id");
    }

    public static List<String> getDistinctActions() {
        return distinctValues("action");
    }

    private static List<String> distinctValues(String column) {
        List<String> values = new ArrayList<>();
        try (Connection c = Database.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT DISTINCT " + column + " FROM audit_logs ORDER BY " + column)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to read audit log filters", e);
        }
        return values;
    }

    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
