package de.cheeseplate.mirrormatica.gui;

import de.cheeseplate.mirrorforge.shared.Hashing;
import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import de.cheeseplate.mirrorforge.shared.model.LibraryItem;
import de.cheeseplate.mirrorforge.shared.model.LibraryVersion;
import de.cheeseplate.mirrorforge.shared.model.ProjectView;
import de.cheeseplate.mirrorforge.shared.model.ZoneEdit;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import de.cheeseplate.mirrormatica.AutoPlacer;
import de.cheeseplate.mirrormatica.FileReceiver;
import de.cheeseplate.mirrormatica.Mirrormatica;
import de.cheeseplate.mirrormatica.ZoneSelections;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * The project library: one screen, opened with {@code /library} or from Litematica's main menu.
 * Every project of every player as one schematic (its sections are Litematica sub-regions). On the creative mirror a
 * project is a zone: Save keeps the current build for survival, Edit makes it the Litematica
 * selection, the bar at the bottom creates a project from the current selection. On survival
 * the same saved projects are listed; Show only shows what survival still needs.
 */
public final class LibraryScreen extends Screen {
	private static final int ROW = 20;
	private static final int TOP = 44;
	private static final int WHITE = 0xFFFFFFFF;
	private static final int GRAY = 0xFFAAAAAA;
	private static final int DARK = 0xFF777777;
	private static final int AQUA = 0xFF55FFFF;
	private static final int GOLD = 0xFFFFAA00;
	private static final int RED = 0xFFFF5555;
	private static final int GREEN = 0xFF55FF55;

	private static String search = "";
	private static String newName = "";
	private static boolean newArea;
	/** A project sent with "Create"; once the server lists it, it becomes the Litematica selection. */
	private static String pendingCreate = "";

	private int scroll;
	/** Key of the delete button that was clicked once and now asks "Delete?". */
	private String armedDelete = "";
	private ZoneSelections.Preview preview;
	private Component status;
	/** Buttons drawn in the last frame, for clicks. */
	private final List<Hit> hits = new ArrayList<>();

	public LibraryScreen() {
		super(Component.literal("Project library"));
	}

	/** New data arrived from the server. */
	public void refresh() {
		if (!pendingCreate.isEmpty()) {
			Entry e = entry(pendingCreate);
			if (e != null && e.zone != null) {
				pendingCreate = "";
				ZoneSelections.edit(e.zone);
			}
		}
		rebuildWidgets();
	}

	/** A message from the server or from Mirrormatica while the library is open (chat is hidden). */
	public void status(Component message) {
		status = message;
	}

	// ------------------------------------------------------------------ data

	/** One project: the zone (mirror only) and/or its saved states in the library. */
	private record Entry(String name, ProjectView zone, LibraryItem item) {
		boolean area() {
			return zone != null && ZoneEdit.KIND_AREA.equals(zone.kind);
		}

		/** Newest saved state: the full copy, or (survival) what survival still needs. */
		LibraryVersion version(boolean delta) {
			if (item == null) {
				return null;
			}
			for (int i = item.versions.size() - 1; i >= 0; i--) {
				if (item.versions.get(i).delta == delta) {
					return item.versions.get(i);
				}
			}
			return delta ? version(false) : null;
		}

		List<String> sections() {
			List<String> list = new ArrayList<>();
			if (zone != null) {
				List<ProjectView.Part> parts = new ArrayList<>(zone.parts);
				parts.sort(Comparator.comparingInt(p -> p.order));
				for (ProjectView.Part p : parts) {
					list.add(p.name);
				}
			} else if (version(false) != null) {
				for (String region : version(false).parts) {
					list.add(region.replaceFirst("^\\d+ ", ""));
				}
			}
			return list;
		}
	}

	private static List<Entry> entries() {
		LibraryData data = Mirrormatica.library();
		Map<String, Entry> map = new LinkedHashMap<>();
		for (ProjectView p : data.projects) {
			map.put(p.name, new Entry(p.name, p, null));
		}
		for (LibraryItem item : data.items) {
			Entry e = map.get(item.project);
			map.put(item.project, new Entry(item.project, e == null ? null : e.zone, item));
		}
		List<Entry> list = new ArrayList<>(map.values());
		list.sort(Comparator.comparing(Entry::name));
		return list;
	}

