package hospital.service;

import hospital.model.Assignment;
import hospital.model.Bay;
import hospital.model.Patient;
import hospital.model.SeverityLevel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Simple check program for MatchResult. Run it; it prints PASS or FAIL for each check. */
public class MatchResultTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        Patient patient = new Patient("P1", "Test Patient", SeverityLevel.RED, 80, "notes");
        Bay bay = new Bay("BAY-1", "Trauma Bay 1");
        Assignment assignment = new Assignment("A1", patient, bay);

        // Successful match without cover
        MatchResult ok = MatchResult.success(assignment, null);
        check("success is matched", ok.isMatched());
        check("success keeps the assignment", ok.getAssignment() == assignment);
        check("success has no shortages", ok.getShortages().isEmpty());
        check("success with null cover list has no cover", !ok.hasCover());

        // Successful match with cover
        MatchResult covered = MatchResult.success(assignment, Arrays.asList("D9"));
        check("cover is recorded", covered.hasCover());
        check("cover doctor ID is kept", covered.getCoverDoctorIds().contains("D9"));

        // Failed match
        MatchResult failed1 = MatchResult.shortage(Arrays.asList("No free ORTHOPAEDICS doctor"));
        check("shortage is not matched", !failed1.isMatched());
        check("shortage has no assignment", failed1.getAssignment() == null);
        check("shortage lists the missing item", failed1.getShortages().size() == 1);
        check("shortage has no cover", !failed1.hasCover());

        // Invalid inputs are refused
        expectError("success with null assignment is refused", () -> MatchResult.success(null, null));
        expectError("shortage with empty list is refused", () -> MatchResult.shortage(new ArrayList<>()));
        expectError("shortage with null list is refused", () -> MatchResult.shortage(null));

        // Results cannot be changed from outside
        expectError("shortage list cannot be changed", () -> failed1.getShortages().add("X"));
        expectError("cover list cannot be changed", () -> covered.getCoverDoctorIds().add("X"));

        // Changing the input list afterwards does not change the result
        List<String> input = new ArrayList<>(Arrays.asList("No free Ventilator"));
        MatchResult copied = MatchResult.shortage(input);
        input.add("No free Monitor");
        check("result is independent of the input list", copied.getShortages().size() == 1);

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
