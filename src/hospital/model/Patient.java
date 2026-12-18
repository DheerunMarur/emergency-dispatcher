package hospital.model;

import java.time.LocalDateTime;
import java.util.*;

public class Patient {
     private final String id;
     private final String name;
     private SeverityLevel colourLevel;
     private int severityScore;
     private String intakeNotes;
     private List<Discipline> requiredDisciplines=new ArrayList<>();
     private List<EquipmentType> requiredEquipment=new ArrayList<>();
     private boolean surgical=false;
     private final LocalDateTime arrivalTime=LocalDateTime.now();
     //again using enum as ensure safe input 
     private patientStatus status=patientStatus.WAITING; //(WAITING, ASSIGNED, IN_TREATMENT, PAUSED, COMPLETED, CANCELLED);
     private boolean vitalsAlertFlag=false;
     public Patient(String id,String name,SeverityLevel colourLevel,int severityScore,String intakeNotes){
        if (colourLevel == null) {
            throw new IllegalArgumentException("Colour level is required.");
        }
        //while taking input we need to validate severity score 
        if (severityScore < 1 || severityScore > 100) {
            throw new IllegalArgumentException("Severity score must be between 1 and 100.");
        }

        this.id = id;
        this.name = name;
        this.colourLevel = colourLevel;
        this.severityScore = severityScore;
        this.intakeNotes = intakeNotes;
     }

     public void addDiscipline(Discipline discipline){
        if (discipline != null && !requiredDisciplines.contains(discipline)) {
            requiredDisciplines.add(discipline);
        }
     }
     public List<Discipline> getRequiredDisciplines() {
        return Collections.unmodifiableList(requiredDisciplines);
    }

     public void addEquipment(EquipmentType equipment) {
        if (equipment != null && !requiredEquipment.contains(equipment)) {
            requiredEquipment.add(equipment);
        }
     }

     public List<EquipmentType> getRequiredEquipment() {
        return Collections.unmodifiableList(requiredEquipment);
     }

     public boolean isSurgical() {
        return surgical;
     }

     public void setSurgical(boolean surgical) {
        this.surgical = surgical;
     }
    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public LocalDateTime getArrivalTime() {
        return arrivalTime;
    }

    public SeverityLevel getColourLevel() {
        return colourLevel;
    }

    public void setColourLevel(SeverityLevel colourLevel) {
        this.colourLevel = colourLevel;
    }

    public int getSeverityScore() {
        return severityScore;
    }

    public void setSeverityScore(int severityScore) {
        if (severityScore < 1 || severityScore > 100) {
            throw new IllegalArgumentException("Severity score must be between 1 and 100.");
        }
        this.severityScore = severityScore;
    }

    public String getIntakeNotes() {
        return intakeNotes;
    }

    public void setIntakeNotes(String intakeNotes) {
        this.intakeNotes = intakeNotes;
    }

    public patientStatus getStatus() {
        return status;
    }

    public void setStatus(patientStatus status) {
        this.status = status;
    }

    public boolean isVitalsAlertFlag() {
        return vitalsAlertFlag;
    }

    public void setVitalsAlertFlag(boolean vitalsAlertFlag) {
        this.vitalsAlertFlag = vitalsAlertFlag;
    }
}