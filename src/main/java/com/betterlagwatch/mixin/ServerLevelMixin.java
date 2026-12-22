package com.betterlagwatch.mixin;

import com.betterlagwatch.profiler.EntityCounter;
import com.betterlagwatch.profiler.Sampler;
import com.betterlagwatch.profiler.VanillaTiming;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerLevel.class)
abstract class ServerLevelMixin implements EntityCounter {
    @Shadow
    @Final
    private PersistentEntitySectionManager<Entity> entityManager;

    @Override
    public int betterlagwatch$entityCount() {
        return entityManager.count();
    }

    @WrapOperation(
            method = "tickNonPassenger(Lnet/minecraft/world/entity/Entity;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;tick()V"))
    private void betterlagwatch$timeEntity(Entity entity, Operation<Void> original) {
        betterlagwatch$time(entity, original);
    }

    @WrapOperation(
            method = "tickPassenger(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;rideTick()V"))
    private void betterlagwatch$timePassenger(Entity passenger, Operation<Void> original) {
        betterlagwatch$time(passenger, original);
    }

    @Unique
    private void betterlagwatch$time(Entity entity, Operation<Void> original) {
        if (Sampler.active()) {
            VanillaTiming.entity((ServerLevel) (Object) this, entity, original);
        } else {
            original.call(entity);
        }
    }
}
