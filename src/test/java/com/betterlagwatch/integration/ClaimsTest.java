package com.betterlagwatch.integration;

import com.betterlagwatch.profiler.Spot;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClaimsTest {
    private static final UUID PLAYER = new UUID(0, 1);
    private static final UUID MATE = new UUID(0, 2);
    private static final UUID STRANGER = new UUID(0, 3);
    private static final FakeTeam PARTY = new FakeTeam(new UUID(0, 4), "Party");
    private static final FakeTeam SERVER = new FakeTeam(new UUID(0, 5), "Spawn");
    private static final Spot SPOT = new Spot("minecraft:the_nether", -1, 64, 33);
    private static final FakePos CLAIMED = new FakePos("minecraft:the_nether", -1, 2);

    private static final Map<String, Class<?>> API = Map.of(
            Claims.TEAMS_API, FakeTeams.class,
            Claims.TEAMS_API + "$API", FakeTeamsApi.class,
            Claims.TEAM_MANAGER, FakeTeamManager.class,
            Claims.TEAM, FakeTeam.class,
            Claims.CHUNKS_API, FakeChunks.class,
            Claims.CHUNKS_API + "$API", FakeChunksApi.class,
            Claims.CHUNK_MANAGER, FakeChunkManager.class,
            Claims.CHUNK, FakeChunk.class,
            Claims.TEAM_DATA, FakeTeamData.class,
            Claims.CHUNK_POS, FakePos.class);

    private Claims.Access access;

    @BeforeEach
    void reset() {
        FakeTeams.instance = new FakeTeamsApi();
        FakeChunks.instance = new FakeChunksApi();
        access = Claims.Access.load(loader(API), true, true);
        join(PLAYER, PARTY);
        join(MATE, PARTY);
        join(STRANGER, personal(STRANGER));
    }

    @Test
    void partyClaimIsOwnedByEveryCurrentMember() {
        claim(PARTY);

        assertEquals(PARTY.id(), access.ownerId(SPOT));
        assertEquals("Party", access.owner(SPOT));
        assertTrue(access.owns(PLAYER, SPOT));
        assertTrue(access.owns(MATE, SPOT));
        assertFalse(access.owns(STRANGER, SPOT));

        join(MATE, personal(MATE));
        assertFalse(access.owns(MATE, SPOT));
    }

    @Test
    void personalClaimIsOwnedByItsPlayerOnly() {
        claim(personal(PLAYER));

        assertEquals(PLAYER, access.ownerId(SPOT));
        assertTrue(access.owns(PLAYER, SPOT));
        assertFalse(access.owns(MATE, SPOT));
        assertFalse(access.owns(STRANGER, SPOT));
    }

    @Test
    void serverClaimIsNamedButOwnedByNobody() {
        claim(SERVER);

        assertEquals("Spawn", access.owner(SPOT));
        assertFalse(access.owns(PLAYER, SPOT));
    }

    @Test
    void identitiesAreThePlayerAndTheirTeam() {
        assertEquals(Set.of(PLAYER, PARTY.id()), access.identities(PLAYER));
        assertEquals(Set.of(STRANGER), access.identities(STRANGER));
        assertEquals(Set.of(SERVER.id()), access.identities(SERVER.id()));
    }

    @Test
    void onlyTheClaimedChunkInItsDimensionIsOwned() {
        claim(PARTY);

        assertTrue(access.owns(PLAYER, new Spot(SPOT.dim(), -16, 0, 47)));
        assertUnowned(new Spot(SPOT.dim(), 0, 64, 33));
        assertUnowned(new Spot(SPOT.dim(), -17, 64, 33));
        assertUnowned(new Spot(SPOT.dim(), -1, 64, 48));
        assertUnowned(new Spot("minecraft:overworld", -1, 64, 33));
        assertUnowned(new Spot("Not A Dimension", -1, 64, 33));
    }

    @Test
    void nilTeamGrantsNothing() {
        FakeTeam nil = new FakeTeam(new UUID(0, 0), "Nil");
        join(PLAYER, nil);
        claim(nil);

        assertEquals(Set.of(PLAYER), access.identities(PLAYER));
        assertUnowned(SPOT);
    }

    @Test
    void chunksFailureDeniesAccessUntilItRecovers() {
        claim(PARTY);

        FakeChunks.instance.loaded = false;
        assertUnowned(SPOT);

        FakeChunks.instance.loaded = true;
        FakeChunks.instance.manager.fail = true;
        assertUnowned(SPOT);

        FakeChunks.instance.manager.fail = false;
        assertTrue(access.owns(PLAYER, SPOT));

        FakeChunks.instance = null;
        assertUnowned(SPOT);
    }

    @Test
    void teamsFailureDeniesPartyClaimsUntilItRecovers() {
        claim(PARTY);

        FakeTeams.instance.loaded = false;
        assertFalse(access.owns(PLAYER, SPOT));

        FakeTeams.instance.loaded = true;
        FakeTeams.instance.manager.fail = true;
        assertFalse(access.owns(PLAYER, SPOT));
        assertEquals(Set.of(PLAYER), access.identities(PLAYER));

        FakeTeams.instance.manager.fail = false;
        assertTrue(access.owns(PLAYER, SPOT));
    }

    @Test
    void absentModsGrantNothing() {
        claim(PARTY);

        access = Claims.Access.load(loader(API), false, false);
        assertEquals(Set.of(PLAYER), access.identities(PLAYER));
        assertUnowned(SPOT);

        access = Claims.Access.load(loader(API), true, false);
        assertEquals(Set.of(PLAYER, PARTY.id()), access.identities(PLAYER));
        assertUnowned(SPOT);
    }

    @Test
    void unsupportedApiGrantsNothing() {
        claim(PARTY);
        Map<String, Class<?>> changed = new HashMap<>(API);
        changed.put(Claims.TEAM, Object.class);

        access = Claims.Access.load(loader(changed), true, true);
        assertUnowned(SPOT);

        access = Claims.Access.load(loader(Map.of()), true, true);
        assertUnowned(SPOT);
    }

    private void assertUnowned(Spot spot) {
        assertNull(access.ownerId(spot));
        assertEquals("", access.owner(spot));
        assertFalse(access.owns(PLAYER, spot));
    }

    private static FakeTeam personal(UUID player) {
        return new FakeTeam(player, "Personal");
    }

    private static void join(UUID player, FakeTeam team) {
        FakeTeams.instance.manager.teams.put(player, team);
    }

    private static void claim(FakeTeam team) {
        FakeChunks.instance.manager.chunks.put(CLAIMED, new FakeChunk(new FakeTeamData(team)));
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

    public static final class FakeTeams {
        static FakeTeamsApi instance;

        public static FakeTeamsApi api() {
            return instance;
        }
    }

    public static final class FakeTeamsApi {
        final FakeTeamManager manager = new FakeTeamManager();
        boolean loaded = true;

        public boolean isManagerLoaded() {
            return loaded;
        }

        public FakeTeamManager getManager() {
            return manager;
        }
    }

    public static final class FakeTeamManager {
        final Map<UUID, FakeTeam> teams = new HashMap<>();
        boolean fail;

        public Optional<FakeTeam> getTeamForPlayerID(UUID player) {
            if (fail) {
                throw new IllegalStateException("boom");
            }
            return Optional.ofNullable(teams.get(player));
        }
    }

    public record FakeTeam(UUID id, String name) {
        public UUID getId() {
            return id;
        }

        public Component getName() {
            return Component.literal(name);
        }
    }

    public static final class FakeChunks {
        static FakeChunksApi instance;

        public static FakeChunksApi api() {
            return instance;
        }
    }

    public static final class FakeChunksApi {
        final FakeChunkManager manager = new FakeChunkManager();
        boolean loaded = true;

        public boolean isManagerLoaded() {
            return loaded;
        }

        public FakeChunkManager getManager() {
            return manager;
        }
    }

    public static final class FakeChunkManager {
        final Map<FakePos, FakeChunk> chunks = new HashMap<>();
        boolean fail;

        public FakeChunk getChunk(FakePos pos) {
            if (fail) {
                throw new IllegalStateException("boom");
            }
            return chunks.get(pos);
        }
    }

    public record FakeChunk(FakeTeamData data) {
        public FakeTeamData getTeamData() {
            return data;
        }
    }

    public record FakeTeamData(FakeTeam team) {
        public FakeTeam getTeam() {
            return team;
        }
    }

    public record FakePos(String dimension, int x, int z) {
        public FakePos(ResourceKey<?> dimension, int x, int z) {
            this(dimension.location().toString(), x, z);
        }
    }
}
