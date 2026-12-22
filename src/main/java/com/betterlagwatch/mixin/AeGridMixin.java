package com.betterlagwatch.mixin;

import com.betterlagwatch.integration.AeTiming;
import com.betterlagwatch.profiler.Sampler;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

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
}
