package com.betterlagwatch.integration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Row;
import com.betterlagwatch.profiler.Sampler;
import com.betterlagwatch.profiler.Spot;
import com.google.common.collect.ImmutableSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

public class AeServicesTest {
    private static final Spot SPOT = new Spot("minecraft:overworld", 1, 64, 1);

    @AfterEach
    void reset() {
        AeServices.end();
        Sampler.cancel();
    }

    @Test
    void servicesAreAttributedToThePivotSideOfTheTickingGrid() {
        Sampler.start(spot -> true);
        tick(pivot("north"), new CraftingService());
        tick(pivot("south"), new StorageService());

        Map<String, Set<String>> services = Sampler.finish(1, spot -> "").stream()
                .collect(Collectors.toMap(Row::side, row -> row.grid().services().keySet()));
        assertEquals(Map.of("north", Set.of("CraftingService"), "south", Set.of("StorageService")), services);
    }

    @Test
    void servicesOutsideASampledGridStillRunButAreNotRecorded() {
        Sampler.start(spot -> true);
        AeTiming.time("ae2_grid", pivot(""), args -> null);
        AtomicReference<Object[]> called = new AtomicReference<>();
        CraftingService service = new CraftingService();
        AeServices.time(service, args -> {
            called.set(args);
            return null;
        }, service, "level");

        assertArrayEquals(new Object[] {service, "level"}, called.get());
        assertNull(Sampler.finish(1, spot -> "").getFirst().grid());
    }

    @Test
    void failingServiceIsRecordedAndKeepsItsException() {
        Sampler.start(spot -> true);
        IllegalStateException failure = new IllegalStateException("service");
        AeServices.begin(pivot(""));
        CraftingService service = new CraftingService();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> AeServices.time(service, args -> {
            throw failure;
        }, service)));
        AeTiming.time("ae2_grid", pivot(""), args -> null);

        assertEquals(Set.of("CraftingService"), Sampler.finish(1, spot -> "").getFirst().grid().services().keySet());
    }

    @Test
    void countsNodesStorageBusSubclassesAndBusyCpus() throws ReflectiveOperationException {
        Grid grid = new FakeGrid(
                Map.of(StorageBus.class, 2, ModStorageBus.class, 3, AddonBus.class, 4, Drive.class, 5),
                () -> ImmutableSet.of(new FakeCpu(1, true), new FakeCpu(2, false), new FakeCpu(3, true)));

        assertEquals(new AeServices.Stats(14, 9, 2), access().read(grid));
    }

    @Test
    void emptyGridCountsZero() throws ReflectiveOperationException {
        assertEquals(new AeServices.Stats(0, 0, 0), access().read(new FakeGrid(Map.of(), ImmutableSet::of)));
    }

    @Test
    void failedCountIsUnknown() throws ReflectiveOperationException {
        Grid broken = new FakeGrid(Map.of(), () -> {
            throw new IllegalStateException("cpus");
        });

        assertEquals(AeServices.Stats.UNKNOWN, AeServices.count(access(), broken));
        assertEquals(AeServices.Stats.UNKNOWN, AeServices.count(null, broken));
    }

    @Test
    void unknownCountsAreStoredOnceWithoutAe2() {
        Sampler.start(spot -> true);
        AeTiming.Source pivot = pivot("north");
        AeTiming.time("ae2_grid", pivot, args -> null);
        assertTrue(Sampler.needsGridStats(SPOT, "north"));
        AeServices.sampleStats(new Object(), pivot);
        assertFalse(Sampler.needsGridStats(SPOT, "north"));

        assertEquals(new GridStats(GridStats.UNKNOWN, GridStats.UNKNOWN, GridStats.UNKNOWN, Map.of()),
                Sampler.finish(1, spot -> "").getFirst().grid());
    }

    private static void tick(AeTiming.Source pivot, Object service) {
        AeServices.begin(pivot);
        AeTiming.time("ae2_grid", pivot, args -> {
            AeServices.time(service, inner -> null, service);
            return null;
        });
        AeServices.end();
    }

    private static AeTiming.Source pivot(String side) {
        return new AeTiming.Source(SPOT, ResourceLocation.parse("ae2:import_bus"), side, false);
    }

    private static AeServices.Access access() throws ReflectiveOperationException {
        return new AeServices.Access(Grid.class, Crafting.class, Cpu.class, List.of(StorageBus.class, AddonBus.class));
    }

    // Public with AE2's method signatures, because they are looked up through publicLookup.
    public interface Grid {
        int size();

        Iterable<Class<?>> getMachineClasses();

        Iterable<Object> getMachineNodes(Class<?> machine);

        Crafting getCraftingService();
    }

    public interface Crafting {
        ImmutableSet<Cpu> getCpus();
    }

    public interface Cpu {
        boolean isBusy();
    }

    private record FakeCpu(int id, boolean isBusy) implements Cpu {
    }

    private record FakeGrid(Map<Class<?>, Integer> machines, Crafting crafting) implements Grid {
        @Override
        public int size() {
            return machines.values().stream().mapToInt(Integer::intValue).sum();
        }

        @Override
        public Iterable<Class<?>> getMachineClasses() {
            return machines.keySet();
        }

        @Override
        public Iterable<Object> getMachineNodes(Class<?> machine) {
            return Collections.nCopies(machines.get(machine), "node");
        }

        @Override
        public Crafting getCraftingService() {
            return crafting;
        }
    }

    private static final class CraftingService {
    }

    private static final class StorageService {
    }

    private static class StorageBus {
    }

    private static final class ModStorageBus extends StorageBus {
    }

    private static final class AddonBus {
    }

    private static final class Drive {
    }
}
