package hospital.data;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Database {

    private static final String URL = "jdbc:sqlite:hospital.db";
    private static final int POOL_SIZE = 4;
    private static final BlockingQueue<Connection> POOL = new ArrayBlockingQueue<>(POOL_SIZE);
    private static final Object LOCK = new Object();
    private static int created = 0;
    private static boolean hookRegistered = false;

    private static final String[] SCHEMA = {
        "CREATE TABLE IF NOT EXISTS users ("
            + "user_id TEXT PRIMARY KEY, "
            + "username TEXT NOT NULL UNIQUE COLLATE NOCASE, "
            + "password_hash TEXT NOT NULL, "
            + "role TEXT NOT NULL, "
            + "is_active INTEGER NOT NULL DEFAULT 1, "
            + "discipline TEXT, "
            + "is_on_duty INTEGER NOT NULL DEFAULT 0, "
            + "staff_status TEXT NOT NULL DEFAULT 'AVAILABLE', "
            + "current_assignment_id TEXT, "
            + "failed_attempts INTEGER NOT NULL DEFAULT 0, "
            + "is_locked INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE IF NOT EXISTS patients ("
            + "patient_id TEXT PRIMARY KEY, "
            + "name TEXT NOT NULL, "
            + "colour_level TEXT NOT NULL, "
            + "severity_score INTEGER NOT NULL CHECK (severity_score BETWEEN 1 AND 100), "
            + "intake_notes TEXT, "
            + "required_disciplines TEXT, "
            + "arrival_time TEXT NOT NULL, "
            + "status TEXT NOT NULL, "
            + "vitals_alert_flag INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE IF NOT EXISTS vitals ("
            + "reading_id TEXT PRIMARY KEY, "
            + "patient_id TEXT NOT NULL REFERENCES patients(patient_id) ON DELETE CASCADE, "
            + "blood_pressure_systolic INTEGER NOT NULL, "
            + "pulse INTEGER NOT NULL, "
            + "spo2 INTEGER NOT NULL, "
            + "temperature REAL NOT NULL, "
            + "respiratory_rate INTEGER NOT NULL, "
            + "recorded_at TEXT NOT NULL)",
        "CREATE TABLE IF NOT EXISTS resources ("
            + "resource_id TEXT PRIMARY KEY, "
            + "name TEXT NOT NULL, "
            + "type TEXT NOT NULL, "
            + "status TEXT NOT NULL DEFAULT 'AVAILABLE', "
            + "current_assignment_id TEXT)",
        "CREATE TABLE IF NOT EXISTS assignments ("
            + "assignment_id TEXT PRIMARY KEY, "
            + "patient_id TEXT NOT NULL REFERENCES patients(patient_id), "
            + "resource_id TEXT, "
            + "doctor_ids TEXT, "
            + "nurse_ids TEXT, "
            + "equipment_ids TEXT, "
            + "start_time TEXT NOT NULL, "
            + "status TEXT NOT NULL)",
        "CREATE TABLE IF NOT EXISTS audit_logs ("
            + "log_id INTEGER PRIMARY KEY AUTOINCREMENT, "
            + "timestamp TEXT NOT NULL, "
            + "user_id TEXT NOT NULL, "
            + "action TEXT NOT NULL, "
            + "details TEXT)",
        "CREATE INDEX IF NOT EXISTS idx_patients_status ON patients(status)",
        "CREATE INDEX IF NOT EXISTS idx_vitals_patient ON vitals(patient_id, recorded_at)",
        "CREATE INDEX IF NOT EXISTS idx_assignments_status ON assignments(status)"
    };

    private Database() {
    }

    /** Adds a column to an existing table (older databases do not have it). */
    private static void addColumnIfMissing(Connection c, String table, String column, String ddl) throws SQLException {
        boolean found = false;
        try (PreparedStatement ps = c.prepareStatement("PRAGMA table_info(" + table + ")");
             java.sql.ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                if (column.equalsIgnoreCase(rs.getString("name"))) {
                    found = true;
                }
            }
        }
        if (!found) {
            try (Statement st = c.createStatement()) {
                st.execute("ALTER TABLE " + table + " ADD COLUMN " + ddl);
            }
        }
    }

    public static void initializeSchema() {
        try (Connection c = getConnection(); Statement st = c.createStatement()) {
            for (String ddl : SCHEMA) {
                st.execute(ddl);
            }
            // Doctor status lives in the database so every open window sees the same state.
            addColumnIfMissing(c, "users", "doctor_status", "doctor_status TEXT NOT NULL DEFAULT 'FREE'");
            addColumnIfMissing(c, "users", "current_patient_id", "current_patient_id TEXT");
        } catch (SQLException e) {
            throw new DataAccessException("Failed to initialise database schema", e);
        }
        new UserDAO().seedDefaultUsersIfEmpty();
        registerShutdownHook();
    }

    public static Connection getConnection() throws SQLException {
        Connection raw = POOL.poll();
        if (raw == null) {
            synchronized (LOCK) {
                if (created < POOL_SIZE) {
                    raw = openConnection();
                    created++;
                }
            }
        }
        if (raw == null) {
            try {
                raw = POOL.poll(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException("Interrupted while waiting for a database connection", e);
            }
            if (raw == null) {
                throw new SQLException("Timed out waiting for a database connection");
            }
        }
        if (raw.isClosed()) {
            raw = openConnection();
        }
        return wrap(raw);
    }

    public static void closeAll() {
        synchronized (LOCK) {
            Connection c;
            while ((c = POOL.poll()) != null) {
                try {
                    c.close();
                } catch (SQLException ignored) {
                }
                created--;
            }
        }
    }

    static synchronized String nextId(String table, String column, String prefix, int width) {
        String sql = "SELECT COALESCE(MAX(CAST(SUBSTR(" + column + ", ?) AS INTEGER)), 0) + 1 FROM " + table;
        try (Connection c = getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, prefix.length() + 1);
            try (ResultSet rs = ps.executeQuery()) {
                int next = rs.next() ? rs.getInt(1) : 1;
                return prefix + String.format("%0" + width + "d", next);
            }
        } catch (SQLException e) {
            throw new DataAccessException("Failed to generate id for " + table, e);
        }
    }

    private static Connection openConnection() throws SQLException {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver not found on the classpath", e);
        }
        Connection c = DriverManager.getConnection(URL);
        try (Statement st = c.createStatement()) {
            st.execute("PRAGMA foreign_keys = ON");
            st.execute("PRAGMA busy_timeout = 5000");
        }
        return c;
    }

    private static Connection wrap(final Connection raw) {
        final AtomicBoolean released = new AtomicBoolean(false);
        return (Connection) Proxy.newProxyInstance(
            Connection.class.getClassLoader(),
            new Class<?>[] {Connection.class},
            (proxy, method, args) -> {
                String name = method.getName();
                if (name.equals("close")) {
                    if (released.compareAndSet(false, true)) {
                        try {
                            if (!raw.getAutoCommit()) {
                                raw.rollback();
                                raw.setAutoCommit(true);
                            }
                        } catch (SQLException ignored) {
                        }
                        POOL.offer(raw);
                    }
                    return null;
                }
                if (name.equals("isClosed")) {
                    return released.get() || raw.isClosed();
                }
                try {
                    return method.invoke(raw, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }

    private static synchronized void registerShutdownHook() {
        if (!hookRegistered) {
            Runtime.getRuntime().addShutdownHook(new Thread(Database::closeAll));
            hookRegistered = true;
        }
    }
}
