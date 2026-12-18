package hospital.model;

public class Administrator extends User{
    public Administrator(String userId,String username,String passwordHash,boolean isActive){
        super(userId,username,passwordHash,UserRole.ADMINISTRATOR,isActive);
    }
}
