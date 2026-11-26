package de.cheeseplate.mirrorforge.core;

import java.util.Objects;

/**
 * Identifies one stored chunk record: a dimension, the kind of region storage and the chunk position.
 *
 * @param dimension dimension id, e.g. {@code minecraft:overworld}
 * @param kind      which region storage the record belongs to
 * @param x         chunk x
 * @param z         chunk z
 */
public record ChunkKey(String dimension, Kind kind, int x, int z) {
	public ChunkKey {
		Objects.requireNonNull(dimension, "dimension");
		Objects.requireNonNull(kind, "kind");
		if (dimension.isEmpty() || dimension.indexOf(' ') >= 0) {
			throw new IllegalArgumentException("invalid dimension id: " + dimension);
		}
	}

	/** The region storages that are mirrored. Points of interest are rebuilt by the game itself. */
	public enum Kind {
		/** Blocks, block entities, biomes, light: the {@code region/} folder. */
		CHUNK((byte) 0, "chunk"),
		/** Entities such as item frames, armor stands and mobs: the {@code entities/} folder. */
		ENTITIES((byte) 1, "entities");

		public final byte id;
		/** The storage type name Minecraft uses for this storage. */
		public final String storageType;

		Kind(byte id, String storageType) {
			this.id = id;
			this.storageType = storageType;
		}

		public static Kind byId(byte id) {
			for (Kind kind : values()) {
				if (kind.id == id) {
					return kind;
				}
			}
			throw new IllegalArgumentException("unknown chunk kind " + id);
		}

		/** Returns the kind for a Minecraft storage type name, or {@code null} if it is not mirrored. */
		public static Kind byStorageType(String type) {
			for (Kind kind : values()) {
				if (kind.storageType.equals(type)) {
					return kind;
				}
			}
			return null;
		}
	}

	/** One-line text form used in the outbox file: {@code <kind> <x> <z> <dimension>}. */
	public String serialize() {
		return kind.storageType + " " + x + " " + z + " " + dimension;
	}

	public static ChunkKey parse(String line) {
		String[] parts = line.trim().split(" ");
		if (parts.length != 4) {
			throw new IllegalArgumentException("invalid chunk key line: " + line);
		}
		Kind kind = Kind.byStorageType(parts[0]);
		if (kind == null) {
			throw new IllegalArgumentException("unknown chunk kind: " + parts[0]);
		}
		return new ChunkKey(parts[3], kind, Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
	}

	@Override
	public String toString() {
		return dimension + " " + kind.storageType + " [" + x + ", " + z + "]";
	}
}
