package com.betterlagwatch.mixin;

import com.betterlagwatch.integration.AeTiming;
import com.betterlagwatch.profiler.Sampler;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "appeng.me.service.TickManagerService", remap = false)
abstract class AeNodeMixin {
    @Coerce
    @WrapOperation(
            method = "tickQueue(Ljava/util/PriorityQueue;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lappeng/me/service/TickManagerService;unsafeTickingRequest(Lappeng/me/service/helpers/TickTracker;I)Lappeng/api/networking/ticking/TickRateModulation;"),
            require = 0)
    private Object betterlagwatch$timeNode(@Coerce Object service, @Coerce Object tracker, int elapsedTicks, Operation<Object> original) {
        if (Sampler.active()) {
            return AeTiming.node(tracker, original, service, tracker, elapsedTicks);
        }
        return original.call(service, tracker, elapsedTicks);
    }
}
