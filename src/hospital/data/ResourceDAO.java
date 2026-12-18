package hospital.data;

import hospital.model.Assignment;
import hospital.model.Bay;
import hospital.model.Doctor;
import hospital.model.Equipment;
import hospital.model.Nurse;
import hospital.model.Patient;
import hospital.model.Resource;
import hospital.model.ResourceStatus;
import hospital.model.Theatre;
import hospital.model.User;
import hospital.model.UserRole;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ResourceDAO {

    private static final String RESOURCE_COLUMNS = "resource_id, name, type, status, current_assignment_id";
    private static final String CLAIMABLE = "('AVAILABLE', 'RESERVED')";

    private final UserDAO userDAO = new UserDAO();
    private final PatientDAO patientDAO = new PatientDAO();

    public ResourceDAO() {
        seedResourcesIfEmpty();
    }

    public List<Resource> loadAllResources() {
        return queryResources(null, null);
    }

    public List<Resource> loadResourcesByType(String type) {
        return queryResources("WHERE type = ?", type);
    }

    public Resource findResourceById(String resourceId) {
        List<Resource> list = queryResources("WHERE resource_id = ?", resourceId);
        return list.isEmpty() ? null : list.get(0);
    }

    public void updateResource(Resource r) {
        updateResourceStatus(r.getResourceId(), r.getStatus(), r.getCurrentAssignmentId());
    }

    public void updateResourceStatus(String resourceId, ResourceStatus status, String assignmentId) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE resources SET status = ?, current_assignment_id = ? WHERE resource_id = ?")) {
            ps.setString(1, status.name());
            ps.setString(2, assignmentId);
            ps.setString(3, resourceId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to update resource " + resourceId, e);
        }
    }

    public List<Doctor> loadAllDoctors() {
        List<Doctor> doctors = new ArrayList<>();
        for (User u : userDAO.loadUsersByRole(UserRole.DOCTOR)) {
            if (u.isActive()) {
                doctors.add((Doctor) u);
            }
        }
        return doctors;
    }

    public List<Nurse> loadAllNurses() {
        List<Nurse> nurses = new ArrayList<>();
        for (User u : userDAO.loadUsersByRole(UserRole.NURSE)) {
            if (u.isActive()) {
                nurses.add((Nurse) u);
            }
        }
        return nurses;
    }

    public void updateDoctorOnDuty(String doctorId, boolean onDuty) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE users SET is_on_duty = ? WHERE user_id = ? AND role = 'DOCTOR'")) {
            ps.setInt(1, onDuty ? 1 : 0);
            ps.setString(2, doctorId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to update duty status of doctor " + doctorId, e);
        }
    }

    public ResourceStatus getStaffStatus(String userId) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT staff_status FROM users WHERE user_id = ?")) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? ResourceStatus.valueOf(rs.getString(1)) : null;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to read status of staff member " + userId, e);
        }
    }

    public Map<String, ResourceStatus> loadStaffStatuses() {
        Map<String, ResourceStatus> map = new LinkedHashMap<>();
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT user_id, staff_status FROM users WHERE role IN ('DOCTOR', 'NURSE') ORDER BY user_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                map.put(rs.getString(1), ResourceStatus.valueOf(rs.getString(2)));
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to load staff statuses", e);
        }
        return map;
    }

    public void updateStaffStatus(String userId, ResourceStatus status, String assignmentId) {
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE users SET staff_status = ?, current_assignment_id = ? WHERE user_id = ?")) {
            ps.setString(1, status.name());
            ps.setString(2, assignmentId);
            ps.setString(3, userId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to update status of staff member " + userId, e);
        }
    }

    public String nextAssignmentId() {
        return Database.nextId("assignments", "assignment_id", "A", 4);
    }

    public void saveAssignment(Assignment a) {
        String id = a.getAssignmentId();
        try (Connection c = Database.getConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO assignments (assignment_id, patient_id, resource_id, doctor_ids, nurse_ids, "
                        + "equipment_ids, start_time, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                    ps.setString(1, id);
                    ps.setString(2, a.getPatient().getId());
                    ps.setString(3, a.getBayOrTheatre() == null ? null : a.getBayOrTheatre().getResourceId());
                    ps.setString(4, joinIds(doctorIds(a)));
                    ps.setString(5, joinIds(nurseIds(a)));
                    ps.setString(6, joinIds(equipmentIds(a)));
                    ps.setString(7, a.getStartTime().toString());
                    ps.setString(8, a.getStatus());
                    ps.executeUpdate();
                }
                if (a.getBayOrTheatre() != null) {
                    claimResource(c, a.getBayOrTheatre().getResourceId(), id);
                }
                for (Resource r : a.getAssignedEquipment()) {
                    claimResource(c, r.getResourceId(), id);
                }
                for (String doctorId : doctorIds(a)) {
                    claimStaff(c, doctorId, id);
                }
                for (String nurseId : nurseIds(a)) {
                    claimStaff(c, nurseId, id);
                }
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to save assignment " + id, e);
        }
    }

    public void updateAssignmentStatus(String assignmentId, String status) {
        try (Connection c = Database.getConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement ps = c.prepareStatement("UPDATE assignments SET status = ? WHERE assignment_id = ?")) {
                    ps.setString(1, status);
                    ps.setString(2, assignmentId);
                    ps.executeUpdate();
                }
                if (!"ACTIVE".equals(status)) {
                    release(c, "resources", assignmentId);
                    release(c, "users", assignmentId);
                }
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to update assignment " + assignmentId, e);
        }
    }

    public List<Assignment> loadActiveAssignments() {
        List<String[]> rows = new ArrayList<>();
        try (Connection c = Database.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT assignment_id, patient_id, resource_id, doctor_ids, nurse_ids, equipment_ids, status "
                     + "FROM assignments WHERE status = 'ACTIVE' ORDER BY assignment_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rows.add(new String[] {
                    rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                    rs.getString(5), rs.getString(6), rs.getString(7)
                });
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to load assignments", e);
        }

        List<Assignment> list = new ArrayList<>();
        for (String[] row : rows) {
            Patient patient = patientDAO.findById(row[1]);
            if (patient == null) {
                continue;
            }
            Resource bay = row[2] == null ? null : findResourceById(row[2]);
            Assignment a = new Assignment(row[0], patient, bay);
            for (String id : splitIds(row[3])) {
                User u = userDAO.findById(id);
                if (u instanceof Doctor) {
                    a.addDoctor((Doctor) u);
                }
            }
            for (String id : splitIds(row[4])) {
                User u = userDAO.findById(id);
                if (u instanceof Nurse) {
                    a.addNurse((Nurse) u);
                }
            }
            for (String id : splitIds(row[5])) {
                a.addEquipment(findResourceById(id));
            }
            a.setStatus(row[6]);
            list.add(a);
        }
        return list;
    }

    private void seedResourcesIfEmpty() {
        try (Connection c = Database.getConnection()) {
            try (PreparedStatement count = c.prepareStatement("SELECT COUNT(*) FROM resources");
                 ResultSet rs = count.executeQuery()) {
                if (rs.next() && rs.getInt(1) > 0) {
                    return;
                }
            }
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO resources (resource_id, name, type, status) VALUES (?, ?, ?, 'AVAILABLE')")) {
                addSeed(ps, "BAY", "Trauma Bay", ConfigManager.getBayCount(), "BAY");
                addSeed(ps, "THR", "Theatre", ConfigManager.getTheatreCount(), "THEATRE");
                addSeed(ps, "VEN", "Ventilator", ConfigManager.getVentilatorCount(), "EQUIPMENT");
                addSeed(ps, "MON", "Monitor", ConfigManager.getMonitorCount(), "EQUIPMENT");
                addSeed(ps, "DEF", "Defibrillator", ConfigManager.getDefibrillatorCount(), "EQUIPMENT");
                ps.executeBatch();
            }
            c.commit();
        } catch (SQLException e) {
            throw new DataAccessException("Failed to seed resources", e);
        }
    }

    private void addSeed(PreparedStatement ps, String idPrefix, String namePrefix, int count, String type)
            throws SQLException {
        for (int i = 1; i <= count; i++) {
            ps.setString(1, idPrefix + "-" + String.format("%02d", i));
            ps.setString(2, namePrefix + " " + i);
            ps.setString(3, type);
            ps.addBatch();
        }
    }

    private List<Resource> queryResources(String whereClause, String value) {
        String sql = "SELECT " + RESOURCE_COLUMNS + " FROM resources" + (whereClause == null ? "" : " " + whereClause)
            + " ORDER BY resource_id";
        List<Resource> list = new ArrayList<>();
        try (Connection c = Database.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            if (whereClause != null) {
                ps.setString(1, value);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapResource(rs));
                }
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to load resources", e);
        }
        return list;
    }

    private Resource mapResource(ResultSet rs) throws SQLException {
        String id = rs.getString("resource_id");
        String name = rs.getString("name");
        String type = rs.getString("type");
        Resource r;
        if ("BAY".equals(type)) {
            r = new Bay(id, name);
        } else if ("THEATRE".equals(type)) {
            r = new Theatre(id, name);
        } else {
            r = new Equipment(id, name);
        }
        r.setStatus(ResourceStatus.valueOf(rs.getString("status")));
        r.setCurrentAssignmentId(rs.getString("current_assignment_id"));
        return r;
    }

    private void claimResource(Connection c, String resourceId, String assignmentId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
            "UPDATE resources SET status = 'OCCUPIED', current_assignment_id = ? "
                + "WHERE resource_id = ? AND status IN " + CLAIMABLE)) {
            ps.setString(1, assignmentId);
            ps.setString(2, resourceId);
            if (ps.executeUpdate() != 1) {
                throw new IllegalStateException("Resource is not available: " + resourceId);
            }
        }
    }

    private void claimStaff(Connection c, String userId, String assignmentId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
            "UPDATE users SET staff_status = 'OCCUPIED', current_assignment_id = ? "
                + "WHERE user_id = ? AND is_active = 1 AND (role <> 'DOCTOR' OR is_on_duty = 1) "
                + "AND staff_status IN " + CLAIMABLE)) {
            ps.setString(1, assignmentId);
            ps.setString(2, userId);
            if (ps.executeUpdate() != 1) {
                throw new IllegalStateException("Staff member is not available: " + userId);
            }
        }
    }

    private void release(Connection c, String table, String assignmentId) throws SQLException {
        String statusColumn = "users".equals(table) ? "staff_status" : "status";
        try (PreparedStatement ps = c.prepareStatement(
            "UPDATE " + table + " SET " + statusColumn + " = 'AVAILABLE', current_assignment_id = NULL "
                + "WHERE current_assignment_id = ?")) {
            ps.setString(1, assignmentId);
            ps.executeUpdate();
        }
    }

    private List<String> doctorIds(Assignment a) {
        List<String> ids = new ArrayList<>();
        for (Doctor d : a.getAssignedDoctors()) {
            ids.add(d.getuserId());
        }
        return ids;
    }

    private List<String> nurseIds(Assignment a) {
        List<String> ids = new ArrayList<>();
        for (Nurse n : a.getAssignedNurses()) {
            ids.add(n.getuserId());
        }
        return ids;
    }

    private List<String> equipmentIds(Assignment a) {
        List<String> ids = new ArrayList<>();
        for (Resource r : a.getAssignedEquipment()) {
            ids.add(r.getResourceId());
        }
        return ids;
    }

    private String joinIds(List<String> ids) {
        return String.join(",", ids);
    }

    private List<String> splitIds(String csv) {
        List<String> ids = new ArrayList<>();
        if (csv == null || csv.trim().isEmpty()) {
            return ids;
        }
        for (String part : csv.split(",")) {
            if (!part.trim().isEmpty()) {
                ids.add(part.trim());
            }
        }
        return ids;
    }
}
