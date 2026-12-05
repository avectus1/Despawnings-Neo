package com.misanthropy.despawnings.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.fml.loading.FMLPaths;
import net.minecraft.core.registries.BuiltInRegistries;
import org.slf4j.Logger;

public class DespawningsConfig {
   private static final Logger LOGGER = LogUtils.getLogger();
   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
   private static volatile DespawningsConfig instance;
   public DespawningsConfig.PickupDespawn pickupDespawn = new DespawningsConfig.PickupDespawn();
   public DespawningsConfig.DespawnDistance despawnDistance = new DespawningsConfig.DespawnDistance();
   public DespawningsConfig.SoftDespawn softDespawn = new DespawningsConfig.SoftDespawn();
   public DespawningsConfig.Density density = new DespawningsConfig.Density();
   public DespawningsConfig.SpawnLimits spawnLimits = new DespawningsConfig.SpawnLimits();
   public DespawningsConfig.ItemEntities itemEntities = new DespawningsConfig.ItemEntities();
   public DespawningsConfig.ExperienceOrbs experienceOrbs = new DespawningsConfig.ExperienceOrbs();
   public DespawningsConfig.Collisions collisions = new DespawningsConfig.Collisions();
   public Set<String> excludedMobs = new LinkedHashSet<>();
   public Set<String> excludedDimensions = new LinkedHashSet<>();
   private final transient Map<EntityType<?>, Boolean> excludedTypeCache = new ConcurrentHashMap<>();
   private final transient Map<MobCategory, DespawningsConfig.CategoryDistances> categoryCache = new ConcurrentHashMap<>();
   private final transient Map<String, Boolean> excludedDimensionCache = new ConcurrentHashMap<>();

   public static DespawningsConfig getInstance() {
      DespawningsConfig local = instance;
      if (local == null) {
         synchronized (DespawningsConfig.class) {
            local = instance;
            if (local == null) {
               load();
               local = instance;
            }
         }
      }

      return local;
   }

   private static Path configPath() {
      try {
         return FMLPaths.CONFIGDIR.get().resolve("despawnings.json");
      } catch (Throwable var1) {
         return Path.of("config", "despawnings.json");
      }
   }

