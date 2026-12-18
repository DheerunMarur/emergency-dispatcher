package hospital.service;

import hospital.model.Discipline;
import hospital.model.Doctor;

import java.util.Arrays;
import java.util.List;

/** Simple check program for DoctorBoard. Run it; it prints PASS or FAIL for each check. */
public class DoctorBoardTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        List<Doctor> doctors = Arrays.asList(
            new Doctor("D1", "Asha", "x", true, Discipline.CARDIOLOGY, true),
            new Doctor("D2", "Ravi", "x", true, Discipline.CARDIOLOGY, true),
            new Doctor("D3", "Meena", "x", true, Discipline.NEUROSURGERY, true),
            new Doctor("D4", "Off", "x", true, Discipline.CARDIOLOGY, false) // off duty: must not appear
        );
        DoctorBoard board = new DoctorBoard(doctors);

        check("two free cardiologists on duty", board.freeDoctorsFor(Discipline.CARDIOLOGY).size() == 2);
        check("off-duty doctor excluded", board.snapshot().size() == 3);

        board.assignDoctor("D1", "P100");
        check("assigned doctor is not free", !board.isFree("D1"));
        check("patient recorded", "P100".equals(board.currentPatientOf("D1")));
        check("one cardiologist left free", board.freeDoctorsFor(Discipline.CARDIOLOGY).size() == 1);

        expectError("assigning a busy doctor is refused", () -> board.assignDoctor("D1", "P200"));

        board.freeDoctor("D1");
        check("doctor free again after freeing", board.isFree("D1"));
        check("patient cleared after freeing", board.currentPatientOf("D1") == null);

        expectError("freeing an unassigned doctor is refused", () -> board.freeDoctor("D1"));
        expectError("unknown doctor is refused", () -> board.isFree("NOPE"));

        board.setOnBreak("D2", true);
        check("doctor on break is not free", !board.isFree("D2"));
        board.setOnBreak("D2", false);
        check("doctor back from break is free", board.isFree("D2"));

        expectError("snapshot cannot be changed", () -> board.snapshot().put("X", null));

        System.out.println();
        System.out.println("Passed: " + passed + "   Failed: " + failed);
    }

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (ok) passed++; else failed++;
    }

    private static void expectError(String name, Runnable action) {
        try {
            action.run();
            check(name, false);
        } catch (IllegalStateException | IllegalArgumentException | UnsupportedOperationException e) {
            check(name, true);
        }
    }
}
