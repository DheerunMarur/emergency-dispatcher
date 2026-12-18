package hospital.model;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class Assignment {

    private final String assignmentId;
    private final Patient patient;
    private Resource bayOrTheatre;
    private final List<Doctor> assignedDoctors;
    private final List<Nurse> assignedNurses;
    private final List<Resource> assignedEquipment;
    private final LocalDateTime startTime;
    private String status;

    public Assignment(String assignmentId, Patient patient, Resource bayOrTheatre) {
        if (assignmentId == null || assignmentId.trim().isEmpty()) {
            throw new IllegalArgumentException("Assignment ID cannot be null or empty.");
        }
        if (patient == null) {
            throw new IllegalArgumentException("Patient cannot be null.");
        }

        this.assignmentId = assignmentId;
        this.patient = patient;
        this.bayOrTheatre = bayOrTheatre;
        this.assignedDoctors = new ArrayList<>();
        this.assignedNurses = new ArrayList<>();
        this.assignedEquipment = new ArrayList<>();
        this.startTime = LocalDateTime.now();
        this.status = "ACTIVE";
    }

    public void addDoctor(Doctor doctor) {
        if (doctor != null && !assignedDoctors.contains(doctor)) {
            assignedDoctors.add(doctor);
        }
    }

    public void addNurse(Nurse nurse) {
        if (nurse != null && !assignedNurses.contains(nurse)) {
            assignedNurses.add(nurse);
        }
    }

    public void addEquipment(Resource equipment) {
        if (equipment != null && !assignedEquipment.contains(equipment)) {
            assignedEquipment.add(equipment);
        } // all adders have same framework
    }

    public String getAssignmentId() {
        return assignmentId;
    }

    public Patient getPatient() {
        return patient;
    }

    public Resource getBayOrTheatre() {
        return bayOrTheatre;
    }

    public void setBayOrTheatre(Resource bayOrTheatre) {
        this.bayOrTheatre = bayOrTheatre;
    }

    public List<Doctor> getAssignedDoctors() {
        return Collections.unmodifiableList(assignedDoctors);
    }

    public List<Nurse> getAssignedNurses() {
        return Collections.unmodifiableList(assignedNurses);
    }

    public List<Resource> getAssignedEquipment() {
        return Collections.unmodifiableList(assignedEquipment);
    }

    public LocalDateTime getStartTime() {
        return startTime;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}