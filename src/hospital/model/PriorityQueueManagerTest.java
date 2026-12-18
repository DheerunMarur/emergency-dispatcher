package hospital.model;

import java.util.List;

/**
 * Tests PriorityQueueManager against the SRS rules (F3, F10, NF7). No database needed.
 * Run from the EmergencyDispatcher\src folder:
 *   javac -d ..\out -sourcepath . hospital\model\PriorityQueueManager.java hospital\model\PriorityQueueManagerTest.java
 *   java -cp ..\out hospital.model.PriorityQueueManagerTest
 */
public class PriorityQueueManagerTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        // F3 / F10: colour decides first, whatever the severity score
        {
            PriorityQueueManager q = new PriorityQueueManager();
            Patient green = patient("G1", SeverityLevel.GREEN, 99);
            Patient red = patient("R1", SeverityLevel.RED, 10);
            Patient yellow = patient("Y1", SeverityLevel.YELLOW, 80);
            q.addPatient(green);
            q.addPatient(yellow);
            q.addPatient(red);
            check("F10: RED is first even with a low score", q.peekNextPatient() == red);
            check("F3: YELLOW is second, ahead of GREEN", q.pollNextPatient() == red && q.pollNextPatient() == yellow);
        }

        // F3: within the same colour, higher severity score first
        {
            PriorityQueueManager q = new PriorityQueueManager();
            Patient low = patient("R-low", SeverityLevel.RED, 20);
            Patient high = patient("R-high", SeverityLevel.RED, 90);
            q.addPatient(low);
            q.addPatient(high);
            check("F3: higher severity score first within a colour", q.pollNextPatient() == high);
        }

        // F3: same colour and score, earlier arrival first
        {
            PriorityQueueManager q = new PriorityQueueManager();
            Patient first = patient("A-first", SeverityLevel.YELLOW, 50);
            Thread.sleep(5);
            Patient second = patient("A-second", SeverityLevel.YELLOW, 50);
            q.addPatient(second);
            q.addPatient(first);
            check("F3: earlier arrival wins a tie", q.pollNextPatient() == first);
        }

        // Vitals alert must not push a YELLOW case above a RED case (F3, F10)
        {
            PriorityQueueManager q = new PriorityQueueManager();
            Patient redNoAlert = patient("R-plain", SeverityLevel.RED, 10);
            Patient yellowAlert = patient("Y-alert", SeverityLevel.YELLOW, 10);
            yellowAlert.setVitalsAlertFlag(true);
            q.addPatient(yellowAlert);
            q.addPatient(redNoAlert);
            check("F10: RED stays above YELLOW even when YELLOW has a vitals alert",
                    q.peekNextPatient() == redNoAlert);
        }

        // Peek does not remove; poll does; size is tracked
        {
            PriorityQueueManager q = new PriorityQueueManager();
            Patient a = patient("S1", SeverityLevel.GREEN, 10);
            q.addPatient(a);
            check("peek returns the patient", q.peekNextPatient() == a);
            check("peek does not remove", q.getQueueSize() == 1);
            check("poll returns the patient", q.pollNextPatient() == a);
            check("empty queue polls null", q.pollNextPatient() == null);
        }

        // Adding null is refused
        {
            PriorityQueueManager q = new PriorityQueueManager();
            expectError("null patient is refused", () -> q.addPatient(null));
        }

        // Changing a patient's colour, then updating, moves them to the right place
        {
            PriorityQueueManager q = new PriorityQueueManager();
            Patient green = patient("U1", SeverityLevel.GREEN, 10);
            Patient yellow = patient("U2", SeverityLevel.YELLOW, 10);
            q.addPatient(green);
            q.addPatient(yellow);
            green.setColourLevel(SeverityLevel.RED);
            q.updatePatientPriority(green);
            check("updatePatientPriority moves a patient who became RED to the top", q.peekNextPatient() == green);
        }

        // removePatient
        {
            PriorityQueueManager q = new PriorityQueueManager();
            Patient p = patient("X1", SeverityLevel.GREEN, 10);
            q.addPatient(p);
            check("removePatient returns true for a queued patient", q.removePatient(p));
            check("removePatient leaves the queue empty", q.getQueueSize() == 0);
        }

        // Snapshot is sorted, and changing it does not change the queue
        {
            PriorityQueueManager q = new PriorityQueueManager();
            q.addPatient(patient("N1", SeverityLevel.GREEN, 10));
            q.addPatient(patient("N2", SeverityLevel.RED, 10));
            List<Patient> snap = q.getQueueSnapshot();
            check("snapshot is sorted with RED first", snap.get(0).getColourLevel() == SeverityLevel.RED);
            snap.clear(); // changing the copy must not touch the queue
            check("snapshot cannot change the queue", q.getQueueSize() == 2);
        }

        // NF7: many threads adding and polling at once keep the queue consistent
        {
            final PriorityQueueManager q = new PriorityQueueManager();
            Thread[] threads = new Thread[4];
            for (int t = 0; t < threads.length; t++) {
                final int id = t;
                threads[t] = new Thread(() -> {
                    for (int i = 0; i < 250; i++) {
                        q.addPatient(patient("T" + id + "-" + i, SeverityLevel.GREEN, (i % 100) + 1));
                    }
                });
                threads[t].start();
            }
            for (Thread th : threads) {
                th.join();
            }
            check("NF7: 1000 patients added from 4 threads all arrive", q.getQueueSize() == 1000);
        }

        System.out.println();
        System.out.println("Passed: " + passed + "   Failed: " + failed);
    }

    private static Patient patient(String id, SeverityLevel level, int score) {
        return new Patient(id, "Test " + id, level, score, "notes");
    }

    private static void expectError(String name, Runnable action) {
        try {
            action.run();
            check(name, false);
        } catch (IllegalArgumentException e) {
            check(name, true);
        }
    }

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + name);
        if (ok) passed++; else failed++;
    }
}
