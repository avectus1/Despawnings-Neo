package com.misanthropy.despawnings.core;

import com.misanthropy.despawnings.config.DespawningsConfig;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.npc.Npc;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.Tags.EntityTypes;

public final class DespawnEligibility {
   private static final Map<Class<?>, Boolean> BOSS_CLASS_CACHE = new ConcurrentHashMap<>();

   private DespawnEligibility() {
   }

   public static void clearCaches() {
      BOSS_CLASS_CACHE.clear();
   }

   public static boolean isProtected(Mob mob, DespawningsConfig config) {
      if (mob.hasCustomName() || mob.isNoAi() || mob.isInvulnerable()) {
         return true;
      } else if (!mob.isLeashed() && !mob.isVehicle()) {
         if (mob instanceof OwnableEntity ownable && ownable.getOwnerUUID() != null) {
            return true;
         } else if (mob instanceof AbstractHorse horse && horse.isTamed()) {
            return true;
         } else {
            return isBoss(mob) ? true : config.isExcluded(mob.getType());
         }
      } else {
         return true;
      }
   }

   public static boolean hasPersistentAnger(Mob mob) {
      return mob instanceof NeutralMob neutral && neutral.getPersistentAngerTarget() != null;
   }

   public static boolean isBoss(Mob mob) {
      if (!(mob instanceof WitherBoss) && !(mob instanceof EnderDragon)) {
         EntityType<?> type = mob.getType();
         return type.is(EntityTypes.BOSSES) ? true : BOSS_CLASS_CACHE.computeIfAbsent(mob.getClass(), clazz -> {
            String name = clazz.getSimpleName().toLowerCase(Locale.ROOT);
            return name.contains("boss");
         });
      } else {
         return true;
      }
   }

   public static boolean canCull(Mob mob, double distanceToPlayerSq, DespawningsConfig config) {
      if (mob.isRemoved() || mob.isPassenger()) {
         return false;
      } else if (isProtected(mob, config)) {
         return false;
      } else if (!config.density.cullNpcs && mob instanceof Npc) {
         return false;
      } else if (mob.requiresCustomPersistence()) {
         return false;
      } else if (mob.getTarget() instanceof Player) {
         return false;
      } else {
         double protectRadius = config.density.protectRadius;
         if (distanceToPlayerSq < protectRadius * protectRadius) {
            return false;
         } else {
            return mob.isPersistenceRequired() && !isPickupPersistenceOnly(mob) && !config.density.cullPersistentMobs
               ? false
               : mob.removeWhenFarAway(distanceToPlayerSq) || config.density.cullAnimals;
         }
      }
   }

   public static boolean isPickupPersistenceOnly(Mob mob) {
      return mob instanceof DespawningsMob duck && duck.despawnings$pickupPersistenceOnly();
   }

   public static double nearestPlayerDistanceSq(Entity entity, List<? extends Player> players) {
      double best = Double.MAX_VALUE;
      int i = 0;

      for (int size = players.size(); i < size; i++) {
         Player player = players.get(i);
         if (!player.isSpectator() && player.isAlive()) {
            double distance = player.distanceToSqr(entity);
            if (distance < best) {
               best = distance;
            }
         }
      }

      return best;
   }
}
