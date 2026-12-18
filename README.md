# Emergency Dispatcher

A desktop hospital emergency department management system built with **Java Swing** and **SQLite**. It supports priority-based patient triage, real-time vitals monitoring with threshold alerts, intelligent resource and doctor matching, emergency pre-emption of active cases, role-based access control, and full audit logging.

---

## Key Features

- **Priority Triage Queue**: Automatically orders waiting patients by severity colour (`RED` Critical, `YELLOW` Urgent, `GREEN` Minor), severity score (`1–100`), and arrival time.
- **Vitals Entry & Alerting**: Records systolic blood pressure, pulse, SpO2, temperature, and respiratory rate, flagging out-of-range readings in real time via `AlertRule`.
- **Resource & Specialist Matching**: Allocates trauma bays, operating theatres, ventilators, monitors, defibrillators, nurses, and on-duty doctors across 9 medical disciplines, including configurable cross-discipline cover rules.
- **Emergency Pre-emption**: Allows coordinators and administrators to pause a lower-priority active case (with a mandatory reason and audit entry) so critical patients receive scarce resources immediately.
- **Concurrency & Live Refresh**:
  - `DoctorMonitor` runs in the background to suggest free doctors for waiting patients without auto-assigning.
  - `AutoRefreshWorker` refreshes the active tab every 2 seconds on the Swing Event Dispatch Thread (EDT).
  - `Background` executes SQLite reads and writes off the EDT using `SwingWorker` so the UI stays responsive.
  - `SynchronizationHandler` coordinates shared state updates safely.
- **Authentication & Audit Trail**: Role-based login with salted SHA-256 password hashing, account lockout after failed attempts (`login.max.attempts`), and searchable audit logs.
- **Server / Client Foundation**: Includes `hospital.server` (`com.sun.net.httpserver.HttpServer`), `hospital.client`, and `DispatchService` for local HTTP-based dispatch operations.

---

## My Contributions

This was a group project. My primary ownership covered the **application entry point (`Main`)** and the **desktop user interface (`hospital.ui`)**:

### Application Entry Point (`src/hospital/Main.java`)
- Built the startup sequence: initializes the SQLite schema (`Database.initializeSchema()`), loads `config.properties` (`ConfigManager.loadConfig(...)`), instantiates DAOs and core services (`ResourceDAO`, `PatientDAO`, `PriorityQueueManager`, `DoctorBoard`, `ResourceMatcher`, `PreemptionManager`, `SynchronizationHandler`), and loads waiting patients from the database into the priority queue.
- Managed the desktop session lifecycle on the Swing EDT via `showLogin(...)`: presents `LoginDialog`, launches `MainWindow` and the background `DoctorMonitor` thread after authentication, stops the monitor and cycles back to login on logout, closes database connections on exit, and records `APP_START` audit log events.

### User Interface (`src/hospital/ui/` — 13 classes)
- **Window Shell, Auth & Async Helper**
  - `MainWindow`: 1100x700 tabbed workspace enforcing role-based tab visibility and permissions, integrating auto-refresh, coordinator dispatch confirmation and partial-claim rollback (`releaseClaims`), doctor self-accept flow, logout, and safe shutdown.
  - `LoginDialog`: Modal sign-in window with username, password, and role selection.
  - `Background`: `SwingWorker` utility that moves database reads/writes off the EDT and prevents overlapping refreshes.
- **Clinical & Operational Tabs**
  - `TriagePanel`: Patient registration form with severity colour buttons, numeric `ScoreFilter` (`1–100`), required discipline/equipment selectors, surgical flag, and notes character counter.
  - `VitalsEntryPanel`: Spinner-based vitals input with live `OK`/`ALERT` badges evaluated against `AlertRule`, plus patient vitals history.
  - `QueueTablePanel`: Colour-coded triage queue (`TriageRowRenderer`) showing rank, severity, specialties, wait time, and dispatch controls.
  - `DoctorBoardPanel`: Displays on-duty doctors with specialty filtering and self-break toggles alongside the waiting queue annotated with `DoctorMonitor` suggestions.
  - `ActiveCasesPanel`: Tracks ongoing treatments and lets authorized users complete cases to free bays, doctors, nurses, and equipment.
  - `ResourcePanel`: Read-only live inventory table for bays, operating theatres, equipment, and current assignments.
