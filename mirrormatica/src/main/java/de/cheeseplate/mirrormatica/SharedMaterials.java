package de.cheeseplate.mirrormatica;

import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import de.cheeseplate.mirrorforge.shared.model.MaterialView;
import de.cheeseplate.mirrorforge.shared.model.SharedPlacement;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import de.cheeseplate.mirrormatica.gui.MaterialListShared;
import de.cheeseplate.mirrormatica.gui.SharedListScreen;
import de.cheeseplate.mirrormatica.mixin.MaterialListPlacementAccessor;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.gui.GuiMaterialList;
import fi.dy.masa.litematica.materials.IMaterialList;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListPlacement;
import fi.dy.masa.litematica.scheduler.TaskScheduler;
import fi.dy.masa.litematica.scheduler.tasks.TaskCountBlocksPlacement;
import fi.dy.masa.litematica.schematic.placement.PlacementManagerDaemonHandler;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import fi.dy.masa.litematica.util.BlockInfoListType;
import fi.dy.masa.litematica.world.ChunkSchematicState;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ChunkPos;

/**
 * Shared material lists on the client. Survival keeps them; this shows them in Litematica's own
 * material list screen and sends what the player changes. On the mirror they are read-only.
 */
public final class SharedMaterials {
	/** The server sends an empty payload on join if it knows material lists. */
	private static boolean supported;
	private static final Map<String, MaterialView> VIEWS = new LinkedHashMap<>();
	/** One list per placement, so ignored entries and the info HUD survive closing the screen. */
	private static final Map<String, MaterialListShared> LISTS = new HashMap<>();
	private static final Map<String, Count> COUNTS = new HashMap<>();

	/** A running count; it waits until every chunk of the placement was loaded once. */
	private record Count(SchematicPlacement placement, String spot, TaskCountBlocksPlacement task) {
	}

	private SharedMaterials() {
	}

	// ------------------------------------------------------------------ state

	public static MaterialView view(String placementId) {
		return placementId == null ? null : VIEWS.get(placementId);
	}

	public static Map<String, MaterialView> views() {
		return VIEWS;
	}

	/** Lists are changed on survival only. */
	public static boolean canChange() {
		return supported && Payloads.ROLE_SURVIVAL.equals(Mirrormatica.role());
	}

	/** Whether there is something to open for this placement. */
	public static boolean hasList(String placementId) {
		return canChange() || VIEWS.containsKey(placementId);
	}

	static void onList(Payloads.Materials payload) {
		String id = payload.placementId();
		if (id.isEmpty()) {
			supported = true;
			return;
		}
		if (payload.json().length == 0) {
			VIEWS.remove(id);
			stopCount(id);
			MaterialListShared list = LISTS.get(id);
			if (list != null) {
				list.update(null);
				refresh(list, true);
			}
			return;
		}
		MaterialView view = LibraryData.GSON.fromJson(Payloads.unpack(payload.json()), MaterialView.class);
		MaterialView before = VIEWS.put(id, view);
		MaterialListShared list = list(id);
		list.update(view);
		if (before == null) {
			replacePrivateList(id, list);
		}
		if (before == null && view.counted == 0 && isOpen(list)) {
			count(id); // Sync was just turned on
		}
		refresh(list, before == null || before.handTicks != view.handTicks);
	}

	static void clear() {
		supported = false;
		VIEWS.clear();
		LISTS.clear();
		COUNTS.clear();
	}

	/** Litematica remembers the list it opened last; from now on that is the shared one. */
	private static void replacePrivateList(String id, MaterialListShared list) {
		if (id.equals(sharedId(DataManager.getMaterialList()))) {
			DataManager.setMaterialList(list);
		}
		if (Minecraft.getInstance().gui.screen() instanceof GuiMaterialList gui && gui.getMaterialList() != list
			&& id.equals(sharedId(gui.getMaterialList()))) {
			open(list, gui.getParent());
			list.reCreateMaterialList();
		}
	}

	private static boolean isOpen(MaterialListShared list) {
		return Minecraft.getInstance().gui.screen() instanceof GuiMaterialList gui && gui.getMaterialList() == list;
	}

	private static void refresh(MaterialListShared list, boolean buttons) {
		if (isOpen(list)) {
			((SharedListScreen) Minecraft.getInstance().gui.screen()).mirrormatica$refresh(buttons);
		}
	}

	// ------------------------------------------------------------------ lists

	private static MaterialListShared list(String id) {
		return LISTS.computeIfAbsent(id, key -> new MaterialListShared(key, SharedSync.nameOf(key)));
	}

	/** The shared list of a placement, or null if it has none. For Litematica's own ways to the list. */
	public static MaterialListShared listFor(SchematicPlacement placement) {
		String id = SharedSync.idOf(placement);
		return view(id) == null ? null : list(id);
	}

	/** The shared placement a list belongs to, or null. */
	public static String sharedId(MaterialListBase list) {
		if (list instanceof MaterialListShared shared) {
			return shared.placementId();
		}
		if (list instanceof MaterialListPlacement) {
			return SharedSync.idOf(((MaterialListPlacementAccessor) list).mirrormatica$placement());
		}
		return null;
	}

	/** Opens the list of a shared placement (the Materials button). */
	public static void open(String placementId, Screen parent) {
		MaterialListShared list = list(placementId);
		list.update(view(placementId));
		open(list, parent);
		list.reCreateMaterialList();
	}

