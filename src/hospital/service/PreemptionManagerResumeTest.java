package hospital.service;

import hospital.data.ConfigManager;
import hospital.data.PatientDAO;
import hospital.data.ResourceDAO;
import hospital.model.Assignment;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.Nurse;
import hospital.model.Patient;
import hospital.model.Resource;
import hospital.model.ResourceStatus;
import hospital.model.SeverityLevel;
import hospital.model.patientStatus;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Tests resume, end-treatment and re-triage (TC17 to TC19) against hospital.db.
 * THIS TEST CHANGES THE DATABASE. Run it only on a copy of the project.
 * It refuses to run unless you pass --test-copy.
 *
 * Run from the copy's EmergencyDispatcher folder, after a fresh copy of hospital.db:
 *   java -cp out;lib\sqlite-jdbc.jar hospital.service.PreemptionManagerResumeTest --test-copy
 */
public class PreemptionManagerResumeTest {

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

        // Stop early if the database has leftovers from earlier runs
        if (!databaseIsClean(resourceDAO)) {
            System.out.println("STOPPED: hospital.db in this folder is not clean.");
            System.out.println("Some doctors, nurses or resources are busy, or cases are still active.");
            System.out.println("Copy a fresh hospital.db from the main project folder, then run again.");
            System.exit(2);
        }

        // ---------- TC17: a nurse is busy, so resume needs the nurse left out ----------
        {
            Setup s = new Setup(resourceDAO, patientDAO);
            Assignment paused = s.electiveThenPause("TC17 elective");
            Nurse nurse = paused.getAssignedNurses().get(0);
            resourceDAO.updateStaffStatus(nurse.getuserId(), ResourceStatus.OCCUPIED, "OTHER-CASE");

            PreemptionManager.ResumeCheck check = s.manager.checkResume(paused);
            check("TC17: busy nurse is listed as in use", check.getMissingKeys().contains("NURSE:" + nurse.getuserId()));
            check("TC17: case is not fully free", !check.isFullyFree());

            MatchResult refused = s.manager.resume(paused, "U-TEST", "test: nurse busy", new HashSet<>());
            check("TC17: resume is refused while nurse is busy", !refused.isMatched());
            check("TC17: refusal names the nurse", containsText(refused.getShortages(), "Nurse"));

            Set<String> skip = new HashSet<>(Collections.singletonList("NURSE:" + nurse.getuserId()));
            MatchResult resumed = s.manager.resume(paused, "U-TEST", "test: leave nurse out", skip);
            check("TC17: resume succeeds with the nurse left out", resumed.isMatched());
            if (resumed.isMatched()) {
                check("TC17: resumed case does not include the busy nurse",
                        resumed.getAssignment().getAssignedNurses().isEmpty());
                check("TC17: resumed case keeps its bay",
                        resumed.getAssignment().getBayOrTheatre() != null);
                check("TC17: old paused case is marked RESUMED",
                        !containsAssignment(resourceDAO.loadActiveAssignments(), paused.getAssignmentId()));
                // cleanup so the next test starts with the doctors and nurse free
                Assignment done = resumed.getAssignment();
                resourceDAO.updateAssignmentStatus(done.getAssignmentId(), "COMPLETED");
                for (Doctor d : done.getAssignedDoctors()) {
                    if (s.board.currentPatientOf(d.getuserId()) != null) {
                        s.board.freeDoctor(d.getuserId());
                    }
                }
            }
            resourceDAO.updateStaffStatus(nurse.getuserId(), ResourceStatus.AVAILABLE, null);
        }

        // ---------- TC18: the bay is in use, so resume is refused and cannot be skipped ----------
        {
            Setup s = new Setup(resourceDAO, patientDAO);
            Assignment paused = s.electiveThenPause("TC18 elective");
            resourceDAO.updateResourceStatus(paused.getBayOrTheatre().getResourceId(),
                    ResourceStatus.OCCUPIED, "OTHER-CASE");

            Set<String> skipBay = new HashSet<>();
            skipBay.add("SPACE:" + paused.getBayOrTheatre().getResourceId());
            MatchResult refused = s.manager.resume(paused, "U-TEST", "test: bay busy", skipBay);
            check("TC18: resume is refused when the bay is in use", !refused.isMatched());
            check("TC18: the bay cannot be left out", containsText(refused.getShortages(), "bay or theatre"));
            // cleanup so the bay is free for later tests
            resourceDAO.updateResourceStatus(paused.getBayOrTheatre().getResourceId(),
                    ResourceStatus.AVAILABLE, null);
        }

