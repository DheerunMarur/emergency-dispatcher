package hospital.model;

public class Coordinator extends User{
    public Coordinator(String userId,String username,String passwordHash,boolean isActive){
        super(userId,username,passwordHash,UserRole.COORDINATOR,isActive);
    }
}
