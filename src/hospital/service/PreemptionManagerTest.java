package hospital.service;

import hospital.data.ConfigManager;
import hospital.data.PatientDAO;
import hospital.data.ResourceDAO;
import hospital.model.Assignment;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.Patient;
import hospital.model.SeverityLevel;

import java.util.List;

/**
 * Tests PreemptionManager against hospital.db.
 * THIS TEST CHANGES THE DATABASE (it saves and pauses assignments).
 * Run it ONLY on a copy of the project folder, never on the team's hospital.db.
 * It refuses to run unless you pass --test-copy.
 *
 * Run from the copy's EmergencyDispatcher folder:
 *   java -cp out hospital.service.PreemptionManagerTest --test-copy
 *
 * Before every run, copy a fresh hospital.db into the test folder, because the
 * checks save patients and assignments and bays run out if you run it twice.
 */
public class PreemptionManagerTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        if (args.length == 0 || !args[0].equals("--test-copy")) {
            System.out.println("Refusing to run: this test changes hospital.db.");
            System.out.println("Copy the project to a test folder and run with --test-copy.");
            System.exit(1);
        }

        ConfigManager.loadConfig("config.properties");
        ResourceDAO resourceDAO = new ResourceDAO();
        PatientDAO patientDAO = new PatientDAO();

        // Set up one elective (GREEN) patient who holds a bay and an emergency doctor
        DoctorBoard board = new DoctorBoard(resourceDAO.loadAllDoctors());
        ResourceMatcher matcher = new ResourceMatcher(resourceDAO, board);
        PreemptionManager manager = new PreemptionManager(resourceDAO, patientDAO, board, matcher);

        Patient elective = newPatient(patientDAO, SeverityLevel.GREEN, false, Discipline.EMERGENCY_MEDICINE);
        MatchResult electiveResult = matcher.findMatch(elective);
        check("setup: elective patient is matched", electiveResult.isMatched());
        if (!electiveResult.isMatched()) {
            finish();
            return;
        }
        Assignment electiveAssignment = electiveResult.getAssignment();
        resourceDAO.saveAssignment(electiveAssignment);
        for (Doctor d : electiveAssignment.getAssignedDoctors()) {
            board.assignDoctor(d.getuserId(), elective.getId());
        }
        String electiveDoctorId = electiveAssignment.getAssignedDoctors().get(0).getuserId();

        // Test 1: a RED surgical patient needing GENERAL_SURGERY has no conflict with this elective case
        {
            Patient red = newPatient(patientDAO, SeverityLevel.RED, true, Discipline.GENERAL_SURGERY);
            List<Assignment> candidates = manager.findCandidates(red);
            check("1: no conflict gives no candidates", candidates.isEmpty());
        }

        // Test 2: a RED patient needing an emergency doctor and a bay finds the elective case
        Patient redBay = newPatient(patientDAO, SeverityLevel.RED, false, Discipline.EMERGENCY_MEDICINE);
        {
            List<Assignment> candidates = manager.findCandidates(redBay);
            check("2: elective case is a candidate", containsPatient(candidates, elective.getId()));
            if (containsPatient(candidates, elective.getId())) {
                List<String> lines = manager.proposePreemption(redBay, electiveAssignment);
                check("2: proposal mentions the bay being freed", containsText(lines, "Frees"));
            }
        }

        // Test 3: executePreemption refuses to run without an approver or reason
        {
            expectError("3: no approver is refused", () ->
                    manager.executePreemption(redBay, electiveAssignment, "", "reason"));
            expectError("3: no reason is refused", () ->
                    manager.executePreemption(redBay, electiveAssignment, "U001", ""));
        }

        // Test 4: a pause that still leaves a shortage restores the elective case
        {
            // A cardiologist is busy, and cardiology has no cover, so the RED case can't be matched
            board.assignDoctor("U010", "OTHER-PATIENT");
            Patient redCardio = newPatient(patientDAO, SeverityLevel.RED, false, Discipline.CARDIOLOGY);
            MatchResult result = manager.executePreemption(redCardio, electiveAssignment, "U001", "test: restore path");
            check("4: RED case is not matched", !result.isMatched());
            check("4: elective case is active again", containsAssignment(resourceDAO.loadActiveAssignments(), electiveAssignment.getAssignmentId()));
            check("4: elective doctor is busy again on the board", !board.isFree(electiveDoctorId));
            check("4: elective doctor's patient is restored",
                    elective.getId().equals(board.currentPatientOf(electiveDoctorId)));
        }

        // Test 5: a successful pause matches the RED case and pauses the elective case
        {
            MatchResult result = manager.executePreemption(redBay, electiveAssignment, "U001", "test: success path");
            check("5: RED case is matched", result.isMatched());
            if (result.isMatched()) {
                List<Assignment> active = resourceDAO.loadActiveAssignments();
                check("5: RED assignment is active", containsAssignment(active, result.getAssignment().getAssignmentId()));
                check("5: elective case is no longer active", !containsAssignment(active, electiveAssignment.getAssignmentId()));
            }
        }

        finish();
    }

    private static Patient newPatient(PatientDAO dao, SeverityLevel level, boolean surgical, Discipline... disciplines) {
        Patient p = new Patient(dao.nextPatientId(), "Test " + level, level, 50, "test");
        for (Discipline d : disciplines) {
            p.addDiscipline(d);
        }
        p.setSurgical(surgical);
        dao.insertPatient(p);
        return p;
    }

    private static boolean containsPatient(List<Assignment> list, String patientId) {
        for (Assignment a : list) {
            if (a.getPatient() != null && patientId.equals(a.getPatient().getId())) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAssignment(List<Assignment> list, String assignmentId) {
        for (Assignment a : list) {
            if (assignmentId.equals(a.getAssignmentId())) {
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

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (ok) passed++; else failed++;
    }

    private static void finish() {
        System.out.println();
        System.out.println("Passed: " + passed + "   Failed: " + failed);
    }
}
