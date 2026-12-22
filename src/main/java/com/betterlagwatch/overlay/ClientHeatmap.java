package com.betterlagwatch.overlay;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The heatmap last received from the server. Only used on the client's main thread. */
public final class ClientHeatmap {
    private static List<HeatmapPayload.Entry> entries = List.of();

    private ClientHeatmap() {
    }

    /** An immutable snapshot with one entry per block, in the order the server sent it. */
    public static List<HeatmapPayload.Entry> entries() {
        return entries;
    }

    public static void clear() {
        entries = List.of();
    }

    static void accept(HeatmapPayload payload) {
        entries = merged(payload.entries());
    }

    /** Sums entries on the same block under the first label, so no block is drawn twice. */
    static List<HeatmapPayload.Entry> merged(List<HeatmapPayload.Entry> entries) {
        Map<Block, HeatmapPayload.Entry> blocks = new LinkedHashMap<>();
        for (HeatmapPayload.Entry entry : entries) {
            blocks.merge(new Block(entry.dim(), entry.x(), entry.y(), entry.z()), entry,
                    (first, next) -> new HeatmapPayload.Entry(first.dim(), first.x(), first.y(), first.z(),
                            first.microsPerTick() + next.microsPerTick(), first.label()));
        }
        return List.copyOf(blocks.values());
    }

    private record Block(String dim, int x, int y, int z) {
    }
}