	private static Entry entry(String name) {
		for (Entry e : entries()) {
			if (e.name.equals(name)) {
				return e;
			}
		}
		return null;
	}

	private static boolean onMirror() {
		return Payloads.ROLE_MIRROR.equals(Mirrormatica.library().role);
	}

	// ------------------------------------------------------------------ show / hide / download

	/**
	 * Placements in Litematica that show this project (section ""), any saved state. Show puts its
	 * files into {@code temp}; before 0.5.2 they were in the project folder.
	 */
	private static List<SchematicPlacement> shown(String project, String section) {
		Path temp = AutoPlacer.folder(AutoPlacer.TEMP).toAbsolutePath().normalize();
		Path old = AutoPlacer.folder(project).toAbsolutePath().normalize();
		String q = Pattern.quote(Hashing.safeFileName(project) + "-");
		Pattern pattern = section.isEmpty()
			? Pattern.compile(q + "v\\d+(-delta)?\\.litematic")
			: Pattern.compile(q + "v\\d+(-delta)?-\\d+-" + Pattern.quote(Hashing.safeFileName(section).replace(' ', '-')) + "\\.litematic");
		List<SchematicPlacement> list = new ArrayList<>();
		for (SchematicPlacement p : DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()) {
			Path file = p.getSchematicFile();
			Path parent = file == null ? null : file.toAbsolutePath().normalize().getParent();
			if (parent != null && (temp.equals(parent) || old.equals(parent))
				&& pattern.matcher(file.getFileName().toString()).matches()) {
				list.add(p);
			}
		}
		return list;
	}

	private void hide(String project, String section) {
		SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
		for (SchematicPlacement p : shown(project, section)) {
			AutoPlacer.forget(p);
			manager.removeSchematicPlacement(p);
		}
	}

	/**
	 * Places the complete schematic, so blocks that are already right show no overlay. The delta
	 * (only what survival still needs) is saved next to it for Litematica's material list.
	 */
	private void show(Entry e, String section) {
		hide(e.name, section);
		fileAction("show", e.name, e.version(false).version, section);
		fetchDelta(e, section, false);
		status = Component.literal("Loading " + e.name + (section.isEmpty() ? "" : " / " + section) + "...").withStyle(ChatFormatting.GRAY);
	}

	/**
	 * Fetches the newest delta without placing it: into {@code Delta} for Show, or into the project
	 * folder when the player saves it with ↓.
	 */
	private static void fetchDelta(Entry e, String section, boolean save) {
		LibraryVersion delta = e.version(true);
		if (delta != null && delta.delta && (section.isEmpty() || hasPart(delta, section))) {
			if (save) {
				FileReceiver.expectSave(sha(delta, section));
			} else {
				FileReceiver.expectShowDelta(sha(delta, section));
			}
			fileAction("download", e.name, delta.version, section);
		}
	}

	/** sha256 of the file the mirror sends for this version and section (same match as the mirror). */
	private static String sha(LibraryVersion v, String section) {
		if (section.isEmpty()) {
			return v.sha256;
		}
		String sha = "";
		for (LibraryVersion.PartFile pf : v.partFiles) {
			if (pf.part.equalsIgnoreCase(section) || pf.part.endsWith(" " + section)) {
				sha = pf.sha256;
			}
		}
		return sha;
	}

	private static void fileAction(String op, String project, int version, String section) {
		Payloads.FileWish wish = new Payloads.FileWish();
		wish.project = project;
		wish.version = version;
		wish.part = section;
		ClientPlayNetworking.send(new Payloads.LibraryAction(op, LibraryData.GSON.toJson(wish)));
	}

	// ------------------------------------------------------------------ rows

	private record Row(Entry entry, String section) {
		boolean isProject() {
			return section == null;
		}
	}

	private record Action(String label, int color, String tooltip, Runnable run) {
	}

	private record Hit(int x0, int y0, int x1, int y1, Runnable run) {
	}

	private List<Row> rows() {
		String filter = search.toLowerCase(Locale.ROOT).trim();
		List<Row> rows = new ArrayList<>();
		for (Entry e : entries()) {
			boolean visible = onMirror() ? true : e.item != null && !e.item.versions.isEmpty();
			if (!visible || (!filter.isEmpty() && !e.name.toLowerCase(Locale.ROOT).contains(filter))) {
				continue;
			}
			rows.add(new Row(e, null));
		}
		return rows;
	}

