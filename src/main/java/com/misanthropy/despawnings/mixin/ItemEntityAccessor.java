package com.misanthropy.despawnings.mixin;

import java.util.UUID;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin({ItemEntity.class})
public interface ItemEntityAccessor {
   @Accessor("age")
   int despawnings$getAge();

   @Accessor("age")
   void despawnings$setAge(int var1);

   @Accessor("pickupDelay")
   int despawnings$getPickupDelay();

   @Accessor("pickupDelay")
   void despawnings$setPickupDelay(int var1);

   @Accessor("target")
   UUID despawnings$getTarget();
}
