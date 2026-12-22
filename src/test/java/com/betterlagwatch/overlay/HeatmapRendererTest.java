package com.betterlagwatch.overlay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.client.gui.Font;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HeatmapRendererTest {
    @ParameterizedTest
    @CsvSource({"0, 0 µs/t", "5, 5 µs/t", "24.99, 25 µs/t", "658, 658 µs/t", "3200, 3.2 ms/t"})
    void everyEntryIsLabelledWithItsTime(double micros, String expected) {
        assertEquals(expected, HeatmapRenderer.label(
                new HeatmapPayload.Entry("minecraft:overworld", 1, 64, 0, micros, "Drive")));
    }

    @Test
    void onlySpectatorsSeeThroughWalls() {
        assertEquals(HeatmapRenderer.DepthMode.XRAY, HeatmapRenderer.DepthMode.of(true));
        assertEquals(Font.DisplayMode.SEE_THROUGH, HeatmapRenderer.DepthMode.of(true).text());
        assertEquals(HeatmapRenderer.DepthMode.OCCLUDED, HeatmapRenderer.DepthMode.of(false));
        assertEquals(Font.DisplayMode.NORMAL, HeatmapRenderer.DepthMode.of(false).text());
    }

    @Test
    void labelsSitJustInFrontOfTheirBlock() {
        Vector3f anchor = new Vector3f(0, 0, 10);
        float straight = 10 * HeatmapRenderer.pullInFront(anchor, new Vector3f(0, 0, 1));
        assertTrue(straight < 9.498F && straight > 9.4F, () -> "distance " + straight);

        Vector3f diagonal = new Vector3f(1, 1, 1).normalize();
        float corner = 10 * HeatmapRenderer.pullInFront(new Vector3f(diagonal).mul(10), diagonal);
        assertTrue(corner < 10 - Math.sqrt(0.75) && corner > 9.0F, () -> "distance " + corner);
    }

    @Test
    void labelsBehindOrAroundTheCameraAreSkipped() {
        Vector3f look = new Vector3f(0, 0, 1);

        assertEquals(0.0F, HeatmapRenderer.pullInFront(new Vector3f(0, 0, -10), look));
        assertEquals(0.0F, HeatmapRenderer.pullInFront(new Vector3f(), look));
        assertEquals(0.0F, HeatmapRenderer.pullInFront(new Vector3f(0, 0, 0.5F), look));
    }
}
