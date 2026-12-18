package hospital.model;

import java.time.LocalDateTime;

public class Vitals {
    //once vitals are read they must not be modified again thus private final
    private final String readingId;
    private final String patientId;
    private final int bloodPressureSystolic;
    private final int pulse;
    private final int spO2;
    private final double temperature;
    private final int respiratoryRate;
    private final LocalDateTime timestamp=LocalDateTime.now();

    public Vitals(String readingId, String patientId, int bloodPressureSystolic, int pulse, int spO2, double temperature, int respiratoryRate, LocalDateTime timestamp) {
        if (spO2 < 0 || spO2 > 100 || pulse <= 0 || bloodPressureSystolic <= 0 || respiratoryRate <= 0 || temperature <= 0.0) {
            throw new IllegalArgumentException("Invalid physiological measurement values recorded.");
        }

        this.readingId = readingId;
        this.patientId = patientId;
        this.bloodPressureSystolic = bloodPressureSystolic;
        this.pulse = pulse;
        this.spO2 = spO2;
        this.temperature = temperature;
        this.respiratoryRate = respiratoryRate;
    }

    public String getReadingId() { return readingId; }
    public String getPatientId() { return patientId; }
    public int getBloodPressureSystolic() { return bloodPressureSystolic; }
    public int getPulse() { return pulse; }
    public int getSpO2() { return spO2; }
    public double getTemperature() { return temperature; }
    public int getRespiratoryRate() { return respiratoryRate; }
    public LocalDateTime getTimestamp() { return timestamp; }
}