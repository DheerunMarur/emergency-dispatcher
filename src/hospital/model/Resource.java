package hospital.model;

public abstract class Resource {

    private final String resourceId;
    private final String name;
    private final String type;
    private ResourceStatus status=ResourceStatus.AVAILABLE; // Options: AVAILABLE, OCCUPIED, ON_BREAK, UNAVAILABLE, RESERVED
    private String currentAssignmentId;

    public Resource(String resourceId, String name, String type) {
        if (resourceId == null || resourceId.trim().isEmpty()) {
            throw new IllegalArgumentException("Resource ID cannot be null or empty.");
        }
        this.resourceId = resourceId;
        this.name = name;
        this.type = type;
        this.currentAssignmentId = null;
    }

    public boolean isAvailable() {
        return this.status == ResourceStatus.AVAILABLE;
    }

    public void assignTo(String assignmentId) {
        this.currentAssignmentId = assignmentId;
        this.status = ResourceStatus.OCCUPIED;
    }

    public void release() {
        this.currentAssignmentId = null;
        this.status = ResourceStatus.AVAILABLE;
    }

    public String getResourceId() {
        return resourceId;
    }

    public String getName() {
        return name;
    }

    public String getType() {
        return type;
    }

    public ResourceStatus getStatus() {
        return status;
    }

    public void setStatus(ResourceStatus status) {
        this.status = status;
    }

    public String getCurrentAssignmentId() {
        return currentAssignmentId;
    }

    public void setCurrentAssignmentId(String currentAssignmentId) {
        this.currentAssignmentId = currentAssignmentId;
    }
}
