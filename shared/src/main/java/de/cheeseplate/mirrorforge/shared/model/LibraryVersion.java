package de.cheeseplate.mirrorforge.shared.model;

import java.util.ArrayList;
import java.util.List;

/** One export of a project: a {@code .litematic} file plus optional one file per part. */
public final class LibraryVersion {
	public int version;
	public boolean delta;
	public long created;
	public String file = "";
	public long size;
	public String sha256 = "";
	/** World position of the schematic origin (the zone's minimum corner). */
	public int[] origin = new int[3];
	public int[] size3 = new int[3];
	/** Region names in build order, e.g. "01 foundation". Empty if the zone has no parts. */
	public List<String> parts = new ArrayList<>();
	public List<PartFile> partFiles = new ArrayList<>();
	/** Required items, most needed first. */
	public List<Material> materials = new ArrayList<>();
	public int blockCount;

	public static final class PartFile {
		public String part = "";
		public String file = "";
		public long size;
		public String sha256 = "";
		public int[] origin = new int[3];
	}

	public static final class Material {
		public String item = "";
		public int count;

		public Material() {
		}

		public Material(String item, int count) {
			this.item = item;
			this.count = count;
		}
	}
}
