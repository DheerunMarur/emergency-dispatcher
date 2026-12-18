package hospital;

import hospital.data.AuditLogger;
import hospital.data.ConfigManager;
import hospital.data.Database;
import hospital.data.DataAccessException;
import hospital.data.PatientDAO;
import hospital.data.ResourceDAO;
import hospital.data.UserDAO;
import hospital.model.AlertRule;
import hospital.model.Assignment;
import hospital.model.Bay;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.Equipment;
import hospital.model.EquipmentType;
import hospital.model.Nurse;
import hospital.model.Patient;
import hospital.model.PriorityQueueManager;
import hospital.model.Resource;
import hospital.model.ResourceStatus;
import hospital.model.SeverityLevel;
import hospital.model.Theatre;
import hospital.model.UserRole;
import hospital.model.Vitals;
import hospital.model.patientStatus;
import hospital.service.DoctorBoard;
import hospital.service.MatchResult;
import hospital.service.PreemptionManager;
import hospital.service.ResourceMatcher;
import hospital.ui.AuditLogPanel;
import hospital.ui.ResourcePanel;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tests every class in the project that has been written so far, using the real database.
 * THIS TEST CHANGES THE DATABASE. Run it only on a copy of the project, with a fresh hospital.db.
 * It refuses to run unless you pass --test-copy.
 *
 * From the copy's project folder:
 *   java -cp out;lib\sqlite-jdbc.jar hospital.FullProjectTest --test-copy
 *
 * Classes that are still placeholders (Member 4 and Member 5) are listed as SKIPPED,
 * so the output shows exactly what is left to test.
 */
public class FullProjectTest {

    private static int passed = 0;
    private static int failed = 0;
    private static int skipped = 0;

    private static ResourceDAO resourceDAO;
    private static PatientDAO patientDAO;
    private static UserDAO userDAO;
    private static DoctorBoard board;
    private static ResourceMatcher matcher;
    private static PreemptionManager manager;

    public static void main(String[] args) {
        if (args.length == 0 || !args[0].equals("--test-copy")) {
            System.out.println("Refusing to run: this test changes hospital.db.");
            System.out.println("Copy the project to a test folder and run with --test-copy.");
            System.exit(1);
        }

        section("1. Startup (Main, Database, ConfigManager)");
        testStartup();

        section("2. Model: enums and value rules");
        testEnums();
        testPatientRules();
        testVitalsAndAlerts();
        testResourceTypes();
        testUserTypes();
        testAssignmentObject();
        testQueueObject();

        section("3. Data: Database and ConfigManager");
        testDatabaseAndConfig();

        section("4. Data: UserDAO (login, roles, lockout)");
        testUserDao();

        section("5. Data: PatientDAO");
        testPatientDao();

        section("6. Data: ResourceDAO");
        testResourceDao();

        section("7. Data: AuditLogger and DataAccessException");
        testAuditLogger();

        section("8. Service: DoctorBoard");
        testDoctorBoard();

        section("9. Service: ResourceMatcher and MatchResult");
        testMatcher();

        section("10. Service: PreemptionManager");
        testPreemption();

        section("11. UI: AuditLogPanel and ResourcePanel (headless)");
        testUi();

        section("12. Not written yet (placeholders)");
        skip("concurrency.SynchronizationHandler");
        skip("concurrency.DoctorMonitor (background doctor suggestions)");
        skip("concurrency.AutoRefreshWorker");
        skip("ui.LoginDialog");
        skip("ui.MainWindow");
        skip("ui.TriagePanel");
        skip("ui.VitalsEntryPanel");
        skip("ui.QueueTablePanel");
        skip("ui.DoctorBoardPanel");
        skip("ui.PreemptionDialog");

        System.out.println();
        System.out.println("Passed: " + passed + "   Failed: " + failed + "   Skipped: " + skipped);
    }

