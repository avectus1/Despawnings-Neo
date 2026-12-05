package com.misanthropy.despawnings.mixin;

import net.minecraft.world.entity.ExperienceOrb;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin({ExperienceOrb.class})
public interface ExperienceOrbAccessor {
   @Accessor("count")
   int despawnings$getCount();

   @Accessor("count")
   void despawnings$setCount(int var1);

   @Accessor("age")
   int despawnings$getAge();

   @Accessor("age")
   void despawnings$setAge(int var1);
}