   public static void load() {
      Path path = configPath();

      try {
         Path parent = path.getParent();
         if (parent != null) {
            Files.createDirectories(parent);
         }
      } catch (IOException var5) {
         LOGGER.error("[Despawnings] Could not create the config directory", var5);
      }

      if (!Files.isRegularFile(path)) {
         DespawningsConfig fresh = new DespawningsConfig();
         fresh.sanitize();
         instance = fresh;
         fresh.save();
      } else {
         try {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
               DespawningsConfig loaded = (DespawningsConfig)GSON.fromJson(reader, DespawningsConfig.class);
               if (loaded != null) {
                  loaded.sanitize();
                  instance = loaded;
                  loaded.save();
                  return;
               }

               fallbackToDefault("config file was empty");
            }
         } catch (RuntimeException | IOException var7) {
            LOGGER.error("[Despawnings] Failed to read {}, falling back to defaults", path, var7);
            fallbackToDefault(var7.toString());
         }
      }
   }

   private static void fallbackToDefault(String reason) {
      LOGGER.warn("[Despawnings] Using default config ({})", reason);
      DespawningsConfig fresh = new DespawningsConfig();
      fresh.sanitize();
      instance = fresh;
      fresh.save();
   }

   public void save() {
      Path path = configPath();

      try {
         Path parent = path.getParent();
         if (parent != null) {
            Files.createDirectories(parent);
         }

         try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            GSON.toJson(this, writer);
         }
      } catch (IOException var8) {
         LOGGER.error("[Despawnings] Failed to save {}", path, var8);
      }
   }

   private void sanitize() {
      if (this.pickupDespawn == null) {
         this.pickupDespawn = new DespawningsConfig.PickupDespawn();
      }

      if (this.despawnDistance == null) {
         this.despawnDistance = new DespawningsConfig.DespawnDistance();
      }

      if (this.softDespawn == null) {
         this.softDespawn = new DespawningsConfig.SoftDespawn();
      }

      if (this.density == null) {
         this.density = new DespawningsConfig.Density();
      }

      if (this.spawnLimits == null) {
         this.spawnLimits = new DespawningsConfig.SpawnLimits();
      }

      if (this.itemEntities == null) {
         this.itemEntities = new DespawningsConfig.ItemEntities();
      }

      if (this.experienceOrbs == null) {
         this.experienceOrbs = new DespawningsConfig.ExperienceOrbs();
      }

      if (this.collisions == null) {
         this.collisions = new DespawningsConfig.Collisions();
      }

      if (this.despawnDistance.categories == null) {
         this.despawnDistance.categories = DespawningsConfig.DespawnDistance.defaultCategories();
      } else {
         Map<String, DespawningsConfig.CategoryDistances> cleaned = new LinkedHashMap<>();

         for (Entry<String, DespawningsConfig.CategoryDistances> entry : this.despawnDistance.categories.entrySet()) {
            if (entry.getKey() != null) {
               DespawningsConfig.CategoryDistances value = entry.getValue();
               if (value == null) {
                  value = new DespawningsConfig.CategoryDistances();
               }

               value.despawnDistance = clamp(value.despawnDistance, 1, 512);
               value.keepAliveDistance = clamp(value.keepAliveDistance, 0, value.despawnDistance);
               cleaned.put(entry.getKey().trim().toLowerCase(Locale.ROOT), value);
            }
         }

         this.despawnDistance.categories = cleaned;
      }

      this.softDespawn.idleTicks = Math.max(0, this.softDespawn.idleTicks);
      this.softDespawn.chanceDenominator = Math.max(1, this.softDespawn.chanceDenominator);
      this.density.sweepIntervalTicks = clamp(this.density.sweepIntervalTicks, 20, 24000);
      this.density.maxMobsPerChunk = Math.max(0, this.density.maxMobsPerChunk);
      this.density.maxSameTypePerChunk = Math.max(0, this.density.maxSameTypePerChunk);
      this.density.maxMobsPerDimension = Math.max(0, this.density.maxMobsPerDimension);
      this.density.protectRadius = Math.max(0.0, this.density.protectRadius);
      this.density.maxRemovalsPerSweep = Math.max(0, this.density.maxRemovalsPerSweep);
      this.spawnLimits.maxMobsPerChunk = Math.max(0, this.spawnLimits.maxMobsPerChunk);
      this.spawnLimits.maxMobsPerDimension = Math.max(0, this.spawnLimits.maxMobsPerDimension);
      this.spawnLimits.maxMobsInArea = Math.max(0, this.spawnLimits.maxMobsInArea);
      this.spawnLimits.areaChunkRadius = clamp(this.spawnLimits.areaChunkRadius, 0, 4);
      this.itemEntities.maxLifetimeTicks = Math.max(0, this.itemEntities.maxLifetimeTicks);
      this.itemEntities.mergeRadius = clamp(this.itemEntities.mergeRadius, 0.0, 64.0);
      this.itemEntities.maxPerChunk = Math.max(0, this.itemEntities.maxPerChunk);
      this.experienceOrbs.mergeRadius = clamp(this.experienceOrbs.mergeRadius, 0.0, 64.0);
      this.experienceOrbs.maxMergedCount = Math.max(1, this.experienceOrbs.maxMergedCount);
      this.collisions.maxPushesPerTick = Math.max(1, this.collisions.maxPushesPerTick);
      this.excludedMobs = sanitizeIds(this.excludedMobs);
      this.excludedDimensions = sanitizeIds(this.excludedDimensions);
      this.invalidateCaches();
   }

   private static Set<String> sanitizeIds(Set<String> raw) {
      Set<String> valid = new LinkedHashSet<>();
      if (raw == null) {
         return valid;
      } else {
         for (String entry : raw) {
            if (entry != null) {
               String trimmed = entry.trim().toLowerCase(Locale.ROOT);
               if (!trimmed.isEmpty() && (ResourceLocation.tryParse(trimmed) != null)) {
                  valid.add(trimmed);
               }
            }
         }

         return valid;
      }
   }

   private static int clamp(int value, int min, int max) {
      return value < min ? min : Math.min(value, max);
   }

   private static double clamp(double value, double min, double max) {
      return value < min ? min : Math.min(value, max);
   }

   private void invalidateCaches() {
      this.excludedTypeCache.clear();
      this.categoryCache.clear();
      this.excludedDimensionCache.clear();
   }

   public Set<String> getExcludedMobs() {
      return Collections.unmodifiableSet(this.excludedMobs);
   }

   public Set<String> getExcludedDimensions() {
      return Collections.unmodifiableSet(this.excludedDimensions);
   }

   public boolean isExcluded(String mobId) {
      return this.excludedMobs.contains(mobId);
   }

   public boolean isExcluded(EntityType<?> type) {
      if (this.excludedMobs.isEmpty()) {
         return false;
      } else {
         Boolean cached = this.excludedTypeCache.get(type);
         if (cached != null) {
            return cached;
         } else {
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            boolean excluded = key != null && this.excludedMobs.contains(key.toString());
            this.excludedTypeCache.put(type, excluded);
            return excluded;
         }
      }
   }

   public boolean isDimensionExcluded(ResourceLocation dimensionId) {
      return !this.excludedDimensions.isEmpty() && dimensionId != null
         ? this.excludedDimensionCache.computeIfAbsent(dimensionId.toString(), this.excludedDimensions::contains)
         : false;
   }

   public DespawningsConfig.CategoryDistances distancesFor(MobCategory category) {
      return this.categoryCache.computeIfAbsent(category, cat -> {
         DespawningsConfig.CategoryDistances configured = this.despawnDistance.categories.get(cat.getName());
         return configured != null ? configured : new DespawningsConfig.CategoryDistances(cat.getDespawnDistance(), cat.getNoDespawnDistance());
      });
   }

   public boolean addExcludedMob(String mobId) {
      if (mobId == null) {
         return false;
      } else {
         String normalized = mobId.trim().toLowerCase(Locale.ROOT);
         if (!normalized.isEmpty() && (ResourceLocation.tryParse(normalized) != null)) {
            ResourceLocation id = ResourceLocation.tryParse(normalized);
            if (id == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(id)) {
               return false;
            } else if (!this.excludedMobs.add(normalized)) {
               return false;
            } else {
               this.invalidateCaches();
               this.save();
               return true;
            }
         } else {
            return false;
         }
      }
   }

   public boolean removeExcludedMob(String mobId) {
      if (mobId == null) {
         return false;
      } else if (!this.excludedMobs.remove(mobId.trim().toLowerCase(Locale.ROOT))) {
         return false;
      } else {
         this.invalidateCaches();
         this.save();
         return true;
      }
   }

   public void applyPreset(DespawningsConfig.Preset preset) {
      preset.apply(this);
      this.sanitize();
      this.save();
   }

   public static class CategoryDistances {
      public int despawnDistance;
      public int keepAliveDistance;

      public CategoryDistances() {
         this(128, 32);
      }

      public CategoryDistances(int despawnDistance, int keepAliveDistance) {
         this.despawnDistance = despawnDistance;
         this.keepAliveDistance = keepAliveDistance;
      }
   }

   public static class Collisions {
      public boolean enabled = true;
      public int maxPushesPerTick = 32;
   }

   public static class Density {
      public boolean enabled = true;
      public int sweepIntervalTicks = 100;
      public int maxMobsPerChunk = 48;
      public int maxSameTypePerChunk = 16;
      public int maxMobsPerDimension = 1200;
      public double protectRadius = 32.0;
      public int maxRemovalsPerSweep = 400;
      public boolean cullAnimals = false;
      public boolean cullPersistentMobs = false;
      public boolean cullNpcs = false;
      public boolean logCulls = false;
   }

   public static class DespawnDistance {
      public boolean enabled = false;
      public boolean despawnWhenDimensionHasNoPlayers = true;
      public Map<String, DespawningsConfig.CategoryDistances> categories = defaultCategories();

      private static Map<String, DespawningsConfig.CategoryDistances> defaultCategories() {
         Map<String, DespawningsConfig.CategoryDistances> map = new LinkedHashMap<>();
         map.put("monster", new DespawningsConfig.CategoryDistances(128, 32));
         map.put("creature", new DespawningsConfig.CategoryDistances(128, 32));
         map.put("ambient", new DespawningsConfig.CategoryDistances(128, 32));
         map.put("axolotls", new DespawningsConfig.CategoryDistances(128, 32));
         map.put("underground_water_creature", new DespawningsConfig.CategoryDistances(128, 32));
         map.put("water_creature", new DespawningsConfig.CategoryDistances(128, 32));
         map.put("water_ambient", new DespawningsConfig.CategoryDistances(64, 32));
         map.put("misc", new DespawningsConfig.CategoryDistances(128, 32));
         return map;
      }
   }

   public static class ExperienceOrbs {
      public boolean merge = true;
      public double mergeRadius = 8.0;
      public int maxMergedCount = 100;
   }

   public static class ItemEntities {
      public boolean enabled = true;
      public int maxLifetimeTicks = 6000;
      public boolean merge = true;
      public double mergeRadius = 4.0;
      public int maxPerChunk = 0;
   }

   public static class PickupDespawn {
      public boolean enabled = true;
      public boolean dropItemsOnDespawn = true;
      public boolean fireLivingDropsEvent = false;
      public boolean endermenCarryingBlocks = true;
   }

   public static enum Preset {
      VANILLA {
         @Override
         void apply(DespawningsConfig c) {
            c.despawnDistance.enabled = false;
            c.despawnDistance.despawnWhenDimensionHasNoPlayers = false;
            c.softDespawn.enabled = false;
            c.density.enabled = false;
            c.spawnLimits.enabled = false;
            c.itemEntities.enabled = true;
            c.itemEntities.maxLifetimeTicks = 6000;
            c.itemEntities.merge = true;
            c.experienceOrbs.merge = true;
            c.collisions.enabled = true;
         }
      },
      BALANCED {
         @Override
         void apply(DespawningsConfig c) {
            c.despawnDistance.enabled = true;
            c.despawnDistance.despawnWhenDimensionHasNoPlayers = true;
            c.despawnDistance.categories = DespawningsConfig.DespawnDistance.defaultCategories();
            c.softDespawn.enabled = true;
            c.softDespawn.idleTicks = 600;
            c.softDespawn.chanceDenominator = 400;
            c.density.enabled = true;
            c.density.maxMobsPerChunk = 48;
            c.density.maxSameTypePerChunk = 16;
            c.density.maxMobsPerDimension = 1200;
            c.spawnLimits.enabled = true;
            c.spawnLimits.maxMobsPerChunk = 32;
            c.spawnLimits.maxMobsPerDimension = 1000;
            c.spawnLimits.maxMobsInArea = 48;
            c.spawnLimits.areaChunkRadius = 1;
            c.itemEntities.enabled = true;
            c.itemEntities.merge = true;
            c.experienceOrbs.merge = true;
            c.collisions.enabled = true;
         }
      },
      AGGRESSIVE {
         @Override
         void apply(DespawningsConfig c) {
            c.despawnDistance.enabled = true;
            c.despawnDistance.despawnWhenDimensionHasNoPlayers = true;
            Map<String, DespawningsConfig.CategoryDistances> categories = DespawningsConfig.DespawnDistance.defaultCategories();
            categories.put("monster", new DespawningsConfig.CategoryDistances(96, 32));
            categories.put("creature", new DespawningsConfig.CategoryDistances(96, 32));
            categories.put("ambient", new DespawningsConfig.CategoryDistances(64, 32));
            categories.put("axolotls", new DespawningsConfig.CategoryDistances(80, 32));
            categories.put("underground_water_creature", new DespawningsConfig.CategoryDistances(80, 32));
            categories.put("water_creature", new DespawningsConfig.CategoryDistances(80, 32));
            categories.put("water_ambient", new DespawningsConfig.CategoryDistances(56, 32));
            c.despawnDistance.categories = categories;
            c.softDespawn.enabled = true;
            c.softDespawn.idleTicks = 400;
            c.softDespawn.chanceDenominator = 200;
            c.density.enabled = true;
            c.density.sweepIntervalTicks = 60;
            c.density.maxMobsPerChunk = 24;
            c.density.maxSameTypePerChunk = 8;
            c.density.maxMobsPerDimension = 600;
            c.density.protectRadius = 24.0;
            c.spawnLimits.enabled = true;
            c.spawnLimits.denySpawnerSpawns = true;
            c.spawnLimits.maxMobsPerChunk = 16;
            c.spawnLimits.maxMobsPerDimension = 500;
            c.spawnLimits.maxMobsInArea = 28;
            c.spawnLimits.areaChunkRadius = 1;
            c.itemEntities.enabled = true;
            c.itemEntities.maxLifetimeTicks = 3000;
            c.itemEntities.merge = true;
            c.itemEntities.mergeRadius = 8.0;
            c.experienceOrbs.merge = true;
            c.collisions.enabled = true;
            c.collisions.maxPushesPerTick = 32;
         }
      };

      abstract void apply(DespawningsConfig var1);
   }

   public static class SoftDespawn {
      public boolean enabled = false;
      public int idleTicks = 600;
      public int chanceDenominator = 800;
   }

   public static class SpawnLimits {
      public boolean enabled = true;
      public boolean denyNaturalSpawns = true;
      public boolean denyChunkGenerationSpawns = true;
      public boolean denySpawnerSpawns = false;
      public int maxMobsPerChunk = 32;
      public int maxMobsPerDimension = 1000;
      public int maxMobsInArea = 70;
      public int areaChunkRadius = 1;
   }
}
