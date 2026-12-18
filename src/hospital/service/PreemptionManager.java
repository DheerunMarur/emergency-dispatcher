package hospital.service;

import hospital.data.AuditLogger;
import hospital.data.PatientDAO;
import hospital.data.ResourceDAO;
import hospital.model.Assignment;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.EquipmentType;
import hospital.model.Nurse;
import hospital.model.Patient;
import hospital.model.Resource;
import hospital.model.ResourceStatus;
import hospital.model.SeverityLevel;
import hospital.model.patientStatus;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Level-One (RED) pre-emption. When a RED patient cannot be matched, this class:
 *  1. finds elective (non-RED) assignments that hold something the RED patient needs,
 *  2. describes what a pause would free (no change),
 *  3. on coordinator approval, pauses the elective case, re-runs the match,
 *     and either saves the RED case or restores the elective case.
 * Nothing is paused unless executePreemption is called with an approver and a reason.
 */
public class PreemptionManager {

    private final ResourceDAO resourceDAO;
    private final PatientDAO patientDAO;
    private final DoctorBoard doctorBoard;
    private final ResourceMatcher matcher;

    public PreemptionManager(ResourceDAO resourceDAO, PatientDAO patientDAO,
                             DoctorBoard doctorBoard, ResourceMatcher matcher) {
        if (resourceDAO == null || patientDAO == null || doctorBoard == null || matcher == null) {
            throw new IllegalArgumentException("All dependencies are required.");
        }
        this.resourceDAO = resourceDAO;
        this.patientDAO = patientDAO;
        this.doctorBoard = doctorBoard;
        this.matcher = matcher;
    }

    /**
     * Elective assignments (patient not RED) that hold a space, doctor or equipment
     * the RED patient needs. Read-only.
     */
    public List<Assignment> findCandidates(Patient redPatient) {
        requireRed(redPatient);
        List<Assignment> candidates = new ArrayList<>();
        for (Assignment a : resourceDAO.loadActiveAssignments()) {
            Patient other = a.getPatient();
            if (other == null || other.getColourLevel() == SeverityLevel.RED) {
                continue; // never pause another RED case
            }
            if (holdsSameSpace(a, redPatient) || holdsNeededDoctor(a, redPatient)
                    || holdsNeededEquipment(a, redPatient)) {
                candidates.add(a);
            }
        }
        return candidates;
    }

    /** Describes what pausing this assignment would free. Read-only. */
    public List<String> proposePreemption(Patient redPatient, Assignment candidate) {
        requireRed(redPatient);
        List<String> lines = new ArrayList<>();
        lines.add("Pause elective patient " + candidate.getPatient().getId()
                + " (" + candidate.getPatient().getName() + ").");
        if (candidate.getBayOrTheatre() != null) {
            lines.add("Frees " + candidate.getBayOrTheatre().getName() + ".");
        }
        for (Doctor d : candidate.getAssignedDoctors()) {
            lines.add("Frees doctor " + d.getuserId() + " (" + d.getDiscipline() + ").");
        }
        for (Resource r : candidate.getAssignedEquipment()) {
            lines.add("Frees " + r.getName() + " " + r.getResourceId() + ".");
        }
        lines.add("Nurses assigned to this case are also freed.");
        return lines;
    }

