package hospital.data;

import hospital.model.Discipline;
import hospital.model.Patient;
import hospital.model.SeverityLevel;
import hospital.model.Vitals;
import hospital.model.patientStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class PatientDAO {

    private static final String PATIENT_COLUMNS =
        "patient_id, name, colour_level, severity_score, intake_notes, required_disciplines, "
            + "arrival_time, status, vitals_alert_flag";
    private static final String VITALS_COLUMNS =
        "reading_id, patient_id, blood_pressure_systolic, pulse, spo2, temperature, respiratory_rate, recorded_at";

    public String nextPatientId() {
        return Database.nextId("patients", "patient_id", "P", 4);
    }

    public String nextReadingId() {
        return Database.nextId("vitals", "reading_id", "V", 5);
    }

    public void insertPatient(Patient p) {
        checkNotes(p.getIntakeNotes());
        String sql = "INSERT INTO patients (" + PATIENT_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection c = Database.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, p.getId());
            ps.setString(2, p.getName());
            ps.setString(3, p.getColourLevel().name());
            ps.setInt(4, p.getSeverityScore());
            ps.setString(5, p.getIntakeNotes());
            ps.setString(6, joinDisciplines(p.getRequiredDisciplines()));
            ps.setString(7, p.getArrivalTime().toString());
            ps.setString(8, p.getStatus().name());
            ps.setInt(9, p.isVitalsAlertFlag() ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to insert patient " + p.getId(), e);
        }
    }

    public void updatePatient(Patient p) {
        checkNotes(p.getIntakeNotes());
        String sql = "UPDATE patients SET colour_level = ?, severity_score = ?, intake_notes = ?, "
            + "required_disciplines = ?, status = ?, vitals_alert_flag = ? WHERE patient_id = ?";
        try (Connection c = Database.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, p.getColourLevel().name());
            ps.setInt(2, p.getSeverityScore());
            ps.setString(3, p.getIntakeNotes());
            ps.setString(4, joinDisciplines(p.getRequiredDisciplines()));
            ps.setString(5, p.getStatus().name());
            ps.setInt(6, p.isVitalsAlertFlag() ? 1 : 0);
            ps.setString(7, p.getId());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to update patient " + p.getId(), e);
        }
    }

    public void updateStatus(String patientId, patientStatus status) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE patients SET status = ? WHERE patient_id = ?")) {
            ps.setString(1, status.name());
            ps.setString(2, patientId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to update status of patient " + patientId, e);
        }
    }

    public void updateVitalsAlertFlag(String patientId, boolean flag) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE patients SET vitals_alert_flag = ? WHERE patient_id = ?")) {
            ps.setInt(1, flag ? 1 : 0);
            ps.setString(2, patientId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to update vitals alert for patient " + patientId, e);
        }
    }

    public Patient findById(String patientId) {
        List<Patient> list = queryPatients("WHERE patient_id = ?", patientId);
        return list.isEmpty() ? null : list.get(0);
    }

    /** Moves a WAITING patient to ASSIGNED. Returns false if someone else already took them. */
    public boolean claimWaiting(String patientId) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE patients SET status = 'ASSIGNED' WHERE patient_id = ? AND status = 'WAITING'")) {
            ps.setString(1, patientId);
            return ps.executeUpdate() == 1;
        } catch (SQLException e) {
            throw new DataAccessException("Failed to claim patient " + patientId, e);
        }
    }

    public List<Patient> loadWaitingPatients() {
        return loadPatientsByStatus(patientStatus.WAITING);
    }

    public List<Patient> loadPatientsByStatus(patientStatus status) {
        return queryPatients("WHERE status = ?", status.name());
    }

    public List<Patient> loadAllPatients() {
        return queryPatients(null, null);
    }

    public void insertVitals(Vitals v) {
        String sql = "INSERT INTO vitals (" + VITALS_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection c = Database.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, v.getReadingId());
            ps.setString(2, v.getPatientId());
            ps.setInt(3, v.getBloodPressureSystolic());
            ps.setInt(4, v.getPulse());
            ps.setInt(5, v.getSpO2());
            ps.setDouble(6, v.getTemperature());
            ps.setInt(7, v.getRespiratoryRate());
            ps.setString(8, v.getTimestamp().toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to insert vitals for patient " + v.getPatientId(), e);
        }
    }

    public List<Vitals> loadVitalsForPatient(String patientId) {
        String sql = "SELECT " + VITALS_COLUMNS + " FROM vitals WHERE patient_id = ? ORDER BY recorded_at DESC";
        List<Vitals> list = new ArrayList<>();
        try (Connection c = Database.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, patientId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new Vitals(
                        rs.getString("reading_id"),
                        rs.getString("patient_id"),
                        rs.getInt("blood_pressure_systolic"),
                        rs.getInt("pulse"),
                        rs.getInt("spo2"),
                        rs.getDouble("temperature"),
                        rs.getInt("respiratory_rate"),
                        LocalDateTime.parse(rs.getString("recorded_at"))));
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to load vitals for patient " + patientId, e);
        }
        return list;
    }

    public Vitals getLatestVitals(String patientId) {
        List<Vitals> list = loadVitalsForPatient(patientId);
        return list.isEmpty() ? null : list.get(0);
    }

    private List<Patient> queryPatients(String whereClause, String value) {
        String sql = "SELECT " + PATIENT_COLUMNS + " FROM patients" + (whereClause == null ? "" : " " + whereClause)
            + " ORDER BY patient_id";
        List<Patient> list = new ArrayList<>();
        try (Connection c = Database.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            if (whereClause != null) {
                ps.setString(1, value);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapPatient(rs));
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to load patients", e);
        }
        return list;
    }

    private Patient mapPatient(ResultSet rs) throws SQLException {
        Patient p = new Patient(
            rs.getString("patient_id"),
            rs.getString("name"),
            SeverityLevel.valueOf(rs.getString("colour_level")),
            rs.getInt("severity_score"),
            rs.getString("intake_notes"));
        for (Discipline d : splitDisciplines(rs.getString("required_disciplines"))) {
            p.addDiscipline(d);
        }
        p.setStatus(patientStatus.valueOf(rs.getString("status")));
        p.setVitalsAlertFlag(rs.getInt("vitals_alert_flag") == 1);
        return p;
    }

    private void checkNotes(String notes) {
        int max = ConfigManager.getMaxNoteLength();
        if (notes != null && notes.length() > max) {
            throw new IllegalArgumentException("Intake notes exceed the maximum length of " + max + " characters.");
        }
    }

    private String joinDisciplines(List<Discipline> disciplines) {
        StringBuilder sb = new StringBuilder();
        for (Discipline d : disciplines) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(d.name());
        }
        return sb.toString();
    }

    private List<Discipline> splitDisciplines(String csv) {
        List<Discipline> list = new ArrayList<>();
        if (csv == null || csv.trim().isEmpty()) {
            return list;
        }
        for (String part : csv.split(",")) {
            if (!part.trim().isEmpty()) {
                list.add(Discipline.valueOf(part.trim()));
            }
        }
        return list;
    }
}
