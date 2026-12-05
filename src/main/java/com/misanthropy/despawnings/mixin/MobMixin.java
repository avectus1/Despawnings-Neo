package com.misanthropy.despawnings.mixin;

import com.misanthropy.despawnings.config.DespawningsConfig;
import com.misanthropy.despawnings.core.DespawnEligibility;
import com.misanthropy.despawnings.core.DespawningsMob;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.npc.Npc;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({Mob.class})
public abstract class MobMixin extends LivingEntity implements DespawningsMob {
   @Unique
   private static final EquipmentSlot[] DESPAWNINGS$SLOTS = EquipmentSlot.values();
   @Shadow
   private boolean persistenceRequired;
   @Unique
   private boolean despawnings$pickedItems = false;
   @Unique
   private boolean despawnings$isSetPersistentByOther = false;
   @Unique
   private boolean despawnings$persistentBeforePickup = false;
   @Unique
   private boolean despawnings$alreadyDropped = false;
   @Unique
   private long despawnings$countedChunk = Long.MIN_VALUE;

   @Shadow
   protected abstract float getEquipmentDropChance(EquipmentSlot var1);

   protected MobMixin(EntityType<? extends LivingEntity> entityType, Level level) {
      super(entityType, level);
   }

   @Inject(
      method = {"setItemSlotAndDropWhenKilled"},
      at = {@At("HEAD")}
   )
   private void despawnings$onSetItemSlotAndDropWhenKilled(EquipmentSlot slot, ItemStack stack, CallbackInfo ci) {
      if (!this.despawnings$pickedItems) {
         this.despawnings$pickedItems = true;
         this.despawnings$persistentBeforePickup = this.persistenceRequired;
      }
   }

   @Inject(
      method = {"setItemSlotAndDropWhenKilled"},
      at = {@At("TAIL")}
   )
   private void despawnings$afterSetItemSlotAndDropWhenKilled(EquipmentSlot slot, ItemStack stack, CallbackInfo ci) {
      this.despawnings$clearPickupPersistence();
   }

   @Inject(
      method = {"setPersistenceRequired"},
      at = {@At("HEAD")}
   )
   private void despawnings$onSetPersistenceRequired(CallbackInfo ci) {
      this.despawnings$isSetPersistentByOther = true;
   }