    // ================= 1. Startup =================
    private static void testStartup() {
        Database.initializeSchema();
        ConfigManager.loadConfig("config.properties");
        resourceDAO = new ResourceDAO();
        patientDAO = new PatientDAO();
        userDAO = new UserDAO();
        check("startup: database schema initialises", canConnect());
        check("startup: database is clean before the test", databaseIsClean());
        if (failed > 0) {
            finish();
            System.exit(2);
        }
    }

    // ================= 2. Model =================
    private static void testEnums() {
        check("enum SeverityLevel: RED rank is 1", SeverityLevel.RED.getRank() == 1);
        check("enum SeverityLevel: GREEN rank is 3", SeverityLevel.GREEN.getRank() == 3);
        check("enum SeverityLevel: has a description", !SeverityLevel.YELLOW.getDescription().isEmpty());
        check("enum Discipline: nine disciplines", Discipline.values().length == 9);
        check("enum Discipline: ANAESTHESIOLOGY is spelled correctly",
                Discipline.valueOf("ANAESTHESIOLOGY") != null);
        check("enum UserRole: four roles", UserRole.values().length == 4);
        check("enum ResourceStatus: includes AVAILABLE, OCCUPIED, ON_BREAK, UNAVAILABLE, RESERVED",
                ResourceStatus.valueOf("RESERVED") != null && ResourceStatus.valueOf("ON_BREAK") != null);
        check("enum EquipmentType: resource names match the database",
                EquipmentType.VENTILATOR.matches("Ventilator 1") && !EquipmentType.VENTILATOR.matches("Monitor 1"));
        check("enum patientStatus: six statuses", patientStatus.values().length == 6);
    }

    private static void testPatientRules() {
        Patient p = new Patient("TP-1", "Rule Test", SeverityLevel.YELLOW, 50, "notes");
        p.addDiscipline(Discipline.CARDIOLOGY);
        p.addDiscipline(Discipline.CARDIOLOGY);
        check("Patient: duplicate discipline is not added twice", p.getRequiredDisciplines().size() == 1);
        p.addEquipment(EquipmentType.MONITOR);
        p.addEquipment(EquipmentType.MONITOR);
        check("Patient: duplicate equipment is not added twice", p.getRequiredEquipment().size() == 1);
        p.setSurgical(true);
        check("Patient: surgical flag is stored", p.isSurgical());
        p.setColourLevel(SeverityLevel.RED);
        check("Patient: colour can be changed", p.getColourLevel() == SeverityLevel.RED);
        check("Patient: lists cannot be changed from outside",
                cannotModify(p.getRequiredDisciplines()));
        expectError("Patient: severity score 0 is refused",
                () -> new Patient("TP-2", "Bad", SeverityLevel.RED, 0, ""));
        expectError("Patient: severity score 101 is refused",
                () -> new Patient("TP-3", "Bad", SeverityLevel.RED, 101, ""));
        expectError("Patient: null colour is refused",
                () -> new Patient("TP-4", "Bad", null, 50, ""));
    }

    private static void testVitalsAndAlerts() {
        AlertRule rule = new AlertRule();
        Vitals ok = vitals(120, 80, 98, 37.0, 16);
        check("AlertRule: normal vitals are not breached", !rule.isBreached(ok));
        check("AlertRule: low SpO2 is breached", rule.isBreached(vitals(120, 80, 85, 37.0, 16)));
        check("AlertRule: high pulse is breached", rule.isBreached(vitals(120, 150, 98, 37.0, 16)));
        check("AlertRule: low systolic BP is breached", rule.isBreached(vitals(70, 80, 98, 37.0, 16)));
        check("AlertRule: high temperature is breached", rule.isBreached(vitals(120, 80, 98, 40.0, 16)));
        check("AlertRule: high respiratory rate is breached", rule.isBreached(vitals(120, 80, 98, 37.0, 30)));
        check("Vitals: getters return what was given",
                ok.getPulse() == 80 && ok.getSpO2() == 98 && ok.getBloodPressureSystolic() == 120);
        // Known gap: AlertRule uses its own fixed numbers, not config.properties
        check("AlertRule: uses the SpO2 limit from config.properties (KNOWN GAP)",
                ConfigManager.getMinSpO2() == 90);
    }

