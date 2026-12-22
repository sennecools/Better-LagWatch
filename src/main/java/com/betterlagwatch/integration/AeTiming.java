package com.betterlagwatch.integration;

import com.betterlagwatch.profiler.Sampler;
import com.betterlagwatch.profiler.Spot;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AeTiming {
    private static final Logger LOGGER = LoggerFactory.getLogger(AeTiming.class);
    private static final String GRID_KIND = "ae2_grid";
    private static final String GRID_LABEL = "[AE2 Grid]";

    private AeTiming() {
    }

    public static void grid(Object grid, Operation<Void> original, Object... args) {
        Source source = Ae.API == null ? null : Ae.API.pivot(grid);
        if (source == null) {
            original.call(args);
            return;
        }
        AeServices.begin(source);
        try {
            time(GRID_KIND, source, original, args);
        } finally {
            AeServices.end();
        }
        AeServices.sampleStats(grid, source);
    }

    public static Object node(Object tracker, Operation<Object> original, Object... args) {
        Source source = Ae.API == null ? null : Ae.API.tracked(tracker);
        return time("ae2_node", source, original, args);
    }

    static <T> T time(String kind, Source source, Operation<T> original, Object... args) {
        if (source == null) {
            return original.call(args);
        }
        long start = System.nanoTime();
        try {
            return original.call(args);
        } finally {
            Sampler.record(source.spot(), kind, source.label(kind), source.id().getNamespace(), source.side(), System.nanoTime() - start);
        }
    }

    static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(name, false, AeTiming.class.getClassLoader());
    }

    static MethodHandle getter(Class<?> owner, String name, Class<?> declared, Class<?> exposed) throws ReflectiveOperationException {
        return MethodHandles.publicLookup()
                .findVirtual(owner, name, MethodType.methodType(declared))
                .asType(MethodType.methodType(exposed, Object.class));
    }

    static RuntimeException rethrow(Throwable e) {
        if (e instanceof Error error) {
            throw error;
        }
        return e instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
    }

    record Source(Spot spot, ResourceLocation id, String side, boolean cable) {
        // Any node can be the pivot, so a grid row must not read as the cost of that one part.
        String label(String kind) {
            if (!kind.equals(GRID_KIND)) {
                return id.toString();
            }
            return cable ? GRID_LABEL : GRID_LABEL + " " + id;
        }
    }

    // Holder class: AE2 is only looked up once one of its mixins has fired.
    private static final class Ae {
        private static final Ae API = load();

        private final Class<?> partType;
        private final MethodHandle gridPivot;
        private final MethodHandle trackerNode;
        private final MethodHandle nodeOwner;
        private final MethodHandle nodeLevel;
        private final MethodHandle partHost;
        private final MethodHandle partSide;
        private final MethodHandle partItem;

        private Ae() throws ReflectiveOperationException {
            Class<?> node = type("appeng.api.networking.IGridNode");
            partType = type("appeng.parts.AEBasePart");
            gridPivot = getter(type("appeng.me.Grid"), "getPivot", node, Object.class);
            trackerNode = getter(type("appeng.me.service.helpers.TickTracker"), "getNode", node, Object.class);
            nodeOwner = getter(node, "getOwner", Object.class, Object.class);
            nodeLevel = getter(node, "getLevel", ServerLevel.class, ServerLevel.class);
            partHost = getter(partType, "getBlockEntity", BlockEntity.class, BlockEntity.class);
            partSide = getter(partType, "getSide", Direction.class, Direction.class);
            partItem = getter(partType, "getPartItem", type("appeng.api.parts.IPartItem"), ItemLike.class);
        }

        private static Ae load() {
            try {
                return new Ae();
            } catch (ReflectiveOperationException | LinkageError e) {
                LOGGER.error("Unsupported AE2 version, AE2 timing is disabled", e);
                return null;
            }
        }

        private Source pivot(Object grid) {
            try {
                return source((Object) gridPivot.invokeExact(grid), false);
            } catch (Throwable e) {
                throw rethrow(e);
            }
        }

        private Source tracked(Object tracker) {
            try {
                return source((Object) trackerNode.invokeExact(tracker), true);
            } catch (Throwable e) {
                throw rethrow(e);
            }
        }

        // Side parts share one host block and their nodes carry no position, so the owner decides the location.
        private Source source(Object node, boolean describeTarget) throws Throwable {
            if (node == null) {
                return null;
            }
            Object owner = (Object) nodeOwner.invokeExact(node);
            ServerLevel level = (ServerLevel) nodeLevel.invokeExact(node);
            if (owner instanceof BlockEntity host) {
                return source(level, host, BuiltInRegistries.BLOCK.getKey(host.getBlockState().getBlock()), "", false);
            }
            if (!partType.isInstance(owner)) {
                return null;
            }
            BlockEntity host = (BlockEntity) partHost.invokeExact(owner);
            Direction side = (Direction) partSide.invokeExact(owner);
            ItemLike item = (ItemLike) partItem.invokeExact(owner);
            // Only the cable in the center of a cable bus has no side.
            boolean cable = side == null;
            String facing = cable ? "" : describeTarget && host != null ? TargetBlock.describe(level, host.getBlockPos(), side) : side.getName();
            return source(level, host, BuiltInRegistries.ITEM.getKey(item.asItem()), facing, cable);
        }

        private static Source source(ServerLevel level, BlockEntity host, ResourceLocation id, String side, boolean cable) {
            if (host == null) {
                return null;
            }
            BlockPos pos = host.getBlockPos();
            return new Source(new Spot(level.dimension().location().toString(), pos.getX(), pos.getY(), pos.getZ()), id, side, cable);
        }
    }
}
