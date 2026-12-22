package com.betterlagwatch.profiler;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

public final class VanillaTiming {
    private static final Set<String> CREATE_BASES = Set.of(
            "com.simibubi.create.content.kinetics.base.KineticBlockEntity",
            "com.simibubi.create.content.contraptions.AbstractContraptionEntity");

    // Matched by name so Create stays optional; addon subclasses are included.
    private static final ClassValue<Boolean> CREATE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                if (CREATE_BASES.contains(current.getName())) {
                    return true;
                }
            }
            return false;
        }
    };

    private VanillaTiming() {
    }

    public static void blockEntity(ServerLevel level, TickingBlockEntity ticker, Operation<Void> original) {
        // Resolved up front because the tick may remove or replace the block entity.
        BlockPos pos = ticker.getPos();
        Spot spot = spot(level, pos);
        String name = ticker.getType();
        ResourceLocation id = ResourceLocation.tryParse(name);
        String mod = id == null ? "unknown" : id.getNamespace();
        BlockEntity blockEntity = level.getBlockEntity(pos);
        String kind = blockEntity != null && isCreate(blockEntity.getClass()) ? "create_block" : "block";
        time(spot, kind, name, mod, ticker, original);
    }

    public static void entity(ServerLevel level, Entity entity, Operation<Void> original) {
        // Resolved up front because the tick may move the entity or change its dimension.
        Spot spot = spot(level, entity.blockPosition());
        ResourceLocation id = EntityType.getKey(entity.getType());
        String kind = isCreate(entity.getClass()) ? "create_entity" : "entity";
        time(spot, kind, id.toString(), id.getNamespace(), entity, original);
    }

    static boolean isCreate(Class<?> type) {
        return CREATE.get(type);
    }

    private static Spot spot(ServerLevel level, BlockPos pos) {
        return new Spot(level.dimension().location().toString(), pos.getX(), pos.getY(), pos.getZ());
    }

    private static void time(Spot spot, String kind, String name, String mod, Object target, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(target);
        } finally {
            Sampler.record(spot, kind, name, mod, "", System.nanoTime() - start);
        }
    }
}
