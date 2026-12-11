// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/**
 * Exact damped harmonic spring: critically damped by default (dampingRatio = 1.0),
 * with optional underdamped bounce (e.g. 0.78) and overdamped support.
 * Retargeting always preserves current position and velocity.
 */
final class MotionSpring {
    static final float DAMPING_STEADY = 1.0f;
    static final float DAMPING_LIVELY = 0.78f;
    static final int MODE_STEADY = 0;
    static final int MODE_LIVELY = 1;
    static final String[] DAMPING_LABELS = {"稳重 (1.0)", "灵动 (0.78)"};

    float value, velocity, target;
    private final float frequency, tolerance;
    private float dampingRatio = DAMPING_STEADY;

    MotionSpring(float initial, float frequency, float tolerance) {
        this(initial, frequency, tolerance, DAMPING_STEADY);
    }

    MotionSpring(float initial, float frequency, float tolerance, float dampingRatio) {
        this.value = this.target = initial;
        this.frequency = frequency;
        this.tolerance = tolerance;
        setDampingRatio(dampingRatio);
    }

    static float dampingForMode(int mode) {
        return mode == MODE_LIVELY ? DAMPING_LIVELY : DAMPING_STEADY;
    }

    float dampingRatio() {
        return dampingRatio;
    }

    void setDampingRatio(float ratio) {
        if (Float.isNaN(ratio) || Float.isInfinite(ratio)) {
            this.dampingRatio = DAMPING_STEADY;
            return;
        }
        this.dampingRatio = Math.max(0.1f, Math.min(2.0f, ratio));
    }

    void target(float next) {
        target = next;
    }

    void snap(float next) {
        value = target = next;
        velocity = 0;
    }

    boolean step(float seconds) {
        if (seconds <= 0) return moving();
        double offset = value - target;
        double zeta = dampingRatio;
        if (Math.abs(zeta - 1.0) < 1e-4) {
            // Exact critically damped branch (bit-compatible with legacy default behavior).
            double coupling = velocity + frequency * offset;
            double decay = Math.exp(-frequency * seconds);
            value = (float) (target + (offset + coupling * seconds) * decay);
            velocity = (float) ((velocity - frequency * coupling * seconds) * decay);
        } else if (zeta < 1.0) {
            // Exact underdamped harmonic oscillator: x'' + 2*zeta*w*x' + w^2*x = 0.
            double wd = frequency * Math.sqrt(1.0 - zeta * zeta);
            double decay = Math.exp(-zeta * frequency * seconds);
            double cos = Math.cos(wd * seconds);
            double sin = Math.sin(wd * seconds);
            double a = offset;
            double b = (velocity + zeta * frequency * offset) / wd;
            value = (float) (target + decay * (a * cos + b * sin));
            velocity = (float) (decay * ((b * wd - zeta * frequency * a) * cos - (a * wd + zeta * frequency * b) * sin));
        } else {
            // Exact overdamped harmonic oscillator.
            double alpha = frequency * Math.sqrt(zeta * zeta - 1.0);
            double r1 = -zeta * frequency + alpha;
            double r2 = -zeta * frequency - alpha;
            double c1 = (velocity - r2 * offset) / (r1 - r2);
            double c2 = offset - c1;
            double e1 = Math.exp(r1 * seconds);
            double e2 = Math.exp(r2 * seconds);
            value = (float) (target + c1 * e1 + c2 * e2);
            velocity = (float) (c1 * r1 * e1 + c2 * r2 * e2);
        }
        if (!moving()) {
            snap(target);
            return false;
        }
        return true;
    }

    private boolean moving() {
        return Math.abs(value - target) > tolerance || Math.abs(velocity) > tolerance * frequency;
    }
}
