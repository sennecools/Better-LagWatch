package com.betterlagwatch.profiler;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;

/** Looks once at the blocks behind the most expensive rows of a finished scan to explain their cost. */
public final class HotspotInspector {
    static final long MAX_TOTAL_NANOS = 25_000_000L;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<String> BLOCK_KINDS = Set.of("block", "create_block");
    private static final Set<String> AE_MODS = Set.of("ae2", "extendedae");
    private static final Set<String> MACHINE_MODS = Set.of("create", "justdirethings", "mekanism");

    private HotspotInspector() {
    }

    /** Families have their own limits so that one with many or slow blocks cannot use up the whole budget. */
    enum Family {
        POT(64, 8_000_000L),
        EXTERNAL(64, 8_000_000L),
        SFM(32, 8_000_000L),
        MACHINE(128, 8_000_000L);

        private final int maxRows;
        private final long maxNanos;

        Family(int maxRows, long maxNanos) {
            this.maxRows = maxRows;
            this.maxNanos = maxNanos;
        }

        /** The family that can explain this row; null when there is none. */
        static Family of(Row row) {
            if (row.kind().equals("ae2_node")) {
                return AE_MODS.contains(row.mod()) && (row.name().contains("_bus") || row.name().contains("pattern_provider"))
                        ? EXTERNAL : null;
            }
            if (!BLOCK_KINDS.contains(row.kind())) {
                return null;
            }
            if (row.mod().startsWith("botanypots")) {
                return POT;
            }
            if (row.mod().equals("sfm")) {
                return SFM;
            }
            // Create addons keep their own mod id but share its kinetic blocks.
            return row.kind().equals("create_block") || MACHINE_MODS.contains(row.mod()) ? MACHINE : null;
        }

        // A switch instead of a stored method reference, so that a broken inspector only fails its own family.
        private Row.Inspection inspect(ServerLevel level, BlockPos pos, Row row) {
            return switch (this) {
                case POT -> PotInspector.inspect(level, pos, row);
                case EXTERNAL -> ExternalInspector.inspect(level, pos, row);
                case SFM, MACHINE -> AutomationInspector.inspect(level, pos, row);
            };
        }
    }

    private static final class Usage {
        private int rows;
        private long nanos;
        private boolean failureLogged;

        // The first call also loads the inspector's classes, so one slow family may not keep the others from being tried.
        private boolean allows(Family family, long totalNanos) {
            return rows == 0 || rows < family.maxRows && nanos < family.maxNanos && totalNanos < MAX_TOTAL_NANOS;
        }
    }

    /** Must run on the server thread with rows sorted from most to least expensive, because the budget is spent in that order. */
    public static List<Row> enrich(MinecraftServer server, List<Row> rows) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("Hotspots must be inspected on the server thread");
        }
        List<Row> enriched = new ArrayList<>(rows);
        Map<Family, Usage> usages = new EnumMap<>(Family.class);
        long total = 0;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            Family family = Family.of(row);
            if (family == null) {
                continue;
            }
            Usage usage = usages.computeIfAbsent(family, key -> new Usage());
            if (!usage.allows(family, total)) {
                continue;
            }
            long start = System.nanoTime();
            Row.Inspection inspection = inspect(server, family, row, usage);
            long nanos = System.nanoTime() - start;
            usage.rows++;
            usage.nanos += nanos;
            total += nanos;
            if (inspection != null) {
                enriched.set(i, row.withInspection(inspection));
            }
        }
        return List.copyOf(enriched);
    }

    /** True when this block and its horizontal neighbours can be read without loading a chunk. */
    static boolean loaded(ServerLevel level, BlockPos pos) {
        if (!chunkLoaded(level, pos)) {
            return false;
        }
        for (Direction side : Direction.Plane.HORIZONTAL) {
            if (!chunkLoaded(level, pos.relative(side))) {
                return false;
            }
        }
        return true;
    }

    private static boolean chunkLoaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ())) != null;
    }

    // Inspectors read optional mods, so an incompatible version may only cost the explanation and never the report.
    private static Row.Inspection inspect(MinecraftServer server, Family family, Row row, Usage usage) {
        try {
            Spot spot = row.spot();
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(spot.dim())));
            BlockPos pos = new BlockPos(spot.x(), spot.y(), spot.z());
            return level == null || !loaded(level, pos) ? null : family.inspect(level, pos, row);
        } catch (RuntimeException | LinkageError e) {
            if (!usage.failureLogged) {
                usage.failureLogged = true;
                LOGGER.warn("Could not inspect {} at {}, leaving out its explanation", row.name(), row.spot(), e);
            }
            return null;
        }
    }
}
