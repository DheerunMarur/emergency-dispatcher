package hospital.server;

import hospital.data.PatientDAO;
import hospital.data.ResourceDAO;
import hospital.model.Assignment;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.EquipmentType;
import hospital.model.Patient;
import hospital.model.PriorityQueueManager;
import hospital.model.SeverityLevel;
import hospital.model.User;
import hospital.model.UserRole;
import hospital.service.DispatchService;
import hospital.service.DoctorBoard;
import hospital.service.MatchResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Action endpoints. Each checks the caller's role before doing anything. */
final class Actions {

    private final ResourceDAO resourceDAO;
    private final PatientDAO patientDAO;
    private final DoctorBoard doctorBoard;
    private final PriorityQueueManager queue;
    private final DispatchService dispatch;
    private final Map<String, Assignment> activeByPatient = new java.util.concurrent.ConcurrentHashMap<>();

    Actions(ResourceDAO resourceDAO, PatientDAO patientDAO, DoctorBoard doctorBoard,
            PriorityQueueManager queue, DispatchService dispatch) {
        this.resourceDAO = resourceDAO;
        this.patientDAO = patientDAO;
        this.doctorBoard = doctorBoard;
        this.queue = queue;
        this.dispatch = dispatch;
    }

    Object run(String path, User user, Map<String, Object> body) {
        switch (path) {
            case "/api/register":     return register(user, body);
            case "/api/dispatch":     return dispatch(user, body, false);
            case "/api/accept":       return dispatch(user, body, true);
            case "/api/break":        return setBreak(user, body);
            case "/api/duty":         return setDuty(user, body);
            case "/api/shift":        return setShift(user, body);
            case "/api/treatment-done": return treatmentDone(user, body);
            default: throw new IllegalArgumentException("Unknown action: " + path);
        }
    }

    private Object register(User user, Map<String, Object> b) {
        require(user, UserRole.NURSE, UserRole.COORDINATOR, UserRole.ADMINISTRATOR);
        List<Discipline> disciplines = new ArrayList<>();
        for (Object o : list(b, "disciplines")) disciplines.add(Discipline.valueOf(String.valueOf(o)));
        List<EquipmentType> equipment = new ArrayList<>();
        for (Object o : list(b, "equipment")) equipment.add(EquipmentType.valueOf(String.valueOf(o)));
        Patient p = dispatch.register(
                str(b, "name"), SeverityLevel.valueOf(str(b, "colour")), (int) num(b, "score"),
                String.valueOf(b.getOrDefault("notes", "")).trim(), disciplines, equipment, Boolean.TRUE.equals(b.get("surgical")),
                user.getuserId());
        return Map.of("patientId", p.getId());
    }

