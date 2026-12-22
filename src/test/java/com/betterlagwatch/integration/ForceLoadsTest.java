package com.betterlagwatch.integration;

import com.betterlagwatch.core.Session;
import com.betterlagwatch.profiler.Report;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ForceLoadsTest {
    private static final ResourceKey<Level> NETHER = dimension("minecraft:the_nether");
    private static final ResourceKey<Level> OVERWORLD = dimension("minecraft:overworld");
    private static final UUID RED = new UUID(0, 1);
    private static final UUID BLUE = new UUID(0, 2);

    private static final Map<String, Class<?>> API = Map.of(
            Claims.TEAMS_API, FakeTeams.class,
            Claims.TEAMS_API + "$API", FakeApi.class,
            Claims.TEAM_MANAGER, FakeManager.class,
            Claims.TEAM, FakeTeam.class);

    private final FakeWorld world = new FakeWorld();
    private ForceLoads.Access access;

    @BeforeEach
    void reset() {
        FakeTeams.instance = new FakeApi();
        FakeTeams.instance.manager.teams.put(RED, new FakeTeam("Red"));
        FakeTeams.instance.manager.teams.put(BLUE, new FakeTeam("Blue"));
        access = ForceLoads.Access.load(loader(API), true);
    }

    @Test
    void readsOnlyFtbTicketsAndCountsAChunkOncePerTeam() {
        CompoundTag saved = saved(
                controller("ftbchunks:default",
                        chunk(3, -4, List.of(), List.of(RED)),
                        chunk(5, 6, List.of(RED), List.of(RED, BLUE))),
                controller("othermod:default", chunk(7, 8, List.of(), List.of(RED))));
        saved.putLongArray("Forced", new long[]{ChunkPos.asLong(9, 9)});

        assertEquals(Set.of(ticket(RED, NETHER, 3, -4), ticket(RED, NETHER, 5, 6), ticket(BLUE, NETHER, 5, 6)),
                Set.copyOf(ForceLoads.tickets(NETHER, saved)));
        assertEquals(3, ForceLoads.tickets(NETHER, saved).size());
        assertEquals(List.of(), ForceLoads.tickets(NETHER, new CompoundTag()));
    }

    @Test
    void countsPerTeamAndPutsTheLargestFirst() {
        world.tickets.addAll(List.of(ticket(BLUE, OVERWORLD, 0, 0), ticket(RED, OVERWORLD, 5, 5), ticket(RED, NETHER, 6, 5)));

        assertEquals(List.of("Red=2", "Blue=1"), counts());
    }

    @Test
    void teamsWithTheSameNameStaySeparate() {
        FakeTeams.instance.manager.teams.put(BLUE, new FakeTeam("Red"));
        world.tickets.addAll(List.of(ticket(BLUE, OVERWORLD, 0, 0), ticket(RED, OVERWORLD, 1, 0)));

        assertEquals(List.of("Red=1", "Red=1"), counts());
    }

    @Test
    void pointsAtTheFirstChunkWithGround() {
        world.tickets.addAll(List.of(ticket(RED, OVERWORLD, 3, 4), ticket(RED, OVERWORLD, -2, 4)));
        world.ground.put(new ChunkPos(3, 4), new BlockPos(56, 70, 72));

        assertEquals(List.of(new Report.ForcedTeam("Red", 2, "minecraft:overworld", 56, 70, 72)), access.teams(world));
    }

    @Test
    void withoutSafeGroundItGivesTheCentreOfTheFirstChunkAndNoHeight() {
        world.tickets.addAll(List.of(ticket(RED, NETHER, 3, 4), ticket(RED, NETHER, -2, -1)));

        assertEquals(List.of(new Report.ForcedTeam("Red", 2, "minecraft:the_nether", -24, null, -8)), access.teams(world));
    }

    @Test
    void theSurfaceIsTheFloorWhenItIsSolidWithAirAbove() {
        assertEquals(Optional.of(at(3)), ForceLoads.floor(column(Blocks.STONE, Blocks.STONE, Blocks.STONE, Blocks.GRASS_BLOCK), at(3), false));
    }

    @Test
    void liquidsHazardsAndPartialBlocksAreNotAFloor() {
        for (Block block : List.of(Blocks.WATER, Blocks.LAVA, Blocks.MAGMA_BLOCK, Blocks.CAMPFIRE, Blocks.CACTUS,
                Blocks.POWDER_SNOW, Blocks.OAK_FENCE, Blocks.AIR)) {
            assertEquals(Optional.empty(), ForceLoads.floor(column(Blocks.STONE, block), at(1), false), block.toString());
        }
    }

    @Test
    void theFloorNeedsTwoBlocksOfAirAbove() {
        for (Block block : List.of(Blocks.WATER, Blocks.LAVA, Blocks.FIRE, Blocks.STONE, Blocks.SHORT_GRASS)) {
            assertEquals(Optional.empty(), ForceLoads.floor(column(Blocks.STONE, block), at(0), false), block.toString());
            assertEquals(Optional.empty(), ForceLoads.floor(column(Blocks.STONE, Blocks.AIR, block), at(0), false), block.toString());
        }
    }

    @Test
    void anEmptyColumnHasNoFloor() {
        assertEquals(Optional.empty(), ForceLoads.floor(column(), at(-1), false));
        assertEquals(Optional.empty(), ForceLoads.floor(column(), at(-1), true));
    }

    @Test
    void underACeilingTheFirstSafeBlockBelowTheRoofIsTheFloor() {
        BlockGetter nether = column(Blocks.NETHERRACK, Blocks.AIR, Blocks.AIR, Blocks.MAGMA_BLOCK, Blocks.AIR, Blocks.AIR,
                Blocks.NETHERRACK, Blocks.AIR, Blocks.BEDROCK);
        assertEquals(Optional.of(at(0)), ForceLoads.floor(nether, at(8), true));

        BlockGetter lavaSea = column(Blocks.NETHERRACK, Blocks.LAVA, Blocks.AIR, Blocks.AIR, Blocks.BEDROCK);
        assertEquals(Optional.empty(), ForceLoads.floor(lavaSea, at(4), true));
    }

    @Test
    void withoutFtbChunksOrReadableTicketsNothingIsReported() {
        world.tickets.add(ticket(RED, OVERWORLD, 0, 0));
        assertEquals(List.of(), ForceLoads.Access.load(loader(API), false).teams(world));

        world.fail = true;
        assertEquals(List.of(), access.teams(world));
    }

    @Test
    void withoutANameTheTeamIsReportedById() {
        world.tickets.add(ticket(RED, OVERWORLD, 0, 0));
        List<String> byId = List.of(RED + "=1");

        access = ForceLoads.Access.load(loader(Map.of()), true);
        assertEquals(byId, counts());

        access = ForceLoads.Access.load(loader(API), true);
        FakeTeams.instance.manager.fail = true;
        assertEquals(byId, counts());
        FakeTeams.instance.manager.fail = false;
        assertEquals(List.of("Red=1"), counts());

        FakeTeams.instance.manager.teams.clear();
        assertEquals(byId, counts());
        FakeTeams.instance.loaded = false;
        assertEquals(byId, counts());
        FakeTeams.instance = null;
        assertEquals(byId, counts());
    }

    @Test
    void withoutARunningServerReportsHaveNoForcedTeams() {
        for (Session session : List.of(Session.world(1), Session.auto(1), Session.player(RED, Set.of(), 1))) {
            session.start(0, 0);
            session.tick(0, 1, 0, 0);
            assertEquals(List.of(), session.report(0, 0, 0, List.of()).forceLoadedTeams());
        }
    }

    @Test
    void reportKeepsASnapshotAndOldConstructorsHaveNoForcedTeams() {
        List<Report.ForcedTeam> teams = new ArrayList<>(List.of(new Report.ForcedTeam("Red", 1, "minecraft:overworld", 8, 64, 8)));
        Report report = new Report(0, "world", 1, 1, 20, 0, 0, List.of(), List.of(), teams);
        teams.clear();

        assertEquals(1, report.forceLoadedTeams().size());
        assertThrows(UnsupportedOperationException.class, () -> report.forceLoadedTeams().clear());
        assertEquals(List.of(), new Report(0, "world", 1, 1, 20, 0, 0, List.of()).forceLoadedTeams());
        assertEquals(List.of(), new Report(0, "world", 1, 1, 20, 0, 0, List.of(), List.of()).forceLoadedTeams());
    }

    private List<String> counts() {
        return access.teams(world).stream().map(team -> team.team() + "=" + team.count()).toList();
    }

    private static ForceLoads.Ticket ticket(UUID team, ResourceKey<Level> dimension, int x, int z) {
        return new ForceLoads.Ticket(team, dimension, x, z);
    }

    private static BlockPos at(int y) {
        return new BlockPos(0, y, 0);
    }

    private static BlockGetter column(Block... fromBottom) {
        return new BlockGetter() {
            @Override
            public BlockState getBlockState(BlockPos pos) {
                boolean inside = pos.getY() >= 0 && pos.getY() < fromBottom.length;
                return (inside ? fromBottom[pos.getY()] : Blocks.AIR).defaultBlockState();
            }

            @Override
            public FluidState getFluidState(BlockPos pos) {
                return getBlockState(pos).getFluidState();
            }

            @Override
            public BlockEntity getBlockEntity(BlockPos pos) {
                return null;
            }

            @Override
            public int getHeight() {
                return 16;
            }

            @Override
            public int getMinBuildHeight() {
                return 0;
            }
        };
    }

    private static CompoundTag saved(CompoundTag... controllers) {
        CompoundTag tag = new CompoundTag();
        tag.put("ModForced", list(controllers));
        return tag;
    }

    private static CompoundTag controller(String id, CompoundTag... chunks) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Controller", id);
        tag.put("ModForced", list(chunks));
        return tag;
    }

    private static CompoundTag chunk(int x, int z, List<UUID> owners, List<UUID> tickingOwners) {
        CompoundTag tag = new CompoundTag();
        tag.putLong("Chunk", ChunkPos.asLong(x, z));
        tag.put("Entities", ids(owners));
        tag.put("TickingEntities", ids(tickingOwners));
        return tag;
    }

    private static ListTag list(CompoundTag... tags) {
        ListTag list = new ListTag();
        list.addAll(List.of(tags));
        return list;
    }

    private static ListTag ids(List<UUID> owners) {
        ListTag list = new ListTag();
        owners.forEach(owner -> list.add(NbtUtils.createUUID(owner)));
        return list;
    }

    private static ResourceKey<Level> dimension(String id) {
        return ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(id));
    }

    private static ClassLoader loader(Map<String, Class<?>> classes) {
        return new ClassLoader(null) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                Class<?> type = classes.get(name);
                if (type == null) {
                    throw new ClassNotFoundException(name);
                }
                return type;
            }
        };
    }

    private static final class FakeWorld implements ForceLoads.World {
        final List<ForceLoads.Ticket> tickets = new ArrayList<>();
        final Map<ChunkPos, BlockPos> ground = new HashMap<>();
        boolean fail;

        @Override
        public List<ForceLoads.Ticket> tickets() {
            if (fail) {
                throw new IllegalStateException("boom");
            }
            return tickets;
        }

        @Override
        public Optional<BlockPos> ground(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
            return Optional.ofNullable(ground.get(new ChunkPos(chunkX, chunkZ)));
        }
    }

    public static final class FakeTeams {
        static FakeApi instance;

        public static FakeApi api() {
            return instance;
        }
    }

    public static final class FakeApi {
        final FakeManager manager = new FakeManager();
        boolean loaded = true;

        public boolean isManagerLoaded() {
            return loaded;
        }

        public FakeManager getManager() {
            return manager;
        }
    }

    public static final class FakeManager {
        final Map<UUID, FakeTeam> teams = new HashMap<>();
        boolean fail;

        public Optional<FakeTeam> getTeamByID(UUID id) {
            if (fail) {
                throw new IllegalStateException("boom");
            }
            return Optional.ofNullable(teams.get(id));
        }
    }

    public record FakeTeam(String name) {
        public Component getName() {
            return Component.literal(name);
        }
    }
}
