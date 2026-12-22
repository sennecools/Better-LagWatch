package com.betterlagwatch.integration;

import com.betterlagwatch.profiler.Spot;
import com.mojang.logging.LogUtils;
import net.minecraft.Util;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Claim access through FTB Chunks and FTB Teams; an unknown owner never grants access. */
public final class Claims {
    static final String TEAMS_API = "dev.ftb.mods.ftbteams.api.FTBTeamsAPI";
    static final String TEAM_MANAGER = "dev.ftb.mods.ftbteams.api.TeamManager";
    static final String TEAM = "dev.ftb.mods.ftbteams.api.Team";
    static final String CHUNKS_API = "dev.ftb.mods.ftbchunks.api.FTBChunksAPI";
    static final String CHUNK_MANAGER = "dev.ftb.mods.ftbchunks.api.ClaimedChunkManager";
    static final String CHUNK = "dev.ftb.mods.ftbchunks.api.ClaimedChunk";
    static final String TEAM_DATA = "dev.ftb.mods.ftbchunks.api.ChunkTeamData";
    static final String CHUNK_POS = "dev.ftb.mods.ftblibrary.math.ChunkDimPos";

    private static final Logger LOGGER = LogUtils.getLogger();

    private Claims() {
    }

    /** The player's own id and the id of their current team. */
    public static Set<UUID> identities(ServerPlayer player) {
        return Live.ACCESS.identities(player.getUUID());
    }

    /** The id of the claiming team, which is the player's id for a personal claim; null when unknown. */
    public static UUID ownerId(Spot spot) {
        return Live.ACCESS.ownerId(spot);
    }

    /** The name of the claiming team; empty when unknown. */
    public static String owner(Spot spot) {
        return Live.ACCESS.owner(spot);
    }

    public static boolean owns(ServerPlayer player, Spot spot) {
        return Live.ACCESS.owns(player.getUUID(), spot);
    }

    private static final class Live {
        static final Access ACCESS = Access.load(Claims.class.getClassLoader(),
                ModList.get().isLoaded("ftbteams"), ModList.get().isLoaded("ftbchunks"));
    }

    record Access(Optional<Teams> teams, Optional<Chunks> chunks) {
        static Access load(ClassLoader loader, boolean teamsInstalled, boolean chunksInstalled) {
            return new Access(bind("FTB Teams", teamsInstalled, () -> new Teams(loader)),
                    bind("FTB Chunks", chunksInstalled, () -> new Chunks(loader)));
        }

        Set<UUID> identities(UUID player) {
            return teams.flatMap(source -> source.teamId(player))
                    .filter(team -> !team.equals(player))
                    .map(team -> Set.of(player, team))
                    .orElseGet(() -> Set.of(player));
        }

        UUID ownerId(Spot spot) {
            return chunks.flatMap(source -> source.claimant(spot)).map(Claimant::id).orElse(null);
        }

        String owner(Spot spot) {
            return chunks.flatMap(source -> source.claimant(spot)).map(Claimant::name).orElse("");
        }

        boolean owns(UUID player, Spot spot) {
            UUID owner = ownerId(spot);
            return owner != null && identities(player).contains(owner);
        }

        private static <T> Optional<T> bind(String mod, boolean installed, Binding<T> binding) {
            if (!installed) {
                return Optional.empty();
            }
            try {
                return Optional.of(binding.open());
            } catch (ReflectiveOperationException | LinkageError incompatible) {
                LOGGER.warn("{} has an unsupported API; its claims grant no access", mod, incompatible);
                return Optional.empty();
            }
        }
    }

    record Claimant(UUID id, String name) {
    }

    private interface Binding<T> {
        T open() throws ReflectiveOperationException;
    }

    private interface Lookup<T> {
        T find() throws Throwable;
    }

    private abstract static class Source {
        private final String mod;
        private boolean failureLogged;

        Source(String mod) {
            this.mod = mod;
        }

        final <T> Optional<T> query(Lookup<T> lookup) {
            try {
                Optional<T> result = Optional.ofNullable(lookup.find());
                failureLogged = false;
                return result;
            } catch (Throwable failure) {
                if (!failureLogged) {
                    failureLogged = true;
                    LOGGER.warn("{} lookup failed; access is denied", mod, failure);
                }
                return Optional.empty();
            }
        }
    }

