package hospital.service;

import hospital.data.ConfigManager;
import hospital.data.ResourceDAO;
import hospital.model.Assignment;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.EquipmentType;
import hospital.model.Nurse;
import hospital.model.Patient;
import hospital.model.Resource;
import hospital.model.ResourceStatus;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Checks whether everything a patient needs is free: a bay or theatre, a doctor for
 * each discipline (or an approved cover doctor for non-surgical care), nurses and equipment.
 * This class only reads. It never changes a status and never saves anything.
 * Saving happens later, after the coordinator confirms, through ResourceDAO.saveAssignment.
 */
public class ResourceMatcher {

    private final ResourceDAO resourceDAO;
    private final DoctorBoard doctorBoard;

    public ResourceMatcher(ResourceDAO resourceDAO, DoctorBoard doctorBoard) {
        if (resourceDAO == null || doctorBoard == null) {
            throw new IllegalArgumentException("ResourceDAO and DoctorBoard are required.");
        }
        this.resourceDAO = resourceDAO;
        this.doctorBoard = doctorBoard;
    }

    /** Returns a complete match, or a shortage listing every missing item. Changes nothing. */
    public MatchResult findMatch(Patient patient) {
        if (patient == null) {
            throw new IllegalArgumentException("Patient cannot be null.");
        }

        List<String> shortages = new ArrayList<>();
        List<String> coverDoctorIds = new ArrayList<>();
        Set<String> used = new HashSet<>(); // IDs already chosen in this match, so nothing is picked twice

        Resource space = findSpace(patient, used, shortages);
        List<Doctor> doctors = findDoctors(patient, used, coverDoctorIds, shortages);
        List<Nurse> nurses = findNurses(used, shortages);
        List<Resource> equipment = findEquipment(patient, used, shortages);

        if (!shortages.isEmpty()) {
            return MatchResult.shortage(shortages);
        }

        Assignment assignment = new Assignment(resourceDAO.nextAssignmentId(), patient, space);
        for (Doctor d : doctors) {
            assignment.addDoctor(d);
        }
        for (Nurse n : nurses) {
            assignment.addNurse(n);
        }
        for (Resource r : equipment) {
            assignment.addEquipment(r);
        }
        return MatchResult.success(assignment, coverDoctorIds);
    }

    /**
     * Match for a doctor who accepts a patient personally: that one doctor is the only doctor on the
     * assignment, whatever specialties the patient was triaged for. A bay or theatre, nurses and
     * equipment are still checked. Changes nothing.
     */
    public MatchResult findMatchForDoctor(Patient patient, Doctor doctor) {
        if (patient == null || doctor == null) {
            throw new IllegalArgumentException("Patient and doctor are required.");
        }
        List<String> shortages = new ArrayList<>();
        Set<String> used = new HashSet<>();

        Resource space = findSpace(patient, used, shortages);

        DoctorBoard.DoctorStatus status = doctorBoard.snapshot().get(doctor.getuserId());
        if (status == null) {
            shortages.add("You are not on duty");
        } else if (status != DoctorBoard.DoctorStatus.FREE) {
            shortages.add("You are not free (currently " + status + ")");
        } else {
            used.add(doctor.getuserId());
        }

        List<Nurse> nurses = findNurses(used, shortages);
        List<Resource> equipment = findEquipment(patient, used, shortages);

        if (!shortages.isEmpty()) {
            return MatchResult.shortage(shortages);
        }

        Assignment assignment = new Assignment(resourceDAO.nextAssignmentId(), patient, space);
        assignment.addDoctor(doctor);
        for (Nurse n : nurses) {
            assignment.addNurse(n);
        }
        for (Resource r : equipment) {
            assignment.addEquipment(r);
        }
        return MatchResult.success(assignment, new ArrayList<String>());
    }