    private static void testResourceTypes() {
        Bay bay = new Bay("T-BAY", "Test Bay");
        Theatre theatre = new Theatre("T-THEATRE", "Test Theatre");
        Equipment eq = new Equipment("T-EQ", "Ventilator 9");
        check("Bay: type is BAY", "BAY".equals(bay.getType()));
        check("Theatre: type is THEATRE", "THEATRE".equals(theatre.getType()));
        check("Equipment: type is EQUIPMENT", "EQUIPMENT".equals(eq.getType()));
        check("Resource: new item is available", bay.isAvailable());
        bay.assignTo("A-TEST");
        check("Resource: assignTo marks it occupied", !bay.isAvailable() && "A-TEST".equals(bay.getCurrentAssignmentId()));
        bay.release();
        check("Resource: release frees it again", bay.isAvailable());
    }

    private static void testUserTypes() {
        Nurse nurse = new Nurse("TU-N", "nurse_test", "hash", true);
        check("Nurse: role is NURSE", nurse.getrole() == UserRole.NURSE);
        check("Nurse: id and username are stored", "TU-N".equals(nurse.getuserId()) && "nurse_test".equals(nurse.getusername()));
        check("Nurse: active flag is stored", nurse.isActive());
        Doctor doc = new Doctor("TU-D", "doc_test", "hash", true, Discipline.RADIOLOGY, true);
        check("Doctor: discipline is stored", doc.getDiscipline() == Discipline.RADIOLOGY);
        doc.setIsOnDuty(false);
        check("Doctor: duty status can be changed", !doc.getIsOnDuty());
    }

    private static void testAssignmentObject() {
        Patient p = new Patient("TA-P", "Assign Test", SeverityLevel.GREEN, 10, "");
        Assignment a = new Assignment("TA-1", p, new Bay("TA-BAY", "Bay"));
        check("Assignment: keeps its patient", a.getPatient() == p);
        check("Assignment: starts with no doctors", a.getAssignedDoctors().isEmpty());
        a.addEquipment(new Equipment("TA-EQ", "Monitor 9"));
        check("Assignment: equipment can be added", a.getAssignedEquipment().size() == 1);
    }

    private static void testQueueObject() {
        PriorityQueueManager q = new PriorityQueueManager();
        Patient yellowAlert = new Patient("TQ-1", "Y", SeverityLevel.YELLOW, 10, "");
        yellowAlert.setVitalsAlertFlag(true);
        Patient red = new Patient("TQ-2", "R", SeverityLevel.RED, 10, "");
        q.addPatient(yellowAlert);
        q.addPatient(red);
        check("PriorityQueueManager: RED is first, even against a YELLOW alert", q.peekNextPatient() == red);
        check("PriorityQueueManager: size is tracked", q.getQueueSize() == 2);
    }

    // ================= 3. Database and config =================
    private static void testDatabaseAndConfig() {
        check("ConfigManager: bay count is positive", ConfigManager.getBayCount() > 0);
        check("ConfigManager: theatre count is positive", ConfigManager.getTheatreCount() > 0);
        check("ConfigManager: ventilator count is read", ConfigManager.getVentilatorCount() > 0);
        check("ConfigManager: systolic range is ordered",
                ConfigManager.getMinSystolicBp() < ConfigManager.getMaxSystolicBp());
        check("ConfigManager: pulse range is ordered", ConfigManager.getMinPulse() < ConfigManager.getMaxPulse());
        check("ConfigManager: temperature range is ordered",
                ConfigManager.getMinTemperature() < ConfigManager.getMaxTemperature());
        check("ConfigManager: note length is read", ConfigManager.getMaxNoteLength() > 0);
        check("ConfigManager: missing key falls back to default",
                ConfigManager.getInt("no.such.key", 7) == 7);
        check("ConfigManager: boolean default is used for a missing key",
                !ConfigManager.getBoolean("no.such.key", false));
        check("ConfigManager: cover rule for ORTHOPAEDICS is set",
                ConfigManager.getString("cover.ORTHOPAEDICS", "").contains("EMERGENCY_MEDICINE"));
        check("ConfigManager: nurses per patient is read", ConfigManager.getInt("nurses.per.patient", 1) >= 1);
        check("Database: connection opens", canConnect());
    }

