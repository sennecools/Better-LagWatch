package com.betterlagwatch.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class HeatColorTest {
    @ParameterizedTest
    @CsvSource({
        "0, GREEN", "999.9, GREEN",
        "1000, YELLOW", "2499.9, YELLOW",
        "2500, ORANGE", "4999.9, ORANGE",
        "5000, RED", "250000, RED"
    })
    void bucketsByMicrosPerTick(double micros, HeatColor expected) {
        assertEquals(expected, HeatColor.of(micros));
    }

    @Test
    void packsAlphaAboveRgb() {
        assertEquals(0xFF2A2A, HeatColor.RED.rgb());
        assertEquals(0x00FF2A2A, HeatColor.RED.argb(0.0));
        assertEquals(0x80FF2A2A, HeatColor.RED.argb(0.5));
        assertEquals(0xFFFF2A2A, HeatColor.RED.argb(1.0));
    }

    @Test
    void redPulsesOncePerPeriod() {
        assertEquals(1.0, HeatColor.RED.pulse(0), 1e-9);
        assertEquals(0.4, HeatColor.RED.pulse(HeatColor.PULSE_MILLIS / 2), 1e-9);
        assertEquals(1.0, HeatColor.RED.pulse(HeatColor.PULSE_MILLIS), 1e-9);
    }

    @ParameterizedTest
    @EnumSource(value = HeatColor.class, names = "RED", mode = EnumSource.Mode.EXCLUDE)
    void otherColorsAreSteady(HeatColor color) {
        assertEquals(1.0, color.pulse(HeatColor.PULSE_MILLIS / 2), 1e-9);
    }
}
