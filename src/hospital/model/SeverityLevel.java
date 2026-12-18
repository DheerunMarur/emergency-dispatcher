//why we use enum is to ensure no mis-typing happens like if "RED" then only that is used and not 
// "red" or anything else
//So when the class is loaded, Java runs the constructor three times, once per constant:
// RED gets rank = 1, description = "Critical"
// YELLOW gets rank = 2, description = "Urgent"
// GREEN gets rank = 3, description = "Minor"
//each one of above is an object and wherever we write severitylevel.RED we gets it corresponding object yea
package hospital.model;

public enum SeverityLevel{
    //first initialise const values that we want cuz of which we are using enum
    RED(1,"Critical"),YELLOW(2,"Urgent"),GREEN(3,"Minor");
    //we need this rank thingy to sort the patients afterwards
    private final int rank;
    private final String description;
    //constructor
    SeverityLevel(int rank,String description){
        this.rank=rank;this.description=description;
    }
    //constructor and the const we are creating must follow the same order
    //getter
    public int getRank(){
        return rank;
    }
    public String getDescription(){
        return description;
    }


}