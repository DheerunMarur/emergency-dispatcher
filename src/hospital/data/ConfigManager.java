package hospital.data;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public final class ConfigManager {

    private static final Properties PROPS = new Properties();

    static {
        applyDefaults();
    }

    private ConfigManager() {
    }

    private static void applyDefaults() {
        PROPS.setProperty("resource.bay.count", "4");
        PROPS.setProperty("resource.theatre.count", "2");
        PROPS.setProperty("resource.ventilator.count", "3");
        PROPS.setProperty("resource.monitor.count", "6");
        PROPS.setProperty("resource.defibrillator.count", "2");
        PROPS.setProperty("vitals.systolic.min", "90");
        PROPS.setProperty("vitals.systolic.max", "180");
        PROPS.setProperty("vitals.pulse.min", "50");
        PROPS.setProperty("vitals.pulse.max", "120");
        PROPS.setProperty("vitals.spo2.min", "90");
        PROPS.setProperty("vitals.temperature.min", "35.0");
        PROPS.setProperty("vitals.temperature.max", "39.0");
        PROPS.setProperty("vitals.respiratory.min", "8");
        PROPS.setProperty("vitals.respiratory.max", "25");
        PROPS.setProperty("notes.max.length", "500");
        PROPS.setProperty("auto.assign.enabled", "true");
        PROPS.setProperty("login.max.attempts", "5");
    }

    public static synchronized void loadConfig(String path) {
        try (InputStream in = new FileInputStream(path)) {
            PROPS.load(in);
        } catch (IOException e) {
            System.err.println("Could not read configuration file '" + path + "'. Using default values.");
        }
    }

    public static synchronized String getString(String key, String defaultValue) {
        String value = PROPS.getProperty(key);
        return value == null ? defaultValue : value.trim();
    }

    public static synchronized int getInt(String key, int defaultValue) {
        try {
            return Integer.parseInt(getString(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public static synchronized double getDouble(String key, double defaultValue) {
        try {
            return Double.parseDouble(getString(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public static synchronized boolean getBoolean(String key, boolean defaultValue) {
        return Boolean.parseBoolean(getString(key, String.valueOf(defaultValue)));
    }

    public static int getBayCount() {
        return Math.max(0, getInt("resource.bay.count", 4));
    }

    public static int getTheatreCount() {
        return Math.max(0, getInt("resource.theatre.count", 2));
    }

    public static int getVentilatorCount() {
        return Math.max(0, getInt("resource.ventilator.count", 3));
    }

    public static int getMonitorCount() {
        return Math.max(0, getInt("resource.monitor.count", 6));
    }

    public static int getDefibrillatorCount() {
        return Math.max(0, getInt("resource.defibrillator.count", 2));
    }

    public static int getMinSystolicBp() {
        return getInt("vitals.systolic.min", 90);
    }

    public static int getMaxSystolicBp() {
        return getInt("vitals.systolic.max", 180);
    }

    public static int getMinPulse() {
        return getInt("vitals.pulse.min", 50);
    }

    public static int getMaxPulse() {
        return getInt("vitals.pulse.max", 120);
    }

    public static int getMinSpO2() {
        return getInt("vitals.spo2.min", 90);
    }

    public static double getMinTemperature() {
        return getDouble("vitals.temperature.min", 35.0);
    }

    public static double getMaxTemperature() {
        return getDouble("vitals.temperature.max", 39.0);
    }

    public static int getMinRespiratoryRate() {
        return getInt("vitals.respiratory.min", 8);
    }

    public static int getMaxRespiratoryRate() {
        return getInt("vitals.respiratory.max", 25);
    }

    public static int getMaxNoteLength() {
        return Math.max(1, getInt("notes.max.length", 500));
    }

    public static boolean isAutoAssignEnabled() {
        return getBoolean("auto.assign.enabled", true);
    }

    public static int getMaxLoginAttempts() {
        return Math.max(1, getInt("login.max.attempts", 5));
    }
}