    static final class Teams extends Source {
        private final MethodHandle api;
        private final MethodHandle managerLoaded;
        private final MethodHandle manager;
        private final MethodHandle teamOf;
        private final MethodHandle teamId;

        private Teams(ClassLoader loader) throws ReflectiveOperationException {
            super("FTB Teams");
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            Class<?> entry = loader.loadClass(TEAMS_API);
            Class<?> apiType = loader.loadClass(TEAMS_API + "$API");
            Class<?> managerType = loader.loadClass(TEAM_MANAGER);
            api = lookup.findStatic(entry, "api", MethodType.methodType(apiType));
            managerLoaded = lookup.findVirtual(apiType, "isManagerLoaded", MethodType.methodType(boolean.class));
            manager = lookup.findVirtual(apiType, "getManager", MethodType.methodType(managerType));
            teamOf = lookup.findVirtual(managerType, "getTeamForPlayerID",
                    MethodType.methodType(Optional.class, UUID.class));
            teamId = lookup.findVirtual(loader.loadClass(TEAM), "getId", MethodType.methodType(UUID.class));
        }

        Optional<UUID> teamId(UUID player) {
            return this.<UUID>query(() -> {
                Object instance = api.invoke();
                if (instance == null || !(boolean) managerLoaded.invoke(instance)) {
                    return null;
                }
                Optional<?> team = (Optional<?>) teamOf.invoke(manager.invoke(instance), player);
                return team.isPresent() ? (UUID) teamId.invoke(team.get()) : null;
            }).filter(id -> !id.equals(Util.NIL_UUID));
        }
    }

    static final class Chunks extends Source {
        private final MethodHandle api;
        private final MethodHandle managerLoaded;
        private final MethodHandle manager;
        private final MethodHandle newPos;
        private final MethodHandle chunkAt;
        private final MethodHandle teamData;
        private final MethodHandle team;
        private final MethodHandle teamId;
        private final MethodHandle teamName;

        private Chunks(ClassLoader loader) throws ReflectiveOperationException {
            super("FTB Chunks");
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            Class<?> entry = loader.loadClass(CHUNKS_API);
            Class<?> apiType = loader.loadClass(CHUNKS_API + "$API");
            Class<?> managerType = loader.loadClass(CHUNK_MANAGER);
            Class<?> chunkType = loader.loadClass(CHUNK);
            Class<?> dataType = loader.loadClass(TEAM_DATA);
            Class<?> teamType = loader.loadClass(TEAM);
            Class<?> posType = loader.loadClass(CHUNK_POS);
            api = lookup.findStatic(entry, "api", MethodType.methodType(apiType));
            managerLoaded = lookup.findVirtual(apiType, "isManagerLoaded", MethodType.methodType(boolean.class));
            manager = lookup.findVirtual(apiType, "getManager", MethodType.methodType(managerType));
            newPos = lookup.findConstructor(posType,
                    MethodType.methodType(void.class, ResourceKey.class, int.class, int.class));
            chunkAt = lookup.findVirtual(managerType, "getChunk", MethodType.methodType(chunkType, posType));
            teamData = lookup.findVirtual(chunkType, "getTeamData", MethodType.methodType(dataType));
            team = lookup.findVirtual(dataType, "getTeam", MethodType.methodType(teamType));
            teamId = lookup.findVirtual(teamType, "getId", MethodType.methodType(UUID.class));
            teamName = lookup.findVirtual(teamType, "getName", MethodType.methodType(Component.class));
        }

        Optional<Claimant> claimant(Spot spot) {
            return this.<Claimant>query(() -> {
                Object instance = api.invoke();
                if (instance == null || !(boolean) managerLoaded.invoke(instance)) {
                    return null;
                }
                ResourceKey<?> dimension = ResourceKey.create(Registries.DIMENSION,
                        ResourceLocation.parse(spot.dim()));
                Object chunk = chunkAt.invoke(manager.invoke(instance),
                        newPos.invoke(dimension, spot.x() >> 4, spot.z() >> 4));
                if (chunk == null) {
                    return null;
                }
                Object claimant = team.invoke(teamData.invoke(chunk));
                UUID id = (UUID) teamId.invoke(claimant);
                return id == null || id.equals(Util.NIL_UUID)
                        ? null : new Claimant(id, ((Component) teamName.invoke(claimant)).getString());
            });
        }
    }
}
