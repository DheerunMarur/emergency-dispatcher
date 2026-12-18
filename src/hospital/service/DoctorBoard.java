package hospital.service;

import hospital.data.DataAccessException;
import hospital.data.Database;
import hospital.data.UserDAO;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.User;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Live doctor status, stored in the database. Every change is a single conditional UPDATE,
 * so two windows (or two devices later) can never both take the same doctor.
 */
public class DoctorBoard {

    public enum DoctorStatus {
        FREE, OCCUPIED, ON_BREAK
    }

    private final UserDAO userDAO = new UserDAO();

    /** The list is accepted for compatibility; status is read from the database. */
    public DoctorBoard(List<Doctor> allDoctors) {
        if (allDoctors == null) {
            throw new IllegalArgumentException("Doctor list cannot be null.");
        }
    }

    /** Free, on-duty doctors of one discipline. */
    public List<Doctor> freeDoctorsFor(Discipline discipline) {
        List<Doctor> result = new ArrayList<>();
        for (String id : column("SELECT user_id FROM users WHERE role = 'DOCTOR' AND is_on_duty = 1 "
                + "AND discipline = ? AND doctor_status = 'FREE' ORDER BY user_id", discipline.name())) {
            User u = userDAO.findById(id);
            if (u instanceof Doctor) {
                result.add((Doctor) u);
            }
        }
        return result;
    }

    public boolean isFree(String doctorId) {
        requireKnown(doctorId);
        return "FREE".equals(statusOf(doctorId));
    }

    /** The patient this doctor is treating, or null. */
    public String currentPatientOf(String doctorId) {
        requireKnown(doctorId);
        return scalar("SELECT current_patient_id FROM users WHERE user_id = ?", doctorId);
    }

    /** Marks a FREE doctor as OCCUPIED. Fails if another window already took them. */
    public void assignDoctor(String doctorId, String patientId) {
        requireKnown(doctorId);
        if (patientId == null || patientId.trim().isEmpty()) {
            throw new IllegalArgumentException("Patient ID cannot be empty.");
        }
        int changed = update("UPDATE users SET doctor_status = 'OCCUPIED', current_patient_id = ? "
                + "WHERE user_id = ? AND is_on_duty = 1 AND doctor_status = 'FREE'", patientId, doctorId);
        if (changed == 0) {
            throw new IllegalStateException("Doctor " + doctorId + " is not free (currently " + statusOf(doctorId) + ").");
        }
    }

    /** Frees an OCCUPIED doctor. */
    public void freeDoctor(String doctorId) {
        requireKnown(doctorId);
        int changed = update("UPDATE users SET doctor_status = 'FREE', current_patient_id = NULL "
                + "WHERE user_id = ? AND doctor_status = 'OCCUPIED'", doctorId);
        if (changed == 0) {
            throw new IllegalStateException("Doctor " + doctorId + " is not assigned to a patient.");
        }
    }

    /** Puts a FREE doctor on break, or brings a doctor back from break. */
    public void setOnBreak(String doctorId, boolean onBreak) {
        requireKnown(doctorId);
        if (onBreak) {
            int changed = update("UPDATE users SET doctor_status = 'ON_BREAK' "
                    + "WHERE user_id = ? AND is_on_duty = 1 AND doctor_status = 'FREE'", doctorId);
            if (changed == 0) {
                throw new IllegalStateException("Doctor " + doctorId + " cannot go on break while "
                        + statusOf(doctorId) + ".");
            }
        } else {
            int changed = update("UPDATE users SET doctor_status = 'FREE' "
                    + "WHERE user_id = ? AND doctor_status = 'ON_BREAK'", doctorId);
            if (changed == 0) {
                throw new IllegalStateException("Doctor " + doctorId + " is not on break.");
            }
        }
    }

    /** Puts a doctor on duty. Adding a doctor already on duty keeps their current status. */
    public void addDoctor(Doctor doctor) {
        if (doctor == null) {
            throw new IllegalArgumentException("Doctor cannot be null.");
        }
        update("UPDATE users SET is_on_duty = 1, "
                + "doctor_status = CASE WHEN is_on_duty = 1 THEN doctor_status ELSE 'FREE' END, "
                + "current_patient_id = CASE WHEN is_on_duty = 1 THEN current_patient_id ELSE NULL END "
                + "WHERE user_id = ?", doctor.getuserId());
    }

    /** Takes a doctor off duty. Only a FREE doctor can leave. */
    public void removeDoctor(String doctorId) {
        requireKnown(doctorId);
        int changed = update("UPDATE users SET is_on_duty = 0, doctor_status = 'FREE', current_patient_id = NULL "
                + "WHERE user_id = ? AND is_on_duty = 1 AND doctor_status = 'FREE'", doctorId);
        if (changed == 0) {
            throw new IllegalStateException("Doctor " + doctorId + " cannot go off duty while " + statusOf(doctorId) + ".");
        }
    }

    /** True if the doctor is on duty. */
    public boolean isOnBoard(String doctorId) {
        return "1".equals(scalar("SELECT is_on_duty FROM users WHERE user_id = ?", doctorId));
    }

    /** Read-only copy of every on-duty doctor's status. */
    public Map<String, DoctorStatus> snapshot() {
        Map<String, DoctorStatus> map = new LinkedHashMap<>();
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT user_id, doctor_status FROM users "
                     + "WHERE role = 'DOCTOR' AND is_on_duty = 1 ORDER BY user_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                map.put(rs.getString(1), DoctorStatus.valueOf(rs.getString(2)));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to read doctor board", e);
        }
        return Collections.unmodifiableMap(map);
    }

    private String statusOf(String doctorId) {
        String s = scalar("SELECT doctor_status FROM users WHERE user_id = ?", doctorId);
        return s == null ? "UNKNOWN" : s;
    }

    private void requireKnown(String doctorId) {
        if (!isOnBoard(doctorId)) {
            throw new IllegalArgumentException("Unknown or off-duty doctor: " + doctorId);
        }
    }

    private static int update(String sql, Object... params) {
        try (Connection c = Database.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Doctor board update failed", e);
        }
    }

    private static String scalar(String sql, Object... params) {
        List<String> rows = column(sql, params);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static List<String> column(String sql, Object... params) {
        List<String> values = new ArrayList<>();
        try (Connection c = Database.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    values.add(rs.getString(1));
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Doctor board query failed", e);
        }
        return values;
    }

    private static void bind(PreparedStatement ps, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            ps.setObject(i + 1, params[i]);
        }
    }
}
