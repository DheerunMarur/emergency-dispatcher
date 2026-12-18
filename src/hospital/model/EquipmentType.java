package hospital.model;

/**
 * Equipment a patient may need. The resource name must match the names
 * seeded in the resources table, so the matcher can find the right items.
 */
public enum EquipmentType {
    VENTILATOR("Ventilator"),
    MONITOR("Monitor"),
    DEFIBRILLATOR("Defibrillator");

    private final String resourceName;

    EquipmentType(String resourceName) {
        this.resourceName = resourceName;
    }

    /** The name used in the resources table, e.g. "Ventilator". */
    public String getResourceName() {
        return resourceName;
    }

    /**
     * True if an item name belongs to this type. The database names items
     * "Ventilator 1", "Monitor 3" and so on, so "Ventilator 1" matches VENTILATOR.
     */
    public boolean matches(String itemName) {
        if (itemName == null) {
            return false;
        }
        return itemName.equals(resourceName) || itemName.startsWith(resourceName + " ");
    }
}