        // ---------- TC19: finish a RED treatment and re-triage to YELLOW ----------
        {
            Setup s = new Setup(resourceDAO, patientDAO);
            Patient red = s.newPatient(SeverityLevel.RED, false, Discipline.EMERGENCY_MEDICINE);
            MatchResult matched = s.matcher.findMatch(red);
            check("TC19: RED patient is matched", matched.isMatched());
            if (matched.isMatched()) {
                Assignment active = matched.getAssignment();
                resourceDAO.saveAssignment(active);
                for (Doctor d : active.getAssignedDoctors()) {
                    s.board.assignDoctor(d.getuserId(), red.getId());
                }

                Patient back = s.manager.retriage(active, SeverityLevel.YELLOW, "U-TEST", "test: retriage");
                check("TC19: re-triage returns the patient", back != null && back.getId().equals(red.getId()));

                Patient stored = patientDAO.findById(red.getId());
                check("TC19: colour is saved as YELLOW", stored != null && stored.getColourLevel() == SeverityLevel.YELLOW);
                check("TC19: patient is WAITING again", stored != null && stored.getStatus() == patientStatus.WAITING);
                check("TC19: bay is released",
                        resourceDAO.findResourceById(active.getBayOrTheatre().getResourceId()).isAvailable());
                check("TC19: old case is no longer active",
                        !containsAssignment(resourceDAO.loadActiveAssignments(), active.getAssignmentId()));
            }
        }

        System.out.println();
        System.out.println("Passed: " + passed + "   Failed: " + failed);
    }

    /** Shared setup: one elective patient, matched, saved, and available for pausing. */
    private static class Setup {
        final ResourceDAO resourceDAO;
        final PatientDAO patientDAO;
        final DoctorBoard board;
        final ResourceMatcher matcher;
        final PreemptionManager manager;

        Setup(ResourceDAO resourceDAO, PatientDAO patientDAO) {
            this.resourceDAO = resourceDAO;
            this.patientDAO = patientDAO;
            this.board = new DoctorBoard(resourceDAO.loadAllDoctors());
            this.matcher = new ResourceMatcher(resourceDAO, board);
            this.manager = new PreemptionManager(resourceDAO, patientDAO, board, matcher);
        }

        Patient newPatient(SeverityLevel level, boolean surgical, Discipline... disciplines) {
            Patient p = new Patient(patientDAO.nextPatientId(), "Test " + level, level, 50, "test");
            for (Discipline d : disciplines) {
                p.addDiscipline(d);
            }
            p.setSurgical(surgical);
            patientDAO.insertPatient(p);
            return p;
        }

        /** Creates a GREEN elective case, saves it, then pauses it the way PreemptionManager does. */
        Assignment electiveThenPause(String label) {
            Patient elective = newPatient(SeverityLevel.GREEN, false, Discipline.EMERGENCY_MEDICINE);
            MatchResult result = matcher.findMatch(elective);
            if (!result.isMatched()) {
                throw new IllegalStateException(label + ": could not match the elective case");
            }
            Assignment a = result.getAssignment();
            resourceDAO.saveAssignment(a);
            for (Doctor d : a.getAssignedDoctors()) {
                board.assignDoctor(d.getuserId(), elective.getId());
            }
            resourceDAO.updateAssignmentStatus(a.getAssignmentId(), "PAUSED");
            for (Doctor d : a.getAssignedDoctors()) {
                if (elective.getId().equals(board.currentPatientOf(d.getuserId()))) {
                    board.freeDoctor(d.getuserId());
                }
            }
            patientDAO.updateStatus(elective.getId(), patientStatus.PAUSED);
            return a;
        }
    }

    /** True only if every staff member and resource is free and no case is active. */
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

    private static boolean containsText(java.util.List<String> lines, String text) {
        for (String line : lines) {
            if (line.contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAssignment(java.util.List<Assignment> list, String assignmentId) {
        for (Assignment a : list) {
            if (assignmentId.equals(a.getAssignmentId())) {
                return true;
            }
        }
        return false;
    }

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (ok) passed++; else failed++;
    }
}