    /**
     * Pauses the elective case, tries to match the RED patient, and either saves the RED
     * assignment or restores the elective case. Returns the RED patient's result.
     */
    public MatchResult executePreemption(Patient redPatient, Assignment candidate,
                                         String approverId, String reason) {
        requireRed(redPatient);
        if (candidate == null) {
            throw new IllegalArgumentException("No elective assignment selected.");
        }
        if (approverId == null || approverId.trim().isEmpty()) {
            throw new IllegalArgumentException("An approver is required.");
        }
        if (reason == null || reason.trim().isEmpty()) {
            throw new IllegalArgumentException("A reason is required.");
        }

        // Claim the RED patient first, so two windows cannot pre-empt for the same patient.
        if (!patientDAO.claimWaiting(redPatient.getId())) {
            throw new IllegalStateException(redPatient.getId() + " was already taken by another user.");
        }

        Patient elective = candidate.getPatient();
        resourceDAO.updateAssignmentStatus(candidate.getAssignmentId(), "PAUSED"); // frees bays, equipment, staff in the DB
        patientDAO.updateStatus(elective.getId(), patientStatus.PAUSED);
        freeBoardDoctors(candidate);
        AuditLogger.log(approverId, "PREEMPT_PAUSE",
                "Paused " + elective.getId() + " for RED " + redPatient.getId() + ". Reason: " + reason);

        List<Doctor> redDoctors = new ArrayList<>();
        try {
            MatchResult result = matcher.findMatch(redPatient);
            if (!result.isMatched()) {
                restore(candidate, approverId, "Pre-emption for " + redPatient.getId() + " failed to match");
                patientDAO.updateStatus(redPatient.getId(), patientStatus.WAITING);
                return result;
            }
            resourceDAO.saveAssignment(result.getAssignment());
            for (Doctor d : result.getAssignment().getAssignedDoctors()) {
                doctorBoard.assignDoctor(d.getuserId(), redPatient.getId());
                redDoctors.add(d);
            }
            patientDAO.updateStatus(redPatient.getId(), patientStatus.ASSIGNED);
            AuditLogger.log(approverId, "PREEMPT_ASSIGN",
                    "RED " + redPatient.getId() + " assigned " + result.getAssignment().getAssignmentId());
            return result;
        } catch (RuntimeException e) {
            for (Doctor d : redDoctors) {
                try {
                    doctorBoard.freeDoctor(d.getuserId());
                } catch (RuntimeException ignored) {
                    // already released
                }
            }
            restore(candidate, approverId, "Pre-emption error: " + e.getMessage());
            patientDAO.updateStatus(redPatient.getId(), patientStatus.WAITING);
            throw e;
        }
    }

    /**
     * Undoes a pause: re-occupies the elective case's resources and staff in the DB,
     * re-assigns its doctors on the board, and sets it back to ACTIVE and ASSIGNED.
     */
    public void restore(Assignment candidate, String approverId, String reason) {
        Patient elective = candidate.getPatient();
        String id = candidate.getAssignmentId();

        resourceDAO.updateAssignmentStatus(id, "ACTIVE"); // does not re-claim resources, so do that below
        if (candidate.getBayOrTheatre() != null) {
            resourceDAO.updateResourceStatus(candidate.getBayOrTheatre().getResourceId(), ResourceStatus.OCCUPIED, id);
        }
        for (Resource r : candidate.getAssignedEquipment()) {
            resourceDAO.updateResourceStatus(r.getResourceId(), ResourceStatus.OCCUPIED, id);
        }
        for (Nurse n : candidate.getAssignedNurses()) {
            resourceDAO.updateStaffStatus(n.getuserId(), ResourceStatus.OCCUPIED, id);
        }
        for (Doctor d : candidate.getAssignedDoctors()) {
            resourceDAO.updateStaffStatus(d.getuserId(), ResourceStatus.OCCUPIED, id);
            if (doctorBoard.isFree(d.getuserId())) {
                doctorBoard.assignDoctor(d.getuserId(), elective.getId());
            }
        }
        patientDAO.updateStatus(elective.getId(), patientStatus.ASSIGNED);
        AuditLogger.log(approverId, "PREEMPT_RESTORE", elective.getId() + ": " + reason);
    }

    // ---- helpers ----

    private void freeBoardDoctors(Assignment candidate) {
        for (Doctor d : candidate.getAssignedDoctors()) {
            String id = d.getuserId();
            if (!doctorBoard.isFree(id) && candidate.getPatient().getId().equals(doctorBoard.currentPatientOf(id))) {
                doctorBoard.freeDoctor(id);
            }
        }
    }

    private boolean holdsSameSpace(Assignment a, Patient red) {
        Resource space = a.getBayOrTheatre();
        if (space == null) {
            return false;
        }
        String needed = red.isSurgical() ? "THEATRE" : "BAY";
        return needed.equals(space.getType());
    }

    private boolean holdsNeededDoctor(Assignment a, Patient red) {
        for (Doctor d : a.getAssignedDoctors()) {
            if (red.getRequiredDisciplines().contains(d.getDiscipline())) {
                return true;
            }
        }
        return false;
    }

