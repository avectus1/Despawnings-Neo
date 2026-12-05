package com.misanthropy.despawnings.mixin;

import com.misanthropy.despawnings.config.DespawningsConfig;
import com.misanthropy.despawnings.core.DespawnEligibility;
import net.minecraft.world.entity.monster.EnderMan;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({EnderMan.class})
public abstract class EnderManMixin {
   @Inject(
      method = {"requiresCustomPersistence"},
      at = {@At("RETURN")},
      cancellable = true
   )
   private void despawnings$letBlockCarriersDespawn(CallbackInfoReturnable<Boolean> cir) {
      if (cir.getReturnValueZ()) {
         EnderMan self = (EnderMan)(Object)this;
         if (!self.isPassenger() && self.getCarriedBlock() != null) {
            DespawningsConfig config = DespawningsConfig.getInstance();
            if (config.pickupDespawn.endermenCarryingBlocks
               && !config.isDimensionExcluded(self.level().dimension().location())
               && !DespawnEligibility.isProtected(self, config)) {
               cir.setReturnValue(false);
            }
         }
      }
   }
}
