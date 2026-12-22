package com.betterlagwatch.profiler;

/** Implemented by every ServerLevel through a mixin, because vanilla keeps its loaded entity count private. */
public interface EntityCounter {
    int betterlagwatch$entityCount();
}
