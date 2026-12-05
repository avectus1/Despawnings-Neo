package com.misanthropy.despawnings.handler;

import com.misanthropy.despawnings.command.DespawningsCommands;
import com.misanthropy.despawnings.config.DespawningsConfig;
import com.misanthropy.despawnings.core.DespawnEligibility;
import com.misanthropy.despawnings.core.DespawningsMob;
import com.misanthropy.despawnings.core.EntitySweeper;
import com.misanthropy.despawnings.mixin.ItemEntityAccessor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Npc;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.MobDespawnEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = "despawnings")
public final class DespawningsEvents {
   private static final int NEVER_DESPAWN_AGE = -32768;

   private DespawningsEvents() {
   }

   @SubscribeEvent
   public static void onRegisterCommands(RegisterCommandsEvent event) {
      DespawningsCommands.register(event.getDispatcher());
   }

   @SubscribeEvent
   public static void onServerTick(ServerTickEvent.Post event) {
      EntitySweeper.onServerTick(event);
   }

   @SubscribeEvent
   public static void onServerStopped(ServerStoppedEvent event) {
      EntitySweeper.reset();
      DespawnEligibility.clearCaches();
   }

   @SubscribeEvent
   public static void onAllowDespawn(MobDespawnEvent event) {
      if (event.getResult() == MobDespawnEvent.Result.DEFAULT) {
         ServerLevel level = event.getLevel().getLevel();
         if (level.players().isEmpty()) {
            DespawningsConfig config = DespawningsConfig.getInstance();
            if (config.despawnDistance.despawnWhenDimensionHasNoPlayers) {
               if (!config.isDimensionExcluded(level.dimension().location())) {
                  Mob mob = event.getEntity();
                  // NeoForge fires this event before vanilla's persistence checks, so respect them here
                  if (mob.isPersistenceRequired() || mob.requiresCustomPersistence()) {
                     return;
                  }

                  if (!(mob instanceof Npc) && !DespawnEligibility.hasPersistentAnger(mob)) {
                     if (mob.removeWhenFarAway(Double.MAX_VALUE)) {
                        if (!DespawnEligibility.isProtected(mob, config)) {
                           // NeoForge discards the mob itself on ALLOW, bypassing the checkDespawn redirect
                           if (mob instanceof DespawningsMob duck) {
                              duck.despawnings$dropOnDespawn();
                           }

                           event.setResult(MobDespawnEvent.Result.ALLOW);
                        }
                     }
                  }
               }
            }
         }
      }
   }

   @SubscribeEvent(
      priority = EventPriority.HIGH
   )
   public static void onFinalizeSpawn(FinalizeSpawnEvent event) {
      if (!event.isSpawnCancelled() && !event.isCanceled()) {
         DespawningsConfig config = DespawningsConfig.getInstance();
         DespawningsConfig.SpawnLimits limits = config.spawnLimits;
         if (limits.enabled) {
            if (isLimitedSpawnType(event.getSpawnType(), limits)) {
               ServerLevel level = event.getLevel().getLevel();
               if (!config.isDimensionExcluded(level.dimension().location())) {
                  Mob mob = event.getEntity();
                  if (!config.isExcluded(mob.getType()) && !DespawnEligibility.isBoss(mob)) {
                     EntitySweeper.LevelStats stats = EntitySweeper.statsFor(level);
                     if (stats != null) {
                        if (limits.maxMobsPerDimension > 0 && stats.totalMobs >= limits.maxMobsPerDimension) {
                           event.setSpawnCancelled(true);
                        } else if (event.getSpawnType() == MobSpawnType.SPAWNER) {
                           if (limits.maxMobsInArea > 0
                              && sameTypeNearby(level, mob, event.getX(), event.getY(), event.getZ(), limits.areaChunkRadius) >= limits.maxMobsInArea) {
                              event.setSpawnCancelled(true);
                           }
                        } else {
                           if (limits.maxMobsPerChunk > 0) {
                              long key = EntitySweeper.chunkKey(event.getX(), event.getZ());
                              if (stats.mobsPerChunk.get(key) >= limits.maxMobsPerChunk) {
                                 event.setSpawnCancelled(true);
                                 return;
                              }
                           }

                           if (limits.maxMobsInArea > 0) {
                              int nearby = EntitySweeper.areaMobCount(stats, event.getX(), event.getZ(), limits.areaChunkRadius);
                              if (nearby >= limits.maxMobsInArea) {
                                 event.setSpawnCancelled(true);
                              }
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static int sameTypeNearby(ServerLevel level, Mob mob, double x, double y, double z, int chunkRadius) {
      double half = chunkRadius * 16.0 + 8.0;
      AABB area = new AABB(x - half, y - 32.0, z - half, x + half, y + 32.0, z + half);
      return level.getEntities(mob.getType(), area, Entity::isAlive).size();
   }

   private static boolean isLimitedSpawnType(MobSpawnType type, DespawningsConfig.SpawnLimits limits) {
      if (type == null) {
         return false;
      } else {
         return switch (type) {
            case NATURAL -> limits.denyNaturalSpawns;
            case CHUNK_GENERATION -> limits.denyChunkGenerationSpawns;
            case SPAWNER -> limits.denySpawnerSpawns;
            default -> false;
         };
      }
   }

   @SubscribeEvent(
      priority = EventPriority.LOWEST
   )
   public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
      if (!event.isCanceled() && !event.getLevel().isClientSide()) {
         Entity entity = event.getEntity();
         if (entity instanceof Mob mob) {
            if (event.getLevel() instanceof ServerLevel level) {
               EntitySweeper.onMobAdded(level, mob);
            }
         } else {
            if (entity instanceof ItemEntity item) {
               clampItemLifetime(item);
            }
         }
      }
   }

   @SubscribeEvent
   public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
      if (!event.getLevel().isClientSide()) {
         if (event.getEntity() instanceof Mob mob && event.getLevel() instanceof ServerLevel level) {
            EntitySweeper.onMobRemoved(level, mob);
         }
      }
   }

   private static void clampItemLifetime(ItemEntity item) {
      DespawningsConfig.ItemEntities config = DespawningsConfig.getInstance().itemEntities;
      if (config.enabled && config.maxLifetimeTicks > 0) {
         if (item.lifespan < Integer.MAX_VALUE && ((ItemEntityAccessor)item).despawnings$getAge() != -32768) {
            if (item.lifespan > config.maxLifetimeTicks) {
               item.lifespan = config.maxLifetimeTicks;
            }
         }
      }
   }
}
