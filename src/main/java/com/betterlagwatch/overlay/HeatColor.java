package com.betterlagwatch.overlay;

import java.util.Locale;

public enum HeatColor {
    GREEN(0x3DDC5B, 0),
    YELLOW(0xFFE135, 1_000),
    ORANGE(0xFF8C1A, 2_500),
    RED(0xFF2A2A, 5_000);

    static final long PULSE_MILLIS = 1_000;
    private static final double PULSE_LOW = 0.7;

    private final int rgb;
    private final double minMicros;

    HeatColor(int rgb, double minMicros) {
        this.rgb = rgb;
        this.minMicros = minMicros;
    }

    public static HeatColor of(double microsPerTick) {
        if (microsPerTick >= RED.minMicros) {
            return RED;
        }
        if (microsPerTick >= ORANGE.minMicros) {
            return ORANGE;
        }
        return microsPerTick >= YELLOW.minMicros ? YELLOW : GREEN;
    }

    /** The time with its unit, in milliseconds from the point where microseconds would round to 1000.0. */
    static String time(double microsPerTick) {
        return microsPerTick < 999.95 ? String.format(Locale.ROOT, "%.1f µs/t", microsPerTick)
                : String.format(Locale.ROOT, "%.2f ms/t", microsPerTick / 1_000.0);
    }

    public int rgb() {
        return rgb;
    }

    public int argb(double alpha) {
        return (int) Math.round(alpha * 255.0) << 24 | rgb;
    }

    /** Opacity factor at the given time: steady at 1 except for red. */
    public double pulse(long millis) {
        if (this != RED) {
            return 1.0;
        }
        double phase = Math.floorMod(millis, PULSE_MILLIS) / (double) PULSE_MILLIS;
        double wave = (1.0 + Math.cos(phase * 2.0 * Math.PI)) / 2.0;
        return PULSE_LOW + (1.0 - PULSE_LOW) * wave;
    }
}