	private String meta(Row row) {
		Entry e = row.entry;
		if (!row.isProject()) {
			if (e.zone != null) {
				for (ProjectView.Part p : e.zone.parts) {
					if (p.name.equals(row.section)) {
						return (p.max[0] - p.min[0] + 1) + "×" + (p.max[1] - p.min[1] + 1) + "×" + (p.max[2] - p.min[2] + 1);
					}
				}
			}
			return "";
		}
		if (e.area()) {
			int chunks = ((e.zone.max[0] >> 4) - (e.zone.min[0] >> 4) + 1) * ((e.zone.max[2] >> 4) - (e.zone.min[2] >> 4) + 1);
			return "protected · " + chunks + " chunks";
		}
		int n = e.sections().size();
		String text = n + (n == 1 ? " section" : " sections");
		if (onMirror()) {
			LibraryVersion saved = e.version(false);
			return text + (saved == null ? " · not saved yet" : " · saved " + ago(saved.created));
		}
		LibraryVersion v = e.version(true);
		return text + (v != null && v.delta ? " · " + v.blockCount + " blocks to build" : "");
	}

	private static String ago(long time) {
		long minutes = Math.max(0, (System.currentTimeMillis() - time) / 60_000);
		if (minutes < 1) {
			return "just now";
		}
		if (minutes < 60) {
			return minutes + " min ago";
		}
		long hours = minutes / 60;
		return hours < 24 ? hours + " h ago" : hours / 24 + " d ago";
	}

	/** The buttons of a row, right to left. */
	private List<Action> actions(Row row) {
		Entry e = row.entry;
		List<Action> list = new ArrayList<>();
		String section = row.isProject() ? "" : row.section;
		String key = e.name + "/" + section;
		if (row.isProject() && (onMirror() ? e.zone != null : e.item != null)) {
			boolean armed = armedDelete.equals(key);
			list.add(new Action(armed ? "Delete?" : "✕", RED, armed ? "Click again to delete it for everyone, on both servers" : "Delete this project", () -> {
				if (armed) {
					if (!onMirror()) {
						hide(e.name, "");
					}
					ZoneSelections.delete(e.name);
					armedDelete = "";
				} else {
					armedDelete = key;
				}
			}));
		}
		if (!e.area()) {
			LibraryVersion full = e.version(false);
			boolean saved = full != null && (section.isEmpty() || hasPart(full, section));
			list.add(new Action("↓", saved ? WHITE : DARK, "Save the complete schematic and the delta (for the material list) into schematics/MirrorForge/" + Hashing.safeFileName(e.name) + "/", () -> {
				if (saved) {
					FileReceiver.expectSave(sha(full, section));
					fileAction("download", e.name, full.version, section);
					fetchDelta(e, section, true);
				} else {
					status = Component.literal("Save the project first.").withStyle(ChatFormatting.RED);
				}
			}));
		}
		if (row.isProject() && onMirror() && e.zone != null) {
			list.add(new Action("Edit", WHITE, "Load it as your Litematica selection. Change the boxes in the Area Editor, then press Overwrite below", () -> {
				ZoneSelections.edit(e.zone);
				newName = e.name;
				newArea = e.area();
				rebuildWidgets();
			}));
			if (!e.area()) {
				list.add(new Action("Save", GREEN, "Keep the current build. Survival sees it right away", () -> save(e)));
			}
		}
		if (!e.area() && !onMirror()) {
			// On creative the build itself is right there; showing it is only useful on survival.
			boolean isShown = !shown(e.name, section).isEmpty();
			LibraryVersion v = e.version(false);
			boolean saved = v != null && (section.isEmpty() || hasPart(v, section));
			list.add(new Action(isShown ? "Hide" : "Show", saved ? AQUA : DARK, isShown ? "Hide it in Litematica"
				: "Place it in Litematica: blocks already right show nothing, missing ones blue, wrong ones red, ones to remove purple", () -> {
				if (isShown) {
					hide(e.name, section);
				} else if (saved) {
					show(e, section);
				} else {
					status = Component.literal("Not saved on creative yet.").withStyle(ChatFormatting.RED);
				}
			}));
		}
		return list;
	}

