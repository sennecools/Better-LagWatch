package com.betterlagwatch.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class HeatmapRendererTest {
    @Test
    void labelsOnlyEntriesFromTwentyFiveMicrosHeaviestFirst() {
        HeatmapPayload.Entry below = entry(1, 24.99);
        HeatmapPayload.Entry threshold = entry(2, 25);
        HeatmapPayload.Entry heavy = entry(3, 3_000);

        assertEquals(List.of(heavy, threshold),
                HeatmapRenderer.labelledHeaviestFirst(List.of(below, threshold, heavy)));
    }

    @Test
    void labelsNothingWhenEveryEntryIsLight() {
        assertEquals(List.of(), HeatmapRenderer.labelledHeaviestFirst(List.of(entry(1, 0), entry(2, 24.99))));
    }

    private static HeatmapPayload.Entry entry(int x, double micros) {
        return new HeatmapPayload.Entry("minecraft:overworld", x, 64, 0, micros, "Drive");
    }
}
