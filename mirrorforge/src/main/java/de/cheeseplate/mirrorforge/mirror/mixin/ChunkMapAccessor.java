package de.cheeseplate.mirrorforge.mirror.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ChunkMap.class)
public interface ChunkMapAccessor {
	/** Chunks that are unloading but whose final save has not been queued yet. */
	@Accessor("pendingUnloads")
	Long2ObjectLinkedOpenHashMap<ChunkHolder> mirrorforge$pendingUnloads();
}
