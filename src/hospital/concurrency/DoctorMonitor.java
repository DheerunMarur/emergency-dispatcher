package hospital.concurrency;

import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.Patient;
import hospital.model.patientStatus;
import hospital.service.DoctorBoard;
import hospital.model.PriorityQueueManager;

import javax.swing.SwingUtilities;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/*
 * Member 4 -  * This worker only makes suggestions. It does not assign doctors or resources.
 * The coordinator still confirms the suggestion from the application screen.
 */
public class DoctorMonitor extends Thread {

    public static class DoctorSuggestion {
        private final Doctor doctor;
        private final Patient patient;

        public DoctorSuggestion(Doctor doctor, Patient patient) {
            this.doctor = doctor;
            this.patient = patient;
        }

        public Doctor getDoctor() {
            return doctor;
        }

        public Patient getPatient() {
            return patient;
        }
    }

    private final DoctorBoard doctorBoard;
    private final PriorityQueueManager queueManager;
    private final Consumer<DoctorSuggestion> suggestionListener;
    private final long checkDelay;
    private volatile boolean running = true;
    private Set<String> doctorsSeenFree = new HashSet<>();

    public DoctorMonitor(DoctorBoard doctorBoard, PriorityQueueManager queueManager,
                         Consumer<DoctorSuggestion> suggestionListener) {
        this(doctorBoard, queueManager, suggestionListener, 2000);
    }

    public DoctorMonitor(DoctorBoard doctorBoard, PriorityQueueManager queueManager,
                         Consumer<DoctorSuggestion> suggestionListener, long checkDelay) {
        if (doctorBoard == null || queueManager == null || suggestionListener == null) {
            throw new IllegalArgumentException("Doctor board, queue and listener are required.");
        }
        this.doctorBoard = doctorBoard;
        this.queueManager = queueManager;
        this.suggestionListener = suggestionListener;
        this.checkDelay = Math.max(250, checkDelay);
        setName("Doctor-Monitor");
        setDaemon(true);
    }

    @Override
    public void run() {
        while (running) {
            try {
                checkDoctors();
                Thread.sleep(checkDelay);
            } catch (InterruptedException e) {
                if (!running) {
                    break;
                }
            } catch (RuntimeException e) {
                System.err.println("Doctor monitor: " + e.getMessage());
            }
        }
    }

    private void checkDoctors() {
        Map<String, DoctorBoard.DoctorStatus> current = doctorBoard.snapshot();
        Set<String> freeNow = new HashSet<>();

        for (Map.Entry<String, DoctorBoard.DoctorStatus> entry : current.entrySet()) {
            if (entry.getValue() == DoctorBoard.DoctorStatus.FREE) {
                freeNow.add(entry.getKey());

                // Only a newly free doctor needs a fresh suggestion.
                if (!doctorsSeenFree.contains(entry.getKey())) {
                    Doctor doctor = findDoctor(entry.getKey());
                    if (doctor != null) {
                        Patient patient = findPatient(doctor.getDiscipline());
                        if (patient != null) {
                            DoctorSuggestion suggestion = new DoctorSuggestion(doctor, patient);
                            SwingUtilities.invokeLater(() -> suggestionListener.accept(suggestion));
                        }
                    }
                }
            }
        }
        doctorsSeenFree = freeNow;
    }

    private Doctor findDoctor(String doctorId) {
        for (Discipline discipline : Discipline.values()) {
            List<Doctor> doctors = doctorBoard.freeDoctorsFor(discipline);
            for (Doctor doctor : doctors) {
                if (doctor.getuserId().equals(doctorId)) {
                    return doctor;
                }
            }
        }
        return null;
    }

    private Patient findPatient(Discipline discipline) {
        for (Patient patient : queueManager.getQueueSnapshot()) {
            if (patient.getStatus() == patientStatus.WAITING
                    && patient.getRequiredDisciplines().contains(discipline)) {
                return patient;
            }
        }
        return null;
    }

    public void stopMonitor() {
        running = false;
        interrupt();
    }
}
