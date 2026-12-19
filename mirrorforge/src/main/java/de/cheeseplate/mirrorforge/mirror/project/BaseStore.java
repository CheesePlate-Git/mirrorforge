package de.cheeseplate.mirrorforge.mirror.project;

import de.cheeseplate.mirrorforge.core.ChunkKey;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The survival state ("base") of every chunk inside a project zone.
 *
 * <p>Chunks in zones are not written into the mirror world, so the player's build stays. Instead
 * the survival version lands here and is what the delta export compares against. When a zone is
 * created, its chunks are requested from survival once; after that the normal sync keeps them
 * up to date.
 *
 * <p>Files: {@code base/<base64(dimension)>/<x>.<z>.nbt} with the compressed chunk NBT exactly as
 * survival stored it, or {@code <x>.<z>.none} if the chunk does not exist on survival.
 */
public final class BaseStore {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");

	private final Path dir;
	private final Path pendingFile;
	/** Chunks requested from survival but not received yet. Only accessed under {@code this}. */
	private final Set<ChunkKey> pending = new LinkedHashSet<>();
	private Consumer<List<ChunkKey>> requester = keys -> {
	};

	public BaseStore(Path dir) {
		this.dir = dir;
		this.pendingFile = dir.resolve("pending.txt");
	}

	/** How chunk requests reach survival; set by the link server. */
	public void setRequester(Consumer<List<ChunkKey>> requester) {
		this.requester = requester;
	}

	public synchronized void load() {
		pending.clear();
		if (Files.exists(pendingFile)) {
			try {
				for (String line : Files.readAllLines(pendingFile, StandardCharsets.UTF_8)) {
					if (!line.isBlank()) {
						pending.add(ChunkKey.parse(line));
					}
				}
			} catch (IOException | RuntimeException e) {
				LOGGER.warn("Could not read {}", pendingFile, e);
			}
		}
	}

	public boolean has(String dimension, int x, int z) {
		return Files.exists(file(dimension, x, z, ".nbt")) || Files.exists(file(dimension, x, z, ".none"));
	}

	/** Requests every chunk of a box that is not in the base yet. */
	public void requestMissing(String dimension, Project.Box box) {
		List<ChunkKey> missing = new ArrayList<>();
		synchronized (this) {
			for (ChunkPos pos : box.chunks()) {
				ChunkKey key = new ChunkKey(dimension, ChunkKey.Kind.CHUNK, pos.x(), pos.z());
				if (!has(dimension, pos.x(), pos.z()) && pending.add(key)) {
					missing.add(key);
				}
			}
			if (!missing.isEmpty()) {
				savePending();
			}
		}
		if (!missing.isEmpty()) {
			requester.accept(missing);
		}
	}

	/** Called when survival connects: asks again for everything still missing. */
	public List<ChunkKey> pendingKeys() {
		synchronized (this) {
			return new ArrayList<>(pending);
		}
	}

	public synchronized int missingCount(String dimension, Project.Box box) {
		int count = 0;
		for (ChunkPos pos : box.chunks()) {
			if (!has(dimension, pos.x(), pos.z())) {
				count++;
			}
		}
		return count;
	}

	/** Stores the survival version of a chunk. {@code data} is null if the chunk does not exist there. */
	public synchronized void put(String dimension, int x, int z, byte[] data) throws IOException {
		Path nbt = file(dimension, x, z, ".nbt");
		Path none = file(dimension, x, z, ".none");
		Files.createDirectories(nbt.getParent());
		if (data == null) {
			Files.deleteIfExists(nbt);
			Files.write(none, new byte[0]);
		} else {
			Path tmp = nbt.resolveSibling(nbt.getFileName() + ".tmp");
			Files.write(tmp, data);
			Files.move(tmp, nbt, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			Files.deleteIfExists(none);
		}
		if (pending.remove(new ChunkKey(dimension, ChunkKey.Kind.CHUNK, x, z))) {
			savePending();
		}
	}

	/** Forgets base chunks no longer covered by any zone. */
	public synchronized void prune(String dimension, Set<Long> keep) {
		Path dimDir = dir.resolve(encode(dimension));
		if (!Files.isDirectory(dimDir)) {
			return;
		}
		try (DirectoryStream<Path> files = Files.newDirectoryStream(dimDir)) {
			for (Path f : files) {
				String[] parts = f.getFileName().toString().split("\\.");
				if (parts.length < 3) {
					continue;
				}
				try {
					long pos = ChunkPos.pack(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
					if (!keep.contains(pos)) {
						Files.deleteIfExists(f);
					}
				} catch (NumberFormatException ignored) {
					// not one of ours
				}
			}
		} catch (IOException e) {
			LOGGER.warn("Could not clean up {}", dimDir, e);
		}
		pending.removeIf(k -> k.dimension().equals(dimension) && !keep.contains(ChunkPos.pack(k.x(), k.z())));
		savePending();
	}

	/** Parsed block states of one base chunk, or {@code null} if it is missing. */
	public BaseChunk read(String dimension, int x, int z, RegistryAccess registries) throws IOException {
		Path nbt = file(dimension, x, z, ".nbt");
		if (Files.exists(file(dimension, x, z, ".none"))) {
			return BaseChunk.EMPTY;
		}
		if (!Files.exists(nbt)) {
			return null;
		}
		CompoundTag tag = NbtIo.readCompressed(new ByteArrayInputStream(Files.readAllBytes(nbt)), NbtAccounter.unlimitedHeap());
		return BaseChunk.parse(tag, PalettedContainerFactory.create(registries));
	}

	private Path file(String dimension, int x, int z, String ext) {
		return dir.resolve(encode(dimension)).resolve(x + "." + z + ext);
	}

	private static String encode(String dimension) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(dimension.getBytes(StandardCharsets.UTF_8));
	}

	private void savePending() {
		try {
			Files.createDirectories(dir);
			List<String> lines = new ArrayList<>();
			for (ChunkKey key : pending) {
				lines.add(key.serialize());
			}
			Files.write(pendingFile, lines, StandardCharsets.UTF_8);
		} catch (IOException e) {
			LOGGER.warn("Could not save {}", pendingFile, e);
		}
	}

	/** Block states of one survival chunk, by section. */
	public static final class BaseChunk {
		static final BaseChunk EMPTY = new BaseChunk(new java.util.HashMap<>());
		private static final BlockState AIR = Blocks.AIR.defaultBlockState();
		private final java.util.Map<Integer, PalettedContainer<BlockState>> sections;

		private BaseChunk(java.util.Map<Integer, PalettedContainer<BlockState>> sections) {
			this.sections = sections;
		}

		static BaseChunk parse(CompoundTag chunk, PalettedContainerFactory factory) {
			java.util.Map<Integer, PalettedContainer<BlockState>> sections = new java.util.HashMap<>();
			for (Tag t : chunk.getListOrEmpty("sections")) {
				if (!(t instanceof CompoundTag section)) {
					continue;
				}
				int y = section.getByteOr("Y", (byte) 0);
				section.getCompound("block_states").ifPresent(states ->
					factory.blockStatesContainerCodec().parse(NbtOps.INSTANCE, states).result()
						.ifPresent(container -> sections.put(y, container)));
			}
			return new BaseChunk(sections);
		}

		public BlockState get(int x, int y, int z) {
			PalettedContainer<BlockState> container = sections.get(y >> 4);
			return container == null ? AIR : container.get(x & 15, y & 15, z & 15);
		}
	}
}
