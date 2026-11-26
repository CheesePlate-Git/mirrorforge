package de.cheeseplate.mirrorforge.mirror.mixin;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityStorage.class)
public interface EntityStorageAccessor {
	@Accessor("simpleRegionStorage")
	SimpleRegionStorage mirrorforge$simpleRegionStorage();

	/** Cache of chunks known to have no entities; must be kept in sync when entities are written. */
	@Accessor("emptyChunks")
	LongSet mirrorforge$emptyChunks();
}