	private static boolean hasPart(LibraryVersion v, String section) {
		for (LibraryVersion.PartFile pf : v.partFiles) {
			if (pf.part.endsWith(" " + section)) {
				return true;
			}
		}
		return false;
	}

	private void save(Entry e) {
		ZoneSelections.snapshot(e.name);
		status = Component.literal("Saving " + e.name + "...").withStyle(ChatFormatting.GRAY);
	}

	// ------------------------------------------------------------------ widgets

	private int listBottom() {
		return onMirror() ? height - 34 : height - 10;
	}

	@Override
	protected void init() {
		EditBox searchBox = new EditBox(font, width - 170, 8, 160, 18, Component.literal("Search"));
		searchBox.setHint(Component.literal("Search").withStyle(ChatFormatting.DARK_GRAY));
		searchBox.setValue(search);
		searchBox.setResponder(text -> {
			search = text;
			scroll = 0;
		});
		addRenderableWidget(searchBox);
		if (!onMirror()) {
			return;
		}
		preview = ZoneSelections.current();
		if (newName.isEmpty() && preview.edit() != null) {
			newName = preview.suggestedName();
		}
		int y = height - 26;
		Button create = Button.builder(Component.literal(createLabel()), b -> create()).bounds(width - 80, y, 70, 20).build();
		Button kind = Button.builder(Component.literal(newArea ? "Protected" : "Build"), b -> {
			newArea = !newArea;
			rebuildWidgets();
		}).bounds(width - 156, y, 72, 20).build();
		EditBox name = new EditBox(font, width - 280, y + 1, 120, 18, Component.literal("Name"));
		name.setMaxLength(32);
		name.setHint(Component.literal("name").withStyle(ChatFormatting.DARK_GRAY));
		name.setValue(newName);
		name.setResponder(text -> {
			newName = text;
			create.setMessage(Component.literal(createLabel()));
		});
		boolean usable = preview.edit() != null;
		name.visible = usable;
		kind.visible = usable;
		create.visible = usable;
		addRenderableWidget(name);
		addRenderableWidget(kind);
		addRenderableWidget(create);
	}

	/** The existing project with the name typed at the bottom, or null. */
	private static Entry overwriting() {
		Entry e = entry(ZoneSelections.cleanName(newName, ""));
		return e != null && e.zone != null ? e : null;
	}

	private static String createLabel() {
		return overwriting() != null ? "Overwrite" : "+ Create";
	}

	private void create() {
		String chosen = ZoneSelections.cleanName(newName, "");
		if (!ZoneSelections.validName(chosen)) {
			status = Component.literal("Names use a-z, 0-9, - and _.").withStyle(ChatFormatting.RED);
			return;
		}
		if (overwriting() != null) {
			// One step on the server: the zone changes within a single tick, so the sync cannot slip in between.
			if (ZoneSelections.save(chosen, newArea ? ZoneEdit.KIND_AREA : ZoneEdit.KIND_PROJECT, false)) {
				if (!newArea) {
					ZoneSelections.snapshot(chosen);
				}
				status = Component.literal("Overwriting " + chosen + "...").withStyle(ChatFormatting.GRAY);
			}
			return;
		}
		if (entry(chosen) != null) {
			status = Component.literal("\"" + chosen + "\" already exists.").withStyle(ChatFormatting.RED);
			return;
		}
		if (ZoneSelections.save(chosen, newArea ? ZoneEdit.KIND_AREA : ZoneEdit.KIND_PROJECT, true)) {
			pendingCreate = chosen;
			status = Component.literal("Creating " + chosen + "...").withStyle(ChatFormatting.GRAY);
		}
	}

	// ------------------------------------------------------------------ rendering

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		super.render(g, mouseX, mouseY, partialTick);
		LibraryData data = Mirrormatica.library();
		g.drawString(font, "Project library", 12, 13, GOLD);
		String server = onMirror() ? "Creative" : "Survival";
		g.drawString(font, server, 12 + font.width("Project library") + 8, 13, DARK);
		if (status != null) {
			g.drawString(font, font.plainSubstrByWidth(status.getString(), width - 24), 12, 30,
				status.getStyle().getColor() != null ? 0xFF000000 | status.getStyle().getColor().getValue() : WHITE);
		}

