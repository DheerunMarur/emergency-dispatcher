package hospital;

import hospital.data.ConfigManager;
import hospital.data.Database;
import hospital.data.PatientDAO;
import hospital.data.ResourceDAO;
import hospital.model.PriorityQueueManager;
import hospital.service.DoctorBoard;
import hospital.service.PreemptionManager;
import hospital.service.ResourceMatcher;
import hospital.concurrency.DoctorMonitor;
import hospital.concurrency.SynchronizationHandler;
import hospital.data.AuditLogger;
// ... existing imports stay ...
import hospital.model.User;
import hospital.ui.LoginDialog;
import hospital.ui.MainWindow;

import javax.swing.SwingUtilities;

public class Main {

    public static void main(String[] args) {
        Database.initializeSchema();
        ConfigManager.loadConfig("config.properties");

        ResourceDAO resourceDAO = new ResourceDAO();
        PatientDAO patientDAO = new PatientDAO();
        PriorityQueueManager queueManager = new PriorityQueueManager(patientDAO);
        patientDAO.loadWaitingPatients().forEach(queueManager::addPatient);

        DoctorBoard doctorBoard = new DoctorBoard(resourceDAO.loadAllDoctors());
        ResourceMatcher resourceMatcher = new ResourceMatcher(resourceDAO, doctorBoard);
        PreemptionManager preemptionManager =
                new PreemptionManager(resourceDAO, patientDAO, doctorBoard, resourceMatcher);

        SynchronizationHandler sync = new SynchronizationHandler();

        System.out.println("Services ready: " + queueManager.getQueueSize() + " waiting patients, "
                + "doctors on board: " + doctorBoard.snapshot().size());

        SwingUtilities.invokeLater(() -> showLogin(sync, queueManager, patientDAO, resourceDAO,
                doctorBoard, resourceMatcher, preemptionManager));
        System.out.println("Services ready: " + queueManager.getQueueSize() + " waiting patients, "
                + "doctors on board: " + doctorBoard.snapshot().size());
    }

    /** Shows the login dialog; after a successful login opens the main window. Log Out calls this again. */
    private static void showLogin(SynchronizationHandler sync, PriorityQueueManager queueManager,
                                  PatientDAO patientDAO, ResourceDAO resourceDAO, DoctorBoard doctorBoard,
                                  ResourceMatcher resourceMatcher, PreemptionManager preemptionManager) {
        LoginDialog login = new LoginDialog(null);
        login.setVisible(true);

        if (!login.isAuthenticated()) {
            Database.closeAll();
            System.exit(0);
        }
        User user = login.getAuthenticatedUser();

        MainWindow window = new MainWindow(user, sync, queueManager, patientDAO, resourceDAO,
                doctorBoard, resourceMatcher, preemptionManager);
        DoctorMonitor monitor = new DoctorMonitor(doctorBoard, queueManager, window::showSuggestion);
        window.setOnLogout(() -> {
            monitor.stopMonitor();
            showLogin(sync, queueManager, patientDAO, resourceDAO, doctorBoard, resourceMatcher, preemptionManager);
        });
        window.setVisible(true);
        monitor.start();
        AuditLogger.log(user.getuserId(), "APP_START", "Main window opened");
    }
}
