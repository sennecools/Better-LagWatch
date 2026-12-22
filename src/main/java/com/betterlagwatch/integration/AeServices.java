package com.betterlagwatch.integration;

import com.betterlagwatch.profiler.GridStats;
import com.betterlagwatch.profiler.Sampler;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AeServices {
    private static final Logger LOGGER = LoggerFactory.getLogger(AeServices.class);

    // Only touched on the sampled server thread, which ticks one grid at a time.
    private static AeTiming.Source ticking;

    private AeServices() {
    }

    static void begin(AeTiming.Source pivot) {
        ticking = pivot;
    }

    static void end() {
        ticking = null;
    }

    public static void time(Object service, Operation<Void> original, Object... args) {
        AeTiming.Source pivot = ticking;
        if (pivot == null) {
            original.call(args);
            return;
        }
        long start = System.nanoTime();
        try {
            original.call(args);
        } finally {
            Sampler.service(pivot.spot(), pivot.side(), service.getClass().getSimpleName(), System.nanoTime() - start);
        }
    }

    static void sampleStats(Object grid, AeTiming.Source pivot) {
        if (!Sampler.needsGridStats(pivot.spot(), pivot.side())) {
            return;
        }
        Stats stats = count(Holder.ACCESS, grid);
        Sampler.gridStats(pivot.spot(), pivot.side(), stats.nodes(), stats.storageBuses(), stats.activeCpus());
    }

    // Unknown counts are stored too, so a failing grid is not counted again every tick.
    static Stats count(Access access, Object grid) {
        if (access == null) {
            return Stats.UNKNOWN;
        }
        try {
            return access.read(grid);
        } catch (RuntimeException | LinkageError e) {
            LOGGER.error("Could not count the machines of an AE2 grid", e);
            return Stats.UNKNOWN;
        }
    }

    record Stats(int nodes, int storageBuses, int activeCpus) {
        static final Stats UNKNOWN = new Stats(GridStats.UNKNOWN, GridStats.UNKNOWN, GridStats.UNKNOWN);
    }

    // Holder class: AE2 is only looked up once a grid has been sampled.
    private static final class Holder {
        private static final Access ACCESS = load();

        private static Access load() {
            try {
                return new Access(
                        AeTiming.type("appeng.api.networking.IGrid"),
                        AeTiming.type("appeng.api.networking.crafting.ICraftingService"),
                        AeTiming.type("appeng.api.networking.crafting.ICraftingCPU"),
                        storageBusTypes());
            } catch (ReflectiveOperationException | LinkageError e) {
                LOGGER.error("Unsupported AE2 or ExtendedAE version, AE2 grid counts are disabled", e);
                return null;
            }
        }

        private static List<Class<?>> storageBusTypes() throws ClassNotFoundException {
            Class<?> ae2 = AeTiming.type("appeng.parts.storagebus.StorageBusPart");
            if (!ModList.get().isLoaded("extendedae")) {
                return List.of(ae2);
            }
            // ExtendedAE's tag, mod and precise storage buses do not extend the AE2 part.
            return List.of(ae2, AeTiming.type("com.glodblock.github.extendedae.common.parts.base.PartSpecialStorageBus"));
        }
    }

    static final class Access {
        private final List<Class<?>> storageBusTypes;
        private final MethodHandle size;
        private final MethodHandle machineClasses;
        private final MethodHandle machineNodes;
        private final MethodHandle craftingService;
        private final MethodHandle cpus;
        private final MethodHandle busy;

        Access(Class<?> grid, Class<?> crafting, Class<?> cpu, List<Class<?>> storageBusTypes) throws ReflectiveOperationException {
            this.storageBusTypes = storageBusTypes;
            size = AeTiming.getter(grid, "size", int.class, int.class);
            machineClasses = AeTiming.getter(grid, "getMachineClasses", Iterable.class, Iterable.class);
            machineNodes = MethodHandles.publicLookup()
                    .findVirtual(grid, "getMachineNodes", MethodType.methodType(Iterable.class, Class.class))
                    .asType(MethodType.methodType(Iterable.class, Object.class, Class.class));
            craftingService = AeTiming.getter(grid, "getCraftingService", crafting, Object.class);
            cpus = AeTiming.getter(crafting, "getCpus", ImmutableSet.class, ImmutableSet.class);
            busy = AeTiming.getter(cpu, "isBusy", boolean.class, boolean.class);
        }

        Stats read(Object grid) {
            try {
                return new Stats((int) size.invokeExact(grid), storageBuses(grid), activeCpus(grid));
            } catch (Throwable e) {
                throw AeTiming.rethrow(e);
            }
        }

        // AE2 indexes nodes by owner class, so this never walks the nodes themselves.
        private int storageBuses(Object grid) throws Throwable {
            int count = 0;
            for (Object machine : (Iterable<?>) machineClasses.invokeExact(grid)) {
                Class<?> type = (Class<?>) machine;
                if (storageBusTypes.stream().anyMatch(bus -> bus.isAssignableFrom(type))) {
                    count += Iterables.size((Iterable<?>) machineNodes.invokeExact(grid, type));
                }
            }
            return count;
        }

        private int activeCpus(Object grid) throws Throwable {
            Object crafting = (Object) craftingService.invokeExact(grid);
            int count = 0;
            for (Object cpu : (ImmutableSet<?>) cpus.invokeExact(crafting)) {
                if ((boolean) busy.invokeExact(cpu)) {
                    count++;
                }
            }
            return count;
        }
    }
}
