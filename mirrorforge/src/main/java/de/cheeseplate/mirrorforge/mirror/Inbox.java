package de.cheeseplate.mirrorforge.mirror;

import de.cheeseplate.mirrorforge.core.ChunkKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Received chunks that are not yet written into the mirror world.
 *
 * <p>Every received record is first written to its own file here and only then confirmed to
 * survival. So nothing is lost if the mirror stops before the chunk could be applied, e.g. because
 * a player was standing in it. A newer version of the same chunk simply replaces the older file.
 */
public final class Inbox {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");
	private static final byte MARKER_DELETE = 0;
	private static final byte MARKER_DATA = 1;

	/** A record ready to be applied. {@code data} is {@code null} if the chunk was deleted on survival. */
	public record Entry(ChunkKey key, long version, byte[] data) {
	}

	private final Path dir;
	/** Insertion order = arrival order. Value is a version counter to detect replacements. */
	private final LinkedHashMap<ChunkKey, Long> index = new LinkedHashMap<>();
	private long nextVersion;

	private Inbox(Path dir) {
		this.dir = dir;
	}

	public static Inbox open(Path dir) throws IOException {
		Files.createDirectories(dir);
		Inbox inbox = new Inbox(dir);
		try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.bin")) {
			for (Path file : files) {
				ChunkKey key = parseFileName(file.getFileName().toString());
				if (key == null) {
					LOGGER.warn("Ignoring unexpected file in inbox: {}", file);
					continue;
				}
				inbox.index.put(key, inbox.nextVersion++);
			}
		}
		return inbox;
	}

	/** Stores a received record durably. Called from the network thread before the ACK is sent. */
	public synchronized void put(ChunkKey key, byte[] data) throws IOException {
		Path file = fileFor(key);
		Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
		byte[] content;
		if (data == null) {
			content = new byte[] {MARKER_DELETE};
		} else {
			content = new byte[data.length + 1];
			content[0] = MARKER_DATA;
			System.arraycopy(data, 0, content, 1, data.length);
		}
		Files.write(tmp, content);
		Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		index.remove(key); // a newer version goes to the back of the queue
		index.put(key, nextVersion++);
	}

	/** The oldest {@code max} keys, in arrival order. */
	public synchronized List<ChunkKey> peek(int max) {
		List<ChunkKey> keys = new ArrayList<>(Math.min(max, index.size()));
		Iterator<ChunkKey> it = index.keySet().iterator();
		while (it.hasNext() && keys.size() < max) {
			keys.add(it.next());
		}
		return keys;
	}

	/** Moves a key that cannot be applied right now to the back of the queue. */
	public synchronized void defer(ChunkKey key) {
		Long version = index.remove(key);
		if (version != null) {
			index.put(key, version);
		}
	}

	/** Reads a record, or returns {@code null} if it was already applied. */
	public synchronized Entry read(ChunkKey key) throws IOException {
		Long version = index.get(key);
		if (version == null) {
			return null;
		}
		byte[] content = Files.readAllBytes(fileFor(key));
		if (content.length == 0) {
			throw new IOException("empty inbox file for " + key);
		}
		byte[] data = content[0] == MARKER_DATA ? Arrays.copyOfRange(content, 1, content.length) : null;
		return new Entry(key, version, data);
	}

	/**
	 * Removes a record after it was written into the world. Does nothing if a newer version
	 * arrived in the meantime; that one is applied next.
	 */
	public synchronized void complete(ChunkKey key, long version) {
		Long current = index.get(key);
		if (current == null || current != version) {
			return;
		}
		index.remove(key);
		try {
			Files.deleteIfExists(fileFor(key));
		} catch (IOException e) {
			LOGGER.warn("Could not delete inbox file for {}", key, e);
		}
	}

	/** Removes a record that cannot be applied at all (e.g. corrupt data). */
	public synchronized void drop(ChunkKey key) {
		if (index.remove(key) != null) {
			try {
				Files.deleteIfExists(fileFor(key));
			} catch (IOException e) {
				LOGGER.warn("Could not delete inbox file for {}", key, e);
			}
		}
	}

	public synchronized boolean contains(ChunkKey key) {
		return index.containsKey(key);
	}

	public synchronized int size() {
		return index.size();
	}

	public synchronized Map<String, Integer> countByDimension() {
		Map<String, Integer> counts = new LinkedHashMap<>();
		for (ChunkKey key : index.keySet()) {
			counts.merge(key.dimension(), 1, Integer::sum);
		}
		return counts;
	}

	// File name: <kind>.<x>.<z>.<base64url(dimension)>.bin

	private Path fileFor(ChunkKey key) {
		String dim = Base64.getUrlEncoder().withoutPadding().encodeToString(key.dimension().getBytes(StandardCharsets.UTF_8));
		return dir.resolve(key.kind().storageType + "." + key.x() + "." + key.z() + "." + dim + ".bin");
	}

	static ChunkKey parseFileName(String name) {
		if (!name.endsWith(".bin")) {
			return null;
		}
		String[] parts = name.substring(0, name.length() - 4).split("\\.");
		if (parts.length != 4) {
			return null;
		}
		try {
			ChunkKey.Kind kind = ChunkKey.Kind.byStorageType(parts[0]);
			if (kind == null) {
				return null;
			}
			String dimension = new String(Base64.getUrlDecoder().decode(parts[3]), StandardCharsets.UTF_8);
			return new ChunkKey(dimension, kind, Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
		} catch (IllegalArgumentException e) {
			return null;
		}
	}
}