   @Redirect(
      method = {"checkDespawn"},
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/world/entity/Mob;isPersistenceRequired()Z"
      )
   )
   private boolean despawnings$redirectIsPersistenceRequired(Mob instance) {
      return this.despawnings$pickupPersistenceOnly() ? !this.despawnings$isEligibleForDespawnOverride() : instance.isPersistenceRequired();
   }

   @Redirect(
      method = {"checkDespawn"},
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/world/entity/Mob;discard()V"
      )
   )
   private void despawnings$redirectDiscard(Mob instance) {
      this.despawnings$dropOnDespawn();
      instance.discard();
   }

   @Redirect(
      method = {"checkDespawn"},
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/world/entity/MobCategory;getDespawnDistance()I"
      ),
      require = 0
   )
   private int despawnings$despawnDistance(MobCategory category) {
      DespawningsConfig config = DespawningsConfig.getInstance();
      return config.despawnDistance.enabled && !this.despawnings$dimensionExcluded(config)
         ? config.distancesFor(category).despawnDistance
         : category.getDespawnDistance();
   }

   @Redirect(
      method = {"checkDespawn"},
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/world/entity/MobCategory;getNoDespawnDistance()I"
      ),
      require = 0
   )
   private int despawnings$noDespawnDistance(MobCategory category) {
      DespawningsConfig config = DespawningsConfig.getInstance();
      return config.despawnDistance.enabled && !this.despawnings$dimensionExcluded(config)
         ? config.distancesFor(category).keepAliveDistance
         : category.getNoDespawnDistance();
   }

   @ModifyConstant(
      method = {"checkDespawn"},
      constant = {@Constant(
         intValue = 600
      )},
      require = 0
   )
   private int despawnings$idleTicks(int vanilla) {
      DespawningsConfig config = DespawningsConfig.getInstance();
      return config.softDespawn.enabled && !this.despawnings$dimensionExcluded(config) ? config.softDespawn.idleTicks : vanilla;
   }

   @ModifyConstant(
      method = {"checkDespawn"},
      constant = {@Constant(
         intValue = 800
      )},
      require = 0
   )
   private int despawnings$softDespawnChance(int vanilla) {
      DespawningsConfig config = DespawningsConfig.getInstance();
      return config.softDespawn.enabled && !this.despawnings$dimensionExcluded(config) ? Math.max(1, config.softDespawn.chanceDenominator) : vanilla;
   }

   @Inject(
      method = {"addAdditionalSaveData"},
      at = {@At("TAIL")}
   )
   private void despawnings$onAddAdditionalSaveData(CompoundTag tag, CallbackInfo ci) {
      if (this.despawnings$pickedItems || this.despawnings$isSetPersistentByOther || this.despawnings$persistentBeforePickup) {
         CompoundTag customTag = new CompoundTag();
         customTag.putBoolean("PickedItems", this.despawnings$pickedItems);
         customTag.putBoolean("SetPersistentByOther", this.despawnings$isSetPersistentByOther);
         customTag.putBoolean("PersistentBeforePickup", this.despawnings$persistentBeforePickup);
         tag.put("DespawningsData", customTag);
      }
   }

   @Inject(
      method = {"readAdditionalSaveData"},
      at = {@At("TAIL")}
   )
   private void despawnings$onReadAdditionalSaveData(CompoundTag tag, CallbackInfo ci) {
      if (tag.contains("DespawningsData", 10)) {
         CompoundTag customTag = tag.getCompound("DespawningsData");
         this.despawnings$pickedItems = customTag.getBoolean("PickedItems");
         this.despawnings$isSetPersistentByOther = customTag.getBoolean("SetPersistentByOther");
         this.despawnings$persistentBeforePickup = customTag.getBoolean("PersistentBeforePickup");
      } else if (this.persistenceRequired) {
         this.despawnings$persistentBeforePickup = true;

         for (EquipmentSlot slot : DESPAWNINGS$SLOTS) {
            if (this.getEquipmentDropChance(slot) > 1.0F) {
               this.despawnings$pickedItems = true;
               this.despawnings$persistentBeforePickup = false;
               break;
            }
         }
      }

      this.despawnings$clearPickupPersistence();
   }

   @Unique
   private void despawnings$clearPickupPersistence() {
      if (this.despawnings$pickupPersistenceOnly() && DespawningsConfig.getInstance().pickupDespawn.enabled) {
         this.persistenceRequired = false;
      }
   }

   @Override
   public boolean despawnings$pickedUpItems() {
      return this.despawnings$pickedItems;
   }

   @Override
   public boolean despawnings$pickupPersistenceOnly() {
      return this.despawnings$pickedItems && !this.despawnings$isSetPersistentByOther && !this.despawnings$persistentBeforePickup;
   }

   @Override
   public long despawnings$countedChunk() {
      return this.despawnings$countedChunk;
   }

   @Override
   public void despawnings$setCountedChunk(long chunkKey) {
      this.despawnings$countedChunk = chunkKey;
   }

   @Override
   public void despawnings$dropOnDespawn() {
      if (!this.despawnings$alreadyDropped) {
         Mob self = (Mob)(Object)this;
         if (this.despawnings$pickedItems || self instanceof EnderMan) {
            DespawningsConfig config = DespawningsConfig.getInstance();
            if (config.pickupDespawn.dropItemsOnDespawn) {
               if (!self.level().isClientSide) {
                  this.despawnings$alreadyDropped = true;
                  List<ItemEntity> drops = null;
                  if (self instanceof EnderMan enderMan && enderMan.getCarriedBlock() != null) {
                     ItemStack block = new ItemStack(enderMan.getCarriedBlock().getBlock());
                     enderMan.setCarriedBlock(null);
                     if (!block.isEmpty()) {
                        drops = new ArrayList<>(4);
                        drops.add(new ItemEntity(self.level(), self.getX(), self.getY(), self.getZ(), block));
                     }
                  }

                  for (EquipmentSlot slot : DESPAWNINGS$SLOTS) {
                     ItemStack stack = self.getItemBySlot(slot);
                     if (this.despawnings$pickedItems && !stack.isEmpty() && !(this.getEquipmentDropChance(slot) <= 1.0F) && !EnchantmentHelper.has(stack, EnchantmentEffectComponents.PREVENT_EQUIPMENT_DROP)) {
                        ItemEntity itemEntity = new ItemEntity(self.level(), self.getX(), self.getY(), self.getZ(), stack.copy());
                        itemEntity.setDefaultPickUpDelay();
                        if (drops == null) {
                           drops = new ArrayList<>(4);
                        }

                        drops.add(itemEntity);
                     }
                  }

                  if (drops != null) {
                     if (config.pickupDespawn.fireLivingDropsEvent) {
                        LivingDropsEvent event = new LivingDropsEvent(self, this.damageSources().generic(), drops, false);
                        if (NeoForge.EVENT_BUS.post(event).isCanceled()) {
                           return;
                        }

                        drops = new ArrayList<>(event.getDrops());
                     }

                     for (ItemEntity item : drops) {
                        self.level().addFreshEntity(item);
                     }
                  }
               }
            }
         }
      }
   }

   @Unique
   private boolean despawnings$dimensionExcluded(DespawningsConfig config) {
      return config.isDimensionExcluded(this.level().dimension().location());
   }

   @Unique
   private boolean despawnings$isEligibleForDespawnOverride() {
      if (!this.despawnings$pickupPersistenceOnly()) {
         return false;
      } else {
         DespawningsConfig config = DespawningsConfig.getInstance();
         if (config.pickupDespawn.enabled && !this.despawnings$dimensionExcluded(config)) {
            Mob self = (Mob)(Object)this;
            return !(self instanceof Npc) && !DespawnEligibility.hasPersistentAnger(self) ? !DespawnEligibility.isProtected(self, config) : false;
         } else {
            return false;
         }
      }
   }
}
