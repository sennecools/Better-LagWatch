package com.betterlagwatch.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.betterlagwatch.profiler.Report;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Sampler;
import com.betterlagwatch.profiler.Spot;
import com.betterlagwatch.report.Breakdown;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AeTimingTest {
    private static final Spot SPOT = new Spot("minecraft:overworld", 1, 64, 1);

    @AfterEach
    void reset() {
        Sampler.cancel();
    }

    @Test
    void cablePivotIsLabelledAsGrid() {
        assertEquals("[AE2 Grid]", cable("ae2:fluix_glass_cable").label("ae2_grid"));
    }

    @Test
    void otherPivotsKeepTheirIdBehindTheGridLabel() {
        assertEquals("[AE2 Grid] ae2:controller", device("ae2:controller", "").label("ae2_grid"));
        assertEquals("[AE2 Grid] ae2:import_bus", device("ae2:import_bus", "north").label("ae2_grid"));
    }

    @Test
    void nodesAreLabelledWithTheirPartId() {
        assertEquals("ae2:import_bus", device("ae2:import_bus", "north").label("ae2_node"));
    }

    @Test
    void labelsKeepTheModOfTheSource() {
        Sampler.start(spot -> true);
        assertEquals("result", AeTiming.time("ae2_grid", cable("ae2:fluix_glass_cable"), args -> "result"));
        AeTiming.time("ae2_grid", device("extendedae:ex_drive", ""), args -> null);
        AeTiming.time("ae2_node", device("ae2:import_bus", "north"), args -> null);
        List<Row> rows = Sampler.finish(1, spot -> "");

        assertEquals(Set.of("[AE2 Grid]|ae2|", "[AE2 Grid] extendedae:ex_drive|extendedae|", "ae2:import_bus|ae2|north"),
                rows.stream().map(row -> row.name() + "|" + row.mod() + "|" + row.side()).collect(Collectors.toSet()));
        Breakdown breakdown = Breakdown.of(new Report(0, "world", 1, 1.0, 20.0, 0, 0, rows));
        assertEquals(Set.of("ae2", "extendedae"),
                breakdown.mods().stream().map(Breakdown.Total::key).collect(Collectors.toSet()));
    }

    private static AeTiming.Source cable(String id) {
        return new AeTiming.Source(SPOT, ResourceLocation.parse(id), "", true);
    }

    private static AeTiming.Source device(String id, String side) {
        return new AeTiming.Source(SPOT, ResourceLocation.parse(id), side, false);
    }
}
