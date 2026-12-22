package com.betterlagwatch.commands;

import com.betterlagwatch.profiler.Spot;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

final class HighlightLifecycle {
    private record Active(long shownAt, Runnable remove) {
    }

    private final long durationNanos;
    private final Map<UUID, Map<Spot, Active>> viewers = new HashMap<>();

    HighlightLifecycle(long durationNanos) {
        this.durationNanos = durationNanos;
    }

    void show(UUID viewer, Spot spot, long now, Runnable remove) {
        Active previous = viewers.computeIfAbsent(viewer, id -> new HashMap<>()).put(spot, new Active(now, remove));
        if (previous != null) {
            previous.remove().run();
        }
    }

    // The dimension lookup returns null for a viewer who is offline.
    void tick(long now, Function<UUID, String> dimension) {
        for (Iterator<Map.Entry<UUID, Map<Spot, Active>>> all = viewers.entrySet().iterator(); all.hasNext(); ) {
            Map.Entry<UUID, Map<Spot, Active>> entry = all.next();
            String current = dimension.apply(entry.getKey());
            for (Iterator<Map.Entry<Spot, Active>> each = entry.getValue().entrySet().iterator(); each.hasNext(); ) {
                Map.Entry<Spot, Active> highlight = each.next();
                Active active = highlight.getValue();
                if (now - active.shownAt() >= durationNanos || !highlight.getKey().dim().equals(current)) {
                    each.remove();
                    active.remove().run();
                }
            }
            if (entry.getValue().isEmpty()) {
                all.remove();
            }
        }
    }

    void clear(UUID viewer) {
        Map<Spot, Active> highlights = viewers.remove(viewer);
        if (highlights != null) {
            highlights.values().forEach(active -> active.remove().run());
        }
    }

    void clearAll() {
        List.copyOf(viewers.keySet()).forEach(this::clear);
    }
}