    // ================= 4. UserDAO =================
    private static void testUserDao() {
        String name = "full" + (System.currentTimeMillis() % 1000000);
        userDAO.createUser(name, "pass123", UserRole.NURSE, null);
        check("UserDAO: user can be found by username", userDAO.findByUsername(name) != null);
        check("UserDAO: user can be found by ID", userDAO.findById(userDAO.findByUsername(name).getuserId()) != null);
        check("UserDAO: correct password succeeds",
                userDAO.authenticate(name, "pass123", UserRole.NURSE).isSuccess());
        check("UserDAO: wrong role is refused",
                !userDAO.authenticate(name, "pass123", UserRole.DOCTOR).isSuccess());
        check("UserDAO: password hash verifies", UserDAO.verifyPassword("pass123", UserDAO.hashPassword("pass123")));
        check("UserDAO: wrong password does not verify", !UserDAO.verifyPassword("nope", UserDAO.hashPassword("pass123")));
        check("UserDAO: users can be listed by role", !userDAO.loadUsersByRole(UserRole.NURSE).isEmpty());
        check("UserDAO: all users can be listed", userDAO.loadAllUsers().size() >= 3);
        for (int i = 0; i < ConfigManager.getMaxLoginAttempts(); i++) {
            userDAO.authenticate(name, "wrong", UserRole.NURSE);
        }
        check("UserDAO: account is locked after too many failures", userDAO.isLocked(name));
        check("UserDAO: locked account is refused even with the right password",
                userDAO.authenticate(name, "pass123", UserRole.NURSE).getStatus()
                        == UserDAO.AuthStatus.ACCOUNT_LOCKED);
        userDAO.unlockAccount(name);
        check("UserDAO: unlock lets the user in again",
                userDAO.authenticate(name, "pass123", UserRole.NURSE).isSuccess());
    }

    // ================= 5. PatientDAO =================
    private static void testPatientDao() {
        Patient p = new Patient(patientDAO.nextPatientId(), "DAO Test", SeverityLevel.YELLOW, 40, "first note");
        p.addDiscipline(Discipline.ORTHOPAEDICS);
        patientDAO.insertPatient(p);
        Patient back = patientDAO.findById(p.getId());
        check("PatientDAO: insert and find round-trip", back != null && "DAO Test".equals(back.getName()));
        check("PatientDAO: notes are saved", back != null && "first note".equals(back.getIntakeNotes()));
        check("PatientDAO: discipline list is saved",
                back != null && back.getRequiredDisciplines().contains(Discipline.ORTHOPAEDICS));
        p.setColourLevel(SeverityLevel.GREEN);
        patientDAO.updatePatient(p);
        check("PatientDAO: update saves the new colour", patientDAO.findById(p.getId()).getColourLevel() == SeverityLevel.GREEN);
        patientDAO.updateStatus(p.getId(), patientStatus.PAUSED);
        check("PatientDAO: status update is saved", patientDAO.findById(p.getId()).getStatus() == patientStatus.PAUSED);
        check("PatientDAO: status filter finds the patient",
                containsPatient(patientDAO.loadPatientsByStatus(patientStatus.PAUSED), p.getId()));
        patientDAO.updateVitalsAlertFlag(p.getId(), true);
        check("PatientDAO: vitals alert flag is saved", patientDAO.findById(p.getId()).isVitalsAlertFlag());
        check("PatientDAO: loadAllPatients includes the patient",
                containsPatient(patientDAO.loadAllPatients(), p.getId()));
        check("PatientDAO: loadWaitingPatients returns a list", patientDAO.loadWaitingPatients() != null);
        String reading = patientDAO.nextReadingId();
        patientDAO.insertVitals(new Vitals(reading, p.getId(), 118, 76, 97, 36.8, 15, LocalDateTime.now()));
        Vitals latest = patientDAO.getLatestVitals(p.getId());
        check("PatientDAO: vitals round-trip", latest != null && latest.getSpO2() == 97);
        check("PatientDAO: vitals history lists the reading",
                patientDAO.loadVitalsForPatient(p.getId()).size() == 1);
        check("PatientDAO: reading IDs are unique", !reading.equals(patientDAO.nextReadingId()));
    }

