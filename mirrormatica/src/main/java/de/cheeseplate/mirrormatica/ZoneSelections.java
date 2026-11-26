package de.cheeseplate.mirrormatica;

import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import de.cheeseplate.mirrorforge.shared.model.ProjectView;
import de.cheeseplate.mirrorforge.shared.model.ZoneEdit;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.selection.SelectionManager;
import fi.dy.masa.litematica.selection.SelectionMode;
import fi.dy.masa.litematica.tool.ToolMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/**
 * Zones as Litematica area selections: the selection is the zone, each sub-region box a part
 * (build step). A box called "zone" sets the zone box explicitly; otherwise the zone is the box
 * around all boxes. Box names like "01 foundation" give the build order.
 */
public final class ZoneSelections {
	private ZoneSelections() {
	}

	private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
	private static final Pattern ORDERED = Pattern.compile("^(\\d{1,3})[\\s._-]*(.*)$");
	public static final String ZONE_BOX = "zone";

	/** What the current selection would become. {@code error} is set when it cannot be used. */
	public record Preview(String selectionName, String suggestedName, ZoneEdit edit, String error) {
		public int[] size() {
			if (edit == null) {
				return new int[3];
			}
			int[] min = edit.min;
			int[] max = edit.max;
			if (min == null) {
				min = edit.parts.get(0).min.clone();
				max = edit.parts.get(0).max.clone();
				for (ZoneEdit.Part p : edit.parts) {
					for (int i = 0; i < 3; i++) {
						min[i] = Math.min(min[i], p.min[i]);
						max[i] = Math.max(max[i], p.max[i]);
					}
				}
			}
			return new int[] {max[0] - min[0] + 1, max[1] - min[1] + 1, max[2] - min[2] + 1};
		}
	}

	/** Reads Litematica's current area selection. */
	public static Preview current() {
		AreaSelection selection = DataManager.getSelectionManager().getCurrentSelection();
		if (selection == null) {
			return new Preview("", "", null, "You have no area selection. Select an area with Litematica's tool first.");
		}
		List<Box> boxes = new ArrayList<>();
		for (Box b : selection.getAllSubRegionBoxes()) {
			if (b.getPos1() != null && b.getPos2() != null) {
				boxes.add(b);
			}
		}
		String selName = selection.getName() == null ? "" : selection.getName();
		if (boxes.isEmpty()) {
			return new Preview(selName, cleanName(selName, "zone"), null,
				"The selection \"" + selName + "\" has no complete box. Set both corners with Litematica's tool.");
		}

		ZoneEdit edit = new ZoneEdit();
		edit.name = cleanName(selName, "");
		Box zoneBox = null;
		List<Box> parts = new ArrayList<>();
		for (Box b : boxes) {
			if (boxes.size() > 1 && ZONE_BOX.equalsIgnoreCase(b.getName().trim())) {
				zoneBox = b;
			} else {
				parts.add(b);
			}
		}
		if (zoneBox != null) {
			edit.min = min(zoneBox);
			edit.max = max(zoneBox);
		}
		{
			// Every box is a section; a single box becomes one section named like the selection.
			Set<String> used = new HashSet<>();
			int fallback = 0;
			for (Box b : parts) {
				ZoneEdit.Part p = new ZoneEdit.Part();
				String raw = b.getName() == null ? "" : b.getName().trim();
				Matcher m = ORDERED.matcher(raw);
				if (m.matches()) {
					p.order = Integer.parseInt(m.group(1));
					raw = m.group(2);
				} else {
					p.order = 1000 + fallback;
				}
				fallback++;
				String name = cleanName(raw, parts.size() == 1 && !edit.name.isEmpty() ? edit.name : "section" + fallback);
				String unique = name;
				for (int i = 2; used.contains(unique); i++) {
					unique = name.substring(0, Math.min(name.length(), 28)) + "-" + i;
				}
				used.add(unique);
				p.name = unique;
				p.min = min(b);
				p.max = max(b);
				edit.parts.add(p);
			}
			edit.parts.sort((a, c) -> a.order != c.order ? Integer.compare(a.order, c.order) : a.name.compareTo(c.name));
		}
		String overlap = overlap(edit.parts);
		return new Preview(selName, edit.name, edit, overlap);
	}

	/** Turns any text into a valid zone or part name, or {@code fallback} when nothing is left. */
	public static String cleanName(String text, String fallback) {
		String s = text.toLowerCase(Locale.ROOT).trim().replaceAll("[^a-z0-9_-]+", "-").replaceAll("-{2,}", "-").replaceAll("^[-_]+|[-_]+$", "");
		if (s.length() > 32) {
			s = s.substring(0, 32).replaceAll("[-_]+$", "");
		}
		return NAME.matcher(s).matches() ? s : fallback;
	}

	public static boolean validName(String name) {
		return NAME.matcher(name).matches();
	}

