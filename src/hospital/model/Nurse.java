package hospital.model;

public class Nurse extends User {
    public Nurse(String userId,String username,String passwordHash,boolean isActive){
        super(userId,username,passwordHash,UserRole.NURSE,isActive);
    }
}