    /** Dispatch (coordinator) or accept (doctor for themselves). Refuses if the match is incomplete. */
    private Object dispatch(User user, Map<String, Object> b, boolean accept) {
        if (accept) {
            require(user, UserRole.DOCTOR);
        } else {
            require(user, UserRole.COORDINATOR, UserRole.ADMINISTRATOR);
        }
        Patient patient = patientDAO.findById(str(b, "patientId"));
        if (patient == null || patient.getStatus() != hospital.model.patientStatus.WAITING) {
            throw new IllegalStateException("That patient is no longer waiting.");
        }
        MatchResult result;
        if (accept) {
            Doctor me = resourceDAO.loadAllDoctors().stream()
                    .filter(d -> d.getuserId().equals(user.getuserId())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Your doctor record could not be found."));
            result = dispatch.matchForDoctor(patient, me);
        } else {
            result = dispatch.match(patient);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (!result.isMatched()) {
            out.put("matched", false);
            out.put("shortages", result.getShortages());
            return out;
        }
        dispatch.save(patient, result, user.getuserId());
        out.put("matched", true);
        out.put("assignmentId", result.getAssignment().getAssignmentId());
        return out;
    }

    private Object setBreak(User user, Map<String, Object> b) {
        String doctorId = str(b, "doctorId");
        if (user.getrole() == UserRole.DOCTOR) {
            if (!user.getuserId().equals(doctorId)) {
                throw new IllegalStateException("You can only change your own break status.");
            }
        } else {
            require(user, UserRole.COORDINATOR, UserRole.ADMINISTRATOR);
        }
        boolean onBreak = Boolean.TRUE.equals(b.get("onBreak"));
        doctorBoard.setOnBreak(doctorId, onBreak);
        hospital.data.AuditLogger.log(user.getuserId(), onBreak ? "DOCTOR_BREAK" : "DOCTOR_RETURN",
                "Doctor " + doctorId + (onBreak ? " went on break" : " returned from break"));
        return Map.of("ok", true);
    }

    private Object setDuty(User user, Map<String, Object> b) {
        require(user, UserRole.COORDINATOR, UserRole.ADMINISTRATOR);
        String doctorId = str(b, "doctorId");
        boolean onDuty = Boolean.TRUE.equals(b.get("onDuty"));
        Doctor d = resourceDAO.loadAllDoctors().stream()
                .filter(x -> x.getuserId().equals(doctorId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown doctor " + doctorId));
        if (onDuty) {
            resourceDAO.updateDoctorOnDuty(doctorId, true);
            doctorBoard.addDoctor(d);
        } else {
            doctorBoard.removeDoctor(doctorId);
            resourceDAO.updateDoctorOnDuty(doctorId, false);
        }
        hospital.data.AuditLogger.log(user.getuserId(), onDuty ? "DOCTOR_ON_DUTY" : "DOCTOR_OFF_DUTY",
                d.getusername() + (onDuty ? " put on duty" : " taken off duty"));
        return Map.of("ok", true);
    }

    private Object setShift(User user, Map<String, Object> b) {
        require(user, UserRole.COORDINATOR, UserRole.ADMINISTRATOR);
        String nurseId = str(b, "nurseId");
        boolean starting = Boolean.TRUE.equals(b.get("start"));
        hospital.model.ResourceStatus current = resourceDAO.loadStaffStatuses().get(nurseId);
        if (starting && current != hospital.model.ResourceStatus.UNAVAILABLE) {
            throw new IllegalStateException("That nurse is already on shift.");
        }
        if (!starting && current != hospital.model.ResourceStatus.AVAILABLE) {
            throw new IllegalStateException("That nurse cannot end shift while " + current + ".");
        }
        resourceDAO.updateStaffStatus(nurseId, starting ? hospital.model.ResourceStatus.AVAILABLE
                : hospital.model.ResourceStatus.UNAVAILABLE, null);
        return Map.of("ok", true);
    }

    private Object treatmentDone(User user, Map<String, Object> b) {
        String assignmentId = str(b, "assignmentId");
        String reason = str(b, "reason");
        Assignment a = resourceDAO.loadActiveAssignments().stream()
                .filter(x -> x.getAssignmentId().equals(assignmentId)).findFirst()
                .orElseThrow(() -> new IllegalStateException("That case is no longer active."));
        if (user.getrole() == UserRole.DOCTOR) {
            boolean mine = a.getAssignedDoctors().stream().anyMatch(d -> d.getuserId().equals(user.getuserId()));
            if (!mine) {
                throw new IllegalStateException("You can only end cases you are treating.");
            }
        } else {
            require(user, UserRole.COORDINATOR, UserRole.ADMINISTRATOR);
        }
        dispatch.endTreatment(a, user.getuserId(), reason);
        return Map.of("ok", true);
    }

    static void require(User user, UserRole... allowed) {
        for (UserRole r : allowed) {
            if (user.getrole() == r) return;
        }
        throw new SecurityException("Your role cannot do this.");
    }

    private static String str(Map<String, Object> b, String key) {
        Object v = b.get(key);
        if (v == null || String.valueOf(v).trim().isEmpty()) {
            throw new IllegalArgumentException("Missing field: " + key);
        }
        return String.valueOf(v).trim();
    }

    private static double num(Map<String, Object> b, String key) {
        Object v = b.get(key);
        if (!(v instanceof Number)) throw new IllegalArgumentException("Missing number: " + key);
        return ((Number) v).doubleValue();
    }

    private static List<?> list(Map<String, Object> b, String key) {
        Object v = b.get(key);
        return v instanceof List ? (List<?>) v : new ArrayList<>();
    }
}
