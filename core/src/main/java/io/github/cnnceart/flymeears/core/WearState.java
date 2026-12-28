package io.github.cnnceart.flymeears.core;

/** Wear and in-case values are nullable and independent from charging state. */
public final class WearState {
    private final Boolean leftWearing;
    private final Boolean rightWearing;
    private final Boolean leftInCase;
    private final Boolean rightInCase;

    public WearState(Boolean leftWearing, Boolean rightWearing, Boolean leftInCase, Boolean rightInCase) {
        this.leftWearing = leftWearing;
        this.rightWearing = rightWearing;
        this.leftInCase = leftInCase;
        this.rightInCase = rightInCase;
    }

    public Boolean leftWearing() { return leftWearing; }
    public Boolean rightWearing() { return rightWearing; }
    public Boolean leftInCase() { return leftInCase; }
    public Boolean rightInCase() { return rightInCase; }

    public boolean hasValue() {
        return leftWearing != null || rightWearing != null || leftInCase != null || rightInCase != null;
    }
}
