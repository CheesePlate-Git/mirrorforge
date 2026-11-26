package de.cheeseplate.mirrorforge.link.mixin;

import de.cheeseplate.mirrorforge.link.ChangeTracker;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Every chunk and entity chunk Minecraft writes goes through an {@link IOWorker}. Hooking it here
 * catches autosaves, unloads, /save-all and shutdown saves alike, without touching the save logic.
 */
@Mixin(IOWorker.class)
public abstract class IOWorkerMixin {
	@Inject(method = "<init>", at = @At("RETURN"))
	private void mirrorlink$register(RegionStorageInfo info, Path path, boolean sync, CallbackInfo ci) {
		ChangeTracker.registerWorker((IOWorker) (Object) this, info);
	}

	/**
	 * Recorded after the store task is queued: the sender reads the chunk through the same
	 * IOWorker queue later, so it always sees this write or a newer one.
	 */
	@Inject(method = "store(Lnet/minecraft/world/level/ChunkPos;Ljava/util/function/Supplier;)Ljava/util/concurrent/CompletableFuture;", at = @At("RETURN"))
	private void mirrorlink$recordStore(ChunkPos pos, Supplier<CompoundTag> supplier, CallbackInfoReturnable<CompletableFuture<Void>> cir) {
		ChangeTracker.onStore((IOWorker) (Object) this, pos);
	}
}
