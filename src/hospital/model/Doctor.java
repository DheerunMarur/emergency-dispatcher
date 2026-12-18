package hospital.model;

public class Doctor extends User{
    private Discipline discipline;
    private boolean isOnDuty; //this field is only reqd here cuz the doctor is imp part when dispatch engine runs
    //whether to show or not this doctor is available or not right. so nurse and cordinator and administrator will have just the constructor to pass on values
    public Doctor(String userId,String username,String passwordHash,boolean isActive,Discipline discipline,boolean isOnDuty){
        super(userId,username,passwordHash,UserRole.DOCTOR,isActive);this.discipline=discipline;this.isOnDuty=isOnDuty;
    }
    public Discipline getDiscipline(){
        return discipline;
    }
    public boolean getIsOnDuty(){
        return isOnDuty;
    }
    public void setIsOnDuty(boolean d){
        isOnDuty=d;
    }
}
