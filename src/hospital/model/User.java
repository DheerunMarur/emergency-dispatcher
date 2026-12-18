package hospital.model;
//making this abstract is imp bcz a generic user cant exist, they have to have a role
// thus we use abstraction so that no one does new User(). (if done then syntax error thrown)
public abstract class User {
    private String userId;
    private String username;
    private String passwordHash;
    private UserRole role;
    private boolean isActive;

    User(String userId,String username,String passwordHash,UserRole role,boolean isActive){
        this.userId = userId;
        this.username = username;
        this.passwordHash = passwordHash;
        this.role = role;
        this.isActive = isActive;
    }
    //ok so  userId username role are fixed thingies thus we use only getter
    public String getuserId(){
        return userId;
    }
    public String getusername(){
        return username;
    }
    public UserRole getrole(){
        return role;
    }
    public void setPasswordHash(String s){
        passwordHash=s;
    }
    public void setIsActive(boolean x){
        isActive=x;
    }
    public boolean isActive() {
        return isActive;
    }
    public String getPasswordHash() {
        return passwordHash;
    }
}
