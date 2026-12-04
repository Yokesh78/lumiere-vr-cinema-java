package com.lumiere.vr.motion;

/**
 * Physical spring solver following Apple Design & Fluid Motion rules.
 * Interruptible: re-targeting preserves live position and velocity.
 */
public class Spring {
    private double value;
    private double target;
    private double velocity;
    private final double dampingRatio;
    private final double response;

    public Spring(double value, double dampingRatio, double response) {
        this.value = value;
        this.target = value;
        this.velocity = 0.0;
        this.dampingRatio = dampingRatio;
        this.response = response;
    }

    public void setTarget(double target) {
        this.target = target;
    }

    public void snap(double value) {
        this.value = value;
        this.target = value;
        this.velocity = 0.0;
    }

    public double step(double dt) {
        double clampedDt = Math.min(Math.max(dt, 0.0001), 0.05);
        double omega = (2.0 * Math.PI) / Math.max(this.response, 0.05);
        double zeta = this.dampingRatio;

        final int steps = 4;
        double h = clampedDt / steps;
        for (int i = 0; i < steps; i++) {
            double displacement = this.value - this.target;
            double accel = -omega * omega * displacement - 2.0 * zeta * omega * this.velocity;
            this.velocity += accel * h;
            this.value += this.velocity * h;
        }

        if (Math.abs(this.value - this.target) < 0.0005 && Math.abs(this.velocity) < 0.0005) {
            this.value = this.target;
            this.velocity = 0.0;
        }
        return this.value;
    }

    public double getValue() { return value; }
    public float getValueF() { return (float) value; }
    public double getTarget() { return target; }
}