	private static void open(MaterialListShared list, Screen parent) {
		DataManager.setMaterialList(list);
		GuiMaterialList gui = new GuiMaterialList(list);
		gui.setParent(parent);
		Minecraft.getInstance().gui.setScreen(gui);
	}

	// ------------------------------------------------------------------ counting

	public static boolean isCounting(String placementId) {
		Count count = COUNTS.get(placementId);
		return count != null && TaskScheduler.getInstanceClient().getAllTasks().contains(count.task);
	}

	/** Why this client can't count the placement now, or null if it can. */
	public static String whyNoCount(String placementId) {
		if (!canChange()) {
			return "Only counted on survival.";
		}
		SchematicPlacement placement = SharedSync.placementOf(placementId);
		SharedPlacement info = SharedSync.info(placementId);
		if (placement == null || info == null || !SharedSync.isShown(placementId)) {
			return "Show the placement to count it.";
		}
		if (!AutoPlacer.currentDimension().equals(info.dimension)) {
			return "Go to " + info.dimension.replace("minecraft:", "") + " to count it.";
		}
		if (!placement.isEnabled()) {
			return "Enable the placement to count it.";
		}
		for (SubRegionPlacement region : placement.getAllSubRegionsPlacements()) {
			if (!region.isEnabled()) {
				return "Enable all sub-regions to count it.";
			}
		}
		return null;
	}

	/** Compares the placement with the world and shares the result once every chunk was loaded. */
	public static void count(String placementId) {
		if (view(placementId) == null || whyNoCount(placementId) != null) {
			return;
		}
		SchematicPlacement placement = SharedSync.placementOf(placementId);
		String spot = SharedSync.info(placementId).spot();
		Count running = COUNTS.get(placementId);
		if (running != null && isCounting(placementId) && running.placement == placement && running.spot.equals(spot)) {
			return;
		}
		stopCount(placementId);
		IMaterialList result = new IMaterialList() {
			@Override
			public BlockInfoListType getMaterialListType() {
				return BlockInfoListType.ALL;
			}

			@Override
			public void setMaterialListEntries(List<MaterialListEntry> entries) {
				SharedPlacement now = SharedSync.info(placementId);
				if (whyNoCount(placementId) == null && SharedSync.placementOf(placementId) == placement && now.spot().equals(spot)) {
					sendCount(placementId, entries);
				}
			}
		};
		TaskCountBlocksPlacement task = new TaskCountBlocksPlacement(placement, result, Configs.Generic.MATERIAL_LIST_IGNORE_STATE.getBooleanValue()) {
			/** Litematica would count a chunk it has not put the schematic into yet as empty. */
			@Override
			protected boolean canProcessChunk(ChunkPos pos) {
				return super.canProcessChunk(pos)
					&& schematicWorld.getChunkSource().getChunkState(pos.x(), pos.z()).atLeast(ChunkSchematicState.FILLED)
					&& !PlacementManagerDaemonHandler.INSTANCE.hasAnyTasks();
			}
		};
		COUNTS.put(placementId, new Count(placement, spot, task));
		TaskScheduler.getInstanceClient().scheduleTask(task, 20);
	}

	private static void stopCount(String placementId) {
		Count count = COUNTS.remove(placementId);
		if (count != null) {
			TaskScheduler.getInstanceClient().removeTask(count.task);
		}
	}

	/** Items with different data, e.g. two banners, count as the same item. */
	private static void sendCount(String placementId, List<MaterialListEntry> entries) {
		Payloads.MaterialEdit edit = new Payloads.MaterialEdit();
		for (MaterialListEntry entry : entries) {
			if (entry.getCountTotal() <= 0) {
				continue;
			}
			int[] sum = edit.counts.computeIfAbsent(BuiltInRegistries.ITEM.getKey(entry.getStack().getItem()).toString(), id -> new int[3]);
			sum[0] += entry.getCountTotal();
			sum[1] += Math.min(entry.getCountTotal(), entry.getCountMissing());
			sum[2] += entry.getCountMismatched();
		}
		if (!edit.counts.isEmpty()) {
			send("count", placementId, edit);
		}
	}

	// ------------------------------------------------------------------ player actions

	public static void setSync(String placementId, boolean on) {
		send("sync", placementId, on, "");
	}

	public static void setHandTicks(String placementId, boolean on) {
		send("hand", placementId, on, "");
	}

	public static void setDone(String placementId, String item, boolean done) {
		send("done", placementId, done, item);
	}

	/** Asks which list the open container is marked for. */
	static void askChest() {
		send("chest-ask", "", false, "");
	}

	/** Marks the open container for a placement; empty = for none. */
	static void markChest(String placementId) {
		send("chest", placementId, true, "");
	}

	private static void send(String op, String placementId, boolean on, String item) {
		Payloads.MaterialEdit edit = new Payloads.MaterialEdit();
		edit.on = on;
		edit.item = item;
		send(op, placementId, edit);
	}

	private static void send(String op, String placementId, Payloads.MaterialEdit edit) {
		byte[] data = Payloads.pack(LibraryData.GSON.toJson(edit));
		if (data.length > Payloads.UPLOAD_PART_BYTES) {
			Mirrormatica.chat(Component.literal("This material list is too large to share.").withStyle(ChatFormatting.RED));
			return;
		}
		if (canChange()) {
			ClientPlayNetworking.send(new Payloads.MaterialOp(op, placementId, data));
		}
	}
}
