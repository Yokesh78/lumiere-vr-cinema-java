package com.lumiere.motion;

/**
 * Physical spring solver following Apple Design & Fluid Motion rules.
 * Interruptible: re-targeting preserves live position and velocity.
 */
public class Spring {
    private double value;
    private double target;
    private double velocity;
    private double dampingRatio;
    private double response;

    public Spring(double value, double dampingRatio, double response) {
        this.value = value;
        this.target = value;
        this.velocity = 0.0;
        this.dampingRatio = dampingRatio;
        this.response = response;
    }

    public Spring() {
        this(0.0, 1.0, 0.35);
    }

    public void setTarget(double target) {
        this.target = target;
    }

    public void setTarget(double target, double velocity) {
        this.target = target;
        this.velocity = velocity;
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

        // Sub-step for stability at any refresh rate (60Hz - 144Hz VR)
        final int steps = 4;
        double h = clampedDt / steps;
        for (int i = 0; i < steps; i++) {
            double displacement = this.value - this.target;
            double accel = -omega * omega * displacement - 2.0 * zeta * omega * this.velocity;
            this.velocity += accel * h;
            this.value += this.velocity * h;
        }

        if (isSettled(0.0005)) {
            this.value = this.target;
            this.velocity = 0.0;
        }
        return this.value;
    }

    public boolean isSettled(double epsilon) {
        return Math.abs(this.value - this.target) < epsilon
            && Math.abs(this.velocity) < epsilon;
    }

    public double getValue() {
        return value;
    }

    public float getValueF() {
        return (float) value;
    }

    public double getTarget() {
        return target;
    }

    public float getTargetF() {
        return (float) target;
    }

    public double getVelocity() {
        return velocity;
    }

    public static double rubberband(double x, double dimension) {
        if (dimension <= 0.0) return 0.0;
        return (x * dimension * 0.55) / (dimension + 0.55 * Math.abs(x));
    }

    public static double projectEndpoint(double position, double velocityPerSec, double deceleration) {
        return position + (velocityPerSec / 1000.0) * (deceleration / (1.0 - deceleration));
    }
}
