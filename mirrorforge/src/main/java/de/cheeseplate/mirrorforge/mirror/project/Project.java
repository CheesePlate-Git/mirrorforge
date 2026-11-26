package de.cheeseplate.mirrorforge.mirror.project;

import de.cheeseplate.mirrorforge.shared.model.ProjectView;
import de.cheeseplate.mirrorforge.shared.model.ZoneEdit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

/** A project zone on the mirror. Stored as JSON (Gson), positions as {x, y, z} arrays. */
public final class Project {
	public String name = "";
	/** {@link ZoneEdit#KIND_PROJECT} or {@link ZoneEdit#KIND_AREA}: only protected, no parts or exports. */
	public String kind = ZoneEdit.KIND_PROJECT;
	public String owner = "";
	public String ownerUuid = "";
	public String dimension = "minecraft:overworld";
	public int[] min = new int[3];
	public int[] max = new int[3];
	public List<Part> parts = new ArrayList<>();
	/** Number of the last export; the next one gets {@code versions + 1}. */
	public int versions;
	public long created;

	public static final class Part {
		public String name = "";
		public int order;
		public int[] min = new int[3];
		public int[] max = new int[3];

		public Box box() {
			return new Box(min, max);
		}

		/** Region name in the schematic, e.g. "01 foundation", so Litematica lists parts in build order. */
		public String regionName() {
			return String.format("%02d %s", order, name);
		}
	}

	/** Inclusive block box. */
	public record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		public Box(int[] min, int[] max) {
			this(min[0], min[1], min[2], max[0], max[1], max[2]);
		}

		public static Box of(BlockPos a, BlockPos b) {
			return new Box(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()),
				Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()));
		}

		public int sizeX() {
			return maxX - minX + 1;
		}

		public int sizeY() {
			return maxY - minY + 1;
		}

		public int sizeZ() {
			return maxZ - minZ + 1;
		}

		public long volume() {
			return (long) sizeX() * sizeY() * sizeZ();
		}

		public boolean contains(int x, int y, int z) {
			return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
		}

		public boolean containsBox(Box o) {
			return contains(o.minX, o.minY, o.minZ) && contains(o.maxX, o.maxY, o.maxZ);
		}

		public boolean intersects(Box o) {
			return minX <= o.maxX && maxX >= o.minX && minY <= o.maxY && maxY >= o.minY && minZ <= o.maxZ && maxZ >= o.minZ;
		}

		public BlockPos minPos() {
			return new BlockPos(minX, minY, minZ);
		}

		public int[] minArray() {
			return new int[] {minX, minY, minZ};
		}

		public int[] maxArray() {
			return new int[] {maxX, maxY, maxZ};
		}

		public List<ChunkPos> chunks() {
			List<ChunkPos> list = new ArrayList<>();
			for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
				for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
					list.add(new ChunkPos(cx, cz));
				}
			}
			return list;
		}

		public String describe() {
			return minX + " " + minY + " " + minZ + " to " + maxX + " " + maxY + " " + maxZ + " (" + sizeX() + "×" + sizeY() + "×" + sizeZ() + ")";
		}
	}

	public Box box() {
		return new Box(min, max);
	}

	public boolean isArea() {
		return ZoneEdit.KIND_AREA.equals(kind);
	}

	public List<Part> partsInOrder() {
		List<Part> sorted = new ArrayList<>(parts);
		sorted.sort(Comparator.comparingInt((Part p) -> p.order).thenComparing(p -> p.name));
		return sorted;
	}

	public Part part(String partName) {
		for (Part p : parts) {
			if (p.name.equalsIgnoreCase(partName)) {
				return p;
			}
		}
		return null;
	}

	public ProjectView view(int baseMissing) {
		ProjectView v = new ProjectView();
		v.name = name;
		v.kind = isArea() ? ZoneEdit.KIND_AREA : ZoneEdit.KIND_PROJECT;
		v.owner = owner;
		v.dimension = dimension;
		v.min = min.clone();
		v.max = max.clone();
		for (Part p : partsInOrder()) {
			ProjectView.Part vp = new ProjectView.Part();
			vp.name = p.name;
			vp.order = p.order;
			vp.min = p.min.clone();
			vp.max = p.max.clone();
			v.parts.add(vp);
		}
		v.versions = versions;
		v.baseMissing = baseMissing;
		return v;
	}
}
