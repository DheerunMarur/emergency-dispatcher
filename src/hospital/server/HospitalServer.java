package hospital.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import hospital.data.AuditLogger;
import hospital.data.PatientDAO;
import hospital.data.ResourceDAO;
import hospital.data.UserDAO;
import hospital.model.Discipline;
import hospital.model.Doctor;
import hospital.model.Patient;
import hospital.model.PriorityQueueManager;
import hospital.model.Resource;
import hospital.model.User;
import hospital.model.UserRole;
import hospital.service.DispatchService;
import hospital.service.DoctorBoard;
import hospital.service.PreemptionManager;
import hospital.service.ResourceMatcher;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * The local server. It owns the rules; windows will ask it for data and actions.
 * Listens on 127.0.0.1 only. Every request except login must carry "Authorization: Bearer <token>".
 */
public class HospitalServer {

    private final Map<String, User> sessions = new ConcurrentHashMap<>();
    private final UserDAO userDAO = new UserDAO();
    private final PatientDAO patientDAO = new PatientDAO();
    private final ResourceDAO resourceDAO = new ResourceDAO();
    private final DoctorBoard doctorBoard = new DoctorBoard(new ArrayList<>());
    private final PriorityQueueManager queue = new PriorityQueueManager(patientDAO);
    private final HttpServer http;
    private final DispatchService dispatch;
    private final Actions actions;

    public HospitalServer(int port) throws IOException {
        ResourceMatcher matcher = new ResourceMatcher(resourceDAO, doctorBoard);
        PreemptionManager preemption = new PreemptionManager(resourceDAO, patientDAO, doctorBoard, matcher);
        dispatch = new DispatchService(patientDAO, resourceDAO, doctorBoard, queue, matcher, preemption);
        actions = new Actions(resourceDAO, patientDAO, doctorBoard, queue, dispatch);
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        http.createContext("/api/", this::handle);
        http.setExecutor(Executors.newFixedThreadPool(8));
    }

    public void start() {
        http.start();
    }

    public void stop() {
        http.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();

            if (path.equals("/api/login") && method.equals("POST")) {
                login(ex);
                return;
            }
            User user = sessionUser(ex);
            if (user == null) {
                send(ex, 401, error("Please log in again."));
                return;
            }
            if (path.equals("/api/logout") && method.equals("POST")) {
                sessions.remove(token(ex));
                send(ex, 200, Map.of("ok", true));
            } else if (path.equals("/api/queue") && method.equals("GET")) {
                send(ex, 200, queueJson());
            } else if (path.equals("/api/doctors") && method.equals("GET")) {
                send(ex, 200, doctorsJson());
            } else if (path.equals("/api/resources") && method.equals("GET")) {
                send(ex, 200, resourcesJson());
            } else if (method.equals("POST")) {
                send(ex, 200, actions.run(path, user, Json.parseObject(readBody(ex))));
            } else {
                send(ex, 404, error("Unknown request: " + method + " " + path));
            }
        } catch (SecurityException e) {
            send(ex, 403, error(e.getMessage()));
        } catch (RuntimeException e) {
            send(ex, 400, error(e.getMessage()));
        } finally {
            ex.close();
        }
    }

    private void login(HttpExchange ex) throws IOException {
        Map<String, Object> body = Json.parseObject(readBody(ex));
        String username = String.valueOf(body.get("username"));
        String password = String.valueOf(body.get("password"));
        UserRole role = UserRole.valueOf(String.valueOf(body.get("role")));

        UserDAO.AuthResult result = userDAO.authenticate(username, password, role);
        if (!result.isSuccess()) {
            send(ex, 401, error("Username, password or role is incorrect, or the account is locked or inactive."));
            return;
        }
        User user = result.getUser();
        String token = UUID.randomUUID().toString();
        sessions.put(token, user);
        AuditLogger.log(user.getuserId(), "SERVER_LOGIN", user.getusername() + " signed in to the server");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("token", token);
        out.put("userId", user.getuserId());
        out.put("username", user.getusername());
        out.put("role", user.getrole().name());
        send(ex, 200, out);
    }

    private User sessionUser(HttpExchange ex) {
        String t = token(ex);
        return t == null ? null : sessions.get(t);
    }

    private String token(HttpExchange ex) {
        String h = ex.getRequestHeaders().getFirst("Authorization");
        return h != null && h.startsWith("Bearer ") ? h.substring(7).trim() : null;
    }

    private List<Object> queueJson() {
        List<Object> rows = new ArrayList<>();
        for (Patient p : queue.getQueueSnapshot()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.getId());
            m.put("name", p.getName());
            m.put("colour", p.getColourLevel().name());
            m.put("score", p.getSeverityScore());
            m.put("status", p.getStatus().name());
            m.put("surgical", p.isSurgical());
            List<String> disciplines = new ArrayList<>();
            for (Discipline d : p.getRequiredDisciplines()) disciplines.add(d.name());
            m.put("disciplines", disciplines);
            rows.add(m);
        }
        return rows;
    }

    private List<Object> doctorsJson() {
        Map<String, DoctorBoard.DoctorStatus> board = doctorBoard.snapshot();
        List<Object> rows = new ArrayList<>();
        for (Doctor d : resourceDAO.loadAllDoctors()) {
            if (!board.containsKey(d.getuserId())) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.getuserId());
            m.put("name", d.getusername());
            m.put("discipline", d.getDiscipline().name());
            m.put("status", board.get(d.getuserId()).name());
            m.put("patient", doctorBoard.currentPatientOf(d.getuserId()));
            rows.add(m);
        }
        return rows;
    }

    private List<Object> resourcesJson() {
        List<Object> rows = new ArrayList<>();
        for (Resource r : resourceDAO.loadAllResources()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getResourceId());
            m.put("name", r.getName());
            m.put("type", r.getType());
            m.put("status", r.getStatus() == null ? "UNKNOWN" : r.getStatus().name());
            rows.add(m);
        }
        return rows;
    }

    private static Map<String, Object> error(String message) {
        return Map.of("error", message == null ? "Request failed." : message);
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void send(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = Json.encode(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
