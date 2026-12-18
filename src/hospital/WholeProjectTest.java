package hospital;

import hospital.data.AuditLogger;
import hospital.data.ConfigManager;
import hospital.data.Database;
import hospital.data.PatientDAO;
import hospital.data.ResourceDAO;
import hospital.data.UserDAO;
import hospital.model.Assignment;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.Nurse;
import hospital.model.Patient;
import hospital.model.Resource;
import hospital.model.ResourceStatus;
import hospital.model.SeverityLevel;
import hospital.model.UserRole;
import hospital.model.Vitals;
import hospital.model.AlertRule;
import hospital.model.patientStatus;
import hospital.model.PriorityQueueManager;
import hospital.service.DoctorBoard;
import hospital.service.MatchResult;
import hospital.service.PreemptionManager;
import hospital.service.ResourceMatcher;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Whole-project test: walks through the main flow of the system against the real database.
 * THIS TEST CHANGES THE DATABASE. Run it only on a copy of the project, with a fresh hospital.db.
 * It refuses to run unless you pass --test-copy.
 *
 * Run from the copy's project folder (where hospital.db and config.properties are):
 *   java -cp out;lib\sqlite-jdbc.jar hospital.WholeProjectTest --test-copy
 *
 * Not covered here (not written yet): the Swing screens, DoctorMonitor,
 * SynchronizationHandler and AutoRefreshWorker (Member 4 and Member 5).
 */
