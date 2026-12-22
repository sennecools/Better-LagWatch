package com.betterlagwatch.mixin;

import com.betterlagwatch.integration.IdTiming;
import com.betterlagwatch.profiler.Sampler;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "org.cyclops.integrateddynamics.core.network.PartNetworkElement", remap = false)
public abstract class IdPartMixin {
    @WrapMethod(method = "update(Lorg/cyclops/integrateddynamics/api/network/INetwork;)V", require = 0, remap = false)
    private void betterlagwatch$timeUpdate(@Coerce Object network, Operation<Void> original) {
        if (!Sampler.active()) {
            original.call(network);
            return;
        }
        long start = System.nanoTime();
        try {
            original.call(network);
        } finally {
            IdTiming.record(this, System.nanoTime() - start);
        }
    }
}