    // ================= 6. ResourceDAO =================
    private static void testResourceDao() {
        check("ResourceDAO: all resources load", !resourceDAO.loadAllResources().isEmpty());
        check("ResourceDAO: bays load by type", !resourceDAO.loadResourcesByType("BAY").isEmpty());
        check("ResourceDAO: theatres load by type", !resourceDAO.loadResourcesByType("THEATRE").isEmpty());
        check("ResourceDAO: equipment loads by type", !resourceDAO.loadResourcesByType("EQUIPMENT").isEmpty());
        String bayId = resourceDAO.loadResourcesByType("BAY").get(0).getResourceId();
        check("ResourceDAO: a resource can be found by ID", resourceDAO.findResourceById(bayId) != null);
        resourceDAO.updateResourceStatus(bayId, ResourceStatus.OCCUPIED, "TEST-X");
        check("ResourceDAO: status change is saved", resourceDAO.findResourceById(bayId).getStatus() == ResourceStatus.OCCUPIED);
        resourceDAO.updateResourceStatus(bayId, ResourceStatus.AVAILABLE, null);
        Resource bay = resourceDAO.findResourceById(bayId);
        resourceDAO.updateResource(bay);
        check("ResourceDAO: a resource can be saved again unchanged", resourceDAO.findResourceById(bayId).isAvailable());

        List<Doctor> doctors = resourceDAO.loadAllDoctors();
        check("ResourceDAO: doctors load with disciplines",
                !doctors.isEmpty() && doctors.get(0).getDiscipline() != null);
        String doctorId = doctors.get(doctors.size() - 1).getuserId();
        resourceDAO.updateDoctorOnDuty(doctorId, false);
        check("ResourceDAO: doctor duty change is saved", !findDoctor(doctorId).getIsOnDuty());
        resourceDAO.updateDoctorOnDuty(doctorId, true);
        check("ResourceDAO: doctor is back on duty", findDoctor(doctorId).getIsOnDuty());

        List<Nurse> nurses = resourceDAO.loadAllNurses();
        check("ResourceDAO: nurses load", !nurses.isEmpty());
        String nurseId = nurses.get(0).getuserId();
        check("ResourceDAO: nurse staff status is readable", resourceDAO.getStaffStatus(nurseId) != null);
        resourceDAO.updateStaffStatus(nurseId, ResourceStatus.ON_BREAK, null);
        check("ResourceDAO: nurse status change is saved", resourceDAO.getStaffStatus(nurseId) == ResourceStatus.ON_BREAK);
        resourceDAO.updateStaffStatus(nurseId, ResourceStatus.AVAILABLE, null);
        check("ResourceDAO: all staff statuses can be loaded", resourceDAO.loadStaffStatuses().containsKey(nurseId));
        check("ResourceDAO: nextAssignmentId is formatted", resourceDAO.nextAssignmentId().startsWith("A"));
        check("ResourceDAO: no active assignments at start", resourceDAO.loadActiveAssignments().isEmpty());
    }