    /** A theatre for surgical cases, otherwise a trauma bay. */
    private Resource findSpace(Patient patient, Set<String> used, List<String> shortages) {
        boolean surgical = patient.isSurgical();
        String type = surgical ? "THEATRE" : "BAY";
        for (Resource r : resourceDAO.loadResourcesByType(type)) {
            if (r.isAvailable() && !used.contains(r.getResourceId())) {
                used.add(r.getResourceId());
                return r;
            }
        }
        shortages.add(surgical ? "No free operating theatre" : "No free trauma bay");
        return null;
    }

    /** One doctor per required discipline; cover only for non-surgical care (F26). */
    private List<Doctor> findDoctors(Patient patient, Set<String> used,
                                     List<String> coverDoctorIds, List<String> shortages) {
        List<Doctor> chosen = new ArrayList<>();
        for (Discipline required : patient.getRequiredDisciplines()) {
            Doctor doctor = pickDoctor(required, used);
            if (doctor != null) {
                used.add(doctor.getuserId());
                chosen.add(doctor);
                continue;
            }
            if (!patient.isSurgical()) {
                Doctor cover = pickCover(required, used);
                if (cover != null) {
                    used.add(cover.getuserId());
                    chosen.add(cover);
                    coverDoctorIds.add(cover.getuserId());
                    continue;
                }
            }
            String note = patient.isSurgical() ? " (surgical care cannot use cover)" : "";
            shortages.add("No free " + required + " doctor" + note);
        }
        return chosen;
    }

    /** The first free doctor of this discipline who is not already chosen. */
    private Doctor pickDoctor(Discipline discipline, Set<String> used) {
        for (Doctor d : doctorBoard.freeDoctorsFor(discipline)) {
            if (!used.contains(d.getuserId())) {
                return d;
            }
        }
        return null;
    }

    /** Tries the cover disciplines listed in config.properties, in order. */
    private Doctor pickCover(Discipline required, Set<String> used) {
        String setting = ConfigManager.getString("cover." + required.name(), "");
        for (String entry : setting.split(",")) {
            String name = entry.trim();
            if (name.isEmpty()) {
                continue;
            }
            Discipline coverDiscipline;
            try {
                coverDiscipline = Discipline.valueOf(name);
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("config.properties: unknown cover discipline '"
                        + name + "' for " + required + ".");
            }
            Doctor d = pickDoctor(coverDiscipline, used);
            if (d != null) {
                return d;
            }
        }
        return null;
    }

    /** The configured number of nurses, each with AVAILABLE staff status. */
    private List<Nurse> findNurses(Set<String> used, List<String> shortages) {
        int needed = ConfigManager.getInt("nurses.per.patient", 1);
        List<Nurse> chosen = new ArrayList<>();
        for (Nurse n : resourceDAO.loadAllNurses()) {
            if (chosen.size() >= needed) {
                break;
            }
            if (used.contains(n.getuserId())) {
                continue;
            }
            if (resourceDAO.getStaffStatus(n.getuserId()) == ResourceStatus.AVAILABLE) {
                used.add(n.getuserId());
                chosen.add(n);
            }
        }
        if (chosen.size() < needed) {
            shortages.add("Only " + chosen.size() + " of " + needed + " nurses free");
        }
        return chosen;
    }

    /** One free equipment item for each type the patient needs. */
    private List<Resource> findEquipment(Patient patient, Set<String> used, List<String> shortages) {
        List<Resource> pool = resourceDAO.loadResourcesByType("EQUIPMENT");
        List<Resource> chosen = new ArrayList<>();
        for (EquipmentType type : patient.getRequiredEquipment()) {
            Resource found = null;
            for (Resource r : pool) {
                if (type.matches(r.getName())
                        && r.isAvailable()
                        && !used.contains(r.getResourceId())) {
                    found = r;
                    break;
                }
            }
            if (found == null) {
                shortages.add("No free " + type.getResourceName());
            } else {
                used.add(found.getResourceId());
                chosen.add(found);
            }
        }
        return chosen;
    }
}
