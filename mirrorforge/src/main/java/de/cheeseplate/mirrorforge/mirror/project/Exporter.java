package de.cheeseplate.mirrorforge.mirror.project;

import de.cheeseplate.mirrorforge.shared.Hashing;
import de.cheeseplate.mirrorforge.shared.model.LibraryVersion;
import de.cheeseplate.mirrorforge.shared.schematic.LitematicWriter;
import de.cheeseplate.mirrorforge.shared.schematic.MirrorForgeTag;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;

/**
 * Turns a project zone into {@code .litematic} files and records them in the library.
 * Runs on the server thread because it reads the world.
 *
 * <p>Delta exports compare every block with the survival base. Unchanged blocks become
 * structure voids: Litematica does not paste them and Mirrormatica hides them in the overlay and
 * the material list. Blocks that were removed become air ("air goes here"), unless disabled.
 */
public final class Exporter {
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final BlockState VOID = Blocks.STRUCTURE_VOID.defaultBlockState();

	public record Options(boolean delta, boolean split, boolean includeAir) {
	}

	public record Result(LibraryVersion version, int skippedOutsideParts) {
	}

	public static final class ExportException extends Exception {
		public ExportException(String message) {
			super(message);
		}
	}

	private final LibraryStore library;
	private final BaseStore base;

	public Exporter(LibraryStore library, BaseStore base) {
		this.library = library;
		this.base = base;
	}

	public Result export(ServerLevel level, Project project, Options options) throws ExportException, IOException {
		Project.Box zone = project.box();
		if (options.delta() && base.missingCount(project.dimension, zone) > 0) {
			throw new ExportException("The survival state of " + base.missingCount(project.dimension, zone)
				+ " chunks has not arrived yet, so a delta export is not possible. Is survival connected? Try again in a moment.");
		}
		long used = library.storageUsedBy(project.ownerUuid);
		if (used > library.maxStoragePerPlayer()) {
			throw new ExportException("The library storage of " + project.owner + " is full (" + (used >> 20)
				+ " MB). Delete old projects with /library delete <project>.");
		}

		int number = project.versions + 1;
		List<Project.Part> parts = project.partsInOrder();
		Map<Long, BaseStore.BaseChunk> baseChunks = options.delta() ? loadBase(level, project) : Map.of();

		// Regions: one per part, or the whole zone.
		List<RegionSpec> specs = new ArrayList<>();
		if (parts.isEmpty()) {
			specs.add(new RegionSpec(project.name, zone, null));
		} else {
			for (Project.Part part : parts) {
				specs.add(new RegionSpec(part.regionName(), part.box(), part));
			}
		}

		List<Entity> entities = level.getEntities((Entity) null,
			new AABB(zone.minX(), zone.minY(), zone.minZ(), zone.maxX() + 1, zone.maxY() + 1, zone.maxZ() + 1),
			e -> !(e instanceof Player) && !e.isPassenger());

		Map<Item, Integer> materials = new HashMap<>();
		List<LitematicWriter.Region> regions = new ArrayList<>();
		List<String> regionNames = new ArrayList<>();
		for (RegionSpec spec : specs) {
			LitematicWriter.Region region = readRegion(level, spec, zone.minPos(), baseChunks, options, entities, materials);
			regions.add(region);
			regionNames.add(spec.name);
		}
		int skipped = parts.isEmpty() ? 0 : countOutsideParts(level, zone, parts);

		String author = project.owner;
		String fileBase = "v" + number + (options.delta() ? "-delta" : "");
		MirrorForgeTag tag = new MirrorForgeTag(project.name, number, author, project.dimension, zone.minArray(),
			options.delta(), regionNames, null);
		Path folder = library.projectDir(project.name);
		Files.createDirectories(folder);

		LibraryVersion version = new LibraryVersion();
		version.version = number;
		version.delta = options.delta();
		version.created = System.currentTimeMillis();
		version.origin = zone.minArray();
		version.size3 = new int[] {zone.sizeX(), zone.sizeY(), zone.sizeZ()};
		version.parts = parts.isEmpty() ? List.of() : regionNames;
		version.file = fileBase + ".litematic";
		byte[] main = toBytes(LitematicWriter.build(project.name + " v" + number, author, tag.describe(), regions, tag.toNbt()));
		if (main.length > de.cheeseplate.mirrorforge.shared.net.Payloads.MAX_FILE_BYTES) {
			throw new ExportException("The schematic would be " + (main.length >> 20) + " MB, more than the 12 MB that can be downloaded. "
				+ "Make the zone smaller or export parts separately.");
		}
		Files.write(folder.resolve(version.file), main);
		version.size = main.length;
		version.sha256 = Hashing.sha256(main);

		if (options.split() && !parts.isEmpty()) {
			for (int i = 0; i < parts.size(); i++) {
				Project.Part part = parts.get(i);
				LitematicWriter.Region full = regions.get(i);
				// Same blocks, but the part's own corner is the origin.
				LitematicWriter.Region own = new LitematicWriter.Region(full.name(), BlockPos.ZERO, full.size(), full.states(),
					full.blockEntities(), full.entities());
				MirrorForgeTag partTag = new MirrorForgeTag(project.name, number, author, project.dimension, part.box().minArray(),
					options.delta(), List.of(full.name()), full.name());
				byte[] data = toBytes(LitematicWriter.build(project.name + " v" + number + " " + full.name(), author, partTag.describe(),
					List.of(own), partTag.toNbt()));
				LibraryVersion.PartFile pf = new LibraryVersion.PartFile();
				pf.part = full.name();
				pf.file = fileBase + "-" + Hashing.safeFileName(full.name()).replace(' ', '-') + ".litematic";
				pf.size = data.length;
				pf.sha256 = Hashing.sha256(data);
				pf.origin = part.box().minArray();
				Files.write(folder.resolve(pf.file), data);
				version.partFiles.add(pf);
			}
		}

		version.materials = sortedMaterials(materials);
		version.blockCount = version.materials.stream().mapToInt(m -> m.count).sum();
		project.versions = number;
		library.addVersion(project, version);
		return new Result(version, skipped);
	}