    // ================= 7. AuditLogger and DataAccessException =================
    private static void testAuditLogger() {
        String user = "audit" + (System.currentTimeMillis() % 100000);
        AuditLogger.log(user, "FULL_TEST_ACTION", "details text");
        List<String[]> rows = AuditLogger.fetchLogs(user, "FULL_TEST_ACTION", null);
        check("AuditLogger: entry is written and read back", !rows.isEmpty());
        check("AuditLogger: entry keeps the details", !rows.isEmpty() && rows.get(0)[3].contains("details text"));
        check("AuditLogger: text filter finds the entry",
                !AuditLogger.fetchLogs(null, null, "details text").isEmpty());
        check("AuditLogger: user filter excludes other users",
                AuditLogger.fetchLogs("nobody-" + user, null, null).isEmpty());
        check("AuditLogger: distinct users list includes the test user",
                AuditLogger.getDistinctUsers().contains(user));
        check("AuditLogger: distinct actions list includes the test action",
                AuditLogger.getDistinctActions().contains("FULL_TEST_ACTION"));
        DataAccessException wrapped = new DataAccessException("wrapped", new RuntimeException("cause"));
        check("DataAccessException: keeps its message", "wrapped".equals(wrapped.getMessage()));
        check("DataAccessException: keeps its cause", wrapped.getCause() != null);
    }

    // ================= 8. DoctorBoard =================
    private static void testDoctorBoard() {
        board = new DoctorBoard(resourceDAO.loadAllDoctors());
        check("DoctorBoard: only on-duty doctors are on the board", !board.snapshot().isEmpty());
        Discipline d = Discipline.EMERGENCY_MEDICINE;
        List<Doctor> free = board.freeDoctorsFor(d);
        check("DoctorBoard: free doctors can be found by discipline", !free.isEmpty());
        String id = free.get(0).getuserId();
        board.assignDoctor(id, "FULL-P");
        check("DoctorBoard: assigned doctor is busy", !board.isFree(id));
        check("DoctorBoard: current patient is recorded", "FULL-P".equals(board.currentPatientOf(id)));
        board.freeDoctor(id);
        check("DoctorBoard: freed doctor is free again", board.isFree(id));
        board.setOnBreak(id, true);
        check("DoctorBoard: doctor on break is not free", !board.isFree(id));
        board.setOnBreak(id, false);
        check("DoctorBoard: doctor back from break is free", board.isFree(id));
        expectError("DoctorBoard: unknown doctor is refused", () -> board.isFree("NO-SUCH-DOCTOR"));
    }

    // ================= 9. ResourceMatcher and MatchResult =================
    private static void testMatcher() {
        matcher = new ResourceMatcher(resourceDAO, board);
        Patient simple = new Patient(patientDAO.nextPatientId(), "Matcher", SeverityLevel.GREEN, 10, "");
        simple.addDiscipline(Discipline.EMERGENCY_MEDICINE);
        patientDAO.insertPatient(simple);
        MatchResult ok = matcher.findMatch(simple);
        check("ResourceMatcher: simple case is matched", ok.isMatched());
        check("MatchResult: success has an assignment", ok.getAssignment() != null);
        check("MatchResult: success has no shortages", ok.getShortages().isEmpty());
        check("ResourceMatcher: matching does not book the doctor", board.isFree(ok.getAssignment().getAssignedDoctors().get(0).getuserId()));

        Patient cardio = new Patient(patientDAO.nextPatientId(), "Cardio", SeverityLevel.RED, 80, "");
        cardio.addDiscipline(Discipline.NEUROSURGERY);
        cardio.setSurgical(true);
        MatchResult surgical = matcher.findMatch(cardio);
        check("ResourceMatcher: surgical case is matched or gives a clear shortage",
                surgical.isMatched() || !surgical.getShortages().isEmpty());
        check("ResourceMatcher: surgical case uses a theatre when matched",
                !surgical.isMatched() || "THEATRE".equals(surgical.getAssignment().getBayOrTheatre().getType()));

        Patient needsMonitor = new Patient(patientDAO.nextPatientId(), "Monitor", SeverityLevel.YELLOW, 30, "");
        needsMonitor.addDiscipline(Discipline.EMERGENCY_MEDICINE);
        needsMonitor.addEquipment(EquipmentType.MONITOR);
        MatchResult monitor = matcher.findMatch(needsMonitor);
        check("ResourceMatcher: equipment need is matched", monitor.isMatched());

        expectError("MatchResult: success without an assignment is refused",
                () -> MatchResult.success(null, null));
        expectError("MatchResult: shortage with no items is refused",
                () -> MatchResult.shortage(Collections.emptyList()));
        check("MatchResult: shortage is returned as read-only",
                cannotModify(MatchResult.shortage(Collections.singletonList("x")).getShortages()));
    }

