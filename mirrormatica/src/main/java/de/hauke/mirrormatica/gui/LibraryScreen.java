package de.hauke.mirrormatica.gui;

import de.hauke.mirrorforge.shared.model.LibraryData;
import de.hauke.mirrorforge.shared.model.LibraryItem;
import de.hauke.mirrorforge.shared.model.LibraryVersion;
import de.hauke.mirrorforge.shared.model.ProjectView;
import de.hauke.mirrorforge.shared.model.SharedPlacement;
import de.hauke.mirrorforge.shared.model.ZoneEdit;
import de.hauke.mirrorforge.shared.net.Payloads;
import de.hauke.mirrormatica.Mirrormatica;
import de.hauke.mirrormatica.SharedSync;
import de.hauke.mirrormatica.ZoneSelections;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * The {@code /library} menu with three tabs: Builds (exports in the library), Placements (shared
 * placements, what Syncmatica showed) and My zones (on the mirror). The list is on the left, the
 * selected entry with its few buttons on the right. Actions run the normal commands or the
 * Mirrormatica network calls, so the server checks every permission.
 */
public final class LibraryScreen extends Screen {
	private enum Tab {
		BUILDS("Builds"), PLACEMENTS("Placements"), ZONES("My zones");

		final String label;

		Tab(String label) {
			this.label = label;
		}
	}

	private static final int ROW = 22;
	private static final int TOP = 58;
	private static final int WHITE = 0xFFFFFFFF;
	private static final int GRAY = 0xFFAAAAAA;
	private static final int AQUA = 0xFF55FFFF;
	private static final int GOLD = 0xFFFFAA00;
	private static final int RED = 0xFFFF5555;

	private static Tab tab = Tab.BUILDS;
	private static String search = "";
	private static String selectedKey = "";
	private static int versionOffset;
	/** Small toggle next to the search box: everything (default) or only your own entries. */
	private static boolean onlyMine;
	/** My zones: the right side shows "new zone from selection" instead of a zone. */
	private static boolean creating;
	private static String newName = "";
	private static String newKind = ZoneEdit.KIND_PROJECT;

	private EditBox searchBox;
	private int scroll;
	private boolean confirmDelete;
	/** Number of button rows on the right; the details panel ends above them. */
	private int actionRows;
	private ZoneSelections.Preview preview;
	/** The zone just sent with "Create"; once the server lists it, the menu shows it. */
	private static String pendingName = "";
	/** The last server message while the menu is open (chat is hidden behind it). */
	private Component status;

	public LibraryScreen() {
		super(Component.literal("MirrorForge"));
	}

	/** New data arrived from the server. */
	public void refresh() {
		confirmDelete = false;
		if (creating && !pendingName.isEmpty()) {
			for (ProjectView p : Mirrormatica.library().projects) {
				if (p.name.equals(pendingName)) {
					creating = false;
					selectedKey = pendingName;
					newName = "";
					break;
				}
			}
		}
		rebuildWidgets();
	}

	/** A chat message from the server arrived while the menu is open. */
	public void status(Component message) {
		status = message;
	}

	// ------------------------------------------------------------------ layout

	private int listLeft() {
		return 10;
	}

	private int listRight() {
		return width / 2 - 5;
	}

	private int detailLeft() {
		return width / 2 + 5;
	}

	private int detailRight() {
		return width - 10;
	}

	private int listBottom() {
		return height - 34;
	}

	/** Button row {@code index} on the right, counted from the bottom (1 = just above Close). */
	private int actionY(int index) {
		return height - 26 - 24 * index;
	}