		int left = 10;
		int right = width - 10;
		int bottom = listBottom();
		g.fill(left, TOP, right, bottom, 0x80000000);
		hits.clear();
		List<Row> rows = rows();
		if (!data.libraryOnline) {
			drawWrapped(g, data.message, left + 6, TOP + 6, right - left - 12, GOLD);
		} else if (rows.isEmpty()) {
			drawWrapped(g, onMirror() ? "No projects yet. Select an area with Litematica's tool; it shows up at the bottom." : "No projects yet. They are made on the creative server.", left + 6, TOP + 6,
				right - left - 12, GRAY);
		}
		g.enableScissor(left, TOP, right, bottom);
		int y = TOP + 2 - scroll;
		for (Row row : rows) {
			if (y + ROW > TOP && y < bottom) {
				drawRow(g, row, left, right, y, mouseX, mouseY, bottom);
			}
			y += ROW;
		}
		g.disableScissor();

		if (onMirror()) {
			int by = height - 20;
			String info;
			if (preview == null || preview.edit() == null) {
				info = "Select an area with Litematica's tool to make a project.";
			} else {
				int[] s = preview.size();
				int boxes = newArea ? 1 : Math.max(1, preview.edit().parts.size());
				info = "Your selection: " + boxes + (boxes == 1 ? " box, " : " boxes, ") + s[0] + "×" + s[1] + "×" + s[2];
				if (!newArea && preview.error() != null) {
					info = preview.error();
				}
			}
			g.drawString(font, font.plainSubstrByWidth(info, width - 300), 12, by - 4,
				preview != null && preview.edit() != null && (newArea || preview.error() == null) ? GRAY : RED);
		}
	}

	private void drawRow(GuiGraphics g, Row row, int left, int right, int y, int mouseX, int mouseY, int bottom) {
		Entry e = row.entry;
		boolean hover = mouseX >= left && mouseX < right && mouseY >= y && mouseY < y + ROW && mouseY >= TOP && mouseY < bottom;
		if (hover) {
			g.fill(left + 1, y, right - 1, y + ROW - 1, 0x25FFFFFF);
		}
		int bx = right - 4;
		for (Action a : actions(row)) {
			int w = Math.max(18, font.width(a.label) + 8);
			bx -= w;
			boolean over = mouseX >= bx && mouseX < bx + w && mouseY >= y + 2 && mouseY < y + ROW - 2;
			g.fill(bx, y + 2, bx + w, y + ROW - 2, over ? 0x80FFFFFF : 0x40FFFFFF);
			g.drawString(font, a.label, bx + (w - font.width(a.label)) / 2, y + 6, a.color);
			hits.add(new Hit(bx, Math.max(y + 2, TOP), bx + w, Math.min(y + ROW - 2, bottom), a.run));
			if (over && a.tooltip != null) {
				g.setTooltipForNextFrame(font, Component.literal(a.tooltip), mouseX, mouseY);
			}
			bx -= 3;
		}
		int x = left + 6;
		if (row.isProject()) {
			if (e.area()) {
				g.drawString(font, "■", x, y + 6, GREEN);
				x += 12;
			}
			g.drawString(font, e.name, x, y + 6, AQUA);
			x += font.width(e.name) + 8;
		} else {
			x += 24;
			g.drawString(font, row.section, x, y + 6, WHITE);
			x += font.width(row.section) + 8;
		}
		g.drawString(font, font.plainSubstrByWidth(meta(row), Math.max(0, bx - x - 6)), x, y + 6, GRAY);
	}

	private int drawWrapped(GuiGraphics g, String text, int x, int y, int width, int color) {
		for (FormattedCharSequence line : font.split(Component.literal(text), Math.max(20, width))) {
			g.drawString(font, line, x, y, color);
			y += 10;
		}
		return y + 2;
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		double mx = event.x();
		double my = event.y();
		for (Hit h : hits) {
			if (mx >= h.x0 && mx < h.x1 && my >= h.y0 && my < h.y1) {
				String armed = armedDelete;
				h.run.run();
				if (armed.equals(armedDelete) && !armed.isEmpty()) {
					armedDelete = "";
				}
				return true;
			}
		}
		armedDelete = "";
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (mouseY >= TOP && mouseY < listBottom()) {
			int max = Math.max(0, rows().size() * ROW - (listBottom() - TOP) + 4);
			scroll = (int) Math.max(0, Math.min(max, scroll - scrollY * ROW));
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
