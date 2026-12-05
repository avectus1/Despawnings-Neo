package com.misanthropy.despawnings.core;

import com.misanthropy.despawnings.config.DespawningsConfig;
import com.misanthropy.despawnings.mixin.ExperienceOrbAccessor;
import com.misanthropy.despawnings.mixin.ItemEntityAccessor;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

public final class EntitySweeper {
   private static final Logger LOGGER = LogUtils.getLogger();
   private static final int NEVER_PICKUP_DELAY = 32767;
   private static final int NEVER_DESPAWN_AGE = -32768;
   private static final int MERGE_AGE_LIMIT = 6000;
   private static final Map<ResourceKey<Level>, EntitySweeper.LevelStats> STATS = new HashMap<>();
   private static int tickCounter = 0;
   private static final Comparator<EntitySweeper.Candidate> FARTHEST_FIRST = Comparator.comparingDouble(EntitySweeper.Candidate::distanceSq).reversed();

   private EntitySweeper() {
   }

   public static void onServerTick(ServerTickEvent.Post event) {
      {
         DespawningsConfig config = DespawningsConfig.getInstance();
         if (needsSweeping(config)) {
            if (++tickCounter >= config.density.sweepIntervalTicks) {
               tickCounter = 0;
               EntitySweeper.SweepResult total = EntitySweeper.SweepResult.EMPTY;

               for (ServerLevel level : event.getServer().getAllLevels()) {
                  total = total.plus(sweepLevel(level, config));
               }

               if (config.density.logCulls && !total.isEmpty()) {
                  LOGGER.info(
                     "[Despawnings] sweep: culled {} mobs, merged {} item stacks ({} deleted), merged {} xp orbs",
                     new Object[]{total.mobsCulled(), total.itemsMerged(), total.itemsCulled(), total.orbsMerged()}
                  );
               }
            }
         }
      }
   }

   private static boolean needsSweeping(DespawningsConfig config) {
      return config.density.enabled
         || config.itemEntities.enabled && (config.itemEntities.merge || config.itemEntities.maxPerChunk > 0)
         || config.experienceOrbs.merge
         || config.spawnLimits.enabled;
   }

   public static EntitySweeper.SweepResult sweepAll(MinecraftServer server) {
      DespawningsConfig config = DespawningsConfig.getInstance();
      EntitySweeper.SweepResult total = EntitySweeper.SweepResult.EMPTY;

      for (ServerLevel level : server.getAllLevels()) {
         total = total.plus(sweepLevel(level, config));
      }

      return total;
   }