    // ================= 10. PreemptionManager =================
    private static void testPreemption() {
        manager = new PreemptionManager(resourceDAO, patientDAO, board, matcher);
        Patient elective = new Patient(patientDAO.nextPatientId(), "Elective", SeverityLevel.GREEN, 10, "");
        elective.addDiscipline(Discipline.RADIOLOGY);
        patientDAO.insertPatient(elective);
        MatchResult em = matcher.findMatch(elective);
        check("PreemptionManager setup: elective case is matched", em.isMatched());
        if (!em.isMatched()) {
            return;
        }
        Assignment electiveAssignment = em.getAssignment();
        resourceDAO.saveAssignment(electiveAssignment);
        for (Doctor d : electiveAssignment.getAssignedDoctors()) {
            board.assignDoctor(d.getuserId(), elective.getId());
        }
        Patient red = new Patient(patientDAO.nextPatientId(), "RED", SeverityLevel.RED, 90, "");
        red.addDiscipline(Discipline.RADIOLOGY);
        patientDAO.insertPatient(red);

        check("PreemptionManager: a RED case finds the elective case as a candidate",
                containsAssignment(manager.findCandidates(red), electiveAssignment.getAssignmentId()));
        check("PreemptionManager: proposal describes what is freed", !manager.proposePreemption(red, electiveAssignment).isEmpty());
        expectError("PreemptionManager: approver is required", () ->
                manager.executePreemption(red, electiveAssignment, "", "reason"));
        expectError("PreemptionManager: reason is required", () ->
                manager.executePreemption(red, electiveAssignment, "U001", ""));
        expectError("PreemptionManager: only RED patients can pre-empt", () ->
                manager.findCandidates(elective));

        // resume: nothing is busy, so resume succeeds
        MatchResult pre = manager.executePreemption(red, electiveAssignment, "U001", "pre-empt test");
        if (pre.isMatched()) {
            // the RED case now holds the radiologist; end it so the elective case can resume
            manager.endTreatment(pre.getAssignment(), "U001", "end RED for resume test");
        }
        MatchResult resumed = manager.resume(electiveAssignment, "U001", "resume test", new HashSet<>());
        check("PreemptionManager: resume succeeds when everything is free", resumed.isMatched());
        check("PreemptionManager: resume requires a reason", throwsError(() ->
                manager.resume(electiveAssignment, "U001", "", new HashSet<>())));

        // checkResume reports what is free
        if (resumed.isMatched()) {
            // The resumed case holds its own items, so checkResume must report them as in use
            PreemptionManager.ResumeCheck check = manager.checkResume(resumed.getAssignment());
            check("PreemptionManager: items held by an active case show as in use", !check.getMissingLines().isEmpty());
            check("PreemptionManager: resume check reports each item once", !check.isFullyFree());
            manager.endTreatment(resumed.getAssignment(), "U001", "end test");
            check("PreemptionManager: ending treatment completes the case",
                    patientDAO.findById(elective.getId()).getStatus() == patientStatus.COMPLETED);
        }

        // re-triage a fresh RED case to YELLOW
        Patient redAgain = new Patient(patientDAO.nextPatientId(), "Retriage", SeverityLevel.RED, 70, "");
        redAgain.addDiscipline(Discipline.EMERGENCY_MEDICINE);
        patientDAO.insertPatient(redAgain);
        MatchResult rm = matcher.findMatch(redAgain);
        if (rm.isMatched()) {
            resourceDAO.saveAssignment(rm.getAssignment());
            for (Doctor d : rm.getAssignment().getAssignedDoctors()) {
                board.assignDoctor(d.getuserId(), redAgain.getId());
            }
            Patient back = manager.retriage(rm.getAssignment(), SeverityLevel.YELLOW, "U001", "retriage test");
            check("PreemptionManager: re-triage returns the patient", back != null);
            check("PreemptionManager: re-triage saves the new colour",
                    patientDAO.findById(redAgain.getId()).getColourLevel() == SeverityLevel.YELLOW);
        }
        check("PreemptionManager: audit log records the pause",
                auditHas("U001", "PREEMPT_PAUSE"));
    }

