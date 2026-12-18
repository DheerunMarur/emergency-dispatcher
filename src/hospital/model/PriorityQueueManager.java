package hospital.model;

import hospital.data.PatientDAO;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * The waiting queue in priority order (RED first, then score, then arrival).
 * With a PatientDAO the queue IS the set of WAITING patients in the database, so every window
 * sees the same queue. Without one (used by the unit tests) it keeps patients in memory.
 */
public class PriorityQueueManager {

    private final PatientDAO patientDAO; // null = in-memory mode
    private final Comparator<Patient> triageComparator;
    private final PriorityQueue<Patient> queue;

    public PriorityQueueManager() {
        this(null);
    }

    public PriorityQueueManager(PatientDAO patientDAO) {
        this.patientDAO = patientDAO;
        this.triageComparator = (p1, p2) -> {
            int levelCompare = Integer.compare(p1.getColourLevel().getRank(), p2.getColourLevel().getRank());
            if (levelCompare != 0) {
                return levelCompare;
            }
            int scoreCompare = Integer.compare(p2.getSeverityScore(), p1.getSeverityScore());
            if (scoreCompare != 0) {
                return scoreCompare;
            }
            return p1.getArrivalTime().compareTo(p2.getArrivalTime());
        };
        this.queue = new PriorityQueue<>(triageComparator);
    }

    public synchronized void addPatient(Patient patient) {
        if (patient == null) {
            throw new IllegalArgumentException("Patient cannot be null.");
        }
        if (patientDAO == null) {
            queue.add(patient);
        } // database mode: the patient is already WAITING in the database
    }

    public synchronized Patient pollNextPatient() {
        if (patientDAO == null) {
            return queue.poll();
        }
        return peekNextPatient();
    }

    public synchronized Patient peekNextPatient() {
        if (patientDAO == null) {
            return queue.peek();
        }
        List<Patient> waiting = getQueueSnapshot();
        return waiting.isEmpty() ? null : waiting.get(0);
    }

    public synchronized boolean removePatient(Patient patient) {
        if (patientDAO == null) {
            return queue.remove(patient);
        }
        return true; // database mode: leaving the queue is done by changing the patient's status
    }

    public synchronized void updatePatientPriority(Patient patient) {
        if (patientDAO == null && queue.remove(patient)) {
            queue.add(patient);
        }
    }

    public synchronized List<Patient> getQueueSnapshot() {
        List<Patient> snapshot = patientDAO == null
                ? new ArrayList<>(queue)
                : new ArrayList<>(patientDAO.loadWaitingPatients());
        snapshot.sort(triageComparator);
        return snapshot;
    }

    public synchronized int getQueueSize() {
        return getQueueSnapshot().size();
    }
}
