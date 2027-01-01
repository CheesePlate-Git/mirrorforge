package de.cheeseplate.mirrorforge.mirror;

import de.cheeseplate.mirrorforge.core.ChunkKey;
import de.cheeseplate.mirrorforge.mirror.mixin.ChunkMapAccessor;
import de.cheeseplate.mirrorforge.mirror.mixin.EntityStorageAccessor;
import de.cheeseplate.mirrorforge.mirror.mixin.PersistentEntitySectionManagerAccessor;
import de.cheeseplate.mirrorforge.mirror.mixin.ServerLevelAccessor;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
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
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Writes received chunks into the mirror world, on the server thread.
 *
 * <p>An unloaded chunk is written to disk through Minecraft's own IOWorker, so a chunk that gets
 * loaded right after sees the new data. A chunk that is loaded only by chunk loaders (forceload,
 * tickets, a paused mirror) is replaced in memory. Only chunks a player can see wait in the inbox
 * until the player is gone, so nobody watches blocks change under their feet.
 *
 * <p>Records requested with {@code /mirror-sync} ({@link ForcedSync}) skip both rules: they
 * overwrite project zones and chunks players see, and are sent to those players right away.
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
	/** Inbox keys that waited the last time they were looked at because a player sees the chunk. */
	private final Set<ChunkKey> nearPlayers = ConcurrentHashMap.newKeySet();
	private volatile boolean paused;
	/** Chunks inside project zones go to the base instead of the world. */
	private de.cheeseplate.mirrorforge.mirror.project.ProjectStore projects;
	private de.cheeseplate.mirrorforge.mirror.project.BaseStore base;
	private final AtomicLong baseTotal = new AtomicLong();
	private ForcedSync forced;
	/** Loads half-loaded chunks fully for /mirror-sync; registered by MirrorForge. */
	private TicketType syncTicket;
	/** Chunks holding a {@link #syncTicket} -> their level. */
	private final Map<ChunkKey, ServerLevel> ticketed = new HashMap<>();

	public ChunkApplier(Inbox inbox) {
		this.inbox = inbox;
	}

	public void setZones(de.cheeseplate.mirrorforge.mirror.project.ProjectStore projects, de.cheeseplate.mirrorforge.mirror.project.BaseStore base) {
		this.projects = projects;
		this.base = base;
	}

	public void setForcedSync(ForcedSync forced, TicketType syncTicket) {
		this.forced = forced;
		this.syncTicket = syncTicket;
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

	/** Inbox records waiting because a player sees their chunk. */
	public int waitingForUnload() {
		nearPlayers.removeIf(key -> !inbox.contains(key));
		return nearPlayers.size();
	}

	/** Called every few ticks on the server thread. */
	public void run(MinecraftServer server) {
		if (paused) {
			return;
		}
		long start = System.nanoTime();
		releaseTickets();
		// /mirror-sync records first: a player is waiting for them, the backlog can wait.
		Set<ChunkKey> keys = new java.util.LinkedHashSet<>();
		if (forced != null) {
			for (ChunkKey key : forced.readyKeys()) {
				if (inbox.contains(key)) {
					keys.add(key);
				}
			}
		}
		keys.addAll(inbox.peek(BATCH));
		for (ChunkKey key : keys) {
			if (System.nanoTime() - start > TIME_BUDGET_NANOS) {
				break;
			}
			if (writing.contains(key)) {
				continue;
			}
			if (TestWorld.is(key.dimension())) {
				// Never written by the sync, whatever is in the inbox.
				drop(key);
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
			boolean force = forced != null && forced.isForced(key);
			boolean inZone = projects != null && projects.isProtected(key.dimension(), key.x(), key.z());
			if (inZone && !force) {
				try {
					toBase(key);
				} catch (IOException | RuntimeException e) {
					LOGGER.error("Could not store base chunk {}, dropping it", key, e);
					inbox.drop(key);
				}
				continue;
			}
			if (inZone) {
				try {
					// Overwritten on purpose: the survival state is the zone's base again too.
					alsoToBase(key);
				} catch (IOException | RuntimeException e) {
					LOGGER.warn("Could not update the base of {}", key, e);
				}
			}
			if (isLoaded(level, key.kind(), pos)) {
				if (!force && !level.getChunkSource().chunkMap.getPlayers(pos, false).isEmpty()) {
					nearPlayers.add(key);
					inbox.defer(key);
					continue;
				}
				nearPlayers.remove(key);
				try {
					if (!applyLoaded(level, key, pos, force)) {
						inbox.defer(key);
						if (force) {
							// Half loaded (at the edge of loaded chunks): load it fully, then replace it.
							holdLoaded(level, key);
						}
					}
				} catch (IOException | RuntimeException e) {
					LOGGER.error("Could not apply loaded chunk {}, dropping it", key, e);
					drop(key);
				}
				continue;
			}
			nearPlayers.remove(key);
			try {
				apply(level, key, pos);
			} catch (IOException | RuntimeException e) {
				LOGGER.error("Could not apply {}, dropping it", key, e);
				drop(key);
			}
		}
	}

	/**
	 * Replaces a chunk that is loaded but seen by no player (chunk loaders) in memory.
	 *
	 * @return false if it has to wait for the unload after all (not fully loaded, unloading, not a
	 *     finished survival chunk)
	 */
	private boolean applyLoaded(ServerLevel level, ChunkKey key, ChunkPos pos, boolean force) throws IOException {
		if (((ChunkMapAccessor) level.getChunkSource().chunkMap).mirrorforge$pendingUnloads().containsKey(pos.pack())) {
			return false;
		}
		Inbox.Entry entry = inbox.read(key);
		if (entry == null) {
			done(key);
			return true;
		}
		CompoundTag tag = entry.data() == null ? null
			: NbtIo.readCompressed(new ByteArrayInputStream(entry.data()), NbtAccounter.unlimitedHeap());
		if (key.kind() == ChunkKey.Kind.ENTITIES) {
			if (!level.areEntitiesLoaded(pos.pack())) {
				return false;
			}
			replaceEntities(level, pos, tag);
		} else {
			LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
			boolean finished = SerializableChunkData.getChunkStatusFromTag(tag) == ChunkStatus.FULL;
			if (force && chunk != null && !finished) {
				// Survival never finished this chunk; the mirror keeps its own.
				LOGGER.info("{} is not generated on survival, kept the mirror's chunk", key);
				drop(key);
				return true;
			}
			if (chunk == null || !finished) {
				return false;
			}
			SerializableChunkData data = SerializableChunkData.parse(level, level.palettedContainerFactory(), tag);
			if (data == null) {
				return false;
			}
			replaceBlocks(level, chunk, data);
			if (force) {
				resend(level, pos);
			}
		}
		inbox.complete(key, entry.version());
		done(key);
		appliedTotal.incrementAndGet();
		lastAppliedAt = System.currentTimeMillis();
		return true;
	}

	private static void replaceBlocks(ServerLevel level, LevelChunk chunk, SerializableChunkData data) {
		LevelChunkSection[] sections = chunk.getSections();
		LevelChunkSection[] incoming = new LevelChunkSection[sections.length];
		ThreadedLevelLightEngine light = level.getChunkSource().getLightEngine();
		boolean sky = level.dimensionType().hasSkyLight();
		ChunkPos pos = chunk.getPos();
		for (SerializableChunkData.SectionData sd : data.sectionData()) {
			int index = chunk.getSectionIndexFromSectionY(sd.y());
			SectionPos sectionPos = SectionPos.of(pos, sd.y());
			if (index >= 0 && index < sections.length && sd.chunkSection() != null) {
				incoming[index] = sd.chunkSection();
			}
			if (sd.blockLight() != null) {
				light.queueSectionData(LightLayer.BLOCK, sectionPos, sd.blockLight());
			}
			if (sky && sd.skyLight() != null) {
				light.queueSectionData(LightLayer.SKY, sectionPos, sd.skyLight());
			}
		}
		chunk.clearAllBlockEntities();
		for (int i = 0; i < sections.length; i++) {
			sections[i] = incoming[i] != null ? incoming[i] : new LevelChunkSection(level.palettedContainerFactory());
			light.updateSectionStatus(SectionPos.of(pos, chunk.getSectionYFromSectionIndex(i)), sections[i].hasOnlyAir());
		}
		for (CompoundTag beTag : data.blockEntities()) {
			BlockPos bePos = BlockEntity.getPosFromTag(pos, beTag);
			BlockEntity be = BlockEntity.loadStatic(bePos, chunk.getBlockState(bePos), beTag, level.registryAccess());
			if (be != null) {
				chunk.addAndRegisterBlockEntity(be);
			}
		}
		Heightmap.primeHeightmaps(chunk, EnumSet.of(Heightmap.Types.WORLD_SURFACE, Heightmap.Types.MOTION_BLOCKING,
			Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Heightmap.Types.OCEAN_FLOOR));
		light.tryScheduleUpdate();
		chunk.markUnsaved();
	}

	private static void replaceEntities(ServerLevel level, ChunkPos pos, CompoundTag tag) {
		AABB box = new AABB(pos.getMinBlockX(), level.getMinY(), pos.getMinBlockZ(), pos.getMaxBlockX() + 1, level.getMaxY() + 1, pos.getMaxBlockZ() + 1);
		for (Entity e : level.getEntities((Entity) null, box, e -> !(e instanceof Player) && e.chunkPosition().equals(pos))) {
			if (!e.isRemoved()) {
				e.discard();
			}
		}
		if (tag == null) {
			return;
		}
		EntityType.loadEntitiesRecursive(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag)
			.childrenListOrEmpty("Entities"), level, EntitySpawnReason.LOAD).forEach(level::tryAddFreshEntityWithPassengers);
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
				accessor.mirrorforge$emptyChunks().add(pos.pack());
			} else {
				accessor.mirrorforge$emptyChunks().remove(pos.pack());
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
			done(key);
			appliedTotal.incrementAndGet();
			lastAppliedAt = System.currentTimeMillis();
		});
	}

	private void holdLoaded(ServerLevel level, ChunkKey key) {
		ChunkKey chunk = new ChunkKey(key.dimension(), ChunkKey.Kind.CHUNK, key.x(), key.z());
		if (syncTicket != null && ticketed.putIfAbsent(chunk, level) == null) {
			level.getChunkSource().addTicketWithRadius(syncTicket, new ChunkPos(key.x(), key.z()), 1);
		}
	}

	/** Removes the tickets of chunks whose /mirror-sync records are all applied. */
	private void releaseTickets() {
		if (ticketed.isEmpty()) {
			return;
		}
		Iterator<Map.Entry<ChunkKey, ServerLevel>> it = ticketed.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<ChunkKey, ServerLevel> e = it.next();
			ChunkKey chunk = e.getKey();
			ChunkKey entities = new ChunkKey(chunk.dimension(), ChunkKey.Kind.ENTITIES, chunk.x(), chunk.z());
			if (!forced.isForced(chunk) && !forced.isForced(entities)) {
				e.getValue().getChunkSource().removeTicketWithRadius(syncTicket, new ChunkPos(chunk.x(), chunk.z()), 1);
				it.remove();
			}
		}
	}

	/** Puts the survival version of a forced chunk into the base without taking it from the inbox. */
	private void alsoToBase(ChunkKey key) throws IOException {
		if (key.kind() != ChunkKey.Kind.CHUNK || base == null) {
			return;
		}
		Inbox.Entry entry = inbox.read(key);
		if (entry != null && entry.data() != null) {
			base.put(key.dimension(), key.x(), key.z(), entry.data());
		}
	}

	private void drop(ChunkKey key) {
		inbox.drop(key);
		if (forced != null) {
			forced.skipped(key);
		}
	}

	private void done(ChunkKey key) {
		if (forced != null) {
			forced.done(key);
		}
	}

	/**
	 * Sends a chunk replaced in memory to the players who see it, right away and again a second
	 * later, when the light engine has caught up.
	 */
	private static void resend(ServerLevel level, ChunkPos pos) {
		sendChunk(level, pos);
		CompletableFuture.delayedExecutor(1, java.util.concurrent.TimeUnit.SECONDS)
			.execute(() -> level.getServer().execute(() -> sendChunk(level, pos)));
	}

	private static void sendChunk(ServerLevel level, ChunkPos pos) {
		LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
		if (chunk == null) {
			return;
		}
		List<ServerPlayer> players = level.getChunkSource().chunkMap.getPlayers(pos, false);
		if (players.isEmpty()) {
			return;
		}
		ClientboundLevelChunkWithLightPacket packet = new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null);
		for (ServerPlayer player : players) {
			player.connection.send(packet);
		}
	}

	private static boolean isLoaded(ServerLevel level, ChunkKey.Kind kind, ChunkPos pos) {
		long packed = pos.pack();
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
		Identifier id = Identifier.tryParse(dimension);
		if (id == null) {
			return null;
		}
		ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, id);
		return server.getLevel(key);
	}
}