    private boolean holdsNeededEquipment(Assignment a, Patient red) {
        for (Resource r : a.getAssignedEquipment()) {
            for (EquipmentType type : red.getRequiredEquipment()) {
                if (type.matches(r.getName())) {
                    return true;
                }
            }
        }
        return false;
    }

    private void requireRed(Patient p) {
        if (p == null || p.getColourLevel() != SeverityLevel.RED) {
            throw new IllegalArgumentException("Pre-emption is only for RED (level-one) patients.");
        }
    }

    // ================= RESUME, END AND RE-TRIAGE =================

    /** Result of checking a paused case: what can be used now and what cannot. */
    public static class ResumeCheck {
        private final List<String> freeLines = new ArrayList<>();
        private final List<String> missingLines = new ArrayList<>();
        private final List<String> missingKeys = new ArrayList<>();
        private final List<Doctor> freeDoctors = new ArrayList<>();
        private final List<Nurse> freeNurses = new ArrayList<>();
        private final List<Resource> freeItems = new ArrayList<>();
        private Resource space;

        public List<String> getFreeLines() { return freeLines; }
        public List<String> getMissingLines() { return missingLines; }
        /** Keys the user can pick to skip, e.g. "DOCTOR:U006", "NURSE:U020", "ITEM:VEN-01". */
        public List<String> getMissingKeys() { return missingKeys; }
        public boolean isFullyFree() { return missingLines.isEmpty(); }
    }

    /** Lists what in a paused case is free now and what is not. Changes nothing. */
    public ResumeCheck checkResume(Assignment paused) {
        if (paused == null) {
            throw new IllegalArgumentException("No paused case selected.");
        }
        ResumeCheck check = new ResumeCheck();

        Resource space = paused.getBayOrTheatre();
        if (space != null) {
            Resource now = resourceDAO.findResourceById(space.getResourceId());
            if (now != null && now.isAvailable()) {
                check.space = now;
                check.freeLines.add("Space: " + now.getName() + " is free");
            } else {
                check.space = null;
                check.missingLines.add("Space: " + space.getName() + " is in use");
                check.missingKeys.add("SPACE:" + space.getResourceId());
            }
        }

        for (Doctor d : paused.getAssignedDoctors()) {
            if (doctorBoard.isFree(d.getuserId())) {
                check.freeDoctors.add(d);
                check.freeLines.add("Doctor: " + d.getusername() + " (" + d.getDiscipline() + ") is free");
            } else {
                check.missingLines.add("Doctor: " + d.getusername() + " (" + d.getDiscipline() + ") is busy");
                check.missingKeys.add("DOCTOR:" + d.getuserId());
            }
        }

        for (Nurse n : paused.getAssignedNurses()) {
            if (resourceDAO.getStaffStatus(n.getuserId()) == ResourceStatus.AVAILABLE) {
                check.freeNurses.add(n);
                check.freeLines.add("Nurse: " + n.getusername() + " is free");
            } else {
                check.missingLines.add("Nurse: " + n.getusername() + " is busy");
                check.missingKeys.add("NURSE:" + n.getuserId());
            }
        }

        for (Resource r : paused.getAssignedEquipment()) {
            Resource now = resourceDAO.findResourceById(r.getResourceId());
            if (now != null && now.isAvailable()) {
                check.freeItems.add(now);
                check.freeLines.add("Equipment: " + now.getName() + " is free");
            } else {
                check.missingLines.add("Equipment: " + r.getName() + " is in use");
                check.missingKeys.add("ITEM:" + r.getResourceId());
            }
        }
        return check;
    }

