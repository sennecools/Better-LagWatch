package com.betterlagwatch.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class TargetBlockTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void namesTheBlockOnTheGivenSide() {
        BlockPos pos = new BlockPos(5, 64, 5);
        TargetBlock.LoadedChunks chunks = loaded(new ChunkPos(0, 0),
                Map.of(pos, Blocks.STONE, pos.below(), Blocks.CHEST, pos.north(), Blocks.FURNACE));

        assertEquals("down -> minecraft:chest", TargetBlock.describe(chunks, pos, Direction.DOWN));
        assertEquals("north -> minecraft:furnace", TargetBlock.describe(chunks, pos, Direction.NORTH));
        assertEquals("up -> minecraft:air", TargetBlock.describe(chunks, pos, Direction.UP));
    }

    @Test
    void looksInTheChunkOfTheTarget() {
        BlockPos pos = new BlockPos(0, 64, 15);

        assertEquals("west -> minecraft:chest",
                TargetBlock.describe(loaded(new ChunkPos(-1, 0), Map.of(pos.west(), Blocks.CHEST)), pos, Direction.WEST));
        assertEquals("south -> minecraft:chest",
                TargetBlock.describe(loaded(new ChunkPos(0, 1), Map.of(pos.south(), Blocks.CHEST)), pos, Direction.SOUTH));
    }

    @Test
    void keepsThePlainDirectionWhenTheTargetIsUnavailable() {
        BlockPos pos = new BlockPos(0, 64, 0);

        assertEquals("west", TargetBlock.describe(loaded(new ChunkPos(0, 0), Map.of()), pos, Direction.WEST));
        assertEquals("down", TargetBlock.describe((ServerLevel) null, pos, Direction.DOWN));
    }

    private static TargetBlock.LoadedChunks loaded(ChunkPos only, Map<BlockPos, Block> blocks) {
        return (x, z) -> only.x == x && only.z == z ? new Chunk(blocks) : null;
    }

    private record Chunk(Map<BlockPos, Block> blocks) implements BlockGetter {
        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos, Blocks.AIR).defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinBuildHeight() {
            return -64;
        }
    }
}