   public static EntitySweeper.SweepResult sweepLevel(ServerLevel level, DespawningsConfig config) {
      EntitySweeper.LevelStats stats = STATS.computeIfAbsent(level.dimension(), key -> new EntitySweeper.LevelStats());
      stats.mobsPerChunk.clear();
      stats.totalMobs = 0;
      boolean dimensionExcluded = config.isDimensionExcluded(level.dimension().location());
      boolean wantMobs = config.density.enabled && !dimensionExcluded;
      boolean wantItems = config.itemEntities.enabled && !dimensionExcluded && (config.itemEntities.merge || config.itemEntities.maxPerChunk > 0);
      boolean wantOrbs = config.experienceOrbs.merge && !dimensionExcluded;
      Long2ObjectOpenHashMap<EntitySweeper.ChunkBucket> buckets = new Long2ObjectOpenHashMap();
      List<ItemEntity> allItems = null;
      List<ExperienceOrb> allOrbs = null;

      for (Entity entity : level.getAllEntities()) {
         if (!entity.isRemoved() && !(entity instanceof Player)) {
            if (entity instanceof Mob mob) {
               long key = mob.chunkPosition().toLong();
               stats.totalMobs++;
               stats.mobsPerChunk.addTo(key, 1);
               if (mob instanceof DespawningsMob duck) {
                  duck.despawnings$setCountedChunk(key);
               }

               if (wantMobs) {
                  bucket(buckets, key).addMob(mob);
               }
            } else if (wantItems && entity instanceof ItemEntity item) {
               if (allItems == null) {
                  allItems = new ArrayList<>();
               }

               allItems.add(item);
               if (config.itemEntities.maxPerChunk > 0) {
                  bucket(buckets, item.chunkPosition().toLong()).addItem(item);
               }
            } else if (wantOrbs && entity instanceof ExperienceOrb orb) {
               if (allOrbs == null) {
                  allOrbs = new ArrayList<>();
               }

               allOrbs.add(orb);
            }
         }
      }

      if (buckets.isEmpty() && allItems == null && allOrbs == null) {
         return EntitySweeper.SweepResult.EMPTY;
      } else {
         int totalMobsAtStart = stats.totalMobs;
         List<? extends Player> players = level.players();
         int itemsMerged = 0;
         int itemsCulled = 0;
         int orbsMerged = 0;
         int mobsCulled = 0;
         DespawningsConfig.Density density = config.density;
         int perChunkCap = density.maxMobsPerChunk;
         int perTypeCap = density.maxSameTypePerChunk;
         int dimensionCap = density.maxMobsPerDimension;
         boolean overDimensionCap = wantMobs && dimensionCap > 0 && totalMobsAtStart > dimensionCap;
         int chunkWorkThreshold = smallestPositive(perChunkCap, perTypeCap);
         int removalBudget = density.maxRemovalsPerSweep > 0 ? density.maxRemovalsPerSweep : Integer.MAX_VALUE;
         List<EntitySweeper.Candidate> dimensionCandidates = overDimensionCap ? new ArrayList<>() : null;
         if (allItems != null && config.itemEntities.merge) {
            itemsMerged = mergeItems(allItems, config.itemEntities.mergeRadius);
         }

         if (allOrbs != null) {
            orbsMerged = mergeOrbs(allOrbs, config.experienceOrbs.mergeRadius, config.experienceOrbs.maxMergedCount);
         }

         ObjectIterator remaining = buckets.values().iterator();

         while (remaining.hasNext()) {
            EntitySweeper.ChunkBucket chunkBucket = (EntitySweeper.ChunkBucket)remaining.next();
            if (chunkBucket.items != null && config.itemEntities.maxPerChunk > 0) {
               itemsCulled += trimItems(chunkBucket.items, config.itemEntities.maxPerChunk);
            }

            List<Mob> mobs = chunkBucket.mobs;
            if (mobs != null
               && wantMobs
               && (overDimensionCap || chunkWorkThreshold != 0 && mobs.size() > chunkWorkThreshold)
               && (removalBudget > 0 || overDimensionCap)) {
               List<EntitySweeper.Candidate> candidates = new ArrayList<>(mobs.size());
               int i = 0;

               for (int size = mobs.size(); i < size; i++) {
                  Mob mob = mobs.get(i);
                  double distanceSq = DespawnEligibility.nearestPlayerDistanceSq(mob, players);
                  if (DespawnEligibility.canCull(mob, distanceSq, config)) {
                     candidates.add(new EntitySweeper.Candidate(mob, distanceSq));
                  }
               }

               if (!candidates.isEmpty()) {
                  candidates.sort(FARTHEST_FIRST);
                  i = mobs.size();
                  if (perTypeCap > 0 && removalBudget > 0) {
                     Object2IntOpenHashMap<EntityType<?>> perType = new Object2IntOpenHashMap();
                     perType.defaultReturnValue(0);
                     int ix = 0;

                     for (int sizex = mobs.size(); ix < sizex; ix++) {
                        perType.addTo(mobs.get(ix).getType(), 1);
                     }

                     for (int ixx = 0; ixx < candidates.size() && removalBudget > 0; ixx++) {
                        EntitySweeper.Candidate candidate = candidates.get(ixx);
                        EntityType<?> type = candidate.mob().getType();
                        if (perType.getInt(type) > perTypeCap) {
                           cull(candidate.mob(), config);
                           perType.addTo(type, -1);
                           candidates.set(ixx, null);
                           i--;
                           mobsCulled++;
                           removalBudget--;
                        }
                     }
                  }

                  if (perChunkCap > 0 && i > perChunkCap && removalBudget > 0) {
                     for (int ix = 0; ix < candidates.size() && i > perChunkCap && removalBudget > 0; ix++) {
                        EntitySweeper.Candidate candidate = candidates.get(ix);
                        if (candidate != null) {
                           cull(candidate.mob(), config);
                           candidates.set(ix, null);
                           i--;
                           mobsCulled++;
                           removalBudget--;
                        }
                     }
                  }

                  if (dimensionCandidates != null) {
                     for (int ixxx = 0; ixxx < candidates.size(); ixxx++) {
                        EntitySweeper.Candidate candidate = candidates.get(ixxx);
                        if (candidate != null) {
                           dimensionCandidates.add(candidate);
                        }
                     }
                  }
               }
            }
         }

         if (dimensionCandidates != null && !dimensionCandidates.isEmpty()) {
            int remainingx = totalMobsAtStart - mobsCulled;
            if (remainingx > dimensionCap) {
               dimensionCandidates.sort(FARTHEST_FIRST);

               for (int i = 0; i < dimensionCandidates.size() && remainingx > dimensionCap && removalBudget > 0; i++) {
                  cull(dimensionCandidates.get(i).mob(), config);
                  remainingx--;
                  mobsCulled++;
                  removalBudget--;
               }
            }
         }

         return new EntitySweeper.SweepResult(mobsCulled, itemsMerged, itemsCulled, orbsMerged);
      }
   }

