package hospital.model;

public class AlertRule {
    private static final int MIN_SPO2 = 90;               
    private static final int MIN_PULSE = 50;              
    private static final int MAX_PULSE = 120;             
    private static final int MIN_SYSTOLIC_BP = 90;       
    private static final int MAX_SYSTOLIC_BP = 180;       
    private static final double MIN_TEMP = 35.0;         
    private static final double MAX_TEMP = 39.0;          
    private static final int MIN_RESPIRATORY_RATE = 8;    
    private static final int MAX_RESPIRATORY_RATE = 25; 

    public boolean isBreached(Vitals vitals) {
        if (vitals == null) {
            return false;
        }

        return vitals.getSpO2() < MIN_SPO2 ||
               vitals.getPulse() < MIN_PULSE || vitals.getPulse() > MAX_PULSE ||
               vitals.getBloodPressureSystolic() < MIN_SYSTOLIC_BP || vitals.getBloodPressureSystolic() > MAX_SYSTOLIC_BP ||
               vitals.getTemperature() < MIN_TEMP || vitals.getTemperature() > MAX_TEMP ||
               vitals.getRespiratoryRate() < MIN_RESPIRATORY_RATE || vitals.getRespiratoryRate() > MAX_RESPIRATORY_RATE;
    }
}