	private static String overlap(List<ZoneEdit.Part> parts) {
		for (int i = 0; i < parts.size(); i++) {
			for (int j = i + 1; j < parts.size(); j++) {
				ZoneEdit.Part a = parts.get(i);
				ZoneEdit.Part b = parts.get(j);
				boolean hit = true;
				for (int k = 0; k < 3; k++) {
					hit &= a.min[k] <= b.max[k] && a.max[k] >= b.min[k];
				}
				if (hit) {
					return "The boxes \"" + a.name + "\" and \"" + b.name + "\" overlap. Sections must not overlap.";
				}
			}
		}
		return null;
	}

	private static int[] min(Box b) {
		BlockPos p1 = b.getPos1();
		BlockPos p2 = b.getPos2();
		return new int[] {Math.min(p1.getX(), p2.getX()), Math.min(p1.getY(), p2.getY()), Math.min(p1.getZ(), p2.getZ())};
	}

	private static int[] max(Box b) {
		BlockPos p1 = b.getPos1();
		BlockPos p2 = b.getPos2();
		return new int[] {Math.max(p1.getX(), p2.getX()), Math.max(p1.getY(), p2.getY()), Math.max(p1.getZ(), p2.getZ())};
	}

	// ------------------------------------------------------------------ to the server

	/**
	 * Sends the current selection as zone {@code name}: {@code create} makes a new zone (the name must
	 * be free), otherwise box and parts of the existing zone are replaced.
	 */
	public static boolean save(String name, String kind, boolean create) {
		Preview preview = current();
		if (preview.edit() == null) {
			Mirrormatica.chat(Component.literal(preview.error()).withStyle(ChatFormatting.RED));
			return false;
		}
		if (preview.error() != null && !ZoneEdit.KIND_AREA.equals(kind)) {
			Mirrormatica.chat(Component.literal(preview.error()).withStyle(ChatFormatting.RED));
			return false;
		}
		ZoneEdit edit = preview.edit();
		edit.name = name;
		edit.kind = kind;
		if (ZoneEdit.KIND_AREA.equals(kind)) {
			// Areas have no parts: they protect the box around everything.
			int[] size = preview.size();
			if (edit.min == null) {
				int[] min = edit.parts.get(0).min.clone();
				for (ZoneEdit.Part p : edit.parts) {
					for (int i = 0; i < 3; i++) {
						min[i] = Math.min(min[i], p.min[i]);
					}
				}
				edit.min = min;
				edit.max = new int[] {min[0] + size[0] - 1, min[1] + size[1] - 1, min[2] + size[2] - 1};
			}
			edit.parts.clear();
		}
		return send(create ? "create" : "save", LibraryData.GSON.toJson(edit));
	}

	public static boolean delete(String name) {
		return send("delete", name);
	}

	private static boolean send(String op, String json) {
		if (!ClientPlayNetworking.canSend(Payloads.ZoneEditPayload.TYPE)) {
			Mirrormatica.chat(Component.literal("This server's MirrorForge is too old for zone editing. Use /project instead.").withStyle(ChatFormatting.RED));
			return false;
		}
		ClientPlayNetworking.send(new Payloads.ZoneEditPayload(op, json));
		return true;
	}

	// ------------------------------------------------------------------ to Litematica

	/**
	 * Loads a zone into Litematica as the current area selection (one box per part, or one box for
	 * the zone) and switches the tool to area selection, so it can be edited right away.
	 */
	public static void edit(ProjectView zone) {
		SelectionManager manager = DataManager.getSelectionManager();
		Path dir = DataManager.getAreaSelectionsBaseDirectory().resolve("MirrorForge");
		try {
			Files.createDirectories(dir);
		} catch (IOException e) {
			Mirrormatica.chat(Component.literal("Could not create " + dir + ": " + e.getMessage()).withStyle(ChatFormatting.RED));
			return;
		}
		String id = dir.resolve(zone.name + ".json").toAbsolutePath().toString();
		AreaSelection selection = Files.exists(Path.of(id)) ? manager.getOrLoadSelection(id) : null;
		if (selection == null) {
			id = manager.createNewSelection(dir, zone.name);
			selection = manager.getOrLoadSelection(id);
		}
		if (selection == null) {
			Mirrormatica.chat(Component.literal("Litematica could not create the selection.").withStyle(ChatFormatting.RED));
			return;
		}
		selection.setName(zone.name);
		selection.removeAllSubRegionBoxes();
		boolean area = ZoneEdit.KIND_AREA.equals(zone.kind);
		if (area || zone.parts.isEmpty()) {
			selection.addSubRegionBox(box(zone.min, zone.max, zone.name), false);
		} else {
			boolean zoneIsAround = true;
			int[] min = zone.parts.get(0).min.clone();
			int[] max = zone.parts.get(0).max.clone();
			for (ProjectView.Part p : zone.parts) {
				selection.addSubRegionBox(box(p.min, p.max, String.format("%02d %s", p.order, p.name)), false);
				for (int i = 0; i < 3; i++) {
					min[i] = Math.min(min[i], p.min[i]);
					max[i] = Math.max(max[i], p.max[i]);
				}
			}
			for (int i = 0; i < 3; i++) {
				zoneIsAround &= min[i] == zone.min[i] && max[i] == zone.max[i];
			}
			if (!zoneIsAround) {
				// The zone is bigger than its parts: keep that with an extra box called "zone".
				selection.addSubRegionBox(box(zone.min, zone.max, ZONE_BOX), false);
			}
		}
		if (manager.getSelectionMode() != SelectionMode.NORMAL) {
			manager.switchSelectionMode();
		}
		manager.setCurrentSelection(id);
		DataManager.setToolMode(ToolMode.AREA_SELECTION);
		Mirrormatica.chat(Component.literal("\"" + zone.name + "\" is now your Litematica selection. Change it with the tool, then press "
			+ "Save in the project library.").withStyle(ChatFormatting.GREEN));
	}