   private static EntitySweeper.ChunkBucket bucket(Long2ObjectOpenHashMap<EntitySweeper.ChunkBucket> buckets, long key) {
      EntitySweeper.ChunkBucket existing = (EntitySweeper.ChunkBucket)buckets.get(key);
      if (existing == null) {
         existing = new EntitySweeper.ChunkBucket();
         buckets.put(key, existing);
      }

      return existing;
   }

   private static int smallestPositive(int a, int b) {
      if (a <= 0) {
         return Math.max(b, 0);
      } else {
         return b <= 0 ? a : Math.min(a, b);
      }
   }

   private static void cull(Mob mob, DespawningsConfig config) {
      if (config.pickupDespawn.dropItemsOnDespawn && mob instanceof DespawningsMob duck) {
         duck.despawnings$dropOnDespawn();
      }

      mob.discard();
   }

   private static boolean isMergeable(ItemEntity item) {
      if (!item.isAlive()) {
         return false;
      } else {
         ItemEntityAccessor accessor = (ItemEntityAccessor)item;
         if (accessor.despawnings$getPickupDelay() == 32767) {
            return false;
         } else {
            int age = accessor.despawnings$getAge();
            if (age != -32768 && age < 6000) {
               ItemStack stack = item.getItem();
               return stack.getCount() < stack.getMaxStackSize();
            } else {
               return false;
            }
         }
      }
   }