public class WholeProjectTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        if (args.length == 0 || !args[0].equals("--test-copy")) {
            System.out.println("Refusing to run: this test changes hospital.db.");
            System.out.println("Copy the project to a test folder and run with --test-copy.");
            System.exit(1);
        }

        // ----- Step 1: configuration and database -----
        section("1. Configuration and database");
        Database.initializeSchema();
        ConfigManager.loadConfig("config.properties");
        ResourceDAO resourceDAO = new ResourceDAO();
        PatientDAO patientDAO = new PatientDAO();
        UserDAO userDAO = new UserDAO();
        check("config: bay count is read", ConfigManager.getBayCount() > 0);
        check("config: max login attempts is read", ConfigManager.getMaxLoginAttempts() > 0);
        check("database: clean before the test", databaseIsClean(resourceDAO));
        if (failed > 0) {
            finish();
            return;
        }

        // ----- Step 2: login (F16, F17) -----
        section("2. Login");
        String username = "tst" + (System.currentTimeMillis() % 1000000);
        userDAO.createUser(username, "secret1", UserRole.NURSE, null);
        check("login: correct password succeeds",
                userDAO.authenticate(username, "secret1", UserRole.NURSE).isSuccess());
        check("login: wrong password is refused",
                userDAO.authenticate(username, "wrong", UserRole.NURSE).getStatus()
                        == UserDAO.AuthStatus.INVALID_CREDENTIALS);
        check("login: passwords are not stored in plain text",
                !UserDAO.hashPassword("secret1").equals("secret1"));
        for (int i = 0; i < ConfigManager.getMaxLoginAttempts(); i++) {
            userDAO.authenticate(username, "wrong", UserRole.NURSE);
        }
        check("login: account locks after too many failures",
                userDAO.authenticate(username, "secret1", UserRole.NURSE).getStatus()
                        == UserDAO.AuthStatus.ACCOUNT_LOCKED);
        userDAO.unlockAccount(username);

        // ----- Step 3: intake, notes, specialties, equipment, surgery flag (F1, F2, F18, F19, F27, F28) -----
        section("3. Patient intake");
        Patient red = newPatient(patientDAO, SeverityLevel.RED, 85, "chest pain, short of breath");
        red.addDiscipline(Discipline.EMERGENCY_MEDICINE);
        red.addEquipment(hospital.model.EquipmentType.VENTILATOR);
        patientDAO.updatePatient(red);
        Patient stored = patientDAO.findById(red.getId());
        check("intake: patient is saved", stored != null);
        check("intake: notes are saved", stored != null && "chest pain, short of breath".equals(stored.getIntakeNotes()));
        check("intake: colour is saved as RED", stored != null && stored.getColourLevel() == SeverityLevel.RED);

        // ----- Step 4: vitals and alert rule (F20, F21) -----
        section("4. Vitals and alerts");
        Vitals bad = new Vitals(patientDAO.nextReadingId(), red.getId(), 70, 130, 85, 38.0, 22, LocalDateTime.now());
        patientDAO.insertVitals(bad);
        Vitals latest = patientDAO.getLatestVitals(red.getId());
        check("vitals: latest reading is saved", latest != null && latest.getPulse() == 130);
        check("vitals: out-of-range pulse and SpO2 trigger the alert", new AlertRule().isBreached(bad));
        Vitals normal = new Vitals(patientDAO.nextReadingId(), red.getId(), 120, 80, 98, 37.0, 16, LocalDateTime.now());
        check("vitals: normal readings do not trigger the alert", !new AlertRule().isBreached(normal));

        // ----- Step 5: queue ordering (F3, F10) -----
        section("5. Priority queue");
        Patient green = newPatient(patientDAO, SeverityLevel.GREEN, 20, "sprained ankle");
        Patient yellow = newPatient(patientDAO, SeverityLevel.YELLOW, 60, "fracture");
        PriorityQueueManager queue = new PriorityQueueManager();
        queue.addPatient(green);
        queue.addPatient(yellow);
        queue.addPatient(stored);
        check("queue: RED patient is first", queue.peekNextPatient().getId().equals(red.getId()));
        check("queue: GREEN patient is last",
                queue.getQueueSnapshot().get(2).getId().equals(green.getId()));

        // ----- Step 6: match and confirm (F6, F7, F8) -----
        section("6. Matching and confirming");
        DoctorBoard board = new DoctorBoard(resourceDAO.loadAllDoctors());
        ResourceMatcher matcher = new ResourceMatcher(resourceDAO, board);
        MatchResult result = matcher.findMatch(red);
        check("match: RED patient is matched", result.isMatched());
        check("match: matching books nothing (bay still available)",
                resourceDAO.loadResourcesByType("BAY").stream().anyMatch(Resource::isAvailable));
        Assignment assignment = result.getAssignment();
        if (result.isMatched()) {
            resourceDAO.saveAssignment(assignment);
            for (Doctor d : assignment.getAssignedDoctors()) {
                board.assignDoctor(d.getuserId(), red.getId());
            }
            Resource bay = resourceDAO.findResourceById(assignment.getBayOrTheatre().getResourceId());
            check("confirm: bay is saved as OCCUPIED", bay != null && bay.getStatus() == ResourceStatus.OCCUPIED);
            check("confirm: assigned doctor is busy on the board",
                    !board.isFree(assignment.getAssignedDoctors().get(0).getuserId()));
            check("confirm: ventilator is included", assignment.getAssignedEquipment().size() == 1);
        }

        // ----- Step 7: shortage and clash (F8, F24) -----
        section("7. Shortages and clashes");
        Patient cardio = newPatient(patientDAO, SeverityLevel.RED, 90, "chest pain");
        cardio.addDiscipline(Discipline.CARDIOLOGY);
        MatchResult cardioResult = matcher.findMatch(cardio);
        check("clash: no free cardiologist gives a shortage", !cardioResult.isMatched());
        check("clash: shortage names CARDIOLOGY", containsText(cardioResult.getShortages(), "CARDIOLOGY"));
        try {
            board.assignDoctor(assignment.getAssignedDoctors().get(0).getuserId(), "OTHER");
            check("clash: assigning a busy doctor is refused", false);
        } catch (IllegalStateException e) {
            check("clash: assigning a busy doctor is refused", true);
        }

        // ----- Step 8: pre-emption and approval (F11, F12, SS2, SS3) -----
        section("8. Pre-emption");
        Patient elective = newPatient(patientDAO, SeverityLevel.GREEN, 10, "routine check");
        elective.addDiscipline(Discipline.EMERGENCY_MEDICINE);
        MatchResult electiveResult = matcher.findMatch(elective);
        check("pre-emption: elective patient is matched", electiveResult.isMatched());
        if (electiveResult.isMatched()) {
            Assignment electiveAssignment = electiveResult.getAssignment();
            resourceDAO.saveAssignment(electiveAssignment);
            for (Doctor d : electiveAssignment.getAssignedDoctors()) {
                board.assignDoctor(d.getuserId(), elective.getId());
            }
            PreemptionManager manager = new PreemptionManager(resourceDAO, patientDAO, board, matcher);
            expectError("pre-emption: no approver is refused", () ->
                    manager.executePreemption(cardio, electiveAssignment, "", "reason"));
            MatchResult pre = manager.executePreemption(cardio, electiveAssignment, username, "integration test");
            check("pre-emption: RED case still cannot be matched, so the elective case is restored",
                    !pre.isMatched());
            check("pre-emption: audit log records the pause",
                    auditHas(username, "PREEMPT_PAUSE"));
        }

        // ----- Step 9: audit log (F14) -----
        section("9. Audit log");
        AuditLogger.log(username, "INTEGRATION_CHECK", "whole project test");
        check("audit: a logged action can be read back", auditHas(username, "INTEGRATION_CHECK"));

        // ----- Step 10: resume and end (F29, F30) -----
        section("10. Resume and end a treatment");
        if (assignment != null && result.isMatched()) {
            // pause the RED case, as if it were elective, then resume it
            resourceDAO.updateAssignmentStatus(assignment.getAssignmentId(), "PAUSED");
            for (Doctor d : assignment.getAssignedDoctors()) {
                if (red.getId().equals(board.currentPatientOf(d.getuserId()))) {
                    board.freeDoctor(d.getuserId());
                }
            }
            PreemptionManager manager = new PreemptionManager(resourceDAO, patientDAO, board, matcher);
            MatchResult resumed = manager.resume(assignment, username, "integration resume", new HashSet<>());
            check("resume: everything free, so resume succeeds", resumed.isMatched());
            if (resumed.isMatched()) {
                manager.endTreatment(resumed.getAssignment(), username, "integration end");
                Resource bay = resourceDAO.findResourceById(assignment.getBayOrTheatre().getResourceId());
                check("end: bay is released", bay != null && bay.isAvailable());
                check("end: patient is COMPLETED",
                        patientDAO.findById(red.getId()).getStatus() == patientStatus.COMPLETED);
            }
        }

        finish();
    }

    // ----- helpers -----

    private static Patient newPatient(PatientDAO dao, SeverityLevel level, int score, String notes) {
        Patient p = new Patient(dao.nextPatientId(), "Integration " + level, level, score, notes);
        dao.insertPatient(p);
        return p;
    }

    private static boolean databaseIsClean(ResourceDAO dao) {
        for (ResourceStatus status : dao.loadStaffStatuses().values()) {
            if (status != ResourceStatus.AVAILABLE) {
                return false;
            }
        }
        for (Resource r : dao.loadAllResources()) {
            if (!r.isAvailable()) {
                return false;
            }
        }
        return dao.loadActiveAssignments().isEmpty();
    }

    private static boolean auditHas(String user, String action) {
        for (String[] row : AuditLogger.fetchLogs(user, action, null)) {
            if (row.length > 2 && action.equals(row[2])) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsText(List<String> lines, String text) {
        for (String line : lines) {
            if (line.contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static void expectError(String name, Runnable action) {
        try {
            action.run();
            check(name, false);
        } catch (IllegalArgumentException e) {
            check(name, true);
        }
    }

    private static void section(String title) {
        System.out.println();
        System.out.println("== " + title);
    }

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (ok) passed++; else failed++;
    }

    private static void finish() {
        System.out.println();
        System.out.println("Passed: " + passed + "   Failed: " + failed);
    }
}