- **Pre-emption & Administration**
  - `PreemptionDialog`: Modal workflow for emergency pre-emption with candidate selection, asynchronous proposal preview, mandatory reason input, and final confirmation.
  - `StaffPanel`: Coordinator/administrator view to bring doctors and nurses on or off duty (preventing active or on-break staff from going off duty).
  - `AccountsPanel`: Administrator-only login account creation and locked-account unlocking.
  - `AuditLogPanel`: Administrator-only audit viewer with user/action filters, text search, and column sorting.

---

## Project Structure

```text
EmergencyDispatcher/
├── config.properties               # Resource counts, vitals thresholds, cover & login rules
├── run_tests.bat                   # Compiles and runs safe (non-destructive) unit tests
├── lib/
│   └── sqlite-jdbc.jar             # SQLite JDBC driver
└── src/
    └── hospital/
        ├── Main.java               # Desktop application entry point (My Contribution)
        ├── FullProjectTest.java    # End-to-end tests (modifies hospital.db)
        ├── WholeProjectTest.java   # Integration tests (modifies hospital.db)
        ├── ui/                     # Swing GUI panels, dialogs & EDT helper (13 files — My Contribution)
        ├── model/                  # Domain entities, enums & PriorityQueueManager (21 files)
        ├── service/                # DispatchService, DoctorBoard, ResourceMatcher, PreemptionManager (10 files)
        ├── data/                   # Database, ConfigManager, AuditLogger & DAOs (7 files)
        ├── concurrency/            # AutoRefreshWorker, DoctorMonitor, SynchronizationHandler (3 files)
        ├── server/                 # HospitalServer, ServerMain, Actions, Json (4 files)
        └── client/                 # RemoteClient, ApiException (2 files)
```

---

## Role-Based Tabs & Access

| Tab | Nurse | Doctor | Coordinator | Administrator |
| :--- | :---: | :---: | :---: | :---: |
| Triage | Yes | Yes | Yes | Yes |
| Vitals | Yes | Yes | Yes | Yes |
| Queue | Yes | Yes (self-accept flow) | Yes (dispatch) | Yes (dispatch) |
| Doctors | View | View + own break toggle | View | View |
| Active Cases | View | Act on own cases | Act on any case | Act on any case |
| Resources | View | View | View | View |
| Staff | — | — | Yes | Yes |
| Accounts | — | — | — | Yes |
| Audit Log | — | — | — | Yes |

---

## Tech Stack

- **Language**: Java (bundled Windows runtime built with JDK 26.0.2)
- **GUI**: Java Swing (`javax.swing`, `java.awt`)
- **Database**: SQLite via `lib/sqlite-jdbc.jar` (foreign keys enabled, 5s busy timeout)
- **Networking (Optional Server Module)**: `com.sun.net.httpserver.HttpServer`
- **Packaging**: `jpackage` (Windows app launcher and bundled runtime)

---

## Getting Started (Run from Source)

### Prerequisites
- JDK installed and available on your `PATH` (`java` and `javac`)
- Project directory containing `src/`, `lib/sqlite-jdbc.jar`, and `config.properties`

### Compile & Run — Windows (PowerShell / CMD)
Run from the `EmergencyDispatcher` root folder:

```bat
mkdir out
dir /s /b src\*.java > compile_sources.txt
javac -d out -cp lib\sqlite-jdbc.jar @compile_sources.txt
java -cp "out;lib\sqlite-jdbc.jar" hospital.Main
```

### Compile & Run — macOS / Linux

```bash
mkdir -p out
find src -name "*.java" > compile_sources.txt
javac -d out -cp lib/sqlite-jdbc.jar @compile_sources.txt
java -cp out:lib/sqlite-jdbc.jar hospital.Main
```

> **Note for newer JDKs:** If SQLite prints a native-access warning from `org.sqlite.SQLiteJDBCLoader`, pass `--enable-native-access=ALL-UNNAMED` to the `java` command.

### Optional: Start the Local HTTP Server

