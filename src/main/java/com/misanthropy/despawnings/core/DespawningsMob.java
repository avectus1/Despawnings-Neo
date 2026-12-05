package com.misanthropy.despawnings.core;

public interface DespawningsMob {
   long DESPAWNINGS_NOT_COUNTED = Long.MIN_VALUE;

   boolean despawnings$pickedUpItems();

   boolean despawnings$pickupPersistenceOnly();

   void despawnings$dropOnDespawn();

   long despawnings$countedChunk();

   void despawnings$setCountedChunk(long var1);
}
