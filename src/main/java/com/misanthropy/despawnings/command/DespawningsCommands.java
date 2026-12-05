package com.misanthropy.despawnings.command;

import com.misanthropy.despawnings.config.DespawningsConfig;
import com.misanthropy.despawnings.core.DespawnEligibility;
import com.misanthropy.despawnings.core.EntitySweeper;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap.Entry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.core.registries.BuiltInRegistries;

public class DespawningsCommands {
   public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
      LiteralCommandNode<CommandSourceStack> root = dispatcher.register(buildRoot("despawnings"));
      dispatcher.register(Commands.literal("despawnfix").requires(source -> source.hasPermission(2)).redirect(root));
   }

   private static LiteralArgumentBuilder<CommandSourceStack> buildRoot(String name) {
      return Commands.literal(name)
         .requires(source -> source.hasPermission(2))
         .then(Commands.literal("add")
            .then(Commands.argument("mobId", ResourceLocationArgument.id())
               .suggests(DespawningsCommands::suggestAllMobIds)
               .executes(DespawningsCommands::handleAdd)))
         .then(Commands.literal("remove")
            .then(Commands.argument("mobId", ResourceLocationArgument.id())
               .suggests(DespawningsCommands::suggestConfiguredMobIds)
               .executes(DespawningsCommands::handleRemove)))
         .then(Commands.literal("list").executes(DespawningsCommands::handleList))
         .then(Commands.literal("reload").executes(DespawningsCommands::handleReload))
         .then(Commands.literal("sweep").executes(DespawningsCommands::handleSweep))
         .then(Commands.literal("stats")
            .executes(context -> handleStats(context, 10))
            .then(Commands.argument("top", IntegerArgumentType.integer(1, 100))
               .executes(context -> handleStats(context, IntegerArgumentType.getInteger(context, "top")))))
         .then(Commands.literal("preset")
            .then(Commands.argument("preset", StringArgumentType.word())
               .suggests(DespawningsCommands::suggestPresets)
               .executes(DespawningsCommands::handlePreset)));
   }

   private static CompletableFuture<Suggestions> suggestAllMobIds(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
      return SharedSuggestionProvider.suggest(BuiltInRegistries.ENTITY_TYPE.keySet().stream().map(ResourceLocation::toString), builder);
   }

   private static CompletableFuture<Suggestions> suggestConfiguredMobIds(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
      return SharedSuggestionProvider.suggest(DespawningsConfig.getInstance().getExcludedMobs().stream(), builder);
   }

   private static CompletableFuture<Suggestions> suggestPresets(CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
      List<String> names = new ArrayList<>();

      for (DespawningsConfig.Preset preset : DespawningsConfig.Preset.values()) {
         names.add(preset.name().toLowerCase(Locale.ROOT));
      }

      return SharedSuggestionProvider.suggest(names, builder);
   }

   private static int handleAdd(CommandContext<CommandSourceStack> context) {
      String mobId = ResourceLocationArgument.getId(context, "mobId").toString();
      if (DespawningsConfig.getInstance().addExcludedMob(mobId)) {
         context.getSource()
            .sendSuccess(() -> Component.literal("Successfully added '" + mobId + "' to the despawn exclusion list.").withStyle(ChatFormatting.GREEN), true);
         return 1;
      } else {
         context.getSource()
            .sendFailure(Component.literal("Failed to add '" + mobId + "'. It may already be in the list, or it is not a valid ID."));
         return 0;
      }
   }

   private static int handleRemove(CommandContext<CommandSourceStack> context) {
      String mobId = ResourceLocationArgument.getId(context, "mobId").toString();
      if (DespawningsConfig.getInstance().removeExcludedMob(mobId)) {
         context.getSource()
            .sendSuccess(() -> Component.literal("Successfully removed '" + mobId + "' from the despawn exclusion list.").withStyle(ChatFormatting.GOLD), true);
         return 1;
      } else {
         context.getSource().sendFailure(Component.literal("Failed to remove '" + mobId + "'. It was not found in the list."));
         return 0;
      }
   }

   private static int handleList(CommandContext<CommandSourceStack> context) {
      Set<String> excluded = DespawningsConfig.getInstance().getExcludedMobs();
      if (excluded.isEmpty()) {
         context.getSource()
            .sendSuccess(() -> Component.literal("The despawn exclusion list is currently empty.").withStyle(ChatFormatting.GRAY), false);
         return 0;
      } else {
         context.getSource()
            .sendSuccess(() -> Component.literal("Excluded Mob IDs (" + excluded.size() + "):").withStyle(ChatFormatting.YELLOW), false);

         for (String entry : excluded) {
            context.getSource().sendSuccess(() -> Component.literal(" - " + entry).withStyle(ChatFormatting.AQUA), false);
         }

         return excluded.size();
      }
   }

   private static int handleReload(CommandContext<CommandSourceStack> context) {
      DespawningsConfig.load();
      DespawnEligibility.clearCaches();
      context.getSource().sendSuccess(() -> Component.literal("Despawnings config reloaded.").withStyle(ChatFormatting.GREEN), true);
      return 1;
   }

   private static int handlePreset(CommandContext<CommandSourceStack> context) {
      String raw = StringArgumentType.getString(context, "preset");

      DespawningsConfig.Preset preset;
      try {
         preset = DespawningsConfig.Preset.valueOf(raw.toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException var4) {
         context.getSource().sendFailure(Component.literal("Unknown preset '" + raw + "'. Try vanilla, balanced or aggressive."));
         return 0;
      }

      DespawningsConfig.getInstance().applyPreset(preset);
      context.getSource()
         .sendSuccess(
            () -> Component.literal("Applied the '" + raw.toLowerCase(Locale.ROOT) + "' preset and saved the config.").withStyle(ChatFormatting.GREEN), true
         );
      return 1;
   }

   private static int handleSweep(CommandContext<CommandSourceStack> context) {
      MinecraftServer server = context.getSource().getServer();
      EntitySweeper.SweepResult result = EntitySweeper.sweepAll(server);
      context.getSource()
         .sendSuccess(
            () -> Component.literal(
                  "Sweep complete: culled "
                     + result.mobsCulled()
                     + " mobs, merged "
                     + result.itemsMerged()
                     + " item stacks ("
                     + result.itemsCulled()
                     + " deleted), merged "
                     + result.orbsMerged()
                     + " xp orbs."
               )
               .withStyle(ChatFormatting.GREEN),
            true
         );
      return result.mobsCulled() + result.itemsMerged() + result.orbsMerged();
   }

   private static int handleStats(CommandContext<CommandSourceStack> context, int top) {
      MinecraftServer server = context.getSource().getServer();
      Object2IntOpenHashMap<EntityType<?>> byType = new Object2IntOpenHashMap();
      byType.defaultReturnValue(0);
      Object2IntOpenHashMap<Item> byItem = new Object2IntOpenHashMap();
      byItem.defaultReturnValue(0);
      List<String> perDimension = new ArrayList<>();
      int grandTotal = 0;

      for (ServerLevel level : server.getAllLevels()) {
         int total = 0;
         int mobs = 0;
         int items = 0;
         int orbs = 0;

         for (Entity entity : level.getAllEntities()) {
            if (!(entity instanceof Player)) {
               total++;
               byType.addTo(entity.getType(), 1);
               if (entity instanceof Mob) {
                  mobs++;
               } else if (entity instanceof ItemEntity itemEntity) {
                  items++;
                  byItem.addTo(itemEntity.getItem().getItem(), 1);
               } else if (entity instanceof ExperienceOrb) {
                  orbs++;
               }
            }
         }

         grandTotal += total;
         if (total > 0) {
            perDimension.add(
               String.format(
                  Locale.ROOT,
                  " %s: %d total (%d mobs, %d items, %d orbs, %d other)",
                  level.dimension().location(),
                  total,
                  mobs,
                  items,
                  orbs,
                  total - mobs - items - orbs
               )
            );
         }
      }

      int finalTotal = grandTotal;
      context.getSource().sendSuccess(() -> Component.literal("Loaded entities: " + finalTotal).withStyle(ChatFormatting.YELLOW), false);

      for (String line : perDimension) {
         context.getSource().sendSuccess(() -> Component.literal(line).withStyle(ChatFormatting.AQUA), false);
      }

      List<Entry<EntityType<?>>> sorted = new ArrayList<>(byType.object2IntEntrySet());
      sorted.sort(Comparator.<Entry<EntityType<?>>>comparingInt(Entry::getIntValue).reversed());
      context.getSource()
         .sendSuccess(() -> Component.literal("Top " + Math.min(top, sorted.size()) + " entity types:").withStyle(ChatFormatting.YELLOW), false);

      for (int i = 0; i < Math.min(top, sorted.size()); i++) {
         Entry<EntityType<?>> entry = sorted.get(i);
         ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(entry.getKey());
         String line = String.format(Locale.ROOT, " %4d  %s", entry.getIntValue(), key == null ? "?" : key);
         context.getSource().sendSuccess(() -> Component.literal(line).withStyle(ChatFormatting.GRAY), false);
      }

      if (!byItem.isEmpty()) {
         List<Entry<Item>> items = new ArrayList<>(byItem.object2IntEntrySet());
         items.sort(Comparator.<Entry<Item>>comparingInt(Entry::getIntValue).reversed());
         context.getSource()
            .sendSuccess(() -> Component.literal("Top " + Math.min(top, items.size()) + " ground items (entities):").withStyle(ChatFormatting.YELLOW), false);

         for (int i = 0; i < Math.min(top, items.size()); i++) {
            Entry<Item> entry = items.get(i);
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(entry.getKey());
            String line = String.format(Locale.ROOT, " %4d  %s", entry.getIntValue(), key == null ? "?" : key);
            context.getSource().sendSuccess(() -> Component.literal(line).withStyle(ChatFormatting.GRAY), false);
         }
      }

      return grandTotal;
   }
}