```bash
java -cp out:lib/sqlite-jdbc.jar hospital.server.ServerMain 8765
```
(Replace `:` with `;` on Windows. Default port is `8765`.)

### Prebuilt Windows Package (Optional)
If downloading a prebuilt Windows release archive instead of compiling from source, extract it and run `EmergencyDispatcher.exe` with its adjacent `app/`, `runtime/`, and `config.properties` files in the same folder.

---

## Default Demo Accounts

When `hospital.db` does not yet exist or the `users` table is empty, `UserDAO` automatically seeds these demo accounts on first launch:

| Role | Username | Password |
| :--- | :--- | :--- |
| Administrator | `admin` | `admin123` |
| Coordinator | `coordinator` | `coord123` |
| Nurse | `nurse1`, `nurse2`, `nurse3` | `nurse123` |
| Doctor (one per discipline) | `dr_<discipline_lowercase>` | `doctor123` |

Example doctor usernames: `dr_emergency_medicine`, `dr_cardiology`, `dr_general_surgery`, `dr_orthopaedics`, `dr_neurosurgery`, `dr_anaesthesiology`, `dr_intensive_care`, `dr_radiology`, `dr_paediatrics`.

---

## Configuration (`config.properties`)

| Key | Value in Repo | Description |
| :--- | :--- | :--- |
| `resource.bay.count` | `6` | Trauma bays seeded on initialization |
| `resource.theatre.count` | `2` | Operating theatres seeded on initialization |
| `resource.ventilator.count` | `4` | Ventilators seeded on initialization |
| `resource.monitor.count` | `8` | Patient monitors seeded on initialization |
| `resource.defibrillator.count` | `2` | Defibrillators seeded on initialization |
| `vitals.systolic.min` / `max` | `90` / `180` | Normal systolic blood pressure range (mmHg) |
| `vitals.pulse.min` / `max` | `50` / `120` | Normal pulse range (bpm) |
| `vitals.spo2.min` | `90` | Minimum normal SpO2 (%) |
| `vitals.temperature.min` / `max` | `35.0` / `39.0` | Normal temperature range (°C) |
| `vitals.respiratory.min` / `max` | `8` / `25` | Normal respiratory rate range (breaths/min) |
| `notes.max.length` | `500` | Maximum intake notes length |
| `auto.assign.enabled` | `true` | Auto-assign toggle |
| `login.max.attempts` | `5` | Failed attempts before account lockout |
| `cover.ORTHOPAEDICS` | `EMERGENCY_MEDICINE` | Allowed cross-discipline cover rule |

---

## Database Schema

`Database.initializeSchema()` creates and indexes 6 SQLite tables in `hospital.db`:
- `users` — accounts, hashed passwords, roles, disciplines, duty/lock status
- `patients` — demographics, colour level, severity score, required disciplines, intake notes, status, vitals alert flag
- `vitals` — time-series vitals readings linked to patients (`ON DELETE CASCADE`)
- `resources` — bays, operating theatres, and medical equipment availability
- `assignments` — active/completed/paused allocations linking patients, spaces, doctors, nurses, and equipment
- `audit_logs` — timestamped action history across all users

---

## Testing

On Windows, run the safe test suite (does not mutate `hospital.db`):

```bat
run_tests.bat
```

Included tests in `run_tests.bat`:
- `PriorityQueueManagerTest` (16 checks)
- `DoctorBoardTest` (13 checks)
- `MatchResultTest` (16 checks)
- `ResourceMatcherTest` (18 checks — read-only against `hospital.db`)

> **Important:** `PreemptionManagerTest`, `PreemptionManagerResumeTest`, `FullProjectTest`, and `WholeProjectTest` modify `hospital.db`. Always run those on a copy of the database/project folder.

---

## Notes on Version Control

The included `.gitignore` excludes compiled output (`out/`, `*.class`), IDE files (`.idea/`, `*.iml`), generated local databases (`hospital.db*`), local test/build lists (`sources.txt`, `compile_sources.txt`, `test_results.txt`), duplicate packaged binaries (`app/`), and the large `jpackage` Windows runtime folder (`dist/`). To share the prebuilt `.exe`, publish it under **GitHub Releases** rather than committing `dist/` directly to Git.
