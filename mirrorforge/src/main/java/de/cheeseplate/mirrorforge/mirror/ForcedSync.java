package de.cheeseplate.mirrorforge.mirror;

import de.cheeseplate.mirrorforge.core.ChunkKey;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

/**
 * Chunks requested with {@code /mirror-sync}. They overwrite the mirror even inside project zones
 * and while players see them.
 *
 * <p>A record counts as forced only once survival sent it after the request, so an older copy
 * that was already waiting in the inbox can't stand in for the fresh one. Kept in memory only: after
 * a restart the records arrive as normal changes.
 */
public final class ForcedSync {
	/** How long to wait for survival's first answer before telling the player. */
	private static final long ANSWER_TIMEOUT_S = 30;

	private final MinecraftServer server;
	/** Requested, not yet received. */
	private final Map<ChunkKey, Job> requested = new ConcurrentHashMap<>();
	/** Received after the request, not yet applied. */
	private final Map<ChunkKey, Job> ready = new ConcurrentHashMap<>();

	private static final class Job {
		final CommandSourceStack source;
		final Set<ChunkKey> open = ConcurrentHashMap.newKeySet();
		final int chunks;
		volatile boolean answered;
		volatile boolean finished;

		Job(CommandSourceStack source, List<ChunkKey> keys, int chunks) {
			this.source = source;
			this.open.addAll(keys);
			this.chunks = chunks;
		}
	}

	public ForcedSync(MinecraftServer server) {
		this.server = server;
	}

	/** Remembers the keys of one /mirror-sync; call before the request goes out. */
	public void start(CommandSourceStack source, List<ChunkKey> keys, int chunks) {
		Job job = new Job(source, keys, chunks);
		for (ChunkKey key : keys) {
			// An earlier request for the same chunk is taken over; this one waits for a fresh copy.
			Job waiting = requested.put(key, job);
			Job received = ready.remove(key);
			if (waiting != null) {
				close(waiting, key);
			}
			if (received != null) {
				close(received, key);
			}
		}
		CompletableFuture.delayedExecutor(ANSWER_TIMEOUT_S, TimeUnit.SECONDS).execute(() -> server.execute(() -> {
			if (!job.answered && !job.finished) {
				job.source.sendFailure(Component.literal("Survival hasn't sent the chunks yet. Is MirrorLink 0.5.3 or newer installed "
					+ "there? Check with /mirror status. They are still applied when they arrive."));
			}
		}));
	}

	/** Called on the link thread after a record was stored in the inbox. */
	void received(ChunkKey key) {
		Job job = requested.remove(key);
		if (job != null) {
			job.answered = true;
			ready.put(key, job);
		}
	}

	/** True if this inbox record has to overwrite the mirror whatever is there. */
	boolean isForced(ChunkKey key) {
		return ready.containsKey(key);
	}

	/** Received forced records waiting to be applied. */
	Set<ChunkKey> readyKeys() {
		return ready.keySet();
	}

	/** The record was written (or dropped); any thread. */
	void done(ChunkKey key) {
		Job job = ready.remove(key);
		if (job != null) {
			close(job, key);
		}
	}

	private void close(Job job, ChunkKey key) {
		if (job.open.remove(key) && job.open.isEmpty() && !job.finished) {
			job.finished = true;
			server.execute(() -> job.source.sendSuccess(() -> Component.literal("Synced " + job.chunks
				+ (job.chunks == 1 ? " chunk" : " chunks") + " from survival.").withStyle(ChatFormatting.GREEN), true));
		}
	}

	/** Forgets a request that could not be sent. */
	void cancel(List<ChunkKey> keys) {
		for (ChunkKey key : keys) {
			Job job = requested.remove(key);
			if (job != null) {
				job.finished = true;
			}
		}
	}

	/** Chunks of running /mirror-sync requests, for /mirror status. */
	public int openCount() {
		return requested.size() + ready.size();
	}
}
