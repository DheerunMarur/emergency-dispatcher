package hospital.service;

import hospital.data.AuditLogger;
import hospital.data.PatientDAO;
import hospital.data.ResourceDAO;
import hospital.model.Assignment;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.EquipmentType;
import hospital.model.Patient;
import hospital.model.PriorityQueueManager;
import hospital.model.SeverityLevel;
import hospital.model.patientStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * The rules for registering, dispatching and ending treatment. Used by the server, so every window
 * goes through the same code. Every claim is a conditional database write, so two callers cannot
 * take the same patient, doctor or resource.
 */
public class DispatchService {

    private final PatientDAO patientDAO;
    private final ResourceDAO resourceDAO;
    private final DoctorBoard doctorBoard;
    private final PriorityQueueManager queue;
    private final ResourceMatcher matcher;
    private final PreemptionManager preemption;

    public DispatchService(PatientDAO patientDAO, ResourceDAO resourceDAO, DoctorBoard doctorBoard,
                           PriorityQueueManager queue, ResourceMatcher matcher, PreemptionManager preemption) {
        this.patientDAO = patientDAO;
        this.resourceDAO = resourceDAO;
        this.doctorBoard = doctorBoard;
        this.queue = queue;
        this.matcher = matcher;
        this.preemption = preemption;
    }

    /** Registers a new WAITING patient. */
    public Patient register(String name, SeverityLevel colour, int score, String notes,
                            List<Discipline> disciplines, List<EquipmentType> equipment,
                            boolean surgical, String userId) {
        Patient patient = new Patient(patientDAO.nextPatientId(), name, colour, score, notes);
        for (Discipline d : disciplines) {
            patient.addDiscipline(d);
        }
        for (EquipmentType t : equipment) {
            patient.addEquipment(t);
        }
        patient.setSurgical(surgical);
        patientDAO.insertPatient(patient);
        AuditLogger.log(userId, "PATIENT_REGISTERED",
                patient.getId() + " " + name + " triaged " + colour + " score " + score);
        return patient;
    }

    /** Matches a patient across the whole hospital. Changes nothing. */
    public MatchResult match(Patient patient) {
        return matcher.findMatch(patient);
    }

    /** Matches a patient for one doctor who accepts them personally. Changes nothing. */
    public MatchResult matchForDoctor(Patient patient, Doctor doctor) {
        return matcher.findMatchForDoctor(patient, doctor);
    }

    /**
     * Saves a successful match: claims the patient, the doctors and the resources.
     * If any claim fails, everything already claimed is released.
     */
    public void save(Patient patient, MatchResult result, String userId) {
        if (!result.isMatched()) {
            throw new IllegalStateException("No complete match to save.");
        }
        Assignment a = result.getAssignment();
        if (!patientDAO.claimWaiting(patient.getId())) {
            throw new IllegalStateException(patient.getId() + " was already taken by another user.");
        }
        List<Doctor> claimed = new ArrayList<>();
        try {
            for (Doctor d : a.getAssignedDoctors()) {
                doctorBoard.assignDoctor(d.getuserId(), patient.getId());
                claimed.add(d);
            }
            resourceDAO.saveAssignment(a);
        } catch (RuntimeException ex) {
            releaseClaims(claimed, patient);
            throw ex;
        }
        patient.setStatus(patientStatus.ASSIGNED);
        queue.removePatient(patient);
        AuditLogger.log(userId, "DISPATCH", patient.getId() + " assigned " + a.getAssignmentId()
                + (result.hasCover() ? " using cover doctor(s) " + result.getCoverDoctorIds() : ""));
    }

    /** Ends a treatment: frees the bay, staff, equipment and doctors. */
    public void endTreatment(Assignment active, String userId, String reason) {
        preemption.endTreatment(active, userId, reason);
    }

    /** Undoes a partial claim so nothing stays half-claimed. */
    private void releaseClaims(List<Doctor> claimed, Patient patient) {
        for (Doctor d : claimed) {
            try {
                doctorBoard.freeDoctor(d.getuserId());
            } catch (RuntimeException ignored) {
                // already released
            }
        }
        patientDAO.updateStatus(patient.getId(), patientStatus.WAITING);
    }
}
