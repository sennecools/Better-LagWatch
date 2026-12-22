package com.betterlagwatch.integration;

import com.betterlagwatch.profiler.Sampler;
import com.betterlagwatch.profiler.Spot;
import com.mojang.logging.LogUtils;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;

public final class IdTiming {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Access ACCESS = Access.resolve();

    private IdTiming() {
    }

    public static void record(Object element, long nanos) {
        if (ACCESS == null) {
            return;
        }
        Part part = ACCESS.read(element);
        BlockPos pos = part.pos();
        Spot spot = new Spot(part.dim(), pos.getX(), pos.getY(), pos.getZ());
        Sampler.record(spot, "id_part", part.type().toString(), part.type().getNamespace(), TargetBlock.describe(part.level(), pos, part.side()), nanos);
    }

    private record Part(String dim, ServerLevel level, BlockPos pos, Direction side, ResourceLocation type) {
    }

    private record Access(MethodHandle position, MethodHandle dim, MethodHandle level, MethodHandle blockPos, MethodHandle side, MethodHandle part, MethodHandle uniqueName) {
        static Access resolve() {
            try {
                Class<?> element = find("org.cyclops.integrateddynamics.core.network.PartNetworkElement");
                Class<?> partType = find("org.cyclops.integrateddynamics.api.part.IPartType");
                Class<?> dimPos = find("org.cyclops.cyclopscore.datastructure.DimPos");
                return new Access(
                    getter(element, "getPosition", dimPos, Object.class),
                    getter(dimPos, "getLevel", String.class, String.class),
                    level(dimPos),
                    getter(dimPos, "getBlockPos", BlockPos.class, BlockPos.class),
                    getter(element, "getSide", Direction.class, Direction.class),
                    getter(element, "getPart", partType, Object.class),
                    getter(partType, "getUniqueName", ResourceLocation.class, ResourceLocation.class));
            } catch (ReflectiveOperationException | LinkageError e) {
                LOGGER.warn("Integrated Dynamics part timing is off: this version has an unknown API", e);
                return null;
            }
        }

        private static Class<?> find(String name) throws ClassNotFoundException {
            return Class.forName(name, false, IdTiming.class.getClassLoader());
        }

        private static MethodHandle getter(Class<?> owner, String name, Class<?> result, Class<?> seenAs) throws ReflectiveOperationException {
            return MethodHandles.publicLookup()
                .findVirtual(owner, name, MethodType.methodType(result))
                .asType(MethodType.methodType(seenAs, Object.class));
        }

        private static MethodHandle level(Class<?> dimPos) throws ReflectiveOperationException {
            MethodHandle level = MethodHandles.publicLookup()
                .findVirtual(dimPos, "getLevel", MethodType.methodType(Level.class, boolean.class));
            return MethodHandles.insertArguments(level, 1, false).asType(MethodType.methodType(ServerLevel.class, Object.class));
        }

        Part read(Object element) {
            try {
                Object position = (Object) position().invokeExact(element);
                Object type = (Object) part().invokeExact(element);
                return new Part(
                    (String) dim().invokeExact(position),
                    (ServerLevel) level().invokeExact(position),
                    (BlockPos) blockPos().invokeExact(position),
                    (Direction) side().invokeExact(element),
                    (ResourceLocation) uniqueName().invokeExact(type));
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
