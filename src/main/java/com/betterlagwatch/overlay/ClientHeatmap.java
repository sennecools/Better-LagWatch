package com.betterlagwatch.overlay;

import java.util.List;

/** The heatmap last received from the server. Only used on the client's main thread. */
public final class ClientHeatmap {
    private static List<HeatmapPayload.Entry> entries = List.of();

    private ClientHeatmap() {
    }

    /** An immutable snapshot, in the order the server sent it. */
    public static List<HeatmapPayload.Entry> entries() {
        return entries;
    }

    public static void clear() {
        entries = List.of();
    }

    static void accept(HeatmapPayload payload) {
        entries = payload.entries();
    }
}
