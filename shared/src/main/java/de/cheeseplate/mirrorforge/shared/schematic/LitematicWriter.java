package de.cheeseplate.mirrorforge.shared.schematic;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Writes Litematica schematics (format version 7, as written by Litematica 0.24 on 1.21.10).
 *
 * <p>Layout checked against real files: block states are packed into a long array where values
 * may span two longs; bits per value are {@code max(2, ceil(log2(palette size)))}; the palette
 * starts with air; index is {@code y * sizeX * sizeZ + z * sizeX + x}; block entity and entity
 * positions are relative to the region's minimum corner.
 */
public final class LitematicWriter {
	public static final int SCHEMATIC_VERSION = 7;
	public static final int SCHEMATIC_SUB_VERSION = 1;

	/**
	 * One region of a schematic.
	 *
	 * @param name          region name shown in Litematica
	 * @param offset        position of the region's minimum corner relative to the schematic origin
	 * @param size          positive size
	 * @param states        {@code sizeX * sizeY * sizeZ} states in Litematica index order
	 * @param blockEntities block entity NBT with x/y/z relative to the region
	 * @param entities      entity NBT with "Pos" relative to the region
	 */
	public record Region(String name, BlockPos offset, Vec3i size, BlockState[] states, List<CompoundTag> blockEntities,
						 List<CompoundTag> entities) {
		public Region {
			int volume = size.getX() * size.getY() * size.getZ();
			if (size.getX() <= 0 || size.getY() <= 0 || size.getZ() <= 0 || states.length != volume) {
				throw new IllegalArgumentException("region " + name + " has inconsistent size");
			}
		}

		public int index(int x, int y, int z) {
			return (y * size.getZ() + z) * size.getX() + x;
		}
	}

	private LitematicWriter() {
	}

	public static CompoundTag build(String name, String author, String description, List<Region> regions, CompoundTag extraTag) {
		long now = System.currentTimeMillis();
		CompoundTag root = new CompoundTag();
		root.putInt("MinecraftDataVersion", SharedConstants.getCurrentVersion().dataVersion().version());
		root.putInt("Version", SCHEMATIC_VERSION);
		root.putInt("SubVersion", SCHEMATIC_SUB_VERSION);

		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
		long totalVolume = 0;
		long totalBlocks = 0;
		CompoundTag regionsTag = new CompoundTag();
		for (Region region : regions) {
			regionsTag.put(region.name(), writeRegion(region));
			BlockPos o = region.offset();
			Vec3i s = region.size();
			minX = Math.min(minX, o.getX());
			minY = Math.min(minY, o.getY());
			minZ = Math.min(minZ, o.getZ());
			maxX = Math.max(maxX, o.getX() + s.getX() - 1);
			maxY = Math.max(maxY, o.getY() + s.getY() - 1);
			maxZ = Math.max(maxZ, o.getZ() + s.getZ() - 1);
			totalVolume += (long) s.getX() * s.getY() * s.getZ();
			for (BlockState state : region.states()) {
				if (!state.isAir() && !state.is(Blocks.STRUCTURE_VOID)) {
					totalBlocks++;
				}
			}
		}

		CompoundTag meta = new CompoundTag();
		meta.putString("Name", name);
		meta.putString("Author", author);
		meta.putString("Description", description);
		meta.putInt("RegionCount", regions.size());
		meta.putLong("TotalVolume", totalVolume);
		meta.putLong("TotalBlocks", totalBlocks);
		meta.putLong("TimeCreated", now);
		meta.putLong("TimeModified", now);
		CompoundTag enclosing = new CompoundTag();
		if (regions.isEmpty()) {
			minX = minY = minZ = 0;
			maxX = maxY = maxZ = -1;
		}
		enclosing.putInt("x", maxX - minX + 1);
		enclosing.putInt("y", maxY - minY + 1);
		enclosing.putInt("z", maxZ - minZ + 1);
		meta.put("EnclosingSize", enclosing);
		root.put("Metadata", meta);
		root.put("Regions", regionsTag);
		if (extraTag != null) {
			root.put(MirrorForgeTag.KEY, extraTag);
		}
		return root;
	}

	public static void write(CompoundTag root, OutputStream out) throws IOException {
		NbtIo.writeCompressed(root, out);
	}

	private static CompoundTag writeRegion(Region region) {
		CompoundTag tag = new CompoundTag();
		tag.put("Position", xyz(region.offset().getX(), region.offset().getY(), region.offset().getZ()));
		tag.put("Size", xyz(region.size().getX(), region.size().getY(), region.size().getZ()));

		// Palette: air first, then states in order of appearance.
		Map<BlockState, Integer> ids = new IdentityHashMap<>();
		List<BlockState> palette = new ArrayList<>();
		BlockState air = Blocks.AIR.defaultBlockState();
		ids.put(air, 0);
		palette.add(air);
		int[] values = new int[region.states().length];
		for (int i = 0; i < values.length; i++) {
			BlockState state = region.states()[i];
			Integer id = ids.get(state);
			if (id == null) {
				id = palette.size();
				ids.put(state, id);
				palette.add(state);
			}
			values[i] = id;
		}
		ListTag paletteTag = new ListTag();
		for (BlockState state : palette) {
			paletteTag.add(NbtUtils.writeBlockState(state));
		}
		tag.put("BlockStatePalette", paletteTag);
		tag.put("BlockStates", new LongArrayTag(pack(values, bitsFor(palette.size()))));

		ListTag blockEntities = new ListTag();
		blockEntities.addAll(region.blockEntities());
		tag.put("TileEntities", blockEntities);
		ListTag entities = new ListTag();
		entities.addAll(region.entities());
		tag.put("Entities", entities);
		tag.put("PendingBlockTicks", new ListTag());
		tag.put("PendingFluidTicks", new ListTag());
		return tag;
	}

	private static CompoundTag xyz(int x, int y, int z) {
		CompoundTag tag = new CompoundTag();
		tag.putInt("x", x);
		tag.putInt("y", y);
		tag.putInt("z", z);
		return tag;
	}

	/** Bits per value as Litematica computes them. */
	public static int bitsFor(int paletteSize) {
		return Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, paletteSize - 1)));
	}

	/** Packs values into longs; a value may span the boundary between two longs. */
	public static long[] pack(int[] values, int bits) {
		long[] data = new long[(int) (((long) values.length * bits + 63) / 64)];
		long mask = (1L << bits) - 1;
		for (int i = 0; i < values.length; i++) {
			long bitIndex = (long) i * bits;
			int start = (int) (bitIndex >> 6);
			int end = (int) (((long) (i + 1) * bits - 1) >> 6);
			int offset = (int) (bitIndex & 63);
			long value = values[i] & mask;
			data[start] = data[start] & ~(mask << offset) | value << offset;
			if (start != end) {
				int shift = 64 - offset;
				int remaining = bits - shift;
				data[end] = data[end] >>> remaining << remaining | value >> shift;
			}
		}
		return data;
	}

	/** Inverse of {@link #pack}, used by tests and the client. */
	public static int[] unpack(long[] data, int bits, int count) {
		int[] values = new int[count];
		long mask = (1L << bits) - 1;
		for (int i = 0; i < count; i++) {
			long bitIndex = (long) i * bits;
			int start = (int) (bitIndex >> 6);
			int end = (int) (((long) (i + 1) * bits - 1) >> 6);
			int offset = (int) (bitIndex & 63);
			if (start == end) {
				values[i] = (int) (data[start] >>> offset & mask);
			} else {
				int shift = 64 - offset;
				values[i] = (int) ((data[start] >>> offset | data[end] << shift) & mask);
			}
		}
		return values;
	}
}
