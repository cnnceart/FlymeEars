package io.github.cnnceart.flymeears.core;

/** Nullable members mean the device has not reported that value; null is never 0%. */
public final class BatteryState {
    private final Integer leftPercent;
    private final Integer rightPercent;
    private final Integer casePercent;
    private final Boolean leftCharging;
    private final Boolean rightCharging;
    private final Boolean caseCharging;

    public BatteryState(Integer leftPercent, Integer rightPercent, Integer casePercent,
                        Boolean leftCharging, Boolean rightCharging, Boolean caseCharging) {
        validatePercent("left", leftPercent);
        validatePercent("right", rightPercent);
        validatePercent("case", casePercent);
        this.leftPercent = leftPercent;
        this.rightPercent = rightPercent;
        this.casePercent = casePercent;
        this.leftCharging = leftCharging;
        this.rightCharging = rightCharging;
        this.caseCharging = caseCharging;
    }

    public static BatteryState unknown() {
        return new BatteryState(null, null, null, null, null, null);
    }

    private static void validatePercent(String part, Integer value) {
        if (value != null && (value < 0 || value > 100)) {
            throw new IllegalArgumentException(part + " battery out of range: " + value);
        }
    }

    public Integer leftPercent() { return leftPercent; }
    public Integer rightPercent() { return rightPercent; }
    public Integer casePercent() { return casePercent; }
    public Boolean leftCharging() { return leftCharging; }
    public Boolean rightCharging() { return rightCharging; }
    public Boolean caseCharging() { return caseCharging; }

    public BatteryState withLeft(Integer percent, Boolean charging) {
        return new BatteryState(percent, rightPercent, casePercent, charging, rightCharging, caseCharging);
    }

    public BatteryState withRight(Integer percent, Boolean charging) {
        return new BatteryState(leftPercent, percent, casePercent, leftCharging, charging, caseCharging);
    }

    public BatteryState withCase(Integer percent, Boolean charging) {
        return new BatteryState(leftPercent, rightPercent, percent, leftCharging, rightCharging, charging);
    }

    public boolean hasValue() {
        return leftPercent != null || rightPercent != null || casePercent != null;
    }
}