    /**
     * Resumes a paused case with the items that are free. Items that are in use can be left
     * out only if the user names them in skipKeys (keys come from checkResume). A bay or theatre
     * cannot be left out. Creates a new assignment and marks the old one RESUMED.
     */
    public MatchResult resume(Assignment paused, String userId, String reason, Set<String> skipKeys) {
        requireText(userId, "A user is required.");
        requireText(reason, "A reason is required.");
        if (paused == null) {
            throw new IllegalArgumentException("No paused case selected.");
        }
        Set<String> skip = skipKeys == null ? new HashSet<>() : skipKeys;
        ResumeCheck check = checkResume(paused);

        if (check.space == null) {
            return MatchResult.shortage(java.util.Collections.singletonList(
                    "The bay or theatre is in use. A case cannot resume without its bay or theatre."));
        }
        // Any missing item the user did not choose to skip blocks the resume
        List<String> unresolved = new ArrayList<>();
        for (int i = 0; i < check.missingKeys.size(); i++) {
            if (!skip.contains(check.missingKeys.get(i))) {
                unresolved.add(check.missingLines.get(i) + " (skip it or wait)");
            }
        }
        if (!unresolved.isEmpty()) {
            return MatchResult.shortage(unresolved);
        }

        Patient patient = paused.getPatient();
        Assignment resumed = new Assignment(resourceDAO.nextAssignmentId(), patient, check.space);
        for (Doctor d : check.freeDoctors) resumed.addDoctor(d);
        for (Nurse n : check.freeNurses) resumed.addNurse(n);
        for (Resource r : check.freeItems) resumed.addEquipment(r);

        List<String> skippedLines = new ArrayList<>();
        for (int i = 0; i < check.missingKeys.size(); i++) {
            skippedLines.add(check.missingLines.get(i));
        }

        try {
            // Claim the resources first; if this fails, the paused case is untouched
            resourceDAO.saveAssignment(resumed);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Resume failed; the paused case is unchanged: " + e.getMessage(), e);
        }
        resourceDAO.updateAssignmentStatus(paused.getAssignmentId(), "RESUMED");
        for (Doctor d : resumed.getAssignedDoctors()) {
            doctorBoard.assignDoctor(d.getuserId(), patient.getId());
        }
        patientDAO.updateStatus(patient.getId(), patientStatus.ASSIGNED);

        String skippedText = skippedLines.isEmpty() ? "nothing skipped" : "skipped: " + skippedLines;
        AuditLogger.log(userId, "RESUME",
                patient.getId() + " resumed as " + resumed.getAssignmentId() + " (" + skippedText + "). Reason: " + reason);
        return MatchResult.success(resumed, new ArrayList<>());
    }

    /**
     * Ends a treatment: frees the bay, staff and equipment and marks the case COMPLETED.
     */
    public void endTreatment(Assignment active, String userId, String reason) {
        requireText(userId, "A user is required.");
        requireText(reason, "A reason is required.");
        if (active == null) {
            throw new IllegalArgumentException("No active case selected.");
        }
        Patient patient = active.getPatient();
        resourceDAO.updateAssignmentStatus(active.getAssignmentId(), "COMPLETED");
        freeBoardDoctors(active);
        patientDAO.updateStatus(patient.getId(), patientStatus.COMPLETED);
        AuditLogger.log(userId, "TREATMENT_ENDED",
                patient.getId() + " treatment ended. Reason: " + reason);
    }

    /**
     * Ends the current treatment and gives the patient a new colour (YELLOW or GREEN).
     * The patient goes back to WAITING, and the caller must add them back to the queue.
     * Returns the patient so the caller can do that.
     */
    public Patient retriage(Assignment active, SeverityLevel newColour, String userId, String reason) {
        requireText(userId, "A user is required.");
        requireText(reason, "A reason is required.");
        if (active == null) {
            throw new IllegalArgumentException("No active case selected.");
        }
        if (newColour == null) {
            throw new IllegalArgumentException("A new colour is required. Use endTreatment to finish.");
        }
        Patient patient = active.getPatient();
        SeverityLevel old = patient.getColourLevel();
        resourceDAO.updateAssignmentStatus(active.getAssignmentId(), "COMPLETED");
        freeBoardDoctors(active);
        patient.setColourLevel(newColour);
        patientDAO.updatePatient(patient);
        patientDAO.updateStatus(patient.getId(), patientStatus.WAITING);
        AuditLogger.log(userId, "RETRIAGE",
                patient.getId() + " colour " + old + " -> " + newColour + ". Reason: " + reason);
        return patient;
    }

    private void requireText(String text, String message) {
        if (text == null || text.trim().isEmpty()) {
            throw new IllegalArgumentException(message);
        }
    }
}
