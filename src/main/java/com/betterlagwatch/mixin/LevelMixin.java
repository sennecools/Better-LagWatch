package com.betterlagwatch.mixin;

import com.betterlagwatch.profiler.Sampler;
import com.betterlagwatch.profiler.VanillaTiming;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Level.class)
abstract class LevelMixin {
    @WrapOperation(
            method = "tickBlockEntities()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V"))
    private void betterlagwatch$timeBlockEntity(TickingBlockEntity ticker, Operation<Void> original) {
        if (Sampler.active() && (Object) this instanceof ServerLevel level) {
            VanillaTiming.blockEntity(level, ticker, original);
        } else {
            original.call(ticker);
        }
    }
}
