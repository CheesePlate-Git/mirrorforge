package de.cheeseplate.mirrorforge.link;

import de.cheeseplate.mirrorforge.core.ChunkKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Chunks that changed on survival and are not yet confirmed by the mirror.
 *
 * <p>Only positions are kept, never chunk data: when a chunk is sent, its newest stored version is
 * read from disk. So a chunk that changes ten times before it is sent is transferred once, and the
 * list survives restarts as a small text file.
 */
public final class Outbox {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorLink");

	private final Path file;
	private final LinkedHashSet<ChunkKey> pending = new LinkedHashSet<>();
	private boolean dirty;

	private Outbox(Path file) {
		this.file = file;
	}

	public static Outbox load(Path file) {
		Outbox outbox = new Outbox(file);
		if (Files.exists(file)) {
			try {
				int skipped = 0;
				for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
					if (line.isBlank()) {
						continue;
					}
					try {
						outbox.pending.add(ChunkKey.parse(line));
					} catch (IllegalArgumentException e) {
						skipped++;
					}
				}
				if (skipped > 0) {
					LOGGER.warn("Skipped {} unreadable lines in {}", skipped, file);
				}
			} catch (IOException e) {
				LOGGER.error("Could not read outbox {}, starting empty", file, e);
			}
		}
		return outbox;
	}

	public synchronized void add(ChunkKey key) {
		// Re-adding moves nothing: an already queued chunk keeps its place.
		if (pending.add(key)) {
			dirty = true;
			notifyAll();
		}
	}

	/** Takes the oldest pending chunk, waiting up to {@code timeoutMs}. Returns {@code null} on timeout. */
	public synchronized ChunkKey poll(long timeoutMs) throws InterruptedException {
		long deadline = System.currentTimeMillis() + timeoutMs;
		while (pending.isEmpty()) {
			long wait = deadline - System.currentTimeMillis();
			if (wait <= 0) {
				return null;
			}
			wait(wait);
		}
		Iterator<ChunkKey> it = pending.iterator();
		ChunkKey key = it.next();
		it.remove();
		dirty = true;
		return key;
	}

	public synchronized int size() {
		return pending.size();
	}

	/**
	 * Writes the list to disk if it changed. {@code inFlight} are chunks that were taken but not yet
	 * confirmed; they are written too, so a crash never loses them.
	 */
	public void save(List<ChunkKey> inFlight) {
		List<String> lines;
		synchronized (this) {
			if (!dirty && inFlight.isEmpty()) {
				return;
			}
			lines = new ArrayList<>(pending.size() + inFlight.size());
			for (ChunkKey key : inFlight) {
				if (!pending.contains(key)) {
					lines.add(key.serialize());
				}
			}
			for (ChunkKey key : pending) {
				lines.add(key.serialize());
			}
			dirty = false;
		}
		try {
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.write(tmp, lines, StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			LOGGER.error("Could not save outbox {}", file, e);
			synchronized (this) {
				dirty = true;
			}
		}
	}
}
