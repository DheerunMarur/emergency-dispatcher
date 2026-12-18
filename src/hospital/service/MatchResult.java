package hospital.service;

import hospital.model.Assignment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The outcome of checking whether a patient can be treated.
 * A successful result carries the Assignment and any cover doctor IDs.
 * A failed result carries a list of every missing item.
 * This class only reports; it never changes any resource or doctor status.
 */
public class MatchResult {

    private final boolean matched;
    private final Assignment assignment;
    private final List<String> shortages;
    private final List<String> coverDoctorIds;

    private MatchResult(boolean matched, Assignment assignment,
                        List<String> shortages, List<String> coverDoctorIds) {
        this.matched = matched;
        this.assignment = assignment;
        this.shortages = Collections.unmodifiableList(new ArrayList<>(shortages));
        this.coverDoctorIds = Collections.unmodifiableList(new ArrayList<>(coverDoctorIds));
    }

    /** A complete match. coverDoctorIds may be empty if no cover was used. */
    public static MatchResult success(Assignment assignment, List<String> coverDoctorIds) {
        if (assignment == null) {
            throw new IllegalArgumentException("A successful match needs an assignment.");
        }
        List<String> covers = coverDoctorIds == null ? new ArrayList<>() : coverDoctorIds;
        return new MatchResult(true, assignment, new ArrayList<>(), covers);
    }

    /** A failed match. missingItems must name at least one missing item. */
    public static MatchResult shortage(List<String> missingItems) {
        if (missingItems == null || missingItems.isEmpty()) {
            throw new IllegalArgumentException("A shortage result must name at least one missing item.");
        }
        return new MatchResult(false, null, missingItems, new ArrayList<>());
    }

    public boolean isMatched() {
        return matched;
    }

    /** The assignment, or null if the match failed. */
    public Assignment getAssignment() {
        return assignment;
    }

    /** Each missing item as a readable line, e.g. "No free ORTHOPAEDICS doctor". Empty if matched. */
    public List<String> getShortages() {
        return shortages;
    }

    /** IDs of doctors covering a discipline outside their own. Empty if no cover was used. */
    public List<String> getCoverDoctorIds() {
        return coverDoctorIds;
    }

    public boolean hasCover() {
        return !coverDoctorIds.isEmpty();
    }
}
