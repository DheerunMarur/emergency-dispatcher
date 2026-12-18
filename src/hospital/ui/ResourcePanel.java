package hospital.ui;

import hospital.data.ResourceDAO;
import hospital.model.Doctor;
import hospital.model.Nurse;
import hospital.model.Resource;
import hospital.model.ResourceStatus;
import hospital.service.DoctorBoard;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.util.List;
import java.util.Map;
public class ResourcePanel extends JPanel {

    private static final String[] COLUMNS = {"Category", "Name", "Status", "Assigned to"};

    private final ResourceDAO resourceDAO;
    private final DoctorBoard doctorBoard;
    private final DefaultTableModel model;

    public ResourcePanel(ResourceDAO resourceDAO, DoctorBoard doctorBoard) {
        if (resourceDAO == null || doctorBoard == null) {
            throw new IllegalArgumentException("ResourceDAO and DoctorBoard are required.");
        }
        this.resourceDAO = resourceDAO;
        this.doctorBoard = doctorBoard;

        setLayout(new BorderLayout());
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        model = new DefaultTableModel(COLUMNS, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false; // read-only
            }
        };
        JTable table = new JTable(model);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        add(new JScrollPane(table), BorderLayout.CENTER);

        JButton refreshButton = new JButton("Refresh");
        refreshButton.addActionListener(e -> refresh());
        add(refreshButton, BorderLayout.SOUTH);

        refresh();
    }

    public void refresh() {
        Background.load(this, this::loadRows, rows -> {
            model.setRowCount(0);
            for (Object[] row : rows) {
                model.addRow(row);
            }
        });
    }

    /** Reads everything the table shows. Runs on a worker thread, never touches Swing. */
    private List<Object[]> loadRows() {
        List<Object[]> rows = new java.util.ArrayList<>();
        addResources(rows, "Trauma bay", "BAY");
        addResources(rows, "Theatre", "THEATRE");
        addResources(rows, "Equipment", "EQUIPMENT");
        addDoctors(rows);
        addNurses(rows);
        return rows;
    }

    private void addResources(List<Object[]> rows, String category, String type) {
        for (Resource r : resourceDAO.loadResourcesByType(type)) {
            String assigned = r.getCurrentAssignmentId() == null ? "" : r.getCurrentAssignmentId();
            rows.add(new Object[]{category, r.getName(), statusText(r.getStatus()), assigned});
        }
    }

    private void addDoctors(List<Object[]> rows) {
        Map<String, DoctorBoard.DoctorStatus> statuses = doctorBoard.snapshot();
        for (Doctor d : resourceDAO.loadAllDoctors()) {
            String id = d.getuserId();
            if (!statuses.containsKey(id)) {
                continue; // off duty doctors are not on the board
            }
            String name = d.getusername() + " (" + d.getDiscipline() + ")";
            String patient = doctorBoard.currentPatientOf(id);
            rows.add(new Object[]{"Doctor", name, statuses.get(id).name(), patient == null ? "" : patient});
        }
    }

    private void addNurses(List<Object[]> rows) {
        for (Nurse n : resourceDAO.loadAllNurses()) {
            ResourceStatus status = resourceDAO.getStaffStatus(n.getuserId());
            rows.add(new Object[]{"Nurse", n.getusername(), statusText(status), ""});
        }
    }

    private String statusText(ResourceStatus status) {
        return status == null ? "UNKNOWN" : status.name();
    }
}
