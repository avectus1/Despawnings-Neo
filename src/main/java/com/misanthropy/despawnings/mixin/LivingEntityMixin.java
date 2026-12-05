package com.misanthropy.despawnings.mixin;

import com.misanthropy.despawnings.config.DespawningsConfig;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin({LivingEntity.class})
public abstract class LivingEntityMixin extends Entity {
   @Unique
   private int despawnings$pushBudgetTick = -1;
   @Unique
   private int despawnings$pushesThisTick = 0;

   @Shadow
   protected abstract void doPush(Entity var1);

   public LivingEntityMixin(EntityType<?> entityType, Level level) {
      super(entityType, level);
   }

   @Redirect(
      method = {"pushEntities"},
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/world/entity/LivingEntity;doPush(Lnet/minecraft/world/entity/Entity;)V"
      ),
      require = 0
   )
   private void despawnings$limitPushes(LivingEntity self, Entity other) {
      DespawningsConfig.Collisions collisions = DespawningsConfig.getInstance().collisions;
      if (!collisions.enabled) {
         this.doPush(other);
      } else {
         if (this.tickCount != this.despawnings$pushBudgetTick) {
            this.despawnings$pushBudgetTick = this.tickCount;
            this.despawnings$pushesThisTick = 0;
         }

         if (this.despawnings$pushesThisTick < collisions.maxPushesPerTick) {
            this.despawnings$pushesThisTick++;
            this.doPush(other);
         }
      }
   }
}
