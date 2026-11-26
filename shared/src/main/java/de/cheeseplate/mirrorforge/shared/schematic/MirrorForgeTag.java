package de.cheeseplate.mirrorforge.shared.schematic;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/**
 * The extra {@code MirrorForge} compound written into the root of every exported
 * {@code .litematic}. Litematica ignores unknown root tags, so the file stays a normal
 * schematic, but Mirrormatica can read where it belongs.
 */
public record MirrorForgeTag(
	String project,
	int version,
	String author,
	String dimension,
	int[] origin,
	boolean delta,
	List<String> parts,
	String part) {

	public static final String KEY = "MirrorForge";
	public static final int FORMAT = 1;

	public CompoundTag toNbt() {
		CompoundTag tag = new CompoundTag();
		tag.putInt("Format", FORMAT);
		tag.putString("Project", project);
		tag.putInt("Version", version);
		tag.putString("Author", author);
		tag.putString("Dimension", dimension);
		tag.put("Origin", new IntArrayTag(origin.clone()));
		tag.putBoolean("Delta", delta);
		ListTag list = new ListTag();
		for (String p : parts) {
			list.add(StringTag.valueOf(p));
		}
		tag.put("Parts", list);
		if (part != null) {
			tag.putString("Part", part);
		}
		return tag;
	}

	/** Reads the tag from a schematic root compound, or returns {@code null} if there is none. */
	public static MirrorForgeTag read(CompoundTag root) {
		if (!root.contains(KEY)) {
			return null;
		}
		CompoundTag tag = root.getCompoundOrEmpty(KEY);
		int[] origin = tag.getIntArray("Origin").orElse(new int[0]);
		if (origin.length != 3) {
			return null;
		}
		List<String> parts = new ArrayList<>();
		for (Tag t : tag.getListOrEmpty("Parts")) {
			t.asString().ifPresent(parts::add);
		}
		return new MirrorForgeTag(
			tag.getStringOr("Project", ""),
			tag.getIntOr("Version", 0),
			tag.getStringOr("Author", ""),
			tag.getStringOr("Dimension", "minecraft:overworld"),
			origin,
			tag.getBooleanOr("Delta", false),
			parts,
			tag.contains("Part") ? tag.getStringOr("Part", null) : null);
	}

	/** Text for the schematic description, readable in Litematica without Mirrormatica. */
	public String describe() {
		StringBuilder sb = new StringBuilder();
		sb.append("MirrorForge: ").append(project).append(" v").append(version);
		if (delta) {
			sb.append(" (delta)");
		}
		if (part != null) {
			sb.append(", part ").append(part);
		}
		sb.append(". Place at X ").append(origin[0]).append(" Y ").append(origin[1]).append(" Z ").append(origin[2])
			.append(" in ").append(dimension).append('.');
		return sb.toString();
	}
}
