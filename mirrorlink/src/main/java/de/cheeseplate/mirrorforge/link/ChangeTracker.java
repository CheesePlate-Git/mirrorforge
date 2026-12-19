package de.cheeseplate.mirrorforge.link;

import de.cheeseplate.mirrorforge.core.ChunkKey;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;

/**
 * Bridges the IOWorker mixin and the rest of the mod: knows which IOWorker belongs to which
 * dimension and storage kind, and puts every stored chunk into the outbox.
 */
public final class ChangeTracker {
	private record Target(String dimension, ChunkKey.Kind kind) {
	}

	private static final Map<IOWorker, Target> TARGET_BY_WORKER = new ConcurrentHashMap<>();
	private static final Map<Target, IOWorker> WORKER_BY_TARGET = new ConcurrentHashMap<>();
	private static volatile Outbox outbox;

	private ChangeTracker() {
	}

	static void setOutbox(Outbox newOutbox) {
		outbox = newOutbox;
	}

	public static void registerWorker(IOWorker worker, RegionStorageInfo info) {
		ChunkKey.Kind kind = ChunkKey.Kind.byStorageType(info.type());
		if (kind == null) {
			return; // e.g. "poi": rebuilt by the game, not mirrored
		}
		Target target = new Target(info.dimension().identifier().toString(), kind);
		TARGET_BY_WORKER.put(worker, target);
		IOWorker previous = WORKER_BY_TARGET.put(target, worker);
		if (previous != null && previous != worker) {
			TARGET_BY_WORKER.remove(previous);
		}
	}

	public static void onStore(IOWorker worker, ChunkPos pos) {
		Target target = TARGET_BY_WORKER.get(worker);
		Outbox current = outbox;
		if (target == null || current == null) {
			return;
		}
		current.add(new ChunkKey(target.dimension(), target.kind(), pos.x(), pos.z()));
	}

	/** The IOWorker to read a record from, or {@code null} if that dimension is not loaded. */
	static IOWorker workerFor(ChunkKey key) {
		return WORKER_BY_TARGET.get(new Target(key.dimension(), key.kind()));
	}

	static void clearWorkers() {
		TARGET_BY_WORKER.clear();
		WORKER_BY_TARGET.clear();
	}
}
