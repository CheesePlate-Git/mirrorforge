package de.hauke.mirrorforge.mirror;

import de.hauke.mirrorforge.core.ChunkKey;
import de.hauke.mirrorforge.mirror.mixin.ChunkMapAccessor;
import de.hauke.mirrorforge.mirror.mixin.EntityStorageAccessor;
import de.hauke.mirrorforge.mirror.mixin.PersistentEntitySectionManagerAccessor;
import de.hauke.mirrorforge.mirror.mixin.ServerLevelAccessor;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Writes received chunks into the mirror world, on the server thread.
 *
 * <p>A chunk is only written while it is not loaded. Otherwise the loaded copy would overwrite it at
 * the next save, so it waits in the inbox until nobody is near it anymore. Writes go through
 * Minecraft's own IOWorker, so a chunk that gets loaded right after sees the new data.
 */
public final class ChunkApplier {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");
	/** Keys looked at per run. */
	private static final int BATCH = 256;
	/** Upper bound of server-thread time per run, so applying a big backlog never causes lag. */
	private static final long TIME_BUDGET_NANOS = 4_000_000;

	private final Inbox inbox;
	private final Set<ChunkKey> writing = ConcurrentHashMap.newKeySet();
	private final Set<String> unknownDimensionsLogged = new HashSet<>();
	private final AtomicLong appliedTotal = new AtomicLong();
	private volatile long lastAppliedAt;
	private volatile int waitingForUnload;
	private volatile boolean paused;
	/** Chunks inside project zones go to the base instead of the world. */
	private de.hauke.mirrorforge.mirror.project.ProjectStore projects;
	private de.hauke.mirrorforge.mirror.project.BaseStore base;
	private final AtomicLong baseTotal = new AtomicLong();

	public ChunkApplier(Inbox inbox) {
		this.inbox = inbox;
	}

	public void setZones(de.hauke.mirrorforge.mirror.project.ProjectStore projects, de.hauke.mirrorforge.mirror.project.BaseStore base) {
		this.projects = projects;
		this.base = base;
	}

	/** Chunks that went into the base of a project zone instead of the world. */
	public long baseTotal() {
		return baseTotal.get();
	}

	public void setPaused(boolean value) {
		paused = value;
	}

	public boolean isPaused() {
		return paused;
	}

	public long appliedTotal() {
		return appliedTotal.get();
	}

	public long lastAppliedAt() {
		return lastAppliedAt;
	}

	/** Number of inbox records skipped in the last run because their chunk is loaded. */
	public int waitingForUnload() {
		return waitingForUnload;
	}

	/** Called every few ticks on the server thread. */
	public void run(MinecraftServer server) {
		if (paused) {
			return;
		}
		long start = System.nanoTime();
		int deferred = 0;
		List<ChunkKey> keys = inbox.peek(BATCH);
		for (ChunkKey key : keys) {
			if (System.nanoTime() - start > TIME_BUDGET_NANOS) {
				break;
			}
			if (writing.contains(key)) {
				continue;
			}
			ServerLevel level = levelFor(server, key.dimension());
			if (level == null) {
				if (unknownDimensionsLogged.add(key.dimension())) {
					LOGGER.warn("Received chunks for dimension {} which does not exist on the mirror; they are kept in the inbox", key.dimension());
				}
				inbox.defer(key);
				continue;
			}
			ChunkPos pos = new ChunkPos(key.x(), key.z());
			if (projects != null && projects.isProtected(key.dimension(), key.x(), key.z())) {
				try {
					toBase(key);
				} catch (IOException | RuntimeException e) {
					LOGGER.error("Could not store base chunk {}, dropping it", key, e);
					inbox.drop(key);
				}
				continue;
			}
			if (isLoaded(level, key.kind(), pos)) {
				inbox.defer(key);
				deferred++;
				continue;
			}
			try {
				apply(level, key, pos);
			} catch (IOException | RuntimeException e) {
				LOGGER.error("Could not apply {}, dropping it", key, e);
				inbox.drop(key);
			}
		}
		waitingForUnload = deferred;
	}

	/**
	 * A chunk inside a project zone: keep the player's build in the world and only remember the
	 * survival version as the base for delta exports. Entities are not needed for that.
	 */
	private void toBase(ChunkKey key) throws IOException {
		Inbox.Entry entry = inbox.read(key);
		if (entry == null) {
			return;
		}
		if (key.kind() == ChunkKey.Kind.CHUNK) {
			base.put(key.dimension(), key.x(), key.z(), entry.data());
			baseTotal.incrementAndGet();
		}
		inbox.complete(key, entry.version());
	}

	private void apply(ServerLevel level, ChunkKey key, ChunkPos pos) throws IOException {
		Inbox.Entry entry = inbox.read(key);
		if (entry == null) {
			return;
		}
		CompoundTag tag = entry.data() == null ? null
			: NbtIo.readCompressed(new ByteArrayInputStream(entry.data()), NbtAccounter.unlimitedHeap());

		CompletableFuture<Void> write;
		if (key.kind() == ChunkKey.Kind.CHUNK) {
			write = level.getChunkSource().chunkMap.write(pos, () -> tag);
		} else {
			EntityStorage storage = entityStorage(level);
			EntityStorageAccessor accessor = (EntityStorageAccessor) storage;
			write = accessor.mirrorforge$simpleRegionStorage().write(pos, tag);
			if (tag == null) {
				accessor.mirrorforge$emptyChunks().add(pos.toLong());
			} else {
				accessor.mirrorforge$emptyChunks().remove(pos.toLong());
			}
		}

		writing.add(key);
		write.whenComplete((ignored, error) -> {
			writing.remove(key);
			if (error != null) {
				LOGGER.error("Writing {} failed, will retry", key, error);
				return;
			}
			inbox.complete(key, entry.version());
			appliedTotal.incrementAndGet();
			lastAppliedAt = System.currentTimeMillis();
		});
	}

	private static boolean isLoaded(ServerLevel level, ChunkKey.Kind kind, ChunkPos pos) {
		long packed = pos.toLong();
		ChunkMap chunkMap = level.getChunkSource().chunkMap;
		if (chunkMap.getUpdatingChunkIfPresent(packed) != null
			|| ((ChunkMapAccessor) chunkMap).mirrorforge$pendingUnloads().containsKey(packed)) {
			return true;
		}
		// Entities unload a little after their chunk; wait for that too.
		return kind == ChunkKey.Kind.ENTITIES && level.areEntitiesLoaded(packed);
	}

	private static EntityStorage entityStorage(ServerLevel level) {
		var manager = ((ServerLevelAccessor) level).mirrorforge$entityManager();
		Object storage = ((PersistentEntitySectionManagerAccessor) manager).mirrorforge$permanentStorage();
		if (storage instanceof EntityStorage entityStorage) {
			return entityStorage;
		}
		throw new IllegalStateException("unexpected entity storage " + storage.getClass().getName());
	}

	private static ServerLevel levelFor(MinecraftServer server, String dimension) {
		ResourceLocation id = ResourceLocation.tryParse(dimension);
		if (id == null) {
			return null;
		}
		ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, id);
		return server.getLevel(key);
	}
}
