package com.betterlagwatch.mixin;

import com.betterlagwatch.integration.AeServices;
import com.betterlagwatch.integration.AeTiming;
import com.betterlagwatch.profiler.Sampler;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "appeng.me.Grid", remap = false)
abstract class AeGridMixin {
    @WrapMethod(method = {"onServerStartTick()V", "onServerEndTick()V"}, require = 0)
    private void betterlagwatch$timeServerTick(Operation<Void> original) {
        if (Sampler.active()) {
            AeTiming.grid(this, original);
        } else {
            original.call();
        }
    }

    @WrapMethod(
            method = {
                "onLevelStartTick(Lnet/minecraft/world/level/Level;)V",
                "onLevelEndTick(Lnet/minecraft/world/level/Level;)V"
            },
            require = 0)
    private void betterlagwatch$timeLevelTick(Level level, Operation<Void> original) {
        if (Sampler.active()) {
            AeTiming.grid(this, original, level);
        } else {
            original.call(level);
        }
    }

    @WrapOperation(
            method = {"onServerStartTick()V", "onServerEndTick()V"},
            at = {
                @At(value = "INVOKE", target = "Lappeng/api/networking/IGridServiceProvider;onServerStartTick()V"),
                @At(value = "INVOKE", target = "Lappeng/api/networking/IGridServiceProvider;onServerEndTick()V")
            },
            require = 0)
    private void betterlagwatch$timeServerService(@Coerce Object service, Operation<Void> original) {
        if (Sampler.active()) {
            AeServices.time(service, original, service);
        } else {
            original.call(service);
        }
    }

    @WrapOperation(
            method = {
                "onLevelStartTick(Lnet/minecraft/world/level/Level;)V",
                "onLevelEndTick(Lnet/minecraft/world/level/Level;)V"
            },
            at = {
                @At(value = "INVOKE", target = "Lappeng/api/networking/IGridServiceProvider;onLevelStartTick(Lnet/minecraft/world/level/Level;)V"),
                @At(value = "INVOKE", target = "Lappeng/api/networking/IGridServiceProvider;onLevelEndTick(Lnet/minecraft/world/level/Level;)V")
            },
            require = 0)
    private void betterlagwatch$timeLevelService(@Coerce Object service, Level level, Operation<Void> original) {
        if (Sampler.active()) {
            AeServices.time(service, original, service, level);
        } else {
            original.call(service, level);
        }
    }
}
