package com.misanthropy.despawnings;

import com.misanthropy.despawnings.config.DespawningsConfig;
import net.neoforged.fml.common.Mod;

@Mod("despawnings")
public class Despawnings {
   public static final String MODID = "despawnings";

   public Despawnings() {
      DespawningsConfig.load();
   }
}
