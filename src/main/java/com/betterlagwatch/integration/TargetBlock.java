package com.betterlagwatch.integration;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;

public final class TargetBlock {
    private TargetBlock() {
    }

    public static String describe(ServerLevel level, BlockPos pos, Direction side) {
        return level == null ? side.getSerializedName() : describe(level.getChunkSource()::getChunkNow, pos, side);
    }

    static String describe(LoadedChunks chunks, BlockPos pos, Direction side) {
        BlockPos target = pos.relative(side);
        BlockGetter chunk = chunks.get(SectionPos.blockToSectionCoord(target.getX()), SectionPos.blockToSectionCoord(target.getZ()));
        if (chunk == null) {
            return side.getSerializedName();
        }
        return side.getSerializedName() + " -> " + BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(target).getBlock());
    }

    @FunctionalInterface
    interface LoadedChunks {
        // Returns null for a chunk that is not loaded.
        BlockGetter get(int chunkX, int chunkZ);
    }
}
