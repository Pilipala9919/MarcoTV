// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

public final class MotionSpringChecks {
    private static int checks;
    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++; System.out.println("PASS " + name);
    }
    private static void settle(MotionSpring motion) { for (int i = 0; i < 180; i++) motion.step(1f / 60); }
    public static void main(String[] args) {
        MotionSpring interrupted = new MotionSpring(0, 22, .001f);
        interrupted.target(1); for (int i = 0; i < 5; i++) interrupted.step(1f / 60);
        float position = interrupted.value, velocity = interrupted.velocity;
        interrupted.target(0);
        check(interrupted.value == position && interrupted.velocity == velocity, "reversing keeps current position and velocity");
        settle(interrupted); check(interrupted.value == 0 && interrupted.velocity == 0, "reversed motion settles exactly");

        MotionSpring at30 = new MotionSpring(0, 18, .000001f), at60 = new MotionSpring(0, 18, .000001f);
        at30.target(1); at60.target(1);
        for (int i = 0; i < 9; i++) at30.step(1f / 30);
        for (int i = 0; i < 18; i++) at60.step(1f / 60);
        check(Math.abs(at30.value - at60.value) < .00001f, "motion timing agrees at 30 and 60 frames per second");

        MotionSpring outgoing = new MotionSpring(1, 22, .001f), incoming = new MotionSpring(0, 22, .001f);
        outgoing.target(0); incoming.target(1);
        outgoing.step(1f / 60); incoming.step(1f / 60);
        check(outgoing.value > .9f && incoming.value > 0 && incoming.value < .1f, "both cards begin gradually without a scale jump");
        check(Math.abs(outgoing.value + incoming.value - 1) < .00001f, "old and new focus emphasis crossfade together");

        MotionSpring repeated = new MotionSpring(0, 22, .001f);
        boolean bounded = true;
        for (int i = 0; i < 400; i++) {
            if (i % 4 == 0) repeated.target(i % 8 == 0 ? 1 : 0);
            repeated.step(.01f); bounded &= repeated.value >= -.001f && repeated.value <= 1.001f;
        }
        check(bounded, "rapid reversals stay bounded");
        repeated.target(1); settle(repeated);
        check(repeated.value == 1 && !repeated.step(1f / 60), "final focus settles and stops scheduling frames");

        MotionSpring scroll = new MotionSpring(0, 18, .05f); scroll.target(350); scroll.step(.05f);
        position = scroll.value; velocity = scroll.velocity; scroll.target(700);
        check(scroll.value == position && scroll.velocity == velocity, "carousel retarget keeps scroll continuity");
        settle(scroll); check(scroll.value == 700, "carousel reaches the final requested position");
        scroll.target(0); scroll.step(1f);
        check(Float.isFinite(scroll.value) && scroll.value >= 0, "a delayed frame does not destabilize the spring");

        // M1: Underdamped spring overshoot amplitude, convergence time, and default dampingRatio == 1.0
        MotionSpring defaultSpring = new MotionSpring(0, 22, .001f);
        check(defaultSpring.dampingRatio() == 1.0f
                && MotionSpring.dampingForMode(MotionSpring.MODE_STEADY) == 1.0f
                && MotionSpring.dampingForMode(MotionSpring.MODE_LIVELY) == 0.78f,
                "default damping ratio stays critically damped 1.0");

        MotionSpring lively = new MotionSpring(0, 22, .001f, MotionSpring.DAMPING_LIVELY);
        lively.target(1);
        float livelyPeak = 0f;
        int livelyFrames = 0;
        for (int i = 1; i <= 120; i++) {
            boolean moving = lively.step(1f / 60);
            if (lively.value > livelyPeak) livelyPeak = lively.value;
            if (!moving) {
                livelyFrames = i;
                break;
            }
        }
        // Theoretical overshoot for zeta=0.78 is exp(-pi*0.78/sqrt(1-0.78^2)) ~= 0.0199 (1.99%)
        double expectedLivelyOvershoot = Math.exp(-Math.PI * 0.78 / Math.sqrt(1.0 - 0.78 * 0.78));
        float livelyOvershoot = livelyPeak - 1f;
        check(Math.abs(livelyOvershoot - expectedLivelyOvershoot) < 0.004f && livelyPeak > 1.015f && livelyPeak < 1.026f,
                "underdamped 0.78 overshoot matches analytical amplitude");
        float livelySettleSeconds = livelyFrames / 60f;
        check(livelyFrames > 0 && livelySettleSeconds <= 0.60f && lively.value == 1f && lively.velocity == 0f,
                "underdamped 0.78 converges cleanly within 600ms");

        MotionSpring bouncy = new MotionSpring(0, 22, .001f, 0.50f);
        bouncy.target(1);
        float bouncyPeak = 0f;
        int bouncyFrames = 0;
        for (int i = 1; i <= 180; i++) {
            boolean moving = bouncy.step(1f / 60);
            if (bouncy.value > bouncyPeak) bouncyPeak = bouncy.value;
            if (!moving) {
                bouncyFrames = i;
                break;
            }
        }
        double expectedBouncyOvershoot = Math.exp(-Math.PI * 0.50 / Math.sqrt(1.0 - 0.50 * 0.50));
        check(Math.abs((bouncyPeak - 1f) - expectedBouncyOvershoot) < 0.01f && bouncyPeak > livelyPeak,
                "lower damping ratio produces proportionally larger overshoot");
        check(bouncyFrames > 0 && (bouncyFrames / 60f) <= 1.20f && bouncy.value == 1f && bouncy.velocity == 0f,
                "lower damping ratio still converges cleanly");

        MotionSpring ud30 = new MotionSpring(0, 22, .000001f, MotionSpring.DAMPING_LIVELY);
        MotionSpring ud60 = new MotionSpring(0, 22, .000001f, MotionSpring.DAMPING_LIVELY);
        ud30.target(1); ud60.target(1);
        for (int i = 0; i < 6; i++) ud30.step(1f / 30);
        for (int i = 0; i < 12; i++) ud60.step(1f / 60);
        check(Math.abs(ud30.value - ud60.value) < .0001f, "underdamped spring agrees at 30 and 60 fps");

        MotionSpring udReverse = new MotionSpring(0, 22, .001f, MotionSpring.DAMPING_LIVELY);
        udReverse.target(1);
        for (int i = 0; i < 4; i++) udReverse.step(1f / 60);
        float rp = udReverse.value, rv = udReverse.velocity;
        udReverse.target(0);
        check(udReverse.value == rp && udReverse.velocity == rv, "underdamped reversal preserves position and velocity");
        settle(udReverse);
        check(udReverse.value == 0f && udReverse.velocity == 0f, "underdamped reversal settles cleanly to target");

        System.out.println(checks + " motion checks passed");
    }
}