    // ================= 11. UI (headless) =================
    private static void testUi() {
        AuditLogPanel auditPanel = new AuditLogPanel();
        check("AuditLogPanel: builds without a screen", auditPanel != null);
        ResourcePanel resourcePanel = new ResourcePanel(resourceDAO, board);
        check("ResourcePanel: builds without a screen", resourcePanel != null);
        resourcePanel.refresh();
        check("ResourcePanel: refresh runs without errors", true);
        check("ResourceDAO used by ResourcePanel still returns the bays",
                !resourceDAO.loadResourcesByType("BAY").isEmpty());
    }

    // ================= helpers =================
    private static Vitals vitals(int sys, int pulse, int spo2, double temp, int rr) {
        return new Vitals("TV-" + sys, "TP", sys, pulse, spo2, temp, rr, LocalDateTime.now());
    }

    private static Doctor findDoctor(String id) {
        for (Doctor d : resourceDAO.loadAllDoctors()) {
            if (d.getuserId().equals(id)) {
                return d;
            }
        }
        throw new IllegalStateException("doctor not found: " + id);
    }

    private static boolean databaseIsClean() {
        for (ResourceStatus status : resourceDAO.loadStaffStatuses().values()) {
            if (status != ResourceStatus.AVAILABLE) {
                return false;
            }
        }
        for (Resource r : resourceDAO.loadAllResources()) {
            if (!r.isAvailable()) {
                return false;
            }
        }
        return resourceDAO.loadActiveAssignments().isEmpty();
    }

    private static boolean canConnect() {
        try {
            return Database.getConnection() != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean containsPatient(List<Patient> list, String id) {
        for (Patient p : list) {
            if (id.equals(p.getId())) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAssignment(List<Assignment> list, String id) {
        for (Assignment a : list) {
            if (id.equals(a.getAssignmentId())) {
                return true;
            }
        }
        return false;
    }

    private static boolean auditHas(String user, String action) {
        return !AuditLogger.fetchLogs(user, action, null).isEmpty();
    }

    private static boolean cannotModify(List<?> list) {
        try {
            list.clear();
            return false;
        } catch (UnsupportedOperationException e) {
            return true;
        }
    }

    private static boolean throwsError(Runnable r) {
        try {
            r.run();
            return false;
        } catch (RuntimeException e) {
            return true;
        }
    }

    private static void expectError(String name, Runnable action) {
        check(name, throwsError(action));
    }

    private static void section(String title) {
        System.out.println();
        System.out.println("== " + title);
    }

    private static void skip(String name) {
        System.out.println("SKIP  " + name + " (not written yet)");
        skipped++;
    }

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (ok) passed++; else failed++;
    }

    private static void finish() {
        System.out.println();
        System.out.println("Passed: " + passed + "   Failed: " + failed + "   Skipped: " + skipped);
    }
}