	@Override
	protected void init() {
		LibraryData data = Mirrormatica.library();
		boolean mirror = Payloads.ROLE_MIRROR.equals(data.role);
		if (tab == Tab.ZONES && !mirror) {
			tab = Tab.BUILDS;
		}
		actionRows = 0;

		int x = 10;
		for (Tab t : Tab.values()) {
			if (t == Tab.ZONES && !mirror) {
				continue;
			}
			Button b = Button.builder(Component.literal(t.label), btn -> {
				tab = t;
				selectedKey = "";
				creating = false;
				scroll = 0;
				rebuildWidgets();
			}).bounds(x, 8, 90, 20).build();
			b.active = tab != t;
			addRenderableWidget(b);
			x += 94;
		}
		addRenderableWidget(Button.builder(Component.literal("↻"), b -> ClientPlayNetworking.send(new Payloads.LibraryRequest()))
			.bounds(width - 30, 8, 20, 20).tooltip(Tooltip.create(Component.literal("Refresh"))).build());

		boolean filterable = tab != Tab.ZONES;
		int toggleWidth = filterable ? 40 : 0;
		searchBox = new EditBox(font, listLeft(), 34, listRight() - listLeft() - toggleWidth, 18, Component.literal("Search"));
		searchBox.setHint(Component.literal("Search...").withStyle(ChatFormatting.DARK_GRAY));
		searchBox.setValue(search);
		searchBox.setResponder(text -> {
			search = text;
			scroll = 0;
		});
		addRenderableWidget(searchBox);
		if (filterable) {
			addRenderableWidget(Button.builder(Component.literal(onlyMine ? "Mine" : "All"), b -> {
				onlyMine = !onlyMine;
				scroll = 0;
				rebuildWidgets();
			}).bounds(listRight() - toggleWidth + 2, 33, toggleWidth - 2, 20)
				.tooltip(Tooltip.create(Component.literal(onlyMine
					? "Showing only your own entries. Click to show everything."
					: "Showing everything. Click to show only your own entries.")))
				.build());
		}

		addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose()).bounds(width - 70, height - 26, 60, 20).build());
		switch (tab) {
			case BUILDS -> initBuildActions();
			case PLACEMENTS -> initPlacementActions();
			case ZONES -> initZoneActions();
		}
	}

	/** Adds a button in row {@code row} (from the bottom); {@code col} 0 or 1 of {@code cols}. */
	private Button action(int row, int col, int cols, String label, String tooltip, Button.OnPress onPress) {
		int left = detailLeft();
		int full = detailRight() - left;
		int w = cols == 1 ? full : (full - 4) / 2;
		Button.Builder builder = Button.builder(Component.literal(label), onPress).bounds(left + col * (w + 4), actionY(row), w, 20);
		if (tooltip != null) {
			builder.tooltip(Tooltip.create(Component.literal(tooltip)));
		}
		Button b = builder.build();
		addRenderableWidget(b);
		actionRows = Math.max(actionRows, row);
		return b;
	}

	/** A button below the list (bottom left), for the tab's main "new" action. */
	private void listButton(String label, String tooltip, Button.OnPress onPress) {
		addRenderableWidget(Button.builder(Component.literal(label), onPress).bounds(listLeft(), height - 26, listRight() - listLeft(), 20)
			.tooltip(Tooltip.create(Component.literal(tooltip))).build());
	}

	private void deleteButton(int row, int col, int cols, String label, Runnable onConfirm) {
		action(row, col, cols, confirmDelete ? "Really " + label.toLowerCase(Locale.ROOT) + "?" : label, null, b -> {
			if (confirmDelete) {
				onConfirm.run();
				selectedKey = "";
			}
			confirmDelete = !confirmDelete;
			rebuildWidgets();
		});
	}

	private void initBuildActions() {
		LibraryItem item = selectedItem();
		if (item == null || item.versions.isEmpty()) {
			return;
		}
		LibraryVersion v = selectedVersion(item);
		int row = 1;
		if (item.canEdit) {
			action(row, 0, 2, "Visible to: " + (item.isPublic() ? "everyone" : "only you"),
				item.isPublic() ? "Click to make it private." : "Click to show it to everyone.",
				b -> command(item.isPublic() ? "unshare \"" + item.project + "\"" : "share \"" + item.project + "\" public"));
			deleteButton(row, 1, 2, "Delete", () -> command("library delete \"" + item.project + "\""));
			row++;
		}
		if (item.versions.size() > 1) {
			boolean latest = v == item.latest();
			action(row, 0, 1, "Version " + v.version + (latest ? " (latest)" : "") + "  ▸", "Click for an older version.", b -> {
				versionOffset = (versionOffset + 1) % item.versions.size();
				rebuildWidgets();
			});
			row++;
		}
		action(row, 0, 1, "Download & place", "Downloads it and places it at its spot in Litematica.",
			b -> command("library download \"" + item.project + "\" " + v.version));
	}

	private void initPlacementActions() {
		listButton("Share my selected placement", "Shares the placement selected in Litematica with everyone on this server.",
			b -> SharedSync.shareSelected());
		SharedPlacement p = selectedPlacement();
		if (p == null) {
			return;
		}
		boolean mine = isMe(p.ownerUuid) || Mirrormatica.library().admin;
		action(1, 0, mine ? 2 : 1, "Shown for me: " + (SharedSync.isShown(p.id) ? "yes" : "no"), "Only changes what you see.", b -> {
			SharedSync.toggle(p.id);
			rebuildWidgets();
		});
		if (mine) {
			deleteButton(1, 1, 2, "Remove for all", () -> SharedSync.requestRemove(p.id));
		}
	}

	private void initZoneActions() {
		listButton("+ New zone from selection", "Turns your Litematica area selection into a zone.", b -> {
			creating = true;
			selectedKey = "";
			pendingName = "";
			preview = ZoneSelections.current();
			newName = preview.suggestedName();
			rebuildWidgets();
		});
		if (creating) {
			initCreate();
			return;
		}
		ProjectView p = selectedZone();
		if (p == null) {
			return;
		}
		boolean area = ZoneEdit.KIND_AREA.equals(p.kind);
		// Right half only: right after "Create" the left half would be under the mouse.
		deleteButton(1, 1, 2, area ? "Delete area" : "Delete zone", () -> ZoneSelections.delete(p.name));
		action(2, 0, 2, "Edit in Litematica", "Loads the zone as your Litematica selection, so you can change it with the tool.", b -> {
			ZoneSelections.edit(p);
			onClose();
		});
		action(2, 1, 2, "Save selection here", "Replaces this zone's box and build steps with your current Litematica selection.",
			b -> ZoneSelections.save(p.name, p.kind, false));
		if (!area) {
			action(3, 0, 2, "Export", "Saves the whole zone as a new version in the library.", b -> command("project export " + p.name));
			Button delta = action(3, 1, 2, "Export changes", "Only what differs from survival: unchanged blocks stay empty.",
				b -> command("project export " + p.name + " delta"));
			delta.active = p.baseMissing == 0;
		}
	}

	private void initCreate() {
		if (preview == null) {
			preview = ZoneSelections.current();
		}
		boolean area = ZoneEdit.KIND_AREA.equals(newKind);
		EditBox name = new EditBox(font, detailLeft(), actionY(3), detailRight() - detailLeft(), 20, Component.literal("Name"));
		name.setHint(Component.literal("Zone name, e.g. iron-farm").withStyle(ChatFormatting.DARK_GRAY));
		name.setMaxLength(32);
		name.setValue(newName);
		addRenderableWidget(name);
		actionRows = 3;
		action(2, 0, 1, "Type: " + (area ? "protected area" : "project"),
			area ? "Protected area: nothing inside is ever changed by the sync. Full height, no exports. Click for project."
				: "Project: protected and exportable, boxes become build steps. Click for protected area.",
			b -> {
				newName = name.getValue();
				newKind = area ? ZoneEdit.KIND_PROJECT : ZoneEdit.KIND_AREA;
				rebuildWidgets();
			});
		Button create = action(1, 0, 2, "Create", null, b -> {
			String chosen = name.getValue().trim();
			newName = chosen;
			if (zoneExists(chosen.toLowerCase(Locale.ROOT))) {
				status = Component.literal("\"" + chosen + "\" already exists. Pick another name, or select that zone and press "
					+ "\"Save selection here\".").withStyle(ChatFormatting.RED);
				return;
			}
			if (ZoneSelections.save(chosen, newKind, true)) {
				pendingName = chosen.toLowerCase(Locale.ROOT);
			}
		});
		create.active = canCreate(newName, area);
		name.setResponder(text -> {
			newName = text;
			create.active = canCreate(text, area);
		});
		action(1, 1, 2, "Cancel", null, b -> {
			creating = false;
			rebuildWidgets();
		});
	}

	private static boolean zoneExists(String name) {
		for (ProjectView p : Mirrormatica.library().projects) {
			if (p.name.equals(name)) {
				return true;
			}
		}
		return false;
	}

	private boolean canCreate(String name, boolean area) {
		return preview.edit() != null && ZoneSelections.validName(name.trim()) && (area || preview.error() == null);
	}

	private void command(String command) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) {
			mc.player.connection.sendCommand(command);
			ClientPlayNetworking.send(new Payloads.LibraryRequest());
		}
	}

	private static boolean isMe(String uuid) {
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && mc.player.getUUID().toString().equals(uuid);
	}

	private static boolean isMyName(String name) {
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && mc.player.getName().getString().equals(name);
	}

	// ------------------------------------------------------------------ rows

	private record Row(String key, String title, String subtitle) {
	}

	private List<Row> rows() {
		List<Row> rows = new ArrayList<>();
		String filter = search.toLowerCase(Locale.ROOT).trim();
		LibraryData data = Mirrormatica.library();
		switch (tab) {
			case BUILDS -> {
				for (LibraryItem item : data.items) {
					if (onlyMine && !item.mine) {
						continue;
					}
					LibraryVersion v = item.latest();
					String sub = "by " + item.owner + (v == null ? "" : " · v" + v.version) + (item.isPublic() ? "" : " · private");
					rows.add(new Row(item.project, item.project, sub));
				}
			}
			case PLACEMENTS -> {
				Minecraft mc = Minecraft.getInstance();
				for (SharedPlacement p : SharedSync.list()) {
					if (onlyMine && !isMe(p.ownerUuid)) {
						continue;
					}
					String where;
					if (mc.player != null && mc.level != null && mc.level.dimension().location().toString().equals(p.dimension)) {
						double dx = mc.player.getX() - p.origin[0];
						double dz = mc.player.getZ() - p.origin[2];
						where = (int) Math.sqrt(dx * dx + dz * dz) + " m away";
					} else {
						where = p.dimension.replace("minecraft:", "");
					}
					rows.add(new Row(p.id, p.name + (SharedSync.isShown(p.id) ? "" : " (hidden)"), "by " + p.owner + " · " + where));
				}
			}
			case ZONES -> {
				for (ProjectView p : data.projects) {
					String sub;
					if (ZoneEdit.KIND_AREA.equals(p.kind)) {
						sub = "Protected area · " + chunks(p) + " chunks";
					} else {
						sub = "Project · " + size(p.min, p.max) + (p.parts.isEmpty() ? "" : " · " + p.parts.size() + " steps")
							+ " · " + p.versions + " exports";
					}
					rows.add(new Row(p.name, p.name, sub + (isMyName(p.owner) ? "" : " · " + p.owner)));
				}
			}
		}
		if (!filter.isEmpty()) {
			rows.removeIf(r -> !(r.title + " " + r.subtitle).toLowerCase(Locale.ROOT).contains(filter));
		}
		return rows;
	}

	private static String size(int[] min, int[] max) {
		return (max[0] - min[0] + 1) + "×" + (max[1] - min[1] + 1) + "×" + (max[2] - min[2] + 1);
	}

	private static int chunks(ProjectView p) {
		return ((p.max[0] >> 4) - (p.min[0] >> 4) + 1) * ((p.max[2] >> 4) - (p.min[2] >> 4) + 1);
	}

	private LibraryItem selectedItem() {
		for (LibraryItem item : Mirrormatica.library().items) {
			if (item.project.equals(selectedKey)) {
				return item;
			}
		}
		return null;
	}

	private LibraryVersion selectedVersion(LibraryItem item) {
		int index = item.versions.size() - 1 - (versionOffset % item.versions.size());
		return item.versions.get(Math.max(0, index));
	}

	private SharedPlacement selectedPlacement() {
		for (SharedPlacement p : SharedSync.list()) {
			if (p.id.equals(selectedKey)) {
				return p;
			}
		}
		return null;
	}

	private ProjectView selectedZone() {
		for (ProjectView p : Mirrormatica.library().projects) {
			if (p.name.equals(selectedKey)) {
				return p;
			}
		}
		return null;
	}

	// ------------------------------------------------------------------ rendering

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		super.render(g, mouseX, mouseY, partialTick);
		LibraryData data = Mirrormatica.library();
		String server = Payloads.ROLE_MIRROR.equals(data.role) ? "Mirror" : "Survival";
		g.drawString(font, server, width - 36 - font.width(server), 14, GRAY);

		if (status != null) {
			int sy = 30;
			for (FormattedCharSequence line : font.split(status, detailRight() - detailLeft())) {
				g.drawString(font, line, detailLeft(), sy, WHITE);
				sy += 10;
				if (sy > 50) {
					break;
				}
			}
		}

		// List
		List<Row> rows = rows();
		int top = TOP;
		int bottom = listBottom();
		g.fill(listLeft(), top, listRight(), bottom, 0x80000000);
		if (!data.libraryOnline && tab == Tab.BUILDS) {
			drawWrapped(g, data.message, listLeft() + 6, top + 6, listRight() - listLeft() - 12, GOLD);
		} else if (rows.isEmpty()) {
			drawWrapped(g, emptyText(), listLeft() + 6, top + 6, listRight() - listLeft() - 12, GRAY);
		}
		g.enableScissor(listLeft(), top, listRight(), bottom);
		int y = top + 2 - scroll;
		for (Row row : rows) {
			if (y + ROW > top && y < bottom) {
				boolean selected = row.key.equals(selectedKey) && !creating;
				boolean hover = mouseX >= listLeft() && mouseX < listRight() && mouseY >= y && mouseY < y + ROW && mouseY >= top && mouseY < bottom;
				if (selected || hover) {
					g.fill(listLeft() + 1, y, listRight() - 1, y + ROW - 1, selected ? 0x60FFFFFF : 0x30FFFFFF);
				}
				g.drawString(font, font.plainSubstrByWidth(row.title, listRight() - listLeft() - 10), listLeft() + 5, y + 2, AQUA);
				g.drawString(font, font.plainSubstrByWidth(row.subtitle, listRight() - listLeft() - 10), listLeft() + 5, y + 12, GRAY);
			}
			y += ROW;
		}
		g.disableScissor();

		// Details
		int left = detailLeft();
		int panelBottom = actionRows == 0 ? listBottom() : actionY(actionRows) - 4;
		g.fill(left, top, detailRight(), panelBottom, 0x80000000);
		int ly = top + 6;
		for (String line : details()) {
			int color = WHITE;
			if (line.startsWith("#")) {
				color = GOLD;
				line = line.substring(1);
			} else if (line.startsWith("~")) {
				color = GRAY;
				line = line.substring(1);
			} else if (line.startsWith("!")) {
				color = RED;
				line = line.substring(1);
			}
			ly = drawWrapped(g, line, left + 6, ly, detailRight() - left - 12, color);
			if (ly > panelBottom - 10) {
				break;
			}
		}
	}

	private String emptyText() {
		if (onlyMine && tab != Tab.ZONES) {
			return "You have nothing here yet. Click \"Mine\" to show everything again.";
		}
		return switch (tab) {
			case BUILDS -> "Nothing here yet. Builds appear here when someone exports a zone on the mirror.";
			case PLACEMENTS -> "No shared placements. Select a placement in Litematica and press \"Share my selected placement\".";
			case ZONES -> "No zones yet. Select an area with Litematica's tool, then press \"New zone from selection\".";
		};
	}

	private List<String> details() {
		List<String> lines = new ArrayList<>();
		switch (tab) {
			case BUILDS -> buildDetails(lines);
			case PLACEMENTS -> placementDetails(lines);
			case ZONES -> {
				if (creating) {
					createDetails(lines);
				} else {
					zoneDetails(lines);
				}
			}
		}
		return lines;
	}

	private void buildDetails(List<String> lines) {
		LibraryItem item = selectedItem();
		if (item == null) {
			lines.add("~Everything exported on the mirror. Select a build to download it; it lands exactly where it was built.");
			return;
		}
		LibraryVersion v = item.versions.isEmpty() ? null : selectedVersion(item);
		lines.add("#" + item.project);
		lines.add("By " + item.owner + " · " + (item.isPublic() ? "visible to everyone" : item.sharedWith.isEmpty() ? "private"
			: "shared with " + String.join(", ", item.sharedWith)));
		if (!item.description.isEmpty()) {
			lines.add("~" + item.description);
		}
		if (v == null) {
			return;
		}
		lines.add("At " + v.origin[0] + " " + v.origin[1] + " " + v.origin[2] + " in " + item.dimension.replace("minecraft:", ""));
		lines.add(v.size3[0] + "×" + v.size3[1] + "×" + v.size3[2] + " · " + v.blockCount + " blocks" + (v.delta ? " · only changes" : ""));
		if (!v.parts.isEmpty()) {
			lines.add("~" + v.parts.size() + " build steps: show them one by one with [ and ].");
		}
		lines.add("#Materials");
		int shown = 0;
		for (LibraryVersion.Material m : v.materials) {
			lines.add("~" + m.count + " × " + m.item.replace("minecraft:", "").replace('_', ' '));
			if (++shown >= 10) {
				if (v.materials.size() > shown) {
					lines.add("~... and " + (v.materials.size() - shown) + " more (full list in Litematica)");
				}
				break;
			}
		}
	}

	private void placementDetails(List<String> lines) {
		SharedPlacement p = selectedPlacement();
		if (p == null) {
			lines.add("~Placements everyone on this server sees, like with Syncmatica. Move your own in Litematica as usual; "
				+ "everyone sees the change.");
			return;
		}
		lines.add("#" + p.name);
		lines.add("By " + p.owner);
		lines.add("At " + p.origin[0] + " " + p.origin[1] + " " + p.origin[2] + " in " + p.dimension.replace("minecraft:", ""));
		if (!"NONE".equals(p.rotation) || !"NONE".equals(p.mirror)) {
			lines.add("~Rotation " + p.rotation.toLowerCase(Locale.ROOT).replace('_', ' ') + ", mirror " + p.mirror.toLowerCase(Locale.ROOT).replace('_', ' '));
		}
	}

	private void zoneDetails(List<String> lines) {
		ProjectView p = selectedZone();
		if (p == null) {
			lines.add("~The sync from survival never overwrites your zones.");
			lines.add("~Project: build something and export it to the library. Boxes of the selection become build steps.");
			lines.add("~Protected area: just keep the sync out, e.g. for a creative test area.");
			return;
		}
		boolean area = ZoneEdit.KIND_AREA.equals(p.kind);
		lines.add("#" + p.name);
		lines.add((area ? "Protected area" : "Project") + " · " + p.dimension.replace("minecraft:", "") + " · by " + p.owner);
		lines.add(p.min[0] + " " + p.min[1] + " " + p.min[2] + " to " + p.max[0] + " " + p.max[1] + " " + p.max[2]);
		if (area) {
			lines.add("~" + chunks(p) + " chunks, full height. Nothing in these chunks is changed by the sync.");
			return;
		}
		lines.add(size(p.min, p.max) + " · " + p.versions + " exports");
		if (p.baseMissing > 0) {
			lines.add("~Waiting for " + p.baseMissing + " chunks from survival before \"Export changes\" works.");
		}
		if (p.parts.isEmpty()) {
			lines.add("~No build steps. Add boxes to the selection in Litematica to split it.");
		} else {
			lines.add("#Build steps");
			for (ProjectView.Part part : p.parts) {
				lines.add("~" + part.order + ". " + part.name);
			}
		}
	}

	private void createDetails(List<String> lines) {
		lines.add("#New zone from selection");
		if (preview == null || preview.edit() == null) {
			lines.add("!" + (preview == null ? "No selection." : preview.error()));
			lines.add("~Take Litematica's tool, switch to Area Selection mode and set two corners. Then press the button again.");
			return;
		}
		ZoneEdit e = preview.edit();
		int[] s = preview.size();
		boolean area = ZoneEdit.KIND_AREA.equals(newKind);
		lines.add("Selection \"" + preview.selectionName() + "\": " + s[0] + "×" + s[1] + "×" + s[2]);
		if (area) {
			lines.add("~Protects all chunks it touches, from bottom to top. Nothing there is changed by the sync.");
		} else if (e.parts.isEmpty()) {
			lines.add("~One box: the zone has no build steps.");
		} else {
			lines.add("~" + e.parts.size() + " boxes become build steps:");
			for (ZoneEdit.Part part : e.parts) {
				lines.add("~  " + part.name);
			}
		}
		if (!area && preview.error() != null) {
			lines.add("!" + preview.error());
		}
		if (!newName.isEmpty() && !ZoneSelections.validName(newName.trim())) {
			lines.add("!Names use a-z, 0-9, - and _ (max 32).");
		}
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
		if (mx >= listLeft() && mx < listRight() && my >= TOP && my < listBottom()) {
			int index = (int) ((my - TOP - 2 + scroll) / ROW);
			List<Row> rows = rows();
			if (index >= 0 && index < rows.size()) {
				selectedKey = rows.get(index).key;
				versionOffset = 0;
				confirmDelete = false;
				creating = false;
				rebuildWidgets();
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (mouseX >= listLeft() && mouseX < listRight()) {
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