	/** The project as an edit, with its sections. A project without sections gets its box as one section. */
	private static ZoneEdit editOf(ProjectView zone) {
		ZoneEdit edit = new ZoneEdit();
		edit.name = zone.name;
		edit.kind = zone.kind;
		edit.min = zone.min.clone();
		edit.max = zone.max.clone();
		for (ProjectView.Part v : zone.parts) {
			ZoneEdit.Part p = new ZoneEdit.Part();
			p.name = v.name;
			p.order = v.order;
			p.min = v.min.clone();
			p.max = v.max.clone();
			edit.parts.add(p);
		}
		if (edit.parts.isEmpty() && !ZoneEdit.KIND_AREA.equals(zone.kind)) {
			ZoneEdit.Part p = new ZoneEdit.Part();
			p.name = zone.name;
			p.order = 1;
			p.min = zone.min.clone();
			p.max = zone.max.clone();
			edit.parts.add(p);
		}
		return edit;
	}

	/**
	 * Adds every box of the current Litematica selection as a new section of {@code zone}, after its
	 * existing sections. The project grows to fit them. Returns false if nothing was sent.
	 */
	public static boolean addSections(ProjectView zone) {
		Preview preview = current();
		if (preview.edit() == null) {
			Mirrormatica.chat(Component.literal(preview.error()).withStyle(ChatFormatting.RED));
			return false;
		}
		ZoneEdit edit = editOf(zone);
		Set<String> used = new HashSet<>();
		int order = 0;
		for (ZoneEdit.Part p : edit.parts) {
			used.add(p.name);
			order = Math.max(order, p.order);
		}
		List<ZoneEdit.Part> added = preview.edit().parts;
		if (added.isEmpty() && preview.edit().min != null) {
			ZoneEdit.Part p = new ZoneEdit.Part();
			p.min = preview.edit().min;
			p.max = preview.edit().max;
			added = List.of(p);
		}
		int before = edit.parts.size();
		for (ZoneEdit.Part p : added) {
			if (edit.parts.stream().anyMatch(o -> java.util.Arrays.equals(o.min, p.min) && java.util.Arrays.equals(o.max, p.max))) {
				continue; // already a section
			}
			String base = p.name.isEmpty() || p.name.equals(zone.name) ? "section" + (edit.parts.size() + 1) : p.name;
			String unique = base;
			for (int i = 2; used.contains(unique); i++) {
				unique = base.substring(0, Math.min(base.length(), 28)) + "-" + i;
			}
			used.add(unique);
			p.name = unique;
			p.order = ++order;
			edit.parts.add(p);
			for (int i = 0; i < 3; i++) {
				edit.min[i] = Math.min(edit.min[i], p.min[i]);
				edit.max[i] = Math.max(edit.max[i], p.max[i]);
			}
		}
		if (edit.parts.size() == before) {
			Mirrormatica.chat(Component.literal("Every box of your selection is already a section of " + zone.name
				+ ". Add a new box with Litematica's tool first.").withStyle(ChatFormatting.RED));
			return false;
		}
		String overlap = overlap(edit.parts);
		if (overlap != null) {
			Mirrormatica.chat(Component.literal(overlap).withStyle(ChatFormatting.RED));
			return false;
		}
		return send("save", LibraryData.GSON.toJson(edit));
	}

	/** Name of Litematica's current area selection, or "" if there is none. */
	public static String currentSelectionName() {
		AreaSelection selection = DataManager.getSelectionManager().getCurrentSelection();
		return selection == null || selection.getName() == null ? "" : selection.getName();
	}

	/** Asks the mirror to keep the project's current build as the new state for survival. */
	public static boolean snapshot(String name) {
		return send("snapshot", name);
	}

	/** Removes one section; the project keeps its box, so its protection does not change. */
	public static boolean removeSection(ProjectView zone, String section) {
		ZoneEdit edit = editOf(zone);
		edit.parts.removeIf(p -> p.name.equals(section));
		return send("save", LibraryData.GSON.toJson(edit));
	}

	private static Box box(int[] min, int[] max, String name) {
		return new Box(new BlockPos(min[0], min[1], min[2]), new BlockPos(max[0], max[1], max[2]), name);
	}
}
