package com.betterlagwatch.integration;

import com.betterlagwatch.profiler.Report;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ForcedChunksSavedData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Chunks held loaded by a registered FTB Chunks ticket, per team; empty without FTB Chunks. */
public final class ForceLoads {
    private static final String CONTROLLER = "ftbchunks:default";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHUNK_COLUMNS = 256;
    private static final Comparator<Ticket> BY_POSITION = Comparator.comparing(Ticket::dim)
            .thenComparingInt(Ticket::x).thenComparingInt(Ticket::z);
    private static final Comparator<Report.ForcedTeam> MOST_CHUNKS_FIRST = Comparator
            .comparingInt(Report.ForcedTeam::count).reversed().thenComparing(Report.ForcedTeam::team);

    private ForceLoads() {
    }

    /** Must run on the server thread; empty when no server is running. */
    public static List<Report.ForcedTeam> capture() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return List.of();
        }
        if (!server.isSameThread()) {
            throw new IllegalStateException("Force-loaded chunks must be read on the server thread");
        }
        return Live.ACCESS.teams(new ServerWorld(server));
    }

    /** One entry per team and chunk, read from the data NeoForge saves for its ticket controllers. */
    static List<Ticket> tickets(ResourceKey<Level> dimension, CompoundTag saved) {
        List<Ticket> tickets = new ArrayList<>();
        for (Tag controller : saved.getList("ModForced", Tag.TAG_COMPOUND)) {
            CompoundTag forced = (CompoundTag) controller;
            if (!CONTROLLER.equals(forced.getString("Controller"))) {
                continue;
            }
            for (Tag entry : forced.getList("ModForced", Tag.TAG_COMPOUND)) {
                CompoundTag chunk = (CompoundTag) entry;
                ChunkPos pos = new ChunkPos(chunk.getLong("Chunk"));
                Set<Tag> owners = new HashSet<>(chunk.getList("Entities", Tag.TAG_INT_ARRAY));
                owners.addAll(chunk.getList("TickingEntities", Tag.TAG_INT_ARRAY));
                for (Tag owner : owners) {
                    tickets.add(new Ticket(NbtUtils.loadUUID(owner), dimension, pos.x, pos.z));
                }
            }
        }
        return tickets;
    }

    private static final class Live {
        static final Access ACCESS = Access.load(ForceLoads.class.getClassLoader(), ModList.get().isLoaded("ftbchunks"));
    }

    record Ticket(UUID team, ResourceKey<Level> dimension, int x, int z) {
        String dim() {
            return dimension.location().toString();
        }
    }

    interface World {
        List<Ticket> tickets();

        /** The block to stand on in an already loaded chunk; empty when the chunk is not loaded or has no safe floor. */
        Optional<BlockPos> ground(ResourceKey<Level> dimension, int chunkX, int chunkZ);
    }

    /** Without names, teams are reported by id. */
    record Access(boolean installed, Optional<Names> names) {
        static Access load(ClassLoader loader, boolean installed) {
            if (!installed) {
                return new Access(false, Optional.empty());
            }
            try {
                return new Access(true, Optional.of(new Names(loader)));
            } catch (ReflectiveOperationException | LinkageError incompatible) {
                LOGGER.warn("FTB Teams has an unsupported API; force-loaded chunks are reported by team id", incompatible);
                return new Access(true, Optional.empty());
            }
        }

        List<Report.ForcedTeam> teams(World world) {
            if (!installed) {
                return List.of();
            }
            try {
                Map<UUID, List<Ticket>> byTeam = world.tickets().stream().collect(Collectors.groupingBy(Ticket::team));
                return byTeam.entrySet().stream()
                        .map(team -> summary(name(team.getKey()), team.getValue(), world))
                        .sorted(MOST_CHUNKS_FIRST)
                        .toList();
            } catch (RuntimeException failure) {
                LOGGER.warn("Reading chunk tickets failed; force-loaded chunks are missing from this report", failure);
                return List.of();
            }
        }

        private String name(UUID team) {
            return names.flatMap(source -> source.of(team)).orElseGet(team::toString);
        }
    }

    private static Report.ForcedTeam summary(String team, List<Ticket> tickets, World world) {
        List<Ticket> ordered = tickets.stream().sorted(BY_POSITION).toList();
        for (Ticket chunk : ordered) {
            Optional<BlockPos> ground = world.ground(chunk.dimension(), chunk.x(), chunk.z());
            if (ground.isPresent()) {
                BlockPos pos = ground.get();
                return new Report.ForcedTeam(team, ordered.size(), chunk.dim(), pos.getX(), pos.getY(), pos.getZ());
            }
        }
        Ticket first = ordered.getFirst();
        ChunkPos chunk = new ChunkPos(first.x(), first.z());
        return new Report.ForcedTeam(team, ordered.size(), first.dim(), chunk.getMiddleBlockX(), null, chunk.getMiddleBlockZ());
    }

    /** The surface block when it is safe; under a ceiling, where the surface is the roof, the first safe block below it. */
    static Optional<BlockPos> floor(BlockGetter blocks, BlockPos surface, boolean ceiling) {
        if (!ceiling) {
            return safe(blocks, surface) ? Optional.of(surface) : Optional.empty();
        }
        for (BlockPos pos = surface.below(); pos.getY() >= blocks.getMinBuildHeight(); pos = pos.below()) {
            if (safe(blocks, pos)) {
                return Optional.of(pos);
            }
        }
        return Optional.empty();
    }

    private static boolean safe(BlockGetter blocks, BlockPos pos) {
        BlockState ground = blocks.getBlockState(pos);
        return ground.isCollisionShapeFullBlock(blocks, pos) && ground.getFluidState().isEmpty()
                && !NodeEvaluator.isBurningBlock(ground)
                && blocks.getBlockState(pos.above()).isAir() && blocks.getBlockState(pos.above(2)).isAir();
    }

    static final class Names {
        private final MethodHandle api;
        private final MethodHandle managerLoaded;
        private final MethodHandle manager;
        private final MethodHandle teamById;
        private final MethodHandle teamName;

        private Names(ClassLoader loader) throws ReflectiveOperationException {
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            Class<?> apiType = loader.loadClass(Claims.TEAMS_API + "$API");
            Class<?> managerType = loader.loadClass(Claims.TEAM_MANAGER);
            Class<?> teamType = loader.loadClass(Claims.TEAM);
            api = lookup.findStatic(loader.loadClass(Claims.TEAMS_API), "api", MethodType.methodType(apiType));
            managerLoaded = lookup.findVirtual(apiType, "isManagerLoaded", MethodType.methodType(boolean.class));
            manager = lookup.findVirtual(apiType, "getManager", MethodType.methodType(managerType));
            teamById = lookup.findVirtual(managerType, "getTeamByID", MethodType.methodType(Optional.class, UUID.class));
            teamName = lookup.findVirtual(teamType, "getName", MethodType.methodType(Component.class));
        }

        private Optional<String> of(UUID id) {
            try {
                Object instance = api.invoke();
                if (instance == null || !(boolean) managerLoaded.invoke(instance)) {
                    return Optional.empty();
                }
                Optional<?> team = (Optional<?>) teamById.invoke(manager.invoke(instance), id);
                return team.isEmpty() ? Optional.empty() : Optional.of(((Component) teamName.invoke(team.get())).getString());
            } catch (Throwable failure) {
                LOGGER.warn("FTB Teams lookup failed; reporting team {} by id", id, failure);
                return Optional.empty();
            }
        }
    }

    private record ServerWorld(MinecraftServer server) implements World {
        @Override
        public List<Ticket> tickets() {
            List<Ticket> tickets = new ArrayList<>();
            for (ServerLevel level : server.getAllLevels()) {
                ForcedChunksSavedData data = level.getDataStorage().get(ForcedChunksSavedData.factory(), ForcedChunksSavedData.FILE_ID);
                if (data != null) {
                    // NeoForge hides ticket owners; save() is the public way to read them and only writes to this tag.
                    tickets.addAll(ForceLoads.tickets(level.dimension(), data.save(new CompoundTag(), level.registryAccess())));
                }
            }
            return tickets;
        }

        @Override
        public Optional<BlockPos> ground(ResourceKey<Level> dimension, int chunkX, int chunkZ) {
            ServerLevel level = server.getLevel(dimension);
            // getChunkNow never loads or generates, unlike getChunk.
            LevelChunk chunk = level == null ? null : level.getChunkSource().getChunkNow(chunkX, chunkZ);
            if (chunk == null) {
                return Optional.empty();
            }
            boolean ceiling = level.dimensionType().hasCeiling();
            int centre = CHUNK_COLUMNS / 2 + 8;
            for (int i = 0; i < CHUNK_COLUMNS; i++) {
                int column = (centre + i) % CHUNK_COLUMNS;
                int x = chunk.getPos().getBlockX(column & 15);
                int z = chunk.getPos().getBlockZ(column >> 4);
                BlockPos surface = new BlockPos(x, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z);
                Optional<BlockPos> floor = floor(chunk, surface, ceiling);
                if (floor.isPresent()) {
                    return floor;
                }
            }
            return Optional.empty();
        }
    }
}
