package hospital.service;

import hospital.data.ConfigManager;
import hospital.data.ResourceDAO;
import hospital.model.Assignment;
import hospital.model.Discipline;
import hospital.model.EquipmentType;
import hospital.model.Patient;
import hospital.model.SeverityLevel;

/**
 * Checks ResourceMatcher against the real hospital.db, read-only.
 * Run from the EmergencyDispatcher folder (where hospital.db and config.properties are).
 * The seeded doctors are used: U006 Emergency Medicine, U008 Orthopaedics, U010 Cardiology.
 * Cover tests need this line in config.properties:  cover.ORTHOPAEDICS=EMERGENCY_MEDICINE
 */
public class ResourceMatcherTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        ConfigManager.loadConfig("config.properties");
        ResourceDAO dao = new ResourceDAO();

        // Basic success: one emergency doctor, a bay, a nurse
        {
            DoctorBoard board = new DoctorBoard(dao.loadAllDoctors());
            ResourceMatcher matcher = new ResourceMatcher(dao, board);
            Patient p = patient(false, Discipline.EMERGENCY_MEDICINE);
            MatchResult r = matcher.findMatch(p);
            check("basic patient is matched", r.isMatched());
            if (r.isMatched()) {
                Assignment a = r.getAssignment();
                check("basic match uses a trauma bay", a.getBayOrTheatre().getType().equals("BAY"));
                check("basic match has one doctor", a.getAssignedDoctors().size() == 1);
                check("basic match has one nurse", a.getAssignedNurses().size() == 1);
                check("basic match has no cover", !r.hasCover());
            }
            check("matching does not occupy the doctor", board.isFree("U006"));
        }

        // Equipment: ventilator is found when the patient needs one
        {
            DoctorBoard board = new DoctorBoard(dao.loadAllDoctors());
            ResourceMatcher matcher = new ResourceMatcher(dao, board);
            Patient p = patient(false, Discipline.EMERGENCY_MEDICINE);
            p.addEquipment(EquipmentType.VENTILATOR);
            MatchResult r = matcher.findMatch(p);
            check("ventilator patient is matched", r.isMatched());
            if (r.isMatched()) {
                check("ventilator is in the assignment", r.getAssignment().getAssignedEquipment().size() == 1);
            }
        }

        // Surgical patient gets a theatre, not a bay
        {
            DoctorBoard board = new DoctorBoard(dao.loadAllDoctors());
            ResourceMatcher matcher = new ResourceMatcher(dao, board);
            Patient p = patient(true, Discipline.GENERAL_SURGERY);
            MatchResult r = matcher.findMatch(p);
            check("surgical patient is matched", r.isMatched());
            if (r.isMatched()) {
                check("surgical match uses a theatre", r.getAssignment().getBayOrTheatre().getType().equals("THEATRE"));
            }
        }

        // TC6: no free cardiologist, no cover rule for cardiology -> shortage
        {
            DoctorBoard board = new DoctorBoard(dao.loadAllDoctors());
            board.assignDoctor("U010", "OTHER-PATIENT");
            ResourceMatcher matcher = new ResourceMatcher(dao, board);
            MatchResult r = matcher.findMatch(patient(false, Discipline.CARDIOLOGY));
            check("TC6: busy cardiologist gives a shortage", !r.isMatched());
            check("TC6: shortage names CARDIOLOGY", containsText(r.getShortages(), "CARDIOLOGY"));
        }

        // TC15: non-surgical ortho patient, ortho doctor busy -> emergency doctor covers after proposal
        {
            DoctorBoard board = new DoctorBoard(dao.loadAllDoctors());
            board.assignDoctor("U008", "OTHER-PATIENT");
            ResourceMatcher matcher = new ResourceMatcher(dao, board);
            MatchResult r = matcher.findMatch(patient(false, Discipline.ORTHOPAEDICS));
            check("TC15: cover is proposed and matched", r.isMatched());
            check("TC15: the match is marked as cover", r.hasCover());
            check("TC15: cover doctor is the emergency doctor", r.getCoverDoctorIds().contains("U006"));
            check("TC15: matching does not occupy the cover doctor", board.isFree("U006"));
        }

        // TC16: surgical ortho patient, ortho doctor busy -> cover refused
        {
            DoctorBoard board = new DoctorBoard(dao.loadAllDoctors());
            board.assignDoctor("U008", "OTHER-PATIENT");
            ResourceMatcher matcher = new ResourceMatcher(dao, board);
            MatchResult r = matcher.findMatch(patient(true, Discipline.ORTHOPAEDICS));
            check("TC16: surgical ortho with no surgeon gives a shortage", !r.isMatched());
            check("TC16: shortage says cover cannot be used", containsText(r.getShortages(), "surgical"));
        }

        System.out.println();
        System.out.println("Passed: " + passed + "   Failed: " + failed);
    }

    private static Patient patient(boolean surgical, Discipline... disciplines) {
        Patient p = new Patient("P-TEST", "Test Patient", SeverityLevel.RED, 80, "test");
        for (Discipline d : disciplines) {
            p.addDiscipline(d);
        }
        p.setSurgical(surgical);
        return p;
    }

    private static boolean containsText(java.util.List<String> lines, String text) {
        for (String line : lines) {
            if (line.contains(text)) {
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