	private record RegionSpec(String name, Project.Box box, Project.Part part) {
	}

	private LitematicWriter.Region readRegion(ServerLevel level, RegionSpec spec, BlockPos origin, Map<Long, BaseStore.BaseChunk> baseChunks,
											  Options options, List<Entity> allEntities, Map<Item, Integer> materials) {
		Project.Box box = spec.box();
		Vec3i size = new Vec3i(box.sizeX(), box.sizeY(), box.sizeZ());
		BlockState[] states = new BlockState[box.sizeX() * box.sizeY() * box.sizeZ()];
		List<CompoundTag> blockEntities = new ArrayList<>();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int i = 0;
		for (int y = 0; y < box.sizeY(); y++) {
			for (int z = 0; z < box.sizeZ(); z++) {
				for (int x = 0; x < box.sizeX(); x++) {
					pos.set(box.minX() + x, box.minY() + y, box.minZ() + z);
					BlockState state = level.getBlockState(pos);
					BlockState out = state;
					if (options.delta()) {
						BaseStore.BaseChunk chunk = baseChunks.get(net.minecraft.world.level.ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
						BlockState before = chunk == null ? AIR : chunk.get(pos.getX(), pos.getY(), pos.getZ());
						if (state == before) {
							out = VOID;
						} else if (state.isAir()) {
							out = options.includeAir() ? AIR : VOID;
						}
					}
					states[i++] = out;
					if (!out.isAir() && out != VOID) {
						Item item = out.getBlock().asItem();
						if (item != Items.AIR) {
							materials.merge(item, 1, Integer::sum);
						}
						if (out.hasBlockEntity()) {
							BlockEntity be = level.getBlockEntity(pos);
							if (be != null) {
								CompoundTag tag = be.saveWithFullMetadata(level.registryAccess());
								tag.putInt("x", x);
								tag.putInt("y", y);
								tag.putInt("z", z);
								blockEntities.add(tag);
							}
						}
					}
				}
			}
		}

		List<CompoundTag> entities = new ArrayList<>();
		for (Entity entity : allEntities) {
			BlockPos at = entity.blockPosition();
			if (!box.contains(at.getX(), at.getY(), at.getZ())) {
				continue;
			}
			TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
			if (!entity.save(output)) {
				continue;
			}
			CompoundTag tag = output.buildResult();
			ListTag rel = new ListTag();
			rel.add(DoubleTag.valueOf(entity.getX() - box.minX()));
			rel.add(DoubleTag.valueOf(entity.getY() - box.minY()));
			rel.add(DoubleTag.valueOf(entity.getZ() - box.minZ()));
			tag.put("Pos", rel);
			tag.remove("UUID");
			entities.add(tag);
		}
		BlockPos offset = new BlockPos(box.minX() - origin.getX(), box.minY() - origin.getY(), box.minZ() - origin.getZ());
		return new LitematicWriter.Region(spec.name(), offset, size, states, blockEntities, entities);
	}

	private Map<Long, BaseStore.BaseChunk> loadBase(ServerLevel level, Project project) throws IOException, ExportException {
		Map<Long, BaseStore.BaseChunk> chunks = new HashMap<>();
		for (net.minecraft.world.level.ChunkPos pos : project.box().chunks()) {
			BaseStore.BaseChunk chunk = base.read(project.dimension, pos.x(), pos.z(), level.registryAccess());
			if (chunk == null) {
				throw new ExportException("The survival state of chunk " + pos.x() + ", " + pos.z() + " is missing.");
			}
			chunks.put(pos.pack(), chunk);
		}
		return chunks;
	}

	/** Non-air blocks of the zone that no part covers; they are not exported. */
	private static int countOutsideParts(ServerLevel level, Project.Box zone, List<Project.Part> parts) {
		int count = 0;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int y = zone.minY(); y <= zone.maxY(); y++) {
			for (int z = zone.minZ(); z <= zone.maxZ(); z++) {
				for (int x = zone.minX(); x <= zone.maxX(); x++) {
					boolean inPart = false;
					for (Project.Part p : parts) {
						if (p.box().contains(x, y, z)) {
							inPart = true;
							break;
						}
					}
					if (!inPart && !level.getBlockState(pos.set(x, y, z)).isAir()) {
						count++;
					}
				}
			}
		}
		return count;
	}

	private static List<LibraryVersion.Material> sortedMaterials(Map<Item, Integer> counts) {
		List<Map.Entry<Item, Integer>> entries = new ArrayList<>(counts.entrySet());
		entries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
		Map<String, Integer> ordered = new LinkedHashMap<>();
		for (Map.Entry<Item, Integer> e : entries) {
			ordered.put(BuiltInRegistries.ITEM.getKey(e.getKey()).toString(), e.getValue());
		}
		List<LibraryVersion.Material> list = new ArrayList<>();
		ordered.forEach((item, count) -> list.add(new LibraryVersion.Material(item, count)));
		return list.size() > 300 ? new ArrayList<>(list.subList(0, 300)) : list;
	}

	private static byte[] toBytes(CompoundTag root) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 * 1024);
		LitematicWriter.write(root, bytes);
		return bytes.toByteArray();
	}
}