   private static int mergeItems(List<ItemEntity> items, double radius) {
      if (!(radius <= 0.0) && items.size() >= 2) {
         int cellSize = Math.max(1, Mth.ceil(radius));
         Long2ObjectOpenHashMap<List<ItemEntity>> grid = buildGrid(items, cellSize);
         double radiusSq = radius * radius;
         int merged = 0;
         int i = 0;

         for (int size = items.size(); i < size; i++) {
            ItemEntity target = items.get(i);
            if (isMergeable(target)) {
               ItemEntityAccessor targetAccess = (ItemEntityAccessor)target;
               int cx = Math.floorDiv(Mth.floor(target.getX()), cellSize);
               int cy = Math.floorDiv(Mth.floor(target.getY()), cellSize);
               int cz = Math.floorDiv(Mth.floor(target.getZ()), cellSize);

               for (int dx = -1; dx <= 1 && isMergeable(target); dx++) {
                  for (int dy = -1; dy <= 1 && isMergeable(target); dy++) {
                     for (int dz = -1; dz <= 1 && isMergeable(target); dz++) {
                        List<ItemEntity> nearby = (List<ItemEntity>)grid.get(cellKey(cx + dx, cy + dy, cz + dz));
                        if (nearby != null) {
                           int j = 0;

                           for (int nearbySize = nearby.size(); j < nearbySize; j++) {
                              ItemEntity source = nearby.get(j);
                              if (source != target && isMergeable(source) && !(target.distanceToSqr(source) > radiusSq)) {
                                 ItemEntityAccessor sourceAccess = (ItemEntityAccessor)source;
                                 if (Objects.equals(targetAccess.despawnings$getTarget(), sourceAccess.despawnings$getTarget())) {
                                    ItemStack targetStack = target.getItem();
                                    ItemStack sourceStack = source.getItem();
                                    if (ItemEntity.areMergable(targetStack, sourceStack)) {
                                       target.setItem(ItemEntity.merge(targetStack, sourceStack, targetStack.getMaxStackSize()));
                                       targetAccess.despawnings$setPickupDelay(
                                          Math.max(targetAccess.despawnings$getPickupDelay(), sourceAccess.despawnings$getPickupDelay())
                                       );
                                       targetAccess.despawnings$setAge(Math.min(targetAccess.despawnings$getAge(), sourceAccess.despawnings$getAge()));
                                       merged++;
                                       if (sourceStack.isEmpty()) {
                                          source.discard();
                                       } else {
                                          source.setItem(sourceStack.copy());
                                       }

                                       if (!isMergeable(target)) {
                                          break;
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
         }

         return merged;
      } else {
         return 0;
      }
   }

   private static <T extends Entity> Long2ObjectOpenHashMap<List<T>> buildGrid(List<T> entities, int cellSize) {
      Long2ObjectOpenHashMap<List<T>> grid = new Long2ObjectOpenHashMap();
      int i = 0;

      for (int size = entities.size(); i < size; i++) {
         T entity = (T)entities.get(i);
         long key = cellKey(
            Math.floorDiv(Mth.floor(entity.getX()), cellSize),
            Math.floorDiv(Mth.floor(entity.getY()), cellSize),
            Math.floorDiv(Mth.floor(entity.getZ()), cellSize)
         );
         List<T> cell = (List<T>)grid.get(key);
         if (cell == null) {
            cell = new ArrayList<>(4);
            grid.put(key, cell);
         }

         cell.add(entity);
      }

      return grid;
   }

   private static long cellKey(int x, int y, int z) {
      return (long)(x & 67108863) << 38 | (long)(z & 67108863) << 12 | y & 4095L;
   }

   private static int trimItems(List<ItemEntity> items, int cap) {
      int live = 0;
      int i = 0;

      for (int size = items.size(); i < size; i++) {
         ItemEntity item = items.get(i);
         if (item != null && !item.isRemoved()) {
            live++;
         } else {
            items.set(i, null);
         }
      }

      if (live <= cap) {
         return 0;
      } else {
         List<ItemEntity> survivors = new ArrayList<>(live);
         int ix = 0;

         for (int sizex = items.size(); ix < sizex; ix++) {
            ItemEntity item = items.get(ix);
            if (item != null) {
               survivors.add(item);
            }
         }

         survivors.sort(Comparator.<ItemEntity>comparingInt(itemx -> ((ItemEntityAccessor)itemx).despawnings$getAge()).reversed());
         ix = 0;

         for (int ixx = 0; ixx < survivors.size() && live - ix > cap; ixx++) {
            ItemEntity item = survivors.get(ixx);
            if (((ItemEntityAccessor)item).despawnings$getAge() != -32768) {
               item.discard();
               ix++;
            }
         }

         return ix;
      }
   }

   private static int mergeOrbs(List<ExperienceOrb> orbs, double radius, int maxCount) {
      if (!(radius <= 0.0) && orbs.size() >= 2) {
         int cellSize = Math.max(1, Mth.ceil(radius));
         Long2ObjectOpenHashMap<List<ExperienceOrb>> grid = buildGrid(orbs, cellSize);
         double radiusSq = radius * radius;
         int merged = 0;
         int i = 0;

         for (int size = orbs.size(); i < size; i++) {
            ExperienceOrb target = orbs.get(i);
            if (!target.isRemoved()) {
               ExperienceOrbAccessor targetAccess = (ExperienceOrbAccessor)target;
               if (targetAccess.despawnings$getCount() < maxCount) {
                  int cx = Math.floorDiv(Mth.floor(target.getX()), cellSize);
                  int cy = Math.floorDiv(Mth.floor(target.getY()), cellSize);
                  int cz = Math.floorDiv(Mth.floor(target.getZ()), cellSize);

                  for (int dx = -1; dx <= 1 && targetAccess.despawnings$getCount() < maxCount; dx++) {
                     for (int dy = -1; dy <= 1 && targetAccess.despawnings$getCount() < maxCount; dy++) {
                        for (int dz = -1; dz <= 1 && targetAccess.despawnings$getCount() < maxCount; dz++) {
                           List<ExperienceOrb> nearby = (List<ExperienceOrb>)grid.get(cellKey(cx + dx, cy + dy, cz + dz));
                           if (nearby != null) {
                              int j = 0;

                              for (int nearbySize = nearby.size(); j < nearbySize; j++) {
                                 ExperienceOrb source = nearby.get(j);
                                 if (source != target && !source.isRemoved() && source.getValue() == target.getValue() && !(target.distanceToSqr(source) > radiusSq)
                                    )
                                  {
                                    ExperienceOrbAccessor sourceAccess = (ExperienceOrbAccessor)source;
                                    int combined = targetAccess.despawnings$getCount() + sourceAccess.despawnings$getCount();
                                    if (combined <= maxCount) {
                                       targetAccess.despawnings$setCount(combined);
                                       targetAccess.despawnings$setAge(Math.min(targetAccess.despawnings$getAge(), sourceAccess.despawnings$getAge()));
                                       source.discard();
                                       merged++;
                                       if (combined >= maxCount) {
                                          break;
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
         }

         return merged;
      } else {
         return 0;
      }
   }

   public static EntitySweeper.LevelStats statsFor(ServerLevel level) {
      return STATS.get(level.dimension());
   }

   public static long chunkKey(double x, double z) {
      return ChunkPos.asLong(SectionPos.blockToSectionCoord(Mth.floor(x)), SectionPos.blockToSectionCoord(Mth.floor(z)));
   }

   public static int areaMobCount(EntitySweeper.LevelStats stats, double x, double z, int chunkRadius) {
      int centerX = SectionPos.blockToSectionCoord(Mth.floor(x));
      int centerZ = SectionPos.blockToSectionCoord(Mth.floor(z));
      int total = 0;

      for (int dx = -chunkRadius; dx <= chunkRadius; dx++) {
         for (int dz = -chunkRadius; dz <= chunkRadius; dz++) {
            total += stats.mobsPerChunk.get(ChunkPos.asLong(centerX + dx, centerZ + dz));
         }
      }

      return total;
   }

   public static void onMobAdded(ServerLevel level, Mob mob) {
      EntitySweeper.LevelStats stats = STATS.get(level.dimension());
      if (stats != null) {
         DespawningsMob duck = mob instanceof DespawningsMob d ? d : null;
         if (duck == null || duck.despawnings$countedChunk() == Long.MIN_VALUE) {
            long key = mob.chunkPosition().toLong();
            stats.totalMobs++;
            stats.mobsPerChunk.addTo(key, 1);
            if (duck != null) {
               duck.despawnings$setCountedChunk(key);
            }
         }
      }
   }

   public static void onMobRemoved(ServerLevel level, Mob mob) {
      EntitySweeper.LevelStats stats = STATS.get(level.dimension());
      if (stats != null) {
         stats.totalMobs = Math.max(0, stats.totalMobs - 1);
         long key = mob.chunkPosition().toLong();
         if (mob instanceof DespawningsMob duck) {
            long counted = duck.despawnings$countedChunk();
            if (counted != Long.MIN_VALUE) {
               key = counted;
            }

            duck.despawnings$setCountedChunk(Long.MIN_VALUE);
         }

         int updated = stats.mobsPerChunk.get(key) - 1;
         if (updated <= 0) {
            stats.mobsPerChunk.remove(key);
         } else {
            stats.mobsPerChunk.put(key, updated);
         }
      }
   }

   public static void reset() {
      STATS.clear();
      tickCounter = 0;
   }

   private record Candidate(Mob mob, double distanceSq) {
   }

   private static final class ChunkBucket {
      List<Mob> mobs;
      List<ItemEntity> items;
      List<ExperienceOrb> orbs;

      void addMob(Mob mob) {
         if (this.mobs == null) {
            this.mobs = new ArrayList<>(8);
         }

         this.mobs.add(mob);
      }

      void addItem(ItemEntity item) {
         if (this.items == null) {
            this.items = new ArrayList<>(8);
         }

         this.items.add(item);
      }

      void addOrb(ExperienceOrb orb) {
         if (this.orbs == null) {
            this.orbs = new ArrayList<>(8);
         }

         this.orbs.add(orb);
      }
   }

   public static final class LevelStats {
      public final Long2IntOpenHashMap mobsPerChunk = new Long2IntOpenHashMap();
      public int totalMobs;

      LevelStats() {
         this.mobsPerChunk.defaultReturnValue(0);
      }
   }

   public record SweepResult(int mobsCulled, int itemsMerged, int itemsCulled, int orbsMerged) {
      public static final EntitySweeper.SweepResult EMPTY = new EntitySweeper.SweepResult(0, 0, 0, 0);

      public boolean isEmpty() {
         return this.mobsCulled == 0 && this.itemsMerged == 0 && this.itemsCulled == 0 && this.orbsMerged == 0;
      }

      public EntitySweeper.SweepResult plus(EntitySweeper.SweepResult other) {
         return new EntitySweeper.SweepResult(
            this.mobsCulled + other.mobsCulled, this.itemsMerged + other.itemsMerged, this.itemsCulled + other.itemsCulled, this.orbsMerged + other.orbsMerged
         );
      }
   }
}
